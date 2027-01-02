// An overdub's onsets as onset notes, with or without a meter in them
// (Looper.detectMeterFromOverdub, LooperOnsetNotes.addHits): a take with no
// beat, a few free notes over it, and the onset kit plays them.
//
// No server: the overdub's onsets are put where its responder puts them, and
// a sink stands in for the onset kit.

if(~tAssert.isNil) { (thisProcess.nowExecutingPath.dirname +/+ "_harness.scd").load };
~tFile.("test-overdub-notes");

{
var said, reads, played, refused, times, make, dub, l, before, rolls;
times = { |lp| (lp.onsetPattern ? []).collect { |p| (p[0] * 1000).round.asInteger } };
// Hits are compared by their time in ms.
// A loop of 4 s with no meter, playing, its onset notes on.
make = {
    var lp = ~tLooper.();
    said = List.new; reads = List.new; played = List.new; refused = List.new;
    ~tPut.(lp, \loopFrames, 4 * 48000);
    ~tPut.(lp, \state, \playing);
    ~tPut.(lp, \engineSynth, ~tStubSynth.(lp, \looperEngine));
    ~tPut.(lp, \lastResult, (error: \noFit, onsetCount: 0));
    lp.onsetNoteSink = (startOnsets: { |self, lpr, pat, per| played.add([pat.size, per]) }, stopOnsets: { });
    lp.onsetNotes = true;
    played.clear;
    SimpleController(lp).put(\overdubOnsetsAdded, { |o, w, added, heard, read| said.add([added, heard]); reads.add(read) })
        .put(\refused, { |o, w, what, why| refused.add(why) });
    lp
};
dub = { |lp, pairs| ~tPut.(lp, \overdubOnsets, List.newFrom(pairs)) };

// ---- a few notes, no meter ----------------------------------------------------------
l = make.();
dub.(l, [[0.7, 0.2], [1.9, 0.4], [3.1, 0.1]]);
l.detectMeterFromOverdub(false);
~tEq.("three notes over a sound with no beat: they are the onset notes", times.(l), [700, 1900, 3100]);
~tEqArray.("...as loud against each other as they were played", l.onsetPattern.collect { |p| p[1] }, [0.5, 1.0, 0.25], 1e-9);
~tEq.("...the onset kit plays them, over the loop's length", played.last, [3, 4.0]);
~tEq.("...the footer is told", said.asArray, [[3, 3]]);
~tEq.("...and the loop has no meter still", l.instVarAt(\lastResult)[\error], \noFit);

// ---- the same twice, and another ------------------------------------------------------
before = l.onsetPattern;
l.detectMeterFromOverdub(true);
~tAssert.("Use overdub pressed after it adds nothing twice", l.onsetPattern === before);
~tEq.("...and says so", said.last, [0, 3]);
rolls = ~tGet.(l, \onsetNoteRolls).copy;
dub.(l, [[1.0, 0.8], [1.91, 0.8]]);
l.detectMeterFromOverdub(false);
~tEq.("a second overdub adds to the first; a hit on one there is that one", times.(l), [700, 1000, 1900, 3100]);
~tEqArray.("...all weighed against the loudest of both", l.onsetPattern.collect { |p| p[1] }, [0.25, 1.0, 0.5, 0.125], 1e-9);
~tEq.("...the ones there keep their draws", ~tGet.(l, \onsetNoteRolls).at([0, 2, 3]), rolls);
dub.(l, [[3.99, 0.5]]);
l.detectMeterFromOverdub(false);
dub.(l, [[0.005, 0.5]]);
l.detectMeterFromOverdub(false);
~tEq.("a hit either side of the loop's end is one hit", times.(l).last, 3990);
~tEq.("...", l.onsetNoteCount, 5);

// ---- a loop with a meter ----------------------------------------------------------------
l = make.();
~tPut.(l, \lastResult, (numerator: 4, denominator: 4, bpm: 120, tau: 0.5, k: 2, sub: 1, n: 8, loopDur: 4.0));
before = l.instVarAt(\lastResult);
l.prBuildOnsetPattern([[0.13, 0.5]], 4.0);
~tPut.(l, \state, \overdubbing);
dub.(l, [[0.7, 0.2]]);
l.endOverdub;
~tEq.("a loop with a meter: an overdub's end adds its notes all the same", times.(l), [130, 700]);
~tEq.("...and the kit plays them", played.last, [2, 4.0]);
~tEq.("...the footer told, and that no meter was looked for", [said.last, reads.last], [[1, 1], false]);
dub.(l, (0..15).collect { |i| [i * 0.25, if(i % 3 == 0) { 1.0 } { 0.4 }] });
l.detectMeterFromOverdub(false);
~tAssert.("...a whole rhythm adds its notes, and the meter stays", l.instVarAt(\lastResult) === before
    and: { l.onsetNoteCount == 18 }, l.onsetNoteCount);
l.analyzeOverdubs = false;
~tPut.(l, \state, \overdubbing);
dub.(l, [[1.1, 0.2]]);
l.endOverdub;
~tEq.("with Listen to overdubs off, an overdub adds nothing", l.onsetNoteCount, 18);

// ---- an overdub with a meter ---------------------------------------------------------------
l = make.();
l.prBuildOnsetPattern([[0.13, 0.5]], 4.0);
dub.(l, (0..15).collect { |i| [i * 0.25, if(i % 4 == 0) { 1.0 } { 0.4 }] });
l.detectMeterFromOverdub(false);
~tAssert.("a rhythm still gives the loop its meter", l.instVarAt(\lastResult)[\error].isNil, l.instVarAt(\lastResult).asString);
~tEq.("...and its hits join what was there", l.onsetNoteCount, 17);
~tEq.("...which is not the no-meter message's business", said.size, 0);

// ---- multiplied since ----------------------------------------------------------------------
l = make.();
~tPut.(l, \overdubSecs, 4.0);
dub.(l, [[1.0, 0.5]]);
l.detectMeterFromOverdub(false);
~tPut.(l, \loopFrames, 8 * 48000);
dub.(l, [[1.0, 0.5], [2.0, 0.5]]);
l.detectMeterFromOverdub(false);
~tEq.("a loop multiplied since: the notes in every copy, as the sound is", times.(l), [1000, 2000, 5000, 6000]);
~tEq.("...over its new length", l.onsetNotePatternDur, 8.0);

// ---- what is gone stays gone ---------------------------------------------------------------
l = make.();
[\buffer, \undoBuffer].do { |k| ~tPut.(l, k, (copyData: { }, zero: { }, numFrames: 480000, bufnum: 0)) };
dub.(l, [[0.5, 0.5]]);
l.detectMeterFromOverdub(false);
l.snapshotForUndo;
dub.(l, [[2.5, 0.5]]);
l.detectMeterFromOverdub(false);
~tEq.("a second overdub", times.(l), [500, 2500]);
l.undo;
~tEq.("...undone: its notes go with its sound", times.(l), [500]);
l.detectMeterFromOverdub(true);
~tEq.("...and Use overdub does not bring them back", times.(l), [500]);
before = l.prUndoState;
~tGet.(l, \overdubOnsets).clear;
~tEq.("an undo snapshot keeps the overdub's onsets when the next one clears them", before[\overdubOnsets], [[0.5, 0.5]]);
~tEq.("...with the onset notes' own", before[\onsetNotePattern].size, 1);
dub.(l, [[0.5, 0.5], [2.5, 0.5]]);
l.prForgetOverdub;
refused.clear;
l.detectMeterFromOverdub(true);
~tEq.("the loop gone, its overdub is too: refused", refused.asArray, ["no onsets heard in the last overdub"]);

// ---- where its notes go: the round trip the analysis heard (2026-12-31) ----------------------
// A note played in time with the loop is written a round trip back
// (latencyMs); the analysis latched the loop's position when it heard it.
// On the recorded input it heard all of the round trip; on a dry tap all
// but the instrument's chain (inChainMs), which only the recorded input goes
// through. On the Mac's own speakers and mic at 1024 frames (95.9 ms) the
// dry tap's notes played over 100 ms after the overdub's audio.
l = make.();
~tPut.(l, \inChannel, 8);
~tPut.(l, \analysisChannel, 0);
~tPut.(l, \latencyMs, 96);
l.inChainMs = 6;
~tNear.("on a dry tap the analysis hears the round trip but the instrument's chain", l.analysisLagSecs, 0.09, 1e-9);
dub.(l, [[1.0, 0.5], [3.05, 0.5], [0.05, 0.5]]);
~tEq.("...and the overdub's onsets go that much earlier, round the loop's end too",
    l.prFoldOverdubOnsets(4).collect { |p| (p[0] * 1000).round.asInteger }, [910, 2960, 3960]);
l.detectMeterFromOverdub(false);
~tEq.("...where the onset notes play them", times.(l), [910, 2960, 3960]);
l = make.();
~tPut.(l, \inChannel, 8);
~tPut.(l, \analysisChannel, 0);
~tPut.(l, \latencyMs, 96);
dub.(l, [[1.0, 0.5]]);
~tEq.("a dry tap with no chain known (a Live rig): heard as played, as before", [l.analysisLagSecs, times.(l.detectMeterFromOverdub(false))], [0, [1000]]);
l = make.();
~tPut.(l, \inChannel, 8);
~tPut.(l, \latencyMs, 96);
l.inChainMs = 6;
dub.(l, [[1.0, 0.5]]);
~tEq.("the analysis on the recorded input: the whole round trip", times.(l.detectMeterFromOverdub(false)), [904]);
~tPut.(l, \analysisChannel, 0);
l.inChainMs = 120;
~tEq.("...and a chain said longer than the round trip takes off nothing", l.analysisLagSecs, 0);

// ---- the words -----------------------------------------------------------------------------
(Looper.repoRoot +/+ "scripts" +/+ "gui-shell.scd").load;
~tEq.("the footer's words", ~overdubOnsetsWords.(5, 5), "No beat in the overdub: 5 onsets added to the onset notes");
~tEq.("...one", ~overdubOnsetsWords.(1, 3), "No beat in the overdub: 1 onset added to the onset notes");
~tEq.("...none new", ~overdubOnsetsWords.(0, 3), "No beat in the overdub: 3 onsets already in the onset notes");
~tEq.("...the switch off", ~overdubOnsetsWords.(2, 2, false),
    "No beat in the overdub: 2 onsets added to the onset notes · Onset notes is off");
~tEq.("...a loop that has a meter", ~overdubOnsetsWords.(2, 2, true, false), "Overdub: 2 onsets added to the onset notes");
}.value;
