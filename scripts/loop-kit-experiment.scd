// megalooper — the loop's own kit, an experiment (roadmap item 24, idea 4;
// docs/dev/sampler.md): the drums played by the take's own notes instead of
// a kit's samples. Rendered before anything is built, at the duo's word
// (2026-11-28: "lets keep going with the other ideas").
//
// One take of a recorded set: its loop is cut into its notes (LoopSlices, as
// Staccato cuts them), each note measured (how strong, how bright, how noisy,
// its pitch from the take's pitch track), and every pad the set's drums
// played is given a note by the pad's name in its kit:
//
//   kick     the darkest of the strong notes
//   snare    the noisiest of the strong notes left (sidestick, rim, clap too)
//   hats     the brightest left; closed and pedal short, open long
//   toms     the notes left by pitch, the lowest tom the lowest note
//   cymbals  the brightest, rung long
//   others   the strongest left
//
// The set's own drum hits (its events: every lane's step, roll and repeat,
// as they sounded) are played by those notes, and the result mixed with the
// loop, the onset kit and the synth as they were recorded:
//
//   0-recorded   the drums as the set had them (the kit)
//   1-raw        the loop's notes as they are, each cut to its role's length
//   2-shaped     each shaped for its role: the kick an octave down and
//                low-passed, the snare high-passed and driven, the hats
//                high-passed and short, the cymbals high-passed and long
//   3-layered    the kit at -3 dB with 2 under it at -6 dB
//
// The loop's drums are matched in level to the kit's (their RMS over the
// render). Each comes also as the drums alone (drums-alone/, 6 dB down, as
// the sets' drums peak over full scale). What was found
// and chosen goes to kit.txt.
//
//     sclang -u <far port> scripts/loop-kit-experiment.scd <set stamp> <out dir> [<take> <passes>]
//
// The take counts from 1; the render starts two passes after it. One offline
// render each (scsynth -N on a far port); nothing touches a running megalooper.
(
var stamp = thisProcess.argv[0], outDir = thisProcess.argv[1];
var takeNo = (thisProcess.argv[2] ? "1").asInteger, passes = (thisProcess.argv[3] ? "3").asInteger;
var root = thisProcess.nowExecutingPath.dirname.dirname, sessions = root +/+ "sessions";
var kitsDir = root +/+ "presets" +/+ "sa" +/+ "drums" +/+ "kits";
var sr = 48000, eventsPath, lines, events, audio0, files, take, play, loopDur, clearAt, leadStart, total;
var fromFrame, frames, loopFrames, stems = [\loop, \drums, \onset, \synth], paths = (), chans = ();
var tmp = PathName.tmp +/+ ("megalooper-loopkit-" ++ thisProcess.pid);
var sf, loopData, mono, attacks, notes, fftN = 2048, cosT, measure, pitchOf, hits, kitNames, roleOf, pads, padNote;
var assign, used, pick, strong, medianE, roles, drumsData, drumsMono, envBlocks, offset, best, keyOf;
var defStems, defHit, shapes, render, rmsDb, report, log, origRms, kitRms, gain, renderKit, hitList;
if(stamp.isNil or: { outDir.isNil }) {
    "usage: sclang -u <far port> scripts/loop-kit-experiment.scd <set stamp> <out dir> [<take> <passes>]".postln;
    1.exit;
};
log = List.new;
report = { |line| line.postln; log.add(line) };
eventsPath = (sessions +/+ stamp ++ "*-events.jsonl").pathMatch.first;
lines = File.readAllString(eventsPath).split($\n).reject(_.isEmpty);
events = lines.reject { |x| x.contains("\"ev\": \"hit\"") }.collect { |x| MegaRemote.plain(MegaFiles.parseObject(x)) };
audio0 = (events.detect { |e| e[\ev] == "audio" } !? { |e| e[\t] }) ? 0;
files = events.detect { |e| e[\ev] == "files" } !? { |e| e[\files] };
stems.do { |k| paths[k] = eventsPath.dirname +/+ files[k] };
take = events.select { |e| e[\ev] == "take" }[takeNo - 1];
play = take[\play] ? take[\t];
loopDur = take[\loopDur];
clearAt = (events.detect { |e| (e[\ev] == "clear") and: { e[\t] > take[\t] } } !? { |e| e[\t] }) ? inf;
leadStart = play + (2 * loopDur);
total = passes * loopDur;
if(leadStart + total > clearAt) { "the take was cleared before the render's end: fewer passes".postln; 1.exit };
fromFrame = ((leadStart - audio0) * sr).round.asInteger;
frames = (total * sr).round.asInteger;
loopFrames = (loopDur * sr).round.asInteger;
stems.do { |k| var f = SoundFile.openRead(paths[k]); chans[k] = f.numChannels; f.close };
report.("take " ++ takeNo ++ " of " ++ stamp ++ ": " ++ take[\result][\numerator] ++ "/" ++ take[\result][\denominator]
    ++ ", a loop of " ++ loopDur.round(0.001) ++ " s, " ++ passes ++ " passes from " ++ leadStart.round(0.01) ++ " s in the set");

// ---- the loop's notes and what they sound like --------------------------------------
sf = SoundFile.openRead(paths[\loop]);
sf.seek(fromFrame);
loopData = FloatArray.newClear(loopFrames * chans[\loop]);
sf.readData(loopData);
sf.close;
mono = FloatArray.newClear(loopFrames);
loopFrames.do { |i| var m = 0; chans[\loop].do { |c| m = m + loopData[(i * chans[\loop]) + c] }; mono[i] = m / chans[\loop] };
attacks = LoopSlices.attackStarts(loopData, sr, take[\onsets].collect { |p| (p[0] * sr).round.asInteger }, chans[\loop])[\starts]
    .asArray.sort;
cosT = Signal.fftCosTable(fftN);
// A note from frame `at`: its level (dB, RMS of its first 43 ms), brightness
// (spectral centroid, Hz) and noisiness (spectral flatness, 0 tone .. 1 noise).
measure = { |at|
    var x = Signal.fill(fftN, { |i| mono[(at + i).wrap(0, loopFrames - 1)] * (0.5 - (0.5 * cos(2pi * i / fftN))) });
    var raw = (0 .. (fftN - 1)).collect { |i| mono[(at + i).wrap(0, loopFrames - 1)] };
    var c = x.fft(Signal.newClear(fftN), cosT);
    var p = (1 .. (fftN div: 2)).collect { |k| (c.real[k].squared + c.imag[k].squared) + 1e-12 };
    var hz = (1 .. (fftN div: 2)).collect { |k| k * sr / fftN };
    (level: ((raw.squared.sum / fftN).sqrt.max(1e-9)).ampdb,
        centroid: (p * hz).sum / p.sum,
        flatness: (p.collect(_.log).mean.exp) / p.mean)
};
// Its pitch: the median of the take's pitch track within it (confident frames).
pitchOf = { |a, b|
    var fr = (take[\pitches] ? []).select { |f| (f[0] >= (a + 0.03)) and: { f[0] < (b - 0.01) } and: { (f[2] ? 0) > 0.05 } };
    if(fr.isEmpty) { nil } { fr.collect(_[1]).sort[fr.size div: 2] }
};
notes = attacks.collect { |at, i|
    var next = attacks.wrapAt(i + 1) + (if(i == (attacks.size - 1)) { loopFrames } { 0 });
    var m = measure.(at);
    m.putAll((index: i, at: at, len: next - at, pitch: pitchOf.(at / sr, next / sr)))
};
report.("the loop's notes:");
notes.do { |n| report.("  " ++ n[\index] ++ ": at " ++ (n[\at] / sr).round(0.001) ++ " s, " ++ (n[\len] / sr).round(0.001)
    ++ " s long, " ++ n[\level].round(0.1) ++ " dB, bright " ++ n[\centroid].round(1) ++ " Hz, noisy "
    ++ n[\flatness].round(0.001) ++ (n[\pitch] !? { |p| ", pitch " ++ p.round(0.1) ++ " Hz" } ? "")) };

// ---- the set's drum hits in the window --------------------------------------------------
hits = lines.select { |x| x.contains("\"ev\": \"hit\"") and: { x.contains("\"slot\": \"steps\"") } }
    .collect { |x| MegaRemote.plain(MegaFiles.parseObject(x)) }
    .select { |e| (e[\t] >= (leadStart - 0.05)) and: { e[\t] < (leadStart + total) } };
if(hits.isEmpty) { "no drum hits in the window: another take".postln; 1.exit };
kitNames = ();
hits.collect { |h| h[\kit] }.asSet.do { |k|
    var path = kitsDir +/+ k.asString ++ ".json";
    kitNames[k.asSymbol] = if(File.exists(path)) { MegaRemote.plain(MegaFiles.parseObject(File.readAllString(path)))[\pads] } { () };
};
// A pad's role, from its name in its kit.
roleOf = { |kit, note|
    var name = ((kitNames[kit.asSymbol] ? ()).at(note.asString.asSymbol) !? { |p| p[\name] } ? "").toLower;
    case
        { name.contains("kick") } { \kick }
        { name.contains("open") } { \hatOpen }
        { name.contains("hat") } { \hat }
        { ["crash", "ride", "stack", "cymbal", "china", "splash"].any { |w| name.contains(w) } } { \cymbal }
        { ["snare", "stick", "rim", "clap"].any { |w| name.contains(w) } } { \snare }
        { name.contains("tom") } { \tom }
        { \perc }
};
// A pad as a key: its kit and note (an Event compares keys by identity, so
// not as an Array).
keyOf = { |p| (p[0].asString ++ ":" ++ p[1]).asSymbol };
pads = hits.collect { |h| keyOf.([h[\kit].asSymbol, h[\note]]) }.asSet.asArray
    .collect { |k| var w = k.asString.split($:); [w[0].asSymbol, w[1].asInteger] }.sort { |a, b| a[1] < b[1] };

// ---- each pad its note --------------------------------------------------------------------
used = Set.new;
// The best note by `score` (higher wins) among those `ok` allows, unused first.
pick = { |score, ok|
    var cands = notes.select { |n| ok.(n) }, fresh = cands.reject { |n| used.includes(n[\index]) };
    var from = if(fresh.notEmpty) { fresh } { if(cands.notEmpty) { cands } { notes } };
    var n = from.maxItem { |n| score.(n) };
    used.add(n[\index]);
    n
};
medianE = notes.collect(_[\level]).sort[notes.size div: 2];
strong = { |n| n[\level] >= medianE };
roles = ();
roles[\kick] = pick.({ |n| n[\centroid].neg }, strong);
roles[\snare] = pick.({ |n| n[\flatness] }, strong);
roles[\hat] = pick.({ |n| n[\centroid] }, { true });
roles[\hatOpen] = roles[\hat];
roles[\cymbal] = pick.({ |n| n[\centroid] + (n[\level] * 20) }, { true });
roles[\perc] = pick.({ |n| n[\level] }, { true });
padNote = ();
// Toms: the notes left by pitch (no pitch: by brightness), the lowest tom
// (by its pad's note) the lowest.
{
    var toms = pads.select { |p| roleOf.(p[0], p[1]) == \tom }.sort { |a, b| a[1] < b[1] };
    var left = notes.reject { |n| used.includes(n[\index]) };
    var byPitch = (if(left.size >= toms.size) { left } { notes }).sort { |a, b| (a[\pitch] ? a[\centroid]) < (b[\pitch] ? b[\centroid]) };
    toms.do { |p, i| padNote[keyOf.(p)] = byPitch[((i + 0.5) * byPitch.size / toms.size.max(1)).floor.asInteger.min(byPitch.size - 1)] };
}.value;
pads.do { |p| var r = roleOf.(p[0], p[1]); if(r != \tom) { padNote[keyOf.(p)] = roles[r] } };
report.("each pad its note:");
pads.do { |p|
    var n = padNote[keyOf.(p)], name = (kitNames[p[0]] ? ()).at(p[1].asString.asSymbol) !? { |x| x[\name] } ? "?";
    report.("  " ++ p[0] ++ " " ++ p[1] ++ " (" ++ name ++ ", " ++ roleOf.(p[0], p[1]) ++ "): note " ++ n[\index]
        ++ " at " ++ (n[\at] / sr).round(0.001) ++ " s, " ++ hits.count { |h| (h[\kit].asSymbol == p[0]) and: { h[\note] == p[1] } } ++ " hits")
};

// ---- where the hits sound against the drums' stem -------------------------------------------
// The logged times against the stem: the offset that puts the most rise of
// the stem's envelope (2 ms blocks) under them, -60..+60 ms.
sf = SoundFile.openRead(paths[\drums]);
sf.seek(fromFrame);
drumsData = FloatArray.newClear(frames * chans[\drums]);
sf.readData(drumsData);
sf.close;
envBlocks = Array.fill(frames div: 96, { |b|
    var m = 0; 96.do { |j| m = m.max(drumsData[((b * 96) + j) * chans[\drums]].abs) }; m });
best = [-inf, 0];
(-60 .. 60).do { |ms|
    var score = hits.sum { |h|
        var b = (((h[\t] - leadStart) + (ms / 1000)) * sr / 96).round.asInteger;
        if((b > 0) and: { b < (envBlocks.size - 1) }) { (envBlocks[b + 1] - envBlocks[b - 1]).max(0) } { 0 } };
    if(score > best[0]) { best = [score, ms] };
};
offset = best[1] / 1000;
report.(hits.size.asString ++ " drum hits; they sound " ++ (offset * 1000).round(1) ++ " ms after their logged times in the stem");
// (Less 6 dB, as the renders' drums alone are.)
origRms = ((drumsData.squared.sum / drumsData.size).sqrt.max(1e-9)).ampdb - 6.0206;

// ---- the renders ---------------------------------------------------------------------------
// Each role's shape: [rate, length s, hpf, lpf, drive], raw (only the length) and shaped.
shapes = (
    raw: (kick: [1, 0.25, 20, 20000, 1], snare: [1, 0.2, 20, 20000, 1], hat: [1, 0.06, 20, 20000, 1],
        hatOpen: [1, 0.3, 20, 20000, 1], tom: [1, 0.35, 20, 20000, 1], cymbal: [1, 1.0, 20, 20000, 1], perc: [1, 0.15, 20, 20000, 1]),
    shaped: (kick: [0.5, 0.22, 20, 180, 2.5], snare: [1, 0.16, 300, 12000, 3], hat: [1, 0.045, 6000, 20000, 1.5],
        hatOpen: [1, 0.3, 5000, 20000, 1.5], tom: [1, 0.3, 60, 3000, 1.5], cymbal: [1, 1.2, 3000, 20000, 1], perc: [1, 0.15, 400, 6000, 1.5])
);
File.mkdir(tmp);
File.mkdir(outDir);
File.mkdir(outDir +/+ "drums-alone");
defStems = SynthDef(\lkStems, { |origGain = 1, kitGain = 0|
    var stem = { |k, buf| var x = PlayBuf.ar(chans[k], buf); if(chans[k] == 1) { x ! 2 } { x } };
    var drums = (stem.(\drums, 1) * origGain) + (In.ar(20, 2) * kitGain);
    var mix = stem.(\loop, 0) + stem.(\onset, 2) + stem.(\synth, 3) + drums;
    Out.ar(0, Limiter.ar(mix, 0.97, 0.01));
    // The drums alone 6 dB down: the recorded stems peak over full scale.
    Out.ar(2, drums * 0.5);
});
defHit = SynthDef(\lkHit, { |start = 0, rate = 1, len = 0.2, hpf = 20, lpf = 20000, drive = 1, amp = 0.5|
    var x = PlayBuf.ar(2, 4, rate * BufRateScale.kr(4), 1, start, 1);
    var env = EnvGen.ar(Env.perc(0.002, len, 1, -4), doneAction: 2);
    x = LPF.ar(HPF.ar(x, hpf), lpf);
    x = (x * drive).tanh / drive.tanh;
    Out.ar(20, x * env * amp);
});
// The hits as s_news, by shape (nil: none).
hitList = { |shape|
    if(shape.isNil) { [] } {
        hits.collect { |h, i|
            var p = [h[\kit].asSymbol, h[\note]], n = padNote[keyOf.(p)], s = shapes[shape][roleOf.(p[0], p[1])];
            [((h[\t] - leadStart) + offset).max(0), [\s_new, \lkHit, 2000 + i, 0, 0, \start, n[\at], \rate, s[0], \len, s[1],
                \hpf, s[2], \lpf, s[3], \drive, s[4], \amp, ((h[\vel] ? 100) / 127) ** 1.6]]
        }
    }
};
// One render: the kit's gain, the loop's drums' shape and gain; answers the
// drums alone (all channels, interleaved).
render = { |name, origGain, shape, kitGain, keep = true|
    var osc = tmp +/+ name ++ ".osc", wav = tmp +/+ name ++ ".wav", data, said, f;
    Score([
        [0.0, [\d_recv, defStems.asBytes]], [0.0, [\d_recv, defHit.asBytes]],
        [0.0, [\b_allocRead, 0, paths[\loop], fromFrame, frames]],
        [0.0, [\b_allocRead, 1, paths[\drums], fromFrame, frames]],
        [0.0, [\b_allocRead, 2, paths[\onset], fromFrame, frames]],
        [0.0, [\b_allocRead, 3, paths[\synth], fromFrame, frames]],
        [0.0, [\b_allocRead, 4, paths[\loop], fromFrame, loopFrames]],
        [0.0, [\s_new, \lkStems, 1000, 1, 0, \origGain, origGain, \kitGain, kitGain]]
    ] ++ hitList.(shape) ++ [
        [total - 0.01, [\n_free, 1000]],
        [total, [\c_set, 0, 0]]
    ]).writeOSCFile(osc);
    said = ("perl -e 'alarm shift; exec @ARGV' 600 " ++ MegaSAPlugins.scsynthPath.shellQuote ++ " -u " ++ (58800 + 150.rand)
        ++ " -m 262144 -N " ++ osc.shellQuote ++ " _ " ++ wav.shellQuote ++ " " ++ sr ++ " WAV float -o 4 -i 0 2>&1").unixCmdGetStdOut;
    f = SoundFile.openRead(wav);
    if(f.isNil) { ("  " ++ name ++ " did not render: " ++ said.split($\n).reject(_.isEmpty).keep(-3).join(" | ")).postln; 1.exit };
    data = FloatArray.newClear(f.numFrames * 4);
    f.readData(data);
    f.close;
    if(keep) {
        [[outDir +/+ name ++ ".wav", 0], [outDir +/+ "drums-alone" +/+ name ++ ".wav", 2]].do { |o|
            var w = SoundFile.new.headerFormat_("WAV").sampleFormat_("float").numChannels_(2).sampleRate_(sr);
            var xs = FloatArray.newClear(f.numFrames * 2);
            f.numFrames.do { |i| xs[i * 2] = data[(i * 4) + o[1]]; xs[(i * 2) + 1] = data[(i * 4) + o[1] + 1] };
            w.openWrite(o[0]);
            w.writeData(xs);
            w.close;
        };
    };
    File.delete(osc); File.delete(wav);
    FloatArray.fill(f.numFrames * 2, { |j| data[((j div: 2) * 4) + 2 + (j % 2)] })
};
rmsDb = { |xs| ((xs.squared.sum / xs.size).sqrt.max(1e-9)).ampdb };
"rendering...".postln;
render.("0-recorded", 1, nil, 0);
// The loop's drums matched to the kit's level, each shape on its own.
[[\raw, "1-raw"], [\shaped, "2-shaped"]].do { |v|
    kitRms = rmsDb.(render.("measure", 0, v[0], 1, false));
    gain = (origRms - kitRms).dbamp;
    report.(v[1] ++ ": the loop's drums " ++ (origRms - kitRms).round(0.1) ++ " dB to match the kit's level");
    render.(v[1], 0, v[0], gain);
    if(v[0] == \shaped) { render.("3-layered", -3.dbamp, \shaped, gain * -6.dbamp) };
};
File.use(outDir +/+ "kit.txt", "w", { |fh| log.do { |l| fh.write(l ++ "\n") } });
File.delete(tmp);
"loop kit experiment: done".postln;
0.exit;
)
