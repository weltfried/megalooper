// megalooper — onset gravity, heard on a take (roadmap item 18; docs/dev/
// onset-gravity.md): the Grains' read point pulled toward the attack of the
// note it falls in, or pushed into that note's tail. Two textures from one
// loop: a cloud of its attacks, or a pad of its tails.
//
// One take of a recorded set, the loop with its drums, onset kit and synth,
// and the Grains on Cloud over it (LooperSynthDefs.granularGraph as it is on
// the branch, with the engine's slice table: the attacks as the app searches
// them), rendered offline:
//
//   <case>-g<gravity>    each at gravity -1, -0.5, 0, 0.5 and 1 (g0: the
//                        Grains as they are today):
//                          drone  morph 0 with Scan 0.25, the read point
//                                 moving a quarter of the loop a pass (at
//                                 Scan 0 a drone reads one place, one note)
//                          half   morph 0.5
//                          pulse  morph 1, a grain a beat where the loop is
//   ramp-attacks / ramp-tails   the drone, gravity from 0 to 1 / to -1 over
//                        the passes: the pedal moved slowly
//
// The server's random numbers are seeded (as nrt-grains.scd's), so the
// renders of a case differ by gravity alone, not by their spray.
//
// Each comes also as the grains alone (grains-alone/). The levels go to
// levels.txt.
//
//     sclang -u <far port> scripts/grains-gravity-experiment.scd <set stamp> <out dir> [<take> <passes>]
//
// The take counts from 1 (default 1); the render starts two passes after it
// (the drums running). One offline render each (scsynth -N on a far port);
// nothing touches a running megalooper.
(
var stamp = thisProcess.argv[0], outDir = thisProcess.argv[1];
var takeNo = (thisProcess.argv[2] ? "1").asInteger, passes = (thisProcess.argv[3] ? "6").asInteger;
var rampPasses = passes + 4;
var root = thisProcess.nowExecutingPath.dirname.dirname, sessions = root +/+ "sessions";
var sr = 48000, eventsPath, events, audio0, files, take, play, loopDur, clearAt;
var leadStart, fromFrame, loopFrames, stems = [\loop, \drums, \onset, \synth], paths = (), chans = ();
var result, tmp = PathName.tmp +/+ ("megalooper-gravity-" ++ thisProcess.pid);
var loopData, loopMono, loopRms, sf, attackFrames, table, padded, tau;
var defPhase, defStems, defCloud, defSeed, common, render, rmsDb, peakDb, report, log, cases;
if(stamp.isNil or: { outDir.isNil }) {
    "usage: sclang -u <far port> scripts/grains-gravity-experiment.scd <set stamp> <out dir> [<take> <passes>]".postln;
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
leadStart = play + (2 * loopDur);
// What the take holds before it was cleared: the ramps take what there is
// (at least the passes asked for). An exit here would not stop the script
// (sclang exits once it has run), so too short a take renders what it has.
rampPasses = rampPasses.min(((clearAt - leadStart) / loopDur).floor.asInteger).max(passes);
if(leadStart + (rampPasses * loopDur) > clearAt) { "the take was cleared before the render's end: the last passes are silent".postln };
fromFrame = ((leadStart - audio0) * sr).round.asInteger;
loopFrames = (loopDur * sr).round.asInteger;
// A stem the set did not write (no synth then) plays as silence: its
// buffer is never read in, and PlayBuf reads zeros.
stems.do { |k| var f = SoundFile.openRead(paths[k]); chans[k] = (f !? { |x| var c = x.numChannels; x.close; c }) ? 1;
    if(f.isNil) { ("no " ++ k ++ " stem in the set: silence").postln; paths[k] = nil } };
result = Event.new.putAll(take[\result]);
tau = (result[\tau] ? 0.5) * (result[\sub] ? 1);

// The loop the grains read (the render's first pass) and its notes'
// attacks as the slices find them: the engine's table.
sf = SoundFile.openRead(paths[\loop]);
sf.seek(fromFrame);
loopData = FloatArray.newClear(loopFrames * chans[\loop]);
sf.readData(loopData);
sf.close;
loopMono = FloatArray.newClear(loopFrames);
loopFrames.do { |i| var m = 0; chans[\loop].do { |c| m = m + loopData[(i * chans[\loop]) + c] }; loopMono[i] = m / chans[\loop] };
loopRms = (loopMono.squared.sum / loopFrames).sqrt.ampdb;
attackFrames = LoopSlices.attackStarts(loopData, sr, take[\onsets].collect { |p| (p[0] * sr).round.asInteger },
    chans[\loop])[\starts].asArray.sort;
table = LoopSlices.table(attackFrames, loopFrames);
padded = LoopSlices.padded(table);

log = List.new;
report = { |line| line.postln; log.add(line) };
report.("take " ++ takeNo ++ " of " ++ stamp ++ ": " ++ result[\numerator] ++ "/" ++ result[\denominator] ++ ", a loop of "
    ++ loopDur.round(0.001) ++ " s, from " ++ leadStart.round(0.01) ++ " s in the set; the beat " ++ tau.round(0.0001) ++ " s");
report.("notes (attacks, s): " ++ (attackFrames / sr).collect(_.round(0.001)).asString);
report.("the loop alone: " ++ loopRms.round(0.1) ++ " dB RMS");
File.mkdir(tmp);
File.mkdir(outDir);
File.mkdir(outDir +/+ "grains-alone");

// Buses: out 0-1 the mix, 2-3 the grains alone; audio 20-21 the grains;
// kr 1 the loop's phase (seconds), 2 the ramp (0 to rampTo).
defPhase = SynthDef(\gxPhase, { |rampSecs = 10, ramp = 0, rampTo = 1|
    Out.kr(1, Sweep.kr(0, 1).mod(loopDur));
    Out.kr(2, EnvGen.kr(Env([0, 0, 1, 1], [loopDur, rampSecs, 2 * loopDur])) * ramp * rampTo);
});
defStems = SynthDef(\gxStems, {
    var stem = { |k, buf| var x = PlayBuf.ar(chans[k], buf); if(chans[k] == 1) { x ! 2 } { x } };
    var grains = In.ar(20, 2);
    var mix = stem.(\loop, 0) + stem.(\drums, 1) + stem.(\onset, 2) + stem.(\synth, 3) + grains;
    Out.ar(0, Limiter.ar(mix, 0.97, 0.01));
    Out.ar(2, grains);
});
defCloud = SynthDef(\gxCloud, LooperSynthDefs.granularGraph);
defSeed = SynthDef(\gxSeed, { RandSeed.ir(1, 20261213); FreeSelf.kr(Impulse.kr(0)) });
common = [\bufnum, 4, \out, 20, \startFrame, 0, \loopFrames, loopFrames, \tau, tau, \phaseBus, 1, \locked, 1,
    \rate, 1, \amp, 0.3, \envbuf, -1, \sliceBuf, 5, \slicesOn, 1];

// One render into <name>.wav and grains-alone/<name>.wav; `ramp` maps the
// ramp bus (0..1) times `rampTo` onto gravity. Answers the grains, mono.
render = { |name, args, rampTo|
    var osc = tmp +/+ name ++ ".osc", wav = tmp +/+ name ++ ".wav", data, said, grains, nPasses, total, frames, f;
    nPasses = if(rampTo.notNil) { rampPasses } { passes };
    total = nPasses * loopDur;
    frames = (total * sr).round.asInteger;
    Score([
        [0.0, [\d_recv, defPhase.asBytes]], [0.0, [\d_recv, defStems.asBytes]], [0.0, [\d_recv, defCloud.asBytes]], [0.0, [\d_recv, defSeed.asBytes]]
    ] ++ stems.collect { |k, i| paths[k] !? { |pth| [0.0, [\b_allocRead, i, pth, fromFrame, frames]] } }.reject(_.isNil) ++ [
        [0.0, [\b_allocRead, 4, paths[\loop], fromFrame, loopFrames]],
        [0.0, [\b_alloc, 5, padded.size, 1]], [0.0, [\b_setn, 5, 0, padded.size] ++ padded],
        [0.0, [\s_new, \gxSeed, 999, 0, 0]],
        [0.0, [\s_new, \gxPhase, 1000, 1, 0, \rampSecs, (nPasses - 3) * loopDur, \ramp, if(rampTo.notNil) { 1 } { 0 }, \rampTo, rampTo ? 1]],
        [0.0, [\s_new, \gxCloud, 1001, 1, 0] ++ args.asOSCArgArray]
    ] ++ (if(rampTo.notNil) { [[0.0, [\n_map, 1001, \gravity, 2]]] } { [] }) ++ [
        [0.0, [\s_new, \gxStems, 1002, 1, 0]],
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
rmsDb = { |xs, a, b| var seg = xs.copyRange((a * sr).asInteger, ((b * sr).asInteger - 1).min(xs.size - 1));
    ((seg.squared.sum / seg.size.max(1)).sqrt.max(1e-9)).ampdb };
peakDb = { |xs, a, b| var seg = xs.copyRange((a * sr).asInteger, ((b * sr).asInteger - 1).min(xs.size - 1));
    (seg.abs.maxItem.max(1e-9)).ampdb };

"rendering...".postln;
cases = List.new;
[[\drone, [\morph, 0, \scan, 0.25]], [\half, [\morph, 0.5]], [\pulse, [\morph, 1]]].do { |c|
    [-1, -0.5, 0, 0.5, 1].do { |g|
        cases.add([(c[0].asString ++ "-g" ++ (if(g < 0) { "minus" } { "" }) ++ (g.abs * 10).round.asInteger),
            common ++ c[1] ++ [\gravity, g], nil]);
    };
};
cases.add(["ramp-attacks", common ++ [\morph, 0, \scan, 0.25], 1]);
cases.add(["ramp-tails", common ++ [\morph, 0, \scan, 0.25], -1]);
cases.do { |c|
    var g = render.(c[0], c[1], c[2]), end = g.size / sr;
    report.(c[0] ++ ": the grains " ++ (rmsDb.(g, 1, end - 0.5) - loopRms).round(0.1) ++ " dB against the loop, peak "
        ++ peakDb.(g, 1, end).round(0.1) ++ " dBFS");
};
File.use(outDir +/+ "levels.txt", "w", { |fh| log.do { |l| fh.write(l ++ "\n") } });
File.delete(tmp);
"grains gravity experiment: done".postln;
0.exit;
)
