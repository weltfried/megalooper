// What happened to the loop, in words for an AI app (roadmap item 25, idea
// 12): the passes (LoopTimeline.passAt), counted on through a multiply,
// half-time, a stop and a play, from 1 again at a new loop; the loop's events
// by name and which loop is playing (LoopHistory), kept with no set being
// recorded; and both in the AI's context (loop.number, loop.events,
// now.pass). The cases that asked for it: an AI told to wait for "the second
// loop" took a multiply of the first for it; and the duo's second loop is a
// clear and a new take, which read as the first until the count went on
// across a clear (the rig test, 2026-12-17).

if(~tAssert.isNil) { (thisProcess.nowExecutingPath.dirname +/+ "_harness.scd").load };
~tFile.("test-loop-history");

{
var per = 2.0, moving = true, tl = LoopTimeline({ per }, { moving });
var make, l, t, h, o, whats, ev;

// ---- the passes, on the timeline ------------------------------------------------
tl.restart(100.0);
tl.newLoop(100.0);
~tEq.("a new loop plays its first pass", tl.passAt(101.0), 1);
~tEq.("...its second from its first boundary on, the boundary itself included",
    [tl.passAt(101.99), tl.passAt(102.0), tl.passAt(103.9)], [1, 2, 2]);
~tEq.("...looks need not come every pass: three boundaries at once", tl.passAt(108.5), 5);
// A multiply at 108.5: the Looper folds after the length changes.
per = 4.0;
tl.fold(108.5);
~tEq.("a multiply: the count goes on, the passes twice as long from then on",
    [tl.passAt(108.6), tl.passAt(111.9), tl.passAt(112.0)], [5, 5, 6]);
tl.speedFrom(0.5, 112.0, 112.0);
~tEq.("half-time landing on a boundary already counted: not counted again, the passes twice as long again",
    [tl.passAt(112.1), tl.passAt(119.9), tl.passAt(120.0)], [6, 6, 7]);
tl.speedFrom(1, 120.0, nil);
~tEq.("...back to full speed: the anchor's grid", [tl.passAt(123.9), tl.passAt(124.0)], [7, 8]);
// A stop at 125 (the Looper folds after its change of state), a play at 140.
moving = false;
tl.fold(125.0);
~tEq.("stopped, no pass goes by", tl.passAt(140.0), 8);
tl.restart(140.0);
tl.nextPass(140.0);
moving = true;
tl.fold(140.0);
~tEq.("a play from the stop starts the next pass, from the loop's top",
    [tl.passAt(140.5), tl.passAt(143.9), tl.passAt(144.0)], [9, 9, 10]);
~tEq.("a look just after a boundary...", tl.passAt(148.01), 11);
tl.speedFrom(0.5, 148.0, 148.0);
~tEq.("...then half-time stamped at that boundary, a moment earlier: counted once, never back in time",
    [tl.passAt(148.02), tl.passAt(155.9), tl.passAt(156.0)], [11, 11, 12]);
tl.speedFrom(1, 156.0, nil);
~tEq.("back to full speed on the anchor's grid, then a look just after its boundary at 160...",
    [tl.passAt(159.9), tl.passAt(160.5)], [12, 13]);
tl.speedFrom(1, 159.5, nil);
~tEq.("...then a change stamped before the look and before that boundary (a routine's logical time): "
    "taken as at the look, the boundary not counted twice", [tl.passAt(160.6), tl.passAt(163.9), tl.passAt(164.0)], [13, 13, 14]);
tl.restart(170.0);
tl.newLoop(170.0);
~tEq.("a new loop: its first pass again", tl.passAt(170.5), 1);
~tEq.("the boundaries crossed: none while it does not move",
    LoopTimeline.crossed((origin: 0, period: 1, moving: false), 0, 10), 0);
~tEq.("...from before its anchor, those after the anchor",
    LoopTimeline.crossed((origin: 5, period: 1, moving: true), 0, 7.5), 2);
~tEq.("...a boundary a few ulps short of itself (0.7 / 0.1 is 6.999…) still counts",
    LoopTimeline.crossed((origin: 0, period: 0.1, moving: true), 0, 0.7), 7);
~tEq.("...and no length, none", LoopTimeline.crossed((origin: 0, period: 0, moving: true), 0, 10), 0);

// ---- the history on its own --------------------------------------------------------
l = ~tLooper.();
h = l.historyPart;
~tEq.("nothing yet: none counted, no events, no loop's number, no pass",
    [h.count, h.events.size, l.loopNumber, l.loopPass], [0, 0, nil, nil]);
h.took;
h.chained(4);
~tEq.("a take is loop 1, a next loop loop 2, with the passes it was made of",
    [h.count, h.events.collect { |e| [e[\what], e[\loop]] }.asArray, h.events.last[\passes]],
    [2, [[\take, 1], [\nextLoop, 2]], 4]);
~tEq.("...one take among them: a next loop is no take (it came in for the second take, rig test 2)",
    [h.takes, h.events.first[\take], h.events.last[\take]], [1, 1, nil]);
h.undone;
~tEq.("an undo of the next loop: loop 1 again, and the next loop marked taken back",
    [h.count, h.events.last[\what], h.events.last[\undid], h.events[1][\undone]], [1, \undo, \nextLoop, true]);
h.undone;
~tEq.("...a second undo restores the same snapshot: nothing more taken back", [h.count, h.events.last[\undid]], [1, nil]);
h.heard(\recordStart, ());
h.undone;
~tEq.("a take still recording, undone: it never was a loop, the count stays", [h.count, h.events.last[\undid]],
    [1, \record]);
45.do { h.heard(\stop, ()) };
~tEq.("at most " ++ LoopHistory.maxEvents ++ " events, the oldest gone first",
    [h.events.size, h.events.first[\what]], [LoopHistory.maxEvents, \stop]);
h.heard(\threshold, (value: 0.4));
h.heard(\readingArmed, ());
h.heard(\take, ());
~tEq.("what is not about the loop, or said elsewhere (a take), is left out", h.events.last[\what], \stop);
h.heard(\overdubStart, ());
h.cleared;
~tEq.("a clear: said, nothing reset, the count kept", [h.count, h.events.last[\what], h.events.size],
    [1, \clear, LoopHistory.maxEvents]);
h.undone;
~tEq.("...and nothing left to undo, as the Looper's", h.events.last[\undid], nil);

// ---- the Looper's own gestures ------------------------------------------------------
// A looper with no loop, ready, its buffers and busses objects on the stub
// (none allocated), the overdub analysis off so nothing listens for OSC.
make = {
    var lp = ~tLooper.(), sv = ~tGet.(lp, \server);
    ~tPut.(lp, \buffer, Buffer.new(sv, 192000, 1, 0));
    ~tPut.(lp, \undoBuffer, Buffer.new(sv, 192000, 1, 1));
    ~tPut.(lp, \nextBuffer, Buffer.new(sv, 192000, 1, 2));
    ~tPut.(lp, \outBus, Bus.audio(sv, 2));
    ~tPut.(lp, \phaseBus, Bus.control(sv, 1));
    ~tPut.(lp, \insertBus, Bus.control(sv, 1));
    ~tPut.(lp, \tapGainBus, Bus.control(sv, 1));
    ~tPut.(lp, \inChannelCount, 1);
    ~tPut.(lp, \analyzeOverdubs, false);
    ~tPut.(lp, \ready, true);
    lp
};
whats = { |lp| lp.historyPart.events.collect { |e| e[\what] }.asArray };
l = make.();
l.trigger;
// A two-second take: its press two seconds ago.
~tPut.(l, \recStartTime, SystemClock.seconds - 2.0);
l.trigger;
~tEq.("a take by hand: it plays, loop 1, its first pass, recorded and taken in the history",
    [l.state, l.loopNumber, l.loopPass, whats.(l)], [\playing, 1, 1, [\record, \take]]);
~tEq.("...with no set being recorded", ~tGet.(l, \sessionRec), nil);
// Five seconds into it: its third pass.
t = SystemClock.seconds;
l.timeline.restart(t - 5.0);
l.timeline.newLoop(t - 5.0);
~tEq.("five seconds into a two-second loop: its third pass", l.loopPass, 3);
l.multiply;
~tEq.("a multiply: its passes four seconds from now on, the next at 3 s from now, not at 1 s",
    [l.timeline.copy.passAt(t + 2.9), l.timeline.copy.passAt(t + 3.1)], [3, 4]);
~tEq.("...still loop 1, still its third pass, and named",
    [l.loopNumber, l.loopPass, whats.(l).last, l.historyPart.events.last[\factor], l.historyPart.events.last[\pass]],
    [1, 3, \multiply, 2, 3]);
l.undo;
~tEq.("an undo: the multiply taken back, by name", [whats.(l).last, l.historyPart.events.last[\undid],
    l.historyPart.events[2][\undone], l.loopNumber], [\undo, \multiply, true, 1]);
~tEq.("...two-second passes again", [l.timeline.copy.passAt(t + 0.9), l.timeline.copy.passAt(t + 1.1)], [3, 4]);
l.trigger;
l.trigger;
~tEq.("an overdub and its end", whats.(l).keep(-2), [\overdub, \overdubEnd]);
l.stopPlayback;
// Asked of a copy first: a look of its own would fold the count.
~tEq.("a stop: no pass goes by while stopped", l.timeline.copy.passAt(SystemClock.seconds + 10), 3);
~tEq.("...and it is named", [l.state, whats.(l).last, l.loopPass], [\stopped, \stop, 3]);
l.startPlay;
~tEq.("a play: from the loop's top, the next pass, said in it",
    [l.state, whats.(l).last, l.loopPass, l.historyPart.events.last[\pass]], [\playing, \play, 4, 4]);
~tEq.("...two-second passes from its start", [l.timeline.copy.passAt(SystemClock.seconds + 1.9),
    l.timeline.copy.passAt(SystemClock.seconds + 2.1)], [4, 5]);

// ---- in the AI's context ---------------------------------------------------------------
o = MegaRemote.loopOf(l);
~tEq.("the context: which loop, and its events by name, oldest first",
    [o.at("number"), o.at("events").collect { |e| e.at("what") }],
    [1, ["record", "take", "multiply", "undo", "overdub", "overdubEnd", "stop", "play"]]);
ev = o.at("events")[2];
~tEq.("...each with what it says, the pass it came in and how long ago; one taken back says so",
    [ev.at("factor"), ev.at("pass"), ev.at("undone"), ev.at("secondsAgo") < 5, o.at("events")[1].at("loop"),
        o.at("events")[3].at("undid")],
    [2, 3, true, true, 1, "multiply"]);
~tAssert.("...and the words are explained: a multiply is not a new loop",
    o.at("about").contains("not a new loop"), o.at("about"));
o = MegaRemote.nowOf(l, nil);
~tEq.("now says which pass is playing", o.at("pass"), 4);
~tAssert.("...and how it is counted", o.at("about").contains("pass: which time round"), "");
// What the brief for the drums holds against (docs/ai.md): the duo's
// "record another loop" is a clear and a new take; the drums on its second
// pass. A multiply is no new loop.
l.clear;
~tEq.("a clear: no loop's number, no pass; said, its own stop left out, the history kept",
    [l.loopNumber, l.loopPass, whats.(l).keep(-2), whats.(l).size], [nil, nil, [\play, \clear], 9]);
~tEq.("...in the context too", [MegaRemote.loopOf(l).at("number"), MegaRemote.nowOf(l, nil).at("pass")], [nil, nil]);
l.trigger;
~tPut.(l, \recStartTime, SystemClock.seconds - 2.0);
l.trigger;
~tEq.("a take after the clear: loop 2, the second take, its first pass (the duo's second loop)",
    [l.loopNumber, l.historyPart.takes, l.loopPass, l.historyPart.events.last[\loop], l.historyPart.events.last[\take],
        MegaRemote.loopOf(l).at("number"), MegaRemote.loopOf(l).at("takes"), MegaRemote.loopOf(l).at("events").last.at("take")],
    [2, 2, 1, 2, 2, 2, 2, 2]);
l.undo;
~tEq.("...undone: no loop, the take taken back, its number free again",
    [l.state, l.loopNumber, l.historyPart.count, l.historyPart.takes, l.historyPart.events.last[\undid], whats.(l).keep(-4)],
    [\empty, nil, 1, 1, \take, [\clear, \record, \take, \undo]]);
l.trigger;
~tPut.(l, \recStartTime, SystemClock.seconds - 2.0);
l.trigger;
~tEq.("...and the take after it is loop 2 again", [l.loopNumber, l.historyPart.events.last[\loop]], [2, 2]);
}.value;
