// The guitar's effects before the amp, in the Live set's order: Shifter,
// Delay (with the LFO beside it), Auto Filter, PitchLoop89; Bias FX comes
// after them (docs/dev/megalooper-sa.md, Phase 2). Then the loop's: Echo,
// Saturator, Redux (Phase 3). Each is rebuilt in SC from megalooper-slave.als
// as Live plays it: most of these devices sit in racks whose macros drive
// their knobs, and Live leaves a macro-driven knob's own stored value frozen,
// so the values here are the macros' (resolved through Live's own knob
// curves, fitted from its factory racks), not the stored ones the first
// rebuild copied. The racks' other macro variations are in
// presets/sa/fx-variations.json. These are approximations of Live's devices,
// to be judged by ear; every setting a player may move is a named control in
// the table below (*params), which MegaSA keeps and the Effects tab draws.
//
// Each effect is a device of its own (docs/dev/device-chains.md): one synth per
// effect, in its chain's group, reading the chain's bus and writing it back
// with ReplaceOut, so the synths' order is the chain's. Each sits in a slot
// that cross-fades between the dry and the effected signal on its own <key>On
// control, so a footswitch never clicks. All of them run all the time; a slot
// that is off costs its CPU, and a delay that comes on has its last moments
// already in its line.
//
// The guitar's are written mono: the chain feeds Bias FX, which the Live set
// hosts mono, so where a Live device had separate left and right sides they
// are summed. Their devices hear the sum of the chain's two sides and write
// their effect to both (the types' `width`, below). The loop's are stereo, as
// the Looper's output is.
MegaSAFx {
    classvar paramList, paramIndex, typeList;

    // Chain order, and the order of the switches in the GUI.
    *guitarKeys { ^[\shifter, \delay, \filter, \pitchLoop] }
    // The loop's, after the Looper (Phase 3), in the Live set's order on its
    // "looper guitar" track.
    *loopKeys { ^[\echo, \saturator, \redux] }
    *keys { ^this.guitarKeys ++ this.loopKeys }
    // Types in no chain to begin with, offered in a chain's + menu by their
    // group (docs/dev/rc600-picks.md, Phase 4). The first one inserted has
    // its type's key as its id, as a default device has (MegaSA.prNewId), so
    // its controls' ids (sa.fxOn.eq, sa.fx.eqLow) hold from sound to sound.
    *extraKeys { ^[\eq, \compressor, \noiseGate, \freeze, \slicer, \tremolo, \octaveDown, \ringMod, \reverb, \rhythmEcho] }
    // Every type there is: the default chains' and the others.
    *typeKeys { ^this.keys ++ this.extraKeys }
    // The chains a keyed type can listen to (its Key, 1 on), in the order the
    // server runs them, but the onset kit's, which came later (2026-12-30):
    // a Key is kept in a sound by its number, so it goes last. Their busses reach its synth as \keyBuses
    // (MegaSAChain.keyBuses).
    *keyTracks { ^[\guitar, \bass, \loop, \drums, \synth, \onsetKit] }

    // What an effect is called. Megalooper's own names since release 1.0: the
    // effects were built after devices of Ableton Live and went by those
    // devices' names until then (titleBefore). The keys never changed, so
    // every MIDI map and every sound still finds its effect.
    *title { |key|
        ^(shifter: "Pitch Shift", delay: "Dual Delay", filter: "Envelope Filter", pitchLoop: "Pitch Loops",
            echo: "Tape Echo", saturator: "Drive", redux: "Crusher",
            eq: "EQ", compressor: "Compressor", noiseGate: "Noise Gate",
            freeze: "Freeze", slicer: "Slicer", tremolo: "Tremolo", octaveDown: "Octave Down", ringMod: "Ring Mod",
            reverb: "Reverb", rhythmEcho: "Rhythm Echo")[key] ?? { key.asString }
    }

    *titleBefore { |key|
        ^(shifter: "Shifter", delay: "Delay", filter: "Auto Filter", pitchLoop: "PitchLoop89",
            echo: "Echo", saturator: "Saturator", redux: "Redux")[key] ?? { key.asString }
    }

    // A device's name as megalooper gives it: its type's title, and for a
    // further one its number, "Dual Delay 2".
    *nameFor { |id, type, title|
        ^(title ?? { this.title(type) }) ++ if(id == type) { "" } { " " ++ id.asString.drop(type.asString.size) }
    }

    // A name read from a sound: the one megalooper gave the device before
    // 1.0 ("Delay", "Delay 2") becomes the one it gives now; any other name
    // is the player's own and stays.
    *nameNow { |id, type, name|
        ^if(name.notNil and: { name == this.nameFor(id, type, this.titleBefore(type)) }) { this.nameFor(id, type) } { name }
    }

    // Dry or effected, cross-faded over 30 ms. Sanitize first: an effect that
    // ever produced inf or NaN would otherwise poison the chain even switched
    // off, since the crossfade's 0 * NaN is NaN, and Bias FX after it.
    *slot { |dry, onName, wet|
        ^XFade2.ar(dry, Sanitize.ar(wet), (Lag.kr(onName.kr(0), 0.03) * 2) - 1)
    }

    // 1 once a switch is off and its slot has faded out: the Lag 80 dB down,
    // where XFade2 already passes the dry alone, to the bit. 0 again the
    // moment the switch goes on, before its fade-in has begun.
    *faded { |on| ^(on <= 0) * (Lag.kr(on, 0.03) < 1e-4) }

    // A device that has nothing to remember (a type with `sleeps`) pauses its
    // own synth once faded, so an effect switched off costs no CPU; its bus
    // then passes through untouched, as the faded slot passed it. Switching it
    // on wakes it (n_run) with its switch (MegaSADevice.switchMsgs). A device
    // that remembers the past (a delay line, a loop buffer) keeps running, so
    // it sounds on its switch as it always has.
    *sleepWhenFaded { |onName| PauseSelf.kr(this.faded(onName.kr(0))) }

    // An envelope follower with the times it is given, at control rate.
    // Amplitude.kr on an audio signal runs its attack and release one block
    // (64x) faster than asked (measured in NRT, SC 3.14.1), which left the
    // first rebuild's 250 ms release at 4 ms. The audio-rate one has the real
    // times; they are for 20 dB.
    *follow { |sig, attack, release| ^A2K.kr(Amplitude.ar(sig, attack, release)) }

    // ---- The guitar's effects -------------------------------------------

    // Live's Shifter in pitch mode, not in a rack: coarse 0, fully wet. Fine is
    // the open question. Live stores 0.496 of a -1..1 range there, most likely
    // +50 ct (or +25), and in Live it followed CC 7, the threshold knob, which
    // SA does not do (decision 2026-10-05). The first rebuild read it as 0.5 ct,
    // nearly transparent, and SA keeps that until it is set by ear.
    //
    // Two ways to shift, Mode (2026-10-15): PitchShift, and FFT,
    // PV_PitchShift on 1024-frame frames. Live's 80 ms window smeared every
    // attack over about 21 ms; measured offline on plucks, 40 ms halves that at
    // the same latency, and the FFT smears a little less again with a steadier
    // pitch, about 8 ms later.
    //
    // PitchShift with its settings exposed, to play with (the same day): its
    // window is fixed when the synth starts, so one PitchShift runs for each of
    // shifterWindows and Window crossfades to the one picked (they are cheap: a
    // delay line each). Pitch and time spread are PitchShift's pitchDispersion
    // and timeDispersion, the latter a share of the window (it may not exceed
    // it). Everything runs all the time, so every switch is a 50 ms crossfade
    // that can be made while playing.
    *shifterWindows { ^#[0.01, 0.02, 0.03, 0.04, 0.06, 0.08, 0.12, 0.2] }

    *shifter { |sig|
        var semis = (\shifterCoarse.kr(0) + (\shifterCents.kr(0.5) / 100)).clip(-24, 24);
        var ratio = semis.midiratio;
        var pitchSpread = \shifterPitchSpread.kr(0), timeSpread = \shifterTimeSpread.kr(0);
        var grain = SelectX.ar(\shifterWindow.kr(3).lag(0.05),
            this.shifterWindows.collect { |w| PitchShift.ar(sig, w, ratio, pitchSpread, timeSpread * w) });
        var fft = IFFT(PV_PitchShift(FFT(LocalBuf(1024), sig), ratio));
        var wet = SelectX.ar(\shifterMode.kr(0).lag(0.05), [grain, fft]);
        var mix = \shifterMix.kr(1);
        ^(sig * (1 - mix)) + (wet * mix)
    }

    // Live's Delay as its rack ("verstimmer", the 'long' variation) plays it:
    // taps at 1 ms and 438 ms (left and right in Live), no feedback, fully
    // wet, the time modulated by a sine whose rate the M4L LFO beside it
    // wanders (9.45 Hz, depth 57.5 %, shape Stray, smoothed). The 1 ms tap is
    // a near-dry copy; the 438 ms one an echo the modulation detunes.
    //
    // Live stores neither how far its "Time 100 %" moves the delay time (here
    // +/-0.5 %) nor the curve of its Rate knob: the LFO's 57.5 % of the
    // 0.01-40 Hz range is taken as 0.01-1.2 Hz on a log knob. The taps are
    // summed at 0.55 each, so their peaks stay under full scale into Bias FX;
    // feedback (none in the set) runs through tanh so it cannot run away. Time
    // changes glide (Lag), as Live's Repitch does. LocalIn hears the previous
    // block, so what goes round is read one block (1.3 ms) early and each
    // repeat comes back after exactly its tap's time; below a block it cannot.
    *delay { |sig|
        var rate = LFDNoise3.kr(\delayLfoHz.kr(9.448819)).range(\delayLfoMin.kr(0.01), \delayLfoMax.kr(1.176184));
        var mod = SinOsc.kr(rate) * \delayModDepth.kr(0.005);
        var timeL = Lag.kr(\delayTimeL.kr(0.001), 0.1) * (1 + mod);
        var timeR = Lag.kr(\delayTimeR.kr(0.437855), 0.1) * (1 - mod);
        var back = LocalIn.ar(2).tanh * \delayFeedback.kr(0);
        var inL = sig + back[0];
        var inR = sig + back[1];
        var near = DelayC.ar(inL, 2.7, timeL);
        var far = DelayC.ar(inR, 2.7, timeR);
        var taps = (near + far) * 0.55;
        var mix = \delayMix.kr(1) * 0.5pi;
        LocalOut.ar([DelayC.ar(inL, 2.7, (timeL - ControlDur.ir).max(0)),
            DelayC.ar(inR, 2.7, (timeR - ControlDur.ir).max(0))]);
        // The rack's Delay mixes equal-loudness (its DryWetMode 1), taken here
        // as equal power; at the set's 100 % only the taps are heard.
        ^(sig * mix.cos) + (taps * mix.sin)
    }

    // Live 12's Auto Filter as its rack "filter" plays it: the Morph type
    // (low-pass through band-pass to high-pass, 24 dB), at Morph 16 % mostly
    // low-pass, about 311 Hz, resonance 31 %, the LFO a Ramp Up at one cycle
    // per beat (Triplet 3/8) and 89 %, the envelope at +76 % (1 ms attack,
    // 250 ms release), soft clip at the output, no makeup (Live has none).
    //
    // How far Live's 100 % moves the frequency is not documented: the LFO's is
    // taken as 3 octaves each way, the envelope's as 4 octaves. Sense (how hard
    // a pick must be to reach the top) is SA's own. Not built: Live's circuits
    // (the set uses MS2), the LFO's Morph (-90 % in the set) and its stereo
    // spin.
    //
    // SA's own since 2026-12-15: a synced LFO counts in the loop's grid
    // (filterLfo), and the envelope can follow another chain (Key, as the
    // Compressor's: keySignal), the bass's picking or the drums' kick. Since
    // 2026-12-16 steps on the grid set the cutoff the two move from
    // (filterStepped), in the loop's key if asked, and three more types
    // after Morph: Vowel (filterVowel), Ladder (filterLadder, with Drive)
    // and Comb (filterComb). Like the first five, all of them run and Type
    // picks one.
    *filter { |sig, bus|
        var grid = this.gridNow;
        var lfo = this.filterLfo(grid) * (\filterLfoAmount.kr(0.89187) * 3);
        // The envelope of its key, the louder side's: at Key 0, Itself, the
        // filter's own input, as it always was. With no bus (a graph of
        // effects in one synth: nrt-chains.scd's reference) it hears itself.
        var key = if(bus.isNil) { sig } { this.keySignal(sig, bus, \filterKey.kr(0), \filterKeyFilter.kr(20000, 0.05)) };
        var level = key.asArray.collect { |k| this.follow(k, 0.001, \filterRelease.kr(0.25)) }.reduce(\max);
        var env = (level * \filterSense.kr(3)).clip(0, 1);
        // Res 0 is a plain 24 dB slope, 100 % a Q of 20 on one of the two
        // stages (both resonating would peak at Q squared, +52 dB).
        var rq = 1.414 * ((0.05 / 1.414) ** \filterRes.kr(0.307884));
        // SC's RLPF, RHPF, BPF and BRF turn unstable once freq * rq passes
        // half the sample rate. The plain stage's rq is the widest, so the
        // cutoff stays under that: about 15 kHz at 48 kHz.
        var top = ((SampleRate.ir * 0.45) / 1.414).min(18000);
        // Frequency as the steps move it (filterStepped): the envelope and
        // the LFO move the filter from there.
        var freq = (this.filterStepped(grid) * (2 ** ((env * (\filterEnvAmount.kr(0.756379) * 4)) + lfo)))
            .clip(30, top);
        var lp = RLPF.ar(RLPF.ar(sig, freq, rq), freq, 1.414);
        var bp = BPF.ar(BPF.ar(sig, freq, rq), freq, rq);
        var hp = RHPF.ar(RHPF.ar(sig, freq, rq), freq, 1.414);
        var notch = BRF.ar(BRF.ar(sig, freq, rq), freq, rq);
        var morph = SelectX.ar(\filterMorph.kr(0.1641) * 2, [lp, bp, hp]);
        var res = \filterRes.kr(0.307884);
        var wet = Select.ar(\filterType.kr(4), [lp, hp, bp, notch, morph,
            this.filterVowel(sig, freq, res), this.filterLadder(sig, freq, res), this.filterComb(sig, freq, res)]);
        // SA's own, off as in Live: brings a quiet filtered sound back
        // towards the dry level (slow followers, at most 20x).
        var makeup = ((this.follow(sig, 0.05, 0.5) / this.follow(wet, 0.05, 0.5).max(0.0001))
            .clip(1, 20)) ** \filterMakeup.kr(0);
        ^(wet * makeup).tanh * \filterOutput.kr(0).dbamp
    }

    // The Vowel type: a tenor's five formants (the classic table, as in
    // Csound's appendix), band-passes at their frequencies, widths and
    // levels. The cutoff picks the vowel, an octave each from 200 Hz: u, o,
    // a, e, i, gliding between them, so the envelope opening the filter
    // sings from u towards i and back. Res narrows the formants: 0 three
    // times as wide as a voice's, 100 % a third, each formant turned up as
    // it narrows so the level holds (a band's power goes with its width).
    // Measured 2026-12-16 (types-exp): about as loud as the Low-pass.
    *vowelTable {
        // [frequencies, levels (dB), widths (Hz)] for u, o, a, e, i: the
        // second formant rises through them, as brightness does.
        ^[
            [[350, 600, 2700, 2900, 3300], [0, -20, -17, -14, -26], [40, 60, 100, 120, 120]],
            [[400, 800, 2600, 2800, 3000], [0, -10, -12, -12, -26], [40, 80, 100, 120, 120]],
            [[650, 1080, 2650, 2900, 3250], [0, -6, -7, -8, -22], [80, 90, 120, 130, 140]],
            [[400, 1700, 2600, 3200, 3580], [0, -14, -12, -14, -20], [70, 80, 100, 120, 120]],
            [[290, 1870, 2800, 3250, 3540], [0, -15, -18, -20, -30], [40, 90, 100, 120, 120]]
        ]
    }
    *vowelGain { ^6.2 }

    // One vowel and the share of the way to the next, found once for the
    // fifteen values (LinSelectX would find them for each).
    *filterVowel { |sig, freq, res|
        var table = this.vowelTable;
        var at = (freq / 200).log2.clip(0, table.size - 1.001);
        var vowel = at.floor, share = at - vowel;
        var glide = { |values| var a = Select.kr(vowel, values); a + ((Select.kr(vowel + 1, values) - a) * share) };
        var wide = 3 ** (1 - (res * 2));
        ^(0 .. 4).collect { |k|
            var f = glide.(table.collect { |v| v[0][k] });
            var amp = glide.(table.collect { |v| v[1][k].dbamp });
            var bw = glide.(table.collect { |v| v[2][k] }) * wide;
            BPF.ar(sig, f, (bw / f).clip(0.005, 2)) * amp
        }.sum * (this.vowelGain / wide.sqrt)
    }

    // The Ladder type: a model of the transistor ladder (MoogLadder, from
    // sc3-plugins: Huovilainen's, its stages saturating as an analogue
    // ladder's do), 24 dB, Res its resonance (up to 95 % of the model's,
    // short of a steady whistle). A ladder's resonance thins its passband, by
    // 1 + k for a feedback k (four times its res): that is given back, so
    // Res rings without going quiet. Drive turns the input up into it, up to
    // 30 dB, and the output down by 27, so more drive is fatter and dirtier
    // rather than louder: 0 to 100 % within about 2 dB, and 3.5 dB on top
    // to sit with the Low-pass (types-exp, 2026-12-16). 40 % by default, the
    // peaks of a guitar's notes into its saturation.
    *filterLadder { |sig, freq, res|
        var drive = \filterDrive.kr(0.4);
        var k = res * 0.95;
        ^MoogLadder.ar(sig * (drive * 30).dbamp, freq, k) * (1 + (4 * k)) * ((drive * -27) + 3.5).dbamp
    }

    // The Comb type: a comb whose pitch is the cutoff, always on the nearest
    // note of the loop's key in its tuning (keySnapped; with no key heard,
    // the nearest semitone), up to 4 kHz, so the envelope and the LFO walk it
    // through the key's notes and the steps play a tune. A note changing
    // slides over 10 ms. Res sets how long it rings, 20 ms to 1.5 s. Its
    // level: noise comes out up to 3 dB louder than it went in, a note on
    // the comb's own pitch at most +9 dB however long it rings, which leaves
    // a guitar's notes, mostly off the comb's pitches, a few dB under the
    // Low-pass at the default Res (types-exp, 2026-12-16). A comb peaks at
    // 0 Hz as at its pitches, so what rings there, an offset or a drift, is
    // taken out below about 8 Hz.
    *filterComb { |sig, freq, res|
        var period = this.keySnapped(freq.clip(30, 4000)).reciprocal.lag(0.01);
        var decay = 0.02 * (75 ** res);
        var g = 0.001 ** (period / decay);
        var norm = ((1 - g.squared).sqrt * 1.4).min(2.8 * (1 - g));
        ^LeakDC.ar(CombC.ar(sig, 1 / 25, period, decay) * norm, 0.999)
    }

    // The Envelope Filter's LFO, -1..1, at control rate. Free (Sync 0): its
    // own oscillators at LFO Rate, from wherever they started. Synced: a
    // cycle on the loop's grid (gridCycle), so every sweep starts on its line:
    // a note value counted from bar 1, or one cycle a beat group, a bar, two
    // bars, or the whole loop. Every wave but Ramp Up starts a cycle at its
    // top, opening the filter on the line; Ramp Up starts at its bottom and
    // opens into the next one. Wander and S&H take a new value twice a cycle.
    *filterLfo { |grid|
        var sync = \filterLfoBeats.kr(1);
        var rate = \filterLfoHz.kr(1.00031);
        var free = Select.kr(\filterLfoWave.kr(4), [
            SinOsc.kr(rate),             // Sine
            LFTri.kr(rate),              // Triangle
            // Saw: a falling saw with an exponential curve, a fast drop that
            // settles, where Ramp Down falls in a straight line. The two were
            // the same wave until 2026-10-25.
            ((1 - ((LFSaw.kr(rate) + 1) * 0.5)).squared * 2) - 1,
            (LFPulse.kr(rate) * 2) - 1,  // Square
            LFSaw.kr(rate),              // Ramp Up
            LFSaw.kr(rate).neg,          // Ramp Down
            LFDNoise3.kr(rate * 2),      // Wander
            LFDNoise0.kr(rate * 2)       // S&H
        ]);
        var cyc = this.gridCycle(sync, grid);
        var p = cyc[1];
        var secs = (cyc[2] * \beatDur.kr(0.6, 0.4)).max(1e-3);
        var half = Changed.kr((cyc[0] * 2) + (p * 2).floor);
        var timed = Select.kr(\filterLfoWave.kr(4), [
            cos(2pi * p),                    // Sine
            (4 * (p - 0.5).abs) - 1,         // Triangle
            (((1 - p).squared) * 2) - 1,     // Saw
            ((p < 0.5) * 2) - 1,             // Square
            (p * 2) - 1,                     // Ramp Up
            1 - (p * 2),                     // Ramp Down
            LFDNoise3.kr(2 / secs),          // Wander
            TRand.kr(-1, 1, half)            // S&H
        ]);
        ^Select.kr(sync > 0, [free, timed])
    }

    // ---- The loop's grid ---------------------------------------------------
    // For a device that counts in the loop's bars (`followsGrid`: the
    // Envelope Filter's LFO in time). MegaSA sends every chain's group these
    // controls (gridControls) with each reading, as it sends the tempo, and a
    // device made later gets them with its phase bus (MegaSA.prPhaseMsgs).

    // The LFO Sync values past the note values: one cycle a beat group, a
    // bar, two bars, the whole loop. Above every note value, so the choices
    // stay in order (constrain, the menus).
    *gridSyncs { ^[[101, "Groups"], [102, "1 bar"], [103, "2 bars"], [104, "Loop"]] }

    // How many heads each table holds: the groups', the bars', every other
    // bar's, over one cycle of the bars.
    *gridSlots { ^[64, 32, 16] }

    // The grid of a reading, as controls (\gridGroups ... \gridOffset), in
    // quarter notes, \beatDur's unit (a reading's bpm counts quarters), from
    // bar 1 (the reading's downbeatPhase: 0 for a take):
    //   gridGroups  the heads of the beat groups (MeterAnalyzer.beatGrouping:
    //               2+2+3 in 7/8, every quarter in 4/4), then gridCycle, then
    //               1e9: one cycle of the bars (MeterAnalyzer.cycleOf: 7 7 7 8
    //               for a loop of them twice), which repeats over the loop
    //   gridBars    the bars' heads, the same way
    //   gridPairs   every other bar's head over gridPairCycle, the cycle twice
    //               when it holds an odd number of bars
    //   gridGroupCount, gridBarCount, gridPairCount: how many segments each
    //               table holds a cycle (the steps count on across cycles)
    //   gridLoop    the loop's length; gridOffset, bar 1's place in it
    // With no meter: bars of four quarters, a group a quarter, and no loop
    // length (the phase bus wraps where the loop does).
    *gridControls { |result|
        var den = 4, bars = [4], loopQ = 1e6, offsetQ = 0, unit, cycle, pairsOf, heads, groups, pairs;
        var slots = this.gridSlots;
        if(result.notNil and: { result[\denominator].notNil } and: { result[\tau].notNil }) {
            den = result[\denominator].asInteger.max(1);
            bars = MeterAnalyzer.barsOf(result);
            loopQ = bars.sum * (4 / den);
            if(((result[\loopDur] ? 0) > 0) and: { result[\downbeatPhase].notNil }) {
                offsetQ = (result[\downbeatPhase] / result[\loopDur]).mod(1) * loopQ
            };
        };
        unit = 4 / den;
        cycle = MeterAnalyzer.cycleOf(bars).keep(slots[1] - 1);
        pairsOf = if(cycle.size.odd) { cycle ++ cycle } { cycle };
        // A list of lengths as heads: 0, then each summed in, the last
        // (the cycle's length) after them, then 1e9 to `n`.
        heads = { |lens, n|
            var acc = 0, out = List.new;
            lens.keep(n - 1).do { |l| out.add(acc); acc = acc + l };
            (out ++ [lens.sum]).extend(n, 1e9).asArray
        };
        groups = cycle.collect { |b| MeterAnalyzer.beatGrouping(b, den) }.flatten * unit;
        pairs = pairsOf.clump(2).collect(_.sum) * unit;
        ^[\gridGroups, heads.(groups, slots[0]), \gridBars, heads.(cycle * unit, slots[1]),
            \gridPairs, heads.(pairs, slots[2]),
            \gridCycle, cycle.sum * unit, \gridPairCycle, pairsOf.sum * unit,
            \gridGroupCount, groups.size.min(slots[0] - 1), \gridBarCount, cycle.size.min(slots[1] - 1),
            \gridPairCount, pairs.size.min(slots[2] - 1),
            \gridLoop, loopQ, \gridOffset, offsetQ]
    }

    // Where the loop is in quarter notes from bar 1, while it moves (its
    // phase bus: seconds, read where it plays); else from the synth's own
    // start, as loopBeats counts.
    *gridBeats {
        var beatDur = \beatDur.kr(0.6, 0.4);
        var pb = \phaseBus.kr(-1);
        var pos = In.kr(pb.max(0));
        var moving = (LagUD.kr(HPZ1.kr(pos).abs > 0, 0, 0.1) > 0.1) * (pb >= 0);
        var fromLoop = ((pos / beatDur) - \gridOffset.kr(0)).wrap(0, \gridLoop.kr(1e6));
        ^Select.kr(moving, [Sweep.kr(0, beatDur.reciprocal), fromLoop])
    }

    // In heads `cycleQ` long (gridControls' tables, `count` segments a
    // cycle): the segment `pos` is in, as [which, counted from the loop's
    // start, how far into it (0..1), its length].
    *gridSegment { |pos, heads, cycleQ, count|
        var c = cycleQ.max(1e-3), x = pos.mod(c);
        var j = heads.collect { |h| x >= h }.sum - 1;
        var a = Select.kr(j, heads), len = (Select.kr(j + 1, heads) - a).max(1e-3);
        ^[((pos / c).floor * count.max(1)) + j, ((x - a) / len).clip(0, 1), len]
    }

    // The loop's grid as a graph reads it, once for all its uses there (the
    // filter's LFO and its steps): where the loop is in quarters
    // (gridBeats), and the segment it is in of the beat groups, of the bars
    // and of the pairs of bars (gridSegment).
    *gridNow {
        var d = IdentityDictionary.newFrom(this.gridControls(nil));
        var pos = this.gridBeats;
        var cycleQ = \gridCycle.kr(d[\gridCycle]);
        ^(pos: pos, cycleQ: cycleQ.max(1e-3), loopQ: \gridLoop.kr(1e6),
            groups: this.gridSegment(pos, \gridGroups.kr(d[\gridGroups]), cycleQ, \gridGroupCount.kr(d[\gridGroupCount])),
            bars: this.gridSegment(pos, \gridBars.kr(d[\gridBars]), cycleQ, \gridBarCount.kr(d[\gridBarCount])),
            pairs: this.gridSegment(pos, \gridPairs.kr(d[\gridPairs]), \gridPairCycle.kr(d[\gridPairCycle]),
                \gridPairCount.kr(d[\gridPairCount])))
    }

    // The cycle a synced LFO is in, for its Sync (`sync`: a note value in
    // quarters, or one of gridSyncs), on `grid` (gridNow): [which cycle,
    // counted over the loop, how far into it (0..1), its length in quarters].
    *gridCycle { |sync, grid|
        var g = grid ?? { this.gridNow };
        var pos = g[\pos], note = sync.clip(0.0625, 8), loopQ = g[\loopQ];
        var cycles = [
            [(pos / note).floor, (pos / note).frac, note],
            g[\groups], g[\bars], g[\pairs],
            [DC.kr(0), (pos / loopQ).clip(0, 1), loopQ]
        ];
        var which = (sync - 100).round.clip(0, 4);
        ^(0 .. 2).collect { |i| Select.kr(which, cycles.collect(_[i])) }
    }

    // Where a step sequence is, for its Sync (`sync`: a note value in
    // quarters, or Groups, 1 bar or 2 bars of gridSyncs), on `grid`
    // (gridNow): [the step, counted from the loop's start, its length in
    // quarters]. Every cycle of the bars starts a step: a note value that
    // does not fill one evenly ends its last step short (quarters in 7/8:
    // 1, 1, 1, 1/2).
    *gridStep { |sync, grid|
        var g = grid ?? { this.gridNow };
        var pos = g[\pos], cycleQ = g[\cycleQ], note = sync.clip(0.0625, 8);
        var x = pos.mod(cycleQ), n = (cycleQ / note).ceil.max(1), j = (x / note).floor.min(n - 1);
        var steps = [
            [((pos / cycleQ).floor * n) + j, ((j + 1) * note).min(cycleQ) - (j * note)]
        ] ++ [g[\groups], g[\bars], g[\pairs]].collect { |seg| [seg[0], seg[2]] };
        var which = (sync - 100).round.clip(0, 3);
        ^(0 .. 1).collect { |i| Select.kr(which, steps.collect(_[i])) }
    }

    // ---- The Envelope Filter's steps ---------------------------------------
    // (2026-12-16; roadmap item 21.4, FX sequences, for one setting.) Up to
    // 16 values, semitones off Frequency, one a step on the loop's grid
    // (gridStep: a note value, a beat group, a bar, two bars, from bar 1).
    // Steps of them play, then the first again, and every pass of the loop
    // starts at the first: the lane reads as the loop, left to right. Glide
    // slides into a step over its share of it; Step Amt scales them all;
    // In key puts the stepped cutoff on the loop key's nearest note
    // (keySnapped). The values are settings like any (filterStep1 ..16):
    // presets, Random, Reset and the AI have them; the Effects pane draws
    // them as one lane (their `lane`), and the MIDI map leaves them out.

    *filterStepSlots { ^16 }
    // The lanes the Effects pane draws (a row's `lane`): the setting that
    // says how many of a lane's values play.
    *laneCount { |lane| ^(filterSteps: \filterStepCount)[lane] }
    *laneTitle { |lane| ^(filterSteps: "Cutoff steps")[lane] ? lane.asString }
    *filterStepNames { ^(1 .. this.filterStepSlots).collect { |i| ("filterStep" ++ i).asSymbol } }
    *filterStepSyncs {
        ^[[0.25, "1/16"], [1 / 3, "1/8 T"], [0.5, "1/8"], [2 / 3, "1/4 T"], [0.75, "1/8 D"], [1, "1/4"],
            [1.5, "1/4 D"], [2, "1/2"], [4, "1/1"]] ++ this.gridSyncs.keep(3)
    }

    // The step playing (0-based) and the step's length in quarters.
    *filterStepAt { |grid|
        var st = this.gridStep(\filterStepSync.kr(101), grid);
        ^[st[0].mod(\filterStepCount.kr(16).round.clip(1, this.filterStepSlots)), st[1]]
    }

    // Frequency as the steps set it, at control rate. The step playing goes
    // to the language on every change (/megaSAFxStep, MegaSA's \fxStep),
    // for the lane's playhead.
    *filterStepped { |grid|
        var at = this.filterStepAt(grid);
        var semis = Select.kr(at[0], this.filterStepNames.collect { |n| n.kr(0) });
        var glide = \filterStepGlide.kr(0) * at[1] * \beatDur.kr(0.6, 0.4);
        // A straight slide (Lag's curve gets there in its first quarter).
        var slid = VarLag.kr(semis, glide.max(0.001), warp: \lin);
        var freq = \filterFreq.kr(311.094842) * (2 ** ((slid * \filterStepAmount.kr(1)) / 12));
        SendReply.kr(Changed.kr(at[0]) + Impulse.kr(0), '/megaSAFxStep', at[0]);
        ^Select.kr(\filterStepKey.kr(0) > 0, [freq, this.keySnapped(freq)])
    }

    // A frequency on the nearest note of the loop's key, in its tuning
    // (keyControls); with no key heard, on the nearest semitone.
    *keySnapped { |freq|
        var tune = \keyTune.kr(0);
        var r = (freq.cpsmidi - tune).round;
        ^(r + Select.kr(r.mod(12), \keySnap.kr(0 ! 12)) + tune).midicps
    }

    // The loop's key (LoopKey.keyOf's Event, nil for none) as controls,
    // which MegaSA sends with the grid: \keySnap, for each pitch class the
    // semitones to the key's nearest note (the lower on a tie), and
    // \keyTune, the key's tuning in semitones (its cents / 100).
    *keyControls { |key|
        var pcs = (key !? { |k| k[\pcs] }) ? [];
        var order = (-6 .. 6).sort { |a, b| (a.abs < b.abs) or: { (a.abs == b.abs) and: { a < b } } };
        var snap = (0 .. 11).collect { |pc|
            if(pcs.isEmpty) { 0 } { order.detect { |o| pcs.includes((pc + o).mod(12)) } }
        };
        ^[\keySnap, snap, \keyTune, ((key !? { |k| k[\cents] }) ? 0) / 100]
    }

    // PitchLoop89 as its rack ("pitchloop 7er") plays it: two voices reading
    // pieces of the last six seconds back out. The left voice reverses 289 ms
    // pieces a fifth up (+7 st, the rack's Macro 1), starting 796 ms back
    // (Macro 2) plus a sine LFO (1.98 Hz, up to 688 ms more, taken once per
    // piece); the right voice plays 289 ms pieces forwards an octave up, at
    // least 290 ms back (a pitched-up piece must not catch up with the input)
    // plus up to 33 ms at random. Both through a 50 Hz low cut and an 11 kHz
    // high cut at -5.5 dB, mixed equal-power, 37 % wet. The device's positions
    // are % of its 1.8375 s memory; here they are seconds.
    //
    // Pieces overlap twice with Hann windows, where PitchLoop89 butts them with
    // 25 ms crossfades at zero crossings, so the joins are softer. Live pans
    // the voices hard left and right into the mono Bias FX; here each comes in
    // at half, as a (L + R) / 2 fold would give. Hold, the Short and Back
    // switches and vibrato are not built.
    //
    // Each voice has what the other has: an LFO and a random distance on its
    // start (the set used the left's LFO and the right's random only, so the
    // other two start at nothing). Feedback (0 in the set) puts the two
    // voices back into the memory, after the filters and softened, so each
    // pass is shifted again. It goes one block late through a short buffer
    // of its own, as LocalIn would carry it: this effect cannot use LocalIn,
    // because the offline render (scripts/sa/nrt-chains.scd) builds one
    // SynthDef of the Delay and this, and a SynthDef has one LocalIn.
    //
    // A piece must never cross the write head. While a reversed piece plays
    // (2 * seg / ratio long), the distance behind the input grows by
    // 2 * seg * (1 + 1 / ratio); a forward one's changes by
    // 2 * seg * (1 / ratio - 1), shrinking when pitched up. The segment lengths
    // and positions are held to what keeps every piece inside the memory: six
    // seconds (PitchLoop89 has 1.84), so that low and long settings still fit.
    // At -24 st with the set's 289 ms pieces the reversed voice can reach about
    // 3 s back.
    *pitchLoop { |sig|
        // Cleared once: a LocalBuf comes from the real-time pool as whatever
        // was there, and the pieces read far back before it is first filled.
        var buf = LocalBuf(288000, 1).clear;
        var frames = BufFrames.ir(buf);
        var sr = SampleRate.ir;
        var bufDur = frames / sr;
        var write = Phasor.ar(0, 1, 0, frames);
        var mix = \pitchLoopMix.kr(0.37);
        var ratioL = \pitchLoopPitchL.kr(7).midiratio;
        var spanL = 2 * (1 + ratioL.reciprocal);
        var segL = \pitchLoopSegL.kr(0.2892).min((bufDur - 0.012) / spanL);
        var playL = segL / ratioL;
        var trigL = Impulse.ar(playL.reciprocal);
        var lfoL = ((SinOsc.kr(\pitchLoopLfoRateL.kr(1.978)) + 1) * 0.5) * \pitchLoopLfoL.kr(0.6876);
        var backL = (\pitchLoopPosL.kr(0.795768) + lfoL + TRand.ar(0, \pitchLoopRandL.kr(0), trigL))
            .clip(0.002, bufDur - (segL * spanL) - 0.01);
        var ratioR = \pitchLoopPitchR.kr(12).midiratio;
        var segR = \pitchLoopSegR.kr(0.2892)
            .min((bufDur - 0.012) / ((2 * (1 - ratioR.reciprocal).abs).max(1e-6)));
        var playR = segR / ratioR;
        var trigR = Impulse.ar(playR.reciprocal);
        // How far a forward piece closes on the input (negative: falls back).
        var drift = 2 * segR * (1 - ratioR.reciprocal);
        var lfoR = ((SinOsc.kr(\pitchLoopLfoRateR.kr(1)) + 1) * 0.5) * \pitchLoopLfoR.kr(0);
        var backR = (\pitchLoopPosR.kr(0.1302).max(drift.max(0) + 0.002) + lfoR
            + TRand.ar(0, \pitchLoopRandR.kr(0.0326), trigR))
            .min(bufDur - 0.01 - drift.neg.max(0));
        var hiCut = \pitchLoopHiCut.kr(11068);
        // The feedback's own short memory: what the voices were one block ago.
        var fbFrames = 2048;
        var fbBuf = LocalBuf(fbFrames, 1).clear;
        var fbWrite = Phasor.ar(0, 1, 0, fbFrames);
        var fed = BufRd.ar(1, fbBuf, (fbWrite - BlockSize.ir).wrap(0, fbFrames), 1, 1) * \pitchLoopFeedback.kr(0);
        var left, right, voices, wet;
        BufWr.ar(sig + fed, buf, write);
        left = GrainBuf.ar(1, trigL, playL * 2, buf, ratioL.neg,
            ((write - (backL * sr)) / frames).wrap(0, 1), 4);
        right = GrainBuf.ar(1, trigR, playR * 2, buf, ratioR,
            ((write - (backR * sr)) / frames).wrap(0, 1), 4);
        voices = LPF.ar(HPF.ar(left, 50), hiCut) + LPF.ar(HPF.ar(right, 50), hiCut);
        BufWr.ar((voices * 0.5).tanh, fbBuf, fbWrite);
        wet = voices * (0.5 * \pitchLoopOutput.kr(-5.45).dbamp);
        ^(sig * (mix * 0.5pi).cos) + (wet * (mix * 0.5pi).sin)
    }

    // ---- The loop's effects ---------------------------------------------
    // Stereo, as the Looper's output is; each effect runs per channel.

    // Live's Echo on the loop, not in a rack: Mid/Side, the mid line a dotted
    // 1/32 and the side line a dotted 1/8 at the loop's tempo, so on the mono
    // loop only the mid's slap is heard (about 68 ms at 165 BPM). Feedback
    // 16.7 %, the repeats band-limited to 520 Hz - 3.1 kHz, ducked under the
    // loop (-29 dB, 98 ms), wobble, a sine LFO on the time and the low-pass
    // (one cycle per two beats), a little reverb after the delay, the output
    // +6 dB on the wet, Dry/Wet 66 % linear. `beatDur` is one beat of the
    // loop's tempo; MegaSA sets it from every analysis, and it glides, as the
    // set's Repitch does.
    //
    // Dry/Wet is Live's linear crossfade, so with the Echo on the loop itself
    // drops to a third (Live's Output acts on the processed signal only, its
    // manual says). Not built: Live's recorded wobble curves (LFDNoise3 here),
    // the envelope half of its modulation (Env Mix 51 %), the filters'
    // resonance, the side line's +9.8 % offset; the duck is a fixed -14 dB.
    *echo { |sig|
        var beat = \beatDur.kr(0.6, 0.4);
        var times = [\echoBeatsL.kr(0.1875, 0.4), \echoBeatsR.kr(0.75, 0.4)] * beat;
        var wobble = LFDNoise3.kr([0.7, 0.9], \echoWobble.kr(0.234) * 0.0128);
        var lfo = SinOsc.kr(1 / (beat * 2), [0, 0.5pi]);
        var fb = LocalIn.ar(2);
        var duck = LagUD.kr(this.follow(sig.sum * 0.5, 0.005, 0.1) > \echoDuckThresh.kr(-29.06).dbamp,
            0.005, \echoDuckRelease.kr(0.0976));
        var ms = \echoMidSide.kr(1, 0.05);
        var x = (sig * (1 - ms)) + ([sig[0] + sig[1], sig[0] - sig[1]] * (ms * 0.5));
        var mix = \echoMix.kr(0.6587);
        var wet = DelayC.ar(x + (fb * \echoFeedback.kr(0.1667).clip(0, 0.9)), 2.5,
            times * (1 + wobble + (lfo * 0.002)));
        wet = LPF.ar(HPF.ar(wet, \echoHp.kr(520.1).clip(20, 18000)),
            (\echoLp.kr(3142.4) * (2 ** (lfo * 0.6))).clip(20, 18000));
        LocalOut.ar(wet);
        wet = (wet * (1 - ms)) + ([wet[0] + wet[1], wet[0] - wet[1]] * ms);
        wet = wet + (FreeVerb2.ar(wet[0], wet[1], 1, \echoReverbDecay.kr(0.273), 0.5)
            * \echoReverb.kr(0.198));
        wet = wet * (1 - (duck * 0.8)) * \echoOutput.kr(6.03).dbamp;
        ^(sig * (1 - mix)) + (wet * mix)
    }

    // Live's Saturator as its rack "wavetable" plays it: Medium Curve (a tanh
    // here), Drive +6.5 dB, the Color section with the lows (Amt Lo, a 250 Hz
    // shelf) +35.8 dB and a band around 108 Hz (Amt Hi) +8.6 dB, Output
    // -9.6 dB, 57 % wet. As in Live, the colour EQ is applied before the curve
    // and inverted after it, so it decides how hard each band distorts and the
    // tone stays roughly flat.
    //
    // The rack's macros as the set left them look like a press of its Rand
    // button; its own variations (loop-playback, brutal, obertöne, ...) are
    // in presets/sa/fx-variations.json. The other curves are SC stand-ins for
    // Live's; Bass Shaper and Waveshaper are not built. No oversampling.
    *saturator { |sig|
        var base = \saturatorBase.kr(35.819816, 0.05);
        var freq = \saturatorFreq.kr(108.377052, 0.05);
        var width = \saturatorWidth.kr(0.843046, 0.05);
        var depth = \saturatorDepth.kr(8.635303, 0.05);
        var mix = \saturatorMix.kr(0.566929, 0.05);
        var x = BPeakEQ.ar(BLowShelf.ar(sig, 250, 1, base), freq, width, depth)
            * \saturatorDrive.kr(6.499551, 0.05).dbamp;
        x = Select.ar(\saturatorType.kr(3), [
            x.softclip,                        // Analog Clip (stand-in)
            x.clip2(0.5pi).sin,                // Soft Sine (stand-in)
            x.softclip,                        // Bass Shaper: not built, not offered
            x.tanh,                            // Medium Curve
            x / (((x.abs ** 4) + 1) ** 0.25),  // Hard Curve (stand-in)
            x.sin,                             // Sinoid Fold (stand-in)
            x.clip2(1)                         // Digital Clip
        ]);
        x = BPeakEQ.ar(BLowShelf.ar(x, 250, 1, base.neg), freq, width, depth.neg)
            * \saturatorOutput.kr(-9.628804, 0.05).dbamp;
        ^(sig * (1 - mix)) + (x * mix)
    }

    // Live 12's Redux as its rack "redux" plays it: about 7.2 kHz with a little
    // jitter, 5 bits with DC Shift, both filters off, 80 % wet. The sample and
    // hold is on the server's sample grid, so a rate is a whole number of
    // samples per step. DC Shift is a mid-rise quantizer (floor plus half a
    // step), which puts silence at +1/(2 * steps); LeakDC, which is SA's and not
    // Live's, takes that offset out before the speakers. The filters, when on,
    // are 24 dB low-passes at half the reduced rate (pre) and at that times
    // 2^Post Freq (post): Live's own are not documented. Live's Quantizer Shape
    // (3.9 % from the macros) is not built.
    *redux { |sig|
        var rate = \reduxRate.kr(7240.085839) * (1 + LFNoise0.kr(50, \reduxJitter.kr(0.0248)));
        var preCut = (rate * 0.5).clip(20, 18000);
        var postCut = ((rate * 0.5) * (2 ** \reduxPostOctaves.kr(-2.992126))).clip(20, 18000);
        var steps = 2 ** (\reduxBits.kr(5) - 1);
        var dc = \reduxDcShift.kr(1, 0.03);
        var mix = \reduxMix.kr(0.795276);
        var pre = sig + ((LPF.ar(LPF.ar(sig, preCut), preCut) - sig) * \reduxPreFilter.kr(0, 0.03));
        var held = Latch.ar(pre, Impulse.ar(rate));
        var q = (((held * steps) + (0.5 - (0.5 * dc))).floor + (0.5 * dc)) / steps;
        q = q + ((LPF.ar(LPF.ar(q, postCut), postCut) - q) * \reduxPostFilter.kr(0, 0.03));
        ^(sig * (1 - mix)) + (LeakDC.ar(q) * mix)
    }

    // ---- Utility (docs/dev/rc600-picks.md, Phase 4b) ------------------------
    // Effects of megalooper's own, not rebuilt from Live devices: stereo, for
    // any chain, each transparent at its defaults.

    // Four bands and two cuts. A band at 0 dB passes the signal as it came;
    // a cut at the end of its knob is out, fading itself in over the last
    // stretch (the low cut from 10 Hz to 20, the high from 20 kHz to 19), so
    // the defaults are the signal itself.
    *eq { |sig|
        var lowCut = \eqLowCut.kr(10, 0.05), highCut = \eqHighCut.kr(20000, 0.05);
        var x = sig;
        x = LinXFade2.ar(x, HPF.ar(HPF.ar(x, lowCut), lowCut), (((lowCut - 10) / 10).clip(0, 1) * 2) - 1);
        x = BLowShelf.ar(x, \eqLowFreq.kr(120, 0.05), 1, \eqLowGain.kr(0, 0.05));
        x = BPeakEQ.ar(x, \eqMid1Freq.kr(500, 0.05), \eqMid1Q.kr(1, 0.05).reciprocal, \eqMid1Gain.kr(0, 0.05));
        x = BPeakEQ.ar(x, \eqMid2Freq.kr(2500, 0.05), \eqMid2Q.kr(1, 0.05).reciprocal, \eqMid2Gain.kr(0, 0.05));
        x = BHiShelf.ar(x, \eqHighFreq.kr(8000, 0.05), 1, \eqHighGain.kr(0, 0.05));
        x = LinXFade2.ar(x, LPF.ar(LPF.ar(x, highCut), highCut), (((20000 - highCut) / 1000).clip(0, 1) * 2) - 1);
        ^x * \eqOutput.kr(0, 0.05).dbamp
    }

    // What a keyed device listens to: its own input (Key 0), or another
    // chain's bus as it stands (Key 1 on, MegaSAFx.keyTracks), read with
    // InFeedback: a chain the server runs after this one (instrument, bass,
    // loop, drums, onset kit, synth, in that order) is heard from the block before, 64
    // frames late, and its own chain's bus is this device's input. Unknown
    // busses (\keyBuses not given) are its own. Then the key's high cut, out
    // at 20 kHz and fading itself in over the top kilohertz, as the EQ's is.
    *keySignal { |sig, bus, key, cut|
        var given = Select.kr(key - 1, \keyBuses.kr(-1 ! this.keyTracks.size));
        var x = Select.ar(key > 0, [sig, InFeedback.ar(Select.kr(given < 0, [given, bus]), 2)]);
        ^LinXFade2.ar(x, LPF.ar(LPF.ar(x, cut), cut), (((20000 - cut) / 1000).clip(0, 1) * 2) - 1)
    }

    // The drums' compressor's gain computer (MegaSADrumsFx.compGainDb: a soft
    // knee, then 1/ratio), on the louder side's peak of its key (keySignal),
    // so both sides move together. No look-ahead: a Limiter's would put its
    // delay on the instrument as it is played. Above full scale the output
    // bends rather than runs on (softclip, linear below 1), against a makeup
    // turned up.
    *compressor { |sig, bus|
        var key = this.keySignal(sig, bus, \compressorKey.kr(0), \compressorKeyFilter.kr(20000, 0.05));
        var peak = key.collect(_.abs).reduce(\max);
        var level = this.follow(peak, \compressorAttack.kr(0.01), \compressorRelease.kr(0.12));
        var gainDb = MegaSADrumsFx.compGainDb(level.max(1e-6).ampdb, \compressorThreshold.kr(-18, 0.05),
            \compressorRatio.kr(4, 0.05), \compressorKnee.kr(6, 0.05), \compressorMakeup.kr(0, 0.05));
        var mix = \compressorMix.kr(1, 0.05);
        var wet = ((sig * K2A.ar(gainDb.dbamp)) * 0.5).softclip * 2;
        ^(sig * (1 - mix)) + (wet * mix)
    }

    // Open above the threshold, closed once the level has fallen Hysteresis
    // below it (a Schmitt trigger, so a note dying around the threshold
    // doesn't chatter), opening in Attack and closing in Release, to Range
    // below (-80 dB: shut). The louder side decides for both.
    *noiseGate { |sig|
        var thr = \noiseGateThreshold.kr(-50, 0.05);
        var level = this.follow(sig.collect(_.abs).reduce(\max), 0.001, 0.03).max(1e-6).ampdb;
        var open = Schmidt.kr(level, thr - \noiseGateHysteresis.kr(4, 0.05), thr);
        var env = LagUD.kr(open, \noiseGateAttack.kr(0.001), \noiseGateRelease.kr(0.12));
        var floor = \noiseGateRange.kr(-80, 0.05).dbamp;
        ^sig * K2A.ar(floor + ((1 - floor) * env))
    }

    // ---- Texture (docs/dev/rc600-picks.md, Phase 4c) ------------------------

    // Holds the sound as it was when switched on, and plays it on as a drone
    // beside what is played (Dry): the spectrum's magnitudes frozen
    // (PV_MagFreeze on 2048-frame FFTs) at the frame the switch goes on, with
    // new random phases every frame (PV_Diffuser, triggered once a hop). The
    // input's own phases would make it a buzz at the frame rate once the
    // input falls silent. It does not sleep: it must hold the moment before
    // its switch. Its switch is the freeze, so a footswitch in hold mode makes
    // it last as long as the foot is down.
    *freeze { |sig|
        var on = \freezeOn.kr(0);
        var hop = Impulse.kr(SampleRate.ir / 1024);
        var frozen = sig.collect { |ch| IFFT(PV_Diffuser(PV_MagFreeze(FFT(LocalBuf(2048), ch), on), hop)) };
        frozen = LPF.ar(frozen, \freezeTone.kr(8000, 0.05));
        ^(sig * \freezeDry.kr(1, 0.05)) + (frozen * \freezeLevel.kr(-6, 0.05).dbamp * Lag.kr(on, \freezeFade.kr(0.3)))
    }

    // Slices the sound on the beat: a slice is Rate long (a share of a beat,
    // \beatDur), Duty of it open, in a pattern of eight slices, the gaps Depth
    // deep, each edge smoothed over Smooth. On the loop's grid: the beats are
    // counted from the loop's start (its phase, \phaseBus, which bar 1 beat 1
    // is the drums' too); with no loop moving, from the synth's own start.
    *slicer { |sig|
        var slices = this.loopBeats / \slicerRate.kr(0.25);
        var step = slices.floor.mod(8);
        var bit = Select.kr(\slicerPattern.kr(0), this.slicerPatterns.collect { |p| Select.kr(step, p) });
        var open = (slices.frac < \slicerDuty.kr(0.5)) * bit;
        var amp = 1 - (\slicerDepth.kr(1, 0.05) * (1 - Lag.kr(open, \slicerSmooth.kr(0.003))));
        ^sig * K2A.ar(amp)
    }

    // Beats (\beatDur long) counted from the loop's start while the loop moves
    // (its phase bus, \phaseBus), else from the synth's own start: the
    // Slicer's and the Tremolo's grid.
    *loopBeats {
        var beatDur = \beatDur.kr(0.6);
        var pb = \phaseBus.kr(-1);
        var pos = In.kr(pb.max(0));
        // Moving: the bus changes every block while the loop plays; held a
        // tenth of a second, so a block that doesn't move it changes nothing.
        var moving = (LagUD.kr(HPZ1.kr(pos).abs > 0, 0, 0.1) > 0.1) * (pb >= 0);
        ^Select.kr(moving, [Sweep.kr(0, beatDur.reciprocal), pos / beatDur])
    }

    // The level swung by an LFO, Depth deep: Rate times a second, or with
    // Sync a cycle every so much of a beat on the Slicer's grid (loopBeats),
    // in a Shape (sine, triangle, a square with its edges softened over
    // 4 ms), from full level down. The right side runs Spread of half a
    // cycle behind the left: at 100 % opposite, so the sound moves from side
    // to side.
    *tremolo { |sig|
        var sync = \tremoloSync.kr(0);
        var free = Phasor.kr(0, \tremoloRate.kr(5, 0.05) * ControlDur.ir, 0, 1);
        var phase = Select.kr(sync > 0, [free, (this.loopBeats / sync.max(1e-3)).frac]);
        var phases = [phase, (phase - (\tremoloSpread.kr(0, 0.05) * 0.5)).wrap(0, 1)];
        var shape = \tremoloShape.kr(0);
        var lfo = phases.collect { |p|
            Select.kr(shape, [0.5 + (0.5 * cos(2pi * p)), (2 * (p - 0.5).abs), Lag.kr(p < 0.5, 0.004)])
        };
        ^sig * K2A.ar(1 - (\tremoloDepth.kr(0.5, 0.05) * (1 - lfo)))
    }

    // Eight slices each: Every, On-beats, Off-beats, 3+3+2, Gallop.
    *slicerPatterns { ^[[1, 1, 1, 1, 1, 1, 1, 1], [1, 0, 1, 0, 1, 0, 1, 0], [0, 1, 0, 1, 0, 1, 0, 1],
        [1, 0, 0, 1, 0, 0, 1, 0], [1, 0, 1, 1, 1, 0, 1, 1]] }

    // An analog octave divider: the input low-passed to its fundamental
    // (Track), its zero crossings (a Schmitt trigger, against noise) flipping
    // a square wave at half its frequency, and that at the input's level,
    // filtered (Tone); the second divider an octave under that. Mono, as a
    // pedal is: one note at a time tracks best.
    *octaveDown { |sig|
        var track = \octaveDownTrack.kr(400, 0.05);
        var low = LPF.ar(LPF.ar(sig, track), track);
        var edge = Schmidt.ar(low, -0.002, 0.002);
        var one = ToggleFF.ar(edge);
        var two = ToggleFF.ar(one);
        var env = Amplitude.ar(sig, 0.005, 0.08);
        var tone = \octaveDownTone.kr(600, 0.05);
        var sub = (((one * 2) - 1) * \octaveDownLevel.kr(0, 0.05).dbamp)
            + (((two * 2) - 1) * \octaveDownTwo.kr(0, 0.05));
        sub = LPF.ar(LPF.ar(sub * env, tone), tone);
        ^(sig * \octaveDownDry.kr(1, 0.05)) + sub
    }

    // The signal times a sine at Freq, against the signal as it came (Dry/Wet),
    // the product low-passed (Tone).
    *ringMod { |sig|
        var wet = LPF.ar(sig * SinOsc.ar(\ringModFreq.kr(440, 0.05)), \ringModTone.kr(20000, 0.05));
        var mix = \ringModMix.kr(0.5, 0.05);
        ^(sig * (1 - mix)) + (wet * mix)
    }

    // ---- Space (2026-10-27) ---------------------------------------------------

    // A reverb of megalooper's own: the input pre-delayed and low-cut, four
    // allpasses (a little longer on the right) to diffuse it, then a feedback
    // delay network: eight lines (Size scales them) fed by the input and by
    // each other through a Householder matrix (each line less a quarter of
    // the eight's sum: it loses nothing, so the lines' own gains alone decide
    // the decay). Each line is low-passed (Damp: highs die sooner) and turned
    // down so the tail falls 60 dB in Decay seconds whatever its length. The
    // tail's left and right are the even and the odd lines; Dry/Wet against
    // the input. LocalIn costs a block, so each line is a block shorter.
    *reverbTimes { ^#[0.0297, 0.0371, 0.0411, 0.0437, 0.0533, 0.0599, 0.0677, 0.0743] }

    *reverb { |sig|
        var times = this.reverbTimes * \reverbSize.kr(1, 0.3);
        var decay = \reverbDecay.kr(2, 0.1).max(0.1);
        var damp = \reverbDamp.kr(6000, 0.05);
        var mix = \reverbMix.kr(0.25, 0.05);
        var x = HPF.ar(DelayC.ar(sig, 0.25, \reverbPredelay.kr(0.02, 0.05)), \reverbLowCut.kr(150, 0.05));
        var fb = LocalIn.ar(8), lines, wet;
        [0.0047, 0.0067, 0.0089, 0.0113].do { |t| x = AllpassN.ar(x, 0.02, [t, t * 1.07], 0.08) };
        lines = times.collect { |t, i|
            LPF.ar(DelayC.ar((x[i % 2] * 0.5) + fb[i], 0.2, (t - ControlDur.ir).max(0)), damp)
                * (10 ** (-3 * t / decay))
        };
        LocalOut.ar(lines - (lines.sum * 0.25));
        wet = [lines[0, 2 ..].sum, lines[1, 3 ..].sum] * this.reverbGain;
        ^(sig * (1 - mix)) + (wet * mix)
    }

    // The tail's level: steady noise comes out of it about 3 dB under what
    // went in, at the default Decay (scripts/sa/nrt-space.scd measures it).
    *reverbGain { ^0.9 }

    // ---- The Rhythm Echo (docs/dev/rhythm-echo.md; roadmap item 23, idea 4) ----

    // The take's onsets as an echo, in two ways (Mode): From the note, the
    // input convolved with the riff's rhythm (PartConv on \irBuf: taps where
    // the onsets are, timed from the first, as loud as they were played, one
    // loop long), each note coming back as a phrase from where it was played;
    // or On the grid, the last note played coming back as a grain on each of
    // the loop's own onsets as the playhead passes them (\onsetsBuf, their
    // times in the loop, rising, unused 1e9; \gainsBuf, as loud). Either for
    // Repeats loops, each at Decay against the one before: From the note by
    // taps of one line a whole loop apart, so the IR stays one loop; On the
    // grid by counting the onsets passed since the note.
    //
    // MegaSA gives them (MegaSAOnsets): the buffers, \loopDur and
    // \onsetCount over the whole loop (no loop: 0, and no echo), the take's
    // own period and its onsets in it (\patternDur, \perPattern: a
    // multiplied loop holds it more than once, and a repeat is one of it), the
    // loop's \speed (half-time: 0.5; the IR is written for it) and \irReady
    // (0 while the IR is rewritten in place: PartConv keeps its buffer's data
    // from its start). The buffers must always be
    // given: at 0 they could be a loop of minutes, which IndexInBetween
    // searches every block and PartConv would take as a minutes-long IR.
    // The echo works on the sum of the two sides and adds itself to both.
    *rhythmEchoFft { ^2048 }
    // The IR's longest, and the repeat line's: three loops of it.
    *rhythmEchoMaxLoop { ^8 }
    // PartConv's own delay, frames: the IR's taps are moved this much earlier
    // (MegaSA's IR). Measured in scripts/sa/nrt-rhythm-echo.scd: half the FFT
    // less a block (960 at 2048 and the server's 64-frame blocks).
    *rhythmEchoLatency { ^(this.rhythmEchoFft div: 2) - 64 }
    // How many of `onsets` (a buffer of rising times) the playhead at `pos`
    // has passed, and a 1 each time it passes one: when the count grows, and
    // when it wraps round the loop onto an onset at its very start (the count
    // falls to 1 or more). Shared with the Grains' Clock (its groups).
    *passedOnsets { |buf, pos, count, rate = \kr|
        var first = Index.perform(rate, buf, 0);
        var passed = (pos >= first) * (IndexInBetween.perform(rate, buf, pos).floor + 1).min(count);
        var d = HPZ1.perform(rate, passed);
        ^[passed, (d > 0) + ((d < 0) * (passed >= 1))]
    }
    *rhythmEcho { |sig|
        var x = (sig[0] + sig[1]) * 0.5;
        var loopDur = \loopDur.kr(0), count = \onsetCount.kr(0).round(1);
        var patternDur = \patternDur.kr(0), perPattern = \perPattern.kr(0).round(1).max(1);
        var speed = \speed.kr(1).abs.max(0.25);
        var has = (loopDur > 0) * (count > 0);
        var repeats = \rhythmEchoRepeats.kr(1).round(1).clip(1, 4);
        var decay = \rhythmEchoDecay.kr(-6, 0.05).dbamp;
        var level = \rhythmEchoLevel.kr(-6, 0.05).dbamp * Lag.kr(has * \irReady.kr(1), 0.05);
        var onsetsBuf = \onsetsBuf.kr(0);
        // From the note: the IR, then each repeat a whole loop later.
        var conv = PartConv.ar(x, this.rhythmEchoFft, \irBuf.kr(0));
        var line = LocalBuf(48000 * this.rhythmEchoMaxLoop * 3, 1).clear;
        var tap = DelTapWr.ar(line, conv);
        var echoA = conv + (1..3).collect { |k|
            DelTapRd.ar(line, tap, (patternDur / speed * k).min((this.rhythmEchoMaxLoop * 3) - 0.01), 1)
                * (repeats > k) * (decay ** k)
        }.sum;
        // On the grid: the notes played, on the input levelled to -1 dBFS
        // (its level held 4 s), as megalooper hears a take; a 4 s ring of it.
        var ring = LocalBuf(48000 * 4, 1).clear;
        var w = Phasor.ar(DC.ar(0), 1, 0, BufFrames.kr(ring));
        var written = BufWr.ar(x, ring, w);
        var gain = (-1.dbamp / this.follow(x, 0.001, 4).max(0.001)).min(100);
        var note = Onsets.kr(FFT(LocalBuf(512), x * K2A.ar(gain)), \rhythmEchoSense.kr(0.5));
        var lastAt = Latch.kr(A2K.kr(w), note) - (0.01 * SampleRate.ir);
        // The loop's onsets as the playhead passes them: how many it has
        // passed (none before the first), a grain each time that grows.
        var pb = \phaseBus.kr(-1);
        var pos = In.kr(pb.max(0));
        var moving = (LagUD.kr(HPZ1.kr(pos).abs > 0, 0, 0.1) > 0.1) * (pb >= 0);
        var first = Index.kr(onsetsBuf, 0);
        // 5 ms ahead: a repeat starts 10 ms before where its note was heard,
        // and Onsets hears a note 0 to 11 ms in (where its attack falls in
        // the FFT's frame), so its attack lands within about 5 ms of the onset.
        var passedHit = this.passedOnsets(onsetsBuf, (pos + 0.005).wrap(0, loopDur.max(1e-3)), count);
        var passed = passedHit[0];
        var hit = passedHit[1] * moving * has;
        var idx = (passed - 1).max(0);
        var at = Index.kr(onsetsBuf, idx);
        var gap = Select.kr((idx + 1) >= count, [Index.kr(onsetsBuf, idx + 1) - at, (loopDur - at) + first]);
        var since = PulseCount.kr(hit, note);
        var on = hit * (since <= (perPattern * repeats)) * (PulseCount.kr(note) > 0);
        var amp = Index.kr(\gainsBuf.kr(0), idx) * (decay ** ((since - 1).max(0) / perPattern).floor);
        var dur = (gap / speed * \rhythmEchoLength.kr(0.9)).clip(0.02, 0.5);
        // One voice: a repeat is at most the gap to the next onset, so they
        // never overlap. 5 ms in, so the note's attack comes back as played
        // (GrainBuf's Hann fades it in over half the grain, and takes no
        // window from a LocalBuf), 10 ms out.
        var echoB = PlayBuf.ar(1, ring, 1, on, lastAt.wrap(0, BufFrames.kr(ring)))
            * EnvGen.ar(Env([0, 1, 1, 0], [0.005, (dur - 0.015).max(0.001), 0.01]), on)
            * K2A.ar(Latch.kr(amp, hit));
        var raw = Select.ar(\rhythmEchoMode.kr(0) > 0.5, [echoA, echoB]);
        // Tone: a high cut, out of the way at its top (20 kHz), fading in over
        // the top kilohertz as the key's is (keySignal).
        var cut = \rhythmEchoTone.kr(12000, 0.05);
        var echo = LinXFade2.ar(raw, LPF.ar(raw, cut), (((20000 - cut) / 1000).clip(0, 1) * 2) - 1);
        ^sig + ((echo * K2A.ar(level)) ! 2)
    }

    // ---- The types --------------------------------------------------------
    // One row per built-in device type (docs/dev/device-chains.md, section 4.1),
    // in chain order. Each type is its effect's key; the device of that type
    // a chain starts with has the key as its id too.
    //   title, blurb  the device's name and one line on what it does
    //   track         the chain it is built for: \guitar or \loop; \any for
    //                 the types in no chain to begin with (extraKeys)
    //   group         those types' heading in the + menu
    //   width         \mono: written for one channel. Its device hears the
    //                 sum of the chain's two sides, (L + R) / 2, and writes
    //                 its effect to both; the dry path stays the two sides.
    //                 \stereo: both sides, each its own.
    //   followsTempo  it reads \beatDur, which each chain's group is sent
    //   followsPhase  it reads \phaseBus, the loop's phase bus, which each
    //                 chain's group is sent once a Looper is attached
    //   followsGrid   it reads the loop's grid (gridControls: its beat
    //                 groups and bars), which each chain's group is sent with
    //                 every reading
    //   keyed         its dsp listens to a key (keySignal): it reads
    //                 \keyBuses, the busses of keyTracks' chains, which its
    //                 synth is given as it starts
    //   sleeps        true: nothing it remembers is heard past its fade-in
    //                 (filter states, an envelope follower, an LFO's phase),
    //                 so its synth pauses itself once switched off
    //                 (sleepWhenFaded). The delays and Pitch Loops remember
    //                 seconds, the Shifter its window: they keep running.
    //   switch        its on/off control, <key>On
    //   mainKnobs     the settings a folded panel shows
    //   memBytes      { |sampleRate| } what its synth takes from the
    //                 real-time pool: its delay lines and buffers, as scsynth
    //                 allocates them (an estimate; scsynth reports nothing)
    //   latency       { |settings, sampleRate| } its delay in frames at these
    //                 settings, measured offline (device-chains.md, 13.1):
    //                 none but the Shifter's, which grows with the shift
    //   dsp           { |sig| } the effect, one of the methods above
    *types { ^typeList ?? { typeList = this.prTypeTable } }

    *type { |key| ^this.types.detect { |t| t[\key] == key } }

    *switchName { |key| ^(key ++ "On").asSymbol }

    // A delay line of `frames` as DelayC and PitchShift take it: the frames
    // and a block, rounded up to a power of two, in 32-bit floats.
    *lineBytes { |frames| ^(frames.ceil.asInteger + 64).nextPowerOfTwo * 4 }

    *prTypeTable {
        var none = { |settings, sr| 0 };
        ^[
            (key: \shifter, track: \guitar, width: \mono, followsTempo: false,
                blurb: "Shifts the instrument's pitch.",
                mainKnobs: [\shifterCoarse, \shifterCents, \shifterMix],
                dsp: { |sig| this.shifter(sig) },
                // Every window's line, and the FFT's frame and its IFFT's.
                memBytes: { |sr| this.shifterWindows.sum { |w| this.lineBytes((w * sr * 3) + 3) } + (1024 * 4 * 3) },
                // PitchShift: 2 samples unshifted; on average |ratio - 1| x half
                // the window more, sweeping within each window. FFT: a frame.
                latency: { |s, sr|
                    var ratio = ((s[\shifterCoarse] ? 0) + ((s[\shifterCents] ? 0.5) / 100)).clip(-24, 24).midiratio;
                    var w = this.shifterWindows[(s[\shifterWindow] ? 3).round.asInteger.clip(0, this.shifterWindows.size - 1)];
                    if((s[\shifterMode] ? 0) >= 0.5) { 1024 } { (2 + ((ratio - 1).abs * (w / 2) * sr)).floor.asInteger }
                }),
            (key: \delay, track: \guitar, width: \mono, followsTempo: false,
                blurb: "Two wobbling taps: a near-dry copy and a detuned echo.",
                mainKnobs: [\delayTimeR, \delayFeedback, \delayMix],
                dsp: { |sig| this.delay(sig) },
                memBytes: { |sr| this.lineBytes((2.7 * sr) + 1) * 4 },
                latency: none),
            (key: \filter, track: \guitar, width: \mono, followsTempo: true, followsPhase: true, followsGrid: true,
                sleeps: true, keyed: true,
                blurb: "A filter your picking, or another chain's, an LFO and steps on the loop's grid move.",
                mainKnobs: [\filterFreq, \filterRes, \filterEnvAmount, \filterLfoAmount],
                dsp: { |sig, bus| this.filter(sig, bus) },
                memBytes: { |sr| 0 },
                latency: none),
            (key: \pitchLoop, track: \guitar, width: \mono, followsTempo: false,
                blurb: "Two voices replaying the last seconds: one reversed a fifth up, one an octave up.",
                mainKnobs: [\pitchLoopPitchL, \pitchLoopPitchR, \pitchLoopMix],
                dsp: { |sig| this.pitchLoop(sig) },
                // Its six-second LocalBuf, the feedback's short one, and two
                // GrainBufs' 512 grains (about 96 bytes each in 3.14).
                memBytes: { |sr| (288000 * 4) + (2048 * 4) + (2 * 512 * 96) },
                latency: none),
            (key: \echo, track: \loop, width: \stereo, followsTempo: true,
                blurb: "An echo on the loop: synced Mid/Side repeats, ducked under the loop.",
                mainKnobs: [\echoBeatsL, \echoFeedback, \echoMix],
                dsp: { |sig| this.echo(sig) },
                // Two lines and FreeVerb2's own.
                memBytes: { |sr| (this.lineBytes((2.5 * sr) + 1) * 2) + 102400 },
                latency: none),
            (key: \saturator, track: \loop, width: \stereo, followsTempo: false, sleeps: true,
                blurb: "A drive with the lows driven hardest.",
                mainKnobs: [\saturatorDrive, \saturatorBase, \saturatorMix],
                dsp: { |sig| this.saturator(sig) },
                memBytes: { |sr| 0 },
                latency: none),
            (key: \redux, track: \loop, width: \stereo, followsTempo: false, sleeps: true,
                blurb: "Fewer samples, fewer bits.",
                mainKnobs: [\reduxRate, \reduxBits, \reduxMix],
                dsp: { |sig| this.redux(sig) },
                memBytes: { |sr| 0 },
                latency: none),
            (key: \eq, track: \any, group: "Utility", width: \stereo, followsTempo: false, sleeps: true,
                blurb: "Four bands and two cuts.",
                mainKnobs: [\eqLowGain, \eqMid1Gain, \eqMid2Gain, \eqHighGain],
                dsp: { |sig| this.eq(sig) },
                memBytes: { |sr| 0 },
                latency: none),
            (key: \compressor, track: \any, group: "Utility", width: \stereo, followsTempo: false, sleeps: true,
                keyed: true,
                blurb: "Evens the level out: louder than the threshold, turned down by the ratio.",
                mainKnobs: [\compressorThreshold, \compressorRatio, \compressorMakeup],
                dsp: { |sig, bus| this.compressor(sig, bus) },
                memBytes: { |sr| 0 },
                latency: none),
            (key: \noiseGate, track: \any, group: "Utility", width: \stereo, followsTempo: false, sleeps: true,
                blurb: "Shuts below the threshold: hum and hiss between notes go.",
                mainKnobs: [\noiseGateThreshold, \noiseGateRelease, \noiseGateRange],
                dsp: { |sig| this.noiseGate(sig) },
                memBytes: { |sr| 0 },
                latency: none),
            // The dry passes as it came; the drone, behind its FFT's frame,
            // is not a delay of what is played.
            (key: \freeze, track: \any, group: "Texture", width: \stereo, followsTempo: false,
                blurb: "Holds the sound as it was when switched on, as a drone under what you play.",
                mainKnobs: [\freezeLevel, \freezeFade, \freezeTone],
                dsp: { |sig| this.freeze(sig) },
                // Two LocalBufs of 2048 floats, and each FFT's and IFFT's own.
                memBytes: { |sr| 2 * 2048 * 4 * 4 },
                latency: none),
            (key: \slicer, track: \any, group: "Texture", width: \stereo, followsTempo: true, followsPhase: true,
                sleeps: true,
                blurb: "Slices the sound on the loop's beat, in a pattern.",
                mainKnobs: [\slicerRate, \slicerPattern, \slicerDepth],
                dsp: { |sig| this.slicer(sig) },
                memBytes: { |sr| 0 },
                latency: none),
            (key: \tremolo, track: \any, group: "Texture", width: \stereo, followsTempo: true, followsPhase: true,
                sleeps: true,
                blurb: "The level swung by an LFO, free or on the loop's beat; Spread moves it side to side.",
                mainKnobs: [\tremoloRate, \tremoloSync, \tremoloDepth],
                dsp: { |sig| this.tremolo(sig) },
                memBytes: { |sr| 0 },
                latency: none),
            (key: \octaveDown, track: \any, group: "Texture", width: \mono, followsTempo: false, sleeps: true,
                blurb: "An analog divider: a square wave an octave under the note, at its level.",
                mainKnobs: [\octaveDownLevel, \octaveDownTwo, \octaveDownTone],
                dsp: { |sig| this.octaveDown(sig) },
                memBytes: { |sr| 0 },
                latency: none),
            (key: \ringMod, track: \any, group: "Texture", width: \stereo, followsTempo: false, sleeps: true,
                blurb: "The sound times a sine: bells and clangs, metal from a chord.",
                mainKnobs: [\ringModFreq, \ringModMix, \ringModTone],
                dsp: { |sig| this.ringMod(sig) },
                memBytes: { |sr| 0 },
                latency: none),
            // It remembers its tail, so it keeps running: one woken from a
            // pause would play the tail it was paused in.
            (key: \reverb, track: \any, group: "Space", width: \stereo, followsTempo: false,
                blurb: "A room to a hall: the sound and its tail, falling 60 dB in Decay seconds.",
                mainKnobs: [\reverbDecay, \reverbSize, \reverbMix],
                dsp: { |sig| this.reverb(sig) },
                // The pre-delay's two lines, the eight lines at their longest
                // (Size 2) and the allpasses' eight.
                memBytes: { |sr| (this.lineBytes((0.25 * sr) + 1) * 2) + (this.lineBytes((0.2 * sr) + 1) * 8)
                    + (this.lineBytes((0.02 * sr) + 1) * 8) },
                latency: none),
            // It remembers its line and its ring, so it keeps running. It
            // reads the take's onsets (readsOnsets: MegaSA gives their buffers).
            (key: \rhythmEcho, track: \any, group: "Space", width: \stereo, followsTempo: false, followsPhase: true,
                readsOnsets: true,
                blurb: "Echoes in the loop's own rhythm: from each note, or on the riff's onsets.",
                mainKnobs: [\rhythmEchoMode, \rhythmEchoLevel, \rhythmEchoRepeats],
                dsp: { |sig| this.rhythmEcho(sig) },
                // The repeat line (three loops of the longest) and the ring,
                // 48 kHz frames as allocated; PartConv's own two FFT frames.
                memBytes: { |sr| ((48000 * this.rhythmEchoMaxLoop * 3) + (48000 * 4) + 512) * 4
                    + (this.rhythmEchoFft * 4 * 4) },
                latency: none)
        ].collect { |t|
            t.put(\title, this.title(t[\key]));
            t.put(\switch, this.switchName(t[\key]));
            t
        }
    }

    // ---- The devices' SynthDefs -------------------------------------------

    *deviceDefName { |key| ^("megaSADev" ++ key.asString.copy.put(0, key.asString[0].toUpper)).asSymbol }

    // One device of a built-in type: In from its chain's bus, its effect in
    // its slot, ReplaceOut onto the same bus, so the next device hears this
    // one's output and nothing else. A mono type hears (L + R) / 2 and writes
    // its effect to both sides, while the dry path stays the two sides as
    // they came. On the guitar chain, which is dual mono, that sum is exactly
    // the signal each effect had in the one-synth chain before the split; on a
    // stereo chain a mono device switched off leaves the stereo as it was.
    // Its dsp gets the bus too, for a keyed type's key (keySignal), which
    // reads its own chain's there. Its switch starts off, so a device made
    // without one passes its chain through. `bus` must always be given: at
    // its default, 0, it would write the interface's outputs.
    *deviceDef { |key|
        var t = this.type(key);
        ^SynthDef(this.deviceDefName(key), { |bus|
            var dry = In.ar(bus, 2);
            var sig = if(t[\width] == \mono) { (dry[0] + dry[1]) * 0.5 } { dry };
            ReplaceOut.ar(bus, this.slot(dry, t[\switch], t[\dsp].value(sig, bus)));
            if(t[\sleeps] == true) { this.sleepWhenFaded(t[\switch]) };
        })
    }

    // A device whose type this build does not know (a sound saved by a newer
    // one): it passes its chain through, so the order of the rest holds.
    *nullDef {
        ^SynthDef(\megaSADevNull, { |bus| ReplaceOut.ar(bus, In.ar(bus, 2)) })
    }

    // What feeds a chain: the hardware input, dual mono (the guitar's), or
    // another bus copied (the loop's, from the Looper's output). Each writes
    // the chain's bus first in every block, so Out overwrites it. The drums'
    // chain works on the bus its voices have written already in the block:
    // its source feeds nothing, and is there as the node the chain's first
    // device goes after.
    *sourceDefs {
        ^[
            SynthDef(\megaSAChainIn, { |in = 0, bus| Out.ar(bus, SoundIn.ar(in) ! 2) }),
            SynthDef(\megaSAChainCopy, { |in, bus| Out.ar(bus, In.ar(in, 2)) }),
            SynthDef(\megaSAChainOn, { |bus| })
        ]
    }

    *addDeviceDefs {
        this.sourceDefs.do(_.add);
        this.nullDef.add;
        this.types.do { |t| this.deviceDef(t[\key]).add };
    }

    // ---- The settings -----------------------------------------------------
    // One row per setting a player may move, in each device's panel order:
    // the effect, the control's name, the knob's label (the Live device's own
    // name), the range as a ControlSpec whose default is the control's
    // default in the DSP above (scripts/tests/test-megasa.scd checks they
    // agree), how the readout shows it (`scale` turns seconds into ms and 0..1
    // into %), `choices` for a setting picked from a list, `centered` for a
    // bipolar knob, and the tip. MegaSA keeps the values; the Effects tab
    // draws them.
    *params { ^paramList ?? { paramList = this.prParamTable } }

    *paramsOf { |key| ^this.params.select { |p| p[\fx] == key } }

    *param { |name|
        paramIndex ?? {
            paramIndex = IdentityDictionary.new;
            this.params.do { |p| paramIndex.put(p[\name], p) };
        };
        ^paramIndex[name]
    }

    // name -> default, a fresh dictionary each time.
    *defaults {
        var d = IdentityDictionary.new;
        this.params.do { |p| d.put(p[\name], p[\spec].default) };
        ^d
    }

    // The settings that do nothing while `settings` (a device's, name ->
    // value; one left out is at its default) stand, as a type's rules say:
    // the Effects editor fades them, and they still set, so a switch starts
    // from them (as the Grains pane fades what its engine does not read).
    //   filter     Morph but with Type Morph, Drive but with Type Ladder, In
    //              key with Type Comb (always in the key); the envelope's Sense, Release,
    //              Key and Key Filter at Envelope 0; Key Filter keyed by
    //              itself; the LFO's Wave, Sync and Rate at LFO Amt 0, and
    //              Rate while Sync is not Free; with every step at 0 the
    //              steps' Amt, Sync, Steps and Glide, and at Step Amt 0 the
    //              last three (In key still puts Frequency in the key)
    //   shifter    Window and the two spreads in FFT mode
    //   delay      the wobble's Rate, Min and Max at LFO > Time 0
    //   compressor Key Filter keyed by itself
    //   redux      Post Freq with Post-Filter off
    //   tremolo    Rate while Sync is not Free
    //   rhythmEcho Length and Sense from the note (they are the grid's)
    *idleSettings { |type, settings|
        var v = { |name| (settings !? { |s| s[name] }) ?? { this.param(name) !? { |p| p[\spec].default } } };
        ^(this.prIdleRules[type] !? { |f| f.(v).asSet.asArray } ? [])
    }

    *prIdleRules {
        var when = { |flag, names| if(flag) { names } { [] } };
        ^(
            filter: { |v|
                var still = this.filterStepNames.every { |n| v.(n) == 0 };
                when.(v.(\filterType) != 4, [\filterMorph])
                ++ when.(v.(\filterType) != 6, [\filterDrive])
                ++ when.(v.(\filterType) == 7, [\filterStepKey])
                ++ when.(v.(\filterEnvAmount) == 0, [\filterSense, \filterRelease, \filterKey, \filterKeyFilter])
                ++ when.(v.(\filterKey) == 0, [\filterKeyFilter])
                ++ when.(v.(\filterLfoAmount) == 0, [\filterLfoWave, \filterLfoBeats, \filterLfoHz])
                ++ when.(v.(\filterLfoBeats) > 0, [\filterLfoHz])
                ++ when.(still, [\filterStepAmount])
                ++ when.(still or: { v.(\filterStepAmount) == 0 }, [\filterStepSync, \filterStepCount, \filterStepGlide])
            },
            shifter: { |v| when.(v.(\shifterMode) >= 0.5, [\shifterWindow, \shifterPitchSpread, \shifterTimeSpread]) },
            delay: { |v| when.(v.(\delayModDepth) == 0, [\delayLfoHz, \delayLfoMin, \delayLfoMax]) },
            compressor: { |v| when.(v.(\compressorKey) == 0, [\compressorKeyFilter]) },
            redux: { |v| when.(v.(\reduxPostFilter) < 0.5, [\reduxPostOctaves]) },
            tremolo: { |v| when.(v.(\tremoloSync) > 0, [\tremoloRate]) },
            rhythmEcho: { |v| when.(v.(\rhythmEchoMode) < 0.5, [\rhythmEchoLength, \rhythmEchoSense]) }
        )
    }

    // How the Effects editor groups a type's settings, in its order: [title,
    // [names]] each, every setting but a lane's in exactly one
    // (test-fx-sections.scd); nil for a type of one short row (seven or
    // fewer), which needs no titles. The filter's Steps hold the lane's
    // count, so the lane is drawn under them.
    *sectionsOf { |type| ^this.prSections[type] }

    *prSections {
        ^(
            filter: [
                ["Filter", [\filterType, \filterFreq, \filterRes, \filterMorph, \filterDrive]],
                ["Envelope", [\filterEnvAmount, \filterSense, \filterRelease, \filterKey, \filterKeyFilter]],
                ["LFO", [\filterLfoWave, \filterLfoAmount, \filterLfoBeats, \filterLfoHz]],
                ["Steps", [\filterStepAmount, \filterStepSync, \filterStepCount, \filterStepGlide, \filterStepKey]],
                ["Out", [\filterMakeup, \filterOutput]]],
            delay: [
                ["Taps", [\delayTimeL, \delayTimeR, \delayFeedback, \delayMix]],
                ["Wobble", [\delayModDepth, \delayLfoHz, \delayLfoMin, \delayLfoMax]]],
            pitchLoop: [
                ["Left voice", [\pitchLoopPitchL, \pitchLoopPosL, \pitchLoopSegL, \pitchLoopLfoRateL, \pitchLoopLfoL, \pitchLoopRandL]],
                ["Right voice", [\pitchLoopPitchR, \pitchLoopPosR, \pitchLoopSegR, \pitchLoopLfoRateR, \pitchLoopLfoR, \pitchLoopRandR]],
                ["Mix", [\pitchLoopMix, \pitchLoopFeedback, \pitchLoopHiCut, \pitchLoopOutput]]],
            echo: [
                ["Echo", [\echoBeatsL, \echoBeatsR, \echoMidSide, \echoFeedback]],
                ["Tone", [\echoHp, \echoLp, \echoWobble]],
                ["Ducking", [\echoDuckThresh, \echoDuckRelease]],
                ["Reverb", [\echoReverb, \echoReverbDecay]],
                ["Out", [\echoOutput, \echoMix]]],
            saturator: [
                ["Drive", [\saturatorType, \saturatorDrive, \saturatorBase, \saturatorFreq, \saturatorWidth, \saturatorDepth]],
                ["Out", [\saturatorOutput, \saturatorMix]]],
            redux: [
                ["Crush", [\reduxRate, \reduxJitter, \reduxBits, \reduxDcShift]],
                ["Filters", [\reduxPreFilter, \reduxPostFilter, \reduxPostOctaves]],
                ["Out", [\reduxMix]]],
            eq: [
                ["Low", [\eqLowCut, \eqLowFreq, \eqLowGain]],
                ["Mid 1", [\eqMid1Freq, \eqMid1Gain, \eqMid1Q]],
                ["Mid 2", [\eqMid2Freq, \eqMid2Gain, \eqMid2Q]],
                ["High", [\eqHighFreq, \eqHighGain, \eqHighCut]],
                ["Out", [\eqOutput]]],
            compressor: [
                ["Compression", [\compressorThreshold, \compressorRatio, \compressorAttack, \compressorRelease, \compressorKnee]],
                ["Key", [\compressorKey, \compressorKeyFilter]],
                ["Out", [\compressorMakeup, \compressorMix]]]
        )
    }

    // A random value for a setting, as an effect's Random draws it: one of
    // its choices, or a point anywhere on its knob's travel, through the
    // spec's own curve (so an exponential knob is as likely low as high)
    // and held to its step.
    *randomValue { |p| ^if(p[\choices].notNil) { p[\choices].choose[0] } { p[\spec].map(1.0.rand) } }

    // What Random leaves where it is: the levels an effect ends on, and the
    // Auto Filter's makeup gain (up to 26 dB), so a draw changes the sound
    // and not how loud it leaves the effect; and the Compressor's and the
    // Envelope Filter's Key, which chain they listen to, the player's
    // routing rather than its sound. The
    // feedbacks stop at 90 % and are softened, so none of them can run away.
    *randomKeeps { ^#[\filterMakeup, \filterOutput, \filterKey, \pitchLoopOutput, \echoOutput, \saturatorOutput,
        \eqOutput, \compressorMakeup, \compressorKey, \noiseGateThreshold, \noiseGateRange, \freezeDry,
        \octaveDownDry] }

    // A value held to a setting's range and step, or the nearest of its
    // choices. A name that is no setting passes through.
    *constrain { |name, value|
        var p = this.param(name);
        var values;
        ^case
            { p.isNil } { value }
            { p[\choices].notNil } {
                values = p[\choices].collect { |c| c[0] };
                values[values.indexIn(value)]
            }
            { p[\spec].constrain(value) }
    }

    *prParamTable {
        var divisions = [[0.0625, "1/64"], [1 / 12, "1/32 T"], [0.09375, "1/64 D"], [0.125, "1/32"],
            [1 / 6, "1/16 T"], [0.1875, "1/32 D"], [0.25, "1/16"], [1 / 3, "1/8 T"], [0.375, "1/16 D"],
            [0.5, "1/8"], [2 / 3, "1/4 T"], [0.75, "1/8 D"], [1, "1/4"], [4 / 3, "1/2 T"],
            [1.5, "1/4 D"], [2, "1/2"]];
        ^[
            // ---- Shifter
            (fx: \shifter, name: \shifterCoarse, label: "Coarse", units: " st", centered: true,
                spec: ControlSpec(-24, 24, \lin, 1, 0),
                tip: "Pitch shift in semitones: 0 by default. 12 is an octave;\n"
                    "big upward shifts get fizzy."),
            (fx: \shifter, name: \shifterCents, label: "Fine", units: " ct", centered: true,
                spec: ControlSpec(-100, 100, \lin, 0, 0.5),
                tip: "Fine pitch in cents: 0.5 ct by default. Set it by ear."),
            (fx: \shifter, name: \shifterMode, label: "Mode",
                spec: ControlSpec(0, 1, \lin, 1, 0), choices: [[0, "PitchShift"], [1, "FFT"]],
                tip: "How it shifts. PitchShift, the default: SuperCollider's grain shifter,\n"
                    "with the three settings beside this one. FFT: a steadier pitch and a\n"
                    "little less smear on attacks, about 8 ms later; those settings don't\n"
                    "touch it. Switching crossfades, so it can be done while playing."),
            (fx: \shifter, name: \shifterWindow, label: "Window",
                spec: ControlSpec(0, 7, \lin, 1, 3),
                choices: MegaSAFx.shifterWindows.collect { |w, i| [i, (w * 1000).round.asInteger.asString ++ " ms"] },
                tip: "PitchShift's grain length: 40 ms by default. Shorter smears attacks\n"
                    "less but buzzes on low notes; longer is smoother and smears more.\n"
                    "Every length runs at once, so switching crossfades."),
            (fx: \shifter, name: \shifterPitchSpread, label: "Pitch spread", units: " %", scale: 100,
                spec: ControlSpec(0, 0.25, \lin, 0, 0),
                tip: "PitchShift's pitch dispersion: each grain's pitch off the ratio by up to\n"
                    "this much, at random. 0 by default; a little thickens, a lot warbles."),
            (fx: \shifter, name: \shifterTimeSpread, label: "Time spread", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 0),
                tip: "PitchShift's time dispersion: each grain starts up to this share of\n"
                    "the window late, at random. 0 by default; some breaks up the\n"
                    "metallic comb of evenly spaced grains, a lot smears."),
            (fx: \shifter, name: \shifterMix, label: "Dry/Wet", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 1),
                tip: "Dry against the shifted sound: 100 % by default. In between:\n"
                    "a harmony at big shifts, a chorus at small ones."),

            // ---- Delay
            (fx: \delay, name: \delayTimeL, label: "L Time", units: " ms", scale: 1000,
                spec: ControlSpec(0.001, 2.5, \exp, 0, 0.001),
                tip: "The first tap: 1 ms by default, a near-dry copy. The two taps\n"
                    "are mixed together, in the middle."),
            (fx: \delay, name: \delayTimeR, label: "R Time", units: " ms", scale: 1000,
                spec: ControlSpec(0.001, 2.5, \exp, 0, 0.437855),
                tip: "The second tap: 438 ms by default. Changes glide,\n"
                    "so the pitch bends while you turn it."),
            (fx: \delay, name: \delayFeedback, label: "Feedback", units: " %", scale: 100,
                spec: ControlSpec(0, 0.9, \lin, 0, 0),
                tip: "Each tap back into itself: 0 % by default. Stops at 90 %, and the\n"
                    "repeats are softened so they cannot run away."),
            (fx: \delay, name: \delayMix, label: "Dry/Wet", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 1),
                tip: "100 % by default: only the two taps. Lower it to keep the plain note\n"
                    "under them (an equal-loudness mix)."),
            (fx: \delay, name: \delayModDepth, label: "LFO > Time", units: " %", scale: 100,
                spec: ControlSpec(0, 0.05, 3, 0, 0.005),
                tip: "How far the wobble pulls the taps' times, opposite ways:\n"
                    "+/-0.5 % by default."),
            (fx: \delay, name: \delayLfoHz, label: "LFO Rate", units: " Hz",
                spec: ControlSpec(0.05, 40, \exp, 0, 9.448819),
                tip: "How often the wobble picks a new speed: 9.45 Hz by default.\n"
                    "The speeds are random and glide from one to the next."),
            (fx: \delay, name: \delayLfoMin, label: "Wobble Min", units: " Hz",
                spec: ControlSpec(0.01, 10, \exp, 0, 0.01),
                tip: "The slowest wobble: 0.01 Hz by default."),
            (fx: \delay, name: \delayLfoMax, label: "Wobble Max", units: " Hz",
                spec: ControlSpec(0.01, 40, \exp, 0, 1.176184),
                tip: "The fastest wobble: about 1.2 Hz by default."),

            // ---- Auto Filter
            (fx: \filter, name: \filterType, label: "Type",
                spec: ControlSpec(0, 7, \lin, 1, 4),
                choices: [[0, "Low-pass"], [1, "High-pass"], [2, "Band-pass"], [3, "Notch"], [4, "Morph"],
                    [5, "Vowel"], [6, "Ladder"], [7, "Comb"]],
                tip: "The filter's type. Morph, the default, slides from low-pass through\n"
                    "band-pass to high-pass, 24 dB per octave. Vowel: a voice's formants,\n"
                    "the cutoff singing u, o, a, e, i. Ladder: a transistor ladder's\n"
                    "low-pass, fattened by Drive. Comb: rings at the cutoff's pitch, always\n"
                    "on a note of the loop's key."),
            (fx: \filter, name: \filterFreq, label: "Frequency", units: " Hz",
                spec: ControlSpec(30, 18000, \exp, 0, 311.094842),
                tip: "Cutoff: 311 Hz by default. The envelope and the LFO move it from here."),
            (fx: \filter, name: \filterRes, label: "Res", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 0.307884),
                tip: "Resonance: 31 % by default."),
            (fx: \filter, name: \filterMorph, label: "Morph", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 0.1641),
                tip: "With Type Morph: 0 % low-pass, 50 % band-pass, 100 % high-pass.\n"
                    "16 % by default, so mostly low-pass."),
            (fx: \filter, name: \filterDrive, label: "Drive", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 0.4),
                tip: "With Type Ladder: how hard your playing drives the ladder, up to\n"
                    "30 dB, fatter and dirtier but not louder. 40 % by default."),
            (fx: \filter, name: \filterEnvAmount, label: "Envelope", units: " %", scale: 100, centered: true,
                spec: ControlSpec(-1, 1, \lin, 0, 0.756379),
                tip: "How far your picking opens the filter: +76 % by default.\n"
                    "100 % is 4 octaves."),
            (fx: \filter, name: \filterSense, label: "Sense", units: " x",
                spec: ControlSpec(0.5, 30, \exp, 0, 3),
                tip: "How hard a pick has to be to reach the top of the envelope; higher reacts\n"
                    "to softer playing."),
            (fx: \filter, name: \filterRelease, label: "Release", units: " ms", scale: 1000,
                spec: ControlSpec(0.01, 3, \exp, 0, 0.25),
                tip: "How fast the envelope lets go after a note: 250 ms by default."),
            (fx: \filter, name: \filterKey, label: "Key",
                spec: ControlSpec(0, this.keyTracks.size, \lin, 1, 0),
                choices: [[0, "Itself"], [1, "Instrument"], [2, "Instrument 2"], [3, "Loop"], [4, "Drums"], [5, "Synth"], [6, "Onset kit"]],
                tip: "Whose playing opens the filter: itself by default, or another chain as it\n"
                    "leaves its effects. Keyed by instrument 2, the bass's picking moves the\n"
                    "guitar's filter; by the drums (Key Filter about 100 Hz), it opens on the\n"
                    "kick; by the loop, it breathes with the take while you rest."),
            (fx: \filter, name: \filterKeyFilter, label: "Key Filter", units: " Hz",
                spec: ControlSpec(40, 20000, \exp, 0, 20000),
                tip: "Cuts the key above this, 24 dB an octave, so only its lows open the\n"
                    "filter: about 100 Hz leaves the kick. Out at 20 kHz, the default."),
            (fx: \filter, name: \filterLfoWave, label: "LFO Wave",
                spec: ControlSpec(0, 7, \lin, 1, 4),
                choices: [[0, "Sine"], [1, "Triangle"], [2, "Saw"], [3, "Square"], [4, "Ramp Up"],
                    [5, "Ramp Down"], [6, "Wander"], [7, "S&H"]],
                tip: "The LFO's shape: Ramp Up by default."),
            (fx: \filter, name: \filterLfoAmount, label: "LFO Amt", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 0.89187),
                tip: "How far the LFO moves the filter: 89 % by default.\n"
                    "100 % is 3 octaves each way."),
            (fx: \filter, name: \filterLfoBeats, label: "LFO Sync",
                spec: ControlSpec(0, this.gridSyncs.last[0], \lin, 0, 1),
                choices: [[0, "Free"], [0.0625, "1/64"], [1 / 12, "1/32 T"], [0.09375, "1/64 D"],
                    [0.125, "1/32"], [1 / 6, "1/16 T"], [0.1875, "1/32 D"], [0.25, "1/16"],
                    [1 / 3, "1/8 T"], [0.375, "1/16 D"],
                    [0.5, "1/8"], [2 / 3, "1/4 T"], [0.75, "1/8 D"], [1, "1/4"], [4 / 3, "1/2 T"],
                    [1.5, "1/4 D"], [2, "1/2"], [3, "1/2 D"], [4, "1/1"], [8, "2/1"]] ++ this.gridSyncs,
                tip: "One LFO cycle per this note value, counted from the loop's bar 1, so\n"
                    "every sweep starts on the beat: 1/4 by default. Groups: one a beat group\n"
                    "(2+2+3 in 7/8); 1 bar, 2 bars, Loop: one that long, uneven bars too.\n"
                    "Free runs at LFO Rate."),
            (fx: \filter, name: \filterLfoHz, label: "LFO Rate", units: " Hz",
                spec: ControlSpec(0.05, 20, \exp, 0, 1.00031),
                tip: "The LFO's speed while Sync is Free: 1 Hz by default."),
            // The steps (filterStepped): five settings, then the sixteen
            // values, which the Effects pane draws as one lane.
            (fx: \filter, name: \filterStepAmount, label: "Step Amt", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 1),
                tip: "How far the steps move the cutoff: 100 % by default, each step's own\n"
                    "value. Down to 0 fades them out. The steps all at 0, as they start,\n"
                    "move nothing."),
            (fx: \filter, name: \filterStepSync, label: "Step Sync",
                spec: ControlSpec(this.filterStepSyncs.first[0], this.filterStepSyncs.last[0], \lin, 0, 101),
                choices: this.filterStepSyncs,
                tip: "One step per this, counted from the loop's bar 1: Groups by default, a\n"
                    "step a beat group (2+2+3 in 7/8, a quarter in 4/4). 1 bar, 2 bars: one\n"
                    "that long, uneven bars too. A note value that does not fill a bar ends\n"
                    "its last step short, so every bar line starts a step."),
            (fx: \filter, name: \filterStepCount, label: "Steps",
                spec: ControlSpec(1, this.filterStepSlots, \lin, 1, this.filterStepSlots),
                tip: "How many steps play before the first again: 16 by default. Every pass\n"
                    "of the loop starts at the first, so the lane reads as the loop. 3 with\n"
                    "Groups in 7/8: the same three steps in every bar."),
            (fx: \filter, name: \filterStepGlide, label: "Glide", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 0),
                tip: "Slides into each step over this share of it: 0 by default, a jump."),
            (fx: \filter, name: \filterStepKey, label: "In key",
                spec: ControlSpec(0, 1, \lin, 1, 0), choices: [[0, "Off"], [1, "On"]],
                tip: "On: the cutoff the steps set lands on the nearest note of the loop's\n"
                    "key, in its tuning, so with Res up the filter sings the key (with no key\n"
                    "heard, the nearest semitone). The envelope and the LFO move it from\n"
                    "there: at 0 they keep it in tune. Off by default.")
        ] ++ this.filterStepNames.collect { |name, i|
            (fx: \filter, name: name, label: "Step " ++ (i + 1), units: " st", centered: true,
                lane: \filterSteps, step: i,
                spec: ControlSpec(-36, 36, \lin, 1, 0),
                tip: "Step " ++ (i + 1) ++ ": semitones off Frequency while it plays, 0 by default.")
        } ++ [
            (fx: \filter, name: \filterMakeup, label: "Makeup", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 0),
                tip: "Brings a quiet filtered sound back towards the instrument's level,\n"
                    "up to 26 dB. 0 % by default."),
            (fx: \filter, name: \filterOutput, label: "Output", units: " dB",
                spec: ControlSpec(-24, 0, \lin, 0, 0),
                tip: "Level after the soft clip: 0 dB by default, and the top,\n"
                    "since more would clip into the effects after it."),

            // ---- PitchLoop89
            (fx: \pitchLoop, name: \pitchLoopMix, label: "Dry/Wet", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 0.37),
                tip: "Your instrument against the two voices, equal-power: 37 %."),
            (fx: \pitchLoop, name: \pitchLoopPitchL, label: "Pitch L", units: " st", centered: true,
                spec: ControlSpec(-24, 24, \lin, 1, 7),
                tip: "The reversed voice's transposition: +7 st, a fifth, by default."),
            (fx: \pitchLoop, name: \pitchLoopPosL, label: "Position L", units: " ms", scale: 1000,
                spec: ControlSpec(0.01, 1.5, \exp, 0, 0.795768),
                tip: "How far behind your playing each reversed piece starts: 796 ms by\n"
                    "default. Held to what fits the 6 s memory at the pitch and segment set."),
            (fx: \pitchLoop, name: \pitchLoopSegL, label: "Segment L", units: " ms", scale: 1000,
                spec: ControlSpec(0.02, 0.9, \exp, 0, 0.2892),
                tip: "How much audio each reversed piece holds: 289 ms (15.7 %), played in\n"
                    "less as the pitch goes up."),
            (fx: \pitchLoop, name: \pitchLoopLfoRateL, label: "LFO Rate L", units: " Hz",
                spec: ControlSpec(0.01, 10, \exp, 0, 1.978),
                tip: "The sine LFO moving the reversed voice's start: 1.98 Hz."),
            (fx: \pitchLoop, name: \pitchLoopLfoL, label: "LFO Depth L", units: " ms", scale: 1000,
                spec: ControlSpec(0, 1, \lin, 0, 0.6876),
                tip: "How much further back the LFO can push each reversed piece: up to 688 ms\n"
                    "(37.8 %), taken once per piece."),
            (fx: \pitchLoop, name: \pitchLoopRandL, label: "Rand. L", units: " ms", scale: 1000,
                spec: ControlSpec(0, 0.2, \lin, 0, 0),
                tip: "A random extra distance for each reversed piece: none by default."),
            (fx: \pitchLoop, name: \pitchLoopPitchR, label: "Pitch R", units: " st", centered: true,
                spec: ControlSpec(-24, 24, \lin, 1, 12),
                tip: "The second voice, played forwards: +12 st, an octave up."),
            (fx: \pitchLoop, name: \pitchLoopPosR, label: "Position R", units: " ms", scale: 1000,
                spec: ControlSpec(0.01, 1.5, \exp, 0, 0.1302),
                tip: "How far the octave voice trails: 130 ms by default. A pitched-up\n"
                    "voice is held far enough back not to catch up (290 ms at +12)."),
            (fx: \pitchLoop, name: \pitchLoopSegR, label: "Segment R", units: " ms", scale: 1000,
                spec: ControlSpec(0.02, 0.9, \exp, 0, 0.2892),
                tip: "Audio per piece of the octave voice: 289 ms, played in half that."),
            (fx: \pitchLoop, name: \pitchLoopLfoRateR, label: "LFO Rate R", units: " Hz",
                spec: ControlSpec(0.01, 10, \exp, 0, 1),
                tip: "The sine LFO moving the octave voice's start: 1 Hz by default.\n"
                    "Heard once LFO Depth R is up."),
            (fx: \pitchLoop, name: \pitchLoopLfoR, label: "LFO Depth R", units: " ms", scale: 1000,
                spec: ControlSpec(0, 1, \lin, 0, 0),
                tip: "How much further back the LFO can push each octave piece, taken once\n"
                    "per piece: none by default."),
            (fx: \pitchLoop, name: \pitchLoopRandR, label: "Rand. R", units: " ms", scale: 1000,
                spec: ControlSpec(0, 0.2, \lin, 0, 0.0326),
                tip: "A random extra distance for each octave piece: up to 33 ms (1.8 %)."),
            (fx: \pitchLoop, name: \pitchLoopFeedback, label: "Feedback", units: " %", scale: 100,
                spec: ControlSpec(0, 0.9, \lin, 0, 0),
                tip: "The two voices back into the memory, so each pass is shifted again and\n"
                    "the sound climbs: 0 % by default. Stops at 90 %, and the returns are\n"
                    "softened so they cannot run away."),
            (fx: \pitchLoop, name: \pitchLoopHiCut, label: "Hi Cut", units: " Hz",
                spec: ControlSpec(500, 18000, \exp, 0, 11068),
                tip: "High cut on both voices: about 11 kHz by default."),
            (fx: \pitchLoop, name: \pitchLoopOutput, label: "Output", units: " dB",
                spec: ControlSpec(-36, 6, \lin, 0, -5.45),
                tip: "Level of the two voices: -5.5 dB by default."),

            // ---- Echo
            (fx: \echo, name: \echoBeatsL, label: "L Synced",
                spec: ControlSpec(0.0625, 2, \exp, 0, 0.1875), choices: divisions,
                tip: "The first line's note value at the loop's tempo: a dotted 1/32, about\n"
                    "68 ms at 165 BPM. In Mid/Side it times the middle."),
            (fx: \echo, name: \echoBeatsR, label: "R Synced",
                spec: ControlSpec(0.0625, 2, \exp, 0, 0.75), choices: divisions,
                tip: "The second line: a dotted 1/8 by default. In Mid/Side\n"
                    "it times the sides, which are silent on a mono loop."),
            (fx: \echo, name: \echoMidSide, label: "Channels",
                spec: ControlSpec(0, 1, \lin, 1, 1), choices: [[0, "Stereo"], [1, "Mid/Side"]],
                tip: "Mid/Side by default, so on the mono loop only the first line is heard,\n"
                    "in the middle. Stereo puts the two lines left and right."),
            (fx: \echo, name: \echoFeedback, label: "Feedback", units: " %", scale: 100,
                spec: ControlSpec(0, 0.9, \lin, 0, 0.1667),
                tip: "How much of each repeat comes round again: 16.7 % by default. Stops at\n"
                    "90 %: nothing in the loop catches a runaway."),
            (fx: \echo, name: \echoHp, label: "HP Freq", units: " Hz",
                spec: ControlSpec(20, 18000, \exp, 0, 520.1),
                tip: "Cuts the lows from the repeats: 520 Hz by default."),
            (fx: \echo, name: \echoLp, label: "LP Freq", units: " Hz",
                spec: ControlSpec(20, 18000, \exp, 0, 3142.4),
                tip: "Cuts the highs from the repeats: 3.1 kHz, swept by the echo's LFO."),
            (fx: \echo, name: \echoDuckThresh, label: "Duck Thr", units: " dB",
                spec: ControlSpec(-60, 0, \lin, 0, -29.06),
                tip: "While the loop is louder than this, the repeats drop by 14 dB: -29 dB by\n"
                    "default. 0 dB never ducks."),
            (fx: \echo, name: \echoDuckRelease, label: "Duck Rel", units: " ms", scale: 1000,
                spec: ControlSpec(0.02, 1.5, \exp, 0, 0.0976),
                tip: "How soon the repeats come back after the loop falls: 98 ms."),
            (fx: \echo, name: \echoReverb, label: "Reverb", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 0.198),
                tip: "The echo's own reverb on the repeats, after the delay: 19.8 %."),
            (fx: \echo, name: \echoReverbDecay, label: "Rev Decay", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 0.273),
                tip: "How long that reverb rings: 27.3 % by default."),
            (fx: \echo, name: \echoWobble, label: "Wobble", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 0.234),
                tip: "Tape-like irregularity in the time, a random one: 23.4 % by default."),
            (fx: \echo, name: \echoOutput, label: "Output", units: " dB",
                spec: ControlSpec(-24, 12, \lin, 0, 6.03),
                tip: "Gain on the repeats: +6 dB by default."),
            (fx: \echo, name: \echoMix, label: "Dry/Wet", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 0.6587),
                tip: "A linear Dry/Wet, 66 % by default: while the Tape Echo is on, the loop\n"
                    "itself drops to a third and the repeats sit on top."),

            // ---- Saturator
            (fx: \saturator, name: \saturatorType, label: "Type",
                spec: ControlSpec(0, 6, \lin, 1, 3),
                choices: [[0, "Analog Clip"], [1, "Soft Sine"], [3, "Medium"], [4, "Hard Curve"],
                    [5, "Sinoid Fold"], [6, "Digital Clip"]],
                tip: "The curve: Medium, a tanh, by default."),
            (fx: \saturator, name: \saturatorDrive, label: "Amount", units: " dB",
                spec: ControlSpec(-36, 36, \lin, 0, 6.499551),
                tip: "Gain into the curve: +6.5 dB by default."),
            (fx: \saturator, name: \saturatorBase, label: "Amt Lo", units: " dB",
                spec: ControlSpec(-36, 36, \lin, 0, 35.819816),
                tip: "How much harder the lows hit the curve: +35.8 dB by default. It is\n"
                    "taken out again after the curve, so the lows distort, not boom."),
            (fx: \saturator, name: \saturatorFreq, label: "Frequency", units: " Hz",
                spec: ControlSpec(30, 18000, \exp, 0, 108.377052),
                tip: "Centre of the Amt Hi band: 108 Hz by default."),
            (fx: \saturator, name: \saturatorWidth, label: "Width", units: " %", scale: 100,
                spec: ControlSpec(0.05, 1, \lin, 0, 0.843046),
                tip: "Width of the Amt Hi band: 84 % by default."),
            (fx: \saturator, name: \saturatorDepth, label: "Amt Hi", units: " dB",
                spec: ControlSpec(-24, 24, \lin, 0, 8.635303),
                tip: "How much harder that band hits the curve: +8.6 dB by default, taken\n"
                    "out again after it."),
            (fx: \saturator, name: \saturatorOutput, label: "Output", units: " dB",
                spec: ControlSpec(-36, 0, \lin, 0, -9.628804),
                tip: "Level after the curve: -9.6 dB by default. Turn it down as Amount\n"
                    "goes up."),
            (fx: \saturator, name: \saturatorMix, label: "Dry/Wet", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 0.566929),
                tip: "The plain loop against the saturated one: 57 % by default."),

            // ---- Redux
            (fx: \redux, name: \reduxRate, label: "Sample Rate", units: " kHz", scale: 0.001,
                spec: ControlSpec(50, 40000, \exp, 0, 7240.085839),
                tip: "How often the loop is sampled: about 7.2 kHz by default.\n"
                    "Lower is grittier."),
            (fx: \redux, name: \reduxJitter, label: "Jitter", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \amp, 0, 0.0248),
                tip: "Randomness in the sample rate: 2.5 % by default."),
            (fx: \redux, name: \reduxBits, label: "Bit Depth",
                spec: ControlSpec(1, 16, \lin, 1, 5),
                tip: "Fewer bits, coarser steps: 5 by default."),
            (fx: \redux, name: \reduxDcShift, label: "DC Shift",
                spec: ControlSpec(0, 1, \lin, 1, 1), choices: [[0, "Off"], [1, "On"]],
                tip: "On: even silence sits half a step off zero, so quiet playing buzzes\n"
                    "instead of cutting out. On by default."),
            (fx: \redux, name: \reduxPreFilter, label: "Pre-Filter",
                spec: ControlSpec(0, 1, \lin, 1, 0), choices: [[0, "Off"], [1, "On"]],
                tip: "Smooths the loop before it is sampled: less fizz and fewer stray\n"
                    "tones. Off by default."),
            (fx: \redux, name: \reduxPostFilter, label: "Post-Filter",
                spec: ControlSpec(0, 1, \lin, 1, 0), choices: [[0, "Off"], [1, "On"]],
                tip: "A low-pass after the crusher, at Post Freq. Off by default."),
            (fx: \redux, name: \reduxPostOctaves, label: "Post Freq", units: " oct", centered: true,
                spec: ControlSpec(-4, 4, \lin, 0, -2.992126),
                tip: "Where the post-filter cuts, in octaves from half the sample rate: -3 by\n"
                    "default. Heard only with Post-Filter on."),
            (fx: \redux, name: \reduxMix, label: "Dry/Wet", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 0.795276),
                tip: "The plain loop against the reduced one: 80 % by default."),

            // ---- EQ
            (fx: \eq, name: \eqLowCut, label: "Low Cut", units: " Hz",
                spec: ControlSpec(10, 1000, \exp, 0, 10),
                tip: "Cuts below this, 24 dB an octave. Out at 10 Hz, the default."),
            (fx: \eq, name: \eqLowFreq, label: "Low Freq", units: " Hz",
                spec: ControlSpec(20, 1000, \exp, 0, 120),
                tip: "Where the low shelf turns: 120 Hz by default."),
            (fx: \eq, name: \eqLowGain, label: "Low", units: " dB", centered: true,
                spec: ControlSpec(-18, 18, \lin, 0, 0),
                tip: "Everything below Low Freq, up or down: 0 dB by default."),
            (fx: \eq, name: \eqMid1Freq, label: "Mid 1 Freq", units: " Hz",
                spec: ControlSpec(60, 10000, \exp, 0, 500),
                tip: "The first middle band's centre: 500 Hz by default."),
            (fx: \eq, name: \eqMid1Gain, label: "Mid 1", units: " dB", centered: true,
                spec: ControlSpec(-18, 18, \lin, 0, 0),
                tip: "The first middle band, up or down: 0 dB by default."),
            (fx: \eq, name: \eqMid1Q, label: "Mid 1 Q",
                spec: ControlSpec(0.3, 10, \exp, 0, 1),
                tip: "How narrow the first middle band is: 1 by default, higher is narrower."),
            (fx: \eq, name: \eqMid2Freq, label: "Mid 2 Freq", units: " Hz",
                spec: ControlSpec(200, 16000, \exp, 0, 2500),
                tip: "The second middle band's centre: 2.5 kHz by default."),
            (fx: \eq, name: \eqMid2Gain, label: "Mid 2", units: " dB", centered: true,
                spec: ControlSpec(-18, 18, \lin, 0, 0),
                tip: "The second middle band, up or down: 0 dB by default."),
            (fx: \eq, name: \eqMid2Q, label: "Mid 2 Q",
                spec: ControlSpec(0.3, 10, \exp, 0, 1),
                tip: "How narrow the second middle band is: 1 by default."),
            (fx: \eq, name: \eqHighFreq, label: "High Freq", units: " Hz",
                spec: ControlSpec(1000, 16000, \exp, 0, 8000),
                tip: "Where the high shelf turns: 8 kHz by default."),
            (fx: \eq, name: \eqHighGain, label: "High", units: " dB", centered: true,
                spec: ControlSpec(-18, 18, \lin, 0, 0),
                tip: "Everything above High Freq, up or down: 0 dB by default."),
            (fx: \eq, name: \eqHighCut, label: "High Cut", units: " Hz",
                spec: ControlSpec(1000, 20000, \exp, 0, 20000),
                tip: "Cuts above this, 24 dB an octave. Out at 20 kHz, the default."),
            (fx: \eq, name: \eqOutput, label: "Output", units: " dB", centered: true,
                spec: ControlSpec(-18, 18, \lin, 0, 0),
                tip: "The level it leaves at: 0 dB by default."),

            // ---- Compressor
            (fx: \compressor, name: \compressorThreshold, label: "Threshold", units: " dB",
                spec: ControlSpec(-60, 0, \lin, 0, -18),
                tip: "Above this the level is turned down: -18 dB by default."),
            (fx: \compressor, name: \compressorRatio, label: "Ratio", units: ":1",
                spec: ControlSpec(1, 20, \exp, 0, 4),
                tip: "How hard: 4 dB over the threshold comes out 1 dB over at 4:1, the\n"
                    "default. 20:1 is nearly a limiter."),
            (fx: \compressor, name: \compressorAttack, label: "Attack", units: " ms", scale: 1000,
                spec: ControlSpec(0.0001, 0.1, \exp, 0, 0.01),
                tip: "How fast it turns down: 10 ms by default. Slower lets a pick's\n"
                    "attack through."),
            (fx: \compressor, name: \compressorRelease, label: "Release", units: " ms", scale: 1000,
                spec: ControlSpec(0.01, 1, \exp, 0, 0.12),
                tip: "How fast it lets go: 120 ms by default."),
            (fx: \compressor, name: \compressorKnee, label: "Knee", units: " dB",
                spec: ControlSpec(0, 24, \lin, 0, 6),
                tip: "How gently it starts around the threshold: 6 dB by default, 0 is a\n"
                    "hard corner."),
            (fx: \compressor, name: \compressorMakeup, label: "Makeup", units: " dB",
                spec: ControlSpec(0, 24, \lin, 0, 0),
                tip: "Gain back after it: 0 dB by default. Above full scale the output\n"
                    "bends rather than runs on."),
            (fx: \compressor, name: \compressorMix, label: "Dry/Wet", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 1),
                tip: "The signal as it came against the compressed one: all compressed by\n"
                    "default. Lower is parallel compression."),
            (fx: \compressor, name: \compressorKey, label: "Key",
                spec: ControlSpec(0, this.keyTracks.size, \lin, 1, 0),
                choices: [[0, "Itself"], [1, "Instrument"], [2, "Instrument 2"], [3, "Loop"], [4, "Drums"], [5, "Synth"], [6, "Onset kit"]],
                tip: "What turns it down: itself by default, or another chain as it leaves\n"
                    "its effects, before its fader. On instrument 2 or the loop keyed by the\n"
                    "drums, it pumps on the kick; on the loop keyed by the instrument, the\n"
                    "loop makes room while you play. Its own chain's name is itself."),
            (fx: \compressor, name: \compressorKeyFilter, label: "Key Filter", units: " Hz",
                spec: ControlSpec(40, 20000, \exp, 0, 20000),
                tip: "Cuts the key above this, 24 dB an octave, so only its lows turn it\n"
                    "down: about 100 Hz leaves the kick. Out at 20 kHz, the default."),

            // ---- Noise gate
            (fx: \noiseGate, name: \noiseGateThreshold, label: "Threshold", units: " dB",
                spec: ControlSpec(-80, 0, \lin, 0, -50),
                tip: "It opens above this: -50 dB by default. Set it just above the hum."),
            (fx: \noiseGate, name: \noiseGateHysteresis, label: "Hysteresis", units: " dB",
                spec: ControlSpec(0, 12, \lin, 0, 4),
                tip: "How far below the threshold the level must fall before it shuts: 4 dB\n"
                    "by default, so a dying note doesn't flutter."),
            (fx: \noiseGate, name: \noiseGateAttack, label: "Attack", units: " ms", scale: 1000,
                spec: ControlSpec(0.0001, 0.05, \exp, 0, 0.001),
                tip: "How fast it opens: 1 ms by default."),
            (fx: \noiseGate, name: \noiseGateRelease, label: "Release", units: " ms", scale: 1000,
                spec: ControlSpec(0.005, 2, \exp, 0, 0.12),
                tip: "How fast it shuts once the level has fallen: 120 ms by default.\n"
                    "Longer lets a note ring out."),
            (fx: \noiseGate, name: \noiseGateRange, label: "Range", units: " dB",
                spec: ControlSpec(-80, 0, \lin, 0, -80),
                tip: "How far it shuts: -80 dB by default, silent. -20 lets some through."),

            // ---- Freeze
            (fx: \freeze, name: \freezeLevel, label: "Level", units: " dB", centered: true,
                spec: ControlSpec(-24, 6, \lin, 0, -6),
                tip: "How loud the drone is: -6 dB by default."),
            (fx: \freeze, name: \freezeFade, label: "Fade In", units: " ms", scale: 1000,
                spec: ControlSpec(0.01, 4, \exp, 0, 0.3),
                tip: "How long the drone takes to swell up: 300 ms by default. It goes\n"
                    "within 30 ms when switched off."),
            (fx: \freeze, name: \freezeTone, label: "Tone", units: " Hz",
                spec: ControlSpec(500, 20000, \exp, 0, 8000),
                tip: "A low-pass on the drone: 8 kHz by default. Lower is darker."),
            (fx: \freeze, name: \freezeDry, label: "Dry", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 1),
                tip: "What you play, beside the drone: all of it by default."),

            // ---- Slicer
            (fx: \slicer, name: \slicerRate, label: "Rate",
                spec: ControlSpec(1 / 6, 1, \lin, 0, 0.25),
                choices: [[1 / 6, "1/16 T"], [0.25, "1/16"], [1 / 3, "1/8 T"], [0.5, "1/8"], [1, "1/4"]],
                tip: "How long a slice is: a 16th by default."),
            (fx: \slicer, name: \slicerPattern, label: "Pattern",
                spec: ControlSpec(0, 4, \lin, 1, 0),
                choices: [[0, "Every"], [1, "On-beats"], [2, "Off-beats"], [3, "3+3+2"], [4, "Gallop"]],
                tip: "Which of eight slices play: every one by default. 3+3+2 is a\n"
                    "tresillo."),
            (fx: \slicer, name: \slicerDuty, label: "Duty", units: " %", scale: 100,
                spec: ControlSpec(0.1, 1, \lin, 0, 0.5),
                tip: "How much of a slice is open: half by default."),
            (fx: \slicer, name: \slicerDepth, label: "Depth", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 1),
                tip: "How deep the gaps go: silent by default. Lower is a tremolo."),
            (fx: \slicer, name: \slicerSmooth, label: "Smooth", units: " ms", scale: 1000,
                spec: ControlSpec(0.001, 0.05, \exp, 0, 0.003),
                tip: "How soft each edge is: 3 ms by default. Longer is rounder."),

            // ---- Octave down
            (fx: \octaveDown, name: \octaveDownLevel, label: "Octave", units: " dB", centered: true,
                spec: ControlSpec(-24, 12, \lin, 0, 0),
                tip: "The octave below: 0 dB by default."),
            (fx: \octaveDown, name: \octaveDownTwo, label: "Two Down", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 0),
                tip: "Two octaves below, beside it: none by default."),
            (fx: \octaveDown, name: \octaveDownTone, label: "Tone", units: " Hz",
                spec: ControlSpec(100, 4000, \exp, 0, 600),
                tip: "A low-pass on the divided octave: 600 Hz by default. Higher is\n"
                    "buzzier."),
            (fx: \octaveDown, name: \octaveDownTrack, label: "Track", units: " Hz",
                spec: ControlSpec(80, 1500, \exp, 0, 400),
                tip: "What it listens to for the note: everything under 400 Hz by\n"
                    "default. Lower tracks the low notes cleaner, higher the high ones."),
            (fx: \octaveDown, name: \octaveDownDry, label: "Dry", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 1),
                tip: "The note as played, beside the octave: all of it by default."),

            // ---- Ring mod
            (fx: \ringMod, name: \ringModFreq, label: "Freq", units: " Hz",
                spec: ControlSpec(1, 5000, \exp, 0, 440),
                tip: "The sine's frequency: 440 Hz by default. Low is a tremolo,\n"
                    "high is bells."),
            (fx: \ringMod, name: \ringModMix, label: "Dry/Wet", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 0.5),
                tip: "The sound as it came against the modulated one: half by default."),
            (fx: \ringMod, name: \ringModTone, label: "Tone", units: " Hz",
                spec: ControlSpec(500, 20000, \exp, 0, 20000),
                tip: "A low-pass on the modulated sound: 20 kHz by default."),

            // ---- Tremolo
            (fx: \tremolo, name: \tremoloRate, label: "Rate", units: " Hz",
                spec: ControlSpec(0.1, 20, \exp, 0, 5),
                tip: "Swings a second: 5 by default. With Sync on a beat, it is not used."),
            (fx: \tremolo, name: \tremoloSync, label: "Sync",
                spec: ControlSpec(0, 2, \lin, 0, 0),
                choices: [[0, "Free"], [1 / 6, "1/16 T"], [0.25, "1/16"], [1 / 3, "1/8 T"], [0.5, "1/8"],
                    [2 / 3, "1/4 T"], [1, "1/4"], [2, "1/2"]],
                tip: "Free, the default: Rate sets the speed. Or a swing every so much of a beat,\n"
                    "on the loop's grid, as the Slicer counts it."),
            (fx: \tremolo, name: \tremoloDepth, label: "Depth", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 0.5),
                tip: "How far down it swings: half by default. 100 % is to silence."),
            (fx: \tremolo, name: \tremoloShape, label: "Shape",
                spec: ControlSpec(0, 2, \lin, 1, 0),
                choices: [[0, "Sine"], [1, "Triangle"], [2, "Square"]],
                tip: "The swing's shape: a sine by default. Square chops."),
            (fx: \tremolo, name: \tremoloSpread, label: "Spread", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 0),
                tip: "The right side behind the left: none by default. At 100 % they swing\n"
                    "opposite, and the sound moves from side to side."),

            // ---- Reverb
            (fx: \reverb, name: \reverbDecay, label: "Decay", units: " s",
                spec: ControlSpec(0.2, 20, \exp, 0, 2),
                tip: "How long the tail takes to fall 60 dB: 2 s by default."),
            (fx: \reverb, name: \reverbSize, label: "Size", units: " %", scale: 100,
                spec: ControlSpec(0.3, 2, \exp, 0, 1),
                tip: "How big the space sounds: 100 % by default. Small is a room, big a hall."),
            (fx: \reverb, name: \reverbDamp, label: "Damp", units: " Hz",
                spec: ControlSpec(500, 20000, \exp, 0, 6000),
                tip: "Above this the tail dies sooner: 6 kHz by default. Lower is darker."),
            (fx: \reverb, name: \reverbPredelay, label: "Pre-delay", units: " ms", scale: 1000,
                spec: ControlSpec(0, 0.2, \lin, 0, 0.02),
                tip: "How long before the tail starts: 20 ms by default."),
            (fx: \reverb, name: \reverbLowCut, label: "Low Cut", units: " Hz",
                spec: ControlSpec(20, 1000, \exp, 0, 150),
                tip: "What goes into the tail, cut below this: 150 Hz by default, so the\n"
                    "lows stay clear."),
            (fx: \reverb, name: \reverbMix, label: "Dry/Wet", units: " %", scale: 100,
                spec: ControlSpec(0, 1, \lin, 0, 0.25),
                tip: "The sound as it came against the reverb: a quarter wet by default."),

            // ---- Rhythm Echo
            (fx: \rhythmEcho, name: \rhythmEchoMode, label: "Mode",
                spec: ControlSpec(0, 1, \lin, 1, 0),
                choices: [[0, "From the note"], [1, "On the grid"]],
                tip: "From the note (the default): every note comes back as the riff's rhythm, starting\n"
                    "where you played it. On the grid: your last note comes back on the loop's own\n"
                    "onsets, in time with the riff."),
            (fx: \rhythmEcho, name: \rhythmEchoLevel, label: "Level", units: " dB", centered: true,
                spec: ControlSpec(-40, 6, \lin, 0, -6),
                tip: "The echo against the sound as it came, which passes untouched: -6 dB by default."),
            (fx: \rhythmEcho, name: \rhythmEchoRepeats, label: "Repeats",
                spec: ControlSpec(1, 4, \lin, 1, 1),
                tip: "How many loops of the riff's rhythm come back after a note: one by default."),
            (fx: \rhythmEcho, name: \rhythmEchoDecay, label: "Decay", units: " dB",
                spec: ControlSpec(-24, 0, \lin, 0, -6),
                tip: "Each repeat against the one before: -6 dB by default."),
            (fx: \rhythmEcho, name: \rhythmEchoLength, label: "Length", units: " %", scale: 100,
                spec: ControlSpec(0.1, 1, \lin, 0, 0.9),
                tip: "On the grid: how much of the gap to the next onset a repeat of your note fills,\n"
                    "at most half a second. 90 % by default; short is a stutter."),
            (fx: \rhythmEcho, name: \rhythmEchoSense, label: "Sense",
                spec: ControlSpec(0.1, 1, \lin, 0, 0.5),
                tip: "On the grid: how hard a note must start to count as a new one (the onset\n"
                    "threshold, on your playing levelled as megalooper levels a take). Lower hears more."),
            (fx: \rhythmEcho, name: \rhythmEchoTone, label: "Tone", units: " Hz",
                spec: ControlSpec(500, 20000, \exp, 0, 12000),
                tip: "Cuts the echo above this: 12 kHz by default. Lower is darker.")
        ]
    }
}
