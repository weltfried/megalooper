// Beat Shift (roadmap item 21, 3; docs/dev/beat-shift.md): the loop's audio
// moved by whole beats against its bar lines, armed for the next boundary. On
// the server-free fixture: the arithmetic that moves every position held in
// the loop; a press arming, adding up, taken back, folded over a whole loop;
// what it refuses and what drops it; what it sends a little before the
// boundary (the loop rotated into the next loop's scratch, the engine's
// switch to it and the slice table, timed to the boundary); the landing
// (the buffers' roles, the onset notes, the slices, the key's sections, the
// waveform, the readings, the take's onsets); and Undo. How the engine plays
// the switch is the server's.

if(~tAssert.isNil) { (thisProcess.nowExecutingPath.dirname +/+ "_harness.scd").load };
~tFile.("test-beat-shift");

{
var ld = 3.5, sr = 48000, n = (ld * sr).asInteger, beat = 0.25, bf = (beat * sr).asInteger;
var l, eng, refused, heard, now, fresh, r78, copies, token, sent, b, kA, kB, keyOf, p, segs, r, rot;
var attacks = [0.2, 0.7, 1.3, 1.9, 2.6, 3.1];
// Times compared in whole microseconds: 0.1 + 0.25 is not 0.35 in doubles.
var us = { |x| (x * 1e6).round.asInteger };
var bufStub = { |num, log| (bufnum: num, numFrames: n * 4, numChannels: 2,
    copyData: { |self, dst, dstStartAt = 0, srcStartAt = 0, numSamples = -1|
        log.add([self[\bufnum], dst[\bufnum], dstStartAt, srcStartAt, numSamples]) }) };
// 7/8 at a 16th... a beat of 0.25 s: 14 beats in the loop, two bars.
r78 = (numerator: 7, denominator: 8, tau: beat, sub: 1, k: 2, loopDur: ld, bpm: 120, n: 14, phase: 0,
    chordPeriod: ld, chordSegments: [(start: 0, root: 2), (start: 1.75, root: 7)]);
fresh = {
    var x = ~tLooper.(), part;
    copies = List.new;
    ~tPut.(x, \state, \playing);
    ~tPut.(x, \loopFrames, n);
    ~tPut.(x, \lastResult, r78);
    ~tPut.(x, \analysedResult, r78);
    ~tPut.(x, \buffer, bufStub.(5, copies));
    ~tPut.(x, \undoBuffer, bufStub.(6, copies));
    x.chainPart.scratch = bufStub.(7, copies);
    eng = ~tStubSynth.(x, \looperEngine);
    ~tPut.(x, \engineSynth, eng);
    part = x.slicesPart;
    part.instVarPut(\tableBuf, (bufnum: 77));
    part.instVarPut(\starts, attacks.collect { |a| (a * sr).asInteger });
    part.instVarPut(\period, n);
    x.wavePart.runner = { |fn| };
    x.wavePart.instVarPut(\peaks, FloatArray.fill(1024, { |i| i / 1024 }));
    x.prBuildOnsetPattern(attacks.collect { |a| [a, 0.5] }, ld);
    x.instVarPut(\onsets, List.newFrom(attacks.collect { |a| [a, 0.5] } ++ [[3.6, 0.3]]));
    refused = List.new;
    heard = List.new;
    SimpleController(x).put(\refused, { |o, w, what, why| refused.add([what, why]) })
        .put(\beatShiftArmed, { |o, w, v| heard.add([\beatShiftArmed, v]) })
        .put(\beatShift, { |o, w, v| heard.add([\beatShift, v]) });
    x
};

// ---- the arithmetic -----------------------------------------------------------------
~tEq.("rotatePairs: every time later round the loop, in time order, the rest of each pair kept",
    Looper.rotatePairs([[0.1, \a], [0.5, \b], [0.9, \c]], 0.25, 1).collect { |q| [us.(q[0]), q[1]] },
    [[150000, \c], [350000, \a], [750000, \b]]);
~tEq.("...earlier too", Looper.rotatePairs([[0.1, \a], [0.5, \b]], -0.25, 1).collect { |q| [us.(q[0]), q[1]] },
    [[250000, \b], [850000, \a]]);
segs = [(start: 0, root: 2), (start: 0.4, root: 7), (start: 0.7, root: 9)];
~tEq.("rotateSegments later: the one the seam falls in begins the loop again at 0",
    Looper.rotateSegments(segs, 0.2, 1).collect { |s| [us.(s[\start]), s[\root]] },
    [[0, 9], [200000, 2], [600000, 7], [900000, 9]]);
~tEq.("...earlier, onto a segment's start: no copy",
    Looper.rotateSegments(segs, -0.4, 1).collect { |s| [us.(s[\start]), s[\root]] },
    [[0, 7], [300000, 9], [600000, 2]]);
~tEq.("...the segments given are not touched", segs.collect(_[\start]), [0, 0.4, 0.7]);
r = Looper.rotateResult((tau: 0.25, chordPeriod: 1, chordSegments: segs, downbeatPhase: 0.9,
    candidates: [(tau: 0.5, downbeatPhase: 0.1)]), 0.2, 2);
~tEq.("rotateResult: the chords round their own period, the downbeat round the loop, the readings' too",
    [r[\chordSegments].collect(_[\root]), us.(r[\downbeatPhase]), us.(r[\candidates][0][\downbeatPhase]), r[\tau]],
    [[9, 2, 7, 9], 1100000, 300000, 0.25]);
~tEq.("...a reading with no positions comes back as it was, a copy", Looper.rotateResult((tau: 0.5), 0.2, 2), (tau: 0.5));
~tEq.("withinLoop: what lay past the loop's end goes", Looper.withinLoop([[0.1], [3.4], [3.5], [-0.1]], 3.5), [[0.1], [3.4]]);
~tEq.("LooperKey.nearestBar: round the seam", [LooperKey.nearestBar([0, 1.75], 3.3, 3.5), LooperKey.nearestBar([0, 1.75], 1.0, 3.5)], [0, 1]);

// ---- arming ---------------------------------------------------------------------------
l = fresh.();
now = SystemClock.seconds;
~tPut.(l, \loopStartTime, now - 1.0);
l.shiftBeatLater;
~tEq.("a press while the loop plays arms a beat later for the next boundary, said, counted to",
    [l.beatShift, (l.beatShiftAt - (now + 2.5)).abs < 0.01, heard.asArray, l.upcoming(now).collect(_[\what])],
    [1, true, [[\beatShiftArmed, 1]], [\beatShift]]);
l.shiftBeatLater;
~tEq.("a second press adds a beat, for the same boundary", [l.beatShift, (l.beatShiftAt - (now + 2.5)).abs < 0.01], [2, true]);
l.shiftBeatEarlier; l.shiftBeatEarlier;
~tEq.("presses the other way take them back: none armed, said, nothing counted to",
    [l.beatShift, l.beatShiftAt, heard.asArray.last, l.upcoming(now)], [0, nil, [\beatShiftArmed, 0], []]);
13.do { l.shiftBeatLater };
~tEq.("13 of the loop's 14 beats later", l.beatShift, 13);
l.shiftBeatLater;
~tEq.("...and the 14th is the whole loop: no shift", [l.beatShift, l.beatShiftAt], [0, nil]);
l.shiftBeatEarlier;
~tEq.("earlier: -1", l.beatShift, -1);
~tEq.("nothing sent to the server yet: it goes a little before the boundary",
    [copies.size, ~tGet.(l, \server)[\bundles].size], [0, 0]);
l.timeline.cancelAll;

// Too near the boundary to send the loop before it: the one after.
l = fresh.();
now = SystemClock.seconds;
~tPut.(l, \loopStartTime, (now + 0.2) - ld);
l.shiftBeatLater;
~tEq.("a press 0.2 s before a boundary (under beatShiftLead and the margin) arms the one after",
    (l.beatShiftAt - (now + 0.2 + ld)).abs < 0.01, true);
l.timeline.cancelAll;

// ---- refused ------------------------------------------------------------------------------
[
    ["stopped", { |x| ~tPut.(x, \state, \stopped) }, "a loop has to be playing"],
    ["overdubbing", { |x| ~tPut.(x, \state, \overdubbing) }, "end the overdub first"],
    ["no reading", { |x| ~tPut.(x, \lastResult, nil) }, "no beat yet: the loop has no reading"],
    ["reversed", { |x| ~tPut.(x, \reverseFlag, true) }, "reversed: shift it forwards"],
    ["a reverse armed", { |x| ~tPut.(x, \reverseArmed, true) }, "reversed: shift it forwards"],
    ["half-time", { |x| ~tPut.(x, \halfTime, \on) }, "half-time: end it first"]
].do { |c|
    l = fresh.();
    ~tPut.(l, \loopStartTime, SystemClock.seconds - 1.0);
    c[1].(l);
    l.shiftBeatLater;
    ~tEq.("refused " ++ c[0] ++ ", saying why, nothing armed", [refused.asArray, l.beatShift], [[[\beatShift, c[2]]], 0]);
};
l = fresh.();
~tPut.(l, \loopStartTime, SystemClock.seconds - 1.0);
l.shiftBeatLater;
~tEq.("a roll is refused while a shift is armed (it would hold a moment of the loop that moves)",
    l.prRefusal(\roll), "a beat shift is armed");
l.recordNextLoop;
~tEq.("Rec next loop is refused while a shift is armed (the shift has its scratch)",
    refused.asArray.last, [\recordNextLoop, "a beat shift is armed"]);
l.timeline.cancelAll;

// ---- what drops it ------------------------------------------------------------------------
[
    ["a stop", { |x| x.stopPlayback }],
    ["a multiply", { |x| x.multiply(2) }],
    ["an undo", { |x| ~tPut.(x, \undoState, x.prUndoState); x.undo }]
].do { |c|
    l = fresh.();
    ~tPut.(l, \loopStartTime, SystemClock.seconds - 1.0);
    l.shiftBeatLater;
    c[1].(l);
    ~tEq.(c[0] ++ " drops an armed shift, said", [l.beatShift, l.beatShiftAt, heard.asArray.last], [0, nil, [\beatShiftArmed, 0]]);
};

// ---- sending, a little before the boundary ------------------------------------------
l = fresh.();
now = SystemClock.seconds;
~tPut.(l, \loopStartTime, now - 1.0);
l.shiftBeatLater;
l.timeline.routine(\beatShift) !? { |rt| rt.stop };
token = l.timeline.token(\beatShift);
sent = l.prBeatShiftSend(token);
~tEq.("sent: the loop copied into the scratch a beat later (scratch[x] = loop[x - beat]), in two",
    [sent, copies.asArray], [true, [[5, 7, bf, 0, n - bf], [5, 7, 0, n - bf, bf]]]);
b = ~tGet.(l, \server)[\bundles].last;
~tAssert.("...and one bundle sent", b.notNil);
~tEq.("...the bundle timed a block before the boundary", (b[0] - (l.beatShiftAt - 0.0015)).abs < 0.005, true);
~tEq.("...in it the engine reads the scratch, from its frame 0",
    b[1].detect { |m| m[0] == 15 } !? { |m| m.copyToEnd(2) }, [\bufnum, 7, \startFrame, 0]);
~tEq.("...and the slice table, a beat later",
    b[1].detect { |m| (m[0] == \b_setn) and: { m[1] == 77 } } !? { |m| m.copyToEnd(4).reject { |v| v == 1e9 }.copyRange(2, 7) },
    attacks.collect { |a| (a * sr).asInteger + bf });
l.shiftBeatLater;
~tEq.("once sent, a press is refused: it lands now", [refused.asArray.last, l.beatShift], [[\beatShift, "the beat shift lands now"], 1]);
~tEq.("...an overdub and a multiply wait for it", [l.prRefusal(\overdub), l.prRefusal(\multiply)],
    ["the beat shift lands now", "the beat shift lands now"]);
l.undo;
~tEq.("...and Undo", refused.asArray.last, [\undo, "the beat shift lands now"]);

// The earlier way round.
l = fresh.();
~tPut.(l, \loopStartTime, SystemClock.seconds - 1.0);
l.shiftBeatEarlier;
l.timeline.routine(\beatShift) !? { |rt| rt.stop };
l.prBeatShiftSend(l.timeline.token(\beatShift));
~tEq.("a beat earlier: scratch[x] = loop[x + beat]", copies.asArray, [[5, 7, n - bf, 0, bf], [5, 7, 0, bf, n - bf]]);

// What came between the press and the send takes it back.
l = fresh.();
~tPut.(l, \loopStartTime, SystemClock.seconds - 1.0);
l.shiftBeatLater;
l.timeline.routine(\beatShift) !? { |rt| rt.stop };
~tPut.(l, \state, \overdubbing);
sent = l.prBeatShiftSend(l.timeline.token(\beatShift));
~tEq.("an overdub begun before the send: nothing copied, taken back, saying why",
    [sent, copies.size, l.beatShift, refused.asArray.last],
    [false, 0, 0, [\beatShift, "end the overdub first: the beat shift is taken back"]]);

// ---- landing ------------------------------------------------------------------------------
kA = (root: 2, pcs: [0, 2, 4, 5, 7, 9, 11], name: "Dorian");
kB = (root: 7, pcs: [0, 2, 4, 5, 7, 9, 11], name: "Mixolydian");
keyOf = { |x|
    x.keyPart.instVarPut(\grid, (first: 0.2, period: ld, starts: [0, 1.75], posOf: { |t| t }));
    x.keyPart.instVarPut(\key, (root: 2, pcs: kA[\pcs], name: "Dorian", core: false, heard: (pcs: kA[\pcs], name: "Dorian"),
        inside: 0.9, margin: 0.05, cents: 0, chroma: 0 ! 12, period: ld,
        sections: [(from: 0, to: 1, key: kA, at: 0), (from: 1, to: 2, key: kB, at: 1.75)]));
};
l = fresh.();
keyOf.(l);
~tPut.(l, \loopStartTime, SystemClock.seconds - 1.0);
l.shiftBeatLater;
l.timeline.routine(\beatShift) !? { |rt| rt.stop };
token = l.timeline.token(\beatShift);
l.prBeatShiftSend(token);
p = l.onsetPattern.copy;
l.prBeatShiftLands(token);
~tEq.("landed: the scratch is the loop from frame 0, the old loop the undo buffer, the old undo buffer the scratch",
    [~tGet.(l, \buffer)[\bufnum], ~tGet.(l, \startFrame), ~tGet.(l, \undoBuffer)[\bufnum], l.chainPart.scratch[\bufnum]],
    [7, 0, 5, 6]);
~tEq.("...nothing armed, said: \\beatShift 1",
    [l.beatShift, heard.asArray.select { |h| h[0] == \beatShift }], [0, [[\beatShift, 1]]]);
~tEq.("...the onset notes a beat later, each with its strength",
    l.onsetPattern.collect { |q| [q[0].round(1e-6), q[1]] }, attacks.collect { |a| [(a + beat).round(1e-6), 1.0] });
~tEq.("...the slices a beat later", l.slicesPart.instVarAt(\starts), attacks.collect { |a| (a * sr).asInteger + bf });
~tEq.("...the readings' chords a beat later, the one the seam falls in again at 0",
    [l.lastResult[\chordSegments], l.analysedResult[\chordSegments]].collect { |s| s.collect { |x| [x[\start], x[\root]] } },
    [[[0, 7], [0.25, 2], [2.0, 7]], [[0, 7], [0.25, 2], [2.0, 7]]]);
~tEq.("...the take's onsets a beat later, what lay past the loop's end gone",
    l.takeOnsets.collect { |q| q[0].round(1e-6) }, attacks.collect { |a| (a + beat).round(1e-6) });
~tEq.("...the waveform's peaks too, to the column", l.wavePart.peaks[73].round(1e-6), (0 / 1024));
~tEq.("...the key's sections a beat later, onto the nearest bar line (where they were), the first note with them",
    [l.keyPart.key[\sections].collect { |s| [s[\from], s[\to], s[\key][\name]] }, us.(l.keyPart.instVarAt(\grid)[\first])],
    [[[0, 1, "Dorian"], [1, 2, "Mixolydian"]], 450000]);
~tEq.("...Undo's state is the loop's as it was", [~tGet.(l, \undoState)[\startFrame], ~tGet.(l, \undoState)[\onsetNotePattern]],
    [0, p]);

// Undo takes it back.
copies.clear;
l.undo;
~tEq.("Undo: the old loop copied back, the onset notes, the slices and the onsets where they were",
    [copies.asArray.first, l.onsetPattern.collect { |q| q[0].round(1e-6) }, l.slicesPart.instVarAt(\starts),
        l.takeOnsets.collect { |q| q[0].round(1e-6) }],
    [[5, 7, 0, 0, -1], attacks.collect(_.round(1e-6)), attacks.collect { |a| (a * sr).asInteger },
        (attacks ++ [3.6]).collect(_.round(1e-6))]);

// A shift of four beats moves a section to the other bar line.
l = fresh.();
keyOf.(l);
l.keyPart.rotate(1.0);
~tEq.("the key's sections a second later: the one at bar 2 nearer bar 1 now, and the other way round",
    l.keyPart.key[\sections].collect { |s| [s[\from], s[\to], s[\at], s[\key][\name]] },
    [[0, 1, 0, "Mixolydian"], [1, 2, 1.75, "Dorian"]]);

// A stop between the send and the landing: the switch went to an engine that
// is gone.
l = fresh.();
~tPut.(l, \loopStartTime, SystemClock.seconds - 1.0);
l.shiftBeatLater;
l.timeline.routine(\beatShift) !? { |rt| rt.stop };
token = l.timeline.token(\beatShift);
l.prBeatShiftSend(token);
~tPut.(l, \engineSynth, ~tStubSynth.(l, \looperEngine));
l.prBeatShiftLands(token);
~tEq.("a new engine since the send: the buffers as they were, nothing moved",
    [~tGet.(l, \buffer)[\bufnum], l.onsetPattern.first[0], l.beatShift, heard.asArray.select { |h| h[0] == \beatShift }],
    [5, attacks.first, 0, []]);
}.value;
