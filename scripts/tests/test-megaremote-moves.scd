// The AI's moves on the loop's grid, and the players' cues (roadmap item 25,
// ideas 9 and 8; docs/dev/ai-tool.md section 18): MeterDecision.edgeIn, the
// next bar line or beat group's head; a change asked `when` bar, group or
// pass armed for that line (its time, Perform's count, the context, the
// window's word), landing there and checked then, cancelled before; a loop
// not playing lands it at once; and the cues the AI waits for.

if(~tAssert.isNil) { (thisProcess.nowExecutingPath.dirname +/+ "_harness.scd").load };
~tFile.("test-megaremote-moves");

{
var ask, reading, l, said, src, r, now, got, o, move, ctx, near, mode0;

// The request's text answered, as it reads back from its JSON.
ask = { |remote, text| MegaFiles.parseObject(MegaFiles.json(remote.handle(text))) };
near = { |a, b, tol = 0.02| (a - b).abs < tol };

// ---- the lines -------------------------------------------------------------------------
// 7+7+7+8/8 at an eighth of 0.25 s: bars from beats 0, 7, 14, 21, the loop 29
// beats, 7.25 s. 7/8 groups 2+2+3, 8/8 2+2+2+2.
reading = (numerator: 7, denominator: 8, bpm: 120, k: 4, sub: 1, tau: 0.25, loopDur: 7.25, bars: [7, 7, 7, 8]);
~tEq.("the next bar line: from the top, the second bar's", MeterDecision.edgeIn(0, reading, 7.25, \bar), 1.75);
~tEq.("...from on a line, the one after it (strictly after)", MeterDecision.edgeIn(1.75, reading, 7.25, \bar), 1.75);
~tAssert.("...from the middle of the third bar, the fourth's",
    near.(MeterDecision.edgeIn(4.0, reading, 7.25, \bar), 1.25, 1e-9));
~tAssert.("...in the last bar, the loop's start (its end)", near.(MeterDecision.edgeIn(7.0, reading, 7.25, \bar), 0.25, 1e-9));
~tEq.("the next group's head: 2+2+3, so beat 2 from the top", MeterDecision.edgeIn(0, reading, 7.25, \group), 0.5);
~tAssert.("...from beat 5 of a 7/8 bar (its third group), the next bar's",
    near.(MeterDecision.edgeIn(1.1, reading, 7.25, \group), 0.65, 1e-9));
~tAssert.("...in the 8/8 bar, its groups of two",
    near.(MeterDecision.edgeIn(5.3, reading, 7.25, \group), 0.45, 1e-9)
        and: { near.(MeterDecision.edgeIn(6.8, reading, 7.25, \group), 0.45, 1e-9) });
~tAssert.("an overdub's reading counts from its downbeat",
    near.(MeterDecision.edgeIn(0, reading.copy.put(\downbeatPhase, 0.25), 7.25, \bar), 0.25, 1e-9));
~tEq.("no grid, no line", [MeterDecision.edgeIn(0, (error: \insufficientOnsets), 7.25, \bar),
    MeterDecision.edgeIn(0, reading, 0, \bar), MeterDecision.edgeIn(nil, reading, 7.25, \bar)], [nil, nil, nil]);

// ---- a move armed, landed, cancelled ---------------------------------------------------------
// The loop playing, two seconds into its first pass (beat 8: the second
// bar's second beat).
l = ~tLooper.();
l.instVarPut(\lastResult, reading);
l.instVarPut(\loopFrames, (7.25 * 48000).asInteger);
l.instVarPut(\state, \playing);
now = SystemClock.seconds;
l.timeline.restart(now - 2.0);
l.timeline.newLoop(now - 2.0);
said = List.new;
src = (looper: l, say: { |m| said.add(m) });
r = MegaRemote({ src });
l.upcomingMore = { r.upcoming };
// The cutter's mode as it starts (Insert), to see that a move has not landed.
mode0 = l.bbcutMode;

// The line a move asks for: the first after landLead from now (2.15 s in).
~tAssert.("landingAt: the next bar line (3.5 s in), the next group's head (2.25 s in), the next pass (7.25 s in)",
    near.(MegaRemote.landingAt(l, "bar", now + 0.15), now + 1.5)
        and: { near.(MegaRemote.landingAt(l, "group", now + 0.15), now + 0.25) }
        and: { near.(MegaRemote.landingAt(l, "pass", now + 0.15), now + 5.25) },
    [MegaRemote.landingAt(l, "bar", now + 0.15) - now, MegaRemote.landingAt(l, "group", now + 0.15) - now,
        MegaRemote.landingAt(l, "pass", now + 0.15) - now].asString);
// Half-time landed on the loop's start two seconds ago: 2.15 s on the wall
// is 1.075 s of the loop (beat 4.3), the next group's head beat 7 (1.75 s),
// 0.675 s of the loop away, 1.35 s on the wall.
l.timeline.speedFrom(0.5, now - 2.0, now - 2.0);
~tAssert.("...at half-time a beat takes twice as long on the wall clock",
    near.(MegaRemote.landingAt(l, "group", now + 0.15) - now, 1.5, 0.03),
    (MegaRemote.landingAt(l, "group", now + 0.15) - now).asString);
l.timeline.speedFrom(1, now, nil);
l.timeline.restart(now - 2.0);
l.timeline.newLoop(now - 2.0);

got = ask.(r, "{\"command\": \"set_cutter\", \"args\": {\"mode\": \"gate\", \"when\": \"bar\"}}");
o = got.at("result");
~tEq.("set_cutter when bar: armed, not yet in; its id, what it changes, how far its line is",
    [got.at("ok"), o.at("armed"), o.at("id"), o.at("what"), o.at("when"), near.(o.at("inSeconds"), 1.5, 0.05),
        l.bbcutMode, r.moves.size, r.changeCount],
    [true, true, 1, "the cutter", "bar", true, mode0, 1, 0]);
~tAssert.("...the window says it, and what it waits for", said.last.contains("the next bar line"), said.last);
~tEq.("...Perform's count counts to it", l.upcoming(SystemClock.seconds).collect { |e| [e[\what], e[\label]] },
    [[\ai, "the cutter"]]);
ctx = ask.(r, "{\"command\": \"context\"}").at("result");
o = ctx.at("aiMoves");
~tEq.("...the context lists it waiting, as the count does",
    [o.at("waiting").size, o.at("waiting")[0].at("id"), o.at("waiting")[0].at("what"), o.at("landed"),
        ctx.at("loop") !? { |lp| lp.at("state") }],
    [1, 1, "the cutter", [], "playing"]);
~tAssert.("...and now.coming has it", ctx.at("now").at("coming").any { |c| c.at("what") == "ai" });

// On its line (the clock's call, made here): in, as if asked then.
move = r.moves.first;
r.prLand(move);
o = r.landed.last;
~tEq.("on its line it goes in: the mode, a change revert can take back, kept as landed",
    [l.bbcutMode, r.changeCount, r.moves.size, o[\ok], o[\label], l.upcoming(SystemClock.seconds).size],
    [\gate, 1, 0, true, "the cutter", 0]);
r.prLand(move);
~tEq.("...the clock's call a second time does nothing", [r.changeCount, r.landed.size], [1, 1]);
~tEq.("...revert takes it back as any change", [ask.(r, "{\"command\": \"revert\"}").at("ok"), l.bbcutMode], [true, mode0]);

got = ask.(r, "{\"command\": \"set_cutter\", \"args\": {\"mode\": \"blend\", \"when\": \"group\"}}");
~tEq.("a move is checked as it lands: armed now...", [got.at("ok"), r.moves.size], [true, 1]);
r.prLand(r.moves.first);
o = r.landed.last;
~tEq.("...refused on its line, changing nothing, said in the window and kept with why",
    [o[\ok], o[\error].notNil, l.bbcutMode, r.changeCount, said.last.contains("did not land")],
    [false, true, mode0, 0, true]);
o = ask.(r, "{\"command\": \"context\"}").at("result").at("aiMoves").at("landed");
~tEq.("...the context's landed: both, the second with its error",
    [o.size, o[0].at("ok"), o[1].at("ok"), o[1].at("error").isString], [2, true, false, true]);

ask.(r, "{\"command\": \"set_grains\", \"args\": {\"followChords\": true, \"when\": \"pass\"}}");
ask.(r, "{\"command\": \"set_cutter\", \"args\": {\"mode\": \"gate\", \"when\": \"bar\"}}");
got = ask.(r, "{\"command\": \"cancel_moves\", \"args\": {\"ids\": [3]}}");
~tEq.("cancel_moves by id: that one gone, the other still waits",
    [got.at("ok"), got.at("result").at("cancelled"), r.moves.collect { |m| m[\label] }.asArray],
    [true, [3], ["the cutter"]]);
got = ask.(r, "{\"command\": \"cancel_moves\"}");
~tEq.("...with no ids, every one; nothing landed", [got.at("result").at("cancelled"), r.moves.size, l.granularFollowChords,
    l.bbcutMode], [[4], 0, false, mode0]);
~tEq.("...ids that are no list of numbers are refused",
    ask.(r, "{\"command\": \"cancel_moves\", \"args\": {\"ids\": \"all\"}}").at("ok"), false);

// A line nearer than landLead is decided already: 2.15 s in, the next
// group's head (2.25 s) is 0.1 s away, so the move takes the one after (2.75 s).
now = SystemClock.seconds;
l.timeline.restart(now - 2.15);
l.timeline.newLoop(now - 2.15);
got = ask.(r, "{\"command\": \"set_cutter\", \"args\": {\"mode\": \"gate\", \"when\": \"group\"}}");
~tAssert.("a line nearer than landLead is the next one's", near.(got.at("result").at("inSeconds"), 0.6, 0.03),
    got.at("result").at("inSeconds").asString);
ask.(r, "{\"command\": \"cancel_moves\"}");
l.timeline.restart(now - 2.0);
l.timeline.newLoop(now - 2.0);

// A drum change goes in the drums' lead (and its margin) before its line, as
// a drum preset recalled for a bar line does: the steps before the line are
// decided by then, those from it not yet. The cutter's on the line itself.
{
    var stub = ~tStubServer.(), sa = ~tCheck.("a MegaSA is made on the stub", { MegaSA(stub) }), d;
    if(sa.notNil) {
        d = sa.drums;
        src[\sa] = sa;
        ask.(r, "{\"command\": \"set_drum_pattern\", \"args\": {\"on\": true, \"when\": \"bar\"}}");
        ask.(r, "{\"command\": \"set_cutter\", \"args\": {\"mode\": \"gate\", \"when\": \"bar\"}}");
        ~tAssert.("a drum move lands the drums' lead and margin before its line; the cutter's on it",
            near.(r.moves[0][\at] - r.moves[0][\landAt], d.lead + d.margin, 1e-6)
                and: { r.moves[1][\at] == r.moves[1][\landAt] },
            r.moves.collect { |m| m[\at] - m[\landAt] }.asString);
        ~tEq.("...the window names them", r.moves.collect { |m| m[\label] }.asArray, ["the drums", "the cutter"]);
        ask.(r, "{\"command\": \"cancel_moves\"}");
        src[\sa] = nil;
        sa.free;
    };
}.value;

// ---- refused, or at once ----------------------------------------------------------------
~tEq.("when that is none is refused",
    [ask.(r, "{\"command\": \"set_cutter\", \"args\": {\"mode\": \"gate\", \"when\": \"soon\"}}").at("ok"), r.moves.size],
    [false, 0]);
got = ask.(r, "{\"command\": \"set_chain\", \"args\": {\"when\": \"bar\"}}");
~tEq.("...and when on a change that lands at once (the chains)",
    [got.at("ok"), got.at("error").contains("set_cutter")], [false, true]);
got = ask.(r, "{\"command\": \"set_cutter\", \"args\": {\"mode\": \"gate\", \"when\": \"now\"}}");
~tEq.("when now is at once", [got.at("ok"), l.bbcutMode, r.moves.size], [true, \gate, 0]);
l.instVarPut(\reverseFlag, true);
got = ask.(r, "{\"command\": \"set_cutter\", \"args\": {\"mode\": \"mix\", \"when\": \"bar\"}}");
~tEq.("backwards, a bar line is refused (a pass is not)",
    [got.at("ok"), got.at("error").contains("backwards"),
        ask.(r, "{\"command\": \"set_cutter\", \"args\": {\"mode\": \"mix\", \"when\": \"pass\"}}").at("ok"), r.moves.size],
    [false, true, true, 1]);
ask.(r, "{\"command\": \"cancel_moves\"}");
l.instVarPut(\reverseFlag, false);
l.instVarPut(\lastResult, (numerator: nil, denominator: nil, error: \insufficientOnsets));
got = ask.(r, "{\"command\": \"set_cutter\", \"args\": {\"mode\": \"mix\", \"when\": \"group\"}}");
~tEq.("no reading, no grid: refused, saying to use pass", [got.at("ok"), got.at("error").contains("pass")], [false, true]);
l.instVarPut(\lastResult, reading);
l.instVarPut(\state, \stopped);
got = ask.(r, "{\"command\": \"set_cutter\", \"args\": {\"mode\": \"mix\", \"when\": \"bar\"}}");
~tEq.("a loop not playing: it lands at once, and says so",
    [got.at("ok"), l.bbcutMode, r.moves.size, got.at("result").at("landed").contains("not playing")],
    [true, \mix, 0, true]);
l.instVarPut(\state, \playing);
ask.(r, "{\"command\": \"set_cutter\", \"args\": {\"mode\": \"gate\", \"when\": \"pass\"}}");
move = r.moves.first;
r.stop;
r.prLand(move);
~tEq.("a move still waiting when AI apps are shut out never lands", [r.moves, l.bbcutMode], [nil, \mix]);

// ---- cues -------------------------------------------------------------------------------
r = MegaRemote({ src });
o = ask.(r, "{\"command\": \"cue\"}").at("result");
~tEq.("no cue yet: a count of none, no last", [o.at("count"), o.at("last"), o.at("about").contains("brief")], [0, nil, true]);
r.cue(2);
r.cue(7);
r.cue(0);
o = ask.(r, "{\"command\": \"context\"}").at("result").at("cue");
~tEq.("a cue counted, its number the last; numbers outside 1 to 4 are none",
    [o.at("count"), o.at("last").at("number"), o.at("last").at("secondsAgo") < 1], [1, 2, true]);
~tAssert.("...the window says it", said.last == "Cue 2 for the AI", said.last);
~tAssert.("the MIDI map has four cues, driven through the remote",
    File.readAllString(Looper.repoRoot +/+ "scripts" +/+ "setup-miditargets.scd").contains("(\"ai.cue.\" ++ n).asSymbol"));
~tEq.("the bridges' tool list: wait_for_cue the bridge's own, cancel_moves passed on, when on the six that land",
    { var spec = MegaFiles.parseObject(File.readAllString(Looper.repoRoot +/+ "tools" +/+ "mcp-tools.json"));
        var tools = spec.at("tools");
        [tools.any { |t| t.at("name") == "wait_for_cue" }, spec.at("passedOn").includesEqual("wait_for_cue"),
            spec.at("passedOn").includesEqual("cancel_moves"),
            tools.select { |t| t.at("inputSchema").at("properties").includesKey("when") }.collect { |t| t.at("name") }.asArray.sort] }.value,
    [true, false, true, MegaRemote.landable.copy.sort]);
}.value;
