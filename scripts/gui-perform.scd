// megalooper — the Perform view: what you touch while the loop is running.
//
// Loaded by boot.scd; defines only, runs nothing. Entry point:
//   ~buildPerformPane — builds a fresh Perform pane against the EXISTING
//                       ~looper and swaps it into the shell's holder. Safe to
//                       re-run; it never touches the model, so the recorded
//                       loop survives. Follow with ~wireLooperController.().
//
// The rule for what belongs here: if you would reach for it with an instrument
// in your hands, it is on this view or in the status band above it. Everything
// set up once and then left alone is on Setup; everything dialled in while
// stopped is on Sound, FX or Drums.
//
// Left, a column per LAYER — Loop, Cutter, Grains and, on Megalooper SA,
// Effects, Drums and the Synth — each under a bar in its colour, with its switch, the two
// values worth grabbing, and a line saying what it is doing. A layer that is
// off loses its colour (the switch goes dark and dashed, the bar and the
// values fade), so a glance across the five says what is sounding. A name
// opens the view where the rest of that layer is. The Drums column also says
// what a new loop does to them (New loop: Play or Off). The onset notes' switch and
// Chance are under the Drums on SA, and a column of their own elsewhere; the
// overdub meter's switch is in the band's take line (gui-status.scd).
//
// Right, the ACTIONS, each a tile with the key and the footswitch that fire
// it, and a second line saying what it will do now; a tile is lit only while
// what it started is live (Trigger while recording or overdubbing, Break with
// the hatch while the hole is open, Next reading while one is landing, Rec
// next loop while it waits or records, Dissolve while the ending runs). Under
// them two bars, each under a caption saying what it is: the ARC, the
// expression pedal's, and the ONSET THRESHOLD, with the last onset's
// strength beside its caption. They were "MACROS · DRAG" with Looper, Arc and
// Onset rows until 2026-11-06, which read as a riddle on stage; the LOOPER
// LEVEL under the Arc went on 2026-11-07, and the threshold took its place.
//
// Every tile and bar writes to the model only, and is painted back from its
// notifications (gui-wiring.scd), so a refused action leaves it dark and a
// footswitch press lights it as a click does.
//
// This pane reads ~returnChannel, which ~applyRoutingProfile sets, so it cannot
// be built before the routing profile is resolved.
(
// ---- Small builders -------------------------------------------------------------------
// The words for a control's footswitch: its key (~controlKeys), and the first
// binding the MIDI map has for it ("R · PC 4"). Kept as the map changes
// (~midiWatch).
~performSw = { |id|
    var key = ~controlKeyFor !? { |f| f.(id) };
    var w = ~midiWords.(id);
    var first = w !? { |s| s.split($,).first.stripWhiteSpace };
    (key ? "") ++ (if(key.notNil and: { first.notNil }) { " · " } { "" }) ++ (first ? "")
};

// A value row: the label left in \mute, the value right in mono, the bar under.
~performParam = { |label, valueView, bar|
    VLayout(
        HLayout(~guiLabel.(label, 14), nil, valueView).margins_(0).spacing_(6),
        bar
    ).spacing_(5).margins_(0)
};
~performValue = { |str|
    var t = ~guiMonoText.(str ? "—", 14, ~gt[\ink]).align_(\right);
    t.setProperty(\wordWrap, false);
    t
};

// A read-only bar: what a layer is doing, in its colour, not to be dragged.
~performReadBar = { |key| ~guiBar.(key, 14).acceptsMouse_(false) };

// One layer's column. `p` holds the parts: key (its colour), name, sw (a
// function painting its footswitch words), view (the view its name opens, or
// nil), toggle (the switch tile), rows (value rows), extra (more under them)
// and note (false: no line at the foot, and no rule over it; the Effects
// column's rows say everything, and it needs the room).
~performColumn = { |p|
    var band = View().background_(~gt[p[\key]]).fixedHeight_(8);
    var name = LooperTile().states_([[p[\name], ~gt[\ink], nil]]).cycles_(false).align_(\left)
        .font_(~guiSans.(22, true)).pad_(0).fixedHeight_(30)
        .toolTip_(p[\view] !? { |v| "Open " ++ ~guiViewLabels[v] ++ " · key " ++ ~guiViewNumbers[v] } ? "")
        .action_({ p[\view] !? { |v| ~guiSelectView.(v); p[\page] !? { |pg| ~guiSetupShow !? { |f| f.(pg) } } } });
    var sw = ~guiMonoText.("", 11, ~gt[\mute]).align_(\right);
    var note = if(p[\note] != false) { ~guiText.("", 13, ~gt[\mute]) };
    // One line, however narrow the column (six on SA): it keeps to its corner.
    sw.setProperty(\wordWrap, false);
    p[\sw] !? { |f| ~midiWatch.(sw, { |t| t.string_(f.value) }) };
    ~performColumns[p[\key]] = (band: band, note: note);
    View().background_(~gt[\panel]).layout_(VLayout(*([
        band,
        View().layout_(HLayout([name, stretch: 1], sw).margins_([16, 12, 16, 0]).spacing_(6)),
        View().layout_(VLayout(p[\toggle]).margins_([16, 12, 16, 12])),
        View().layout_(VLayout(*(p[\rows] ++ (p[\extra] ? []) ++ [nil])).margins_([16, 0, 16, 12]).spacing_(14))
    ] ++ (note !? { |n| [
        ~guiRule.(),
        View().minHeight_(58).layout_(VLayout(n, nil).margins_([16, 10, 16, 12]))
    ] } ? []))).margins_(0).spacing_(0))
};

// A layer's colour, full or faded with its switch.
~performPaintBand = { |key, on|
    ~performColumns[key] !? { |c|
        if(c[\band].isClosed.not and: { c[\on] != on }) {
            c[\on] = on;
            c[\band].background_(if(on) { ~gt[key] } { ~gt[key].copy.alpha_(0.3) });
        };
    };
};
~performNote = { |key, str|
    ~performColumns[key] !? { |c| c[\note] !? { |n| if(n.isClosed.not) { n.string_(str ? "") } } };
};

// ---- Chips: what a layer has, readable from a stage -----------------------------------
// A column of chips, one per thing a layer has: the Effects column's effects
// that are on, the Cutter's voices, the Grains' shape. Lit, a chip is filled
// in its layer's colour with the words a lit tile has (\onacc), so what
// sounds looks like everything else that sounds; unlit (the layer or the
// voice off), it is outlined in that colour, its words still in \ink. With
// nothing to show, one dashed slot, as a switch that is off has. Read from
// across a stage: 14 px and bold, smaller only for words that would not
// fit, and cut short with "…" only below 11 px.
//
// They replaced grey lines at the columns' feet (2026-11-06): the effects'
// bars and names first, then the Cutter's voices and the Grains' shape.
~performChipH = 22;
~performChipGap = 3;
~performChipNames = IdentityDictionary.new;   // key -> the chips' words
~performChipLit = IdentityDictionary.new;     // key -> true, false, or one per chip
~performChipHeights = IdentityDictionary.new; // key -> the height last set
~performChipsHeight = { |n| (n * ~performChipH) + ((n - 1).max(0) * ~performChipGap) };

// The font and the words a chip draws in `room` px. Cut short from the
// whole words each time, never from a cut one: a String is bytes, and "…"
// is three of them, so trimming the last cut grew it (2026-11-06, a hang).
// Never inside a character: a cut lands before a byte that starts one (in
// UTF-8 a continuation byte is 10xxxxxx: "·" and "…" have them).
~performChipFit = { |word, room|
    var size = 14, font = ~guiSans.(size, true), text = word, n = word.size;
    while { (text.bounds(font).width > room) and: { size > 11 } } {
        size = size - 1;
        font = ~guiSans.(size, true);
    };
    while { (text.bounds(font).width > room) and: { n > 1 } } {
        n = n - 1;
        while { (n > 1) and: { word[n].ascii.bitAnd(16rC0) == 16r80 } } { n = n - 1 };
        text = word.keep(n) ++ "…";
    };
    [font, text]
};

// The chips of `key`, in the colour of the layer `colour` (a ~gt key).
~performChips = { |key, colour, tip|
    ~performChipNames[key] = [];
    ~performChipLit[key] = true;
    ~performChipHeights[key] = ~performChipH;
    UserView().fixedHeight_(~performChipH).toolTip_(tip).drawFunc_({ |u|
        var words = ~performChipNames[key] ? [], lit = ~performChipLit[key];
        var w = u.bounds.width, h = ~performChipH, room = w - 16;
        if(words.isEmpty) {
            Pen.push;
            Pen.strokeColor = ~gt[\line];
            Pen.width = 1;
            Pen.lineDash_(FloatArray[4, 3]);
            Pen.addRect(Rect(0.5, 0.5, w - 1, h - 1));
            Pen.stroke;
            Pen.pop;
            Pen.stringInRect("—", Rect(8, 0, room, h), ~guiSans.(13), ~gt[\mute], QAlignment(\left));
        } {
            words.do { |word, i|
                var top = i * (h + ~performChipGap);
                var on = if(lit.isKindOf(SequenceableCollection)) { lit[i] != false } { lit != false };
                var fit = ~performChipFit.(word.asString, room);
                if(on) {
                    Pen.fillColor = ~gt[colour];
                    Pen.addRect(Rect(0, top, w, h));
                    Pen.fill;
                } {
                    Pen.strokeColor = ~gt[colour];
                    Pen.width = 1.5;
                    Pen.addRect(Rect(0.75, top + 0.75, w - 1.5, h - 1.5));
                    Pen.stroke;
                };
                Pen.stringInRect(fit[1], Rect(8, top, room, h), fit[0], if(on) { ~gt[\onacc] } { ~gt[\ink] },
                    QAlignment(\left));
            };
        };
    })
};
// Show `words` on the chips of `key` (made by ~performChips as `view`), lit
// as `lit` says: one slot for none, as tall as the words need. The height is
// set only when it moves: a new height lays the column out again.
~performSetChips = { |key, view, words, lit = true|
    var height = ~performChipsHeight.(words.size.max(1));
    ~performChipNames[key] = words;
    ~performChipLit[key] = lit;
    if(view.notNil and: { view.isClosed.not }) {
        if(~performChipHeights[key] != height) {
            ~performChipHeights[key] = height;
            view.fixedHeight_(height);
        };
        view.refresh;
    };
};

// The Effects column must not grow past the Loop column, which sets
// Perform's height, so all the chains together show at most
// ~performFxChipsMax chips; a chain with more than its share ends on "+N",
// the ones not shown.
~performFxChipsMax = 5;

// How many chips each chain gets: its count of effects on, one for a chain
// with none (its dashed slot), the biggest share given up first while there
// are more than `max`, and of equal shares the later chain's (the
// instrument's chips go last). Pure, for the check.
~performFxSlots = { |counts, max|
    var slots = counts.collect { |c| c.max(1) };
    var i;
    while { (slots.sum > max) and: { slots.any { |n| n > 1 } } } {
        i = slots.size - 1 - slots.reverse.maxIndex;
        slots[i] = slots[i] - 1;
    };
    slots
};
// What `n` chips say for these names: all of them while they fit, else the
// first n and, on the last, how many more are on and not shown ("Drive +2").
~performFxChipWords = { |names, n|
    if(names.size <= n) { names } {
        names.keep(n - 1) ++ [names[n - 1] ++ " +" ++ (names.size - n)]
    }
};

// The Cutter's voices as chips: what each plays, and its effects ("Break/Repeat
// · Bit + Comb"); lit while the cutter runs and the voice is on. Pure.
~performCutChipWords = { |voices, specs, fxNames|
    voices.collect { |v|
        var name = (specs[v[\proc]] !? { |sp| sp[\name] }) ? v[\proc].asString;
        var fx = (v[\fx] ? []).collect { |k| (fxNames[k] !? { |e| e[\name] }) ? k.asString };
        name ++ if(fx.isEmpty) { "" } { " · " ++ fx.join(" + ") }
    }
};
// The Grains' shape as chips: which way morph leans, the pitch, the window,
// and the chords when they are followed. Pure.
// The first says the engine: Cloud's way between drone and pulse, or the
// Clock's (docs/dev/microsound.md): on the groups, or how many a beat.
// What the Clock reads folds into its chip ("Repeat: groups", "Shuffle: 2 a
// beat"), not a chip of its own: the column has no height to spare.
~performGrainChipWords = { |morph, pitch, env, follow, engine = 0, groups = false, division = 1, pulsar = 0, reads = 0|
    var st = pitch.round(1).asInteger;
    var perBeat = if(division >= 1) { division.round(1).asInteger.asString } { "1/" ++ (1 / division).round(1).asInteger };
    var clock = ["Clock: ", "Repeat: ", "Shuffle: "][reads] ? "Clock: ";
    [
        case
            { engine == 1 and: { pulsar > 0 } } { "Pulsars " ++ (pulsar * 100).round.asInteger ++ " %"
                ++ ([nil, ", repeat", ", shuffle"][reads] ? "") }
            { engine == 1 and: { groups == true } } { clock ++ "groups" }
            { engine == 1 } { clock ++ perBeat ++ " a beat" }
            { morph < 0.5 } { "Toward drone" }
            { "Toward pulse" },
        "Pitch " ++ (if(st > 0) { "+" } { "" }) ++ st ++ " st",
        ((LooperGrains.envNames[env] ? "").replace(" (built in)", "")) ++ " window"
    ] ++ if(follow == true) { ["Follows chords"] } { [] }
};

// An action tile: the label, its footswitch words top right, the line under it.
// It presses its control (~controlDo), as its key and its footswitch do.
~performAction = { |key, label, id, tip|
    var tile = ~midiTip.(LooperTile().states_([[label, ~gt[\ink], ~gt[\panel]]]).cycles_(false)
        .border_(~gt[\line]).borderWidth_(2).align_(\left).font_(~guiSans.(17, true))
        // Both columns of tiles the same width: a long label is drawn smaller.
        .fixedHeight_(56).minWidth_(120).action_({ ~controlDo.(id, \press, nil, \gui) }), id, tip);
    ~midiWatch.(tile, { |t| t.sw_(~performSw.(id)) });
    ~performActions[key] = tile;
    tile
};
// Paint an action tile: idle, or lit (fill, ink, border), with its line.
~performPaintAction = { |key, sub, look|
    ~performActions[key] !? { |t|
        if(t.isClosed.not) {
            t.states_([[t.string, look !? { |x| x[\ink] } ?? { ~gt[\ink] }, look !? { |x| x[\fill] } ?? { ~gt[\panel] }]]);
            t.border_(look !? { |x| x[\border] } ?? { ~gt[\line] });
            t.hatch_(look !? { |x| x[\hatch] == true } ? false);
            t.sub_(sub);
        };
    };
};

// A Wave synth setting as a bar to drag (0..1 along its knob's spec), held
// while the hand is on it so the four-a-second repaint leaves it be.
~performSynthBar = { |name, tip|
    var id = ("sa.synth." ++ name).asSymbol;
    ~mapTag.(~guiBar.(\synth)
        .action_({ |sl| ~controlDo.(id, \position, sl.value, \gui); ~performPaintSynth.() })
        .mouseDownAction_({ |sl| ~performSynthHeld = name; nil })
        .mouseUpAction_({ |sl| ~performSynthHeld = nil; ~performPaintSynth.(); nil }),
        id, tip)
};

// A bar under a caption of its own, the caption saying what it is and what
// plays it ("ACTIONS · FOOTSWITCH" above it reads the same way); the value
// right of the bar.
// `caption` is its words or a view of them; `aside`, a view at the caption
// line's right (the threshold's last strength).
~performMacro = { |caption, bar, value, aside|
    var words = if(caption.isString) { ~guiCaption.(caption) } { caption };
    VLayout(
        if(aside.isNil) { words } { HLayout(words, nil, aside).spacing_(8).margins_(0) },
        HLayout([bar, stretch: 1], value.fixedWidth_(52)).spacing_(10).margins_(0)
    ).spacing_(6).margins_(0)
};

// What the last onset's strength reads, "LAST STRENGTH 0.42", "—" before any
// (gui-analysis.scd keeps it, ~analysisLastStrength, and paints this label
// with its readout).
~performStrengthWords = {
    var st = ~analysisLastStrength;
    "LAST STRENGTH " ++ (if(st.isNumber and: { (~analysisOnsetCount ? 0) > 0 }) { st.round(0.01).asString } { "—" })
};
// Paint it, when it reads anything new (the readout's timer, gui-analysis.scd).
~performPaintStrength = {
    ~performStrengthLabel !? { |t|
        if(t.isClosed.not and: { t.string != ~performStrengthWords.() }) { t.string_(~performStrengthWords.()) } };
};

// ---- The pane ----------------------------------------------------------------------------
~buildPerformPane = {
    var pane = View().background_(~gt[\bg]);
    var l = ~looper;
    var sa = ~rp.notNil and: { ~rp[\sa] == true } and: { ~megaSA.notNil };
    var columns, loopCol, cutCol, grainCol, fxCol, drumCol, synthCol, right, steppers;
    var stepper, levels, newLoopTip, row, colScroll, cue;
    ~performColumns = IdentityDictionary.new;
    ~performActions = IdentityDictionary.new;

    // ---- Loop ----------------------------------------------------------------------------
    ~performLoopToggle = ~midiTip.(LooperTile().cycles_(false).font_(~guiMono.(16, true)).fixedHeight_(46)
        // The fourth: no loop, and reverse left on (Clear keeps it), so the
        // next take plays backwards. Shown, or a stray click arms it unseen.
        // The last two: the other direction armed for the next loop, as
        // half-time's armed is painted.
        .states_([["EMPTY", ~gt[\mute], nil], ["FORWARD", Color.white, ~gt[\loop]], ["REVERSE", Color.white, ~gt[\loop]],
            ["EMPTY · REVERSE", ~gt[\loop], nil], ["REVERSE NEXT", ~gt[\onacc], ~gt[\armed]],
            ["FORWARD NEXT", ~gt[\onacc], ~gt[\armed]]])
        .action_({ ~controlDo.('looper.reverse', \press, nil, \gui) }),
        'looper.reverse', "Play the loop backwards, or forwards again, from the next loop, as half-time lands; "
            "again before then, it is taken back. Key V.");
    ~feedbackSlider = ~mapTag.(~guiBar.(\loop)
        .value_(l !? { |lp| lp.feedback } ? 1)
        .action_({ |sl| ~controlDo.('looper.feedback', \position, sl.value, \gui) }),
        'looper.feedback');
    ~feedbackLabel = ~performValue.((l !? { |lp| lp.feedback } ? 1).round(0.01).asString);
    ~performLengthBar = ~performReadBar.(\loop);
    ~performLengthLabel = ~performValue.("—");
    // Beat Shift (roadmap item 21, 3; docs/dev/beat-shift.md): the loop's
    // audio a beat earlier (◂) or later (▸) against its bar lines, from the
    // next loop; lit while armed. On the Length line: Perform has no row to
    // spare.
    ~performShiftEarlierTile = ~midiTip.(LooperTile().cycles_(false)
        .states_([["◂", ~gt[\ink], nil], ["◂", ~gt[\onacc], ~gt[\armed]]])
        .border_(~gt[\line]).font_(~guiSans.(12, true)).fixedHeight_(20).fixedWidth_(28)
        .action_({ ~controlDo.('looper.shiftEarlier', \press, nil, \gui) }),
        'looper.shiftEarlier', "Beat shift: the loop's audio a beat earlier against its bar lines, from the next loop, "
            "the drums where they are: a take begun on a pickup gets its one where it belongs. Again, a beat more; "
            "▸ takes one back. Key Q.");
    ~performShiftLaterTile = ~midiTip.(LooperTile().cycles_(false)
        .states_([["▸", ~gt[\ink], nil], ["▸", ~gt[\onacc], ~gt[\armed]]])
        .border_(~gt[\line]).font_(~guiSans.(12, true)).fixedHeight_(20).fixedWidth_(28)
        .action_({ ~controlDo.('looper.shiftLater', \press, nil, \gui) }),
        'looper.shiftLater', "Beat shift: the loop's audio a beat later against its bar lines, from the next loop, "
            "the drums where they are. Again, a beat more; ◂ takes one back. Key W.");
    // Too small for a footswitch's words (as Gate and Drums are): the tips say the keys.
    ~performMultiplyTile = ~midiTip.(LooperTile().states_([["× 2  Multiply", ~gt[\ink], nil]]).cycles_(false)
        .border_(~gt[\line]).font_(~guiSans.(14, true)).fixedHeight_(32).minWidth_(60)
        .action_({ ~controlDo.('looper.multiply', \press, nil, \gui) }),
        'looper.multiply', "Extend the loop by a whole number of repetitions. Key M.");
    ~midiWatch.(~performMultiplyTile, { |t| t.sw_(~performSw.('looper.multiply')) });
    // Half-time (docs/dev/rc600-picks.md, 3a), painted from the model: off,
    // armed (lands on the next loop), HALF, ending (with the pass).
    ~performHalfTile = ~midiTip.(LooperTile().cycles_(false)
        // Short words: it shares its row with Notes backwards (2026-11-27).
        .states_([["½  Half", ~gt[\ink], nil], ["½  armed", ~gt[\onacc], ~gt[\armed]],
            ["½  HALF", Color.white, ~gt[\loop]], ["½  ending", ~gt[\onacc], ~gt[\armed]]])
        .border_(~gt[\line]).font_(~guiSans.(14, true)).fixedHeight_(32).minWidth_(60)
        .action_({ ~controlDo.('looper.halfTime', \press, nil, \gui) }),
        'looper.halfTime', "The loop at half speed, an octave down, the drums and the synth's notes at half tempo with it. "
            "Lands on the next loop; again, it ends with the pass. Key L.");
    ~midiWatch.(~performHalfTile, { |t| t.sw_(~performSw.('looper.halfTime')) });
    // Notes backwards (roadmap item 24, docs/dev/sampler.md), painted as
    // half-time is: off, armed, on, armed to come back; beside it, as both
    // land on the next loop.
    ~performNotesTile = ~midiTip.(LooperTile().cycles_(false)
        .states_([["←  Notes", ~gt[\ink], nil], ["←  armed", ~gt[\onacc], ~gt[\armed]],
            ["←  NOTES", Color.white, ~gt[\loop]], ["←  ending", ~gt[\onacc], ~gt[\armed]]])
        .border_(~gt[\line]).font_(~guiSans.(14, true)).fixedHeight_(32).minWidth_(60)
        .action_({ ~controlDo.('looper.notesBackwards', \press, nil, \gui) }),
        'looper.notesBackwards', "Each of the loop's notes backwards in its own place, so the loop keeps its rhythm. "
            "Lands on the next loop; again, the notes turn forwards with the next. Key O.");
    ~midiWatch.(~performNotesTile, { |t| t.sw_(~performSw.('looper.notesBackwards')) });
    // Staccato: the loop's notes shorter, from as played (0) to the shortest
    // (1); a pedal's. Its shape beside its value: Gate or Decay.
    ~staccatoSlider = ~mapTag.(~guiBar.(\loop)
        .value_(l !? { |lp| lp.noteLength } ? 0)
        .action_({ |sl| ~controlDo.('looper.noteLength', \position, sl.value, \gui) }),
        'looper.noteLength');
    ~staccatoLabel = ~performValue.((l !? { |lp| lp.noteLength } ? 0).round(0.01).asString);
    ~staccatoShapeTile = ~midiTip.(LooperTile().cycles_(false)
        .states_([["Gate", ~gt[\ink], nil], ["Decay", ~gt[\ink], nil]])
        .border_(~gt[\line]).font_(~guiSans.(12, true)).fixedHeight_(20).fixedWidth_(60)
        .action_({ ~controlDo.('looper.noteShape', \press, nil, \gui) }),
        'looper.noteShape', "How a shortened note ends: Gate holds it, then cuts it; Decay fades it from its attack.");
    // Roll (idea 7): the pedal's, a moment held and halving; beside its value
    // the Drums tile, lit while the drums roll with it.
    ~rollSlider = ~mapTag.(~guiBar.(\loop)
        .value_(l !? { |lp| lp.roll } ? 0)
        .action_({ |sl| ~controlDo.('looper.roll', \position, sl.value, \gui) }),
        'looper.roll');
    ~rollLabel = ~performValue.((l !? { |lp| lp.roll } ? 0).round(0.01).asString);
    ~rollDrumsTile = ~midiTip.(LooperTile().cycles_(false)
        .states_([["Drums", ~gt[\mute], nil], ["Drums", ~gt[\onacc], ~gt[\loop]]])
        .border_(~gt[\line]).font_(~guiSans.(12, true)).fixedHeight_(20).fixedWidth_(60)
        .action_({ ~controlDo.('looper.rollDrums', \press, nil, \gui) }),
        'looper.rollDrums', "The drums roll with the loop (lit), or play on.");
    loopCol = ~performColumn.((key: \loop, name: "Loop",
        sw: { ~performSw.('looper.reverse') },
        toggle: ~performLoopToggle,
        rows: [
            ~performParam.("Feedback", ~feedbackLabel, ~feedbackSlider),
            VLayout(
                HLayout(~guiLabel.("Length", 14), nil, ~performShiftEarlierTile, ~performShiftLaterTile,
                    ~performLengthLabel).margins_(0).spacing_(6),
                ~performLengthBar
            ).spacing_(5).margins_(0),
            VLayout(
                HLayout(~guiLabel.("Staccato", 14), nil, ~staccatoShapeTile, ~staccatoLabel).margins_(0).spacing_(6),
                ~staccatoSlider
            ).spacing_(5).margins_(0),
            VLayout(
                HLayout(~guiLabel.("Roll", 14), nil, ~rollDrumsTile, ~rollLabel).margins_(0).spacing_(6),
                ~rollSlider
            ).spacing_(5).margins_(0)
        ],
        extra: [~performMultiplyTile, HLayout(~performHalfTile, ~performNotesTile).margins_(0).spacing_(8)]));

    // ---- Cutter ------------------------------------------------------------------------
    ~bbcutButton = ~midiTip.(~guiLayerTile.(\cut)
        .action_({ ~controlDo.('looper.bbcut', \press, nil, \gui) }),
        'looper.bbcut', "Turn the breakbeat cutter on/off (key B). Refused, and left dark, with no analysed take.");
    // Mix vs the dry loop, à la Ableton Beat Repeat.
    ~bbcutModeSeg = ~guiSeg.(["Mix", "Insert", "Gate"], (height: 30, base: \panel,
        font: ~guiSans.(14),
        action: { |i| ~controlDo.('looper.bbcutMode', \set, i, \gui) }));
    ~mapTag.(~bbcutModeSeg[\view], 'looper.bbcutMode',
        "How the cutter sits against the dry loop:\n"
            "Mix: dry loop plus the cut repetitions on top.\n"
            "Insert: dry loop ducks to silence while a repetition plays.\n"
            "Gate: dry loop muted — you hear the cutter alone.");
    ~performArcBar = ~performReadBar.(\cut).inset_(3).fixedHeight_(20);
    // "now / at full arc": the words are in the tooltip, the column has no
    // room for them beside the numbers.
    ~performArcLabel = ~guiLabel.("Arc", 14);
    ~performArcValue = ~performValue.("—");
    [~performArcLabel, ~performArcValue].do { |v|
        v.toolTip_("The first voice's intensity: what the cutter uses now / its value at full arc.\n"
            "The Arc macro moves it between its low end and the value the voice keeps.") };
    // The voices, a chip each, where a grey line at the foot named them.
    ~performCutVoicesLabel = ~performValue.("—");
    ~performCutChips = ~performChips.(\cutVoices, \cut,
        "The cutter's voices and what each plays, with its effects. Filled while the cutter runs and\n"
            "the voice is on. Add and edit them on the Sound view (key 2).");
    cutCol = ~performColumn.((key: \cut, name: "Cutter", view: \sound,
        sw: { ~performSw.('looper.bbcut') },
        toggle: ~bbcutButton, note: false,
        rows: [
            VLayout(~guiText.("Mode", 14, ~gt[\mute]), ~bbcutModeSeg[\view]).spacing_(5).margins_(0),
            VLayout(HLayout(~performArcLabel, nil, ~performArcValue).margins_(0).spacing_(8), ~performArcBar)
                .spacing_(2).margins_(0),
            ~performParam.("Voices", ~performCutVoicesLabel, ~performCutChips)
        ]));

    // ---- Grains ------------------------------------------------------------------------
    ~granularPerformButton = ~midiTip.(~guiLayerTile.(\grain)
        .action_({ ~controlDo.('looper.granular', \press, nil, \gui) }),
        'looper.granular', "Turn the granular layer on/off (key G). Refused, and left dark, with no loop.");
    // Writes to the model only; the SimpleController pushes value changes
    // back to bar and label, so CC 118 stays in sync.
    ~granularSlider = ~mapTag.(~guiBar.(\grain)
        .value_(l !? { |lp| lp.granularMorph } ? 0)
        .action_({ |sl| ~controlDo.('looper.granularMorph', \position, sl.value, \gui) }),
        'looper.granularMorph', "Morph: 0 the frozen drone, 1 the pulsed scan in time with the loop.");
    ~granularLabel = ~performValue.((l !? { |lp| lp.granularMorph } ? 0).round(0.01).asString);
    ~performGrainAmp = ~mapTag.(~guiBar.(\grain)
        .value_(l !? { |lp| lp.granularAmp } ? 0.3)
        .action_({ |sl| ~controlDo.('looper.granularAmp', \position, sl.value, \gui) }),
        'looper.granularAmp', "The granular layer's level against the dry loop.");
    ~performGrainAmpLabel = ~performValue.((l !? { |lp| lp.granularAmp } ? 0.3).round(0.01).asString);
    // The shape, a chip per part, where a grey line at the foot said it.
    ~performGrainChips = ~performChips.(\grainShape, \grain,
        "Which way Morph leans, the grains' pitch, their window and, when on, the chords they follow.\n"
            "Filled while the grains play. Set them on the Sound view (key 2).");
    grainCol = ~performColumn.((key: \grain, name: "Grains", view: \sound,
        sw: { ~performSw.('looper.granular') },
        toggle: ~granularPerformButton, note: false,
        rows: [
            ~performParam.("Morph", ~granularLabel, ~granularSlider),
            ~performParam.("Level", ~performGrainAmpLabel, ~performGrainAmp),
            ~performGrainChips
        ]));

    // ---- Onset notes ----------------------------------------------------------------
    // The loop's onsets replayed as a drum part, their switch and Chance (Setup ›
    // Analysis has the rest). On SA they play the onset kit, so they sit under
    // the Drums; the other rigs give them a column of their own, below.
    ~performOnsetChance = ~mapTag.(~guiBar.(\drum)
        .value_(l !? { |lp| lp.onsetNoteChance } ? 1)
        .action_({ |sl| ~controlDo.('looper.onsetNoteChance', \position, sl.value, \gui) }),
        'looper.onsetNoteChance',
        "How likely each onset is to sound: 100 % is every hit as played. Which hits drop out\n"
            "is fixed per take, so the thinned part still repeats exactly. Re-roll on Setup ›\n"
            "Analysis draws another subset.");
    ~performOnsetChanceLabel = ~performValue.("—");
    ~performOnsetNotesTile = if(sa) {
        ~guiLayerTile.(\drum, "Onset notes", "Onset notes", 28).font_(~guiSans.(14, true))
    } { ~guiLayerTile.(\drum) };
    ~midiTip.(~performOnsetNotesTile.action_({ ~controlDo.('looper.onsetNotes', \press, nil, \gui) }),
        'looper.onsetNotes', "Play the loop's onsets as a drum part, locked to the loop: it keeps going\n"
            "when you stop playing, and repeats exactly.");
    if(sa) { ~midiWatch.(~performOnsetNotesTile, { |t| t.sw_(~performSw.('looper.onsetNotes')) }) };

    // ---- Megalooper SA: Effects and Drums ----------------------------------------------
    if(sa) {
        ~performFxTile = LooperTile().cycles_(false).font_(~guiMono.(16, true)).fixedHeight_(46)
            .states_(~guiLayerStates.(\fx, "ON", "OFF")).border_(~gt[\line]).dashed_(true)
            .toolTip_("The effects are switched on the FX view and by their footswitches. Key 3.")
            .action_({ ~guiSelectView.(\fx) });
        ~performFxGuitarChips = ~performChips.(\guitar, \fx,
            "The instrument's effects that are on, in the chain's order. Switch them on the FX view (key 3)\n"
                "or with their footswitches.");
        ~performFxGuitarLabel = ~performValue.("—");
        ~performFxLoopChips = ~performChips.(\loop, \fx,
            "The loop's effects that are on, in the chain's order. Switch them on the FX view (key 3)\n"
                "or with their footswitches.");
        ~performFxLoopLabel = ~performValue.("—");
        ~performFxDrumsChips = ~performChips.(\drums, \fx,
            "The drums' effects that are on, in the chain's order. Switch them on the FX view (key 3)\n"
                "or with their footswitches.");
        ~performFxDrumsLabel = ~performValue.("—");
        // No footswitch words in its corner: each effect has its own (FX view).
        // No line at the foot: the chips name what is on.
        fxCol = ~performColumn.((key: \fx, name: "Effects", view: \fx, sw: { "" },
            toggle: ~performFxTile, note: false,
            rows: [
                ~performParam.("Instrument", ~performFxGuitarLabel, ~performFxGuitarChips),
                ~performParam.("Loop", ~performFxLoopLabel, ~performFxLoopChips),
                ~performParam.("Drums", ~performFxDrumsLabel, ~performFxDrumsChips)
            ]));
        ~performDrumsTile = ~midiTip.(~guiLayerTile.(\drum)
            .action_({ ~controlDo.('sa.drums.on', \press, nil, \gui) }),
            'sa.drums.on', "The steps on or off, as their footswitch does.");
        ~performDrumsKit = ~performReadBar.(\drum);
        ~performDrumsKitLabel = ~performValue.("—");
        // What a new loop does to them (~saDrumsNewLoopSet, setup-sa.scd), on
        // one line: the column is as tall as the Loop's. The pattern playing
        // is on the tile above (MAIN or BREAK).
        ~performNewLoopSeg = ~guiSeg.(["Play", "Off"], (height: 26, base: \panel, font: ~guiSans.(13),
            // Its switch shows what was set: it does not move itself.
            action: { |i| ~saDrumsNewLoopSet.(i == 1); ~guiSegSet.(~performNewLoopSeg, i) }));
        ~guiSegSet.(~performNewLoopSeg, ((~drumsModel !? { |f| f.value !? { |d| d.newLoopOff } }) == true).binaryValue);
        newLoopTip = "What the drums do when you record a new loop.\n"
            "Play: they start with the loop.\n"
            "Off: they keep time but stay silent until you switch them on (the tile above,\n"
            "or their footswitch). Overdubs leave them as they are. Kept for the next start.";
        drumCol = ~performColumn.((key: \drum, name: "Drums", view: \drums,
            sw: { ~performSw.('sa.drums.on') },
            toggle: ~performDrumsTile,
            rows: [
                ~performParam.("Kit", ~performDrumsKitLabel, ~performDrumsKit),
                HLayout(
                    ~guiLabel.("New loop", 14).toolTip_(newLoopTip), nil,
                    ~performNewLoopSeg[\view].fixedWidth_(84).toolTip_(newLoopTip)
                ).margins_(0).spacing_(6)
            ],
            extra: [~performOnsetNotesTile,
                ~performParam.("Chance", ~performOnsetChanceLabel, ~performOnsetChance)]));
        // The synth (gui-synth.scd): its switch, two of the Wave synth's
        // settings to play with, a new sound. With a plugin playing instead,
        // those three are the Wave synth's and grey.
        if(~megaSA.respondsTo(\wave)) {
            ~performSynthTile = ~midiTip.(~guiLayerTile.(\synth)
                .action_({ ~controlDo.('sa.synth.on', \press, nil, \gui); ~performPaintSynth.() }),
                'sa.synth.on', "The note sequencer on or off, from the moment you hear it, as its footswitch does.");
            ~performSynthCutoff = ~performSynthBar.(\waveCutoff,
                "The Wave synth's filter: drag it while the line plays. Each note takes the cutoff\n"
                    "it starts with.");
            ~performSynthCutoffLabel = ~performValue.("—");
            ~performSynthPos = ~performSynthBar.(\waveAPos,
                "Oscillator A's place in its table: the sound's colour. Each note takes it as it starts.");
            ~performSynthPosLabel = ~performValue.("—");
            // "Random sound", as on the Synth view, in the narrowest column:
            // a size smaller than its neighbours' words, and less margin.
            ~performSynthRandom = ~midiTip.(LooperTile().states_([["Random sound", ~gt[\ink], nil]]).cycles_(false)
                .border_(~gt[\line]).font_(~guiSans.(12, true)).pad_(4).fixedHeight_(32).minWidth_(60)
                .action_({ ~controlDo.('sa.synth.random', \press, nil, \gui); ~performPaintSynth.() }),
                'sa.synth.random', "Every setting of the Wave synth at random but its level and glide.");
            synthCol = ~performColumn.((key: \synth, name: "Synth", view: \synth,
                sw: { ~performSw.('sa.synth.on') },
                toggle: ~performSynthTile,
                rows: [
                    ~performParam.("Cutoff", ~performSynthCutoffLabel, ~performSynthCutoff),
                    ~performParam.("Position", ~performSynthPosLabel, ~performSynthPos)
                ],
                extra: [~performSynthRandom]));
        } { ~performSynthTile = nil };
    } {
        ~performFxTile = nil;
        ~performDrumsTile = nil;
        ~performNewLoopSeg = nil;
        ~performSynthTile = nil;
        // In the Drums' colour: they are a drum part, and no Drums column
        // shares this rig's Perform.
        drumCol = ~performColumn.((key: \drum, name: "Onset notes", view: \setup, page: \analysis,
            sw: { ~performSw.('looper.onsetNotes') },
            toggle: ~performOnsetNotesTile,
            rows: [~performParam.("Chance", ~performOnsetChanceLabel, ~performOnsetChance)]));
    };
    columns = [loopCol, cutCol, grainCol] ++ (if(sa) { [fxCol, drumCol] ++ (synthCol !? { [synthCol] } ? []) } { [drumCol] });

    // ---- Actions ---------------------------------------------------------------------------
    ~performAction.(\trigger, "Trigger", 'looper.trigger',
        "Record / play / overdub — the one multi-purpose transport.");
    ~performAction.(\stop, "Stop", 'looper.stop', "Stop playback.");
    ~breakButton = ~performAction.(\break, "Break", 'looper.break',
        "Silence the looper from now until the downbeat the loop count below picks out.\n"
            "The loop keeps running underneath — only the output goes away — so the timing\n"
            "holds and the loop returns exactly where it would have been.");
    ~nextReadingButton = ~performAction.(\reading, "Next reading", 'looper.nextReading',
        "Move the take to the analyser's NEXT reading of it — the meter that scored second,\n"
            "then third, round to its own answer. Lands on a loop boundary where the bar line\n"
            "agrees, so nothing jumps; the audio and the onset notes never change.");
    ~dissolveButton = ~performAction.(\dissolve, "Dissolve", 'looper.dissolve',
        "Run the ending over the bar count below; press again to abort and restore.\n"
            "The cutter goes first, then the body of the loop, and the grains last.");
    ~nextLoopButton = ~performAction.(\chain, "Rec next loop", 'looper.recordNextLoop',
        if(~returnChannel.notNil) {
            "Record the next loop while this one plays. Starts and ends on a loop boundary,\n"
                "at a whole number of repetitions."
        } {
            "This rig has no return channel, so loop chaining is off."
        });
    // A rig with no return channel has nothing to chain FROM: inert and
    // labelled, rather than a tile that does nothing.
    ~nextLoopButton.enabled_(~returnChannel.notNil);
    ~performAction.(\undo, "Undo", 'looper.undo', "Drop the last overdub.");
    // Destructive, and single-click — exactly like the C key and the
    // footswitch it mirrors. A confirmation here and not there would make the
    // tile the odd one out rather than the safe one.
    ~performAction.(\clear, "Clear", 'looper.clear',
        "Throw the loop away. Single click, like the key — there is no confirmation.");

    // The counts the Break and Dissolve tiles run over.
    stepper = { |id, lo, hi, val, tip|
        ~mapTag.(NumberBox().canFocus_(false)
            .clipLo_(lo).clipHi_(hi).step_(1).scroll_step_(1).decimals_(0)
            .font_(~guiMono.(14, true)).background_(~gt[\panel]).normalColor_(~gt[\ink])
            .fixedSize_(Size(52, 28)).align_(\center)
            .value_(val)
            .action_({ |nb| ~controlDo.(id, \set, nb.value, \gui) }), id, tip)
    };
    ~breakLoopsField = stepper.('looper.breakLoops', 1, 8, l !? { |lp| lp.breakLoops } ? 1,
        "How many loop passes a break covers, counting the one you struck it in.\n"
            "So 1 — the default — comes back on the NEXT downbeat; 2 buys a full pass on top of it.");
    ~dissolveLoopsField = stepper.('looper.dissolveBars', 1, 32, l !? { |lp| lp.dissolveLoops } ? 4,
        "How many loop passes the ending takes, from the press: 4 by default.\n"
            "Passes, as a break counts them, whatever bars the analyser read.");
    steppers = HLayout(
        ~guiCaption.("BREAK LOOPS"), ~breakLoopsField, nil,
        ~guiCaption.("DISSOLVE LOOPS"), ~dissolveLoopsField
    ).margins_(0).spacing_(8);

    // ---- The arc and the onset threshold --------------------------------------------------------
    // Writes to the model only; the controller paints bar and label back.
    // The control the whole piece is shaped with.
    ~intensitySlider = ~midiTip.(~guiBar.(\ink, 16)
        .value_(l !? { |lp| lp.intensity } ? 1)
        .action_({ |sl| ~controlDo.('looper.intensity', \position, sl.value, \gui) }),
        'looper.intensity',
        "The expression pedal's control. Heel: the dry loop, with the cutter running but\n"
            "barely chopping and no grains. Toe: the cutter chopping as dialled in and the\n"
            "granular layer at its set level. It only SCALES — the stored controls keep\n"
            "meaning what they say, and the cutter's own level never moves with it.");
    ~intensityLabel = ~performValue.((l !? { |lp| lp.intensity } ? 1).round(0.01).asString);
    // The onset threshold. It was a macro here until 2026-11-05, then a
    // setting on Setup › Analysis alone, once the tap's level was followed
    // automatically (LooperSynthDefs.tapLevelGraph) and the default worked at any
    // level. On stage it was missed: a room or a pedal that makes the lamp
    // flash between notes wants a nudge there and then. So since 2026-11-07 it
    // is here, where the Looper level was, and only here (Setup › Analysis
    // shows its value and says so). Beside its caption, the strength of the
    // last onset, which the Analysis page's readout shows too; the input's
    // level and the automatic level are in the status band above.
    ~performThresholdBar = ~mapTag.(~guiBar.(\ink, 16)
        .value_(~onsetThresholdSpec.unmap(l !? { |lp| lp.onsetThreshold } ? 0.5))
        .action_({ |sl| ~controlDo.('looper.onsetThreshold', \position, sl.value, \gui) }),
        'looper.onsetThreshold',
        "The onset threshold: how sharp an attack must be to count as an onset. The\n"
            "default, 0.5, works at any tap level (the automatic level, under the lamp).\n"
            "Raise it if the lamp flashes between notes, lower it if a hit leaves it dark.\n"
            "Exponential: a nudge moves it by the same share wherever it is. It acts at\n"
            "once, on the monitor and on a take being recorded.");
    ~performThresholdLabel = ~performValue.((l !? { |lp| lp.onsetThreshold } ? 0.5).round(0.01).asString);
    ~performThresholdCaption = ~guiCaption.("");
    ~midiWatch.(~performThresholdCaption, { |t|
        t.string_("ONSET THRESHOLD" ++ (~midiWords.('looper.onsetThreshold') !? { |w| " · " ++ w.split($,).first } ? "")) });
    ~performStrengthLabel = ~guiMonoText.(~performStrengthWords.(), 12, ~gt[\ink]).align_(\right)
        .toolTip_("The strength of the last onset: the RMS of the hit, from 40 ms before the\n"
            "detector fired to 30 ms after. The accents and the onset notes' velocities\n"
            "read it. It is not on the threshold's scale: the threshold decides whether\n"
            "an attack counts, this says how loud the one that counted was.");
    ~performStrengthLabel.setProperty(\wordWrap, false);

    right = View().background_(~gt[\bg]).layout_(VLayout(
        ~guiCaption.("ACTIONS · FOOTSWITCH"),
        GridLayout.rows(
            [~performActions[\trigger], ~performActions[\stop]],
            [~performActions[\break], ~performActions[\reading]],
            [~performActions[\dissolve], ~performActions[\chain]],
            [~performActions[\undo], ~performActions[\clear]]
        ).hSpacing_(8).vSpacing_(8),
        steppers,
        ~performMacro.("ARC · EXPRESSION PEDAL", ~intensitySlider, ~intensityLabel),
        ~performMacro.(~performThresholdCaption, ~performThresholdBar, ~performThresholdLabel, ~performStrengthLabel),
        nil
    ).margins_([18, 14, 18, 12]).spacing_(10));
    // It scrolls too (its tiles stay whole at any height; the levels stay in
    // view), at the width ~performFit gives it.
    right = ~performRight = ~guiScroll.(right).fixedWidth_(400).minHeight_(120);

    // On SA the mixer's strips sit under the layers: levels are played, not
    // set up (Setup has none; the Drums view's two strips follow the model too).
    levels = if(sa) { ~buildSAPerformLevels !? { |f| f.value } };
    // The layers' columns scroll up and down on their own, above the levels:
    // the Loop column alone is taller than a laptop's window has room for under
    // the status band, and the levels, played all the time, sat under it out of
    // sight. A scroll area's own minimum height is small, so the levels stay in
    // view at any height and what is cut is a column's tail. The minimum width
    // is the columns' (a scroll area reports none), so a narrow window still
    // scrolls the whole window sideways instead of squeezing them.
    row = View().background_(~gt[\bg]).layout_(HLayout(*(
        columns.collect { |c, i| [[c, stretch: 1]] ++ (if(i < (columns.size - 1)) { [~guiRule.(true)] } { [] }) }
            .flatten(1)
    )).margins_(0).spacing_(0));
    colScroll = ~guiScroll.(row).minWidth_(row.minSizeHint.width + 16).minHeight_(if(levels.notNil) { 90 } { 0 });
    // A strip under the columns that says when one is cut: they scroll, and a
    // laptop's scroll bar hides until it is used. It takes its 16 px only while
    // something is cut, and it is counted in when asking whether something is,
    // so it does not come and go as the room changes.
    cue = UserView().canFocus_(false).fixedHeight_(16).visible_(false)
        .toolTip_("A column here is taller than the room: scroll it (trackpad or wheel) for the rest.")
        .drawFunc_({ |v|
            var below = (row.bounds.height - colScroll.bounds.height - colScroll.visibleOrigin.y) > 2;
            Pen.fillColor = ~gt[\panel];
            Pen.addRect(Rect(0, 0, v.bounds.width, v.bounds.height));
            Pen.fill;
            Pen.stringInRect(if(below) { "▾ more" } { "▴ top" }, Rect(0, 0, v.bounds.width, v.bounds.height),
                ~guiMono.(11, true), ~gt[\mute], QAlignment(\center));
        });
    ~performCueRefresh = {
        var shown, total, need;
        if(cue.isClosed.not and: { colScroll.isClosed.not } and: { row.isClosed.not }) {
            shown = cue.visible;
            total = colScroll.bounds.height + if(shown) { cue.bounds.height } { 0 };
            need = row.bounds.height > (total + 2);
            if(need != shown) { cue.visible_(need) };
            if(need) { cue.refresh };
        };
    };
    colScroll.action_({ ~performCueRefresh.() });
    pane.layout_(HLayout(
        [View().layout_(VLayout(*(
            [[colScroll, stretch: 1], cue]
            ++ (levels !? { |v| [~guiRule.(), v] } ? [])
        )).margins_(0).spacing_(0)), stretch: 1],
        ~guiRule.(true),
        right
    ).margins_(0).spacing_(0));

    // The recorder renames a set's files a moment after the stop, once the
    // server has let go of them: the SET REC tile follows them to their final
    // names.
    ~looper !? { |lp|
        lp.sessionRec.onChange = { { ~guiSessionRecPaint !? { |f| f.value } }.defer };
    };

    { ~performCueRefresh !? { |f| f.value } }.defer(0.3);
    ~performPaneMin = pane.minSizeHint.width;
    ~performPane = pane;
    ~guiSwapPane.(\perform, pane);
    ~performRefreshAll.();
    pane
};

// The actions column takes 300 px, not 400, when the window is narrower than the
// pane is as designed (its tiles need about 285). Called with the window's
// width, as ~guiTopBarFit is.
~performFit = { |width|
    var to = if(width < (~performPaneMin ? 0)) { 300 } { 400 };
    ~performRight !? { |v| if(v.isClosed.not and: { v.bounds.width != to }) { v.fixedWidth_(to) } };
    // The window's size changed: whether a column is cut changed with it, once
    // the layout has settled.
    { ~performCueRefresh !? { |f| f.value } }.defer(0.15);
};

// ---- Painting ------------------------------------------------------------------------------
// Each painter reads the model and nothing else. Nil-guarded throughout: the
// model notifies at boot, before the pane exists.
~performPaintLoop = {
    var l = ~looper, has, dur;
    if(l.notNil and: { ~performLoopToggle.notNil } and: { ~performLoopToggle.isClosed.not }) {
        has = l.loopDuration > 0;
        dur = l.loopDuration;
        ~performLoopToggle.value_(case { has.not } { if(l.reverseFlag) { 3 } { 0 } }
            { l.reverseArmed } { if(l.reverseFlag) { 5 } { 4 } } { l.reverseFlag } { 2 } { 1 });
        ~performLoopToggle.border_(if(has) { ~gt[\loop] } { ~gt[\line] }).dashed_(has.not);
        ~performPaintBand.(\loop, has);
        ~feedbackSlider !? { |b| b.dim_(if(has) { 1 } { 0.3 }) };
        ~performLengthBar.value_((dur / 20).clip(0, 1)).dim_(if(has) { 1 } { 0.3 });
        ~performLengthLabel.string_(if(has) { dur.round(0.01).asString ++ " s" } { "—" });
        ~performHalfTile !? { |t| if(t.isClosed.not) {
            t.value_(switch(l.halfTime, \armed, { 1 }, \on, { 2 }, \releasing, { 3 }, { 0 }));
        } };
        ~performNotesTile !? { |t| if(t.isClosed.not) {
            t.value_(case { l.notesBackwardsArmed } { if(l.notesBackwards) { 3 } { 1 } } { l.notesBackwards } { 2 } { 0 });
        } };
        ~performShiftEarlierTile !? { |t| if(t.isClosed.not) { t.value_(if(l.beatShift < 0) { 1 } { 0 }) } };
        ~performShiftLaterTile !? { |t| if(t.isClosed.not) { t.value_(if(l.beatShift > 0) { 1 } { 0 }) } };
        // Staccato works on the slices: dim until a take has them.
        ~staccatoSlider !? { |b| if(b.isClosed.not) { b.dim_(if(has and: { l.sliceCount > 0 }) { 1 } { 0.3 }) } };
        ~staccatoShapeTile !? { |t| if(t.isClosed.not) { t.value_(if(l.noteShape == \decay) { 1 } { 0 }) } };
        // The roll needs a reading (its beat groups). Its value says where
        // it is: NEXT until the next beat group starts it, what repeats while
        // it rolls (GRP, the held group; then 1/8, 1/16... from the bar's
        // unit), BACK until the loop comes back on the next beat group.
        ~rollSlider !? { |b| if(b.isClosed.not) { b.dim_(if(has and: { l.lastResult.notNil }) { 1 } { 0.3 }) } };
        ~rollDrumsTile !? { |t| if(t.isClosed.not) { t.value_(l.rollDrums.binaryValue) } };
        ~rollLabel !? { |t| if(t.isClosed.not) {
            t.string_(switch(l.rollState, \armed, { "NEXT" }, \on, { l.rollPart.windowWords ? "ROLL" },
                \landing, { "BACK" }, { l.roll.round(0.01).asString }))
        } };
        // One line: the column is full (2026-11-27, the Roll row). The other
        // keys are on their tiles and in the key line.
        ~performNote.(\loop, case
            { l.reverseFlag.not } { "Click or V to reverse." }
            { has } { "Backwards. V: forwards." }
            { "Next take backwards (V)." });
    };
};

// The cutter's arc row: the one parameter the pedal scales on voice 1, the
// bar at the stored value (what presets save) and the tick at what the cutter
// uses now.
~performPaintCutter = {
    var l = ~looper, v, spec, key, entry, stored, applied, lo, hi, names;
    if(l.notNil and: { ~bbcutButton.notNil } and: { ~bbcutButton.isClosed.not }) {
        ~guiLayerPaint.(~bbcutButton, l.bbcut, \cut);
        ~performPaintBand.(\cut, l.bbcut);
        ~guiSegSet.(~bbcutModeSeg, [\mix, \insert, \gate].indexOf(l.bbcutMode) ? 1);
        v = l.bbcutVoices[0];
        spec = v !? { |vv| l.bbcutProcSpecs[vv[\proc]] };
        key = spec !? { |s| s[\intensityKey] };
        entry = key !? { |k| spec[\params].detect { |e| e[\key] == k } };
        if(entry.notNil) {
            lo = entry[\lo]; hi = entry[\hi];
            stored = v[\params][key] ? entry[\default];
            applied = l.voiceDensity(0) ? stored;
            ~performArcLabel.string_(entry[\label]);
            ~performArcValue.string_(applied.round(0.01).asString ++ " / " ++ stored.round(0.01));
            ~performArcBar.value_((stored - lo) / (hi - lo)).tick_((applied - lo) / (hi - lo));
        } {
            ~performArcLabel.string_("Arc");
            ~performArcValue.string_("not reached");
            ~performArcBar.value_(0).tick_(nil);
        };
        ~performArcBar.dim_(if(l.bbcut) { 1 } { 0.3 });
        ~performCutVoicesLabel.string_(l.bbcutVoices.size.asString);
        ~performSetChips.(\cutVoices, ~performCutChips,
            ~performCutChipWords.(l.bbcutVoices, l.bbcutProcSpecs, l.bbcutFxSpecs),
            l.bbcutVoices.collect { |vv| l.bbcut and: { vv[\enabled] != false } });
    };
};

~performPaintGrains = {
    var l = ~looper;
    if(l.notNil and: { ~granularPerformButton.notNil } and: { ~granularPerformButton.isClosed.not }) {
        ~guiLayerPaint.(~granularPerformButton, l.granularOn, \grain);
        ~performPaintBand.(\grain, l.granularOn);
        // Morph faded on the Clock too, which does not read it (LooperGrains.idleKeys).
        [[~granularSlider, \granularMorph], [~performGrainAmp, \granularAmp]].do { |bk|
            bk[0] !? { |b| b.dim_(if(l.granularOn and: { LooperGrains.idleKeys(l.granularEngine).includes(bk[1]).not }) { 1 } { 0.3 }) }
        };
        ~performSetChips.(\grainShape, ~performGrainChips,
            ~performGrainChipWords.(l.granularMorph, l.granularPitch, l.granularEnv, l.granularFollowChords,
                l.granularEngine, l.granularGroups, l.granularDivision, l.granularPulsar, l.granularReads),
            l.granularOn == true);
    };
};
// The grains' level, from the generic granular handler (gui-wiring.scd).
~performPaintGrainAmp = { |val|
    ~performGrainAmp !? { |b| if(b.isClosed.not and: { b.held.not }) { b.value_(val) } };
    ~performGrainAmpLabel !? { |t| if(t.isClosed.not) { t.string_(val.round(0.01).asString) } };
    ~performPaintGrains.();
};

// The effects that are on, from the chains as they stand: every device of
// each, in their order, a plugin too since it has its switch (2026-11-06),
// as chips under each chain's count.
~performPaintFx = {
    var m = ~megaSA, on, guitar, loops, drums, allG, allL, allD, lists, slots;
    if(m.notNil and: { ~performFxTile.notNil } and: { ~performFxTile.isClosed.not }) {
        allG = (m.chainFor(\guitar) !? { |c| c.devices }) ? [];
        allL = (m.chainFor(\loop) !? { |c| c.devices }) ? [];
        allD = (m.chainFor(\drums) !? { |c| c.devices }) ? [];
        guitar = allG.select { |d| d.on };
        loops = allL.select { |d| d.on };
        drums = allD.select { |d| d.on };
        on = (guitar.size + loops.size + drums.size) > 0;
        ~performFxTile.states_(~guiLayerStates.(\fx, (guitar.size + loops.size + drums.size).asString ++ " ON", "OFF"))
            .value_(on.binaryValue).border_(if(on) { ~gt[\fx] } { ~gt[\line] }).dashed_(on.not);
        ~performPaintBand.(\fx, on);
        ~performFxGuitarLabel.string_(guitar.size.asString ++ " of " ++ allG.size);
        ~performFxLoopLabel.string_(loops.size.asString ++ " of " ++ allL.size);
        ~performFxDrumsLabel.string_(drums.size.asString ++ " of " ++ allD.size);
        lists = [guitar, loops, drums].collect { |ds| ds.collect { |d| d.name.asString } };
        slots = ~performFxSlots.(lists.collect(_.size), ~performFxChipsMax);
        [\guitar, \loop, \drums].do { |key, i|
            ~performSetChips.(key, [~performFxGuitarChips, ~performFxLoopChips, ~performFxDrumsChips][i],
                ~performFxChipWords.(lists[i], slots[i]));
        };
    };
};

~performPaintDrums = {
    var d = ~drumsModel !? { |f| f.value }, on, kit;
    if(~performDrumsTile.notNil and: { ~performDrumsTile.isClosed.not }) {
        on = (d !? { |dd| dd.on }) ? false;
        ~performDrumsTile.states_(~guiLayerStates.(\drum,
            if((d !? { |dd| dd.breakActive }) == true) { "BREAK" } { "MAIN" }, "OFF"));
        ~guiLayerPaint.(~performDrumsTile, on, \drum);
        ~performPaintBand.(\drum, on);
        ~guiSegSet.(~performNewLoopSeg, ((d !? { |dd| dd.newLoopOff }) == true).binaryValue);
        kit = d !? { |dd| dd.kit(\steps) !? { |k| (~drumsKitName !? { |f| f.(dd, k) }) ? k.asString } };
        ~performDrumsKit.value_(if(kit.notNil) { 1 } { 0 }).dim_(if(on) { 1 } { 0.3 });
        ~performDrumsKitLabel.string_(kit ? "none");
        ~performNote.(\drum, if(d.isNil) { "No drums on this MegaSA." } {
            "Step sequencer · switches to the Break pattern on a break." });
    };
};

// The onset notes' switch and Chance; on a rig without the Drums column, their
// column's band and line too.
~performPaintOnsetNotes = {
    var l = ~looper, on, count, playing;
    if(l.notNil and: { ~performOnsetNotesTile.notNil } and: { ~performOnsetNotesTile.isClosed.not }) {
        on = l.onsetNotes == true;
        ~guiLayerPaint.(~performOnsetNotesTile, on, \drum);
        if(~performOnsetChance.held.not) { ~performOnsetChance.value_(l.onsetNoteChance) };
        ~performOnsetChance.dim_(if(on) { 1 } { 0.3 });
        ~performOnsetChanceLabel.string_((l.onsetNoteChance * 100).round.asInteger.asString ++ " %");
        if(~performDrumsTile.isNil) {
            ~performPaintBand.(\drum, on);
            count = l.onsetNoteCount;
            playing = l.onsetNotePlayingCount;
            ~performNote.(\drum, if(count == 0) { "No pattern yet: an analysed take makes one." } {
                (if(playing == count) { count.asString } { playing.asString ++ " of " ++ count })
                    ++ " hits a pass · the rest on Setup" });
        };
    };
};

// The tiles' lines, and which are lit.
~performPaintActions = {
    var l = ~looper, st, brk, chain, left;
    if(l.notNil and: { ~performActions.notNil } and: { ~performActions[\trigger].notNil }) {
        st = l.state;
        brk = l.onBreak;
        ~performPaintAction.(\trigger,
            switch(st, \empty, if(l.autostartWaiting) { "waiting for a note" } { "start recording" },
                \recording, "close loop", \playing, "start overdub",
                \overdubbing, "back to play", \stopped, "play", ""),
            case
            { st == \recording } { (fill: ~gt[\rec], ink: Color.white, border: ~gt[\rec]) }
            { st == \overdubbing } { (fill: ~gt[\dub], ink: ~gt[\onacc], border: ~gt[\dub]) }
            // Autostart waits: armed, as Rec next loop waiting for its boundary.
            { l.autostartWaiting } { (fill: ~gt[\panel], ink: ~gt[\ink], border: ~gt[\armed]) }
            { nil });
        ~performPaintAction.(\stop, case
            { l.transportMode != \full } { "stop playback" }
            { (~rp !? { |r| r[\live] }) != false } { "MIDI Stop to Live" }
            { (~rp !? { |r| r[\sa] }) == true } { "stop, the drums too" }
            { "stop playback" });
        ~performPaintCounting.();
        ~performPaintReading.();
        chain = l.nextRecState;
        ~performPaintAction.(\chain,
            if(~returnChannel.isNil) { "no return channel" } {
                switch(chain, \idle, "idle · on boundary", \armed, "armed · waiting", \recording, "recording…",
                    \stopping, "stopping…", "")
            },
            case
            { chain == \armed } { (fill: ~gt[\panel], ink: ~gt[\ink], border: ~gt[\armed]) }
            { chain == \recording } { (fill: ~gt[\rec], ink: Color.white, border: ~gt[\rec]) }
            { chain == \stopping } { (fill: ~gt[\panel2], ink: ~gt[\ink], border: ~gt[\rec]) }
            { nil });
        ~performPaintAction.(\undo, if(l.canUndo) { "drop last overdub" } { "nothing to undo" });
        ~performPaintAction.(\clear, "no confirmation", (fill: ~gt[\panel], ink: ~gt[\rec], border: ~gt[\rec]));
    };
};

// What counts: the break's countdown and the dissolve's progress.
~performPaintCounting = {
    var l = ~looper, left;
    if(l.notNil and: { ~performActions.notNil } and: { ~performActions[\break].notNil }) {
        if(l.onBreak) {
            left = l.breakEndsAt !? { |at| (at - SystemClock.seconds).max(0) };
            ~performPaintAction.(\break, if(left.notNil) { "back in " ++ left.round(0.1) ++ " s" } { "on a break" },
                (hatch: true, ink: Color.new255(243, 243, 241), border: ~gt[\ink]));
        } {
            ~performPaintAction.(\break, l.breakLoops.asString ++ " loop" ++ (if(l.breakLoops > 1) { "s" } { "" })
                ++ " · mutes all");
        };
        if(l.dissolving) {
            ~performPaintAction.(\dissolve, (l.dissolvePos * 100).round.asInteger.asString ++ "% · press to abort",
                (fill: ~gt[\ink], ink: ~gt[\bg], border: ~gt[\ink]));
        } {
            ~performPaintAction.(\dissolve, l.dissolveLoops.asString ++ " loop" ++ (if(l.dissolveLoops > 1) { "s" } { "" })
                ++ " · cutter first");
        };
    };
};

// Next reading: the one it would move to, or the one landing.
~performPaintReading = {
    var l = ~looper, pend, n, nx, r;
    if(l.notNil and: { ~performActions.notNil } and: { ~performActions[\reading].notNil }) {
        pend = l.pendingReading;
        n = l.readingCount;
        if(pend.notNil) {
            ~performPaintAction.(\reading, "→ " ++ MeterDecision.readingString(pend[\result]) ++ " · lands on a loop",
                (fill: ~gt[\armed], ink: ~gt[\onacc], border: ~gt[\armed]));
        } {
            nx = if(n > 1) { MeterDecision.readingFor(l.analysedResult, (l.readingIndex + 1) % n, l.loopDuration) };
            ~performPaintAction.(\reading,
                if(nx.notNil) { "try " ++ MeterAnalyzer.sigString(nx) } { "nothing else fits" },
                (fill: ~gt[\panel], ink: ~gt[\ink], border: ~gt[\armed]));
        };
    };
};

~performPaintSynth = {
    var m = ~megaSA, d = ~synthModel !? { |f| f.value }, w, on, plugin, n, bar, p, k;
    if(~performSynthTile.notNil and: { ~performSynthTile.isClosed.not } and: { m.notNil } and: { d.notNil }) {
        w = m.wave;
        on = d.notesOn == true;
        plugin = m.instrumentKey;
        ~performSynthTile.states_(~guiLayerStates.(\synth, "ON", "OFF"));
        ~guiLayerPaint.(~performSynthTile, on, \synth);
        ~performPaintBand.(\synth, on);
        [[\waveCutoff, ~performSynthCutoff, ~performSynthCutoffLabel], [\waveAPos, ~performSynthPos, ~performSynthPosLabel]].do { |row|
            p = MegaSAWave.param(row[0]);
            bar = row[1];
            if(bar.notNil and: { bar.isClosed.not }) {
                if(~performSynthHeld != row[0]) { bar.value_(p[\spec].unmap(w[row[0]])) };
                bar.dim_(if(on and: { plugin.isNil }) { 1 } { 0.3 });
                row[2].string_(if(plugin.isNil) { ~synthFormat !? { |f| f.(p, w[row[0]]) } ? w[row[0]].asString } { "—" });
            };
        };
        ~performSynthRandom !? { |t| if(t.isClosed.not) { t.enabled_(plugin.isNil) } };
        n = d.notes;
        // The key it plays: the loop's (From the loop) or the pattern's own.
        k = if(d.respondsTo(\noteKeyInForce)) { d.noteKeyInForce } {
            (root: n[\root], name: MegaSANoteSeq.scales[n[\scale]][0]) };
        ~performNote.(\synth, MegaSANoteSeq.rootNames[k[\root]]
            ++ (if(n[\scaleOn] == true) { " " ++ (k[\name] ?? { if((k[\key] !? { |x| x[\core] }) == true) { "core" } { "own set" } }) } { "" })
            ++ (if(k[\key].notNil) { " (loop)" } { "" })
            ++ " · " ++ MegaSANoteSeq.divisionNames[n[\division]]
            ++ (if(n[\triplet] == true) { "T" } { "" }) ++ (if(n[\dotted] == true) { "." } { "" })
            ++ " · " ++ (plugin !? { |k| PathName(k.asString).fileNameWithoutExtension } ? "Wave synth"));
    };
};

~performRefreshAll = {
    ~performPaintSynth.();
    ~performPaintLoop.();
    ~performPaintCutter.();
    ~performPaintGrains.();
    ~performPaintFx.();
    ~performPaintDrums.();
    ~performPaintOnsetNotes.();
    ~performPaintActions.();
};

// What the SET REC tile says under it. Three states, and each one names a file
// or says why there is none, because "recording" with no path on screen is
// exactly the claim this feature must never make without evidence. While a set
// records its files carry the stamp; from the stop on, the name it is given
// (tempo and signature), then the name it has on disk.
~sessionRecString = {
    ~looper !? { |l|
        var rec = l.sessionRec;
        var stems = rec !? { |r| r.stems.size } ? 0;
        var what = (if(l.canRecordMaster) { "master + dry tap" } { "DRY TAP" })
            ++ (if(stems > 0) { " + " ++ stems ++ " stems" } { "" }) ++ " + events";
        var shown = { |paths| paths !? { |p| (p[\master] ? p[\tap]) !? { |x| x.basename } } };
        if(l.sessionRecording) {
            what ++ (if(l.canRecordMaster) { "" } { " ONLY" })
                ++ " -> " ++ (shown.(rec.paths) ? "?")
        } {
            if(rec.notNil and: { rec.startedAt.notNil }) {
                "last set: " ++ rec.elapsed.round(1).asInteger ++ " s"
                    ++ (shown.(if(rec.settled) { rec.paths } { rec.finalPaths ? rec.paths })
                        !? { |b| " -> " ++ b } ? "")
            } {
                if(l.canRecordMaster) {
                    "ready — " ++ what
                } {
                    "ready — dry tap + events only (no sessionChannel on this rig)"
                }
            }
        }
    } ? "—"
};

// The SET REC tile's line: the file being written, the last set's, or what a
// set would hold.
~sessionRecShort = {
    ~looper !? { |l|
        var rec = l.sessionRec;
        var shown = { |paths| paths !? { |p| (p[\master] ? p[\tap]) !? { |x| x.basename } } };
        case
        { l.sessionRecording } {
            "→ " ++ (shown.(rec.paths) ? "?") ++ (if(l.canRecordMaster) { "" } { " · dry tap only" })
        }
        { rec.notNil and: { rec.startedAt.notNil } } {
            "last: " ++ (shown.(if(rec.settled) { rec.paths } { rec.finalPaths ? rec.paths }) ? "?")
        }
        { if(l.canRecordMaster) { "master + dry tap + events" } { "dry tap + events" } }
    } ? ""
};

// What a set leaves, and how the names are made. On Megalooper SA (stems
// given to the recorder) the stems and the drums' .mid too.
~sessionHintString = {
    var stems = ~looper !? { |l| l.sessionRec.stems.collect { |st| st[\role] } } ? [];
    (if(stems.notEmpty) {
        "Per set: master, dry tap, stems (" ++ stems.join(", ") ++ "), the event log and the drums' .mid."
    } {
        "Per set: master (what the room heard), dry tap (to re-run detection offline), the event log."
    }) ++ "\nNamed at the stop with the tempo and signature to set a DAW to: "
        "<stamp>-165.04bpm-7-8-master.wav (no tempo: <stamp>-master.wav)."
};

// ---- What Perform hears from the Looper (~guiWatch, gui-wiring.scd) -----------------
~performWatch = {
    var counting = { ~performPaintCounting !? { |f| f.() } };
    var cutter = { ~performPaintCutter !? { |f| f.() } };
    var loop = { ~performPaintLoop !? { |f| f.() } };
    var actions = { ~performPaintActions !? { |f| f.() } };
    var grains = { ~performPaintGrains !? { |f| f.() } };
    var onsets = { ~performPaintOnsetNotes !? { |f| f.() } };
    var handlers = (
        feedback: { |looper, what, val| ~wireBar.(~feedbackSlider, ~feedbackLabel, val, val.round(0.01).asString) },
        granularMorph: { |looper, what, val|
            ~wireBar.(~granularSlider, ~granularLabel, val, val.round(0.01).asString); grains.() },
        granularAmp: { |looper, what, val| ~performPaintGrainAmp !? { |f| f.(val) } },
        granularPitch: grains, granularEnv: grains, granular: grains,
        granularEngine: grains, granularGroups: grains, granularReads: grains, granularDivision: grains,
        // 30 times a second while the pulsar ramp runs: at most every 50 ms.
        granularPulsar: { ~guiSoon.(\performGrains, grains) },
        bbcut: cutter, bbcutMode: cutter, bbcutState: cutter,
        // A drag on a voice's amp or pan says this per pixel, and the pedal
        // sweeps the arc all set long: at most every 50 ms.
        bbcutVoices: { ~guiSoon.(\performCutter, cutter) },
        intensity: { |looper, what, val|
            ~wireBar.(~intensitySlider, ~intensityLabel, val, val.round(0.01).asString);
            ~guiSoon.(\performCutter, cutter) },
        nextRecState: actions, transportMode: actions,
        state: { loop.(); actions.() },
        break: counting, dissolving: counting,
        dissolveLoops: { |looper, what, val|
            ~dissolveLoopsField !? { |f| if(f.isClosed.not) { f.value = val } }; counting.() },
        breakLoops: { |looper, what, val|
            ~breakLoopsField !? { |f| if(f.isClosed.not) { f.value = val } }; counting.() },
        reverse: loop, reverseArmed: loop, halfTime: loop,
        notesBackwards: loop, notesBackwardsArmed: loop, noteShape: loop, slices: loop,
        beatShiftArmed: loop, beatShift: loop,
        rollDrums: loop, rolling: loop,
        // The pedal sweeps it: at most every 50 ms.
        roll: { |looper, what, val| ~wireBar.(~rollSlider, nil, val, nil); ~guiSoon.(\performLoop, loop) },
        noteLength: { |looper, what, val| ~wireBar.(~staccatoSlider, ~staccatoLabel, val, val.round(0.01).asString) },
        onsetThreshold: { |looper, what, val|
            ~wireBar.(~performThresholdBar, ~performThresholdLabel,
                ~onsetThresholdSpec.unmap(val), val.round(0.01).asString) },
        // Autostart waiting: the Trigger tile says so.
        autostart: actions, autostartWaiting: actions
    );
    // The onset notes' switch and Chance.
    [\onsetNotes, \onsetNote, \onsetNoteChannel, \onsetNoteVelLo, \onsetNoteVelHi, \onsetNoteDynRange,
        \onsetNoteGateMs, \onsetNoteOffsetMs, \onsetNoteChance, \onsetNotePattern].do { |k| handlers.put(k, onsets) };
    ~guiUnwatch.(\perform);
    ~guiWatch.(\perform, ~looper, handlers);
};
)
