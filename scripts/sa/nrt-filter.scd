// megalooper — the Envelope Filter's LFO and steps on the loop's grid and
// its Key (MegaSAFx.filterLfo, filterStepped, gridControls, filter), heard
// offline.
//
//     sclang scripts/sa/nrt-filter.scd
//
// The steps: a probe of MegaSAFx.filterStepped writes the stepped cutoff
// (as a note) in nine cases, every step checked at its note from 4 ms after
// its line to 4 ms before the next: on the groups, a few of them again and
// again or one each through the loop, starting again where the loop does;
// quarters in 7/8 (each bar's last half a quarter); the bars of 7+7+7+8
// twice; an overdub's bar 1; Step Amt; Glide; In key; no loop moving.
//
// The LFO: a probe of MegaSAFx.filterLfo writes the LFO alone to an output
// channel of its own, one a case, Ramp Up (it drops from its top to its
// bottom where a cycle starts) unless the case says. A synth writes a loop's
// phase (seconds, wrapping at its length) to a control bus of the case's own
// from 0.05 s, as the Looper's engine does, and the case's grid is the one
// MegaSAFx.gridControls makes from a reading:
//
//   7/8, two bars of eighths at 0.25 s (a quarter, \beatDur, 0.5 s; the
//   loop 3.5 s), the groups 2+2+3:
//     quarter   Sync 1/4: a cycle every half second from bar 1
//     dotted    1/4 D: every 0.75 s, starting again where the loop does
//     groups    Groups: at 0, 0.5, 1 and 1.75, 2.25, 2.75 s
//     bar       1 bar: at 0 and 1.75 s
//     twoBars   2 bars, and loop   Loop: once a loop
//     shifted   Groups, the reading an overdub's with its bar 1 0.25 s in
//     square    Groups, Square: open (its top) from each group's head
//     free      Free at 2 Hz: every half second whatever the grid
//     stopped   Groups, no loop moving: counted from its own start
//   7+7+7+8 (eighths at 0.125 s; the loop 3.625 s):
//     uneven    1 bar: at 0, 0.875, 1.75 and 2.625 s
//
// A cycle's start is read on the control blocks (the probe's K2A reaches
// each block's value at its last frame), so a start is placed within a
// block, 1.3 ms; the checks allow 3.
//
// The Key: MegaSAFx's own device on a bus of its own, switched on, low-pass
// at 200 Hz, the envelope opening it four octaves, no LFO, on a steady noise
// at -30 dBFS. Its key, a chain's bus (\keyBuses, the drums' place), holds a
// burst every half second, from 0.05 s. How far it opens: its output's
// level just after each burst (5 to 45 ms) against a quarter of a second
// later, over three seconds' bursts:
//
//   itself     Key Itself: the steady noise holds it steady
//   kick       Key Drums, bursts of 60 Hz: it opens on each
//   highs      Key Drums, bursts of noise above 3 kHz: it opens on each
//   highsCut   the same with Key Filter at 100 Hz: the key's lows only,
//              nearly nothing
//
// The types after Morph (2026-12-16), MegaSAFx's own device again, envelope
// and LFO off: Vowel, Ladder and Comb finite and under full scale at 18 kHz
// and 30 Hz, Res and Drive 100 %, on full-scale noise; each within 5 dB of
// the Low-pass on a plucked saw; the Vowel's formants where its vowel puts
// them (a at 800 Hz, i at 3200); the Ladder's Drive dirtying a sine (its
// third harmonic) without making it louder; the Comb ringing on the key's
// note: the nearest semitone with no key, the lower on a tie, in the key's
// tuning.
//
// Four renders (scsynth -N on a far port), the noise seeded; megalooper, if
// it runs, is not touched. Exits 0 if every check passed, 1 otherwise.
(
var sr = 48000, block = 64;
var tmp = PathName.tmp +/+ "megalooper-nrt-filter-" ++ thisProcess.pid;
var osc = tmp +/+ "filter.osc", wav = tmp +/+ "filter.wav";
var pass = 0, fail = 0, fails = List.new;
var ok = { |label, cond, detail|
    if(cond == true) { pass = pass + 1; ("  ok    " ++ label).postln } {
        fail = fail + 1;
        fails.add(label ++ (detail !? { |d| " — " ++ d } ? ""));
        ("  FAIL  " ++ label ++ (detail !? { |d| " — " ++ d } ? "")).postln;
    };
};
var render = { |score, chans, dur|
    var cmd, said, sf, data;
    Score(score.sort { |a, b| a[0] <= b[0] } ++ [[dur, [\c_set, 0, 0]]]).writeOSCFile(osc);
    cmd = "perl -e 'alarm shift; exec @ARGV' 120 " ++ MegaSAPlugins.scsynthPath.shellQuote ++ " -u " ++ (58500 + 200.rand)
        ++ " -m 65536 -N " ++ osc.shellQuote ++ " _ " ++ wav.shellQuote ++ " " ++ sr ++ " WAV float -o " ++ chans
        ++ " -i 0 2>&1";
    said = cmd.unixCmdGetStdOut;
    sf = SoundFile.openRead(wav);
    if(sf.isNil) {
        ("  FAIL  the render: " ++ said.split($\n).reject(_.isEmpty).keep(-4).join(" | ")).postln;
        nil
    } {
        data = FloatArray.newClear(sf.numFrames * chans);
        sf.readData(data);
        sf.close;
        [osc, wav].do { |f| if(File.exists(f)) { File.delete(f) } };
        data
    }
};
var seven = (numerator: 7, denominator: 8, tau: 0.25, sub: 1, k: 2, loopDur: 3.5, bpm: 120);
var uneven = (numerator: 7, denominator: 8, tau: 0.125, sub: 1, k: 4, bars: [7, 7, 7, 8], loopDur: 3.625, bpm: 240);
// [label, the reading, Sync, the wave (4 Ramp Up, 3 Square), the loop moves,
// the cycle starts expected (seconds from the phase's start) or nil].
var lfoCases = [
    [\quarter, seven, 1, 4, true, [0.5, 1, 1.5, 2, 2.5, 3, 3.5, 4, 4.5]],
    [\dotted, seven, 1.5, 4, true, [0.75, 1.5, 2.25, 3, 3.5, 4.25]],
    [\groups, seven, 101, 4, true, [0.5, 1, 1.75, 2.25, 2.75, 3.5, 4, 4.5]],
    [\bar, seven, 102, 4, true, [1.75, 3.5]],
    [\twoBars, seven, 103, 4, true, [3.5]],
    [\loop, seven, 104, 4, true, [3.5]],
    [\shifted, seven.copy.put(\downbeatPhase, 0.25), 101, 4, true, [0.25, 0.75, 1.25, 2, 2.5, 3, 3.75, 4.25]],
    [\square, seven, 101, 3, true, nil],
    [\free, seven, 0, 4, true, nil],
    [\stopped, seven, 101, 4, false, [0.5, 1, 1.75, 2.25, 2.75, 3.5, 4, 4.5]],
    [\uneven, uneven, 102, 4, true, [0.875, 1.75, 2.625, 3.625, 4.5]]
];
var lfoDur = 4.75, t0 = 0.05;
var probeDef = SynthDef(\nrtFilterLfo, { |out| Out.ar(out, K2A.ar(MegaSAFx.filterLfo)) });
var phaseDef = SynthDef(\nrtFilterPhase, { |out, loopSecs = 1| Out.kr(out, Sweep.kr(0, 1).mod(loopSecs)) });
var srcDef = SynthDef(\nrtFilterSrc, { |bus, amp = 0.1| var sig = WhiteNoise.ar * amp; Out.ar(bus, [sig, sig]) });
var keyDef = SynthDef(\nrtFilterKey, { |bus, amp = 1, highs = 0|
    var env = Decay2.ar(Impulse.ar(2), 0.002, 0.04);
    var sig = Select.ar(highs, [SinOsc.ar(60), HPF.ar(HPF.ar(WhiteNoise.ar, 3000), 3000)]) * env * amp;
    Out.ar(bus, [sig, sig]);
});
var tapDef = SynthDef(\nrtFilterTap, { |bus, out| Out.ar(out, In.ar(bus, 1)) });
// The server's random numbers seeded before any noise, so a render is the
// render before (as nrt-grains.scd's).
var seedDef = SynthDef(\nrtFilterSeed, { RandSeed.ir(1, 1); FreeSelf.kr(Impulse.kr(0)) });
var score, data, chans, kr, starts, near, x;

File.mkdir(tmp);
"== the Envelope Filter's LFO on the loop's grid ==".postln;
chans = lfoCases.size;
score = [[0.0, [\d_recv, probeDef.asBytes]], [0.0, [\d_recv, phaseDef.asBytes]]];
lfoCases.do { |c, i|
    var bus = 50 + i, grid = MegaSAFx.gridControls(c[1]);
    var beatDur = 60 / c[1][\bpm];
    if(c[4]) { score = score.add([t0, [\s_new, \nrtFilterPhase, 9000 + i, 0, 0, \out, bus, \loopSecs, c[1][\loopDur]]]) };
    score = score.add([t0, ([\s_new, \nrtFilterLfo, 10000 + i, 1, 0, \out, i,
        \filterLfoBeats, c[2], \filterLfoWave, c[3], \filterLfoHz, 2, \beatDur, beatDur,
        \phaseBus, if(c[4]) { bus } { -1 }] ++ grid).asOSCArgArray]);
    score = score.add([lfoDur - 0.05, [\n_free, 10000 + i] ++ if(c[4]) { [9000 + i] } { [] }]);
};
data = render.(score, chans, lfoDur);
if(data.isNil) { "NRT FILTER FAILED — no render".postln; 1.exit };
ok.("every render is finite", data.every { |v| v.isNaN.not and: { v.abs < inf } });
// Case i's LFO at each block's end, from the phase's start: [time, value].
kr = { |i|
    var n = (data.size / chans).asInteger, first = (t0 * sr / block).ceil.asInteger;
    (first .. (n div: block) - 1).collect { |b| [((b * block) / sr) - t0, data[(((b * block) + block - 1) * chans) + i]] }
};
// Where a cycle starts: the LFO dropping by more than one (Ramp Up, top to
// bottom), at the block it lands in.
starts = { |i|
    var xs = kr.(i), out = List.new;
    xs.doAdjacentPairs { |a, b| if((a[1] - b[1]) > 1) { out.add(b[0] - (block / sr)) } };
    out.asArray
};
// Every expected start found within 3 ms, and nothing else.
near = { |got, want| (got.size == want.size) and: { got.every { |g, j| (g - want[j]).abs < 0.003 } } };
lfoCases.do { |c, i|
    c[5] !? { |want|
        var got = starts.(i);
        ok.(c[0] ++ ": a cycle starts at " ++ want.collect(_.asString).join(", ") ++ " s",
            near.(got, want), got.collect { |g| g.round(0.001) }.asString);
    };
};
// Square on the groups: its top (+1) from each group's head, its bottom
// from half way: the first group (0..0.5 s) up to 0.25 s, the third, of
// three eighths (1..1.75 s), up to 1.375 s.
x = kr.(lfoCases.detectIndex { |c| c[0] == \square });
ok.("square, on the groups: open from each group's head, shut from its middle",
    x.select { |p| (p[0] > 0.05) and: { p[0] < 0.2 } }.every { |p| p[1] > 0.99 }
        and: { x.select { |p| (p[0] > 0.3) and: { p[0] < 0.45 } }.every { |p| p[1] < -0.99 } }
        and: { x.select { |p| (p[0] > 1.05) and: { p[0] < 1.3 } }.every { |p| p[1] > 0.99 } }
        and: { x.select { |p| (p[0] > 1.45) and: { p[0] < 1.7 } }.every { |p| p[1] < -0.99 } },
    x.select { |p| (p[0] > 0) and: { p[0] < 0.5 } }.collect { |p| p[1].round(0.01) }.keep(12).asString);
// Free at 2 Hz: a ramp every half second, wherever it started.
x = starts.(lfoCases.detectIndex { |c| c[0] == \free });
ok.("free at 2 Hz: a cycle every half second, wherever the grid is",
    (x.size >= 8) and: { x.differentiate.drop(1).every { |d| (d - 0.5).abs < 0.003 } }, x.round(0.001).asString);

"== the Envelope Filter's steps ==".postln;
{
    // A probe of MegaSAFx.filterStepped writes the stepped cutoff as a MIDI
    // note (Frequency 440 Hz: 69), one channel a case. [label, the reading,
    // Sync, Steps, the values (the rest 30, which no case should reach),
    // Glide, Step Amt, In key (a key or nil), the loop moves, and what it
    // should be: [from, to, note] over each stretch, seconds from the
    // phase's start]. 7/8 at 120 (a quarter 0.5 s; groups 2+2+3: 0.5, 0.5,
    // 0.75 s; the loop two bars, 3.5 s); 7+7+7+8 twice at 240 (bars 0.875
    // and 1 s; the loop 7.25 s).
    var unevenTwice = uneven.copy.put(\k, 8).put(\bars, [7, 7, 7, 8, 7, 7, 7, 8]).put(\loopDur, 7.25);
    var ramp = (0 .. 15);
    var minorPent = (root: 4, pcs: [2, 4, 7, 9, 11], cents: 26);
    var stepCases = [
        [\groups3, seven, 101, 3, [0, 12, 7], 0, 1, nil, true,
            [[0, 0.5, 69], [0.5, 1, 81], [1, 1.75, 76], [1.75, 2.25, 69], [2.25, 2.75, 81], [2.75, 3.5, 76], [3.5, 4, 69]]],
        [\groupsLoop, seven, 101, 16, ramp, 0, 1, nil, true,
            [[0, 0.5, 69], [0.5, 1, 70], [1, 1.75, 71], [1.75, 2.25, 72], [2.25, 2.75, 73], [2.75, 3.5, 74], [3.5, 4, 69]]],
        [\quarters, seven, 1, 16, ramp, 0, 1, nil, true,
            [[0, 0.5, 69], [0.5, 1, 70], [1, 1.5, 71], [1.5, 1.75, 72], [1.75, 2.25, 73], [2.25, 2.75, 74],
                [2.75, 3.25, 75], [3.25, 3.5, 76], [3.5, 4, 69]]],
        [\barsUneven, unevenTwice, 102, 16, ramp, 0, 1, nil, true,
            [[0, 0.875, 69], [0.875, 1.75, 70], [1.75, 2.625, 71], [2.625, 3.625, 72], [3.625, 4.5, 73],
                [4.5, 5.375, 74], [5.375, 6.25, 75], [6.25, 7.25, 76], [7.25, 7.6, 69]]],
        [\shifted, seven.copy.put(\downbeatPhase, 0.25), 101, 16, ramp, 0, 1, nil, true,
            [[0, 0.25, 74], [0.25, 0.75, 69], [0.75, 1.25, 70], [1.25, 2, 71], [2, 2.5, 72]]],
        [\amount, seven, 101, 3, [0, 12, 7], 0, 0.5, nil, true, [[0, 0.5, 69], [0.5, 1, 75], [1, 1.75, 72.5]]],
        [\glide, seven, 101, 3, [0, 12, 7], 0.5, 1, nil, true, [[0.05, 0.5, 69], [0.75, 1, 81], [1.375, 1.75, 76]]],
        // E minor pentatonic, 26 cents sharp: A (69) is in it; A# (70) and
        // D# (75) halfway between two of its notes go to the lower; C (72)
        // to B; G# (68) to G.
        [\inKey, seven, 101, 5, [0, 1, 3, 6, -1], 0, 1, minorPent, true,
            [[0, 0.5, 69.26], [0.5, 1, 69.26], [1, 1.75, 71.26], [1.75, 2.25, 74.26], [2.25, 2.75, 67.26]]],
        [\stopped, seven, 101, 3, [0, 12, 7], 0, 1, nil, false,
            [[0, 0.5, 69], [0.5, 1, 81], [1, 1.75, 76], [1.75, 2.25, 69], [2.25, 2.75, 81]]]
    ];
    var stepDur = 7.75;
    var stepDef = SynthDef(\nrtFilterSteps, { |out| Out.ar(out, K2A.ar(MegaSAFx.filterStepped.cpsmidi)) });
    var at, worst;
    chans = stepCases.size;
    score = [[0.0, [\d_recv, stepDef.asBytes]], [0.0, [\d_recv, phaseDef.asBytes]]];
    stepCases.do { |c, i|
        var bus = 50 + i, values = (c[4] ++ (30 ! 16)).keep(16);
        if(c[8]) { score = score.add([t0, [\s_new, \nrtFilterPhase, 9000 + i, 0, 0, \out, bus, \loopSecs, c[1][\loopDur]]]) };
        score = score.add([t0, ([\s_new, \nrtFilterSteps, 10000 + i, 1, 0, \out, i,
            \filterFreq, 440, \filterStepSync, c[2], \filterStepCount, c[3], \filterStepGlide, c[5],
            \filterStepAmount, c[6], \filterStepKey, c[7].notNil.binaryValue, \beatDur, 60 / c[1][\bpm],
            \phaseBus, if(c[8]) { bus } { -1 }]
            ++ MegaSAFx.filterStepNames.collect { |n, k| [n, values[k]] }.flatten
            ++ MegaSAFx.gridControls(c[1]) ++ MegaSAFx.keyControls(c[7])).asOSCArgArray]);
        score = score.add([stepDur - 0.05, [\n_free, 10000 + i] ++ if(c[8]) { [9000 + i] } { [] }]);
    };
    data = render.(score, chans, stepDur);
    if(data.isNil) { "NRT FILTER FAILED — no render".postln; 1.exit };
    ok.("every steps render is finite", data.every { |v| v.isNaN.not and: { v.abs < inf } });
    // A case's note over a stretch, 4 ms in from each end (a step placed
    // more than 4 ms off its line fails): every block's value.
    at = { |i, a, b| kr.(i).select { |p| (p[0] > (a + 0.004)) and: { p[0] < (b - 0.004) } }.collect(_[1]) };
    stepCases.do { |c, i|
        if(c[0] != \glide) {
            worst = c[9].collect { |w| at.(i, w[0], w[1]).collect { |v| (v - w[2]).abs }.maxItem ? 99 }.maxItem;
            ok.(c[0] ++ ": every step on its line, at its note (" ++ c[9].collect(_[2]).join(", ") ++ ")",
                worst < 0.02, "off by up to " ++ worst.round(0.001) ++ " st");
        };
    };
    // Glide 50 %: into step 2 (0.5 to 1 s) over its first quarter second, a
    // straight line, so half way at 0.625; there from 0.75. Its third step
    // (0.75 s long) slides 0.375 s.
    x = stepCases.detectIndex { |c| c[0] == \glide };
    worst = at.(x, 0.615, 0.635);
    ok.("glide 50 %: half way into the next step a quarter of it in (75 at 0.625 s)",
        worst.notEmpty and: { worst.every { |v| (v - 75).abs < 0.6 } }, worst.round(0.01).asString);
    worst = stepCases[x][9].collect { |w| at.(x, w[0], w[1]).collect { |v| (v - w[2]).abs }.maxItem ? 99 }.maxItem;
    ok.("...and at each step's note once its slide is done", worst < 0.02, "off by up to " ++ worst.round(0.001) ++ " st");
}.value;

"== the Envelope Filter's Key ==".postln;
{
    var dur = 3.4;
    // [label, Key, Key Filter, the key: 0 bursts of 60 Hz, 1 of highs].
    var keyCases = [[\itself, 0, 20000, 0], [\kick, 4, 20000, 0], [\highs, 4, 20000, 1], [\highsCut, 4, 100, 1]];
    var level = { |i, at, len|
        var xs = ((at * sr).asInteger .. ((at + len) * sr).asInteger).collect { |f| data[(f * keyCases.size) + i] };
        (xs.squared.sum / xs.size).sqrt
    };
    var swing = { |i|
        var bursts = (0 .. 5).collect { |k| 0.05 + 0.5 + (k * 0.5) };
        (bursts.collect { |b| level.(i, b + 0.005, 0.04) }.mean.max(1e-9) /
            bursts.collect { |b| level.(i, b + 0.25, 0.04) }.mean.max(1e-9)).ampdb
    };
    var sw;
    score = [[0.0, [\d_recv, srcDef.asBytes]], [0.0, [\d_recv, keyDef.asBytes]], [0.0, [\d_recv, tapDef.asBytes]],
        [0.0, [\d_recv, MegaSAFx.deviceDef(\filter).asBytes]], [0.0, [\d_recv, seedDef.asBytes]],
        [0.01, [\s_new, \nrtFilterSeed, 8999, 0, 0]]];
    keyCases.do { |c, i|
        var bus = 100 + (i * 2), keyBus = 400 + (i * 2), base = 10000 + (i * 10);
        score = score ++ [
            [0.05, [\s_new, \nrtFilterKey, base + 4, 1, 0, \bus, keyBus, \highs, c[3]]],
            [0.05, [\s_new, \nrtFilterSrc, base, 1, 0, \bus, bus, \amp, -30.dbamp]],
            [0.05, ([\s_new, MegaSAFx.deviceDefName(\filter), base + 2, 3, base, \bus, bus, \filterOn, 1,
                \filterType, 0, \filterFreq, 200, \filterRes, 0, \filterEnvAmount, 1, \filterSense, 3,
                \filterRelease, 0.05, \filterLfoAmount, 0, \filterKey, c[1], \filterKeyFilter, c[2],
                \keyBuses, [90, 90, 90, keyBus, 90, 90]]).asOSCArgArray],
            [0.05, [\s_new, \nrtFilterTap, base + 3, 3, base + 2, \bus, bus, \out, i]],
            [dur - 0.05, [\n_free, base, base + 2, base + 3, base + 4]]
        ];
    };
    data = render.(score, keyCases.size, dur);
    if(data.isNil) { "NRT FILTER FAILED — no render".postln; 1.exit };
    ok.("every render is finite", data.every { |v| v.isNaN.not and: { v.abs < inf } });
    sw = keyCases.collect { |c, i| swing.(i) };
    ("  (after the bursts: " ++ keyCases.collect { |c, i| c[0] ++ " " ++ sw[i].round(0.1) ++ " dB" }.join(", ") ++ ")").postln;
    ok.("Key Itself on a steady noise: no louder after the key's bursts (within 2 dB)", sw[0].abs < 2,
        sw[0].round(0.1).asString ++ " dB");
    // Noise low-passed at 200 Hz against 3.2 kHz is 12 dB; the envelope
    // falls from its top over the 40 ms (measured 2026-12-15: 9.7 and 9.3).
    ok.("Key Drums, bursts of 60 Hz: it opens on each (over 6 dB)", sw[1] > 6, sw[1].round(0.1).asString ++ " dB");
    ok.("Key Drums, bursts of highs: it opens on each (over 6 dB)", sw[2] > 6, sw[2].round(0.1).asString ++ " dB");
    ok.("...with Key Filter at 100 Hz, the key's lows only: under a third of that",
        sw[3] < (sw[2] / 3), sw[3].round(0.1).asString ++ " dB against " ++ sw[2].round(0.1));
}.value;

"== the Envelope Filter's Vowel, Ladder and Comb ==".postln;
{
    var dur = 2.5;
    // [label, Type, Frequency, Res, Drive, the source (0 pink noise at about
    // -20 dBFS, 1 a plucked saw at 110 Hz twice a second, 2 a sine at 110 Hz
    // at -12 dBFS, 3 white noise at full scale), the key (nil: none heard)].
    var cpcMajor = (root: 0, pcs: [0, 2, 4, 5, 7, 9, 11], cents: 0);
    var minorPent = (root: 4, pcs: [2, 4, 7, 9, 11], cents: 26);
    var typeCases = [
        [\lowPluck, 0, 311, 0.307884, 0.4, 1, nil],
        [\vowelPluck, 5, 311, 0.307884, 0.4, 1, nil],
        [\ladderPluck, 6, 311, 0.307884, 0.4, 1, nil],
        [\combPluck, 7, 311, 0.307884, 0.4, 1, nil],
        [\vowelU, 5, 200, 0.307884, 0.4, 0, nil],
        [\vowelA, 5, 800, 0.307884, 0.4, 0, nil],
        [\vowelI, 5, 3200, 0.307884, 0.4, 0, nil],
        [\drive0, 6, 2000, 0.307884, 0, 2, nil],
        [\drive100, 6, 2000, 0.307884, 1, 2, nil],
        [\combNoKey, 7, 450, 1, 0.4, 3, nil],
        [\combInKey, 7, 466.164, 1, 0.4, 3, cpcMajor],
        [\combTuned, 7, 440, 1, 0.4, 3, minorPent]
    ] ++ [5, 6, 7].collect { |t| [[\vowelTop, \ladderTop, \combTop][t - 5], t, 18000, 1, 1, 3, nil] }
      ++ [5, 6, 7].collect { |t| [[\vowelBottom, \ladderBottom, \combBottom][t - 5], t, 30, 1, 1, 3, nil] };
    // Each case three channels: the device's output, and it through a band
    // at 650 Hz (a's first formant) and at 1870 Hz (i's second).
    var bandDef = SynthDef(\nrtFilterBands, { |bus, out|
        var sig = In.ar(bus, 1);
        Out.ar(out, [sig, BPF.ar(BPF.ar(sig, 650, 0.15), 650, 0.15), BPF.ar(BPF.ar(sig, 1870, 0.08), 1870, 0.08)]);
    });
    var typeSrcDef = SynthDef(\nrtFilterTypeSrc, { |bus, kind = 0|
        var pluck = LPF.ar(Saw.ar(110), 3000) * Decay2.ar(Impulse.ar(2), 0.003, 0.35) * 0.5;
        var sig = Select.ar(kind, [PinkNoise.ar * 0.4, pluck, SinOsc.ar(110) * -12.dbamp, WhiteNoise.ar]);
        Out.ar(bus, [sig, sig]);
    });
    var n = typeCases.size, chans = n * 3;
    var idx = { |label| typeCases.detectIndex { |c| c[0] == label } };
    var series = { |i, k, from = 0.5, to = 2.4|
        ((from * sr).asInteger .. (to * sr).asInteger - 1).collect { |f| data[(f * chans) + (i * 3) + k] }
    };
    var rms = { |i, k = 0| var xs = series.(i, k); (xs.squared.sum / xs.size).sqrt.ampdb };
    // A harmonic of 110 Hz, its level in dB, by a DFT over a second.
    var partial = { |i, hz|
        var xs = series.(i, 0, 1, 2), re = 0, im = 0;
        xs.do { |v, k| re = re + (v * cos(2pi * hz * k / sr)); im = im + (v * sin(2pi * hz * k / sr)) };
        ((re.squared + im.squared).sqrt * 2 / xs.size).ampdb
    };
    // The comb's pitch: the lag (60 to 160 samples, 300 to 800 Hz, short of
    // two periods: a period between two samples can make the second the
    // best) where its output is most like itself, between samples by a
    // parabola.
    var pitch = { |i|
        var xs = series.(i, 0, 1, 1.25), ac, best, a, b, c;
        ac = (60 .. 160).collect { |lag| var acc = 0; (0 .. xs.size - lag - 1).do { |k| acc = acc + (xs[k] * xs[k + lag]) }; acc };
        best = ac.maxIndex;
        if((best > 0) and: { best < (ac.size - 1) }) {
            a = ac[best - 1]; b = ac[best]; c = ac[best + 1];
            sr / (best + 60 + ((a - c) / (2 * (a - (2 * b) + c))))
        } { sr / (best + 60) }
    };
    var lv, x, y, h3;
    score = [[0.0, [\d_recv, typeSrcDef.asBytes]], [0.0, [\d_recv, bandDef.asBytes]],
        [0.0, [\d_recv, MegaSAFx.deviceDef(\filter).asBytes]], [0.0, [\d_recv, seedDef.asBytes]],
        [0.01, [\s_new, \nrtFilterSeed, 8999, 0, 0]]];
    typeCases.do { |c, i|
        // Private buses past the outputs (an output channel is a bus too).
        var bus = chans + 64 + (i * 2), base = 20000 + (i * 10);
        score = score ++ [
            [0.05, [\s_new, \nrtFilterTypeSrc, base, 1, 0, \bus, bus, \kind, c[5]]],
            [0.05, ([\s_new, MegaSAFx.deviceDefName(\filter), base + 2, 3, base, \bus, bus, \filterOn, 1,
                \filterType, c[1], \filterFreq, c[2], \filterRes, c[3], \filterDrive, c[4],
                \filterEnvAmount, 0, \filterLfoAmount, 0, \keyBuses, [90, 90, 90, 90, 90, 90]]
                ++ MegaSAFx.keyControls(c[6])).asOSCArgArray],
            [0.05, [\s_new, \nrtFilterBands, base + 3, 3, base + 2, \bus, bus, \out, i * 3]],
            [dur - 0.05, [\n_free, base, base + 2, base + 3]]
        ];
    };
    data = render.(score, chans, dur);
    if(data.isNil) { "NRT FILTER FAILED — no render".postln; 1.exit };
    ok.("every render is finite", data.every { |v| v.isNaN.not and: { v.abs < inf } });
    [\vowelTop, \ladderTop, \combTop, \vowelBottom, \ladderBottom, \combBottom].do { |label|
        lv = rms.(idx.(label));
        ok.(label ++ ": at Res and Drive 100 % on full-scale noise, it sounds and stays under full scale",
            (lv > -60) and: { series.(idx.(label), 0, 0.05, dur - 0.1).every { |v| v.abs <= 1 } }, lv.round(0.1).asString ++ " dB");
    };
    // About as loud as the Low-pass at the defaults on a plucked note
    // (measured 2026-12-16: Vowel -1.5, Ladder +0.1, Comb -3.7 dB).
    lv = rms.(idx.(\lowPluck));
    [\vowelPluck, \ladderPluck, \combPluck].do { |label|
        x = rms.(idx.(label)) - lv;
        ok.(label ++ ": within 5 dB of the Low-pass on a plucked note", x.abs < 5, x.round(0.1).asString ++ " dB");
    };
    // Vowel on noise: a's first formant (650 Hz) only at a, i's second
    // (1870 Hz) only at i, each 6 dB over the other two vowels'.
    x = [\vowelU, \vowelA, \vowelI].collect { |label| rms.(idx.(label), 1) };
    y = [\vowelU, \vowelA, \vowelI].collect { |label| rms.(idx.(label), 2) };
    ("  (650 Hz: u, a, i " ++ x.round(0.1) ++ " dB; 1870 Hz: " ++ y.round(0.1) ++ " dB)").postln;
    ok.("Vowel at 800 Hz is a: its first formant, 650 Hz, 6 dB over u's and i's", (x[1] - x[0] > 6) and: { x[1] - x[2] > 6 });
    ok.("Vowel at 3200 Hz is i: its second formant, 1870 Hz, 6 dB over u's and a's", (y[2] - y[0] > 6) and: { y[2] - y[1] > 6 });
    // Ladder, a sine at 110 Hz under a 2 kHz cutoff: Drive 100 % adds a
    // third harmonic Drive 0 does not, no more than 3 dB louder (measured:
    // -51.6 and -15.6 dB against the fundamental, +2.1 dB).
    h3 = [\drive0, \drive100].collect { |label| var i = idx.(label); partial.(i, 330) - partial.(i, 110) };
    x = rms.(idx.(\drive100)) - rms.(idx.(\drive0));
    ok.("Ladder, Drive 0: clean (third harmonic under -40 dB)", h3[0] < -40, h3[0].round(0.1).asString ++ " dB");
    ok.("Ladder, Drive 100 %: driven (third harmonic over -25 dB)", h3[1] > -25, h3[1].round(0.1).asString ++ " dB");
    ok.("...and no more than 3 dB louder", x.abs < 3, x.round(0.1).asString ++ " dB");
    // Comb on white noise, Res 100 %: it rings on the key's note. No key: 450 Hz
    // to A, 440. C major: A# (466 Hz) between A and B to the lower, A. E
    // minor pentatonic 26 cents sharp: 440 to its A, 446.7 Hz.
    [[\combNoKey, 440, "no key heard: 450 Hz rings on the nearest semitone, A 440"],
        [\combInKey, 440, "C major: A# rings on the key's A, 440 (the lower on a tie)"],
        [\combTuned, 440 * (2 ** (26 / 1200)), "E minor pentatonic 26 cents sharp: on its A, 446.7 Hz"]].do { |w|
        x = pitch.(idx.(w[0]));
        y = (x / w[1]).log2 * 1200;
        ok.("Comb, " ++ w[2], y.abs < 5, x.round(0.1).asString ++ " Hz, " ++ y.round(0.1) ++ " cents off");
    };
}.value;

"".postln;
if(fail == 0) { ("NRT FILTER PASSED — " ++ pass ++ " checks").postln; 0.exit } {
    ("NRT FILTER FAILED — " ++ fail ++ " of " ++ (pass + fail)).postln;
    fails.do { |f| ("  " ++ f).postln };
    1.exit;
};
)
