// megalooper — the Grains' Clock and pulsars, heard on a take (roadmap item
// 23, ideas 2 and 3; docs/dev/microsound.md): why they sound uniform and
// quiet, and what would change that. The duo, 2026-11-28: "everything sounds
// quite uniform, quiet and boring".
//
// One take of a recorded set, the loop with its drums, onset kit and synth,
// and the Grains on the Clock over it, rendered offline:
//
//   00-cloud-default     Cloud at its defaults: the level reference
//   01..03-saved-*       three of the duo's Clock presets as saved (22 Nov)
//   04..05-today-*       the same ideas with today's controls used otherwise:
//                        read elsewhere in the loop, an octave up, louder
//   06..09-new-*         a prototype of the graph with four additions:
//                          level  a grain as loud as its share of the pulse
//                                 lets it be (Level means the same on both
//                                 engines)
//                          repeat every grain reads the note at its beat
//                                 group's head: a ratchet on the grid, and
//                                 in the pulsars one pulsaret repeated, so
//                                 the tone is a tone
//                          shuffle every grain reads a random note of the take
//                          accent the grains fade through each beat group,
//                                 its head the loudest
//   10-ramp-today        Rate from 0 to 1 over the passes, today's graph
//   11-ramp-new          the same with repeat, accent and level
//
// The duo chose repeat and level (2026-11-28), then shuffle and accent; they
// are built into the Clock (LooperSynthDefs.grainClockGraph: `reads`, the
// make-up by `winPow`, `accent`), and these play them as built, to hear
// against 06, 07, 08, 09 and 11:
//   12..15-built-*       the level, Repeat, the tone repeated, the ramp
//   16-built-shuffle-octave-up   Shuffle as built (its order the same every
//                        pass, unlike 08's), accent 0.4
//   17-built-repeat-accent       07 as built
// "Today" (01-05, 10) is the Clock as it was until then: the prototype at its
// defaults, which rendered it sample for sample (checked on 2026-11-28,
// against the graph of then).
//
// Each comes also as the grains alone (grains-alone/). The levels and how
// tonal the pulsars are (the autocorrelation at the root's period) go to
// levels.txt.
//
//     sclang -u <far port> scripts/grains-clock-experiment.scd <set stamp> <out dir> [<take> <passes>]
//
// The take counts from 1 (default 1); the render starts two passes after it
// (the drums running). One offline render each (scsynth -N on a far port);
// nothing touches a running megalooper.
(
var stamp = thisProcess.argv[0], outDir = thisProcess.argv[1];
var takeNo = (thisProcess.argv[2] ? "1").asInteger, passes = (thisProcess.argv[3] ? "10").asInteger;
var rampPasses = passes + 6;
var root = thisProcess.nowExecutingPath.dirname.dirname, sessions = root +/+ "sessions";
var sr = 48000, eventsPath, events, audio0, files, take, play, loopDur, clearAt, keyEv, keyRoot, f0;
var leadStart, fromFrame, loopFrames, maxFrames, stems = [\loop, \drums, \onset, \synth], paths = (), chans = ();
var result, grid, tmp = PathName.tmp +/+ ("megalooper-clockx-" ++ thisProcess.pid);
var envs, winPows, loopData, loopMono, loopRms, sf, attackSecs, snap, beatCount, beatStarts, holdHeads;
var defPhase, defStems, defClock, defBuilt, defProto, defCloud, protoGraph, common, argsOf, protoArgs, builtArgs;
var render, rmsDb, peakDb, salience, report, log, ticks, buzz, rootBass, rampSet, cloudG, saved1, compRef;
var clockLevel, slots = LooperSynthDefs.chordSlots;
if(stamp.isNil or: { outDir.isNil }) {
    "usage: sclang -u <far port> scripts/grains-clock-experiment.scd <set stamp> <out dir> [<take> <passes>]".postln;
    1.exit;
};
eventsPath = (sessions +/+ stamp ++ "*-events.jsonl").pathMatch.first;
events = File.readAllString(eventsPath).split($\n).reject { |x| x.isEmpty or: { x.contains("\"ev\": \"hit\"") } }
    .collect { |x| MegaRemote.plain(MegaFiles.parseObject(x)) };
audio0 = (events.detect { |e| e[\ev] == "audio" } !? { |e| e[\t] }) ? 0;
files = events.detect { |e| e[\ev] == "files" } !? { |e| e[\files] };
stems.do { |k| paths[k] = eventsPath.dirname +/+ files[k] };
take = events.select { |e| e[\ev] == "take" }[takeNo - 1];
play = take[\play] ? take[\t];
loopDur = take[\loopDur];
clearAt = (events.detect { |e| (e[\ev] == "clear") and: { e[\t] > take[\t] } } !? { |e| e[\t] }) ? inf;
// The take's key: its root is the pulsars' tone (a take of no chords plays
// its key's root, as the app does).
keyEv = events.detect { |e| (e[\ev] == "loopKey") and: { e[\t] >= take[\t] } and: { e[\root].notNil } };
keyRoot = (keyEv !? { |e| e[\root] }) ? 0;
leadStart = play + (2 * loopDur);
if(leadStart + (rampPasses * loopDur) > clearAt) { "the take was cleared before the render's end: fewer passes".postln; 1.exit };
fromFrame = ((leadStart - audio0) * sr).round.asInteger;
loopFrames = (loopDur * sr).round.asInteger;
maxFrames = (rampPasses * loopDur * sr).round.asInteger;
stems.do { |k| var f = SoundFile.openRead(paths[k]); chans[k] = f.numChannels; f.close };
result = Event.new.putAll(take[\result]);
result[\downbeatPhase] = ((take[\firstOnset] ? 0) + (result[\downbeatOffset] ? 0)).mod(loopDur);
grid = LooperGrains.groupGrid(result, loopDur);

// The loop the grains read (the render's first pass) and its notes'
// attacks, as the slices find them.
sf = SoundFile.openRead(paths[\loop]);
sf.seek(fromFrame);
loopData = FloatArray.newClear(loopFrames * chans[\loop]);
sf.readData(loopData);
sf.close;
loopMono = FloatArray.newClear(loopFrames);
loopFrames.do { |i| var m = 0; chans[\loop].do { |c| m = m + loopData[(i * chans[\loop]) + c] }; loopMono[i] = m / chans[\loop] };
loopRms = (loopMono.squared.sum / loopFrames).sqrt.ampdb;
attackSecs = LoopSlices.attackStarts(loopData, sr, take[\onsets].collect { |p| (p[0] * sr).round.asInteger },
    chans[\loop])[\starts].collect { |fr| fr / sr }.asArray.sort;
// The note nearest `t` within 60 ms (round the loop), else `t`.
snap = { |t|
    var best = nil, bestD = 0.06;
    attackSecs.do { |a| var d = (a - t).mod(loopDur); d = d.min(loopDur - d); if(d <= bestD) { best = a; bestD = d } };
    best ? t
};
beatCount = (loopDur / grid[\beat]).round.asInteger.max(1);
beatStarts = Array.fill(256, { |i| if(i < beatCount) { snap.((grid[\offset] + (i * grid[\beat])).mod(loopDur)) } { 0 } });
holdHeads = Array.fill(LooperSynthDefs.groupSlots, { |i| if(i < grid[\count]) { snap.(grid[\heads][i]) } { 1e9 } });
f0 = ((12 * 3) + keyRoot).midicps;

// The windows, as the app has them, and each one's mean square (what a
// grain keeps of the level it reads).
envs = [Array.fill(1024, { |i| sin(pi * i / 1023).squared })] ++ LooperGrains.envShapes.collect { |e| e.discretize(1024).asArray };
winPows = envs.collect { |w| w.squared.sum / w.size };

log = List.new;
report = { |line| line.postln; log.add(line) };
report.("take " ++ takeNo ++ " of " ++ stamp ++ ": " ++ result[\numerator] ++ "/" ++ result[\denominator] ++ ", a loop of "
    ++ loopDur.round(0.001) ++ " s, from " ++ leadStart.round(0.01) ++ " s in the set");
report.("grid: beat " ++ grid[\beat].round(0.0001) ++ " s, offset " ++ grid[\offset].round(0.0001) ++ ", " ++ grid[\count]
    ++ " groups at " ++ grid[\heads].keep(grid[\count]).collect(_.round(0.001)).asString);
report.("notes (attacks): " ++ attackSecs.collect(_.round(0.001)).asString ++ "; the key's root " ++ keyRoot
    ++ " (the tone at Octave 2: " ++ f0.round(0.1) ++ " Hz)");
report.("held: beats " ++ beatStarts.keep(beatCount).collect(_.round(0.001)).asString ++ ", group heads "
    ++ holdHeads.keep(grid[\count]).collect(_.round(0.001)).asString);
report.("window mean squares: " ++ LooperGrains.envNames.collect { |n, i| n ++ " " ++ winPows[i].round(0.001) }.join(", "));
report.("the loop alone: " ++ loopRms.round(0.1) ++ " dB RMS");
File.mkdir(tmp);
File.mkdir(outDir);
File.mkdir(outDir +/+ "grains-alone");

// The prototype: LooperSynthDefs.grainClockGraph as it is, with the four
// additions marked NEW. At source 0, accent 0, comp 0 it is the Clock.
//   source    0 where the loop plays (+ Position), as now; 1 repeat: the
//             note at the head of the grain's beat group (holdBy 1, with
//             groups) or beat (holdBy 0), from beatsBuf / holdHeadsBuf
//             (seconds, snapped to the attacks), + holdInto s; 2 shuffle:
//             a random note of the take (notesBuf, noteCount), + holdInto
//   accent    0..1, a grain's gain 1 - accent x where it falls in its group
//             (or beat), 0..1: the head the loudest
//   comp      1: the grains' level divided by the square root of what a
//             window and a duty keep, (Length x winPow), at most x 8, x compRef
protoGraph = { |bufnum, startFrame=0, loopFrames=44100, tau=0.5, amp=0.3, out=0,
     pitch=0, detune=0, position=0, sprayMs=0, envbuf=0,
     phaseBus=0, locked=0, rate=1, follow=0, chordPeriod=0,
     division=1, groups=0, scatter=0, length=0.5, gridOffset=0, headsBuf=0, lensBuf=0,
     pulsar=0, mask=0, octave=2, groupCount=0, dust=0,
     source=0, holdBy=1, holdInto=0, accent=0, comp=0, winPow=0.375, compRef=1,
     beatsBuf=0, beatCount=1, holdHeadsBuf=0, notesBuf=0, noteCount=1|
    var nv = LooperSynthDefs.grainClockVoices;
    var bufSr = BufSampleRate.kr(bufnum);
    var loopDur = (loopFrames / bufSr).max(1e-3);
    var onePass = Phasor.ar(DC.ar(0), K2A.ar(rate) / (loopDur * SampleRate.ir), 0, 1);
    var enginePos = In.kr(phaseBus) / loopDur;
    var lock = (enginePos - A2K.kr(onePass)).wrap(-0.5, 0.5) * locked;
    var tSecs = (onePass + K2A.ar(lock)).wrap(0, 1) * loopDur;
    var rootAt = { |secs|
        var p = secs.mod(chordPeriod.max(1e-3));
        Select.kr(((\chordStarts.kr(1e9 ! LooperSynthDefs.chordSlots) <= p).sum - 1).max(0),
            \chordRoots.kr(0 ! LooperSynthDefs.chordSlots))
    };
    var nowSecs = In.kr(phaseBus);
    var speed = rate.abs.max(0.25);
    var base = tau.max(1e-3) / division.clip(0.0625, 64);
    var baseReal = base / speed;
    var pul = pulsar.clip(0, 1);
    var lockShare = 0.5;
    var nDoubles = (16 * baseReal).log2.ceil.max(1);
    var steps = ((pul / lockShare).min(1) * nDoubles).floor;
    var pulse = K2A.ar(base / (2 ** steps));
    var gridTrig = Changed.ar((((tSecs - gridOffset).wrap(0, loopDur)) / pulse).floor);
    var fTop = (2 ** nDoubles) / baseReal;
    var fRoot = ((12 * (octave.round(1) + 1)) + rootAt.(nowSecs)).midicps;
    var glide = ((pul - lockShare) / (1 - lockShare)).clip(0, 1);
    var fFree = Lag.kr(fTop * ((fRoot / fTop) ** glide), 0.05);
    var isFree = K2A.ar(pul > lockShare);
    var freeTrig = Impulse.ar(fFree);
    var passedHit = MegaSAFx.passedOnsets(headsBuf, tSecs, K2A.ar(groupCount), \ar);
    var gi = (passedHit[0] - 1).wrap(0, groupCount.max(1));
    var groupTrig = passedHit[1];
    var groupLen = Index.ar(lensBuf, gi);
    var isGroups = K2A.ar((groups > 0) * (pul <= 0));
    var period = Select.ar(isGroups, [pulse, groupLen]).max(1e-3);
    var periodReal = Select.ar(isFree, [period / K2A.ar(speed), K2A.ar(fFree.reciprocal)]);
    var trig = Select.ar(isFree, [Select.ar(isGroups, [gridTrig, groupTrig]), freeTrig]);
    var head = Index.ar(headsBuf, gi);
    var inGroup = ((tSecs - head) + 0.001).wrap(0, loopDur) / groupLen.max(1e-3);
    var inBeat = (((tSecs - gridOffset).wrap(0, loopDur)) / K2A.ar(tau.max(1e-3))).frac;
    var where = Select.ar(K2A.ar(groupCount > 0), [inBeat, inGroup]);
    var dustNow = Lag.kr(dust.clip(0, 1), 0.05);
    var maskNow = mask.clip(0, 0.95) + ((0.95 - mask.clip(0, 0.95)) * (dustNow * 2).min(1));
    var chance = 1 - (0.75 * ((dustNow * 2) - 1).clip(0, 1));
    var keep = where < K2A.ar(1 - Lag.kr(maskNow, 0.05));
    var scat = Lag.kr(scatter.clip(0, 1), 0.05);
    var t = ((CoinGate.ar((1 - scat) * chance, trig) + Dust.ar(scat * chance / A2K.kr(periodReal))) > 0) * keep;
    var step = Stepper.ar(t, 0, 0, nv - 1);
    var lenSecs0 = (K2A.ar(Lag.kr(length.max(0), 0.05)) * periodReal).clip(0.002, periodReal * (nv * 0.8));
    var lenSecs = lenSecs0 * ((lenSecs0.min(0.015) / lenSecs0) ** K2A.ar(dustNow));
    var sprayAmt = Lag.kr(sprayMs.max(0), 0.1) / 1000;
    var pos = Lag.kr(position, 0.1);
    var readNow = tSecs + K2A.ar(pos * loopDur);
    var readK = (nowSecs + (pos * loopDur)).mod(loopDur);
    var gap = (readK - nowSecs).mod(loopDur);
    var away = gap.min(loopDur - gap) > 0.02;
    var shift = (((rootAt.(nowSecs) - rootAt.(readK)) + 6).mod(12) - 6)
        * (follow > 0) * locked * away * (chordPeriod > 0);
    var semis = K2A.ar(Lag.kr(pitch, 0.05) + shift) + (WhiteNoise.ar * K2A.ar(Lag.kr(detune.max(0), 0.1)));
    // NEW: where each source reads.
    var beatIdx = ((((tSecs - gridOffset).wrap(0, loopDur)) / K2A.ar(tau.max(1e-3))).floor).clip(0, K2A.ar(beatCount - 1));
    var heldBeat = Index.ar(beatsBuf, beatIdx);
    var heldGroup = Index.ar(holdHeadsBuf, gi);
    var held = Select.ar(K2A.ar((holdBy > 0) * (groupCount > 0)), [heldBeat, heldGroup]) + K2A.ar(holdInto + (pos * loopDur));
    var shuffled = Index.ar(notesBuf, TIRand.ar(0, (noteCount - 1).max(0), t)) + K2A.ar(holdInto);
    var readSrc = Select.ar(K2A.ar(source.round(1).clip(0, 2)), [readNow, held, shuffled]);
    // NEW: the accent, and the level.
    var accGain = 1 - (K2A.ar(accent.clip(0, 1)) * where.clip(0, 1));
    var duty = (lenSecs0 / periodReal).clip(0.02, 8);
    var compG = Select.ar(K2A.ar(comp > 0), [DC.ar(1), ((duty * K2A.ar(winPow)).reciprocal.sqrt.min(8)) * K2A.ar(compRef)]);
    var sig = Mix.fill(nv, { |i|
        var vt = t * BinaryOpUGen('==', step, i);
        var dur = Latch.ar(lenSecs, vt).max(0.002);
        var ratio = Latch.ar(semis, vt).midiratio;
        var start = Latch.ar(readSrc + (WhiteNoise.ar * K2A.ar(sprayAmt)), vt);
        var g = Latch.ar(accGain, vt);
        var x = Sweep.ar(vt, dur.reciprocal);
        var frame = ((start * bufSr) + Sweep.ar(vt, ratio * bufSr)).wrap(0, loopFrames) + startFrame;
        var env = BufRd.ar(1, envbuf, x.clip(0, 1) * 1023, 0, 2) * (x < 1) * (PulseCount.ar(vt) > 0);
        BufRd.ar(2, bufnum, frame, 0, 4) * env * g
    });
    Out.ar(out, sig * compG * Lag.kr(amp.max(0), 0.05));
};

// Buses: out 0-1 the mix, 2-3 the grains alone; audio 20-21 the grains;
// kr 1 the loop's phase (seconds), 2 the ramp's Rate.
defPhase = SynthDef(\cxPhase, { |rampSecs = 10, ramp = 0|
    Out.kr(1, Sweep.kr(0, 1).mod(loopDur));
    Out.kr(2, EnvGen.kr(Env([0, 0, 1, 1], [loopDur, rampSecs, 2 * loopDur])) * ramp);
});
defStems = SynthDef(\cxStems, {
    var stem = { |k, buf| var x = PlayBuf.ar(chans[k], buf); if(chans[k] == 1) { x ! 2 } { x } };
    var grains = In.ar(20, 2);
    var mix = stem.(\loop, 0) + stem.(\drums, 1) + stem.(\onset, 2) + stem.(\synth, 3) + grains;
    Out.ar(0, Limiter.ar(mix, 0.97, 0.01));
    Out.ar(2, grains);
});
defBuilt = SynthDef(\cxBuilt, LooperSynthDefs.grainClockGraph);
defProto = SynthDef(\cxProto, protoGraph);
// The Clock as it was until 2026-11-28: the prototype at its defaults.
defClock = defProto;
defCloud = SynthDef(\cxCloud, LooperSynthDefs.granularGraph);

common = [\bufnum, 4, \out, 20, \startFrame, 0, \loopFrames, loopFrames, \tau, grid[\beat], \phaseBus, 1, \locked, 1,
    \rate, 1, \gridOffset, grid[\offset], \headsBuf, 6, \lensBuf, 7, \groupCount, grid[\count],
    \chordPeriod, loopDur, \chordRoots, Array.fill(slots, keyRoot)];
// A preset's settings as the Clock's args.
argsOf = { |p|
    common ++ [\envbuf, 10 + p[\env], \amp, p[\amp], \pitch, p[\pitch], \detune, p[\detune], \position, p[\position],
        \sprayMs, p[\spray], \division, p[\division], \groups, p[\groups], \scatter, p[\scatter], \length, p[\length],
        \pulsar, p[\pulsar], \mask, p[\mask], \octave, p[\octave]]
};
// ...and the prototype's.
protoArgs = { |p, extra|
    argsOf.(p) ++ [\winPow, winPows[p[\env]], \beatsBuf, 8, \beatCount, beatCount, \holdHeadsBuf, 9,
        \notesBuf, 14, \noteCount, attackSecs.size] ++ extra
};

// ...and the Clock's as built: what the window keeps, Repeat (0 or 1)
// reading the group heads on their notes.
builtArgs = { |p, reads, accent = 0|
    argsOf.(p) ++ [\winPow, LooperGrains.windowPower(p[\env]), \reads, reads, \repeatBuf, 9,
        \shuffleBuf, 15, \shuffleSlots, LooperSynthDefs.shuffleSlots, \accent, accent]
};

// One render: the grains' def and args, Rate ramped or not, into <name>.wav
// and grains-alone/<name>.wav; answers the grains alone, mono.
render = { |name, def, args, ramp = false|
    var osc = tmp +/+ name ++ ".osc", wav = tmp +/+ name ++ ".wav", data, said, grains, nPasses, total, frames, f;
    nPasses = if(ramp) { rampPasses } { passes };
    total = nPasses * loopDur;
    frames = (total * sr).round.asInteger;
    Score([
        [0.0, [\d_recv, defPhase.asBytes]], [0.0, [\d_recv, defStems.asBytes]], [0.0, [\d_recv, def.asBytes]],
        [0.0, [\b_allocRead, 0, paths[\loop], fromFrame, frames]],
        [0.0, [\b_allocRead, 1, paths[\drums], fromFrame, frames]],
        [0.0, [\b_allocRead, 2, paths[\onset], fromFrame, frames]],
        [0.0, [\b_allocRead, 3, paths[\synth], fromFrame, frames]],
        [0.0, [\b_allocRead, 4, paths[\loop], fromFrame, loopFrames]],
        [0.0, [\b_alloc, 6, 64, 1]], [0.0, [\b_setn, 6, 0, 64] ++ grid[\heads]],
        [0.0, [\b_alloc, 7, 64, 1]], [0.0, [\b_setn, 7, 0, 64] ++ grid[\lens]],
        [0.0, [\b_alloc, 8, 256, 1]], [0.0, [\b_setn, 8, 0, 256] ++ beatStarts],
        [0.0, [\b_alloc, 9, 64, 1]], [0.0, [\b_setn, 9, 0, 64] ++ holdHeads],
        [0.0, [\b_alloc, 14, 256, 1]], [0.0, [\b_setn, 14, 0, 256] ++ (attackSecs ++ (0 ! (256 - attackSecs.size)))],
        // Shuffle's table as the app draws it (one seed: the same every render).
        [0.0, [\b_alloc, 15, LooperSynthDefs.shuffleSlots, 1]],
        [0.0, [\b_setn, 15, 0, LooperSynthDefs.shuffleSlots] ++ LooperGrains.shuffleTable(attackSecs, LooperSynthDefs.shuffleSlots, 20261128)]
    ] ++ envs.collect { |w, i| [0.0, [\b_alloc, 10 + i, 1024, 1]] } ++ envs.collect { |w, i| [0.0, [\b_setn, 10 + i, 0, 1024] ++ w] } ++ [
        [0.0, [\s_new, \cxPhase, 1000, 1, 0, \rampSecs, (nPasses - 3) * loopDur, \ramp, if(ramp) { 1 } { 0 }]],
        [0.0, [\s_new, def.name, 1001, 1, 0] ++ args.asOSCArgArray]
    ] ++ (if(ramp) { [[0.0, [\n_map, 1001, \pulsar, 2]]] } { [] }) ++ [
        [0.0, [\s_new, \cxStems, 1002, 1, 0]],
        [total - 0.01, [\n_free, 1000, 1001, 1002]],
        [total, [\c_set, 0, 0]]
    ]).writeOSCFile(osc);
    said = ("perl -e 'alarm shift; exec @ARGV' 600 " ++ MegaSAPlugins.scsynthPath.shellQuote ++ " -u " ++ (58800 + 150.rand)
        ++ " -m 262144 -N " ++ osc.shellQuote ++ " _ " ++ wav.shellQuote ++ " " ++ sr ++ " WAV float -o 4 -i 0 2>&1").unixCmdGetStdOut;
    f = SoundFile.openRead(wav);
    if(f.isNil) { ("  " ++ name ++ " did not render: " ++ said.split($\n).reject(_.isEmpty).keep(-3).join(" | ")).postln; 1.exit };
    data = FloatArray.newClear(f.numFrames * 4);
    f.readData(data);
    f.close;
    [[outDir +/+ name ++ ".wav", 0], [outDir +/+ "grains-alone" +/+ name ++ ".wav", 2]].do { |o|
        var w = SoundFile.new.headerFormat_("WAV").sampleFormat_("float").numChannels_(2).sampleRate_(sr);
        var xs = FloatArray.newClear(f.numFrames * 2);
        f.numFrames.do { |i| xs[i * 2] = data[(i * 4) + o[1]]; xs[(i * 2) + 1] = data[(i * 4) + o[1] + 1] };
        w.openWrite(o[0]);
        w.writeData(xs);
        w.close;
    };
    grains = FloatArray.newClear(f.numFrames);
    f.numFrames.do { |i| grains[i] = (data[(i * 4) + 2] + data[(i * 4) + 3]) * 0.5 };
    File.delete(osc); File.delete(wav);
    grains
};
// The RMS and the peak of `xs` from `a` to `b` seconds, dB.
rmsDb = { |xs, a, b| var seg = xs.copyRange((a * sr).asInteger, ((b * sr).asInteger - 1).min(xs.size - 1));
    ((seg.squared.sum / seg.size.max(1)).sqrt.max(1e-9)).ampdb };
peakDb = { |xs, a, b| var seg = xs.copyRange((a * sr).asInteger, ((b * sr).asInteger - 1).min(xs.size - 1));
    (seg.abs.maxItem.max(1e-9)).ampdb };
// How tonal `xs` is at `freq` from `a` to `b` s: the normalised
// autocorrelation at its period (the best of the nearest few lags), 0..1.
salience = { |xs, freq, a, b|
    var p = sr / freq, i0 = (a * sr).asInteger, i1 = (b * sr).asInteger, best = 0;
    ((p.round.asInteger - 3) .. (p.round.asInteger + 3)).do { |lag|
        var num = 0, e1 = 0, e2 = 0, x, y;
        forBy(i0, i1 - lag - 1, 1, { |i| x = xs[i]; y = xs[i + lag]; num = num + (x * y); e1 = e1 + (x * x); e2 = e2 + (y * y) });
        best = best.max(num / (e1 * e2).sqrt.max(1e-12));
    };
    best
};

// The duo's presets, as saved on 22 Nov (megalooper/granular/*.json).
// Windows: 0 Hann, 1 Plateau, 2 Percussive, 3 Swell.
ticks = (env: 2, amp: 0.3, pitch: 0, detune: 0, position: 0, spray: 0, division: 2, groups: 0, scatter: 0,
    length: 0.5, pulsar: 0, mask: 0, octave: 2);
buzz = (env: 2, amp: 0.26, pitch: 0, detune: 0, position: 0, spray: 0, division: 1, groups: 1, scatter: 0,
    length: 0.5, pulsar: 0.48, mask: 0.6, octave: 2);
rootBass = (env: 0, amp: 0.24, pitch: 0, detune: 0, position: 0, spray: 0, division: 1, groups: 0, scatter: 0,
    length: 1.0, pulsar: 1.0, mask: 0, octave: 2);
// The ramp's settings: on the groups, masked, the tone an octave above the bass.
rampSet = (env: 2, amp: 0.3, pitch: 0, detune: 0, position: 0, spray: 0, division: 1, groups: 1, scatter: 0,
    length: 0.5, pulsar: 0, mask: 0.35, octave: 3);

"rendering...".postln;
// The level reference: Cloud at its defaults (morph 0, Level 0.3).
cloudG = render.("00-cloud-default", defCloud, [\bufnum, 4, \out, 20, \startFrame, 0, \loopFrames, loopFrames,
    \tau, grid[\beat], \phaseBus, 1, \locked, 1, \rate, 1, \amp, 0.3, \envbuf, -1]);
saved1 = render.("01-saved-8ths-ticks", defClock, protoArgs.(ticks, []));
// The level: the Clock with `comp` made as loud as Cloud's default at the same Level.
clockLevel = render.("check-comp", defProto, protoArgs.(ticks.copy.put(\amp, 0.3), [\comp, 1, \compRef, 1]));
compRef = (rmsDb.(cloudG, 1, passes * loopDur) - rmsDb.(clockLevel, 1, passes * loopDur)).dbamp;
File.delete(outDir +/+ "check-comp.wav"); File.delete(outDir +/+ "grains-alone" +/+ "check-comp.wav");
report.("compRef " ++ compRef.round(0.01) ++ ": Level 1 on the Clock (with the level fix) as loud as Cloud's");

[
    // [name, def, args, ramped, the tone's frequency (nil: no tone)]
    ["02-saved-masked-group-buzz", defClock, protoArgs.(buzz, []), false, nil],
    ["03-saved-pulsar-root-bass", defClock, protoArgs.(rootBass, []), false, f0],
    ["04-today-ticks-elsewhere-octave-up", defClock,
        protoArgs.(ticks.copy.putAll((pitch: 12, position: (3 * grid[\beat]) / loopDur, length: 0.3, amp: 0.9)), []), false, nil],
    ["05-today-tone-octave-3-masked", defClock,
        protoArgs.(rootBass.copy.putAll((env: 1, octave: 3, length: 0.4, mask: 0.4, amp: 0.9)), []), false, f0 * 2],
    ["06-new-level-8ths-ticks", defProto, protoArgs.(ticks, [\comp, 1, \compRef, compRef]), false, nil],
    ["07-new-repeat-accent", defProto, protoArgs.(ticks.copy.putAll((length: 0.7)),
        [\source, 1, \holdBy, 1, \accent, 0.6, \comp, 1, \compRef, compRef]), false, nil],
    ["08-new-shuffle-octave-up", defProto, protoArgs.(ticks.copy.putAll((division: 1, length: 0.9, pitch: 12)),
        [\source, 2, \accent, 0.4, \comp, 1, \compRef, compRef]), false, nil],
    ["09-new-tone-repeated", defProto, protoArgs.(rootBass, [\source, 1, \holdBy, 1, \holdInto, 0.03, \comp, 1,
        \compRef, compRef]), false, f0],
    ["10-ramp-today", defClock, protoArgs.(rampSet, []), true, f0 * 2],
    ["11-ramp-new", defProto, protoArgs.(rampSet, [\source, 1, \holdBy, 1, \holdInto, 0.02, \accent, 0.6, \comp, 1,
        \compRef, compRef]), true, f0 * 2],
    // As built: the level always, Repeat reading each group's head on its note.
    ["12-built-level-8ths-ticks", defBuilt, builtArgs.(ticks, 0), false, nil],
    ["13-built-repeat", defBuilt, builtArgs.(ticks.copy.putAll((length: 0.7)), 1), false, nil],
    ["14-built-tone-repeated", defBuilt, builtArgs.(rootBass, 1), false, f0],
    ["15-built-ramp-repeat", defBuilt, builtArgs.(rampSet, 1), true, f0 * 2],
    ["16-built-shuffle-octave-up", defBuilt, builtArgs.(ticks.copy.putAll((division: 1, length: 0.9, pitch: 12)), 2, 0.4), false, nil],
    ["17-built-repeat-accent", defBuilt, builtArgs.(ticks.copy.putAll((length: 0.7)), 1, 0.6), false, nil]
].do { |v|
    var g = render.(v[0], v[1], v[2], v[3]), end = g.size / sr, line, fq = v[4];
    line = v[0] ++ ": the grains " ++ (rmsDb.(g, 1, end - 0.5) - loopRms).round(0.1) ++ " dB against the loop (Cloud's default "
        ++ (rmsDb.(cloudG, 1, (passes * loopDur) - 0.5) - loopRms).round(0.1) ++ "), peak " ++ peakDb.(g, 1, end).round(0.1) ++ " dBFS";
    if(fq.notNil and: { v[3].not }) {
        line = line ++ "; tonal at the root's period (" ++ fq.round(0.1) ++ " Hz) " ++ salience.(g, fq, 3, 9).round(0.01)
            ++ " (the loop itself " ++ salience.(loopMono, fq, 0, loopDur - 0.05).round(0.01) ++ ")";
    };
    if(v[3]) {
        line = line ++ "; through the ramp, dB a pass: " ++ (0 .. (rampPasses - 1)).collect { |k|
            (rmsDb.(g, k * loopDur, (k + 1) * loopDur) - loopRms).round(1).asInteger }.asString
            ++ "; tonal in its last two passes " ++ salience.(g, fq, end - (2 * loopDur), end - 0.05).round(0.01);
    };
    report.(line);
};
report.("01-saved-8ths-ticks: the grains " ++ (rmsDb.(saved1, 1, (passes * loopDur) - 0.5) - loopRms).round(0.1) ++ " dB against the loop");
File.use(outDir +/+ "levels.txt", "w", { |fh| log.do { |l| fh.write(l ++ "\n") } });
File.delete(tmp);
"grains clock experiment: done".postln;
0.exit;
)
