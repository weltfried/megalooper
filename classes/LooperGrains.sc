// megalooper — the grains: a Warp1 layer over the loop, from a frozen drone
// (morph 0) to a beat-locked pulsed scan (morph 1), every control bending
// that base (the \looperGranular graph, LooperSynthDefs), with the take's
// chords if asked (granularFollowChords), and its presets' data.
//
// `granularMorph` stays the meta-control: it sets the BASE of the texture
// (window size, overlaps, scan rate, jitter) between frozen drone and
// beat-locked pulse. Everything below BENDS that base, and every default is
// NEUTRAL — an untouched instrument sounds exactly as it did before these
// existed. See the \looperGranular SynthDef for how each one folds in.
//
// A part of the Looper (docs/dev/architecture.md 5, step 8; the Looper's own
// until 2026-11-08): it holds the Looper and asks it what the grains read
// (prGrainSource: the buffer, the loop's span, the bus, the engine to follow;
// prGranularTau, prGrainRate, prGranularMix: the pulse, the rate, the arc's
// level) and says its changes as the Looper's (looper.changed). The Looper's
// granular* methods are its facade, and the Looper tells it when the loop
// moves under it (follow, lock, setRate, setTau, applyMix, off).
LooperGrains {
    var looper;
    var granularSynth;
    var <granularMorph = 0;
    var <granularAmp = 0.3;        // layer level, 0..1
    var <granularPitch = 0;        // grain transposition, semitones
    var <granularDetune = 0;       // +/- semitones of PER-GRAIN random detune
    var <granularSize = 1;         // grain-window multiplier on morph's base
    var <granularDensity = 1;      // overlap multiplier on morph's base
    var <granularSizeRand = 0.1;   // Warp1 windowRandRatio, 0..1
    var <granularPosition = 0;     // read point within the loop region, 0..1
    var <granularScan = 0;         // EXTRA passes through the loop per loopDur
    var <granularSpray = 0;        // absolute position spray, ms
    // Onset gravity (roadmap item 18; docs/dev/onset-gravity.md), Cloud's:
    // -1 the grains read the notes' tails, 0 where they would, 1 a share
    // of them each note's attack (LooperSynthDefs.granularGraph).
    var <granularGravity = 0;
    var <granularEnv = 0;          // index into LooperGrains.envNames
    // Off: the grains play the loop as it sounds where they read (as they
    // always did). On: transposed with the take's chord changes (roadmap
    // item 8; the \looperGranular graph).
    var <granularFollowChords = false;
    // The engine (docs/dev/microsound.md): 0 Cloud, the Warp1 layer as it
    // always was; 1 Clock, grains on a trigger of their own
    // (LooperSynthDefs.grainClockGraph). Only the Clock reads the next four.
    var <granularEngine = 0;
    var <granularDivision = 1;     // Clock: grains per beat
    var <granularGroups = false;   // Clock: a grain per beat group instead
    var <granularScatter = 0;      // Clock: 0 on the grid .. 1 a cloud
    var <granularLength = 0.5;     // Clock: a grain's share of its pulse
    // Pulsars (docs/dev/microsound.md, Phase B), the Clock's too:
    var <granularPulsar = 0;       // 0 the grid .. 0.5 doubled to 16 Hz .. 1 the chord's root
    var <granularMask = 0;         // burst masking: 0 every pulse .. 0.95 a group's first 5 %
    var <granularOctave = 2;       // the tone's octave (MIDI: 2 is C2, 65 Hz)
    // What the Clock's grains read (docs/dev/microsound.md, "Uniform, quiet
    // and boring"): 0 where the loop plays, 1 Repeat (the note at their beat
    // group's head), 2 Shuffle (a note of the take drawn for each pulse,
    // the same every pass). LooperGrains.readsNames.
    var <granularReads = 0;
    // The Clock's accent: 0 every grain as loud, up to 1 the head of each
    // beat group the loudest, the rest falling through it.
    var <granularAccent = 0;
    // Shuffle's draw: a seed for the order, new each time Shuffle is chosen.
    var <shuffleSeed = 1;
    // The ramp: Rate from where it is to 1 (or back to 0) over so many loops,
    // armed by a footswitch; pressed while it runs, it turns round.
    var <pulsarLoops = 4, <pulsarRamping = false, pulsarRoutine, pulsarTarget;
    var granularEnvBufs;
    // The Clock's own buffers: a Hann window (Warp1 has its own built in, the
    // Clock needs one in a buffer), the reading's group heads and lengths, and
    // where Repeat reads in each group (its head, on the note).
    var hannBuf, headsBuf, lensBuf, repeatBuf, shuffleBuf;

    *new { |looper| ^super.newCopyArgs(looper) }

    // The engines, index-aligned with granularEngine; stored in presets by name.
    *engineNames { ^["Cloud", "Clock"] }
    *engineHints {
        ^[
            "The grains as a texture: a drone at Morph 0, a pulse locked to the loop at 1.",
            "Grains on a clock of their own: on the beat, on the beat groups, or scattered into a cloud."
        ]
    }
    // What an engine (index into engineNames) leaves alone: the controls only
    // the other one's synth reads (clockArgs; args, which the Clock's graph
    // takes only Level, Pitch, Detune, Position, Spray and the window from).
    // They still set, for a switch to start from; the Grains pane fades them.
    *idleKeys { |engine|
        ^if(engine == 1) {
            #[\granularMorph, \granularSize, \granularDensity, \granularSizeRand, \granularScan, \granularGravity]
        } {
            #[\granularDivision, \granularGroups, \granularReads, \granularOctave, \pulsarRamp, \pulsarLoops,
                \granularScatter, \granularLength, \granularAccent, \granularPulsar, \granularMask]
        }
    }
    // The Clock's grains per beat, as the view and MIDI offer them.
    *divisions { ^[0.25, 0.5, 1, 2, 3, 4, 6, 8] }

    // Where the Clock's grid and groups fall in a loop, from its reading: the
    // beat (the denominator's unit, as the count on Perform has it: an eighth
    // in 7/8), the grid's offset (the downbeat), and every beat group's head
    // in seconds into the loop with its length (bar by bar, so uneven bars
    // keep their own groups: 7 7 7 8 as 2+2+3 three times, then 2+2+2+2).
    // groupSlots values each, rising; unused heads lie past any time. With no
    // reading: a beat of a quarter of the loop and no groups.
    *groupGrid { |result, loopDur|
        var slots = LooperSynthDefs.groupSlots;
        var heads = Array.fill(slots, 1e9), lens = Array.fill(slots, 0);
        var beat, offset, bars, acc = 0, n = 0, total, starts = List.new;
        loopDur = (loopDur ? 0).max(1e-3);
        if(result.isNil or: { result[\tau].isNil }) {
            ^(beat: loopDur / 4, offset: 0, heads: heads, lens: lens, count: 0)
        };
        beat = result[\tau] * (result[\sub] ? 1);
        offset = (result[\downbeatPhase] ? 0).mod(loopDur);
        bars = MeterAnalyzer.barsOf(result);
        total = (loopDur / beat).round.asInteger.max(1);
        // Bar after bar, round the bars' list, until the loop is full.
        while { acc < total } {
            MeterAnalyzer.beatGrouping(bars.wrapAt(n), result[\denominator] ? 4).do { |g|
                if(acc < total) { starts.add(acc) };
                acc = acc + g;
            };
            n = n + 1;
        };
        starts = starts.keep(slots).collect { |b| (offset + (b * beat)).mod(loopDur) }.sort;
        starts.do { |s, i| heads[i] = s; lens[i] = (starts.wrapAt(i + 1) - s).mod(loopDur) };
        if(starts.size == 1) { lens[0] = loopDur };
        ^(beat: beat, offset: offset, heads: heads, lens: lens, count: starts.size)
    }

    // What a grain in window `index` keeps of the level it reads: the
    // window's mean square (Hann 0.375, Plateau 0.81, Percussive and Swell
    // 0.125). The Clock makes its grains up by it (grainClockGraph's winPow).
    *windowPower { |index|
        var w = if((index ? 0) <= 0) { nil } { LooperGrains.envShapes[index - 1] };
        ^if(w.isNil) { 0.375 } { w.discretize(1024).squared.sum / 1024 }
    }

    // What the Clock's grains can read, index-aligned with granularReads;
    // stored in presets by name.
    *readsNames { ^["Where it plays", "Repeat", "Shuffle"] }
    *readsHints {
        ^[
            "Every grain reads where the loop plays, plus Position: the loop's own note at its own moment.",
            "Every grain reads the note at the head of its beat group: struck again through the group; in the pulsars a tone.",
            "Every pulse plays a note of the take drawn at random, the same every pass: the riff's notes in a new order. Choose it again for another."
        ]
    }

    // Shuffle's table: for each of `slots` pulses, the start (seconds) of a
    // note drawn from `notes` (seconds; with none, `fallback`, the grid's own
    // points), uniformly, by a generator seeded with `seed`: the same seed
    // the same order. Pure, for the tests.
    *shuffleTable { |notes, slots, seed, fallback|
        var from = if(notes.isNil or: { notes.isEmpty }) { fallback ? [0] } { notes };
        // Park and Miller's minimal standard generator, in Floats: 16807
        // times x outruns sclang's 32-bit Integer, not a double's 53 bits.
        var x = ((seed.asInteger.abs % 2147483647) + 1).asFloat;
        ^Array.fill(slots, {
            x = (x * 16807) % 2147483647;
            from[(x / 2147483647 * from.size).floor.asInteger.min(from.size - 1)]
        })
    }

    // Where Repeat reads in each beat group of `g` (groupGrid): its head,
    // moved onto the note nearest it within the roll's nearNote (the slices'
    // attacks, `startNear`: frame -> frame or nil), seconds; groupSlots
    // values, 0 past the groups. Pure, for the tests.
    *repeatHeads { |g, startNear, sr = 48000|
        ^Array.fill(LooperSynthDefs.groupSlots, { |i|
            if(i < g[\count]) {
                startNear.value((g[\heads][i] * sr).round.asInteger, LooperRoll.nearNote * sr) !? { |f| f / sr }
                    ?? { g[\heads][i] }
            } { 0 }
        })
    }

    // Grain-window shapes offered by the granular layer. Index 0 is Warp1's own
    // built-in Hann (envbufnum -1, so it needs no buffer); the rest are the Envs
    // in prGranularEnvShapes, index-aligned from 1. The GUI renders the menu
    // straight from this, so adding a shape means editing both, in step.
    *envNames { ^["Hann (built in)", "Plateau", "Percussive", "Swell"] }

    // What each shape does, index-aligned with the names: the line under the
    // Grains view's tiles, and what an AI app is told (MegaRemote).
    *envHints {
        ^[
            "Smooth and symmetrical, the default.",
            "Flat top, short fades. Thicker drones, harder pulses.",
            "Instant attack, long decay. Every grain becomes a little hit.",
            "Reversed percussive. Attacks are erased, so even a plucked loop smears into a pad."
        ]
    }

    *envShapes {
        ^[
            // Plateau: short fades around a flat top. More energy per grain than
            // Hann and a squarer edge — thicker drones, harder pulses.
            Env([0, 1, 1, 0], [0.15, 0.7, 0.15], \sin),
            // Percussive: instant attack, long decay. Turns each grain into a
            // little hit, which is what makes the pulsed end read as rhythm.
            Env([0, 1, 0], [0.02, 0.98], [\lin, -4]),
            // Swell: the same shape backwards — grains fade IN, so attacks are
            // erased entirely and even a plucked loop smears into pad.
            Env([0, 1, 0], [0.98, 0.02], [4, \lin])
        ]
    }

    // ===================================================================
    // Granular presets
    // ===================================================================
    // Same shape as the BBCut presets above, deliberately: one JSON file per
    // preset ("megalooper granular"), and `dir` passed in rather than derived
    // because this class is compiled through a symlink in Extensions.
    //
    // One table drives the file's field order, the validator's ranges and the
    // apply, so those three cannot drift apart — which is the failure mode a
    // hand-written serialiser has after the second parameter is added.
    // The ranges match the setters' own clips.
    *presetFields {
        ^[
            // file key,  model accessor,     lo,    hi,   default
            [\morph,    \granularMorph,      0,     1,    0],
            [\amp,      \granularAmp,        0,     1,    0.3],
            [\pitch,    \granularPitch,    -48,    48,    0],
            [\detune,   \granularDetune,     0,    24,    0],
            [\size,     \granularSize,       0.01, 16,    1],
            [\density,  \granularDensity,    0.01, 16,    1],
            [\sizeRand, \granularSizeRand,   0,     1,    0.1],
            [\position, \granularPosition,   0,     1,    0],
            [\scan,     \granularScan,      -8,     8,    0],
            [\spray,    \granularSpray,      0,  2000,    0],
            // The Clock's (an older preset has none, and is Cloud anyway)
            [\division, \granularDivision,   0.0625, 16,  1],
            [\scatter,  \granularScatter,    0,     1,    0],
            [\length,   \granularLength,     0.05,  8,    0.5],
            // Pulsars (an older preset has none: the grid, unmasked, octave 2)
            [\pulsar,   \granularPulsar,     0,     1,    0],
            [\mask,     \granularMask,       0,     0.95, 0],
            [\octave,   \granularOctave,     1,     4,    2],
            // The accent (an older preset has none: every grain as loud)
            [\accent,   \granularAccent,     0,     1,    0],
            // Onset gravity (an older preset has none: where they would read)
            [\gravity,  \granularGravity,   -1,     1,    0]
        ]
    }

    *presetFormat { ^"megalooper granular" }

    // The window shapes in buffers on the server (index 0, Warp1's own Hann,
    // needs none): allocated in the Looper's init, then filled after a sync.
    allocEnvBufs { |server|
        granularEnvBufs = LooperGrains.envShapes.collect { Buffer.alloc(server, 1024, 1) };
        hannBuf = Buffer.alloc(server, 1024, 1);
        headsBuf = Buffer.alloc(server, LooperSynthDefs.groupSlots, 1);
        lensBuf = Buffer.alloc(server, LooperSynthDefs.groupSlots, 1);
        repeatBuf = Buffer.alloc(server, LooperSynthDefs.groupSlots, 1);
        shuffleBuf = Buffer.alloc(server, LooperSynthDefs.shuffleSlots, 1);
    }
    fillEnvBufs {
        granularEnvBufs.do { |b, i| b.sendCollection(LooperGrains.envShapes[i].discretize(1024)) };
        hannBuf !? { |b| b.sendCollection(Array.fill(1024, { |i| sin(pi * i / 1023).squared })) };
        this.prSendGrid;
    }

    // The reading's group heads and lengths into the Clock's buffers, before
    // any synth that reads them: a message sent ahead of its s_new lands first.
    prSendGrid {
        var g = this.grid;
        headsBuf !? { |b| b.setn(0, g[\heads]) };
        lensBuf !? { |b| b.setn(0, g[\lens]) };
        this.prSendRepeat(g);
    }

    // Where Repeat and Shuffle read, from the slices as they are now.
    prSendRepeat { |g|
        var sr = looper.server.sampleRate ? 48000, grid = g ?? { this.grid };
        repeatBuf !? { |b|
            b.setn(0, LooperGrains.repeatHeads(grid, { |f, within| looper.slicesPart.startNear(f, within) }, sr))
        };
        shuffleBuf !? { |b|
            b.setn(0, LooperGrains.shuffleTable(looper.slicesPart.noteStarts !? { |a| a / sr },
                LooperSynthDefs.shuffleSlots, shuffleSeed,
                Array.fill((looper.loopDuration / grid[\beat]).round.asInteger.clip(1, 256), { |i|
                    (grid[\offset] + (i * grid[\beat])).mod(looper.loopDuration.max(1e-3)) })))
        };
    }

    // The loop's slices changed (LooperSlices.sync: found, moved, cleared):
    // where Repeat and Shuffle read moves with them.
    // Cloud's gravity reads the table itself.
    slicesMoved {
        granularSynth !? { |g| g.set(*this.sliceArgs) };
        if(granularEngine == 1) { this.prSendRepeat };
    }

    // The Clock's grid in the loop playing now (groupGrid).
    grid { ^LooperGrains.groupGrid(looper.lastResult, looper.loopDuration) }

    // The loop moved under the grains, or the arc did: told by the Looper.
    lock { granularSynth !? { |g| g.set(\locked, 1) } }
    setRate { |rate| granularSynth !? { |g| g.set(\rate, rate) } }
    // The pulse, in real time (Cloud's window). The Clock's beat is in the
    // loop's own time, which half-time does not change: it keeps its own.
    setTau { |tau| if(granularEngine == 0) { granularSynth !? { |g| g.set(\tau, tau) } } }
    // The arc's level, and the dissolve's dust (LooperSynthDefs.granularGraph).
    applyMix { granularSynth !? { |g| g.set(\amp, granularAmp * looper.prGranularMix, \dust, looper.prGrainDust) } }
    // Off with the loop (a stop, the arc's end): said only if they were on.
    off {
        granularSynth !? { |g| g.free; looper.changed(\granular, false) };
        granularSynth = nil;
    }
    // Cmd-period freed the synth; the Looper freed: the synth and the buffers go.
    forget { granularSynth = nil }
    free {
        this.cancelPulsarRamp;
        granularSynth !? { |g| g.free };
        granularSynth = nil;
        granularEnvBufs !? { |bufs| bufs.do { |b| b.free } };
        [hannBuf, headsBuf, lensBuf, repeatBuf, shuffleBuf].do { |b| b !? { b.free } };
    }

    presetSummary { |data|
        ^"morph " ++ data[\morph].round(0.01) ++ ", " ++ data[\env]
    }

    presetVersion { ^1 }

    presetData { |name|
        var data = (
            version: this.presetVersion,
            name:    (name ? "").asString,
            savedAt: Date.getDate.stamp,
            // Stored by NAME, not by index. The index is a position in
            // granularEnvNames, so inserting a window shape would silently
            // re-point every preset saved before it at a different envelope.
            env:     LooperGrains.envNames[granularEnv].asString,
            followChords: granularFollowChords,
            // By name, as the window is.
            engine:  LooperGrains.engineNames[granularEngine].asString,
            groups:  granularGroups,
            reads:   LooperGrains.readsNames[granularReads].asString
        );
        LooperGrains.presetFields.do { |f|
            data[f[0]] = this.perform(f[1]).asFloat;
        };
        ^data
    }

    // The file's text: one field a line (MegaFiles.jsonText).
    presetText { |data|
        ^MegaFiles.eventText(data, LooperGrains.presetFormat, Looper.prPresetFamilies[\granular][\order])
    }

    // Fail-soft by field, reject by file — the same contract the BBCut
    // validator uses, and for the same reason: these files are hand-editable
    // and far more often STALE than corrupt. Pure, so a rejection happens
    // before any model state has been touched.
    validatePreset { |data, warnings|
        var clean, envName, envIdx;
        if(data.isKindOf(Dictionary).not) {
            warnings.add("not a preset (expected an Event)");
            ^nil
        };
        if((data[\version] ? 1).asInteger > this.presetVersion) {
            warnings.add("version " ++ data[\version] ++ " is newer than this build ("
                ++ this.presetVersion ++ ")");
            ^nil
        };
        clean = (
            version: this.presetVersion,
            name:    (data[\name] ? "").asString
        );
        LooperGrains.presetFields.do { |f|
            var key = f[0], lo = f[2], hi = f[3], default = f[4];
            var val = data[key];
            if(val.isNumber and: { val.isNaN.not }) {
                var out = val.clip(lo, hi).asFloat;
                if(out != val.asFloat) {
                    warnings.add(key.asString ++ " " ++ val ++ " -> " ++ out ++ " (range)");
                };
                clean[key] = out;
            } {
                // A missing field is the ordinary case for a preset saved by an
                // older build, so it is only worth a warning when something IS
                // there and is not a number.
                if(val.notNil) {
                    warnings.add(key.asString ++ " not a number -> " ++ default);
                };
                clean[key] = default.asFloat;
            };
        };
        // Resolve the window shape by name, case-insensitively; anything
        // unrecognised falls back to Warp1's own Hann rather than guessing.
        envName = (data[\env] ? "").asString;
        envIdx = LooperGrains.envNames.detectIndex { |n|
            n.asString.toLower == envName.toLower
        };
        if(envIdx.isNil) {
            if(envName.isEmpty.not) {
                warnings.add("unknown window '" ++ envName ++ "' -> "
                    ++ LooperGrains.envNames[0]);
            };
            envIdx = 0;
        };
        clean[\env] = envIdx;
        // Following the chords: true or false; a preset from before it had
        // none, and plays as it did then.
        clean[\followChords] = case
            { data[\followChords].isNil } { false }
            { (data[\followChords] == true) or: { data[\followChords] == false } } { data[\followChords] }
            { warnings.add("followChords " ++ data[\followChords].asCompileString ++ " is not true or false -> false"); false };
        // The engine by name; a preset from before the Clock is Cloud.
        clean[\engine] = (data[\engine] ? "").asString !? { |name|
            LooperGrains.engineNames.detectIndex { |n| n.toLower == name.toLower }
        };
        if(clean[\engine].isNil) {
            if((data[\engine] ? "").asString.isEmpty.not) {
                warnings.add("unknown engine '" ++ data[\engine] ++ "' -> " ++ LooperGrains.engineNames[0]);
            };
            clean[\engine] = 0;
        };
        clean[\groups] = case
            { data[\groups].isNil } { false }
            { (data[\groups] == true) or: { data[\groups] == false } } { data[\groups] }
            { warnings.add("groups " ++ data[\groups].asCompileString ++ " is not true or false -> false"); false };
        // What the Clock reads, by name; a preset from before it reads where
        // the loop plays, and one of the first build of Repeat (repeat: true,
        // 2026-11-28 only) repeats.
        clean[\reads] = (data[\reads] ? "").asString !? { |name|
            LooperGrains.readsNames.detectIndex { |n| n.toLower == name.toLower }
        };
        if(clean[\reads].isNil) {
            if((data[\reads] ? "").asString.isEmpty.not) {
                warnings.add("unknown reads '" ++ data[\reads] ++ "' -> " ++ LooperGrains.readsNames[0]);
            };
            clean[\reads] = if(data[\repeat] == true) { 1 } { 0 };
        };
        ^clean
    }

    // Recall. Goes through the SETTERS, never the vars, so every change reaches
    // a running granular synth and fires its own notification — which is what
    // makes the window follow a recall without this method knowing a view exists.
    applyPreset { |data|
        var warnings = List.new;
        var clean = this.validatePreset(data, warnings);
        if(clean.isNil) {
            ("Granular preset rejected — " ++ warnings.join("; ")).warn;
            ^false
        };
        LooperGrains.presetFields.do { |f|
            this.perform(f[1].asSetter, clean[f[0]]);
        };
        this.granularEnv = clean[\env];
        this.granularFollowChords = clean[\followChords];
        this.granularGroups = clean[\groups];
        this.granularReads = clean[\reads];
        // Last: a running layer changes engine with everything else set.
        this.granularEngine = clean[\engine];
        if(warnings.notEmpty) {
            ("Granular preset '" ++ clean[\name] ++ "': " ++ warnings.size
                ++ " correction(s) — " ++ warnings.join("; ")).warn;
        };
        ^true
    }

    // Granular has no flag of its own — the layer exists exactly while its synth
    // does. Expose that as a proper query so views don't have to guess.
    on { ^granularSynth.notNil }

    toggle {
        var src;
        if(granularSynth.notNil) {
            granularSynth.free; granularSynth = nil;
            "Granular off.".postln;
            looper.changed(\granular, false);
            ^this
        };
        // Refused, so the layer is still off — say so anyway, or a view that
        // optimistically flipped its indicator on the keypress stays wrong.
        src = looper.prGrainSource;
        if(src[\loopFrames] == 0) {
            "Granular: no loop recorded.".postln;
            looper.changed(\granular, false);
            ^looper.prRefused(\granular, "no loop recorded")
        };
        this.prSpawn(src);
        looper.changed(\granular, true);
    }

    // The engine: 0 Cloud, 1 Clock. A running layer changes over at once:
    // the new synth starts, the old one fades in its amp's Lag (50 ms) and goes.
    granularEngine_ { |val|
        var old;
        val = val.asInteger.clip(0, LooperGrains.engineNames.size - 1);
        if(val == granularEngine) { ^this };
        granularEngine = val;
        old = granularSynth;
        if(old.notNil) {
            old.set(\amp, 0);
            SystemClock.sched(0.08, { old.free; nil });
            this.prSpawn(looper.prGrainSource);
        };
        looper.changed(\granularEngine, granularEngine);
    }

    // The synth of the engine set, from what every control says now.
    prSpawn { |src|
        var tau = looper.prGranularTau, args, def;
        if(granularEngine == 1) { this.prSendGrid };
        def = if((granularEngine == 1) and: { headsBuf.notNil }) { \looperGrainClock } { \looperGranular };
        args = [
            \bufnum, src[\buffer].bufnum,
            \out, src[\out],
            \startFrame, src[\startFrame],
            \loopFrames, src[\loopFrames],
            \tau, tau,
            // The pulsed scan follows the ENGINE's read position (see the
            // \looperGranular graph). It therefore goes AFTER the engine in the
            // node order, to read this block's position rather than the last
            // one's, and that is still before the master, which reads the bus
            // this writes. Over a stopped loop there is no engine to follow:
            // the layer goes at the head and scans freely until spawnEngine
            // locks it.
            \phaseBus, src[\phaseBus],
            \locked, src[\engine].notNil.asInteger,
            \rate, looper.prGrainRate
        ] ++ this.args ++ this.chordArgs.flatten(1) ++ this.clockArgs;
        granularSynth = src[\engine] !? { |e| Synth.after(e, def, args) }
            ?? { Synth(def, args, src[\server]) };
        ("Granular on (" ++ LooperGrains.engineNames[granularEngine] ++ "). tau=" ++ tau.round(0.001)
            ++ " morph=" ++ granularMorph.round(0.01)
            ++ (if(src[\engine].notNil) { ", locked to the loop" } { ", free (loop stopped)" })
            ).postln;
    }

    // The grains read what the engine reads. Their synth is given the buffer,
    // its start, the loop's length and the pulse when spawned; every change of
    // those that spawns no grains synth sends them here: Record next loop's
    // swap of the two buffers (spawnEngine), multiply, undo, a take's
    // analysis, an overdub's and a reading's landing. Without it the grains
    // went on reading the old loop after a swap, in the buffer the next
    // capture then recorded into (roadmap item 20, found on the way).
    follow {
        var chords;
        granularSynth !? { |g|
            var src = looper.prGrainSource;
            chords = this.chordArgs;
            if(granularEngine == 1) { this.prSendGrid };
            g.set(*([\startFrame, src[\startFrame], \loopFrames, src[\loopFrames], \tau, looper.prGranularTau]
                ++ (src[\buffer] !? { |b| [\bufnum, b.bufnum] } ? []) ++ chords[0] ++ this.clockArgs));
            g.setn(*chords[1]);
        };
    }

    // The Clock's own args (none for Cloud): its beat (in the loop's time, so
    // it overrides Cloud's tau), the grid's offset, the group buffers, its
    // controls, Repeat with where it reads, and what the window keeps (the
    // level's make-up). After `args` in a list, so its tau and window win.
    clockArgs {
        var g;
        // (No buffers yet, a toggle racing construction: Cloud plays. The
        // Clock on buffer 0 would search a whole loop every sample.)
        if((granularEngine != 1) or: { headsBuf.isNil }) { ^[] };
        g = this.grid;
        ^[
            \tau, g[\beat], \gridOffset, g[\offset],
            \headsBuf, headsBuf !? { |b| b.bufnum } ? 0, \lensBuf, lensBuf !? { |b| b.bufnum } ? 0,
            \division, granularDivision, \groups, (granularGroups and: { g[\count] > 0 }).binaryValue,
            \scatter, granularScatter, \length, granularLength,
            \pulsar, granularPulsar, \mask, granularMask, \octave, granularOctave,
            \groupCount, g[\count],
            \reads, granularReads, \repeatBuf, repeatBuf !? { |b| b.bufnum } ? 0,
            \shuffleBuf, shuffleBuf !? { |b| b.bufnum } ? 0, \shuffleSlots, LooperSynthDefs.shuffleSlots,
            \accent, granularAccent,
            \envbuf, this.clockEnvBuf, \winPow, LooperGrains.windowPower(granularEnv)
        ]
    }

    // The Clock's window: Hann from its buffer, the others as Cloud's.
    clockEnvBuf {
        ^if(granularEnv == 0) { hannBuf !? { |b| b.bufnum } ? 0 } { this.envBuf.max(0) }
    }

    // The take's chords for the grains (granularFollowChords): [the switch
    // and the length the segments cover, as set pairs; their starts and
    // roots, as setn pairs of chordSlots values]. Unused starts lie past any
    // time. A take of fewer than two chords has none to follow (period 0).
    chordArgs {
        var lastResult = looper.lastResult;
        var segs = (lastResult !? { |r| r[\chordSegments] }) ? [];
        var period = if(segs.size < 2) { 0 } { (lastResult[\chordPeriod] ?? { lastResult[\loopDur] }) ? 0 };
        var starts = Array.fill(LooperSynthDefs.chordSlots, 1e9), roots = Array.fill(LooperSynthDefs.chordSlots, 0);
        segs.keep(LooperSynthDefs.chordSlots).do { |seg, i| starts[i] = seg[\start] ? 0; roots[i] = seg[\root] ? 0 };
        // A take of no chords: the loop's key's root in every slot, the root
        // the pulsars' tone goes to (nothing follows a period of 0).
        if(segs.isEmpty) { looper.loopKey !? { |k| k[\root] !? { |r| roots = Array.fill(LooperSynthDefs.chordSlots, r) } } };
        ^[[\follow, granularFollowChords.binaryValue, \chordPeriod, period], [\chordStarts, starts, \chordRoots, roots]]
    }

    // The grains with the chords (true) or as the loop sounds where they read
    // (false, as they always were).
    granularFollowChords_ { |flag|
        granularFollowChords = flag == true;
        granularSynth !? { |g| g.set(\follow, granularFollowChords.binaryValue) };
        looper.changed(\granularFollowChords, granularFollowChords);
    }

    // The whole granular control set as synth args, in ONE place, so a fresh
    // synth always starts from what the sliders currently say — toggling the
    // layer off and on cannot quietly reset it to defaults.
    args {
        ^[
            \morph,    granularMorph,   \amp,      granularAmp * looper.prGranularMix,
            \dust,     looper.prGrainDust,
            \pitch,    granularPitch,   \detune,   granularDetune,
            \size,     granularSize,    \density,  granularDensity,
            \sizeRand, granularSizeRand, \position, granularPosition,
            \scan,     granularScan,    \sprayMs,  granularSpray,
            \gravity,  granularGravity,
            \envbuf,   this.envBuf
        ] ++ this.sliceArgs
    }

    // The loop's notes as onset gravity reads them: the engine's slice table
    // (LooperSlices.engineArgs), and whether there is one.
    sliceArgs { ^looper.slicesPart.engineArgs.keep(4) }

    // Menu index 0 means Warp1's built-in Hann, which is the -1 sentinel rather
    // than a buffer. Falls back to it if the window buffers are not allocated
    // yet (a granular toggle racing construction).
    envBuf {
        var buf = granularEnvBufs !? { |a| a[granularEnv - 1] };
        ^if(granularEnv > 0 and: { buf.notNil }) { buf.bufnum } { -1 }
    }

    // Every granular setter does the same three things, and doing them by hand
    // ten times is ten chances to forget the notification and desync a view.
    prSetGranular { |key, val, notification|
        granularSynth !? { |syn| syn.set(key, val) };
        looper.changed(notification, val);
    }

    // Rhythm/drone meta-control: sets the base every parameter below bends.
    granularMorph_ { |val|
        granularMorph = val.clip(0, 1);
        this.prSetGranular(\morph, granularMorph, \granularMorph);
    }

    // Level of the granular layer against the engine, pre-limiter.
    // The stored level, which is what the GUI shows. What reaches the synth is
    // this times the arc's granular multiplier, so the slider keeps meaning
    // "the level at full intensity" rather than drifting under the pedal.
    granularAmp_ { |val|
        granularAmp = val.clip(0, 1);
        looper.prApplyMixes;
        looper.changed(\granularAmp, granularAmp);
    }

    // Grain transposition in semitones. The pointer is unaffected, so this
    // pitches the layer without changing how fast it reads the loop.
    granularPitch_ { |val|
        granularPitch = val.clip(-48, 48);
        this.prSetGranular(\pitch, granularPitch, \granularPitch);
    }

    // Random detune applied afresh to each grain, +/- this many semitones.
    // Small values thicken (chorus); large ones shatter the loop into confetti.
    granularDetune_ { |val|
        granularDetune = val.clip(0, 24);
        this.prSetGranular(\detune, granularDetune, \granularDetune);
    }

    // Grain length as a multiple of what morph asks for. Below ~0.2 the grains
    // stop carrying pitch and start reading as texture.
    granularSize_ { |val|
        granularSize = val.clip(0.01, 16);
        this.prSetGranular(\size, granularSize, \granularSize);
    }

    // Overlap count as a multiple of morph's. Thickness — and the CPU bill.
    granularDensity_ { |val|
        granularDensity = val.clip(0.01, 16);
        this.prSetGranular(\density, granularDensity, \granularDensity);
    }

    // Warp1's windowRandRatio: how much grain LENGTH varies grain to grain.
    // A little breaks up the comb filtering of perfectly regular overlaps.
    granularSizeRand_ { |val|
        granularSizeRand = val.clip(0, 1);
        this.prSetGranular(\sizeRand, granularSizeRand, \granularSizeRand);
    }

    // Where in the loop the grains read from, 0..1 of the loop region. At the
    // drone end (no scan) this IS the freeze point — sweep it to move the drone
    // through the recording by hand.
    granularPosition_ { |val|
        granularPosition = val.clip(0, 1);
        this.prSetGranular(\position, granularPosition, \granularPosition);
    }

    // EXTRA passes through the loop per loop duration, added to morph's own.
    // 0 leaves morph in charge; small values drift a drone; negative runs the
    // read head backwards; -1 exactly cancels a fully pulsed scan.
    granularScan_ { |val|
        granularScan = val.clip(-8, 8);
        this.prSetGranular(\scan, granularScan, \granularScan);
    }

    // Onset gravity, -1..1: toward 1 a share of the grains, as large as it,
    // reads each note's attack; toward -1 the grains read only the notes'
    // tails; 0 where they would. Cloud's (the Clock places its own).
    granularGravity_ { |val|
        granularGravity = val.clip(-1, 1);
        this.prSetGranular(\gravity, granularGravity, \granularGravity);
    }

    // Absolute per-grain position randomness in ms. Unlike morph's own jitter
    // this survives at the pulsed end, which is how you loosen a locked grid.
    granularSpray_ { |val|
        granularSpray = val.clip(0, 2000);
        this.prSetGranular(\sprayMs, granularSpray, \granularSpray);
    }

    // Grain window shape — index into LooperGrains.envNames.
    // The Clock's grains are made up by what the window keeps (winPow).
    granularEnv_ { |val|
        var args;
        granularEnv = val.asInteger.clip(0, LooperGrains.envNames.size - 1);
        args = if(granularEngine == 1) { [\envbuf, this.clockEnvBuf, \winPow, LooperGrains.windowPower(granularEnv)] }
            { [\envbuf, this.envBuf] };
        granularSynth !? { |syn| syn.set(*args) };
        looper.changed(\granularEnv, granularEnv);
    }

    // The Clock's controls. Set on Cloud too, so a switch to Clock starts from
    // them; a Cloud synth has no such controls and ignores them.

    // Grains per beat (the count's beat: an eighth in 7/8), 1/16 .. 16.
    granularDivision_ { |val|
        granularDivision = val.clip(0.0625, 16);
        this.prSetGranular(\division, granularDivision, \granularDivision);
    }

    // A grain per beat group of the reading instead of the grid. With no
    // groups to play (no reading) the grid plays.
    granularGroups_ { |flag|
        granularGroups = flag == true;
        if(granularEngine == 1) {
            granularSynth !? { |g| g.set(\groups, (granularGroups and: { this.grid[\count] > 0 }).binaryValue) };
        };
        looper.changed(\granularGroups, granularGroups);
    }

    // 0: every grain on the grid. 1: a cloud at the same mean rate.
    granularScatter_ { |val|
        granularScatter = val.clip(0, 1);
        this.prSetGranular(\scatter, granularScatter, \granularScatter);
    }

    // A grain's length as a share of its pulse: under 1 gaps, over 1 overlap.
    granularLength_ { |val|
        granularLength = val.clip(0.05, 8);
        this.prSetGranular(\length, granularLength, \granularLength);
    }

    // What the Clock's grains read (readsNames): where the loop plays,
    // Repeat, Shuffle. Shuffle chosen, again too, draws a new order (before
    // the synth reads it: the table goes first).
    granularReads_ { |val|
        granularReads = val.asInteger.clip(0, LooperGrains.readsNames.size - 1);
        if(granularReads == 2) {
            shuffleSeed = 2147483646.rand + 1;
            if(granularEngine == 1) { this.prSendRepeat };
        };
        granularSynth !? { |g| g.set(\reads, granularReads) };
        looper.changed(\granularReads, granularReads);
    }

    // The accent: 0 every grain as loud, up to 1 each group's head the loudest.
    granularAccent_ { |val|
        granularAccent = val.clip(0, 1);
        this.prSetGranular(\accent, granularAccent, \granularAccent);
    }

    // ---- Pulsars (docs/dev/microsound.md, Phase B) ----

    // 0: the grid as set. Up to 0.5 the grid doubles, on the loop's beats, to
    // 16 Hz or more; on to 1 it glides to a tone on the root of the chord the
    // loop plays now. The Clock's; Cloud keeps it for a switch.
    granularPulsar_ { |val|
        granularPulsar = val.clip(0, 1);
        this.prSetGranular(\pulsar, granularPulsar, \granularPulsar);
    }

    // Burst masking: the pulses kept in the first (1 - mask) of each beat group.
    granularMask_ { |val|
        granularMask = val.clip(0, 0.95);
        this.prSetGranular(\mask, granularMask, \granularMask);
    }

    // The tone's octave, 1..4 (2: the root between C2 and B2).
    granularOctave_ { |val|
        granularOctave = val.round(1).clip(1, 4).asInteger;
        this.prSetGranular(\octave, granularOctave, \granularOctave);
    }

    pulsarLoops_ { |n|
        pulsarLoops = n.asInteger.clip(1, 32);
        looper.changed(\pulsarLoops, pulsarLoops);
    }

    // The ramp's way from `from`: up to 1 from below the middle, down to 0
    // from the middle or above; while one runs, the other way (it turns
    // round). And how long, in seconds, for `loopSecs` a loop: the whole way
    // takes pulsarLoops loops, a part of it its share. Pure, for the tests.
    *pulsarRampPlan { |from, ramping, target, loops, loopSecs|
        var to = case
            { ramping == true } { if(target == 1) { 0 } { 1 } }
            { from < 0.5 } { 1 }
            { 0 };
        ^(to: to, dur: (to - from).abs * loops * loopSecs)
    }

    // The footswitch: start the ramp, or turn it round. The Clock's: on Cloud
    // it is refused and said, so the foot knows nothing moved.
    togglePulsarRamp {
        var plan, from, t0;
        if(granularEngine != 1) {
            "Pulsars: the engine is Cloud; they are the Clock's.".warn;
            ^looper.prRefused(\pulsarRamp, "the engine is Cloud: the pulsars are the Clock's")
        };
        if(looper.wallPeriod <= 0) {
            "Pulsars: no loop length to measure the ramp against.".warn;
            ^looper.prRefused(\pulsarRamp, "no loop length to measure it against")
        };
        plan = LooperGrains.pulsarRampPlan(granularPulsar, pulsarRamping, pulsarTarget, pulsarLoops, looper.wallPeriod);
        pulsarRoutine = looper.prStopRoutine(pulsarRoutine);
        pulsarTarget = plan[\to];
        from = granularPulsar;
        if(plan[\dur] <= 0) { ^this.prPulsarRampDone };
        pulsarRamping = true;
        looper.changed(\pulsarRamping, true);
        ("Pulsars: " ++ (if(plan[\to] == 1) { "up" } { "down" }) ++ " over " ++ plan[\dur].round(0.01) ++ " s.").postln;
        pulsarRoutine = Routine {
            t0 = SystemClock.seconds;
            while { pulsarRamping and: { granularPulsar != plan[\to] } } {
                this.granularPulsar = from.blend(plan[\to], ((SystemClock.seconds - t0) / plan[\dur]).clip(0, 1));
                30.reciprocal.wait;
            };
            this.prPulsarRampDone;
        }.play(SystemClock);
    }

    // Where a ramp ends, or is cancelled (cancelPulsarRamp): Rate stays where it got to.
    prPulsarRampDone {
        if(pulsarRamping) { pulsarRamping = false; looper.changed(\pulsarRamping, false) };
    }
    cancelPulsarRamp {
        pulsarRoutine = looper.prStopRoutine(pulsarRoutine);
        this.prPulsarRampDone;
    }
}
