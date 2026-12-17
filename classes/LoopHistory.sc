// megalooper — what happened to the loop, in words an AI app can hold a
// player's instructions against (roadmap item 25, idea 12, 2026-12-17).
//
// An AI told to "wait until we loop the second time, then come in with
// drums" took a multiply of the first loop for the second loop: a multiply
// keeps the loop playing and copies it, so all it saw was a reading with
// twice the bars, and nothing named the change. Here the loop's events are
// kept by name, with their times and the pass they came in, since megalooper
// started: a take, an overdub and its end, a multiply, a next loop, an undo
// and what it took back, a stop, a play, half-time, a beat shift, a new
// reading, a clear. `number` says which loop is playing, counted since
// megalooper started: a take or a next loop is the next one; an overdub, a
// multiply or half-time keeps it. A clear is one event among the others
// and resets nothing: the duo's "record another loop" is a clear and a new
// take (a take starts only from no loop), and until 2026-12-17's rig test
// the clear emptied the history, so the second take read as the first.
// `takes` counts the takes alone: in the second rig test a Record next loop
// counted as the "second loop" and the drums came in before the second take.
// The passes are the timeline's (LoopTimeline.passAt).
//
// The Looper says what happened: prLogEvent's events (heard, whether a set
// is being recorded or not; the set's log keeps its own), and the take, the
// next loop, the undo and the clear, which it says here when they are done
// (took, chained, undone, cleared). MegaRemote reads it into the context.
LoopHistory {
    // The most events kept: the oldest go first.
    classvar <>maxEvents = 40;
    var looper;
    // (what:, at: SystemClock seconds, pass:, and what the event says), oldest first.
    var <events;
    // How many loops have been made since megalooper started (takes and next
    // loops), and how many of them were takes; one taken back by an undo,
    // uncounted.
    var <count = 0, <takes = 0;
    // What an undo would take back: the newest event that made the Looper's
    // undo snapshot (a take's record, then the take; an overdub, a multiply,
    // a next loop, a beat shift). One level, as the Looper's: nil once taken
    // back, until the next.
    var undoTarget;

    *new { |looper| ^super.newCopyArgs(looper).init }

    init { events = List.new }

    // The number of the loop there is (stopped or playing): nil with none.
    number { ^if(looper.loopFrames > 0) { count } }

    // prLogEvent's events, renamed for the AI; those said elsewhere (a take,
    // a next loop, an undo, a clear) or not about the loop (the threshold, a
    // reading armed) are left out.
    heard { |ev, fields|
        var f = fields ? ();
        switch(ev,
            \recordStart, { this.add(\record) },
            \overdubStart, { this.add(\overdub) },
            \overdubEnd, { this.add(\overdubEnd) },
            \multiply, { this.add(\multiply, (factor: f[\factor])) },
            \stop, { this.add(\stop) },
            \play, { this.add(\play) },
            \halfTime, { this.add(\halfTime, (on: (f[\speed] ? 1) < 1)) },
            \beatShift, { this.add(\beatShift, (beats: f[\beats])) },
            \readingLanded, { this.add(\reading, this.prSignature) },
            \overdubDetect, { if(f[\outcome] == \applied) { this.add(\reading, this.prSignature) } }
        )
    }

    // A take plays: the next loop's number, its first pass.
    took {
        count = count + 1;
        takes = takes + 1;
        this.add(\take, (loop: count, take: takes));
    }

    // A next loop plays, made of `reps` passes of the one before.
    chained { |reps|
        count = count + 1;
        this.add(\nextLoop, (loop: count, passes: reps));
    }

    // An undo takes back undoTarget. A take (always made from no loop) goes,
    // and no loop is left; a next loop goes, and the loop before it plays;
    // either way its number is free again. A take still recording never was
    // a loop. `stopped`: the undo stopped the loop on its way to none, a
    // stop the player did not ask for.
    undone { |stopped = false|
        var undid = undoTarget;
        undoTarget = nil;
        if(stopped and: { events.notEmpty } and: { events.last[\what] == \stop }) { events.pop };
        undid !? { |e| e[\undone] = true };
        if(undid.notNil and: { #[\take, \nextLoop].includes(undid[\what]) }) { count = (count - 1).max(0) };
        if(undid.notNil and: { undid[\what] == \take }) { takes = (takes - 1).max(0) };
        this.add(\undo, (undid: undid !? { |e| e[\what] }));
    }

    // The loop cleared: said, nothing reset (the next take is the next
    // loop); nothing left to undo, as the Looper's. `stopped`: the clear
    // stopped the loop, a stop of its own, left out.
    cleared { |stopped = false|
        undoTarget = nil;
        if(stopped and: { events.notEmpty } and: { events.last[\what] == \stop }) { events.pop };
        this.add(\clear);
    }

    add { |what, more|
        var e = (what: what, at: SystemClock.seconds, pass: looper.loopPass);
        more !? { |m| e.putAll(m) };
        events.add(e);
        if(#[\record, \take, \overdub, \multiply, \nextLoop, \beatShift].includes(what)) { undoTarget = e };
        while { events.size > maxEvents } { events.removeAt(0) };
    }

    // The reading in force, as the window shows it ("7+7+7+8/8").
    prSignature {
        ^(signature: looper.lastResult !? { |r| if(r[\denominator].notNil) { MeterAnalyzer.sigString(r) } })
    }
}
