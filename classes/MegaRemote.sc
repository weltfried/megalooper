// megalooper as a tool for an AI app (docs/dev/ai-tool.md): a request names
// an id, its body is a JSON file in <userRoot>/remote/, and the answer is
// another one there, written whole. tools/megalooper-mcp.py asks; it is the
// bridge between an AI app speaking MCP and this.
//
// Who may ask: a message from 127.0.0.1 carrying the token of this boot, as
// the handshake file (<userRoot>/remote.json, mode 600) holds it beside the
// port sclang got. sclang's port listens on every interface, so a message
// from anywhere else is dropped unanswered, as is one with a wrong token.
//
// Reading: \ping, \context (what is playing and how it is set, where the
// playhead is, and the AI's own changes), \describe (what every setting
// means), \list_sets and \get_set (the sets recorded before: what was played,
// what the analyser heard and what the players changed; docs/dev/roadmap.md
// item 20, "the AI as the experimenter"). Writing: \set_drum_pattern (a
// pattern, the steps' kit, the drums' switch), \set_synth (the note
// sequencer's pattern, the Wave synth's settings, the sequencer's switch),
// \set_chain (built-in effects in, out and moved, settings, switches),
// \set_grains (the granular layer's settings, its window, its switch),
// \set_cutter (the cutter's voices, its mode, its switch), \revert (the AI's
// own changes, newest first), \save_drum_preset, \save_synth_preset,
// \save_sound, \save_grains_preset and \save_cutter_preset, \load_drum_preset
// and \load_synth_preset (the player's own presets, as the Drums and Synth
// views' menus recall them). Every change is snapshotted before it lands, so
// it can be taken back. A plugin is never put in or taken out by the AI, but
// by a synth preset of the player's that names one; the plugin playing before
// keeps its sound for a revert.
//
// Everything a request reads or changes comes from `source`, a function
// answering an Event (looper:, sa:, profile:, drumsPresetDir:,
// synthPresetDir:, soundDir:, grainsPresetDir:, cutterPresetDir:,
// grainParams:, say:, sessionDir:, playhead:, presetShown:, showPreset:), so a test hands it stubs; setup-remote.scd hands it
// the running ~looper and ~megaSA, the presets' folders, the Grains view's
// rows (grainParams: their labels, window ranges and tips), the window's
// status line (say: a function of a String) and the preset its Drums or
// Synth view shows as loaded (presetShown: a function of \drums or \synth
// answering a slug or nil; showPreset: of the part and a slug or nil, which
// selects it there).
MegaRemote {
    // The command being answered, nil between requests (handle).
    classvar <applying;
    var <source, <token, <port, responder, onShutDown, <started = false;
    // The AI's changes, oldest first: (part:, label:, data:, shown:), data
    // the part as it was just before the change: the drums' (preset:, on:,
    // onGiven:), preset their presetData, onGiven true when the change set
    // the switch, the synth's (notes:, wave:, on:, table:, instrument:, and
    // from a preset's load switched: true and instrumentState: the path the
    // plugin playing then wrote its sound to), the chains' (sound:, on: [[id,
    // flag] ...]), the grains' (preset:, on:) or the cutter's (preset:, on:),
    // preset the Looper's own preset data for them. shown, for the drums and
    // the synth where a window answers: [the slug its view showed as loaded,
    // or nil].
    var changes;
    // A preset's instrument waiting for the plugin playing now to write its
    // sound (a Function, run once), and how many such sounds were written
    // (their files are numbered).
    var pendingSwitch, stateCount = 0;
    // The AI's moves armed for the grid (roadmap item 25, idea 9), oldest
    // first: (id:, command:, args:, when:, at:, label:), `at` the wall time
    // (SystemClock seconds) of the line it lands on. `landed` the last few
    // that did: (id:, label:, when:, ok:, error:, at:). Cues (idea 8): how many
    // came, and the last (number:, at:).
    var <moves, <landed, moveCount = 0, <cueCount = 0, <lastCue;

    // Every notification it says (`changed(what, args...)`): a \state (its
    // arguments are the new value) or an \event (something that happened),
    // its arguments by name, in words. Its listeners (the window, MIDI, the
    // action log, which writes them into a set's log) rely on these; a test
    // holds the class to the table (test-notifications.scd).
    *notifications {
        ^(
            aiChanges: [\state, [\count], "how many of the AI's changes Revert can take back"],
            aiMoves: [\state, [\count], "how many of the AI's moves wait for their bar line, group or pass"],
            aiCue: [\event, [\number, \count], "a cue for the AI: its number (1 to 4) and how many so far"]
        )
    }

    *new { |source| ^super.newCopyArgs(source) }

    *formatName { ^"megalooper remote" }
    *version { ^1 }
    *oscPath { ^'/megalooper/remote' }
    *dir { ^MegaFiles.userRoot +/+ "remote" }
    *handshakePath { ^MegaFiles.userRoot +/+ "remote.json" }
    *requestPath { |id| ^this.dir +/+ id ++ ".request.json" }
    *replyPath { |id| ^this.dir +/+ id ++ ".reply.json" }
    // The sounds of the instrument plugins a preset's load replaced.
    *statesDir { ^this.dir +/+ "states" }
    // How long a preset's instrument waits for the old one's sound, at most.
    *switchWait { ^2 }

    // ---- starting and stopping ---------------------------------------------

    // Listens on `langPort` (sclang's own unless a test names another), with a
    // new token, and says so in the handshake file. Requests and replies left
    // from an earlier run are cleared: nobody waits for them any more.
    start { |langPort|
        var why;
        this.stop;
        port = langPort ? NetAddr.langPort;
        token = this.class.newToken;
        File.mkdir(this.class.dir);
        (this.class.dir +/+ "*.json").pathMatch.do { |p| File.delete(p) };
        (this.class.statesDir +/+ "*").pathMatch.do { |p| File.delete(p) };
        responder = OSCdef(\megalooperRemote, { |msg, time, addr| this.receive(msg, addr) },
            this.class.oscPath).permanent_(true);
        why = MegaFiles.writeNow(this.class.handshakePath, this.handshakeText);
        if(why.notNil) {
            ("MegaRemote: the handshake was not written to " ++ this.class.handshakePath
                ++ " (" ++ why ++ "); no AI app can reach megalooper.").warn;
        } {
            ("chmod 600 " ++ this.class.handshakePath.shellQuote).systemCmd;
        };
        onShutDown = { this.stop };
        ShutDown.add(onShutDown);
        started = true;
    }

    // Stops listening and removes the handshake, if it is still this run's.
    stop {
        var text;
        pendingSwitch !? { |go| this.prRunPendingSwitch(go) };
        // Moves still waiting never land: whoever armed them is shut out.
        moves = nil;
        responder !? { |r| r.free };
        responder = nil;
        onShutDown !? { |f| ShutDown.remove(f) };
        onShutDown = nil;
        if(started) {
            text = MegaFiles.readText(this.class.handshakePath);
            if(text.notNil and: { token.notNil } and: { text.contains(token) }) {
                File.delete(this.class.handshakePath)
            };
        };
        started = false;
    }

    free { this.stop }

    handshakeText {
        ^MegaFiles.json(this.class.obj([\format, this.class.formatName, \version, this.class.version,
            \port, port, \token, token, \pid, thisProcess.pid, \oscPath, this.class.oscPath.asString,
            \dir, this.class.dir])) ++ "\n"
    }

    // 32 hex digits from the system's random source, or from sclang's
    // generator where there is none.
    *newToken {
        var bytes = try {
            File.use("/dev/urandom", "rb", { |f| var a = Int8Array.newClear(16); f.read(a); a.asArray })
        };
        ^if(bytes.isKindOf(Array) and: { bytes.size == 16 }) {
            bytes.collect { |b| b.bitAnd(255).asHexString(2) }.join.toLower
        } { Array.fill(32, { 16.rand.asHexString(1) }).join.toLower }
    }

    // ---- receiving -----------------------------------------------------------

    *isLocal { |addr| ^addr.notNil and: { addr.ip == "127.0.0.1" } }

    // An id names two files, so it may hold nothing a path could misread.
    *idOk { |id|
        id = id.asString;
        ^(id.size >= 1) and: { id.size <= 64 } and: { id.every { |c| c.isAlphaNum or: { c == $- } } }
    }

    // [path, token, id] from `addr`: answered, or dropped without a word.
    receive { |msg, addr|
        var id = msg[2];
        if(this.class.isLocal(addr).not) { ^this };
        if(token.isNil or: { msg[1].asString != token }) { ^this };
        if(this.class.idOk(id).not) { ^this };
        this.answer(id.asString);
    }

    // The request file's answer, in the reply file (asynchronously: the move
    // into place is a shell's, so the clocks keep time). The request goes.
    answer { |id|
        var reqPath = this.class.requestPath(id);
        var text = MegaFiles.readText(reqPath);
        var reply;
        if(File.exists(reqPath)) { File.delete(reqPath) };
        reply = this.handle(text);
        MegaFiles.write(this.class.replyPath(id), MegaFiles.json(reply), nil, nil, { |ok, why|
            if(ok.not) { ("MegaRemote: a reply was not written (" ++ why ++ ").").warn } });
    }

    // A request's text answered: (ok: true, result:) or (ok: false, error:).
    // While it is answered, `applying` is its command: what changes then is
    // the AI's (MegaActionLog writes it so).
    handle { |text|
        var request = MegaFiles.parseObject(text), command, args, answer;
        if(request.isString) { ^this.class.failure("the request " ++ request) };
        command = request.at("command");
        args = request.at("args");
        if(args.notNil and: { args.isKindOf(MegaJsonObject).not }) {
            ^this.class.failure("args must be an object")
        };
        applying = command;
        answer = this.prAnswer(command, args);
        applying = nil;
        // A refusal is said in the post window (megalooper's log) too: the
        // app shows it only in its conversation.
        if(answer.at(\ok) == false) {
            ("MegaRemote: refused " ++ command.asString ++ ": " ++ answer.at(\error).asString).postln
        };
        ^answer
    }

    prAnswer { |command, args|
        var when = args !? { |a| a.at("when") };
        if(when.notNil and: { when != "now" }) {
            ^try { this.prArm(command, args, when) } { |err|
                this.class.failure("megalooper failed to answer: " ++ err.errorString) }
        };
        ^this.prAnswerNow(command, args)
    }

    prAnswerNow { |command, args|
        ^try {
            case
            { command == "ping" } {
                this.class.success(this.class.obj([\format, this.class.formatName,
                    \version, this.class.version, \pid, thisProcess.pid]))
            }
            { command == "context" } {
                this.class.success(this.class.context(source.value).add("aiChanges", this.changeCount)
                    .add("aiChangeLabels", this.changeLabels).add("aiMoves", this.movesOf)
                    .add("cue", this.cueOf))
            }
            { command == "list_sets" } { this.class.listSets(source.value, args) }
            { command == "get_set" } { this.class.getSet(source.value, args) }
            { command == "get_set_state" } { this.class.getSetState(source.value, args) }
            { command == "describe" } {
                this.class.describe(args !? { |a| a.at("topic") }, source.value) !? { |d| this.class.success(d) }
                    ?? { this.class.failure("no such topic; there are " ++ this.class.topics.join(", ")) }
            }
            { command == "set_drum_pattern" } { this.setDrumPattern(args) }
            { command == "revert" } { this.revert(args) }
            { command == "save_drum_preset" } { this.saveDrumPreset(args) }
            { command == "set_synth" } { this.setSynth(args) }
            { command == "save_synth_preset" } { this.saveSynthPreset(args) }
            { command == "set_chain" } { this.setChain(args) }
            { command == "save_sound" } { this.saveSound(args) }
            { command == "set_grains" } { this.setGrains(args) }
            { command == "set_cutter" } { this.setCutter(args) }
            { command == "save_grains_preset" } { this.saveGrainsPreset(args) }
            { command == "save_cutter_preset" } { this.saveCutterPreset(args) }
            { command == "load_drum_preset" } { this.loadDrumPreset(args) }
            { command == "load_synth_preset" } { this.loadSynthPreset(args) }
            { command == "save_brief" } { this.saveBrief(args) }
            { command == "cancel_moves" } { this.cancelMoves(args) }
            { command == "cue" } { this.class.success(this.cueOf) }
            { this.class.failure("no command " ++ command.asString.quote ++ "; there are "
                ++ this.class.commands.join(", ")) }
        } { |err| this.class.failure("megalooper failed to answer: " ++ err.errorString) }
    }

    *commands { ^#["ping", "context", "describe", "set_drum_pattern", "set_synth", "set_chain", "set_grains",
        "set_cutter", "revert", "save_drum_preset", "save_synth_preset", "save_sound", "save_grains_preset",
        "save_cutter_preset", "load_drum_preset", "load_synth_preset", "list_sets", "get_set", "get_set_state",
        "save_brief", "cancel_moves", "cue"] }

    *success { |result| ^this.obj([\ok, true, \result, result]) }
    *failure { |why| ^this.obj([\ok, false, \error, why]) }

    // An object with its members in this order: [key, value, key, value ...].
    // A nil value stays, as null.
    *obj { |pairs|
        var o = MegaJsonObject.new;
        pairs.pairsDo { |k, v| o.add(k, v) };
        ^o
    }

    // ---- moves that land on the grid (roadmap item 25, idea 9) ---------------------
    // A change asked `when`: "bar" (the next bar line), "group" (the next beat
    // group's head: 2+2+3 in 7/8), "pass" (the loop's next start), or "now"
    // (the default). Checked when it lands, as a change asked now is: the
    // answer says it is armed, its id and how far its line is; the window says
    // it, and Perform's count counts to it (Looper.upcomingMore). A line
    // nearer than landLead is decided already, so the one after it. A loop not
    // playing has no lines: the change lands at once, and says so.
    *whens { ^#["now", "bar", "group", "pass"] }
    *landable { ^#["set_drum_pattern", "load_drum_preset", "set_synth", "load_synth_preset",
        "set_cutter", "set_grains"] }
    // Those the drums' scheduler plays: it decides its steps `lead` ahead, so
    // these go in that long before the line (and its margin), as a drum
    // preset recalled for a bar line does (MegaSADrums.recallPreset): the
    // steps before the line keep what was there.
    *sequenced { ^#["set_drum_pattern", "load_drum_preset", "set_synth", "load_synth_preset"] }
    *landLead { ^0.15 }
    *landedKept { ^8 }

    // The wall time of the line `when` names, the first one after `from`; nil
    // when the loop is not playing (nothing to land on); a String when the
    // line cannot be found (why).
    *landingAt { |looper, when, from|
        var dur = looper.loopDuration, pos, secs, sp;
        if(#[\playing, \overdubbing].includes(looper.state).not or: { dur <= 0 }) { ^nil };
        if(when == "pass") { ^looper.prNextBoundaryAt(from) };
        if(looper.reverseFlag) {
            ^"the loop plays backwards: a move lands on a bar line or a group only forwards; use pass or now"
        };
        sp = looper.speed;
        pos = looper.passStart !? { |t0| ((from - t0) * sp).mod(dur) };
        secs = pos !? { |p| MeterDecision.edgeIn(p, looper.countResult, dur, when.asSymbol) };
        if(secs.isNil) { ^"the loop has no bar grid (no reading of its meter): use pass or now" };
        ^from + (secs / sp)
    }

    // What a move changes, for the window and the context.
    *moveLabel { |command, args|
        var name = args !? { |a| a.at("name") };
        ^switch(command,
            "set_drum_pattern", { "the drums" },
            "load_drum_preset", { "the drum preset " ++ name.asString.quote },
            "set_synth", { "the synth" },
            "load_synth_preset", { "the synth preset " ++ name.asString.quote },
            "set_cutter", { "the cutter" },
            "set_grains", { "the grains" },
            { command.asString })
    }

    prArm { |command, args, when|
        var src = source.value, looper = this.prLooper(src), drums, now = SystemClock.seconds, at, early = 0, move, answer;
        if(this.class.whens.includesEqual(when).not) {
            ^this.class.failure("when is one of " ++ this.class.whens.join(", "))
        };
        if(this.class.landable.includesEqual(command).not) {
            ^this.class.failure("when is for " ++ this.class.landable.join(", ") ++ "; " ++ command.asString
                ++ " lands at once")
        };
        at = looper !? { |l| this.class.landingAt(l, when, now + this.class.landLead) };
        if(at.isString) { ^this.class.failure(at) };
        if(at.isNil) {
            answer = this.prAnswerNow(command, args);
            answer.at(\result) !? { |r| if(r.isKindOf(MegaJsonObject)) {
                r.add("landed", "at once: the loop is not playing, so there is no " ++ when ++ " to wait for") } };
            ^answer
        };
        if(this.class.sequenced.includesEqual(command)) {
            drums = this.prDrums(src);
            early = drums !? { |d| d.lead + d.margin } ? 0;
        };
        moves = moves ?? { List.new };
        moveCount = moveCount + 1;
        move = (id: moveCount, command: command, args: args, when: when, at: at,
            landAt: (at - early).max(now), label: this.class.moveLabel(command, args));
        moves.add(move);
        SystemClock.schedAbs(move[\landAt], { this.prLand(move); nil });
        this.changed(\aiMoves, moves.size);
        this.prSay(src, "The AI armed " ++ move[\label] ++ " for the next " ++ this.class.whenWord(when)
            ++ " (it can cancel it)");
        ^this.class.success(this.class.obj([\armed, true, \id, move[\id], \what, move[\label], \when, when,
            \inSeconds, (at - now).round(0.01), \aiMoves, moves.size,
            \about, "Armed: it lands on that line, and is checked then. cancel_moves takes it back before; "
                "get_context's aiMoves says what waits and what landed."]))
    }

    *whenWord { |when| ^switch(when, "bar", { "bar line" }, "group", { "beat group" }, "pass", { "pass of the loop" }, { when }) }

    // A move on its line: answered as if asked now, with what it answered kept.
    prLand { |move|
        var src, answer;
        if(moves.isNil or: { moves.includes(move).not }) { ^this };
        moves.remove(move);
        src = source.value;
        applying = move[\command];
        answer = this.prAnswerNow(move[\command], move[\args]);
        applying = nil;
        landed = landed ?? { List.new };
        landed.add((id: move[\id], label: move[\label], when: move[\when], at: SystemClock.seconds,
            ok: answer.at(\ok) != false, error: answer.at(\error)));
        while { landed.size > this.class.landedKept } { landed.removeAt(0) };
        if(answer.at(\ok) == false) {
            ("MegaRemote: the move " ++ move[\label] ++ " did not land: " ++ answer.at(\error).asString).postln;
            this.prSay(src, "The AI's move did not land (" ++ move[\label] ++ "): " ++ answer.at(\error).asString);
        };
        this.changed(\aiMoves, moves.size);
    }

    // `ids` given: those; none: every move waiting. What was dropped.
    cancelMoves { |args|
        var ids = args !? { |a| a.at("ids") }, dropped;
        if(ids.notNil and: { ids.isArray.not or: { ids.any { |i| i.isNumber.not } } }) {
            ^this.class.failure("ids is a list of the moves' ids (get_context's aiMoves.waiting)")
        };
        moves = moves ?? { List.new };
        dropped = if(ids.isNil) { moves.copy } { moves.select { |m| ids.any { |i| i == m[\id] } } };
        dropped.do { |m| moves.remove(m) };
        if(dropped.notEmpty) {
            this.changed(\aiMoves, moves.size);
            this.prSay(source.value, "The AI cancelled " ++ dropped.collect { |m| m[\label] }.join(", "));
        };
        ^this.class.success(this.class.obj([\cancelled, dropped.collect { |m| m[\id] }.asArray,
            \waiting, moves.size]))
    }

    // For Perform's count: (what: \ai, at:, label:) per move waiting.
    upcoming { ^(moves ? []).collect { |m| (what: \ai, at: m[\at], label: m[\label]) }.asArray }

    movesOf {
        var now = SystemClock.seconds;
        ^this.class.obj([
            \about, "The changes you asked to land on a bar line, a beat group or a pass of the loop "
                "(when: bar, group or pass, on set_drum_pattern, load_drum_preset, set_synth, "
                "load_synth_preset, set_cutter, set_grains). waiting: armed, with how far their line is; "
                "landed: the last few, and whether they went in (they are checked as they land). "
                "cancel_moves takes waiting ones back.",
            \waiting, (moves ? []).collect { |m| this.class.obj([\id, m[\id], \what, m[\label],
                \when, m[\when], \inSeconds, (m[\at] - now).max(0).round(0.01)]) }.asArray,
            \landed, (landed ? []).collect { |m| this.class.obj([\id, m[\id], \what, m[\label],
                \when, m[\when], \secondsAgo, (now - m[\at]).max(0).round(0.1), \ok, m[\ok], \error, m[\error]]) }.asArray
        ])
    }

    // ---- cues (roadmap item 25, idea 8) -------------------------------------------------
    // A player's cue for the AI, 1 to 4 (MIDI targets ai.cue.1 to ai.cue.4, the
    // Setup view's AI APPS tiles). The AI sees it in get_context's cue and
    // waits for one with wait_for_cue (the bridge asks "cue" until the count
    // moves). What a number means is the brief's.
    cue { |number|
        number = number.asInteger;
        if((number < 1) or: { number > 4 }) { ^this };
        cueCount = cueCount + 1;
        lastCue = (number: number, at: SystemClock.seconds);
        this.changed(\aiCue, number, cueCount);
        this.prSay(source.value, "Cue " ++ number ++ " for the AI");
    }

    cueOf {
        ^this.class.obj([
            \about, "The players' cues for you: a footswitch (or a tile on the Setup view) numbered 1 to 4. "
                "count: how many since megalooper started; last: the newest, its number and how long ago. "
                "What a number means is the brief's: if it does not say, ask. wait_for_cue waits for the next one.",
            \count, cueCount,
            \last, lastCue !? { |c| this.class.obj([\number, c[\number],
                \secondsAgo, (SystemClock.seconds - c[\at]).max(0).round(0.01)]) }
        ])
    }

    // ---- the AI's changes ----------------------------------------------------------

    *changesMax { ^32 }

    changeCount { ^(changes ? []).size }

    // MegaRemote says \aiChanges, count whenever the count moves: the
    // window's Revert follows it.

    // The labels of the changes revert can take back, oldest first.
    changeLabels { ^(changes ? []).collect { |c| c[\label] }.asArray }

    prDrums { |src| ^src !? { |s| s[\sa] } !? { |m| m.drums } }

    prNoDrums { ^this.class.failure("there are no drums: this megalooper runs on a rig without them") }

    // `src` given, the preset the part's view shows is kept with it.
    prSnapshot { |part, label, data, src|
        changes = changes ?? { List.new };
        changes.add((part: part, label: label, data: data,
            shown: src !? { |s| s[\presetShown] } !? { |f| [f.value(part)] }));
        while { changes.size > this.class.changesMax } { changes.removeAt(0) };
        this.changed(\aiChanges, this.changeCount);
    }

    // Said in the window's status line and the post window.
    prSay { |src, msg|
        ("MegaRemote: " ++ msg).postln;
        src !? { |s| s[\say] } !? { |f| { f.value(msg) }.defer };
    }

    // A pattern for `which` (main or break, main if not said), the steps'
    // kit and/or the drums' switch (on: the player's PC 17, which the New
    // loop setting turns off as a loop is recorded). The pattern is merged
    // over the one playing (mergePattern): what it leaves out, or gives as
    // null, stays. Then it is cleaned as a preset's is
    // (MegaSASteps.cleanPattern), and every correction is said. The switch
    // goes last, so the drums come in with the pattern and kit asked for.
    setDrumPattern { |args|
        var src = source.value, drums = this.prDrums(src), which, given, kit, on, notes = List.new, label;
        if(drums.isNil) { ^this.prNoDrums };
        which = (args !? { |a| a.at("which") }) ? "main";
        if(#["main", "break"].includesEqual(which).not) { ^this.class.failure("which is main or break") };
        which = which.asSymbol;
        given = args !? { |a| a.at("pattern") };
        kit = args !? { |a| a.at("kit") };
        on = args !? { |a| a.at("on") };
        if(given.isNil and: { kit.isNil } and: { on.isNil }) {
            ^this.class.failure("nothing to change: give a pattern, a kit, on, or several")
        };
        if(given.notNil and: { given.isKindOf(MegaJsonObject).not }) { ^this.class.failure("pattern must be an object") };
        if(on.notNil and: { on.isKindOf(Boolean).not }) { ^this.class.failure("on is true or false") };
        // Only a kit whose samples are here: a map alone plays nothing.
        if(kit.notNil and: { drums.kitsWithAudio.includes(kit.asString.asSymbol).not }) {
            ^this.class.failure(if(drums.kitKeys.includes(kit.asString.asSymbol)) {
                "the kit " ++ kit.asString.quote ++ " has no samples on this Mac; there are "
            } { "there is no kit " ++ kit.asString.quote ++ "; there are " }
                ++ drums.kitsWithAudio.collect(_.asString).join(", "))
        };
        label = "drums' " ++ [given !? { which.asString ++ " pattern" }, kit !? { "kit" }, on !? { "switch" }]
            .reject(_.isNil).join(" and ");
        this.prSnapshot(\drums, label, this.prDrumsData(drums, on.notNil), src);
        kit !? { |k| if(k.asString.asSymbol != drums.kit(\steps)) { drums.setKit(\steps, k.asString.asSymbol) } };
        given !? { |g| drums.setPattern(which, this.class.mergePattern(drums.patterns[which], this.class.plain(g)), notes) };
        on !? { |flag| if(flag != drums.on) { drums.setOn(flag) } };
        this.prSay(src, "The AI changed the " ++ label ++ " (it can revert it)");
        ^this.class.success(this.class.obj([
            \which, which, \kit, drums.kit(\steps), \on, drums.on, \corrections, notes.asArray,
            \pattern, drums.patterns[which], \aiChanges, this.changeCount
        ] ++ this.class.drumsOffNote(drums)))
    }

    // [\note, why the drums are silent] while their switch is off, else []:
    // an answer that leaves them off says so in words, where the app reads.
    *drumsOffNote { |drums|
        ^if(drums.on) { [] } {
            [\note, "The drums are off: they stay silent until switched on (on: true, here or with "
                "load_drum_preset or set_drum_pattern)."]
        }
    }

    // The drums as a snapshot holds them: what a preset holds, the switch,
    // and whether the change set it (`onGiven`).
    prDrumsData { |drums, onGiven = false|
        ^(preset: drums.presetData("before the AI's change"), on: drums.on, onGiven: onGiven)
    }

    // Everything as it was before the newest `count` changes (1 if not said;
    // all there are, if more): each part they touched as it was before the
    // earliest of them.
    revert { |args|
        var src = source.value, drums = this.prDrums(src), count, taken, parts, notes = List.new, why, undone, mine;
        if(drums.isNil and: { this.prLooper(src).isNil }) { ^this.prNoDrums };
        count = (args !? { |a| a.at("count") }) ? 1;
        if(count.isInteger.not or: { count < 1 }) { ^this.class.failure("count is a whole number, 1 or more") };
        if(this.changeCount == 0) { ^this.class.failure("nothing to revert: the AI has changed nothing since megalooper started") };
        count = count.min(this.changeCount);
        taken = changes.asArray.drop(changes.size - count);
        // A preset's instrument still waiting comes in first, so it is
        // what goes.
        pendingSwitch !? { |go| this.prRunPendingSwitch(go) };
        parts = [\drums, \synth, \chains, \grains, \cutter].select { |part| taken.any { |c| c[\part] == part } };
        parts.do { |part|
            mine = taken.select { |c| c[\part] == part };
            why = why ?? { this.prRestore(src, part, mine, notes) };
            // The preset the view showed then, selected there again.
            if(why.isNil) {
                mine[0][\shown] !? { |s| if(s[0] != this.class.shownOf(src, part)) { this.prShowPreset(src, part, s[0]) } };
            };
        };
        if(why.notNil) { ^this.class.failure(why) };
        count.do { changes.pop };
        this.changed(\aiChanges, this.changeCount);
        undone = taken.collect { |c| c[\label] }.reverse;
        this.prSay(src, "The AI reverted the " ++ undone.join(", ")
            ++ if(notes.isEmpty) { "" } { " (" ++ notes.join("; ") ++ ")" });
        ^this.class.success(this.class.obj([\reverted, undone, \corrections, notes.asArray, \aiChanges, this.changeCount]))
    }

    // A part put back as the earliest of `mine`, its changes taken back
    // (oldest first), holds it: nil when done, else why not.
    prRestore { |src, part, mine, notes|
        var drums = this.prDrums(src), sa = src !? { |s| s[\sa] }, wave = sa !? { |m| m.wave }, looper = this.prLooper(src);
        var data = mine[0][\data], kept, state, table;
        if(part == \grains) {
            if(looper.applyGranularPreset(data[\preset]).not) { ^"the grains could not be put back" };
            if(looper.granularOn != data[\on]) { looper.toggleGranular };
            ^nil
        };
        if(part == \cutter) {
            if(looper.applyBBCutPreset(data[\preset]).not) { ^"the cutter could not be put back" };
            if(looper.bbcut != data[\on]) { looper.bbcut = data[\on] };
            ^nil
        };
        if(part == \chains) {
            // A recall (applySound) without the plugins' own sounds: the
            // structure on the cross-fade, the settings and the names. It
            // flips no switch of a device that stays, so the switches go back
            // here.
            if(sa.applySound(data[\sound], nil, false).not) { ^"the chains could not be put back: a chain is not built yet" };
            data[\on].do { |pair| sa.device(pair[0]) !? { |d| if(d.on != pair[1]) { sa.setFx(pair[0], pair[1]) } } };
            ^nil
        };
        // The switch goes back only when one of the changes set it: a
        // pattern taken back leaves the drums on that the player switched on
        // since.
        if(part == \drums) {
            if(drums.applyPresetData(data[\preset], notes).not) { ^"the drums could not be put back: " ++ notes.join("; ") };
            if(mine.any { |c| c[\data][\onGiven] == true } and: { drums.on != data[\on] }) { drums.setOn(data[\on]) };
            ^nil
        };
        if(wave.isNil) { ^"there is no synth to put back" };
        drums.setNotes(data[\notes]);
        wave.setAll(data[\wave]);
        if(drums.notesOn != data[\on]) { drums.setNotesOn(data[\on]) };
        // Your table and the instrument, as a preset's load may have changed
        // them. The instrument goes back when one of the changes put another
        // in, with the sound the plugin playing then wrote, or when it is
        // simply another now.
        if(wave.tableName != data[\table]) {
            table = wave.loadTableNamed(data[\table]);
            if(table.isString) {
                notes.add("your table " ++ data[\table] ++ " did not load (" ++ table ++ "); Analog's plays");
                wave.clearTable;
            };
        };
        kept = mine.detect { |c| c[\data][\switched] == true } !? { |c| c[\data] };
        if(kept.notNil or: { sa.instrumentKey != data[\instrument] }) {
            state = kept !? { |k| if(k[\instrument] == data[\instrument]) { k[\instrumentState] } };
            if(state.notNil and: { File.exists(state).not }) { state = nil };
            sa.setInstrument(data[\instrument], state !? { |p| (kind: \program, path: p) });
            if(data[\instrument].notNil and: { state.isNil }) {
                notes.add(data[\instrument] ++ " is back with the sound it opens with: its own was not kept")
            };
        };
        ^nil
    }

    // The synth as a snapshot holds it.
    prSynthData { |sa|
        ^(notes: MegaSANoteSeq.copyPattern(sa.drums.notes), wave: sa.wave.settings.copy, on: sa.drums.notesOn,
            table: sa.wave.tableName, instrument: sa.instrumentKey)
    }

    // A preset's instrument comes in, once: `go` if it is still the one
    // waiting.
    prRunPendingSwitch { |go|
        if(pendingSwitch === go) {
            pendingSwitch = nil;
            go.value;
        };
    }

    // ---- the player's presets, loaded ------------------------------------------------

    // The slug of the preset `args` names (by its slug, as get_context lists
    // them, or by the name it was saved under), among `names`; else the
    // failure to answer. `what` is "drum" or "synth".
    prPresetAsked { |args, dir, what, names, slugOf|
        var name = args !? { |a| a.at("name") }, slug;
        if(name.isKindOf(String).not or: { name.stripWhiteSpace.isEmpty }) { ^this.class.failure("name the preset") };
        if(dir.isNil) { ^this.class.failure("there is no folder for " ++ what ++ " presets") };
        slug = if(names.includesEqual(name)) { name } { slugOf.value(name) };
        if(names.includesEqual(slug).not) {
            ^this.class.failure("there is no " ++ what ++ " preset " ++ name.quote ++ "; "
                ++ if(names.isEmpty) { "there are none yet" } { "there are " ++ names.join(", ") })
        };
        ^slug
    }

    prShowPreset { |src, part, slug| src !? { |s| s[\showPreset] } !? { |f| f.value(part, slug) } }

    // One of the Drums view's presets, recalled as its menu recalls it: both
    // patterns, the kits, their trims, Repeats, the reverb and the offset;
    // the break and the mixer's levels stay. The drums' switch stays too,
    // unless `on` sets it, after the preset, so the drums come in with it
    // (one change, as set_drum_pattern's on). Values held to a range are
    // said in the answer's corrections.
    loadDrumPreset { |args|
        var src = source.value, drums = this.prDrums(src), dir = src !? { |s| s[\drumsPresetDir] };
        var slug, before, notes = List.new, label, on;
        if(drums.isNil) { ^this.prNoDrums };
        on = args !? { |a| a.at("on") };
        if(on.notNil and: { on.isKindOf(Boolean).not }) { ^this.class.failure("on is true or false") };
        slug = this.prPresetAsked(args, dir, "drum", drums.presetNames(dir), { |n| drums.presetSlug(n) });
        if(slug.isString.not) { ^slug };
        before = this.prDrumsData(drums, on.notNil);
        if(drums.loadPreset(dir, slug, notes).not) {
            ^this.class.failure("the drum preset " ++ slug.quote ++ " could not be read"
                ++ if(notes.isEmpty) { "" } { ": " ++ notes.join("; ") })
        };
        on !? { |flag| if(flag != drums.on) { drums.setOn(flag) } };
        label = "drum preset " ++ slug.quote ++ (on !? { " and drums' switch" } ? "");
        this.prSnapshot(\drums, label, before, src);
        this.prShowPreset(src, \drums, slug);
        this.prSay(src, "The AI loaded the " ++ label ++ " (it can revert it)");
        ^this.class.success(this.class.obj([\loaded, slug, \corrections, notes.asArray,
            \drums, this.class.drumsOf(drums), \aiChanges, this.changeCount] ++ this.class.drumsOffNote(drums)))
    }

    // One of the Synth view's presets, recalled as its menu recalls it: the
    // note pattern, the Wave synth, your table and the instrument; the
    // sequencer's switch stays. A preset that puts another instrument in
    // (or the same plugin with its sound) waits for the plugin playing now
    // to write its sound, so a revert can bring it back: a moment, at most
    // switchWait seconds.
    loadSynthPreset { |args|
        var src = source.value, sa = src !? { |s| s[\sa] }, dir = src !? { |s| s[\synthPresetDir] };
        var slug, data, notes = List.new, label, waits;
        if(sa.isNil or: { sa.drums.isNil } or: { sa.wave.isNil }) { ^this.prNoSynth };
        slug = this.prPresetAsked(args, dir, "synth", sa.synthPresetNames(dir), { |n| sa.synthPresetSlug(n) });
        if(slug.isString.not) { ^slug };
        data = this.prSynthData(sa);
        pendingSwitch !? { |go| this.prRunPendingSwitch(go) };
        if(sa.loadSynthPreset(dir, slug, notes, { |go| this.prSwitchAfterKeeping(sa, data, go) }).not) {
            ^this.class.failure("the synth preset " ++ slug.quote ++ " could not be read"
                ++ if(notes.isEmpty) { "" } { ": " ++ notes.join("; ") })
        };
        waits = pendingSwitch.notNil;
        label = "synth preset " ++ slug.quote;
        this.prSnapshot(\synth, label, data, src);
        this.prShowPreset(src, \synth, slug);
        this.prSay(src, "The AI loaded the " ++ label ++ " (it can revert it)");
        ^this.class.success(this.class.obj([\loaded, slug, \corrections, notes.asArray,
            \instrumentComing, waits, \synth, this.class.synthOf(sa), \aiChanges, this.changeCount]))
    }

    // The switch to a preset's instrument (`go`), after the plugin playing
    // now has written its sound into the snapshot's file; at once if the
    // Wave synth plays. A plugin that does not answer holds it off no longer
    // than switchWait.
    prSwitchAfterKeeping { |sa, data, go|
        var inst = sa.instrument, file;
        data[\switched] = true;
        if(inst.isNil or: { inst.state != \open }) { ^go.value };
        stateCount = stateCount + 1;
        file = this.class.statesDir +/+ "synth-" ++ stateCount ++ inst.stateExtension;
        File.mkdir(file.dirname);
        data[\instrumentState] = file;
        pendingSwitch = go;
        inst.saveState(\program, file, { |p, ok|
            if(ok != true) { data[\instrumentState] = nil };
            this.prRunPendingSwitch(go);
        });
        SystemClock.sched(this.class.switchWait, { this.prRunPendingSwitch(go); nil });
    }

    // ---- the synth ---------------------------------------------------------------------

    prNoSynth { ^this.class.failure("there is no synth: this megalooper runs on a rig without it") }

    // The note sequencer's pattern (notes) and/or the Wave synth's settings
    // (wave), merged over what plays as the drums' are, then checked as a
    // synth preset file is (MegaSASynthFile.fromObject); and/or the
    // sequencer on or off (on). What was held to a range, or is no setting,
    // is said in the answer's corrections. An instrument plugin's own sound
    // is not touched: the AI cannot see it.
    setSynth { |args|
        var src = source.value, drums = this.prDrums(src), wave = src !? { |s| s[\sa] } !? { |m| m.wave };
        var given, waveGiven, on, label, obj, data, notes = List.new;
        if(drums.isNil or: { wave.isNil }) { ^this.prNoSynth };
        given = args !? { |a| a.at("notes") };
        waveGiven = args !? { |a| a.at("wave") };
        on = args !? { |a| a.at("on") };
        if(given.isNil and: { waveGiven.isNil } and: { on.isNil }) {
            ^this.class.failure("nothing to change: give notes, wave, on, or several")
        };
        if(given.notNil and: { given.isKindOf(MegaJsonObject).not }) { ^this.class.failure("notes must be an object") };
        if(waveGiven.notNil and: { waveGiven.isKindOf(MegaJsonObject).not }) { ^this.class.failure("wave must be an object") };
        if(on.notNil and: { on.isKindOf(Boolean).not }) { ^this.class.failure("on is true or false") };
        given = this.class.plain(given);
        waveGiven = this.class.plain(waveGiven);
        given !? { |g| this.class.takeOverKey(g, drums) };
        if(given.notNil or: { waveGiven.notNil }) {
            obj = MegaFiles.parseObject(MegaSASynthFile.text("ai",
                this.class.mergePattern(drums.notes, given), this.class.mergePattern(wave.settings, waveGiven)));
            if(obj.isString) { ^this.class.failure("the synth did not read back: " ++ obj) };
            data = MegaSASynthFile.fromObject(obj, notes);
            this.class.corrections(given, data[\notes], "notes", notes);
            this.class.corrections(waveGiven, data[\wave], "wave", notes);
        };
        label = "synth's " ++ [given !? { "note pattern" }, waveGiven !? { "Wave settings" },
            on !? { "sequencer switch" }].reject(_.isNil).join(" and ");
        this.prSnapshot(\synth, label, this.prSynthData(src[\sa]), src);
        given !? { drums.setNotes(data[\notes]) };
        waveGiven !? { wave.setAll(data[\wave]) };
        on !? { |flag| if(flag != drums.notesOn) { drums.setNotesOn(flag) } };
        this.prSay(src, "The AI changed the " ++ label ++ " (it can revert it)");
        ^this.class.success(this.class.obj([
            \on, drums.notesOn, \corrections, notes.asArray, \notes, drums.notes, \wave, wave.settings,
            \aiChanges, this.changeCount
        ]))
    }

    // The synth as it stands (the note pattern, the Wave synth, the
    // instrument), as a preset in the Synth view's menu. A name taken is
    // refused unless `overwrite` is true.
    saveSynthPreset { |args|
        var src = source.value, sa = src !? { |s| s[\sa] }, dir = src !? { |s| s[\synthPresetDir] }, name, slug, path;
        if(sa.isNil or: { sa.drums.isNil }) { ^this.prNoSynth };
        name = args !? { |a| a.at("name") };
        if(name.isKindOf(String).not or: { name.stripWhiteSpace.isEmpty }) { ^this.class.failure("name the preset") };
        if(dir.isNil) { ^this.class.failure("there is no folder for synth presets") };
        path = dir +/+ sa.synthPresetSlug(name) ++ ".json";
        if(File.exists(path) and: { (args.at("overwrite") == true).not }) {
            ^this.class.failure("there is a synth preset " ++ sa.synthPresetSlug(name).quote
                ++ " already; overwrite: true replaces it")
        };
        slug = sa.saveSynthPreset(dir, name);
        if(slug.isNil) { ^this.class.failure("the preset was not written (the post window says why)") };
        this.prSay(src, "The AI saved the synth as " ++ slug.quote);
        ^this.class.success(this.class.obj([\saved, slug, \path, path]))
    }

    // ---- the chains --------------------------------------------------------------------

    prNoChains { ^this.class.failure("there are no chains: this megalooper runs on a rig without them") }

    // Built-in effects taken out (remove: [id ...]), put in (insert: [(track:,
    // type:, index:, on:, settings:) ...]), moved (move: [(id:, track:,
    // index:) ...]), set (settings: (id: (name: value))) and switched (on:
    // (id: flag)), in that order, as the Effects view's own edits are: on
    // the cross-fade, while a loop plays. Everything is checked first; one
    // thing wrong refuses it all, changing nothing. An edit MegaSA refuses
    // then (no room, the CPU busy, a chain not built yet) is said in the
    // answer, as is a value held to its range. A plugin may be moved and
    // switched, never put in or taken out, and its own settings are its own.
    setChain { |args|
        var src = source.value, sa = src !? { |s| s[\sa] }, why, label, notes = List.new, inserted = List.new;
        var removes, inserts, moves, settings, switches, heard, listener;
        if(sa.isNil) { ^this.prNoChains };
        removes = args !? { |a| a.at("remove") };
        inserts = args !? { |a| a.at("insert") };
        moves = args !? { |a| a.at("move") };
        settings = args !? { |a| a.at("settings") };
        switches = args !? { |a| a.at("on") };
        if([removes, inserts, moves, settings, switches].every(_.isNil)) {
            ^this.class.failure("nothing to change: give remove, insert, move, settings, on, or several")
        };
        why = this.class.chainWhy(sa, removes, inserts, moves, settings, switches);
        if(why.notNil) { ^this.class.failure(why) };
        label = "chains (" ++ [removes !? { "removed" }, inserts !? { "inserted" }, moves !? { "moved" },
            settings !? { "settings" }, switches !? { "switches" }].reject(_.isNil).join(", ") ++ ")";
        this.prSnapshot(\chains, label, (sound: sa.sound("before the AI's change"),
            on: sa.devices.collect { |d| [d.id, d.on] }));
        heard = List.new;
        listener = { |obj, what, op, reason| if(what == \refused) { heard.add(op.asString ++ " refused: " ++ reason) } };
        sa.addDependant(listener);
        protect {
            (removes ? []).do { |id| sa.removeDevice(id.asSymbol) };
            (inserts ? []).do { |x| this.prInsert(sa, x, inserted, notes) };
            (moves ? []).do { |x| sa.moveDevice(x.at("id").asSymbol, x.at("track") !? { |t| t.asSymbol }, x.at("index")) };
            settings !? { |set| set.keysValuesDo { |id, values|
                values.keysValuesDo { |k, v|
                    sa.setParam(id.asSymbol, k.asSymbol, v);
                    this.class.corrections(v, sa.param(id.asSymbol, k.asSymbol), id ++ "." ++ k, notes);
                };
            } };
            switches !? { |set| set.keysValuesDo { |id, flag| sa.setFx(id.asSymbol, flag) } };
        } { sa.removeDependant(listener) };
        notes = heard ++ notes;
        this.prSay(src, "The AI changed the " ++ label ++ " (it can revert it)");
        ^this.class.success(this.class.obj([
            \inserted, inserted.asArray, \corrections, notes.asArray, \chains, sa.sessionInfo[\chains],
            \aiChanges, this.changeCount
        ]))
    }

    // One insert of set_chain's: the new device's id and place to `inserted`,
    // its settings held to their ranges to `notes`.
    prInsert { |sa, x, inserted, notes|
        var given = x.at("settings") !? { |set| this.class.settingsOf(set) };
        var d = sa.insertDevice(x.at("track").asSymbol, x.at("index"), x.at("type").asSymbol, given, x.at("on") != false);
        if(d.isNil) { ^this };
        inserted.add(this.class.obj([\id, d.id, \track, x.at("track"), \index, sa.chainOf(d).indexOf(d)]));
        given !? { |g| g.keysValuesDo { |k, v| this.class.corrections(v, d.param(k), d.id ++ "." ++ k, notes) } };
    }

    // A JSON object of settings as a device takes them: name -> number.
    *settingsOf { |set|
        var out = IdentityDictionary.new;
        set.keysValuesDo { |k, v| out.put(k.asSymbol, v) };
        ^out
    }

    // Why the settings `set` (a JSON object) can't go on a device of `type`
    // (`who` in the words), or nil.
    *settingsWhy { |type, set, who|
        var names = MegaSAFx.paramsOf(type).collect { |p| p[\name].asString }, found;
        if(set.isKindOf(MegaJsonObject).not) { ^who ++ ": settings must be an object" };
        set.keysValuesDo { |k, v|
            if(found.isNil) {
                if(names.includesEqual(k).not) {
                    found = who ++ " (" ++ type ++ ") has no setting " ++ k ++ "; it has " ++ names.join(", ")
                } {
                    if(v.isNumber.not) { found = who ++ "." ++ k ++ " must be a number" };
                };
            };
        };
        ^found
    }

    // Why the device named `id` can't be edited, or nil: `removed` are those
    // this same request takes out.
    *deviceWhy { |sa, id, removed|
        var ids = sa.devices.collect { |d| d.id.asString };
        if(id.isString.not) { ^"a device is named by its id, a string" };
        if(ids.includesEqual(id).not) { ^"there is no device " ++ id ++ "; there are " ++ ids.join(", ") };
        if(removed.includesEqual(id)) { ^id ++ " is removed in this same change" };
        ^nil
    }

    // Why a set_chain request can't be done as it stands, or nil.
    *chainWhy { |sa, removes, inserts, moves, settings, switches|
        var removed = List.new, tracks = sa.chains.collect { |c| c.track.asString };
        var types = MegaSAFx.types.collect { |t| t[\key].asString };
        var index = { |x| x.isNil or: { x.isInteger and: { x >= 0 } } };
        var w;
        if(removes.notNil) {
            if(removes.isKindOf(Array).not) { ^"remove must be a list of device ids" };
            removes.do { |id|
                w = this.deviceWhy(sa, id, removed);
                if(w.notNil) { ^"remove: " ++ w };
                if(sa.device(id.asSymbol).isPlugin) { ^id ++ " is a plugin: the player takes plugins out, not the AI" };
                removed.add(id);
            };
        };
        if(inserts.notNil) {
            if(inserts.isKindOf(Array).not) { ^"insert must be a list of objects" };
            inserts.do { |x|
                if(x.isKindOf(MegaJsonObject).not) { ^"each insert is an object (track, type, index, on, settings)" };
                if(tracks.includesEqual(x.at("track")).not) {
                    ^"insert: there is no track " ++ x.at("track").asString ++ "; there are " ++ tracks.join(", ") };
                if(types.includesEqual(x.at("type")).not) {
                    ^"insert: there is no effect type " ++ x.at("type").asString ++ "; there are " ++ types.join(", ") };
                if(index.(x.at("index")).not) { ^"insert: index is a whole number from 0" };
                if(x.at("on").notNil and: { x.at("on").isKindOf(Boolean).not }) { ^"insert: on is true or false" };
                x.at("settings") !? { |set|
                    w = this.settingsWhy(x.at("type").asSymbol, set, "insert " ++ x.at("type"));
                    if(w.notNil) { ^w };
                };
            };
        };
        if(moves.notNil) {
            if(moves.isKindOf(Array).not) { ^"move must be a list of objects" };
            moves.do { |x|
                if(x.isKindOf(MegaJsonObject).not) { ^"each move is an object (id, track, index)" };
                w = this.deviceWhy(sa, x.at("id"), removed);
                if(w.notNil) { ^"move: " ++ w };
                if(x.at("track").notNil and: { tracks.includesEqual(x.at("track")).not }) {
                    ^"move: there is no track " ++ x.at("track").asString };
                if(index.(x.at("index")).not) { ^"move: index is a whole number from 0" };
            };
        };
        if(settings.notNil) {
            if(settings.isKindOf(MegaJsonObject).not) { ^"settings must be an object: device id -> (setting -> value)" };
            settings.keysValuesDo { |id, set|
                if(w.isNil) {
                    w = this.deviceWhy(sa, id, removed) !? { |x| "settings: " ++ x };
                    if(w.isNil and: { sa.device(id.asSymbol).isPlugin }) {
                        w = id ++ " is a plugin: its own settings are in its window, not here" };
                    if(w.isNil) { w = this.settingsWhy(sa.device(id.asSymbol).type, set, id) };
                };
            };
            if(w.notNil) { ^w };
        };
        if(switches.notNil) {
            if(switches.isKindOf(MegaJsonObject).not) { ^"on must be an object: device id -> true or false" };
            switches.keysValuesDo { |id, flag|
                if(w.isNil) {
                    w = this.deviceWhy(sa, id, removed) !? { |x| "on: " ++ x };
                    if(w.isNil and: { flag.isKindOf(Boolean).not }) { w = "on: " ++ id ++ " is true or false" };
                };
            };
            if(w.notNil) { ^w };
        };
        ^nil
    }

    // The chains as they stand, as a sound in the Effects view's menu (the
    // plugin's own sound with it). A name taken is refused unless
    // `overwrite` is true.
    saveSound { |args|
        var src = source.value, sa = src !? { |s| s[\sa] }, dir = src !? { |s| s[\soundDir] }, name, slug, path;
        if(sa.isNil) { ^this.prNoChains };
        name = args !? { |a| a.at("name") };
        if(name.isKindOf(String).not or: { name.stripWhiteSpace.isEmpty }) { ^this.class.failure("name the sound") };
        if(dir.isNil) { ^this.class.failure("there is no folder for sounds") };
        path = sa.soundPath(dir, name);
        if(File.exists(path) and: { (args.at("overwrite") == true).not }) {
            ^this.class.failure("there is a sound " ++ sa.fxPresetSlug(name).quote ++ " already; overwrite: true replaces it")
        };
        slug = sa.saveSound(dir, name);
        if(slug.isNil) { ^this.class.failure("the sound was not written (the post window says why)") };
        this.prSay(src, "The AI saved the chains as the sound " ++ slug.quote);
        ^this.class.success(this.class.obj([\saved, slug, \path, path]))
    }

    // What `given` asked for that `result` does not hold, added to `out` (a
    // List) as words: a value held to a range or refused ("notes.swing 50 ->
    // 1.0"), a member that is no setting, an item past a list's end. A given
    // string and a result's Symbol of the same name agree.
    *corrections { |given, result, path, out|
        out = out ?? { List.new };
        case
        { given.isNil } { }
        { given.isKindOf(Dictionary) } {
            given.keysValuesDo { |k, v|
                if(result.isKindOf(Dictionary) and: { result.includesKey(k) }) {
                    this.corrections(v, result[k], path ++ "." ++ k, out)
                } { out.add(path ++ "." ++ k ++ " is no setting (ignored)") };
            };
        }
        { given.isKindOf(Array) } {
            given.do { |v, i|
                if(result.isKindOf(Array) and: { i < result.size }) {
                    this.corrections(v, result[i], path ++ "[" ++ i ++ "]", out)
                } { if(v.notNil) { out.add(path ++ "[" ++ i ++ "] is past the list's end (ignored)") } };
            };
        }
        { (given == result) or: { given.isString and: { result.isKindOf(Symbol) } and: { given.asSymbol == result } } } { }
        { out.add(path ++ " " ++ MegaFiles.json(given) ++ " -> " ++ MegaFiles.json(result)) };
        ^out
    }

    // The drums as they stand, as a preset in the Drums view's menu. A name
    // taken is refused unless `overwrite` is true.
    saveDrumPreset { |args|
        var src = source.value, drums = this.prDrums(src), dir = src !? { |s| s[\drumsPresetDir] }, name, slug;
        if(drums.isNil) { ^this.prNoDrums };
        name = args !? { |a| a.at("name") };
        if(name.isKindOf(String).not or: { name.stripWhiteSpace.isEmpty }) { ^this.class.failure("name the preset") };
        if(dir.isNil) { ^this.class.failure("there is no folder for drum presets") };
        if(File.exists(drums.presetPath(dir, name)) and: { (args.at("overwrite") == true).not }) {
            ^this.class.failure("there is a drum preset " ++ drums.presetSlug(name).quote
                ++ " already; overwrite: true replaces it")
        };
        slug = drums.savePreset(dir, name);
        if(slug.isNil) { ^this.class.failure("the preset was not written (the post window says why)") };
        this.prSay(src, "The AI saved the drums as " ++ slug.quote);
        ^this.class.success(this.class.obj([\saved, slug, \path, drums.presetPath(dir, name)]))
    }

    // ---- briefs ------------------------------------------------------------------
    // A brief: the players' standing instructions for the AI in a set ("bring
    // in the drums on our second take's second pass"), kept in megalooper's
    // briefs folder, one JSON file each (format "megalooper brief": name,
    // description, text). The bridges offer the folder's briefs to the AI app
    // as its prompts, read straight from the files so the app's menu has
    // them with megalooper closed; the AI writes them here when the players
    // ask (roadmap item 25, idea 11, 2026-12-17). megalooper ships one
    // (presets/briefs), copied once into a user folder that has none.
    *briefFormat { ^"megalooper brief" }
    *briefNameMax { ^80 }
    *briefTextMax { ^20000 }

    // A brief saved: its name, its whole text and a line on what it does
    // (the menu's description). A name taken is refused unless `overwrite`
    // is true.
    saveBrief { |args|
        var src = source.value, dir = src !? { |s| s[\briefsDir] }, name, text, about, path, why;
        name = args !? { |a| a.at("name") };
        text = args !? { |a| a.at("text") };
        about = args !? { |a| a.at("description") };
        if(name.isKindOf(String).not or: { name.stripWhiteSpace.isEmpty }) { ^this.class.failure("name the brief") };
        name = name.stripWhiteSpace;
        if(name.size > this.class.briefNameMax) {
            ^this.class.failure("a brief's name is " ++ this.class.briefNameMax ++ " characters at most")
        };
        if(text.isKindOf(String).not or: { text.stripWhiteSpace.isEmpty }) { ^this.class.failure("give the brief's whole text") };
        if(text.size > this.class.briefTextMax) {
            ^this.class.failure("a brief is " ++ this.class.briefTextMax ++ " characters at most")
        };
        if(about.notNil and: { about.isKindOf(String).not }) { ^this.class.failure("description is a line of text") };
        if(dir.isNil) { ^this.class.failure("there is no folder for briefs") };
        if(File.exists(dir).not) { File.mkdir(dir) };
        path = MegaFiles.presetPath(dir, name);
        if(File.exists(path) and: { (args.at("overwrite") == true).not }) {
            ^this.class.failure("there is a brief " ++ MegaFiles.presetSlug(name).quote
                ++ " already; overwrite: true replaces it")
        };
        why = MegaFiles.writeEvent(path, (version: 1, name: name, description: (about ? "").stripWhiteSpace, text: text),
            this.class.briefFormat, [\version, \name, \description, \text]);
        if(why.notNil) { ^this.class.failure("the brief was not written: " ++ why) };
        this.prSay(src, "The AI saved the brief " ++ name.quote);
        ^this.class.success(this.class.obj([\saved, MegaFiles.presetSlug(name), \name, name, \path, path]))
    }

    // JSON values as sclang's patterns hold them: an object an Event with
    // Symbol keys (a null member left out), a list an Array.
    *plain { |v|
        var e;
        if(v.isKindOf(MegaJsonObject)) {
            e = ();
            v.keysValuesDo { |k, x| e.put(k.asSymbol, this.plain(x)) };
            ^e
        };
        if(v.isKindOf(Array)) { ^v.collect { |x| this.plain(x) } };
        ^v
    }

    // `given` over `current`, at every depth: a member or an item given
    // replaces, one left out or null keeps what is there, and a list shorter
    // than the one there changes only its first items ("steps": {"chance":
    // [null, [6, 0, 3]]} sets the first three chance steps of lane 1). Neither
    // is touched; the answer is new.
    *mergePattern { |current, given|
        var out;
        if(given.isNil) { ^current.deepCopy };
        if(given.isKindOf(Dictionary) and: { current.isKindOf(Dictionary) }) {
            out = current.deepCopy;
            given.keysValuesDo { |k, v| out.put(k, this.mergePattern(current[k], v)) };
            ^out
        };
        if(given.isKindOf(Array) and: { current.isKindOf(Array) }) {
            ^current.collect { |c, i| this.mergePattern(c, given[i]) } ++ given.drop(current.size)
        };
        ^given.deepCopy
    }

    // A root or a scale given while the sequencer follows the loop's key
    // takes over from it, as one chosen on the Synth view does
    // (MegaSADrums.setNoteSetting): fromLoop goes off, and the one of the two
    // not given starts where the key is. A fromLoop given says itself.
    *takeOverKey { |given, drums|
        var k = drums.loopKey;
        if(given.isKindOf(Dictionary).not or: { given[\fromLoop].notNil } or: { drums.notes[\fromLoop] != true }
            or: { given[\root].isNil and: { given[\scale].isNil } }) { ^given };
        k !? {
            if(given[\root].isNil) { given.put(\root, k[\root]) };
            if(given[\scale].isNil) { k[\scale] !? { |i| given.put(\scale, i) } };
        };
        given.put(\fromLoop, false);
        ^given
    }

    // ---- the grains and the cutter -------------------------------------------------
    // Both are the Looper's, not Megalooper SA's: they work on the loop
    // whatever else runs, and both are changed as their own presets are
    // recalled (applyGranularPreset, applyBBCutPreset), so the AI's values
    // meet the checks a preset file meets.

    prLooper { |src| ^src !? { |s| s[\looper] } }

    prNoLooper { ^this.class.failure("there is no looper running") }

    // What `model` refuses (\refused, what, why) while `func` runs, as words.
    prHeard { |model, func|
        var heard = List.new, listener = { |obj, what, op, reason|
            if(what == \refused) { heard.add(op.asString ++ " refused: " ++ reason) } };
        model.addDependant(listener);
        protect { func.value } { model.removeDependant(listener) };
        ^heard
    }

    // The granular layer's settings by name (settings: (name: number), the
    // names the context's grains.settings has), its grain window by name
    // (window), whether it follows the take's chords (followChords), its
    // engine by name (engine: Cloud or Clock), whether the Clock plays the
    // beat groups (groups), what the Clock's grains read by name (reads:
    // Where it plays, Repeat or Shuffle), and/or the layer on or off (on).
    // Settings are
    // merged over what plays; a value held to its range is said in the
    // corrections.
    setGrains { |args|
        var src = source.value, looper = this.prLooper(src), settings, window, on, chords, engine, groups, reads, names, data, label, notes, w;
        if(looper.isNil) { ^this.prNoLooper };
        settings = args !? { |a| a.at("settings") };
        window = args !? { |a| a.at("window") };
        on = args !? { |a| a.at("on") };
        chords = args !? { |a| a.at("followChords") };
        engine = args !? { |a| a.at("engine") };
        groups = args !? { |a| a.at("groups") };
        reads = args !? { |a| a.at("reads") };
        if(settings.isNil and: { window.isNil } and: { on.isNil } and: { chords.isNil } and: { engine.isNil }
            and: { groups.isNil } and: { reads.isNil }) {
            ^this.class.failure("nothing to change: give settings, window, followChords, engine, groups, reads, on, or several")
        };
        names = LooperGrains.presetFields.collect { |f| f[0].asString };
        if(settings.notNil) {
            if(settings.isKindOf(MegaJsonObject).not) { ^this.class.failure("settings must be an object: name -> number") };
            settings.keysValuesDo { |k, v|
                if(w.isNil) {
                    if(names.includesEqual(k).not) { w = "the grains have no setting " ++ k ++ "; they have " ++ names.join(", ") } {
                        if(v.isNumber.not) { w = "grains." ++ k ++ " must be a number" } };
                };
            };
            if(w.notNil) { ^this.class.failure(w) };
        };
        if(window.notNil and: { this.class.grainWindowIndex(window).isNil }) {
            ^this.class.failure("there is no grain window " ++ window.asString.quote ++ "; there are "
                ++ LooperGrains.envNames.join(", "))
        };
        if(on.notNil and: { on.isKindOf(Boolean).not }) { ^this.class.failure("on is true or false") };
        if(chords.notNil and: { chords.isKindOf(Boolean).not }) { ^this.class.failure("followChords is true or false") };
        if(engine.notNil and: { this.class.grainEngineIndex(engine).isNil }) {
            ^this.class.failure("there is no grains engine " ++ engine.asString.quote ++ "; there are "
                ++ LooperGrains.engineNames.join(", "))
        };
        if(groups.notNil and: { groups.isKindOf(Boolean).not }) { ^this.class.failure("groups is true or false") };
        if(reads.notNil and: { this.class.grainReadsIndex(reads).isNil }) {
            ^this.class.failure("the Clock's grains cannot read " ++ reads.asString.quote ++ "; they read "
                ++ LooperGrains.readsNames.join(", "))
        };
        label = "grains' " ++ [settings !? { "settings" }, window !? { "window" }, chords !? { "chords" },
            engine !? { "engine" }, groups !? { "groups" }, reads !? { "reads" }, on !? { "switch" }]
            .reject(_.isNil).join(" and ");
        this.prSnapshot(\grains, label, (preset: looper.granularPresetData("before the AI's change"),
            on: looper.granularOn));
        notes = this.prHeard(looper, {
            if(settings.notNil or: { window.notNil } or: { chords.notNil } or: { engine.notNil } or: { groups.notNil }
                or: { reads.notNil }) {
                data = looper.granularPresetData("ai");
                settings !? { |set| set.keysValuesDo { |k, v| data[k.asSymbol] = v } };
                window !? { data[\env] = LooperGrains.envNames[this.class.grainWindowIndex(window)] };
                chords !? { data[\followChords] = chords };
                engine !? { data[\engine] = LooperGrains.engineNames[this.class.grainEngineIndex(engine)] };
                groups !? { data[\groups] = groups };
                reads !? { data[\reads] = LooperGrains.readsNames[this.class.grainReadsIndex(reads)] };
                looper.applyGranularPreset(data);
            };
            on !? { |flag| if(flag != looper.granularOn) { looper.toggleGranular } };
        });
        settings !? { |set| set.keysValuesDo { |k, v|
            this.class.corrections(v, looper.perform(LooperGrains.presetFields.detect { |f| f[0].asString == k }[1]),
                "grains." ++ k, notes) } };
        this.prSay(src, "The AI changed the " ++ label ++ " (it can revert it)");
        ^this.class.success(this.class.grainsOf(looper).add("corrections", notes.asArray).add("aiChanges", this.changeCount))
    }

    // What the Clock's grains read, its index in LooperGrains.readsNames from
    // its name, the case not minded, or nil.
    *grainReadsIndex { |name|
        ^if(name.isString.not) { nil } {
            LooperGrains.readsNames.detectIndex { |n| n.toLower == name.toLower }
        }
    }

    // A grain window's index in LooperGrains.envNames from its name, the
    // case not minded, or nil.
    *grainWindowIndex { |name|
        ^if(name.isString.not) { nil } {
            LooperGrains.envNames.detectIndex { |n| n.asString.toLower == name.toLower }
        }
    }

    // The cutter's voices (voices: a list merged by place over the voices
    // there: an item null keeps that voice, a member left out keeps its
    // value; a procedure changed starts from that procedure's defaults, and
    // fx given replaces the list), how many voices there are (voiceCount,
    // 1..4: voices past it go, new ones start as a new voice does), the mode
    // (mix, insert or gate) and/or the cutter on or off (on). Everything is
    // checked first; one thing wrong refuses it all. Values held to a range
    // are said in the corrections.
    setCutter { |args|
        var src = source.value, looper = this.prLooper(src), voices, count, mode, on, why, current, data, label, notes;
        if(looper.isNil) { ^this.prNoLooper };
        voices = args !? { |a| a.at("voices") };
        count = args !? { |a| a.at("voiceCount") };
        mode = args !? { |a| a.at("mode") };
        on = args !? { |a| a.at("on") };
        if([voices, count, mode, on].every(_.isNil)) {
            ^this.class.failure("nothing to change: give voices, voiceCount, mode, on, or several")
        };
        current = looper.bbcutPresetData("before the AI's change");
        why = this.class.cutterWhy(looper, current, voices, count, mode, on);
        if(why.notNil) { ^this.class.failure(why) };
        voices = this.class.plain(voices) ? [];
        count = count ?? { current[\voices].size.max(voices.size) };
        label = "cutter's " ++ [if(voices.notEmpty or: { args.at("voiceCount").notNil }) { "voices" },
            mode !? { "mode" }, on !? { "switch" }].reject(_.isNil).join(" and ");
        this.prSnapshot(\cutter, label, (preset: current, on: looper.bbcut));
        data = (version: looper.bbcutPresetVersion, name: "ai", mode: (mode ? current[\mode]).asSymbol,
            voices: Array.fill(count, { |i| this.class.cutterVoice(looper, current[\voices][i], voices[i]) }));
        notes = this.prHeard(looper, {
            looper.applyBBCutPreset(data);
            on !? { |flag| looper.bbcut = flag };
        });
        this.class.corrections(voices, looper.bbcutPresetData[\voices], "voices", notes);
        if(on == true and: { looper.bbcut.not } and: { notes.isEmpty }) {
            notes.add("the cutter comes in at the loop's next downbeat")
        };
        this.prSay(src, "The AI changed the " ++ label ++ " (it can revert it)");
        ^this.class.success(this.class.cutterOf(looper).add("corrections", notes.asArray).add("aiChanges", this.changeCount))
    }

    // Voice `given` (an Event, or nil to keep it) over `base` (a voice as
    // bbcutPresetData has it, or nil for a new one), as a preset holds it.
    *cutterVoice { |looper, base, given|
        var out = (base ?? { looper.bbcutVoiceData(looper.defaultBBCutVoice) }).deepCopy, proc;
        if(given.isNil) { ^out };
        proc = (given[\proc] ? out[\proc]).asSymbol;
        if(proc != out[\proc]) { out[\params] = looper.defaultParamsFor(proc) };
        out = this.mergePattern(out, given.copy.put(\fx, nil));
        out[\proc] = proc;
        given[\fx] !? { |fx| out[\fx] = fx.collect(_.asSymbol) };
        ^out
    }

    // Why a set_cutter request can't be done as it stands, or nil.
    *cutterWhy { |looper, current, voices, count, mode, on|
        var procs = looper.bbcutProcOrder.collect(_.asString), synths = looper.bbcutSynthKeys.collect(_.asString);
        var fxs = looper.bbcutFxOrder.collect(_.asString), keys = #["enabled", "proc", "synth", "fx", "ratio", "amp", "pan", "params"];
        var w, proc, params, tag;
        if(mode.notNil and: { #["mix", "insert", "gate"].includesEqual(mode).not }) { ^"mode is mix, insert or gate" };
        if(on.notNil and: { on.isKindOf(Boolean).not }) { ^"on is true or false" };
        if(count.notNil and: { count.isInteger.not or: { count < 1 } or: { count > 4 } }) { ^"voiceCount is 1, 2, 3 or 4" };
        if(voices.isNil) { ^nil };
        if(voices.isKindOf(Array).not) { ^"voices must be a list of objects (or null to keep a voice)" };
        if(voices.size > (count ? 4)) { ^"there are " ++ voices.size ++ " voices given, more than " ++ (count ? 4) };
        voices.do { |x, i|
            tag = "voice " ++ (i + 1);
            if(w.isNil and: { x.notNil }) {
                if(x.isKindOf(MegaJsonObject).not) { w = tag ++ " is an object (or null to keep it)" } {
                    x.keysValuesDo { |k, v|
                        if(w.isNil and: { keys.includesEqual(k).not }) {
                            w = tag ++ " has no " ++ k ++ "; a voice has " ++ keys.join(", ") }
                    };
                    proc = x.at("proc") ?? { (current[\voices][i] !? { |vd| vd[\proc] } ? looper.defaultBBCutProc).asString };
                    case
                    { w.notNil } { }
                    { procs.includesEqual(proc).not } { w = tag ++ ": there is no procedure " ++ proc.asString ++ "; there are " ++ procs.join(", ") }
                    { x.at("synth").notNil and: { synths.includesEqual(x.at("synth")).not } } {
                        w = tag ++ ": there is no cut synth " ++ x.at("synth").asString ++ "; there are " ++ synths.join(", ") }
                    { x.at("fx").notNil and: { x.at("fx").isKindOf(Array).not
                        or: { x.at("fx").any { |f| fxs.includesEqual(f).not } } } } {
                        w = tag ++ ": fx is a list of " ++ fxs.join(", ") }
                    { x.at("enabled").notNil and: { x.at("enabled").isKindOf(Boolean).not } } { w = tag ++ ": enabled is true or false" }
                    { #["ratio", "amp", "pan"].any { |k| x.at(k).notNil and: { x.at(k).isNumber.not } } } {
                        w = tag ++ ": ratio, amp and pan are numbers" }
                    { x.at("params").notNil and: { x.at("params").isKindOf(MegaJsonObject).not } } {
                        w = tag ++ ": params must be an object: name -> number" }
                    { x.at("params").notNil } {
                        params = looper.bbcutProcSpecs[proc.asSymbol][\params].collect { |e| e[\key].asString };
                        x.at("params").keysValuesDo { |k, v|
                            if(w.isNil) {
                                if(params.includesEqual(k).not) {
                                    w = tag ++ ": " ++ proc ++ " has no parameter " ++ k ++ "; it has " ++ params.join(", ") } {
                                    if(v.isNumber.not) { w = tag ++ ": " ++ k ++ " must be a number" } };
                            };
                        };
                    };
                };
            };
        };
        ^w
    }

    // The granular layer as it stands, as a preset in the Grains view's
    // menu. A name taken is refused unless `overwrite` is true.
    saveGrainsPreset { |args|
        ^this.prSaveLooperPreset(args, \grainsPresetDir, "grains", \granularPresetPath, \granularPresetSlug,
            \saveGranularPreset)
    }

    // The cutter as it stands (every voice and the mode), as a preset in the
    // Cutter view's menu. A name taken is refused unless `overwrite` is true.
    saveCutterPreset { |args|
        ^this.prSaveLooperPreset(args, \cutterPresetDir, "cutter", \bbcutPresetPath, \bbcutPresetSlug,
            \saveBBCutPreset)
    }

    prSaveLooperPreset { |args, dirKey, what, pathSel, slugSel, saveSel|
        var src = source.value, looper = this.prLooper(src), dir = src !? { |s| s[dirKey] }, name, slug, path;
        if(looper.isNil) { ^this.prNoLooper };
        name = args !? { |a| a.at("name") };
        if(name.isKindOf(String).not or: { name.stripWhiteSpace.isEmpty }) { ^this.class.failure("name the preset") };
        if(dir.isNil) { ^this.class.failure("there is no folder for " ++ what ++ " presets") };
        path = looper.perform(pathSel, dir, name);
        if(File.exists(path) and: { (args.at("overwrite") == true).not }) {
            ^this.class.failure("there is a " ++ what ++ " preset " ++ looper.perform(slugSel, name).quote
                ++ " already; overwrite: true replaces it")
        };
        slug = looper.perform(saveSel, dir, name);
        if(slug.isNil) { ^this.class.failure("the preset was not written (the post window says why)") };
        this.prSay(src, "The AI saved the " ++ what ++ " as " ++ slug.quote);
        ^this.class.success(this.class.obj([\saved, slug, \path, path]))
    }

    // ---- the context -----------------------------------------------------------

    // What is playing and how it is set, from `src` (looper:, sa:, profile:).
    *context { |src|
        var looper = src !? { |s| s[\looper] }, sa = src !? { |s| s[\sa] };
        var drums = sa !? { |m| m.drums };
        ^this.obj([
            \format, "megalooper context", \version, this.version,
            \profile, src !? { |s| s[\profile] !? { |p| p.asString } },
            \standalone, sa.notNil,
            \loop, this.loopOf(looper),
            \now, looper !? { |l| this.nowOf(l, src !? { |x| x[\playhead] }) },
            \tempo, sa !? { |m| m.tempo },
            \drums, drums !? { |d| this.drumsOf(d).add("presets", d.presetNames(src[\drumsPresetDir]))
                .add("loadedPreset", this.shownOf(src, \drums)) },
            \synth, sa !? { |m| this.synthOf(m).add("presets", m.synthPresetNames(src[\synthPresetDir]))
                .add("loadedPreset", this.shownOf(src, \synth)) },
            \chains, sa !? { |m| m.sessionInfo[\chains] },
            \grains, looper !? { |l| this.grainsOf(l) },
            \cutter, looper !? { |l| this.cutterOf(l) },
            \recent, src !? { |s| s[\recent] } !? { |f| f.value } !? { |list| this.recentOf(list) }
        ])
    }

    // What the players and the AI changed in the last minute, oldest first,
    // from MegaActionLog.recentWithin: nil when Log every action is off.
    *recentOf { |list|
        ^this.obj([
            \about, "What was changed in the last minute, oldest first: secondsAgo, the part (looper, sa: the "
                "effects and the mixer, drums: the drums and the note sequence, wave: the Wave synth, window: "
                "its views and preset bars), what (the setting or switch, as megalooper names it), args (which "
                "one and its new value), and by: player or ai (your own changes).",
            \changes, list.collect { |e|
                this.obj([\secondsAgo, e[0].round(0.1), \part, e[1].asString, \what, e[2].asString,
                    \args, e[3].collect { |x| this.plainArg(x) }, \by, (e[4] ? "player").asString])
            }
        ])
    }

    // An action's argument as JSON can say it: a name as a String.
    *plainArg { |x|
        ^case
        { x.isKindOf(Symbol) } { x.asString }
        { x.isKindOf(Collection) and: { x.isString.not } and: { x.isKindOf(Dictionary).not } } {
            x.collect { |y| this.plainArg(y) } }
        { x }
    }

    // The preset `part`'s view (\drums, \synth) shows as loaded, where a
    // window answers: its slug, or nil.
    // An engine's index in LooperGrains.engineNames from its name, the case
    // not minded, or nil.
    *grainEngineIndex { |name|
        ^if(name.isString.not) { nil } {
            LooperGrains.engineNames.detectIndex { |n| n.asString.toLower == name.toLower }
        }
    }
    *shownOf { |src, part| ^src !? { |s| s[\presetShown] } !? { |f| f.value(part) } }

    // The granular layer: on or off, its settings by name, its grain window,
    // and the arc's intensity, which scales its level.
    *grainsOf { |looper|
        var data = looper.granularPresetData;
        ^this.obj([
            \on, looper.granularOn,
            \settings, this.obj(LooperGrains.presetFields.collect { |f| [f[0], data[f[0]]] }.flatten(1)),
            \window, data[\env],
            \followChords, data[\followChords] == true,
            \engine, data[\engine],
            \groups, data[\groups] == true,
            \reads, data[\reads],
            \intensity, looper.intensity
        ])
    }

    // The cutter: on or off, its mode, the arc's intensity, which scales each
    // procedure's pedal parameter, and its voices as a cutter preset holds
    // them, their parameters in the window's order, whole or not as a preset
    // recall makes them (a new voice holds a default 0 that a recall makes
    // 0.0).
    *cutterOf { |looper|
        var data = looper.bbcutPresetData;
        ^this.obj([
            \on, looper.bbcut,
            \mode, data[\mode],
            \intensity, looper.intensity,
            \voices, data[\voices].collect { |vd|
                var spec = looper.bbcutProcSpecs[vd[\proc]];
                this.obj([\enabled, vd[\enabled], \proc, vd[\proc], \synth, vd[\synth], \fx, vd[\fx],
                    \ratio, vd[\ratio], \amp, vd[\amp], \pan, vd[\pan],
                    \params, this.obj(spec[\params].collect { |e|
                        [e[\key], vd[\params][e[\key]] !? { |v| if(e[\int] == true) { v.round.asInteger } { v.asFloat } }]
                    }.flatten(1))])
            }
        ])
    }

    // The loop's state and the reading in force: its signature as the window
    // shows it ("7/8", "7+7+7+8/8"), its bars (each in units of 1 /
    // denominator), its tempo in quarter notes a minute and its length.
    *loopOf { |looper|
        var r;
        if(looper.isNil) { ^nil };
        r = looper.lastResult;
        ^this.obj([
            \state, looper.state !? { |s| s.asString },
            \reading, if(r.isNil or: { r[\denominator].isNil }) { nil } {
                this.obj([
                    \signature, MeterAnalyzer.sigString(r),
                    \numerator, r[\numerator], \denominator, r[\denominator],
                    \bars, (r[\bars] ?? { Array.fill(r[\k] ? 1, r[\numerator]) }).asArray,
                    // How each bar is felt: its beat groups in units of 1 /
                    // denominator (2+2+3 for a bar of 7/8), as the count
                    // on Perform shows them.
                    \groups, (r[\bars] ?? { Array.fill(r[\k] ? 1, r[\numerator]) }).asArray.collect { |b|
                        MeterAnalyzer.beatGrouping(b, r[\denominator]) },
                    \barCount, r[\k],
                    \bpm, r[\bpm], \loopSeconds, r[\loopDur],
                    \byHand, r[\from] == \hand
                ] ++ this.accentOf(r))
            },
            \take, this.takeOf(looper),
            \about, "number: which loop is there, counted since megalooper started: every take and every next "
                "loop is the next number (1 the first take's); a clear does not reset the count, so a take after "
                "a clear is one more; an overdub, a multiply, half-time or a stop keep it; null with no loop "
                "(cleared, or none yet). takes: how many of those loops were takes, recorded from no loop (a next "
                "loop is none), since megalooper started; a clear does not reset it either. events: what happened to the loop since megalooper started, "
                "oldest first (the last " ++ LoopHistory.maxEvents ++ "), each with secondsAgo and pass (which "
                "time round the loop it came in, as now.pass): record (a take began recording), take (it plays, "
                "as loop number `loop`, the `take`th take), overdub and overdubEnd, multiply (the loop copied `factor` times: the "
                "same loop, longer, playing on; not a new loop), nextLoop (a new loop made of `passes` passes of "
                "the one before), undo (`undid` names what it took back; that event says undone), stop, play "
                "(from the loop's top), halfTime (on or off), beatShift (`beats`), reading (a new meter reading "
                "landed: its signature), clear (the loop emptied; the count goes on).",
            \number, looper.loopNumber,
            \takes, looper.historyPart.takes,
            \events, this.loopEventsOf(looper, SystemClock.seconds)
        ])
    }

    // The loop's events (LoopHistory), oldest first, for the context: what,
    // how long ago, the pass, and what the event says.
    *loopEventsOf { |looper, now|
        var h = looper.historyPart;
        ^h.events.collect { |e|
            var pairs = [\what, e[\what].asString, \secondsAgo, (now - e[\at]).max(0).round(0.1), \pass, e[\pass]];
            #[\loop, \take, \passes, \factor, \undid, \on, \beats, \signature].do { |k|
                e[k] !? { |v| pairs = pairs ++ [k, if(v.isKindOf(Symbol)) { v.asString } { v }] } };
            if(e[\undone] == true) { pairs = pairs ++ [\undone, true] };
            this.obj(pairs)
        }.asArray
    }

    // How the take's loudness fits a reading, as the analyser scored it: for
    // a meter, accentFit, how well its loud hits fall on the meter's strong
    // beats (the downbeat, then each beat group's first: MeterAnalyzer's
    // accent template), 0 not at all to 1 exactly; for uneven bars,
    // barLineAccent, how loud its bar lines are against its mean hit (1: as
    // loud as an average hit). Neither for a reading given by hand or a
    // fallback, which no loudness decided.
    *accentOf { |r|
        var a = r[\accent];
        // A set's log holds the reading as JSON: its `from` is a String.
        if(a.isNil or: { r[\error].notNil } or: { (r[\from] !? { |f| f.asString }) == "hand" }) { ^[] };
        ^if(MeterAnalyzer.isUneven(r)) { [\barLineAccent, a.round(0.01)] } { [\accentFit, a.round(0.001)] }
    }

    // Where the loop is now and what is coming: the bar, the beat and its
    // group as the count on Perform shows them (MeterDecision.beatCountAt), from the
    // window's prediction of the playhead (`playhead`, a function answering
    // seconds into the loop) or, without one, from where the passes began;
    // half-time, reverse, a break, a dissolve, the arc's intensity, and the
    // events on their way (Looper.upcoming) in seconds from now.
    *nowOf { |looper, playhead|
        var r = looper.countResult, dur = looper.loopDuration, now = SystemClock.seconds, pos, c, moving;
        moving = #[\playing, \overdubbing].includes(looper.state) and: { dur > 0 };
        pos = if(moving) {
            (playhead !? { |f| f.value }) ?? {
                looper.passStart !? { |t0| (((now - t0) * looper.speed) * if(looper.reverseFlag) { -1 } { 1 }).mod(dur) } }
        };
        c = pos !? { |p| MeterDecision.beatCountAt(p, r, dur, nil, looper.reverseFlag) };
        ^this.obj([
            \about, "Where the loop is as you read this (to about a beat) and what is on its way. bar and beat "
                "count from 1; group is the beat group of the bar it is in (the bar's groups are in "
                "loop.reading.groups), groupBeat the beat within it. halfTime: off, armed, on or releasing "
                "(the loop at half speed, an octave down, with the drums and the synth's notes at half tempo). reversed: "
                "the loop plays backwards; a reverse lands on the next loop boundary, as reverse or forward in coming. "
                "notesBackwards: each of the loop's notes plays backwards in its own slot (it lands on a boundary too, "
                "as notesBackwards or notesForwards in coming); beatShift in coming: the loop's audio moving whole "
                "beats against its bar lines (the drums and bar lines stay where they are); staccato: how short the loop's notes are, 0 as "
                "played to 1 the shortest, each ending as staccatoShape says (gate: held, then cut; decay: fading "
                "from its attack); slices: how many notes a pass of the loop was cut into (0: none yet). "
                "roll: the roll's pedal (0 off; up to 1, a moment of the loop held and repeated in windows that "
                "halve, landing on a group head with the loop where it would have been), rolling: off, armed, on "
                "or landing, rollDrums: the drums roll with it. "
                "coming: what lands on a coming loop boundary, in seconds. "
                "pass: which time round the loop is playing, 1 the first time after its take or next loop "
                "(loop.number); every time the loop comes round to its start adds one, and so does a play from a "
                "stop; a multiply or half-time makes the passes longer from then on and does not restart the "
                "count. null with no loop.",
            \playing, moving,
            \pass, looper.loopPass,
            \bar, c !? { |x| x[\bar] }, \barCount, c !? { |x| x[\barCount] },
            \beat, c !? { |x| x[\beat] }, \beatsPerBar, c !? { |x| x[\beatsPerBar] },
            \group, c !? { |x| x[\group] }, \groupBeat, c !? { |x| x[\groupBeat] },
            \halfTime, looper.halfTime.asString, \speed, looper.speed,
            \reversed, looper.reverseFlag,
            \notesBackwards, looper.notesBackwards, \staccato, looper.noteLength.round(0.01),
            \staccatoShape, looper.noteShape.asString, \slices, looper.sliceCount,
            \roll, looper.roll.round(0.01), \rolling, looper.rollState.asString, \rollDrums, looper.rollDrums,
            \onBreak, looper.onBreak,
            \dissolving, looper.dissolving, \dissolve, looper.dissolvePos.round(0.01),
            \intensity, looper.intensity,
            \breakLoops, looper.breakLoops, \dissolveLoops, looper.dissolveLoops,
            \coming, if(moving) { looper.upcoming(now).collect { |e|
                this.obj([\what, e[\what].asString, \inSeconds, (e[\at] - now).max(0).round(0.01)]) } } { [] }
        ])
    }

    // What the take was heard to play, on the reading's bar grid, in
    // sixteenths from the record press (the transport's beat one; an
    // overdub's reading counts from its downbeatPhase): per bar a grid, "X"
    // a strong hit (two thirds of the loudest or more), "x" a hit, "." none,
    // and the hits with their strength (0..1 of the loudest) and their pitch
    // where the pitch tracker heard one; and the chords it heard, where they
    // start. nil without a reading, or before a take with onsets, or when a
    // sixteenth is no whole share of the denominator's unit (x/32).
    *takeOf { |looper|
        ^looper !? { |l| this.gridOf(l.lastResult, l.takeOnsets, l.takePitches,
            "What the first take played, on the bar grid in sixteenths from the downbeat: "
                "X a strong hit, x a hit, . nothing. at counts sixteenths from the bar's start (0). "
                "note is the pitch heard at a hit, where one was. Overdubs are not in it.") }
    }

    // A take's hits on reading `r`'s bar grid (takeOf, and a past set's takes
    // in get_set): `onsets` [seconds from the record press, strength] pairs,
    // `pitches` the pitch tracker's readings (none for a past set's).
    *gridOf { |r, onsets, pitches, about|
        var den, beatDur, six, units, cycles, barSix, starts;
        var rows, loudest, total, bar, at, q, strength, chords;
        onsets = onsets ? [];
        if(r.isNil or: { r[\error].notNil } or: { r[\denominator].isNil } or: { r[\tau].isNil }
            or: { r[\loopDur].isNil } or: { onsets.isEmpty }) { ^nil };
        den = r[\denominator].asInteger;
        if((den < 1) or: { (16 % den) != 0 }) { ^nil };
        beatDur = r[\tau] * (r[\sub] ? 1);
        six = beatDur * den / 16;
        units = MeterAnalyzer.barsOf(r);
        cycles = (((r[\loopDur] / beatDur).round / units.sum).round.asInteger).max(1);
        barSix = (units ! cycles).flatten.collect { |b| (b * 16 / den).round.asInteger };
        total = barSix.sum;
        starts = [0] ++ barSix.integrate.drop(-1);
        rows = barSix.collect { |n| (grid: String.fill(n, $.), hits: List.new) };
        loudest = onsets.collect { |o| o[1] ? 0 }.maxItem.max(1e-9);
        onsets.do { |o|
            q = (((o[0] - (r[\downbeatPhase] ? 0)) / six).round.asInteger).mod(total);
            bar = starts.lastIndexForWhich { |s0| s0 <= q } ? 0;
            at = q - starts[bar];
            strength = ((o[1] ? 0) / loudest).clip(0, 1);
            if(strength >= (2/3)) { rows[bar][\grid][at] = $X } {
                if(rows[bar][\grid][at] != $X) { rows[bar][\grid][at] = $x } };
            rows[bar][\hits].add(this.obj([\at, at, \strength, strength.round(0.01),
                \note, this.noteName(this.pitchAt(pitches, o[0]))]));
        };
        chords = (r[\chordSegments] ? []).collect { |c|
            q = (((c[\start] - (r[\downbeatPhase] ? 0)) / six).round.asInteger).mod(total);
            bar = starts.lastIndexForWhich { |s0| s0 <= q } ? 0;
            this.obj([\bar, bar + 1, \at, q - starts[bar],
                \chord, [c[\rootName], c[\scaleName]].reject(_.isNil).join(" ")])
        };
        ^this.obj((if(about.notNil) { [\about, about] } { [] }) ++ [
            \sixteenthsPerBar, barSix,
            \bars, rows.collect { |row, i| this.obj([\bar, i + 1, \grid, row[\grid], \hits, row[\hits].asArray]) },
            \chords, chords
        ])
    }

    // ---- the sets recorded before ---------------------------------------------------
    // The set recorder's logs (LooperSessionRecorder: <sessionDir>/<stamp>…
    // -events.jsonl, a JSON object a line), read for the AI: which sets there
    // are, and one set's story, so between rehearsals it can do what the
    // roadmap's rounds did by hand ("what did the analyser get wrong on
    // Thursday, and what did we play there?"). Read only. The drums' hits,
    // thousands a set, are counted, not listed.

    *setsMax { ^20 }

    // Every set's log in `dir`, newest first.
    *setFiles { |dir|
        if(dir.isNil or: { File.exists(dir).not }) { ^[] };
        ^(LooperSessionRecorder.globQuote(dir) +/+ "*-events.jsonl").pathMatch.sort.reverse
    }

    // A set's id: its log's name without "-events.jsonl" (its stamp, and the
    // tempo and meter the recorder named it by).
    *setIdOf { |path| ^path.basename.drop("-events.jsonl".size.neg) }

    // A log read: (header:, events: the records but the hits, as Events,
    // hits: (total:, main:, break:, onset:)).
    *readSet { |path|
        var header, events = List.new, hits = (total: 0, main: 0, break: 0, onset: 0), o;
        (File.readAllString(path) ? "").split($\n).do { |line|
            case
            { line.contains("\"ev\": \"hit\"") } {
                hits[\total] = hits[\total] + 1;
                case
                { line.contains("\"slot\": \"onset\"") } { hits[\onset] = hits[\onset] + 1 }
                { line.contains("\"which\": \"break\"") } { hits[\break] = hits[\break] + 1 }
                { hits[\main] = hits[\main] + 1 };
            }
            { line.size > 2 } {
                o = MegaFiles.parseObject(line);
                if(o.isKindOf(MegaJsonObject)) {
                    o = this.plain(o);
                    if(o[\ev] == "session") { header = o } { events.add(o) };
                };
            };
        };
        ^(header: header, events: events, hits: hits)
    }

    // The wall clock `t` seconds into a set that began at `date` (the log's
    // "Mon Oct 26 19:11:12 2026"), "19:13:05"; its day, "Mon Oct 26".
    *clockAt { |date, t|
        var parts = date !? { |d| d.split($ ).reject(_.isEmpty) }, hms, secs;
        if(parts.isNil or: { parts.size < 4 } or: { t.isNumber.not }) { ^nil };
        hms = parts[3].split($:).collect(_.asInteger);
        if(hms.size != 3) { ^nil };
        secs = ((hms[0] * 3600) + (hms[1] * 60) + hms[2] + t.floor).asInteger.mod(86400);
        ^[secs div: 3600, (secs div: 60) % 60, secs % 60].collect { |n| n.asString.padLeft(2, "0") }.join(":")
    }
    *dayOf { |date| ^date !? { |d| d.split($ ).reject(_.isEmpty).keep(3).join(" ") } }

    // A reading as the window says it: signature, tempo, bars, the
    // analyser's score where it had one.
    *readingWords { |r|
        if(r.isNil or: { r[\denominator].isNil }) { ^nil };
        ^this.obj([\signature, MeterAnalyzer.sigString(r), \bpm, r[\bpm] !? { |b| b.round(0.1) },
            \bars, MeterAnalyzer.barsOf(r).asArray, \score, r[\score] !? { |x| x.round(0.001) },
            \byHand, r[\from] == "hand"] ++ this.accentOf(r))
    }

    // `limit` sets (setsMax), newest first, each in a line or two.
    *listSets { |src, args|
        var files = this.setFiles(src !? { |s| s[\sessionDir] }), limit;
        limit = (args !? { |a| a.at("limit") }) ? this.setsMax;
        if(limit.isInteger.not or: { limit < 1 }) { ^this.failure("limit is a whole number, 1 or more") };
        ^this.success(this.obj([
            \about, "The sets megalooper recorded (Record set), newest first. takes: each take's time and "
                "the meter reading the analyser applied; readingsArmed: presses of Next reading (or bars "
                "given by hand, byHand) and readingsLanded/readingsCancelled what became of them: a take "
                "whose reading was changed is one the analyser got wrong. get_set with an id tells a set "
                "in full: every take with what was played on its bar grid, every change the players made.",
            \sets, files.keep(limit).collect { |p| this.setSummary(p) },
            \more, (files.size - limit).max(0)
        ]))
    }

    *setSummary { |path|
        var set = this.readSet(path), h = set[\header], ev = set[\events], date = h !? { |x| x[\date] };
        var stop = ev.detect { |e| e[\ev] == "sessionStop" };
        var count = { |name| ev.count { |e| e[\ev] == name } };
        ^this.obj([
            \id, this.setIdOf(path),
            \day, this.dayOf(date), \started, this.clockAt(date, 0),
            \minutes, stop !? { |e| ((e[\elapsed] ? e[\t] ? 0) / 60).round(0.1) },
            \readingAtStart, h !? { |x| this.readingWords(x[\loop]) },
            \takeAtStart, (h !? { |x| x[\take] }).notNil,
            \takes, ev.select { |e| e[\ev] == "take" }.collect { |e|
                this.obj([\at, this.clockAt(date, e[\t]), \reading, this.readingWords(e[\result])]) },
            \readingsArmed, count.("readingArmed"),
            \byHand, ev.count { |e| (e[\ev] == "readingArmed") and: { e[\via] == "hand" } },
            \readingsLanded, count.("readingLanded"), \readingsCancelled, count.("readingCancelled"),
            \thresholdChanges, count.("threshold"), \overdubs, count.("overdubStart"),
            \breaks, count.("breakStart"), \clears, count.("clear"), \halfTime, count.("halfTime"),
            \drumHits, set[\hits][\total],
            // Recorded with Log every action: every change is in it, and
            // get_set_state can say how anything was set at any second.
            \everyAction, (h !? { |x| x[\actions] }) == true, \actions, count.("act")
        ])
    }

    // One set in full (`id` from list_sets, or its stamp): the reading it
    // began with, and every record but the hits, in time, as the AI can use
    // them; a take with what it played on the bar grid of the reading the
    // analyser applied (`grids` false leaves the grids out).
    *getSet { |src, args|
        var found = this.setPathFor(src, args), path, set, h, date, grids, from, to, events;
        found[\error] !? { |why| ^this.failure(why) };
        path = found[\path];
        grids = (args.at("grids") ? true) != false;
        from = args.at("from");
        to = args.at("to");
        if((from.notNil and: { from.isNumber.not }) or: { to.notNil and: { to.isNumber.not } }) {
            ^this.failure("from and to are seconds into the set") };
        set = this.readSet(path);
        h = set[\header];
        date = h !? { |x| x[\date] };
        events = set[\events].select { |e|
            (e[\ev] != "state") and: { from.isNil or: { (e[\t] ? 0) >= from } } and: { to.isNil or: { (e[\t] ? 0) <= to } } };
        ^this.success(this.obj([
            \about, "A recorded set, in time: at is the clock, seconds the time into the set. takeAtStart: "
                "the take a set begun with a loop playing was made of, played on the reading at its start. A take: the "
                "reading the analyser applied, its runners-up (alternatives), and played, the take's hits "
                "on that reading's bar grid in sixteenths (X strong, x a hit, . none). readingArmed: the "
                "players asked for another reading (via next, or hand: bars they gave), landing at lands; "
                "readingLanded: it came in; readingCancelled: it did not. threshold: the onset "
                "threshold moved (higher hears fewer hits); a take's autoLevelDb is how far the analysis "
                "turned the dry input up to hear it at one level (null before that existed). act (in a set "
                "recorded with every action, "
                "everyAction): a change, its part (looper, sa: the effects and the mixer, drums: the drums and "
                "the note sequence, wave: the Wave synth, window: its views and preset bars), what changed, "
                "args (which one and its new value) and by: player or ai. A knob turned is at most ten a "
                "second. get_set_state says how everything was set at a second of the set.",
            \everyAction, (h !? { |x| x[\actions] }) == true,
            \id, this.setIdOf(path), \day, this.dayOf(date), \started, this.clockAt(date, 0),
            \build, h !? { |x| x[\build] }, \fallback, h !? { |x| x[\fallback] },
            \readingAtStart, h !? { |x| this.readingWords(x[\loop]) },
            // A set begun with a loop playing: the take it was made of, what
            // it played on the reading in force, with the pitches heard.
            \takeAtStart, (h !? { |x| x[\take] }) !? { |t|
                this.obj([\reading, this.readingWords(t[\result]),
                    \alternatives, (t[\candidates] ? []).drop(1).keep(3).collect { |c| this.readingWords(c) },
                    \played, if(grids) { this.gridOf(h[\loop] ? t[\result], t[\onsets], t[\pitches], nil) }]) },
            \events, events.collect { |e| this.eventOf(e, date, grids) }.reject(_.isNil),
            \drumHits, this.obj([\total, set[\hits][\total], \main, set[\hits][\main],
                \break, set[\hits][\break], \onsetKit, set[\hits][\onset]])
        ]))
    }

    // One record of a set as get_set gives it, or nil for one that says
    // nothing to the AI (the recorder's own: audio, files).
    *eventOf { |e, date, grids|
        var base = [\at, this.clockAt(date, e[\t]), \seconds, (e[\t] ? 0).round(0.1), \event, e[\ev]];
        var scalars = { e.keys.asArray.sort.reject { |k| #[\t, \ev].includes(k) }.select { |k|
            e[k].isNumber or: { e[k].isString } or: { e[k].isKindOf(Boolean) } }.collect { |k|
            [k, if(e[k].isFloat) { e[k].round(0.001) } { e[k] }] }.flatten(1) };
        ^switch(e[\ev],
            "audio", { nil },
            "files", { nil },
            "take", { this.obj(base ++ [\reading, this.readingWords(e[\result]),
                \alternatives, (e[\candidates] ? []).drop(1).keep(3).collect { |c| this.readingWords(c) },
                \onsets, (e[\onsets] ? []).size, \threshold, e[\threshold] !? { |x| x.round(0.001) },
                \autoLevelDb, e[\tapGainDb],
                \played, if(grids) { e[\result] !? { |r| this.gridOf(r, e[\onsets], nil, nil) } }]) },
            "readingArmed", { this.obj(base ++ [\index, e[\index], \of, e[\of], \via, e[\via],
                \lands, this.clockAt(date, e[\landsAt]), \reading, this.readingWords(e[\reading])]) },
            "readingLanded", { this.obj(base ++ [\index, e[\index], \reading, this.readingWords(e[\reading])]) },
            "act", { this.obj(base ++ [\part, e[\part], \what, e[\what], \args, e[\args] ? [],
                \by, e[\by] ? "player"]) },
            "state", { nil },
            { this.obj(base ++ scalars.value) }
        )
    }

    // The set `args` names by its id (list_sets) or stamp, under the session
    // folder: (path:) or (error:).
    *setPathFor { |src, args|
        var id = args !? { |a| a.at("id") }, path;
        if(id.isNil) { ^(error: "id is needed: list_sets gives the sets' ids") };
        id = id.asString;
        if(id.isEmpty or: { id.any { |c| (c.isAlphaNum or: { "-_.".includes(c) }).not } }) {
            ^(error: "no set " ++ id.quote) };
        path = this.setFiles(src !? { |s| s[\sessionDir] }).detect { |p|
            var i = this.setIdOf(p); (i == id) or: { i.beginsWith(id ++ "-") } };
        if(path.isNil) { ^(error: "no set " ++ id.quote ++ "; list_sets gives the ids") };
        ^(path: path)
    }

    // How a set recorded with every action was set `at` seconds in: each
    // `state` line up to `at` (the set's first lines hold every part's), a
    // later one replacing what it holds (drums, synth, chains, mixer, grains,
    // cutter, looper), and the changes after the last state of their part up
    // to `at`, which it does not hold yet (a part's state is written once it
    // has been left alone for two seconds).
    *getSetState { |src, args|
        var found = this.setPathFor(src, args), set, h, at, merged = (), when = (), lastOf = (), since;
        var order = #[\drums, \synth, \chains, \mixer, \grains, \cutter, \looper];
        found[\error] !? { |why| ^this.failure(why) };
        at = args.at("at");
        if(at.isNumber.not) { ^this.failure("at is needed: seconds into the set") };
        set = this.readSet(found[\path]);
        h = set[\header];
        if(h.isNil or: { h[\actions] != true }) {
            ^this.failure("this set was recorded without Log every action, so how it was set was not kept")
        };
        set[\events].do { |e|
            if((e[\ev] == "state") and: { (e[\t] ? 0) <= at } and: { e[\state].isKindOf(Dictionary) }) {
                lastOf.put(e[\part].asSymbol, e[\t]);
                e[\state].keysValuesDo { |k, v| merged.put(k, v); when.put(k, e[\t]) };
            };
        };
        since = set[\events].select { |e|
            (e[\ev] == "act") and: { (e[\t] ? 0) <= at }
                and: { (e[\t] ? 0) > (lastOf[(e[\part] ? "").asSymbol] ? 0) } };
        ^this.success(this.obj([
            \about, "How the set was set at a second of it, in the shapes get_context gives (drums, synth, "
                "chains, grains, cutter; mixer: each strip's level and mute; looper: its switches and the arc). "
                "asOf: the second each was written at (the set's first lines hold how it began). changedSince: "
                "changes after that, up to at, which those do not hold yet. set_drum_pattern, set_synth, set_chain, set_grains and "
                "set_cutter can bring it back, and the save tools keep it.",
            \id, this.setIdOf(found[\path]), \at, at
        ] ++ order.select { |k| merged.includesKey(k) }.collect { |k| [k, merged[k]] }.flatten(1) ++ [
            \asOf, this.obj(order.select { |k| when.includesKey(k) }.collect { |k| [k, when[k]] }.flatten(1)),
            \changedSince, since.collect { |e| this.eventOf(e, h[\date], false) }
        ]))
    }

    // The pitch heard at a hit at `t` (seconds from the press): the median of
    // the pitch readings in the 100 ms after it, as a MIDI note, or nil.
    *pitchAt { |pitches, t|
        var hz = (pitches ? []).select { |p| (p[0] >= t) and: { p[0] <= (t + 0.1) }
            and: { (p[2] ? 0) > 0 } and: { p[1].notNil } and: { p[1] > 30 } and: { p[1] < 2000 } }
            .collect { |p| p[1] }.sort;
        ^if(hz.isEmpty) { nil } { hz[hz.size div: 2].cpsmidi.round.asInteger }
    }

    // "E2" for MIDI 40, nil for nil.
    *noteName { |midi| ^midi !? { |m| MegaSANoteSeq.rootNames[m % 12] ++ ((m div: 12) - 1) } }

    // Both step patterns, which is in force, the kits (with how far each was
    // levelled, in dB) and their pads, and whether the arc thins the lanes
    // (arcLanes) and how many may play now (lanesAllowed, lane 4 first).
    *drumsOf { |d|
        var pads = { |slot|
            var o = MegaJsonObject.new;
            d.pads(slot).asArray.sort.do { |n| o.add(n.asString, d.padName(slot, n)) };
            o
        };
        ^this.obj([
            \on, d.on, \playing, d.playing, \breakActive, d.breakActive,
            \arcLanes, d.arcLanes, \lanesAllowed, d.lanesAllowed,
            \stepsKit, d.kit(\steps) !? { |k| k.asString },
            \onsetKit, d.kit(\onset) !? { |k| k.asString },
            \kitLevels, this.obj([\steps, d.kitLevel(\steps), \onset, d.kitLevel(\onset)]),
            \kits, d.kitsWithAudio.collect(_.asString),
            \pads, this.obj([\steps, pads.(\steps), \onset, pads.(\onset)]),
            \repeats, d.repeats, \reverbMix, d.reverbMix, \offsetMs, d.offsetMs,
            \patterns, this.obj([\main, d.patterns[\main], \break, d.patterns[\break]])
        ])
    }

    // The note sequencer's pattern and what plays it.
    *synthOf { |sa|
        var d = sa.drums, w = sa.wave;
        ^this.obj([
            \notesOn, d !? { |x| x.notesOn },
            \notes, d !? { |x| x.notes },
            \loopKey, d !? { |x| x.loopKey } !? { |k| this.loopKeyOf(k) },
            \instrument, sa.instrumentKey !? { |k| k.asString } ? "wave",
            \wave, w !? { |x| x.settings },
            \waveTable, w !? { |x| x.tableName }
        ])
    }

    // The loop's key as heard (LoopKey.keyOf), for the AI.
    *loopKeyOf { |k|
        ^this.obj([\words, LoopKey.words(k), \root, k[\root], \pcs, k[\pcs], \name, k[\name], \scale, k[\scale],
            \inside, k[\inside].round(0.01), \unsure, k[\core] == true, \cents, k[\cents],
            \sections, k[\sections] !? { |ss| ss.collect { |sc| this.obj([\fromBar, sc[\from] + 1, \toBar, sc[\to],
                \words, LoopKey.words(sc[\key]), \root, sc[\key][\root], \pcs, sc[\key][\pcs]]) } }])
    }

    // ---- describe --------------------------------------------------------------

    *topics { ^#["drums", "synth", "effects", "grains", "cutter"] }

    // What every setting of `topic` means, or nil for a topic there is not.
    // With no topic: the list of them. `src` is the source's Event, for the
    // Grains view's rows and the running Looper's cutter tables.
    *describe { |topic, src|
        ^case
        { topic.isNil } { this.obj([\topics, this.topics]) }
        { topic == "drums" } { this.describeDrums(src !? { |s| s[\sa] } !? { |m| m.drums }) }
        { topic == "synth" } { this.describeSynth }
        { topic == "effects" } { this.describeEffects }
        { topic == "grains" } { this.describeGrains(src !? { |s| s[\grainParams] }) }
        { topic == "cutter" } { this.describeCutter(src !? { |s| s[\looper] }) }
        { nil }
    }

    // A settings row as JSON has it: its range from the ControlSpec, choices
    // as [value, label], `displayScale` when the window shows it multiplied
    // (a 0..0.25 shown as 0..25 %). A switch (true or false) has no range.
    *rowOf { |row|
        var spec = if(row[\bool] == true) { nil } { row[\spec] };
        ^this.obj([
            \name, row[\name], \label, row[\label],
            \min, spec !? { |s| s.minval }, \max, spec !? { |s| s.maxval },
            \step, spec !? { |s| s.step }, \default, spec !? { |s| s.default },
            \warp, spec !? { |s| s.warp.asSpecifier.asString },
            \units, row[\units] !? { |u| u.stripWhiteSpace },
            \displayScale, row[\scale],
            \choices, row[\choices],
            \switch, row[\bool] == true,
            \bipolar, row[\centered] == true,
            \tip, row[\tip] !? { |t| t.replace("\n", " ") }
        ])
    }

    // `drums` the running ones, for how their lanes meet a bar line
    // (MegaSADrums.retrigAt: \barLine restarts them on every one, the
    // default; \live lets them run on).
    *describeDrums { |drums|
        var retrig = (drums !? { |d| d.retrigAt }) ? \barLine;
        ^this.obj([
            \about, "The drums are a step sequencer of four lanes, each playing one drum pad (note) "
                "or its alternative pad (altNote). There are two patterns: main, and break (in force "
                "while a break is open). A step is a 16th at clockSpeed 3. A pattern holds, per lane, "
                "five pages of 16 step values each 0..6: chance (the step plays with probability "
                "value/6: 0 never, 6 always), velo (an index into velocities), alt (the probability, "
                "/6, that the step plays altNote instead of note), roll (that many extra hits within "
                "the step at rollRate), slide (stored, not heard). Each page of each lane has its own "
                "length (lengths[page][lane], 2..16): it wraps on its own, so lanes of different "
                "lengths drift against each other; lock[lane] plays globalLength[lane] on every page "
                "instead. "
                ++ (if(retrig == \barLine) {
                    "The lanes restart at every bar line of the loop's reading (uneven bars too: Retrig "
                    "is on, as it is by default), so a lane of 7 steps fits a bar of 7/16 and a lane of 14 "
                    "a bar of 7/8. "
                } {
                    "Retrig is off: the lanes run on across bar lines, each at its own length, and meet "
                    "the bar only where their lengths divide it. "
                })
                ++ "mute[lane] silences a lane, delay[lane] moves it later in ms. Shuffle: shuffle[0..7] "
                "per step of a shuffleLength cycle, scaled by globalShuffle. Lane 0 is the hats in "
                "the shipped pattern. The pads a kit has are in the context's drums.pads.steps. "
                "The steps play only while the drums' switch is on (the context's drums.on; "
                "set_drum_pattern's or load_drum_preset's on sets it): the player's New loop setting "
                "may switch them off as a new loop is recorded, so that they wait for a cue; asked to "
                "start, play or bring in drums, you are that cue: switch them on.",
            \velocities, MegaSASteps.velocities,
            \pages, MegaSASteps.subs,
            \stepValues, this.obj([\min, 0, \max, 6]),
            \stepsPerPage, 16,
            \clockSpeeds, MegaSASteps.clockSpeedLabels.collect { |l, i| [i, l] },
            \rollRates, MegaSASteps.rollRateLabels.collect { |l, i| [i, l] },
            \settings, MegaSASteps.paramSpecs.collect { |r| this.rowOf(r) },
            \laneSettings, MegaSASteps.laneParamSpecs.collect { |r| this.rowOf(r) }
        ])
    }

    *describeSynth {
        var specs = MegaSANoteSeq.laneSpecs;
        ^this.obj([
            \about, "The note sequencer plays one note per step (stepCount 8 or 16, steps[i] on or "
                "off) on the synth: the built-in Wave synth, or an instrument plugin. Seven lanes "
                "hold 16 values each, one per step: pitch (semitones), octave, velocity (0 is "
                "silent), length (% of the step), shift (late, % of the step), ratchet (the step "
                "plays ratchet + 1 times), condition (0 or 1 always; +k once every k passes of the "
                "lane; -k all but that one; -1 never). A lane follows the sequence unless own is "
                "true: then it steps on its own between first and last in its own direction, so "
                "lanes drift. The note: 60 + root + pitch, moved down to the nearest note of the "
                "scale when scaleOn, plus 12 * (the octave lane + the pattern's octave); root 0 is "
                "C. The sequence plays steps first..last of stepCount in its direction. division "
                "indexes divisions (1/1 .. 1/64), with triplet or dotted; swing 0..1 delays every "
                "second step (1 puts it at three quarters of the pair). restart: bar (from every "
                "bar line of the loop's reading, uneven bars too), loop or off. on (the context's "
                "synth.notesOn) is whether the sequencer plays at all. fromLoop (true unless "
                "turned off): while the loop has a key heard from the guitar (the context's "
                "synth.loopKey: its root, its notes pcs, a scale's name or none, unsure when only "
                "root, third and fifth are safe, the guitar's tuning in cents, which the Wave synth "
                "plays at), root 0 is that key's root and scaleOn snaps to its notes; the pattern's "
                "own root and scale wait. Giving root or scale turns fromLoop off, starting from "
                "the loop's key (a scale given plays from the loop's root). A loop whose key changes "
                "has sections (synth.loopKey.sections: bars fromBar..toBar in a key of their own); "
                "with loopChanges (true unless turned off) each bar plays in its section's key.",
            \lanes, MegaSANoteSeq.laneNames.collect { |n|
                this.obj([\name, n, \min, specs[n][0], \max, specs[n][1], \default, specs[n][2]]) },
            \settings, MegaSANoteSeq.settingNames,
            \laneSettings, MegaSANoteSeq.laneSettingNames,
            \directions, MegaSANoteSeq.directions,
            \divisions, MegaSANoteSeq.divisionNames.collect { |l, i| [i, l] },
            \restarts, MegaSANoteSeq.restarts,
            \roots, MegaSANoteSeq.rootNames.collect { |l, i| [i, l] },
            \scales, MegaSANoteSeq.scales.collect { |s, i| [i, s[0], s[1]] },
            \wave, MegaSAWave.params.collect { |r| this.rowOf(r) }
        ])
    }

    // Every built-in effect: its key, the chain it is made for, what it does,
    // and its settings.
    *describeEffects {
        ^this.obj([
            \about, "Effects sit in chains as devices, in order: guitar (the instrument input, whatever is plugged in, before "
                "the looper records it), loop (what the loop plays back), drums, bass (instrument 2: a second "
                "instrument on an input of its own, whatever it is) and synth (each after its source). A "
                "device has an id, a type (one of these keys), a name, an on switch and settings by name. "
                "Any type may go in any chain; track says what it was made for (any: none in "
                "particular). A type in no chain to begin with gets its key as "
                "its first device's id (eq); a further device of a type gets the next id (delay2). Plugins (VST, e.g. "
                "an amp) are devices too: they may be moved and switched, their own settings are in "
                "their window, and only the player puts them in or takes them out.",
            \effects, MegaSAFx.types.collect { |t|
                this.obj([\key, t[\key], \track, t[\track], \about, t[\blurb],
                    \settings, MegaSAFx.paramsOf(t[\key]).collect { |r| this.rowOf(r) }])
            }
        ])
    }

    // The granular layer's settings: the ranges the Looper holds them to,
    // and from the Grains view's rows (`rows`, ~granularParams, when the
    // window has them) the label, the range its slider covers and the tip.
    *describeGrains { |rows|
        ^this.obj([
            \about, "The grains are a granular layer (SuperCollider's Warp1) reading the recorded loop, "
                "played over it. It needs a recorded loop to switch on. morph is the meta-control: 0 a "
                "frozen drone (long overlapped grains, a still read point), 1 a pulsed scan (a grain per "
                "beat of the reading, moving through the loop in time, so its rhythm is what was played); "
                "size, density and scan bend what morph asks for (size and density multiply it, 1 leaves "
                "it), position is where the grains read (0..1 of the loop; at the drone end the freeze "
                "point), pitch transposes without changing the read speed, detune and spray randomise "
                "each grain. amp is the level at full intensity: the arc pedal (the context's intensity, "
                "0..1) scales it, and the Dissolve takes it out last, turning the grains to dust on the way (shorter, fewer, "
                "on the Clock still on the beats; nothing stored changes). window is the grain's shape. "
                "Density is the CPU's bill: the result is held to 16 overlaps. followChords (false by "
                "default, the grains as they always were): true transposes the grains by the interval from "
                "the chord where they read to the chord the loop plays now (the take's chords, the nearer way "
                "round, -6..+5 semitones), so a drone frozen in one chord follows the changes; at morph 1 "
                "they read where the loop is and nothing moves; a take of one chord moves nothing. engine: Cloud (the "
                "default, Warp1 as above) or Clock, grains started on a clock of their own: division grains per "
                "beat of the reading (the count's beat, an eighth in 7/8), on the grid from the downbeat; or "
                "groups true, one grain per beat group (7/8 as 2+2+3, uneven bars bar by bar) as long as its "
                "group; scatter 0 the grid exactly, 1 a cloud at the same mean rate; length a grain's length as "
                "a share of its pulse (under 1 gaps, over 1 overlap). The Clock reads where the loop plays "
                "plus position (reads: Where it plays); with reads Repeat every grain reads the note at the "
                "head of its beat group instead (on the grid the group's note struck again through it; in the "
                "pulsars a tone on the root in that note's colour); with reads Shuffle each pulse of the per-beat "
                "grid (or each group) plays a note of the take drawn at random, the same every pass, a new order "
                "each time Shuffle is chosen. accent (0..1) makes the head of each beat group the loudest, the "
                "grains after it quieter through it. The Clock plays as loud as Cloud at the same amp, whatever "
                "its window and length. Morph, size, density, size rand and scan are Cloud's only. Switching engine "
                "while the grains play changes over at once. The Clock's pulsars: pulsar 0 the grid as set; up "
                "to 0.5 the grid doubles, on the loop's beats, until it pulses 16 times a second or more; on to "
                "1 it glides into a tone on the root of the chord the loop plays now (a take of no chords: its "
                "key's) in octave (1..4, MIDI octaves: 2 is C2, 65 Hz). mask (0..0.95) keeps only the pulses in "
                "the front of each beat group, so 7/8 stays 2+2+3 in the buzz. The players run pulsar up or "
                "down over some loops with a footswitch (the ramp); a change here moves it at once.",
            \settings, LooperGrains.presetFields.collect { |f|
                var row = (rows ? []).detect { |r| r[\key] == f[1] }, spec = row !? { |r| r[\spec] };
                this.obj([\name, f[0], \label, row !? { |r| r[\label] }, \min, f[2], \max, f[3], \default, f[4],
                    \windowMin, spec !? { |x| x.minval }, \windowMax, spec !? { |x| x.maxval },
                    \units, row !? { |r| r[\unit] !? { |u| u.stripWhiteSpace } },
                    \tip, row !? { |r| r[\tip] !? { |t| t.replace("\n", " ") } }])
            },
            \windows, LooperGrains.envNames.collect { |n, i| this.obj([\name, n, \about, LooperGrains.envHints[i]]) },
            \engines, LooperGrains.engineNames.collect { |n, i| this.obj([\name, n, \about, LooperGrains.engineHints[i]]) }
        ])
    }

    // The cutter's procedures, cut synths, effects and modes, from the
    // running Looper's tables (a fresh one's when there is none: they are the
    // same in every Looper).
    *describeCutter { |looper|
        looper = looper ?? { Looper.newCopyArgs.initBBCut };
        ^this.obj([
            \about, "The cutter (Nick Collins's BBCut) re-splices the loop in tempo. Switched on, it takes a "
                "snapshot of the loop (overdubs after it are not in it until it is switched off and on) and "
                "comes in at the loop's next downbeat; it needs an analysed take. It has one to four voices, "
                "each its own cutter over the same snapshot: a procedure (how it cuts) with its parameters, a "
                "cut synth, effects on its cuts, a ratio (its clock against the loop's beat: voices at "
                "different ratios stay locked to the same downbeat, so 1.5 against 1 is three cuts against "
                "two; the window offers 1, 3/2, 2/3, 4/3, 3/4, 1/2, 2; 0.01..8 is taken), amp (0..1) and pan "
                "(-1..1); enabled false silences a voice. Lengths in beats count the reading's pulses (a 7/8 "
                "loop is 7 beats); phrase lengths round to whole loop passes. A procedure's pedal parameter is "
                "how much it chops at full intensity: the arc pedal (the context's intensity, 0..1) scales it "
                "from the parameter's minimum up, so heel barely chops and toe is what is set. A parameter "
                "that is not live rebuilds the voice at the next beat. A procedure changed starts from its "
                "defaults. mode: how the cutter sits against the dry loop.",
            \modes, [["mix", "the dry loop with the repeats on top"],
                ["insert", "the dry loop ducks only while a repeat plays (the default)"],
                ["gate", "the dry loop muted: the cutter alone"]],
            \procedures, looper.bbcutProcOrder.collect { |k|
                var spec = looper.bbcutProcSpecs[k];
                this.obj([\key, k, \name, spec[\name], \about, spec[\desc], \pedal, spec[\intensityKey],
                    \params, spec[\params].collect { |e|
                        this.obj([\name, e[\key], \label, e[\label], \min, e[\lo], \max, e[\hi], \default, e[\default],
                            \whole, e[\int] == true, \live, (spec[\live] ? []).includes(e[\key]), \tip, e[\hint]])
                    }])
            },
            \synths, [["cutbuf1", "one PlayBuf per cut: the cheapest, no envelope, it may click"],
                ["cutbuf2", "a fresh enveloped grain per cut (the default)"],
                ["cutbuf3", "event-aware playback: keeps the original pitch at any tempo"]],
            \effects, looper.bbcutFxOrder.collect { |k|
                this.obj([\key, k, \name, looper.bbcutFxSpecs[k][\name], \about, looper.bbcutFxSpecs[k][\desc]]) }
        ])
    }
}
