// megalooper — the grain clock (LooperSynthDefs.grainClockGraph; roadmap
// item 23 idea 2, docs/dev/microsound.md), heard offline.
//
//     sclang scripts/sa/nrt-grain-clock.scd
//
// The loop is a constant 0.5 on the left and silence on the right, and the
// window is rectangular, so the output IS the grains: each one starts on the
// sample its trigger fires and is as long as it was made. A synth per case
// writes that case's engine phase (seconds into its loop) to a control bus, as
// the engine does; `ref` marks the sample the synths start on.
//
//   grid      a beat of 0.25 s, one grain a beat, half a beat long
//   grid2     two grains a beat
//   locked    the engine already 0.3 s into the loop: the first grain on its
//             next beat (0.2 s), not the clock's own (0.25)
//   free      the same, unlocked: the clock's own
//   groups    7/8 of 0.2 s eighths (2+2+3), a grain per group, half as long
//   sync      ten grains a second on the grid, 10 ms each
//   cloud     the same scattered: about as many, at random
// Pulsars (Phase B), a beat of 0.25 s:
//   pulsarQ   pulsar 0.25: the grid doubled once (every 0.125 s)
//   pulsarH   pulsar 0.5: doubled up to 16 Hz, still on the grid
//   pulsar34  pulsar 0.75: half way from 16 Hz to the root (A2, 110 Hz)
//   pulsar1   pulsar 1: the root, 110 Hz
//   masked    7/8 of 0.2 s eighths, pulsar 0.5 (20 Hz), mask 0.4: pulses
//             only in the first 60 % of each group
// The dissolve's dust (docs/dev/microsound.md, idea 1):
//   dustHalf  two grains a beat of 0.25 s at dust 0.5: the mask closed, the
//             beats alone, every one, each sqrt(15 ms x its 62.5 ms) long
//   dust1     a grain a beat of 0.05 s at dust 1: some beats (a quarter's
//             chance), never off them, each 15 ms
//   dustRamp  two a beat of 0.25 s, dust from 0 to 1 over the render: the
//             grains shorter and shorter, all on the grid
// Every case above them runs at dust 0, which is the graph as it was.
//
// The level and Repeat (docs/dev/microsound.md, "Uniform, quiet and boring"):
//   level*    the constant loop through each window (Hann, Percussive,
//             Plateau, rectangular) at a Length each: made up, every one as
//             loud (0.5 x clockLevelRef RMS), and the most it is made up
//   plays     a loop whose left side is its own time (seconds) and right
//             side 1, read where the loop plays: a grain's first value is
//             where it starts (the right side marks the grains)
//   repeat*   the same loop, Repeat on: every grain reads its group's head
//             on its note (0.02, 0.43, 0.8 for 7/8's 0, 0.4, 0.8), the one
//             on a head too; with no groups its beat's head; plus Position;
//             in the pulsars (110 Hz, 4.5 ms grains) 30 ms into the note,
//             every pulsaret of a group the same; and with downbeats at no
//             round time, a grain on every head, reading that head's note
//   passage   Rate from 0.45 to 0.55 across the render, an engine 0.37 s in
//             and a downbeat at no round time: through the grid's last
//             doubling (every 0.1 s) and the hand-over to the glide, one
//             grain a pulse, never a burst, and the glide's first pulse half
//             the grid's after its last (on 0.05 s: one more doubling)
//   perBeat   Per beat from 1 to 4 a second in: no burst, the new grid's
//             pulses on it (every 0.0625 s)
//   shuffle*  Shuffle: every grain reads its pulse's note from the table
//             (its group's, with Groups), the same the next pass; a
//             doubling plays its pulse's note twice
//   accent    7/8's groups at two grains a beat, accent 0.5: each grain
//             1 - 0.5 x where it starts in its group
//
// One render (scsynth -N on a far port); exits 0 if every check passed.
(
var sr = 48000, dur = 3.05, bufSecs = 3, start = 0.05;
var tmp = PathName.tmp +/+ "megalooper-nrt-grainclock-" ++ thisProcess.pid;
var osc = tmp +/+ "clock.osc", wav = tmp +/+ "clock.wav", src = tmp +/+ "loop.wav";
var pass = 0, fail = 0, fails = List.new;
var ok = { |label, cond, detail|
    if(cond == true) { pass = pass + 1; ("  ok    " ++ label).postln } {
        fail = fail + 1;
        fails.add(label ++ (detail !? { |d| " — " ++ d } ? ""));
        ("  FAIL  " ++ label ++ (detail !? { |d| " — " ++ d } ? "")).postln;
    };
};
var clockDef = SynthDef(\nrtClock, LooperSynthDefs.grainClockGraph);
var phaseDef = SynthDef(\nrtClockPhase, { |out, loopSecs = 2, phase0 = 0| Out.kr(out, (Sweep.kr(0, 1) + phase0).mod(loopSecs)) });
var refDef = SynthDef(\nrtClockRef, { |out| Out.ar(out, Impulse.ar(0)) });
var rampDef = SynthDef(\nrtClockRamp, { |out| Out.kr(out, Line.kr(0, 1, 2.9)) });
var passDef = SynthDef(\nrtClockPass, { |out| Out.kr(out, Line.kr(0.45, 0.55, 3)) });
var slots = LooperSynthDefs.groupSlots;
// A take of one chord, A: its root in the first slot (period 0).
var rootA = [\chordStarts, [0] ++ (1e9 ! (LooperSynthDefs.chordSlots - 1)),
    \chordRoots, [9] ++ (0 ! (LooperSynthDefs.chordSlots - 1)), \chordPeriod, 0, \octave, 2];
// [label, loop seconds, engine phase at the start, the clock's args]
var cases = [
    [\grid, 2, 0, [\tau, 0.25, \division, 1, \length, 0.5]],
    [\grid2, 2, 0, [\tau, 0.25, \division, 2, \length, 0.5]],
    [\locked, 2, 0.3, [\tau, 0.25, \division, 1, \length, 0.5]],
    [\free, 2, 0.3, [\tau, 0.25, \division, 1, \length, 0.5, \locked, 0]],
    [\groups, 1.4, 0, [\tau, 0.2, \groups, 1, \length, 0.5, \headsBuf, 2, \lensBuf, 3, \groupCount, 3]],
    [\groupsLate, 1.4, 0, [\tau, 0.2, \groups, 1, \length, 0.5, \headsBuf, 6, \lensBuf, 7, \groupCount, 3]],
    [\sync, 2, 0, [\tau, 0.1, \division, 1, \length, 0.1]],
    [\cloud, 2, 0, [\tau, 0.1, \division, 1, \length, 0.1, \scatter, 1]],
    [\pulsarQ, 2, 0, [\tau, 0.25, \division, 1, \length, 0.5, \pulsar, 0.25]],
    [\pulsarH, 2, 0, [\tau, 0.25, \division, 1, \length, 0.5, \pulsar, 0.5]],
    [\pulsar34, 2, 0, [\tau, 0.25, \division, 1, \length, 0.5, \pulsar, 0.75] ++ rootA],
    [\pulsar1, 2, 0, [\tau, 0.25, \division, 1, \length, 0.5, \pulsar, 1] ++ rootA],
    [\masked, 1.4, 0, [\tau, 0.2, \division, 1, \length, 0.5, \pulsar, 0.5, \mask, 0.4,
        \headsBuf, 2, \lensBuf, 3, \groupCount, 3]],
    [\dustHalf, 2, 0, [\tau, 0.25, \division, 2, \length, 0.5, \dust, 0.5]],
    [\dust1, 2, 0, [\tau, 0.05, \division, 1, \length, 0.5, \dust, 1]],
    [\dustRamp, 2, 0, [\tau, 0.25, \division, 2, \length, 0.5]]
];
// The cases above read the constant loop through the rectangular window;
// the stereo check is theirs.
var nPlain = cases.size;
// The level: [window buffer, its power, Length], the constant loop.
var levels = [[\levelHann, 10, 0, 0.5], [\levelPerc, 12, 2, 0.25], [\levelPlat, 11, 1, 1], [\levelRect, 1, nil, 0.1],
    [\levelCap, 12, 2, 0.05]];
// Repeat reads the loop of its own time (buffer 8); the grains as they come
// out are where they read, at amp sqrt(duty) / clockLevelRef (rectangular).
var readOut = { |duty| [\bufnum, 8, \amp, duty.sqrt / LooperSynthDefs.clockLevelRef] };
var g78 = [\headsBuf, 2, \lensBuf, 3, \groupCount, 3, \repeatBuf, 9];
// Downbeats a take might have, at no round time: 7/8's heads moved by them.
var oddOffsets = [0.123457, 0.0731, 0.31416, 0.05555];
// Shuffle's table (buffer 30): a mark of its own for every slot, inside the loop.
var marks = (0 .. (LooperSynthDefs.shuffleSlots - 1)).collect { |k| ((k * 0.37) % 1.3) + 0.01 };
var shuffled = [\shuffleBuf, 30, \shuffleSlots, LooperSynthDefs.shuffleSlots];
var chans, ramp = tmp +/+ "ramp.wav", score, cmd, said, sf, data, chan, idx, grains, grainsR, refAt, on, gaps, lens, cv, n, x;
var inGroup, rms, want, gOf, readsOf, handAt;

cases = cases ++ levels.collect { |v|
    [v[0], 2, 0, [\tau, 0.25, \division, 1, \length, v[3], \envbuf, v[1],
        \winPow, if(v[2].isNil) { 1 } { LooperGrains.windowPower(v[2]) }]]
} ++ [
    [\plays, 2, 0, [\tau, 0.25, \division, 2, \length, 0.5] ++ readOut.(0.5)],
    [\repeatGroups, 1.4, 0, [\tau, 0.2, \division, 2, \length, 0.5, \reads, 1] ++ g78 ++ readOut.(0.5)],
    [\repeatPos, 1.4, 0, [\tau, 0.2, \division, 2, \length, 0.5, \reads, 1, \position, 0.25] ++ g78 ++ readOut.(0.5)],
    [\repeatBeats, 2, 0, [\tau, 0.25, \division, 2, \length, 0.5, \reads, 1] ++ readOut.(0.5)],
    [\repeatTone, 1.4, 0, [\tau, 0.2, \division, 1, \length, 0.5, \pulsar, 1, \reads, 1] ++ rootA ++ g78 ++ readOut.(0.5)]
] ++ oddOffsets.collect { |off, i|
    [
        [(\repeatOdd ++ i).asSymbol, 1.4, 0, [\tau, 0.2, \division, 2, \length, 0.5, \reads, 1, \gridOffset, off,
            \headsBuf, 20 + (i * 2), \lensBuf, 3, \groupCount, 3, \repeatBuf, 21 + (i * 2)] ++ readOut.(0.5)],
        // ...and with no groups: its beats
        [(\repeatOddBeats ++ i).asSymbol, 2, 0, [\tau, 0.25, \division, 2, \length, 0.5, \reads, 1, \gridOffset, off]
            ++ readOut.(0.5)]
    ]
}.flatten(1) ++ [
    [\passage, 1.4, 0.37, [\tau, 0.2, \division, 1, \length, 0.5, \gridOffset, 0.123457] ++ readOut.(0.5)],
    [\perBeat, 2, 0, [\tau, 0.25, \division, 1, \length, 0.5] ++ readOut.(0.5)],
    [\shuffleGrid, 2, 0, [\tau, 0.25, \division, 2, \length, 0.5, \reads, 2] ++ shuffled ++ readOut.(0.5)],
    [\shuffleGroups, 1.4, 0, [\tau, 0.2, \groups, 1, \length, 0.5, \reads, 2] ++ g78 ++ shuffled ++ readOut.(0.5)],
    [\shuffleDoubled, 2, 0, [\tau, 0.25, \division, 1, \length, 0.5, \reads, 2, \pulsar, 0.25] ++ shuffled ++ readOut.(0.5)],
    [\accent, 1.4, 0, [\tau, 0.2, \division, 2, \length, 0.5, \accent, 0.5] ++ g78 ++ readOut.(0.5)]
];
chans = (cases.size + 1) * 2;

File.mkdir(tmp);
sf = SoundFile.new.headerFormat_("WAV").sampleFormat_("float").numChannels_(2).sampleRate_(sr);
sf.openWrite(src);
sf.writeData(FloatArray.fill((sr * bufSecs * 2).asInteger, { |j| if(j.even) { 0.5 } { 0 } }));
sf.close;
// The loop of its own time: the left side seconds into it, the right side 1.
sf = SoundFile.new.headerFormat_("WAV").sampleFormat_("float").numChannels_(2).sampleRate_(sr);
sf.openWrite(ramp);
sf.writeData(FloatArray.fill((sr * bufSecs * 2).asInteger, { |j| if(j.even) { (j div: 2) / sr } { 1 } }));
sf.close;
score = [
    [0.0, [\d_recv, clockDef.asBytes]], [0.0, [\d_recv, phaseDef.asBytes]], [0.0, [\d_recv, refDef.asBytes]],
    [0.0, [\d_recv, rampDef.asBytes]], [0.0, [\d_recv, passDef.asBytes]],
    [0.0, [\b_allocRead, 0, src]],
    [0.0, [\b_alloc, 1, 1024, 1]],
    [0.0, [\b_setn, 1, 0, 1024] ++ (1 ! 1024)],
    // 7/8's heads and lengths, as the Looper will send them
    [0.0, [\b_alloc, 2, slots, 1]], [0.0, [\b_setn, 2, 0, slots] ++ [0, 0.4, 0.8] ++ (1e9 ! (slots - 3))],
    [0.0, [\b_alloc, 3, slots, 1]], [0.0, [\b_setn, 3, 0, slots] ++ [0.4, 0.4, 0.6] ++ (0 ! (slots - 3))],
    // ...and with its downbeat 0.2 s into the loop: the heads at 0.2, 0.6, 1.0
    [0.0, [\b_alloc, 6, slots, 1]], [0.0, [\b_setn, 6, 0, slots] ++ [0.2, 0.6, 1.0] ++ (1e9 ! (slots - 3))],
    [0.0, [\b_alloc, 7, slots, 1]], [0.0, [\b_setn, 7, 0, slots] ++ [0.4, 0.4, 0.6] ++ (0 ! (slots - 3))],
    // ...and none, for every case with no groups: the graph searches its
    // heads every sample, and left at buffer 0 it searched the whole loop
    // (the render outran its two minutes once there were sixteen cases).
    [0.0, [\b_alloc, 4, slots, 1]], [0.0, [\b_setn, 4, 0, slots] ++ (1e9 ! slots)],
    [0.0, [\b_alloc, 5, slots, 1]], [0.0, [\b_setn, 5, 0, slots] ++ (0 ! slots)],
    [0.0, [\b_allocRead, 8, ramp]],
    [0.0, [\b_alloc, 30, LooperSynthDefs.shuffleSlots, 1]], [0.0, [\b_setn, 30, 0, LooperSynthDefs.shuffleSlots] ++ marks],
] ++ oddOffsets.collect { |off, i| [
    [0.0, [\b_alloc, 20 + (i * 2), slots, 1]],
    [0.0, [\b_setn, 20 + (i * 2), 0, slots] ++ ([0, 0.4, 0.8] + off) ++ (1e9 ! (slots - 3))],
    // Where Repeat reads: marks of its own for each group (0.1, 0.5, 0.9).
    [0.0, [\b_alloc, 21 + (i * 2), slots, 1]], [0.0, [\b_setn, 21 + (i * 2), 0, slots] ++ [0.1, 0.5, 0.9] ++ (0 ! (slots - 3))]
] }.flatten(1) ++ [
    // Where Repeat reads in 7/8's groups: their heads (0, 0.4, 0.8) on their notes.
    [0.0, [\b_alloc, 9, slots, 1]], [0.0, [\b_setn, 9, 0, slots] ++ [0.02, 0.43, 0.8] ++ (0 ! (slots - 3))],
    // The windows: Hann, Plateau, Percussive.
    [0.0, [\b_alloc, 10, 1024, 1]], [0.0, [\b_setn, 10, 0, 1024] ++ Array.fill(1024, { |i| sin(pi * i / 1023).squared })],
    [0.0, [\b_alloc, 11, 1024, 1]], [0.0, [\b_setn, 11, 0, 1024] ++ LooperGrains.envShapes[0].discretize(1024).asArray],
    [0.0, [\b_alloc, 12, 1024, 1]], [0.0, [\b_setn, 12, 0, 1024] ++ LooperGrains.envShapes[1].discretize(1024).asArray],
    [start, [\s_new, \nrtClockRef, 8999, 1, 0, \out, cases.size * 2]],
    [start, [\s_new, \nrtClockRamp, 8998, 0, 0, \out, 99]],
    [start, [\s_new, \nrtClockPass, 8997, 0, 0, \out, 98]]
];
cases.do { |c, i|
    score = score.add([start, [\s_new, \nrtClockPhase, 9000 + i, 0, 0, \out, 50 + i, \loopSecs, c[1], \phase0, c[2]]]);
    score = score.add([start, [\s_new, \nrtClock, 10000 + i, 1, 0]
        ++ ([\bufnum, 0, \startFrame, 0, \loopFrames, (c[1] * sr).round.asInteger, \amp, 1, \out, i * 2,
            \envbuf, 1, \winPow, 1, \phaseBus, 50 + i, \locked, 1, \headsBuf, 4, \lensBuf, 5] ++ c[3]).asOSCArgArray]);
};
score = score.add([start, [\n_map, 10000 + cases.detectIndex { |c| c[0] == \dustRamp }, \dust, 99]]);
score = score.add([start, [\n_map, 10000 + cases.detectIndex { |c| c[0] == \passage }, \pulsar, 98]]);
score = score.add([start + 1, [\n_set, 10000 + cases.detectIndex { |c| c[0] == \perBeat }, \division, 4]]);
score = score ++ [[dur - 0.02, [\n_free, 8997, 8998, 8999] ++ cases.collect { |c, i| [9000 + i, 10000 + i] }.flatten],
    [dur, [\c_set, 0, 0]]];
Score(score).writeOSCFile(osc);
cmd = "perl -e 'alarm shift; exec @ARGV' 120 " ++ MegaSAPlugins.scsynthPath.shellQuote ++ " -u " ++ (58500 + 200.rand)
    ++ " -m 65536 -N " ++ osc.shellQuote ++ " _ " ++ wav.shellQuote ++ " " ++ sr ++ " WAV float -o " ++ chans
    ++ " -i 0 2>&1";
said = cmd.unixCmdGetStdOut;
sf = SoundFile.openRead(wav);
if(sf.isNil) {
    ("  FAIL  the render: " ++ said.split($\n).reject(_.isEmpty).keep(-4).join(" | ")).postln;
    "NRT GRAIN CLOCK FAILED — no render".postln;
    1.exit;
} {
    data = FloatArray.newClear(sf.numFrames * chans);
    sf.readData(data);
    sf.close;
    n = sf.numFrames;
    idx = { |label| cases.detectIndex { |c| c[0] == label } };
    chan = { |c, side = 0| Array.fill(n, { |f| data[(f * chans) + (c * 2) + side] }) };
    // The grains of a case: [start frame, length in frames] where the left
    // side rises over 0.25 and falls back.
    grains = { |label|
        var xs = chan.(idx.(label)), out = List.new, at;
        xs.do { |v, f|
            if(at.isNil and: { v > 0.25 }) { at = f };
            if(at.notNil and: { v <= 0.25 }) { out.add([at, f - at]); at = nil };
        };
        out.asArray
    };
    refAt = chan.(cases.size).detectIndex { |v| v > 0.5 };
    on = { |label| grains.(label).collect { |g| (g[0] - refAt) / sr } };
    "== the grain clock, offline ==".postln;
    ok.("every render is finite", data.every { |v| v.isNaN.not and: { v.abs < inf } });
    ok.("the synths started (the mark is there)", refAt.notNil);
    // Within two samples of where they belong.
    x = on.(\grid);
    ok.("a grain a beat: on every beat from the first (0.25, 0.5 ... 2.75 s)",
        (x.size == 11) and: { x.every { |t, i| (t - ((i + 1) * 0.25)).abs < (2 / sr) } }, x.round(0.0001).asString);
    lens = grains.(\grid).collect(_[1]);
    ok.("...each half a beat long (6000 frames)", lens.every { |l| (l - 6000).abs <= 2 }, lens.asString);
    x = on.(\grid2);
    ok.("two grains a beat: every 0.125 s", (x.size == 23) and: { x.every { |t, i| (t - ((i + 1) * 0.125)).abs < (2 / sr) } },
        x.size.asString ++ " " ++ x.keep(4).round(0.0001));
    x = on.(\locked);
    ok.("locked to an engine 0.3 s in: on ITS beats, 0.2 s after the start, then every 0.25",
        (x.size > 2) and: { x.every { |t, i| (t - (0.2 + (i * 0.25))).abs < (2 / sr) } }, x.keep(4).round(0.0001).asString);
    x = on.(\free);
    ok.("unlocked: the clock's own beats, from 0.25", (x.size > 2) and: { (x[0] - 0.25).abs < (2 / sr) },
        x.keep(4).round(0.0001).asString);
    x = on.(\groups);
    ok.("7/8 as 2+2+3: a grain on each group's head (0.4, 0.8, 1.4, 1.8, 2.2, 2.8 s)",
        (x.size == 6) and: { x.every { |t, i| (t - [0.4, 0.8, 1.4, 1.8, 2.2, 2.8][i]).abs < (2 / sr) } },
        x.round(0.0001).asString);
    lens = grains.(\groups).collect { |g| (g[1] / sr).round(0.001) };
    // (The last is cut off by the render's end.)
    ok.("...as long as half its group (0.2, 0.3, 0.2 ...)", lens.keep(5) == [0.2, 0.3, 0.2, 0.2, 0.3], lens.asString);
    x = on.(\groupsLate);
    ok.("...with the downbeat 0.2 s in: on the heads (0.2, 0.6, 1.0, 1.6, 2.0, 2.4 s), not at the loop's wrap",
        (x.size == 6) and: { x.every { |t, i| (t - [0.2, 0.6, 1.0, 1.6, 2.0, 2.4][i]).abs < (2 / sr) } },
        x.round(0.0001).asString);
    lens = grains.(\groupsLate).collect { |g| (g[1] / sr).round(0.001) };
    ok.("...each half its own group, the one across the wrap too (0.2, 0.2, 0.3 ...)", lens.keep(6) == [0.2, 0.2, 0.3, 0.2, 0.2, 0.3],
        lens.asString);
    cv = { |ts| var d = ts.differentiate.drop(1), m = d.mean; (d.collect { |v| (v - m).squared }.mean.sqrt) / m };
    x = on.(\sync);
    ok.("ten a second on the grid: 29, evenly (spread of the gaps under 1 %)",
        (x.size == 29) and: { cv.(x) < 0.01 }, x.size.asString ++ ", spread " ++ cv.(x).round(0.001));
    x = on.(\cloud);
    ok.("scattered: about as many (15 to 45) at random (spread over 50 %)",
        (x.size >= 15) and: { x.size <= 45 } and: { cv.(x) > 0.5 }, x.size.asString ++ ", spread " ++ cv.(x).round(0.001));
    "-- pulsars".postln;
    x = on.(\pulsarQ);
    ok.("pulsar 0.25: the grid doubled once, every 0.125 s, on it", (x.size == 23)
        and: { x.every { |t, i| (t - ((i + 1) * 0.125)).abs < (2 / sr) } }, x.size.asString ++ " " ++ x.keep(4).round(0.0001));
    x = on.(\pulsarH);
    ok.("pulsar 0.5: doubled up to 16 Hz (every 0.0625 s), still on the grid", (x.size == 47)
        and: { x.every { |t, i| (t - ((i + 1) * 0.0625)).abs < (2 / sr) } }, x.size.asString ++ " " ++ x.keep(4).round(0.0001));
    // The glide: the mean gap over the second half (the Lag long settled).
    gaps = { |label| var ts = on.(label).select { |t| t > 1.5 }; ts.differentiate.drop(1).mean };
    x = gaps.(\pulsar34);
    ok.("pulsar 0.75: half way (in pitch) from 16 Hz to A2: 42 Hz", (x.reciprocal - (16 * (110 / 16).sqrt)).abs < 0.5,
        x.reciprocal.round(0.01).asString ++ " Hz");
    x = gaps.(\pulsar1);
    ok.("pulsar 1: the chord's root, A2 at 110 Hz", (x.reciprocal - 110).abs < 0.5, x.reciprocal.round(0.01).asString ++ " Hz");
    lens = grains.(\pulsar1).select { |g| g[0] > (1.5 * sr) }.collect(_[1]);
    ok.("...each grain half its pulse long (the pulsaret's duty)", (lens.mean - (sr / 110 / 2)).abs < 2,
        lens.mean.round(0.1).asString ++ " frames");
    x = on.(\masked);
    // Where each falls in its group (heads 0, 0.4, 0.8 of a 1.4 s loop).
    // (Not in `n`, the frames every read after this needs: it was, and the
    // stereo check below read nothing and passed.)
    inGroup = x.collect { |t| var p = t.mod(1.4); if(p < 0.4) { p / 0.4 } { if(p < 0.8) { (p - 0.4) / 0.4 } { (p - 0.8) / 0.6 } } };
    ok.("masked 0.4: every pulse in the first 60 % of its group", inGroup.every { |f| f < 0.6 }, inGroup.round(0.01).asString);
    ok.("...18 a loop (5 + 5 + 8), the second loop whole", x.count { |t| (t >= 1.399) and: { t < 2.799 } } == 18,
        x.count { |t| (t >= 1.399) and: { t < 2.799 } }.asString);
    "-- the dissolve's dust".postln;
    x = on.(\dustHalf);
    lens = grains.(\dustHalf).collect(_[1]);
    ok.("dust 0.5: the beats alone (0.25, 0.5 ... 2.75 s), every one",
        (x.size == 11) and: { x.every { |t, i| (t - ((i + 1) * 0.25)).abs < (2 / sr) } }, x.round(0.0001).asString);
    ok.("...each sqrt(15 ms x 62.5 ms) long (1470 frames)", lens.every { |l| (l - (sr * (0.015 * 0.0625).sqrt)).abs <= 2 },
        lens.asString);
    x = on.(\dust1);
    lens = grains.(\dust1).collect(_[1]);
    ok.("dust 1: some of the 59 beats (3 to 35: a quarter's chance)", (x.size >= 3) and: { x.size <= 35 }, x.size.asString);
    ok.("...every one on a beat", x.every { |t| ((t / 0.05) - (t / 0.05).round).abs < (2 / sr / 0.05) }, x.round(0.0001).asString);
    ok.("...each 15 ms (720 frames)", lens.every { |l| (l - 720).abs <= 2 }, lens.asString);
    x = on.(\dustRamp);
    lens = grains.(\dustRamp).collect(_[1]);
    ok.("a ramp of dust: every grain on the grid of eighths", x.every { |t| ((t / 0.125) - (t / 0.125).round).abs < (2 / sr / 0.125) },
        x.round(0.0001).asString);
    ok.("...each no longer than the one before", (lens.size > 3) and: { lens.differentiate.drop(1).every { |d| d <= 2 } },
        lens.asString);
    // At t s dust is t / 2.9: 62.5 ms x (15 / 62.5) to the dust.
    ok.("...each as long as the dust at its start makes it (within 2 %)",
        lens.every { |l, i| var want = sr * 0.0625 * ((0.015 / 0.0625) ** (x[i] / 2.9)); (l - want).abs < (want * 0.02) },
        lens.collect { |l, i| (l / (sr * 0.0625 * ((0.015 / 0.0625) ** (x[i] / 2.9)))).round(0.001) }.asString);
    ok.("stereo kept: the right side, silent in the loop, is silent in every case (and the left is not)",
        cases.keep(nPlain).every { |c, i| chan.(i, 1).every { |v| v.abs < 1e-6 } and: { chan.(i, 0).maxItem > 0.25 } });
    "-- the level".postln;
    // A case's RMS on the left over 2 s of whole beats, from its first (0.25 s).
    rms = { |label| var xs = chan.(idx.(label)).copyRange(refAt + (0.25 * sr).asInteger, refAt + (2.25 * sr).asInteger - 1);
        (xs.squared.sum / xs.size).sqrt };
    want = 0.5 * LooperSynthDefs.clockLevelRef;
    x = [\levelHann, \levelPerc, \levelPlat, \levelRect].collect { |k| (rms.(k) / want).ampdb };
    ok.("made up: Hann at Length 0.5, Percussive at 0.25, Plateau at 1, rectangular at 0.1, all as loud (0.5 x clockLevelRef)",
        x.every { |d| d.abs < 0.5 }, x.round(0.01).asString ++ " dB");
    x = (rms.(\levelCap) / (want * LooperSynthDefs.clockMakeUpMax * (0.05 * LooperGrains.windowPower(2)).sqrt)).ampdb;
    ok.("...made up at most x clockMakeUpMax (Percussive at Length 0.05 would ask x 12.6)", x.abs < 0.5, x.round(0.01).asString ++ " dB");
    "-- Repeat".postln;
    // A case's grains, marked by its right side: [start frame, length, where
    // it read (its left side two frames in, less them)].
    grainsR = { |label|
        var i = idx.(label), r = chan.(i, 1), l = chan.(i, 0), out = List.new, at;
        r.do { |v, f|
            if(at.isNil and: { v > 0.5 }) { at = f };
            if(at.notNil and: { v <= 0.5 }) { out.add([at, f - at, l[at + 2] - (2 / sr)]); at = nil };
        };
        out.asArray
    };
    // [when (s), where it read, where it should have] for each grain of a case.
    readsOf = { |label, should| grainsR.(label).collect { |g| var t = (g[0] - refAt) / sr; [t, g[2], should.(t)] } };
    // 7/8's group at t (heads 0, 0.4, 0.8 of 1.4 s), a millisecond early
    // counting as the next.
    gOf = { |t| var p = (t + 0.001).mod(1.4); if(p < 0.4) { 0 } { if(p < 0.8) { 1 } { 2 } } };
    x = readsOf.(\plays, { |t| t.mod(2) });
    ok.("Where it plays: every grain reads where the loop is as it starts",
        (x.size > 20) and: { x.every { |p| (((p[1] - p[2]) + 1).mod(2) - 1).abs < 0.001 } },
        x.keep(4).round(0.001).asString);
    x = readsOf.(\repeatGroups, { |t| [0.02, 0.43, 0.8][gOf.(t)] });
    ok.("Repeat: every grain reads its group's head on its note (0.02, 0.43, 0.8), those on a head too",
        (x.size > 20) and: { x.every { |p| (p[1] - p[2]).abs < 0.001 } }
            and: { [0.4, 0.8, 1.4, 1.8, 2.2].every { |h| x.any { |p| (p[0] - h).abs < 0.001 } } },
        x.reject { |p| (p[1] - p[2]).abs < 0.001 }.keep(4).round(0.001).asString);
    ok.("...still on the grid (every 0.1 s)", x.every { |p| ((p[0] / 0.1) - (p[0] / 0.1).round).abs < (2 / sr / 0.1) },
        x.collect(_[0]).keep(6).round(0.0001).asString);
    x = readsOf.(\repeatPos, { |t| [0.02, 0.43, 0.8][gOf.(t)] + 0.35 });
    ok.("...plus Position (0.25 of 1.4 s)", (x.size > 20) and: { x.every { |p| (p[1] - p[2]).abs < 0.001 } },
        x.reject { |p| (p[1] - p[2]).abs < 0.001 }.keep(4).round(0.001).asString);
    x = readsOf.(\repeatBeats, { |t| ((t + 0.001) / 0.25).floor.mod(8) * 0.25 });
    ok.("...with no groups, its beat's head (two grains a beat, both from it)",
        (x.size > 20) and: { x.every { |p| (p[1] - p[2]).abs < 0.001 } },
        x.reject { |p| (p[1] - p[2]).abs < 0.001 }.keep(4).round(0.001).asString);
    x = readsOf.(\repeatTone, { |t| [0.02, 0.43, 0.8][gOf.(t)] + LooperSynthDefs.repeatInto });
    ok.("...in the pulsars (110 Hz, 4.5 ms grains): every pulsaret of a group the same, 30 ms into its note",
        (x.size > 200) and: { x.every { |p| (p[1] - p[2]).abs < 0.001 } },
        x.size.asString ++ " " ++ x.reject { |p| (p[1] - p[2]).abs < 0.001 }.keep(4).round(0.001).asString);
    x = oddOffsets.collect { |off, i| readsOf.((\repeatOdd ++ i).asSymbol, { |t|
        var p = ((t - off) + 0.001).mod(1.4); [0.1, 0.5, 0.9][if(p < 0.4) { 0 } { if(p < 0.8) { 1 } { 2 } }] }) };
    ok.("...a downbeat at no round time (0.123457, 0.0731, 0.31416, 0.05555 s): a grain on every group's head, each reading its group's note",
        x.every { |c, i| (c.size > 20) and: { c.every { |p| (p[1] - p[2]).abs < 0.001 } }
            and: { [0.4, 0.8, 1.4, 1.8, 2.2].every { |h| c.any { |p| (p[0] - (h + oddOffsets[i])).abs < 0.001 } } } },
        x.collect { |c| c.reject { |p| (p[1] - p[2]).abs < 0.001 }.keep(2).round(0.0001) }.asString
            ++ " grains " ++ x.collect(_.size).asString);
    x = oddOffsets.collect { |off, i| readsOf.((\repeatOddBeats ++ i).asSymbol, { |t|
        ((((t - off) + 0.001) / 0.25).floor * 0.25) + off }) };
    ok.("...and with no groups, every grain its beat's head",
        x.every { |c| (c.size > 20) and: { c.every { |p| (((p[1] - p[2]) + 1).mod(2) - 1).abs < 0.001 } } },
        x.collect { |c| c.reject { |p| (((p[1] - p[2]) + 1).mod(2) - 1).abs < 0.001 }.keep(2).round(0.0001) }.asString);
    "-- the grid's pulses as the grid changes".postln;
    // A case's grain starts (s): each adds 1 on the right side.
    gaps = { |label| var r = chan.(idx.(label), 1), out = List.new;
        (1 .. (r.size - 1)).do { |f| if((r[f] - r[f - 1]) > 0.5) { out.add((f - refAt) / sr) } };
        out.asArray };
    x = gaps.(\passage);
    lens = x.differentiate.drop(1);
    // Rate crosses 0.5 half way (1.5 s): the grid's last pulse before it,
    // the glide's first after. (Not `n`: the frames every read needs.)
    handAt = x.detectIndex { |t| t > 1.5 };
    ok.("the passage: one grain a pulse through the last doubling and the hand-over, never two within 40 ms",
        (x.size > 30) and: { lens.every { |d| d > 0.04 } }, lens.round(0.0001).asString);
    ok.("...the grid every 0.1 s up to it, the glide's first pulse half that after the grid's last (one more doubling)",
        handAt.notNil and: { lens.keep(handAt - 1).every { |d| (d - 0.1).abs < (2 / sr) } }
            and: { ((x[handAt] - x[handAt - 1]) - 0.05).abs < 0.001 },
        (handAt !? { [lens.keep(handAt - 1).round(0.0001), (x[handAt] - x[handAt - 1]).round(0.0001)] }).asString);
    x = gaps.(\perBeat);
    lens = x.differentiate.drop(1);
    ok.("Per beat from 1 to 4 a second in: no burst, every pulse on its grid (0.25 s, then 0.0625)",
        (x.size > 20) and: { x.every { |t| var p = if(t < 1.0) { 0.25 } { 0.0625 }; ((t / p) - (t / p).round).abs < (2 / sr / p) } }
            and: { lens.every { |d| d > 0.06 } },
        lens.round(0.0001).asString);
    "-- Shuffle and the accent".postln;
    x = readsOf.(\shuffleGrid, { |t| marks[(t.mod(2) / 0.125).floor.asInteger] });
    ok.("Shuffle: every grain reads its pulse's note from the table",
        (x.size > 20) and: { x.every { |p| (p[1] - p[2]).abs < 0.001 } },
        x.reject { |p| (p[1] - p[2]).abs < 0.001 }.keep(4).round(0.001).asString);
    // (From 2.1 s: the first pass has no grain on the loop's start.)
    ok.("...and the next pass the same notes in the same order",
        x.select { |p| p[0] >= 2.1 }.every { |p| x.any { |q| (((q[0] + 2) - p[0]).abs < 0.001) and: { (q[1] - p[1]).abs < 0.001 } } }
            and: { x.count { |p| p[0] >= 2.1 } > 4 }, x.size.asString);
    x = readsOf.(\shuffleGroups, { |t| marks[gOf.(t)] });
    ok.("...with Groups, its group's note", (x.size >= 6) and: { x.every { |p| (p[1] - p[2]).abs < 0.001 } },
        x.round(0.001).asString);
    x = readsOf.(\shuffleDoubled, { |t| marks[(t.mod(2) / 0.25).floor.asInteger] });
    ok.("...doubled by Rate (a grain every 0.125 s): each beat's note twice (still its pulse of the Per beat grid)",
        (x.size > 20) and: { x.every { |p| (p[1] - p[2]).abs < 0.001 } },
        x.reject { |p| (p[1] - p[2]).abs < 0.001 }.keep(4).round(0.001).asString);
    // The accent: each grain's level, the right side at its start.
    x = { var r = chan.(idx.(\accent), 1), out = List.new;
        (1 .. (r.size - 3)).do { |f| if((r[f] > 0.2) and: { r[f - 1] <= 0.2 }) { out.add([(f - refAt) / sr, r[f + 2]]) } };
        out.asArray }.value;
    want = { |t| var p = (t + 0.001).mod(1.4), g = gOf.(t), head = [0, 0.4, 0.8][g], len = [0.4, 0.4, 0.6][g];
        1 - (0.5 * ((p - head) / len)) };
    ok.("Accent 0.5: each grain 1 - 0.5 x where it starts in its group (1, 0.875, 0.75, 0.625; 1, 0.917 ... in the three)",
        (x.size > 20) and: { x.every { |p| (p[1] - want.(p[0])).abs < 0.005 } },
        x.keep(8).collect { |p| [p[0].round(0.001), p[1].round(0.001), want.(p[0]).round(0.001)] }.asString);
    [osc, wav, src, ramp].do { |f| if(File.exists(f)) { File.delete(f) } };
    File.delete(tmp);
    "".postln;
    if(fail == 0) { ("NRT GRAIN CLOCK PASSED — " ++ pass ++ " checks").postln; 0.exit } {
        ("NRT GRAIN CLOCK FAILED — " ++ fail ++ " of " ++ (pass + fail)).postln;
        fails.do { |f| ("  " ++ f).postln };
        1.exit;
    };
};
)
