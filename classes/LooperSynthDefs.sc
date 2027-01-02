// megalooper — the Looper's sound, as graphs: every SynthDef a Looper plays,
// and the pieces they share. Pure class methods: they build with no server and
// no Looper, so an offline render (scripts/sa/nrt-*.scd, replay-session.scd,
// strength-check.scd) builds exactly what a take plays. Until 2026-11-08 these
// were the Looper's own (docs/dev/architecture.md 3.3 and 5, step 8); the
// Looper's loadSynthDefs asks for them here.
//
// test-source-guards.scd holds the shared pieces to one definition each (the
// onset chain, its strength and report, the tap gain, the input), and
// test-synthdefs.scd builds every def and checks its controls.
LooperSynthDefs {

    // ---- SynthDef graph pieces ------------------------------------------
    //
    // Shared by several defs below. They are called from INSIDE a graph
    // function, so the UGens they create — LocalBuf included — land in the
    // def being built.

    // The onset-detection chain, in ONE place.
    //
    // Four defs need it: both recorders, the analysis monitor that drives the
    // tuning lamp, and the overdub analyser. Each used to carry its own copy,
    // with a comment asking whoever edited one to remember the others. That
    // mattered more than it sounds — if the monitor detects differently from
    // the recorder then the lamp lies about what a take will actually detect,
    // and onset quality is the limiting factor on meter detection.
    //
    // threshold (default 0.5) + mingap 20 (~107 ms): the old 0.3 /
    // default-gap detection admitted near-silent ghost onsets and sub-100 ms
    // double-triggers on percussive guitar, which threw off the meter grid fit
    // (a straight 4/4 take mis-detected as 7/8). Validated offline against the
    // training-data loops — see scripts/eval_meter_analyzer.scd. The threshold
    // is an ARGUMENT so it can be tuned live against the input; mingap stays
    // fixed because Onsets sizes internal state from it.
    *onsetTrig { |sig, threshold|
        ^Onsets.kr(FFT(LocalBuf(512), sig), threshold, \rcomplex, mingap: 20)
    }

    // Onset salience: the RMS of the 70 ms that end onsetReportDelay after the
    // trigger, so of the hit from 40 ms before the detector fired (it fires
    // 10–40 ms after the attack) to 30 ms after. Read at onsetReport's
    // trigger. Feeds MeterAnalyzer's accent test, the onset notes' velocities
    // and the analysis window's readout, so the number on screen is only
    // honest while this is the same everywhere.
    //
    // Until 2026-11-05 this was Amplitude.kr(sig, 0.001, 0.1) at the trigger,
    // which runs 64 times too fast on an audio input: a 1.6 ms release, so it
    // read the waveform's phase. Measured (scripts/strength-check.scd): equal
    // synthetic hits spread 3–5 dB under it and 0.3–1.2 dB under this; on the
    // duo's riffs the same note in two bars correlated 0.02 under it and 0.26
    // under this; and gerade-3, a 4/4 read as 12/8, reads right. A window
    // that ends at the trigger needs no wait, but on sharp attacks it measures
    // the previous note. RunningSum keeps no drift: a quiet sine after an hour
    // of loud noise read within 0.3 % of its RMS.
    *onsetStrength { |sig| ^RunningSum.rms(sig, (SampleRate.ir * 0.07).round) }

    // How long after the trigger an onset is reported, seconds: the end of
    // onsetStrength's window. Every reply stamps the trigger's own time
    // (or loop position) latched AT the trigger, so only the message is late.
    *onsetReportDelay { ^0.03 }
    *onsetReport { |trig| ^TDelay.kr(trig, LooperSynthDefs.onsetReportDelay) }

    // The automatic level, as an analysis synth reads it: the tracker's gain
    // from `bus`, or unity with no bus (-1) or before the tracker has written
    // one (a control bus starts at 0).
    *tapGain { |bus|
        var raw = In.kr(bus.max(0));
        ^Select.kr((bus >= 0) * (raw > 0), [1, raw])
    }

    // The tap-level tracker (\looperTapLevel): one synth from boot, listening
    // to the analysis input and writing to a control bus the gain that brings
    // its recent peak to `target`. Why: at a fixed threshold Onsets.kr hears
    // the same take differently at another level (its whitening floor sits at
    // a fixed level), and 10 dB changed half of 20 labelled readings; scaled to
    // one peak first, a take reads the same at any level (measured 2026-11-05).
    //
    //   - A peak above the one held is taken at once: playing louder turns the
    //     gain down within a block.
    //   - The held peak is kept for `hold` seconds after the last one that
    //     reached it (longer than a bar, so a riff's accents keep it flat), then
    //     eases down at `decayDb` per second: playing quieter is followed
    //     within about ten seconds.
    //   - It eases only while someone plays: `body` (a 0.5 s envelope, so the
    //     gaps between notes count) over `gate` and within `window` of the
    //     held peak. Silence and hum hold it, so the gain cannot creep up to
    //     meet the noise between songs.
    //   - Nothing played yet: unity, which is detection as it was.
    //   - The gain stays within lo..hi (-12 to +40 dB): +30 left the
    //     quietest set heard (-31 dBFS peaks) a dB short, and one reading moved.
    // Analysis synths follow it live rather than latching it per take: the
    // first loud hit of a take corrects a gain left high by quiet playing.
    // Measured in NRT on a scripted input: -20 dBFS plucks +20 dB; a hit at
    // -6 drops it to +6 and 30 s of hum at -46 leave it there; back at -20 it
    // is +20 again within 7 s; 10 dB quieter is followed within 10 s. And
    // the 20 labelled takes, with the tracker warm (it heard the take once)
    // and the detector built from these helpers, read the same from -20 to
    // +6 dB: 207-208 onsets, no reading moved (the old chain: 87-222, 10-13
    // readings moved).
    // t_reset forgets the held peak (a new analysis input).
    *tapLevelGraph {
        ^{ |ana = 0, out = 0, target = 0.891, gate = 0.00316, window = 0.0316, hold = 4, decayDb = 2,
            lo = 0.25, hi = 100, replyRate = 2, t_reset = 0|
            var sig = SoundIn.ar(ana);
            var env = A2K.kr(Amplitude.ar(sig, 0.0005, 0.02));
            var body = A2K.kr(Amplitude.ar(sig, 0.0005, 0.5));
            var held = LocalIn.kr(1) * (t_reset <= 0);
            var playing = (body > gate) * (body > (held * window));
            var refresh = playing * (env >= held);
            var since = Sweep.kr(refresh, 1);
            var decayed = held * (decayDb.neg / ControlRate.ir).dbamp;
            var next = Select.kr(refresh, [Select.kr(playing * (since > hold), [held, decayed]), env]);
            var gain = Select.kr(next > 0, [1, (target / next.max(1e-6)).clip(lo, hi)]);
            LocalOut.kr(next);
            Out.kr(out, gain);
            SendReply.kr(Impulse.kr(replyRate), '/looperTapLevel', [gain, next]);
        }
    }

    // One hardware channel doubled, or a stereo pair.
    //
    // `mono` on this and the three builders below is a LANGUAGE-side flag, not
    // a SynthDef argument: SoundIn's channel count is fixed when the graph is
    // built, so this cannot be one def with a switch. Each builder is instead
    // instantiated twice, under the two names the rest of the class already
    // chooses between by inChannelCount.
    *input { |mono, ch|
        ^if(mono) { SoundIn.ar(ch).dup } { SoundIn.ar([ch, ch + 1]) }
    }

    // The recorder: fills the loop buffer while driving onset + pitch analysis.
    //
    // Analysis reads its OWN input, so a clean tap straight off the interface
    // can drive onset/pitch detection while the buffer records the processed
    // guitar from `in`. The tap is MONO on purpose: it is one hardware input
    // (the guitar), and reading `ana + 1` too would spill onto whatever sits
    // next — past the input block that is a private bus, and the looper's own
    // output bus is the first one allocated. With ana == in this analyses the
    // left channel rather than the old L+R sum; for a centred guitar that is
    // the same signal, and for a stereo-reverbed one it is if anything cleaner.
    *recGraph { |mono|
        ^{ |bufnum, in=0, ana=0, onsetThreshold=0.5, tapGainBus = -1|
            var sig = LooperSynthDefs.input(mono, in);
            var anaRaw = SoundIn.ar(ana);
            // The onsets and their strengths hear the tap at the automatic
            // level; the pitch and the levels below hear it as it arrives.
            var gain = LooperSynthDefs.tapGain(tapGainBus);
            var anaSig = anaRaw * gain;
            var trig = LooperSynthDefs.onsetTrig(anaSig, onsetThreshold);
            var time = Sweep.kr(1, 1);
            // Tartini emits [freq, hasFreq]; we tick a 25 Hz pulse gated by
            // hasFreq so SendReply only fires while a stable pitch is detected.
            var tartini = Tartini.kr(anaRaw);
            var pitchTrig = Impulse.kr(25) * tartini[1];
            var amp = Amplitude.kr(anaRaw);
            var onsetStrength = LooperSynthDefs.onsetStrength(anaSig);
            // Peak of the tap and of the recorded input over the take so far.
            // A tap 30 dB under the input is a starved analyser, and the "0
            // onsets" warning does not catch it once the threshold has been
            // lowered to chase it — four sets were analysed from 4 to 6 onsets
            // that way (roadmap item 6). Reported four times a second so the
            // language has the figure when the take ends, with the gain the
            // take is analysed at. Both peaks are the raw signals' through the
            // same envelope, so the comparison is like for like.
            var tapPeak = RunningMax.kr(Amplitude.kr(anaRaw, 0.001, 0.2), 0);
            var inPeak  = RunningMax.kr(Amplitude.kr(Mix(sig) * 0.5, 0.001, 0.2), 0);
            SendReply.kr(LooperSynthDefs.onsetReport(trig), '/looperOnset',
                [Latch.kr(time, trig), A2K.kr(onsetStrength)]);
            SendReply.kr(pitchTrig, '/looperPitch', [time, tartini[0], amp]);
            SendReply.kr(Impulse.kr(4), '/looperLevels', [tapPeak, inPeak, gain]);
            RecordBuf.ar(sig, bufnum, loop: 0);
        }
    }

    // The recorder for Autostart (Looper.autostart), for a player with no
    // footswitch: made while there is no loop, it waits, and the take starts
    // on the first note, as the recorder's would on a press there. The start
    // is the analysis input's level (what the window's input meter shows)
    // rising through `startLevel` once it has stayed under it for `quiet`
    // seconds: a guitar still ringing when it is made (after a Clear) starts
    // nothing until it has died away and a note comes. Decided in the server,
    // on the sample: waiting in the language for the monitor's onset would
    // start the take 20 to 60 ms after the attack.
    //
    // Frame 0 is `lead` seconds before that sample (the input through a
    // delay of `lead`), the rest as the recorder writes it. The loop's
    // frame 0 is its downbeat (MeterDecision.loopPositionAt: the drums' bar
    // 1, the cutter's beat 0), so the lead is only what keeps the attack
    // whole: the loop's seam fades in over its first declickMs, and the level
    // crosses a moment into the attack. A lead of tens of ms would put the
    // drums' bar line ahead of the note by as much.
    //
    // Before the start nothing is written (frame 0 gets silence) and nothing
    // is reported; from it, onsets, pitches and levels as the recorder
    // reports them, their times from frame 0 (the take's), and one
    // /looperAutostart, which hands the take to the Looper. Measured in NRT
    // (scripts/sa/nrt-autostart.scd).
    *recAutoGraph { |mono|
        ^{ |bufnum, in=0, ana=0, onsetThreshold=0.5, tapGainBus = -1,
            startLevel = 0.01, quiet = 0.2, lead = 0.005|
            var sig = LooperSynthDefs.input(mono, in);
            var anaRaw = SoundIn.ar(ana);
            var above = Amplitude.ar(anaRaw, 0.001, 0.05) > startLevel;
            // A new level asks for the quiet again: lowered under a note still
            // ringing, it starts nothing. On the block's first sample; the
            // comparison above may take the new level later in the block.
            var moved = T2A.ar(Changed.kr(startLevel));
            // Seconds under the level since it last rose through it or was
            // moved: reset there, held while above.
            var under = Sweep.ar(above + moved, 1 - above);
            var settled = RunningMax.ar(under >= quiet, moved);
            var go = RunningMax.ar(above * settled);
            var goK = A2K.kr(go);
            var started = goK > Delay1.kr(goK);
            var gain = LooperSynthDefs.tapGain(tapGainBus);
            var anaSig = anaRaw * gain;
            var trig = LooperSynthDefs.onsetTrig(anaSig, onsetThreshold) * goK;
            // Seconds from frame 0: from the start's sample, plus the lead.
            var time = A2K.kr(Sweep.ar(go, 1)) + lead;
            var tartini = Tartini.kr(anaRaw);
            var pitchTrig = Impulse.kr(25) * tartini[1] * goK;
            var amp = Amplitude.kr(anaRaw);
            var onsetStrength = LooperSynthDefs.onsetStrength(anaSig);
            var tapPeak = RunningMax.kr(Amplitude.kr(anaRaw, 0.001, 0.2) * goK, started);
            var inPeak  = RunningMax.kr(Amplitude.kr(Mix(sig) * 0.5, 0.001, 0.2) * goK, started);
            // The write head: 0 until the start, then a frame a sample. A
            // Phasor counts whole frames exactly (a Sweep at the sample rate
            // need not); its end is far past any buffer. Its reset lands a
            // step past resetPos (it interpolates where the trigger crossed,
            // and a step from 0 crosses at the end of the step), so -1 writes
            // the first sample to frame 0.
            var frame = Phasor.ar(go, 1, 0, 16777216, -1) * go;
            SendReply.kr(started, '/looperAutostart', [lead]);
            SendReply.kr(LooperSynthDefs.onsetReport(trig), '/looperOnset',
                [Latch.kr(time, trig), A2K.kr(onsetStrength)]);
            SendReply.kr(pitchTrig, '/looperPitch', [time, tartini[0], amp]);
            SendReply.kr(Impulse.kr(4) * goK, '/looperLevels', [tapPeak, inPeak, gain]);
            BufWr.ar(DelayN.ar(sig, 0.05, lead) * go, bufnum, frame, loop: 0);
        }
    }

    // The tap for the loop's key (LooperKey; LoopKey analyses it): the
    // analysis input as it arrives, low-passed twice at 3 kHz (the key reads
    // 65..2100 Hz; 24 dB an octave keeps what folds back from above 6 kHz
    // out of it) and written at `rate` (LoopKey.rate, 12 kHz) into `buf` from
    // frame 0, each frame the last sample of its 1/rate s. Its own synth,
    // not the recorder's: the recorder's bytes stay as they were, and an
    // overdub is captured by the same def. Past the buffer's end BufWr keeps
    // writing its last frame (loop 0). `buf` must be passed: a bufnum that
    // is none writes into buffer 0.
    *keyCaptureGraph {
        ^{ |ana = 0, buf = 0, rate = 12000|
            var sig = LPF.ar(LPF.ar(SoundIn.ar(ana), 3000), 3000);
            var frame = Phasor.ar(0, rate / SampleRate.ir, 0, 16777216);
            BufWr.ar(sig, buf, frame, loop: 0);
        }
    }

    // Plain recorder for loop chaining: the guitar (in) summed with the
    // processed loop-return from Live (ret, its own stereo pair), no analysis.
    // The new loop inherits tempo/signature from the current one. ret lives on
    // different channels than in, so normal overdubs — which read in alone —
    // never re-record the loop's own output.
    *recPlainGraph { |mono|
        ^{ |bufnum, in=0, ret=0|
            var guitar = LooperSynthDefs.input(mono, in);
            var sig = guitar + SoundIn.ar([ret, ret + 1]);
            RecordBuf.ar(sig, bufnum, loop: 0);
        }
    }

    // How many chords of a take the grains can follow: the rest play as the
    // last of these.
    *chordSlots { ^32 }

    // Onset gravity's tail (granularGraph): read from this long after a
    // note's attack (at most half the note), and a grain ends this long
    // before the next one's.
    *gravitySkip { ^0.06 }
    *gravityGuard { ^0.01 }

    // Cloud's own drift of the read point at the drone end (granularGraph),
    // seconds either way at morph 0, none at 1. Until 1.21 it was 0.005 of
    // the buffer, written when the buffer held 30 s: 150 ms. Loops up to 5
    // minutes (80094ce) made the buffer ten times as long and the drift with
    // it, 1.5 s, so a frozen drone wandered around its Position and past the
    // loop's ends (heard on the rig, 2026-12-15). Seconds now, whatever the
    // buffer holds.
    *droneJitter { ^0.15 }

    // The granular voice's graph (loadSynthDefs adds it as \looperGranular), a
    // class method as engineGraph is, so a render can build it with no
    // Looper (scripts/sa/nrt-grains.scd).
    //
    // `dust` (0..1) is the dissolve's (docs/dev/microsound.md, idea 1;
    // Looper.prGrainDust): 0 the grains as set, sample for sample; toward 1
    // shorter, fewer and less regular, and held up as they stop overlapping.
    // Both engines take it; it multiplies, so every stored value stays.
    *granularGraph {
        ^{ |bufnum, startFrame=0, loopFrames=44100,
             tau=0.5, morph=0, amp=0.3, out=0,
             pitch=0, detune=0, size=1, density=1,
             sizeRand=0.1, position=0, scan=0, sprayMs=0,
             envbuf= -1, phaseBus=0, locked=0, rate=1, follow=0, chordPeriod=0, dust=0, gravity=0|
            var bufFrames = BufFrames.kr(bufnum);
            var bufSr = BufSampleRate.kr(bufnum);
            // Warp1's pointer is normalised over the WHOLE buffer, so any
            // absolute-time control has to convert through the buffer duration,
            // not the loop's.
            var bufSecs = bufFrames / bufSr;
            var loopDur = loopFrames / bufSr;
            var startNorm = startFrame / bufFrames;
            var loopNorm = loopFrames / bufFrames;
            var m = Lag.kr(morph.clip(0, 1), 0.1);
            var windowSize0 = ((((1 - m) * 0.4) + (m * tau))
                * Lag.kr(size, 0.1)).clip(0.001, 4);
            // Overlaps is clipped hard: Warp1 runs one grain stream per overlap,
            // and this is the parameter that runs the CPU up. 16 is already past
            // musically useful and keeps a full-tilt density slider from stalling
            // the server mid-take.
            var overlaps0 = ((((1 - m) * 6) + (m * 1))
                * Lag.kr(density, 0.1)).clip(0.5, 16);
            // The dissolve's dust: toward 1, a grain's length to 15 ms (below
            // ~20 ms a grain is a click with the loop's colour) and the grains
            // a second to a quarter of theirs, at most 4 (a rain), each
            // exponentially and never up. Warp1 spaces its grains windowSize /
            // overlaps apart, so overlaps is the new rate times the new
            // length, below the floor above on purpose: a rain is far sparser
            // than a texture. windowRandRatio sizes a grain AND its gap to the
            // next, so dust raises it toward 0.9 (never down): the specks fall
            // irregularly. Warp1 reads both as a grain starts, so at 4 a
            // second a change lands within 250 ms (measured smooth: Phase 0).
            var dustNow = Lag.kr(dust.clip(0, 1), 0.05);
            var rate0 = overlaps0 / windowSize0;
            var lenEnd = windowSize0.min(0.015) / windowSize0;
            var rateEnd = (rate0 * 0.25).min(4) / rate0;
            var windowSize = windowSize0 * (lenEnd ** dustNow);
            var overlaps = (overlaps0 * (rateEnd ** dustNow) * (lenEnd ** dustNow)).max(0.005);
            var randRatio = sizeRand.clip(0, 1) + ((0.9 - sizeRand.clip(0, 1)).max(0) * dustNow);
            // ...and held up: as the grains stop overlapping, the peaks fall
            // (one grain where eleven summed: -13 dB on the 19 Nov set before
            // any fade), so the rain was too quiet to hear. The level rises by
            // half what the overlaps lose (their ratio to the -1/4), at most
            // +12 dB; the duo chose it by ear (2b, 2026-11-22).
            var lift = (((lenEnd * rateEnd) ** (-0.25)).min(4)) ** dustNow;
            // Warp1 latches its per-grain values when a grain starts, and it
            // starts them at overlaps/windowSize. Stepping noise at that rate is
            // therefore per-GRAIN randomness (the classic granular shimmer and
            // spray) rather than one drift applied to the whole cloud at once.
            var grainRate = (overlaps / windowSize).clip(0.1, 500);
            // Passes through the loop region per loopDur. Negative scans backwards.
            // `rate` is the engine's, signed: -1 reversed, 0.5 at half-time
            // (docs/dev/rc600-picks.md, 3b). Morph's share of the scan moves as
            // the loop does; `scan`, the player's own drift, does not.
            var scanRate = ((m * rate) + Lag.kr(scan, 0.1)) / loopDur;
            var jitterAmt = (1 - m) * LooperSynthDefs.droneJitter / bufSecs;
            var sprayAmt = Lag.kr(sprayMs.max(0), 0.1) / 1000 / bufSecs;
            // The scan pointer. `freeScan` is what this always was: a phasor at
            // scanRate from wherever the synth was spawned. At morph 1 that is
            // one pass per loop — but in whatever phase the toggle happened to
            // land on, so "grain N reads beat N" held only by luck, and every
            // toggle put the pulse somewhere else. Heard on the rig, 2026-09-25,
            // after docs/dev/signals.md read it off this graph.
            //
            // `lock` is the constant phase difference between where the dry
            // engine actually is — phaseBus, which it publishes in seconds —
            // and a one-pass-per-loop phasor started with this synth. Adding
            // morph's SHARE of it leaves the drone end and every intermediate
            // drift exactly as they were, up to a fixed phase shift, and makes
            // the pulsed end read exactly where the dry loop is reading: with
            // scan at 0 the two phasors are the same UGen from the same start,
            // and the sum reduces to the engine's own position. Reverse is
            // inherited the same way. Over a STOPPED loop there is no engine and
            // the bus is stale, so the layer is spawned with `locked` = 0 and
            // scans freely as before; spawnEngine sets it to 1 once the loop
            // plays. The wrap keeps the correction inside half a loop either
            // way, so morph's share of it is continuous.
            // `onePass` moves as the engine does (`rate`), so `lock` stays a
            // constant reversed or at half-time too; with it at 1 it drifted
            // whenever the engine didn't play forwards at 1, and morph's share
            // of it jumped once a pass.
            var enginePos = In.kr(phaseBus) / loopDur;
            var onePass   = LFSaw.kr(rate / loopDur, 1).range(0, 1);
            var lock      = (enginePos - onePass).wrap(-0.5, 0.5) * locked;
            var freeScan  = LFSaw.kr(scanRate, 1).range(0, 1);
            var scanPhase = (freeScan + (m * lock)).wrap(0, 1);
            // The drone end's drift (droneJitter), then Spray, per grain.
            var drift = LFNoise2.kr(20).range(jitterAmt.neg, jitterAmt);
            var jitter = drift + (LFNoise0.kr(grainRate) * sprayAmt);
            // Wrapped, so Position offsets WITHIN the loop region and can never
            // walk the pointer off its end into the rest of the buffer. Spray is
            // added outside the wrap on purpose: blurring across the loop seam is
            // the point of it.
            var frac0 = (scanPhase + Lag.kr(position, 0.1)).wrap(0, 1);
            // Onset gravity (roadmap item 18; docs/dev/onset-gravity.md): the
            // read point pulled toward the attack of the note it falls in, or
            // pushed into that note's tail. The notes are the engine's slice
            // table (\sliceBuf, LoopSlices.table: table[j] <= p < table[j + 1],
            // loop frames, the attacks as searched); with none yet (\slicesOn
            // 0) or at 0 the read point is where it was, sample for sample.
            // Warp1 starts a grain AT its pointer and reads on (measured
            // 2026-12-13: a click 50 ms after the pointer sounds a quarter into
            // every grain, one before it never), so toward 1 a grain starts a
            // quarter of its window before the attack, which then falls in
            // the window's rise; toward -1 the read point moves through the
            // note's tail as it moved through the note, from gravitySkip after
            // the attack to where a grain still ends gravityGuard before the
            // next one.
            var grav = Lag.kr(gravity.clip(-1, 1), 0.1) * \slicesOn.kr(0);
            var gTable = \sliceBuf.kr(0);
            var winF = windowSize * bufSr;
            // A grain belongs to the note whose attack it reaches: the note is
            // looked up three quarters of a window ahead of where the grain
            // starts. At 0 an attack is heard in the grains that read up to it
            // from the note before; with the note looked up where the grain
            // starts, any gravity took those grains to their own note first,
            // and toward 0.5 the attacks were heard less than at 0 (measured
            // on a loop of clicks and sines, 2026-12-13).
            var lead = 0.75 * winF;
            var readF = frac0 * loopFrames;
            // The drift is part of where a grain would read: gravity places a
            // grain from there, so the drift moves which note a grain falls
            // in, not where in it the grain lands. Added after, it took grains
            // off the attacks and the tails again (at -1 the attacks 2.6 dB
            // under 0's instead of 12, with the drift's 150 ms; measured
            // 2026-12-15). Spray stays on top: the player's own blur.
            var q = (readF + (drift * bufFrames) + lead).wrap(0, loopFrames);
            var gj = IndexInBetween.kr(gTable, q).floor;
            var ga = Index.kr(gTable, gj), gb = Index.kr(gTable, gj + 1);
            // Toward 1, a share of the grains, as large as gravity, reads the
            // note's attack: each such grain starts a quarter of its window
            // before it, so the attack falls in the window's rise; the others
            // read where they would. Picked per grain as spray is (a step of
            // noise at the grain rate, which Warp1 latches as a grain starts),
            // so the attacks heard grow in step with the pedal. (Every grain
            // drawn part of the way to the attack did not: coming from the
            // note's body, the attack sat in the windows' weak start until 1,
            // and the clicks of the measure stayed flat to 0.75.) Toward -1,
            // the note's grain starts, [a - lead, b - lead), squeezed |gravity|
            // of the way onto the tail's, [tailLo, tailHi): fewer reach an
            // attack at every step. Written as what is added to the read
            // point, so 0 adds exactly nothing.
            var attackAt = ga - (0.25 * winF);
            var tailLo = ga + (LooperSynthDefs.gravitySkip * bufSr).min((gb - ga) * 0.5);
            var tailHi = (gb - (LooperSynthDefs.gravityGuard * bufSr) - winF).max(tailLo);
            var u = ((q - ga) / (gb - ga).max(1)).clip(0, 1);
            var toAttack = (LFNoise0.kr(grainRate).range(0, 1) < grav) * (attackAt - (q - lead));
            var toTail = grav.abs * ((tailLo - (ga - lead)) + (u * ((tailHi - (gb - lead)) - (tailLo - (ga - lead)))));
            var frac = (frac0 + (Select.kr(grav < 0, [toAttack, toTail]) / loopFrames)).wrap(0, 1);
            var pointer = startNorm + (frac * loopNorm) + jitter;
            // Following the chords (granularFollowChords, roadmap item 8): the
            // grains transposed by the interval from the chord where they read
            // (frac) to the chord the loop plays now (the engine's phase), the
            // nearer way round (-6..+5 semitones). At morph 1 they read where
            // the loop is, so nothing moves; a drone frozen in one chord
            // follows the loop's changes. The chords are the take's segments
            // (Looper.prGranularChordArgs): their starts in seconds within the
            // length they were found in (chordPeriod: a multiplied loop repeats
            // it), unused slots past any time, and their roots as pitch
            // classes. Only while locked to a moving engine, and not within
            // 20 ms of the playhead, so the grains reading where it is never
            // flicker across a boundary. A loop of one chord moves nothing.
            var rootAt = { |secs|
                var p = secs.mod(chordPeriod.max(1e-3));
                Select.kr(((\chordStarts.kr(1e9 ! LooperSynthDefs.chordSlots) <= p).sum - 1).max(0),
                    \chordRoots.kr(0 ! LooperSynthDefs.chordSlots))
            };
            var readSecs = frac * loopDur, nowSecs = In.kr(phaseBus);
            var gap = (readSecs - nowSecs).mod(loopDur.max(1e-3));
            var away = gap.min(loopDur - gap) > 0.02;
            var shift = (((rootAt.(nowSecs) - rootAt.(readSecs)) + 6).mod(12) - 6)
                * (follow > 0) * locked * away * (chordPeriod > 0);
            var freqScale = (Lag.kr(pitch, 0.05) + shift
                + (LFNoise0.kr(grainRate) * Lag.kr(detune.max(0), 0.1))).midiratio;
            // interp 4 (cubic), up from the old 1 (none): with transposition now
            // exposed, no interpolation aliases audibly at anything but unity.
            var sig = Warp1.ar(2, bufnum, pointer, freqScale, windowSize,
                envbuf, overlaps, randRatio, 4);
            Out.ar(out, sig * (Lag.kr(amp.max(0), 0.05) * lift));
    }
    }

    // The grain clock's voices: grains in flight at once. A grain that would
    // outlast its turn is shortened to fit (Length's top), and a cloud's
    // clumps can still take a voice early.
    *grainClockVoices { ^12 }
    // Beat-group heads a reading can have: 64 groups covers 16 bars of 7/8.
    *groupSlots { ^64 }

    // The grain clock (docs/dev/microsound.md, roadmap item 23 idea 2): the
    // Grains with a trigger of their own, which Warp1 does not give. GrainBuf
    // and TGrains read mono buffers only and the loop is stereo, so this is a
    // round-robin of voices reading it with BufRd, each latching its grain's
    // start, length, pitch and window position at its trigger.
    //
    // The clock is the loop's: an audio-rate phase, held at a constant offset
    // from the engine's (phaseBus, seconds) as the Warp1 graph's `lock` is, so
    // a trigger lands on the sample its pulse begins, reversed and at
    // half-time too (`rate`). Unlocked (no engine) it runs freely.
    //
    //   division  grains per beat (`tau` is the beat), on the grid from
    //             `gridOffset` seconds into the loop
    //   groups    1: one grain per beat group instead, at the heads in
    //             `headsBuf` (seconds into the loop, rising; unused slots
    //             1e9) and as long as `lensBuf` says: groupSlots frames
    //             each. Buffers, not arrayed controls: 64 audio-rate
    //             comparisons at once outrun scsynth's wire buffers (-w 64).
    //             ALWAYS give them, grid or not: IndexInBetween searches its
    //             buffer every sample, and the default (0) may be a loop of
    //             minutes (measured: 250x real time on a 3 s one).
    //   scatter   0 the grid exactly; 1 a cloud at the same mean rate: grid
    //             grains are dropped with that chance and random ones added
    //   length    a grain's length as a share of its pulse
    //   envbuf    the window, a 1024-frame buffer (always one: Hann included)
    //
    // Pulsars (docs/dev/microsound.md, Phase B; roadmap item 23 idea 3):
    //   pulsar    0..1, the grains from the grid's rate into a tone. Its first
    //             half doubles the grid (heard as doublings, on the loop's
    //             beats) up to the first rate of 16 Hz or more; the second
    //             glides freely and exponentially from there to the root of
    //             the chord the loop plays now, in `octave` (MIDI octave: 2 is
    //             C2, 65 Hz). Above 0 the grid plays, not the groups.
    //   mask      0..0.95, burst masking: pulses kept only in the first
    //             (1 - mask) of each beat group (`groupCount`) or each beat, so
    //             7/8 stays 2+2+3 when the pulses turn into a buzz.
    //   groupCount  the groups in the buffers (0: none, the mask goes by beats)
    // A grain's length stays Length times its pulse: the pulsaret's duty, so
    // in the tone its formant rises with the rate.
    //   dust      0..1, the dissolve's (as the Warp1 graph's): its first half
    //             closes the mask toward 0.95, so the pulses late in a group
    //             (or beat) go first and its head last; its second half keeps
    //             the heads with a chance falling to a quarter. The grains
    //             stay on the loop's beats (decided 2026-11-22: the bass
    //             player can play to the end), shortening toward 15 ms all the
    //             way. Pulsars need nothing of their own: a tone breaks into
    //             clicks as its pulses are dropped, its formant rising as the
    //             pulsaret shortens.
    //
    // What the grains read, the accent and the level (docs/dev/microsound.md,
    // "Uniform, quiet and boring"; the duo chose them by ear, 2026-11-28):
    //   reads     0 where the loop plays (+ Position), as the Clock always
    //             read; 1 Repeat; 2 Shuffle
    //   Repeat:   every grain reads the note at the head of its beat group
    //             (`repeatBuf`: each group's head in seconds, moved by the
    //             Looper onto the note within 60 ms of it, as the roll's
    //             start is), or with no groups the head of its beat: on the
    //             grid the group's note is struck again through the group;
    //             in the pulsars one pulsaret repeats, so the tone is a tone
    //             (read where the loop plays, it is the loop chopped at the
    //             root's rate, a buzz: 0.0 periodic at the root's period on
    //             the 19 Nov take, 0.98 repeated). A grain too short to hold
    //             the attack reads further into the note (repeatInto), or it
    //             would be the quiet before it. Plus Position, as ever.
    //   Shuffle:  every grain reads the note in `shuffleBuf` (seconds into
    //             the loop) for its pulse of the Per beat grid (or its group,
    //             with Groups): shuffleSlots slots, drawn by the Looper from
    //             the take's notes, so the new order repeats every pass. The
    //             doublings of the pulsars play their pulse's note again; the
    //             glide reads the note of the beat it is in. Into the note as
    //             Repeat reads, plus Position.
    //   accent    0..1: a grain's level 1 - accent x where it starts in its
    //             beat group (or beat), so the head is the loudest and 2+2+3
    //             is heard without Mask
    //   winPow    the window's mean square (LooperGrains.windowPower): what
    //             a grain keeps of the level it reads. The grains are made up
    //             by 1 / sqrt(duty x winPow), at most clockMakeUpMax, times
    //             clockLevelRef: the Clock at a Level as loud as Cloud at it,
    //             whatever the window and Length (Percussive ticks at Length
    //             0.5 sat 14 dB under Cloud at the same Level). From Length
    //             before the dust, so the dissolve still thins them out.
    //
    // Pitch, detune, position, spray and the chords as the Warp1 graph has them.
    *grainClockGraph {
        ^{ |bufnum, startFrame=0, loopFrames=44100, tau=0.5, amp=0.3, out=0,
             pitch=0, detune=0, position=0, sprayMs=0, envbuf=0,
             phaseBus=0, locked=0, rate=1, follow=0, chordPeriod=0,
             division=1, groups=0, scatter=0, length=0.5, gridOffset=0, headsBuf=0, lensBuf=0,
             pulsar=0, mask=0, octave=2, groupCount=0, dust=0, reads=0, repeatBuf=0, winPow=0.375,
             shuffleBuf=0, shuffleSlots=1, accent=0|
            var nv = LooperSynthDefs.grainClockVoices;
            var bufSr = BufSampleRate.kr(bufnum);
            var loopDur = (loopFrames / bufSr).max(1e-3);
            var onePass = Phasor.ar(DC.ar(0), K2A.ar(rate) / (loopDur * SampleRate.ir), 0, 1);
            var enginePos = In.kr(phaseBus) / loopDur;
            var lock = (enginePos - A2K.kr(onePass)).wrap(-0.5, 0.5) * locked;
            var tSecs = (onePass + K2A.ar(lock)).wrap(0, 1) * loopDur;
            // The chords (the take's segments; a take of none: its key's root in
            // every slot): the root where `secs` is in the loop.
            var rootAt = { |secs|
                var p = secs.mod(chordPeriod.max(1e-3));
                Select.kr(((\chordStarts.kr(1e9 ! LooperSynthDefs.chordSlots) <= p).sum - 1).max(0),
                    \chordRoots.kr(0 ! LooperSynthDefs.chordSlots))
            };
            var nowSecs = In.kr(phaseBus);
            var speed = rate.abs.max(0.25);
            // The grid's pulse in the loop's time, and in real time.
            var base = tau.max(1e-3) / division.clip(0.0625, 64);
            var baseReal = base / speed;
            // Pulsars: the doublings, then the glide.
            var pul = pulsar.clip(0, 1);
            var lockShare = 0.5;
            var nDoubles = (16 * baseReal).log2.ceil.max(1);
            var steps = ((pul / lockShare).min(1) * nDoubles).floor;
            var pulse = K2A.ar(base / (2 ** steps));
            // A pulse where the playhead crosses a line of the grid in force:
            // this sample's and the last one's place on the same grid. (It was
            // Changed on this sample's place, which jumps as the pulse does:
            // K2A slides the pulse over a block when Rate doubles or Per beat
            // changes, and every step of the slide was a pulse, up to a dozen
            // grains in 1.3 ms, summed: a ramp's loudest moment, 3 dB over its
            // neighbours, 7 with Repeat and the level. 2026-11-28.)
            var gx = (tSecs - gridOffset).wrap(0, loopDur);
            var gridTrig = ((gx / pulse).floor - (Delay1.ar(gx) / pulse).floor).abs > 0;
            var fTop = (2 ** nDoubles) / baseReal;
            var fRoot = ((12 * (octave.round(1) + 1)) + rootAt.(nowSecs)).midicps;
            var glide = ((pul - lockShare) / (1 - lockShare)).clip(0, 1);
            var fFree = Lag.kr(fTop * ((fRoot / fTop) ** glide), 0.05);
            var isFree = K2A.ar(pul > lockShare);
            // The glide's clock: a phase the grid's pulses set back to 0 while
            // the grid plays, so on the way up the glide's first pulse falls a
            // period after the grid's last (on its half: one more doubling),
            // when that grain has ended. An Impulse ran on its own phase, from
            // the synth's start: its first pulse landed anywhere after the
            // grid's last (96.5 ms where 50 was due, a downbeat 0.123 s in),
            // a hiccup in the doublings at Rate's middle. (2026-11-28)
            var freePhase = Phasor.ar(gridTrig * (1 - isFree), K2A.ar(fFree) / SampleRate.ir, 0, 1);
            var freeTrig = (freePhase - Delay1.ar(freePhase)) < 0;
            // The groups: a trigger as the playhead passes a head (and as it
            // wraps onto one at the loop's start); the grain is as long as the
            // group it starts. Before the first head (a downbeat after the
            // loop's start) the playhead is in the last group.
            var passedHit = MegaSAFx.passedOnsets(headsBuf, tSecs, K2A.ar(groupCount), \ar);
            var gi = (passedHit[0] - 1).wrap(0, groupCount.max(1));
            var groupTrig = passedHit[1];
            var groupLen = Index.ar(lensBuf, gi);
            var isGroups = K2A.ar((groups > 0) * (pul <= 0));
            var period = Select.ar(isGroups, [pulse, groupLen]).max(1e-3);
            // The pulse in real time: at half-time a beat lasts twice as long;
            // the free glide is in real time already.
            var periodReal = Select.ar(isFree, [period / K2A.ar(speed), K2A.ar(fFree.reciprocal)]);
            var trig = Select.ar(isFree, [Select.ar(isGroups, [gridTrig, groupTrig]), freeTrig]);
            // Burst masking: where the playhead is in its beat group (or beat),
            // 0..1, and the pulses kept in its first (1 - mask).
            var head = Index.ar(headsBuf, gi);
            // (A millisecond's grace: at a head's trigger the playhead can be a
            // float32 hair before it, which would wrap to the group's far end.)
            var inGroup = ((tSecs - head) + 0.001).wrap(0, loopDur) / groupLen.max(1e-3);
            var inBeat = (((tSecs - gridOffset).wrap(0, loopDur)) / K2A.ar(tau.max(1e-3))).frac;
            var where = Select.ar(K2A.ar(groupCount > 0), [inBeat, inGroup]);
            // The dissolve's dust: the mask closing, then the heads' chance.
            var dustNow = Lag.kr(dust.clip(0, 1), 0.05);
            var maskNow = mask.clip(0, 0.95) + ((0.95 - mask.clip(0, 0.95)) * (dustNow * 2).min(1));
            var chance = 1 - (0.75 * ((dustNow * 2) - 1).clip(0, 1));
            var keep = where < K2A.ar(1 - Lag.kr(maskNow, 0.05));
            // Synchronous to asynchronous at one mean rate.
            var scat = Lag.kr(scatter.clip(0, 1), 0.05);
            var t = ((CoinGate.ar((1 - scat) * chance, trig) + Dust.ar(scat * chance / A2K.kr(periodReal))) > 0) * keep;
            var step = Stepper.ar(t, 0, 0, nv - 1);
            var lenSecs0 = (K2A.ar(Lag.kr(length.max(0), 0.05)) * periodReal).clip(0.002, periodReal * (nv * 0.8));
            var lenSecs = lenSecs0 * ((lenSecs0.min(0.015) / lenSecs0) ** K2A.ar(dustNow));
            var sprayAmt = Lag.kr(sprayMs.max(0), 0.1) / 1000;
            var pos = Lag.kr(position, 0.1);
            var readNow = tSecs + K2A.ar(pos * loopDur);
            var readK = (nowSecs + (pos * loopDur)).mod(loopDur);
            var gap = (readK - nowSecs).mod(loopDur);
            var away = gap.min(loopDur - gap) > 0.02;
            var shift = (((rootAt.(nowSecs) - rootAt.(readK)) + 6).mod(12) - 6)
                * (follow > 0) * locked * away * (chordPeriod > 0);
            var semis = K2A.ar(Lag.kr(pitch, 0.05) + shift) + (WhiteNoise.ar * K2A.ar(Lag.kr(detune.max(0), 0.1)));
            // Repeat: the head of the grain's group (its note), or of its beat.
            // (The grain on a head reads that head's: nrt-grain-clock, at
            // downbeats at no round time. A group's count a sample late
            // would leave the grain past its group's end, and the mask would
            // drop it: never the group before's note.)
            var beatHead = ((tSecs - gridOffset).wrap(0, loopDur) - (inBeat * K2A.ar(tau.max(1e-3)))) + gridOffset;
            var headAt = Select.ar(K2A.ar(groupCount > 0), [beatHead, Index.ar(repeatBuf, gi)]);
            var into = ((LooperSynthDefs.repeatIntoFrom - lenSecs0) / (LooperSynthDefs.repeatIntoFrom - LooperSynthDefs.repeatIntoTo)).clip(0, 1) * LooperSynthDefs.repeatInto;
            // Shuffle: the note drawn for the grain's pulse of the Per beat
            // grid (or its group).
            var slot = Select.ar(isGroups, [(gx / K2A.ar(base)).floor, gi]).wrap(0, K2A.ar(shuffleSlots.max(1)));
            var shuffleAt = Index.ar(shuffleBuf, slot);
            var readAt = Select.ar(K2A.ar(reads.round(1).clip(0, 2)),
                [readNow, (headAt + into) + K2A.ar(pos * loopDur), (shuffleAt + into) + K2A.ar(pos * loopDur)]);
            // The accent: the head of a group (or beat) the loudest.
            var accGain = 1 - (K2A.ar(accent.clip(0, 1)) * where.clip(0, 1));
            // The level: what the window and the duty keep, made up.
            var duty = (lenSecs0 / periodReal).clip(0.02, 8);
            var makeUp = (duty * K2A.ar(winPow.max(0.01))).reciprocal.sqrt.min(LooperSynthDefs.clockMakeUpMax) * LooperSynthDefs.clockLevelRef;
            var sig = Mix.fill(nv, { |i|
                var vt = t * BinaryOpUGen('==', step, i);
                var dur = Latch.ar(lenSecs, vt).max(0.002);
                var ratio = Latch.ar(semis, vt).midiratio;
                var start = Latch.ar(readAt + (WhiteNoise.ar * K2A.ar(sprayAmt)), vt);
                var g = Latch.ar(accGain, vt);
                var x = Sweep.ar(vt, dur.reciprocal);
                var frame = ((start * bufSr) + Sweep.ar(vt, ratio * bufSr)).wrap(0, loopFrames) + startFrame;
                // Silent until its first grain: a voice's Sweep runs from the
                // synth's start, and would play a grain there of its own.
                var env = BufRd.ar(1, envbuf, x.clip(0, 1) * 1023, 0, 2) * (x < 1) * (PulseCount.ar(vt) > 0);
                BufRd.ar(2, bufnum, frame, 0, 4) * (env * g)
            });
            Out.ar(out, sig * makeUp * Lag.kr(amp.max(0), 0.05));
        }
    }

    // The Clock's level (grainClockGraph's `winPow`): the made-up grains at a
    // Level as loud as Cloud's defaults at it. Measured on the 19 Nov 7/8
    // take: Cloud's six overlapping Hann grains against the made-up Clock
    // (+2.4 dB; in theory sqrt(6 x 0.375) = 1.5, +3.5 dB, for grains that
    // do not correlate). At most x 8 (+18 dB): a Percussive grain of a
    // twentieth of its pulse would ask for x 12.6.
    *clockLevelRef { ^1.32 }
    *clockMakeUpMax { ^8 }
    // Repeat: a grain of repeatIntoFrom s or more reads from the note's
    // attack; one of repeatIntoTo or less from repeatInto into it (a
    // pulsaret: the tone of the note, not the quiet before its attack, which
    // the slices start on); between, in proportion.
    *repeatInto { ^0.03 }
    *repeatIntoFrom { ^0.05 }
    *repeatIntoTo { ^0.015 }
    // Shuffle's slots: a pulse of the Per beat grid each, round the loop (a
    // loop of more pulses than this repeats its order within a pass).
    *shuffleSlots { ^1024 }

    // The loop's notes (roadmap item 24, docs/dev/sampler.md): the loop cut
    // into slices at its own attacks (LoopSlices), each note shortened
    // (`noteLen`) or reversed in its own slot (`noteRev`). Called from inside
    // the engine's graph with the loop position (frames from the loop's start,
    // at any speed or direction); answers [reversed?, the loop position a
    // reversed note reads, the gain on what is read]. Off — `slicesOn` 0, or
    // `noteLen` 0 and `noteRev` 0 — reversed is 0 and the gain exactly 1, so
    // the engine reads where it always did and is the engine as it was,
    // sample for sample
    // (scripts/sa/nrt-slices.scd).
    //
    //   sliceBuf   the table (LoopSlices.padded), loop frames; slicesOn 1
    //              once the Looper has written one for this loop
    //   tauFrames  the reading's pulse, frames: the note lengths count in it
    //   noteLen    0..1, the pedal: 0 every note as played, then each held
    //              for L, from noteLenMax pulses down to noteLenMin at 1,
    //              exponentially; eased in over its first twentieth
    //   noteShape  0 a gate (held for L, then noteRelease), 1 a decay (from
    //              noteHold after the attack, a T60 of noteDecay L)
    //   noteRev    1: each slice read backwards in its own slot, with
    //              noteEdge fades at its edges; latched on the loop's own wrap,
    //              so it takes over on the sample a pass begins
    //
    // The lengths count in the note's own frames (the read position from the
    // slice's start), so a reversed note is the shortened note reversed, and at
    // half-time a note is as long in the loop as at full speed. A note whose
    // previous one was cut fades in over noteFadeIn. The gain is slewed (a
    // pedal moved fast would otherwise jump it). The mirrored read crosses the
    // buffer's seam inside a slot (the take's end against its start), where the
    // engine's declick, which follows the playhead, does not: so it has its
    // own, by read position.
    *noteLenMax { ^16 }
    *noteLenMin { ^0.12 }
    *noteRelease { ^0.025 }
    *noteFadeIn { ^0.0015 }
    *noteHold { ^0.01 }
    *noteDecay { ^2 }
    *noteEdge { ^0.004 }
    // The gain's slew, per second: faster than any of its own shapes (the
    // fade-in rises 667 a second; the shortest decay falls at most 6.9 / 2 L,
    // about 300 a second on a 94 ms pulse, sixteenths at 160 BPM; the gate's
    // release 40), slow enough that a pedal flicked from one end to the other
    // fades over 2 ms instead of clicking.
    *noteSlewUp { ^1000 }
    *noteSlewDown { ^500 }
    *noteSlices { |pos, loopFrames, declickFrames, wrapPos|
        var on = \slicesOn.kr(0);
        var table = \sliceBuf.kr(0);
        var tauFrames = \tauFrames.kr(12000).max(1);
        var x = Lag.kr(\noteLen.kr(0).clip(0, 1), 0.05) * on;
        var shape = \noteShape.kr(0);
        // The pass's own wrap, from the playhead (`wrapPos`): the position read
        // (a roll's) jumps where the playhead does not.
        var wp = wrapPos ? pos;
        var wrapped = (wp - Delay1.ar(wp)).abs > (loopFrames * 0.5);
        var rev = Latch.ar(\noteRev.ar(0) * on, wrapped + Impulse.ar(0));
        var j = IndexInBetween.ar(table, pos).floor;
        var a = Index.ar(table, j), b = Index.ar(table, j + 1), before = Index.ar(table, j - 1);
        var len = b - a, prevLen = a - before;
        // a + b - 1 - pos lies within one loop either side: wrapped by sums,
        // as Wrap takes its bounds only when it starts and loopFrames changes.
        var m = ((a + b) - 1) - pos;
        var mirror = m + (loopFrames * ((m < 0) - (m >= loopFrames)));
        var t = Select.ar(rev, [pos - a, (b - 1) - pos]);
        var sr = SampleRate.ir;
        var lenF = (this.noteLenMax * ((this.noteLenMin / this.noteLenMax) ** x)) * tauFrames;
        var rel = this.noteRelease * sr, hold = this.noteHold * sr, fadeIn = this.noteFadeIn * sr;
        var gateOf = { |tt| ((lenF + rel - tt) / rel).clip(0, 1) };
        var decayOf = { |tt| ((-6.9 * (tt - hold).max(0)) / (this.noteDecay * lenF)).exp };
        var g = Select.ar(shape, [gateOf.(t), decayOf.(t)]);
        var prevEnd = Select.ar(shape, [gateOf.(prevLen), decayOf.(prevLen)]);
        var fin = (t / fadeIn).clip(0, 1).max(prevEnd);
        var w = (x * 20).min(1);
        var gain = Slew.ar(1 - (w * (1 - (g * fin))), this.noteSlewUp, this.noteSlewDown);
        var edge = (t.min((len - 1) - t) / (this.noteEdge * sr)).clip(0, 1);
        var edgeG = Select.ar(rev, [DC.ar(1), 0.5 - (0.5 * cos(edge * pi))]);
        var df = declickFrames.max(1);
        var readDeclick = Select.ar(rev, [DC.ar(1), (mirror / df).min((loopFrames - mirror) / df).clip(0, 1)]);
        ^[rev, mirror, gain * edgeG * readDeclick]
    }

    // A roll that halves (roadmap item 24, idea 7; docs/dev/sampler.md): a
    // moment of the loop held and repeated in windows, the playhead running on
    // underneath (as a DJ's roll in slip mode). Called from inside a graph
    // with the playhead's loop position (frames, forwards); answers
    // [rolling (0/1), the loop position to read, the gain, frames since the
    // roll began, the window in force, the position in it, a trigger on its
    // start, a trigger on its landing].
    //
    //   rollArm    a new value above 0 (the language counts them): the roll
    //              begins on the sample the playhead next crosses rollAnchor
    //              (a beat group's head); held until then
    //   rollWin    the window wanted, frames, taken on the next multiple of it
    //              counted from the roll's start: every switch lands on the
    //              grid, a halving on the half of the window in force
    //   rollLand   a new value above 0: it ends on the sample the playhead
    //              next crosses rollLandAt, faded out over rollEdge before it
    //              (the point is known) and in after; back to 0 takes it back
    //   rollCut    a trigger: it stops at once
    // It answers too the samples it starts and lands on, for the engine to
    // say (SendReply '/looperRoll': 1 started, 0 landed).
    //
    // In the first window what is read is what the playhead is at, so the roll
    // comes in without a seam; each window's edges fade over rollEdge. Never
    // armed, it answers the playhead and a gain of exactly 1.
    *rollEdge { ^0.002 }
    *rollOf { |pos, loopFrames, speed = 1|
        // Audio-rate controls, every one: a .kr value in audio-rate sums glides
        // across its block, and an anchor or a landing point gliding past the
        // playhead starts, fades or lands the roll in the wrong place (it did:
        // nrt-roll, 2026-11-27).
        var arm = \rollArm.ar(0), anchor = \rollAnchor.ar(0).max(1), want = \rollWin.ar(4800).max(64);
        var land = \rollLand.ar(0), landAt = \rollLandAt.ar(0).max(1);
        var cut = K2A.ar(\rollCut.tr(0));
        var prev = Delay1.ar(pos);
        // A crossing of `a` forwards, not the loop's wrap. Frame 0 is never
        // crossed (the playhead wraps onto it), so a point there counts at
        // frame 1 (the .max(1) above): the loop's own downbeat.
        var near = (pos - prev).abs < (loopFrames * 0.5);
        var crossStart = (pos >= anchor) * (prev < anchor) * near;
        var crossLand = (pos >= landAt) * (prev < landAt) * near;
        // A request is a new value of rollArm (rollLand) above 0: the
        // language counts them. The engine holds it until the playhead
        // crosses its point, however late that is: no timer takes it back
        // (one did, 2026-11-27, and a note 50-60 ms after its grid point was
        // never rolled). rollLand back to 0 takes a landing back.
        var armReq = (arm > 0) * ((arm - Delay1.ar(arm)).abs > 0);
        var landReq = (land > 0) * ((land - Delay1.ar(land)).abs > 0);
        var landCancel = (land <= 0) * (Delay1.ar(land) > 0);
        var armed = SetResetFF.ar(armReq, crossStart + cut);
        var landArmed = SetResetFF.ar(landReq, crossLand + landCancel + cut);
        var start = Delay1.ar(armed) * crossStart;
        var landTrig = Delay1.ar(landArmed) * crossLand;
        // rollCut: stop at once, no landing (the loop stopped, multiplied,
        // undone; the language's).
        var rolling = SetResetFF.ar(start, landTrig + cut);
        var c = Sweep.ar(start, SampleRate.ir * speed);
        var cPrev = Delay1.ar(c);
        var w = Latch.ar(want, start + ((c % want) < (cPrev % want))).max(64);
        var off = c % w;
        var v = anchor + off;
        var edgeF = this.rollEdge * SampleRate.ir;
        var edge = (off.min(w - off) / edgeF).clip(0, 1);
        // How far ahead the landing is, round the seam.
        var dl = landAt - pos;
        var dlw = dl + (loopFrames * (dl < (loopFrames * -0.5)));
        var fadeOut = Select.ar(landArmed, [DC.ar(1), (dlw / edgeF).clip(0, 1)]);
        // Landed while rolling: a landing armed with no roll fades nothing.
        var landedNow = landTrig * Delay1.ar(rolling);
        var landed = SetResetFF.ar(landedNow, start);
        var fadeIn = Select.ar(landed, [DC.ar(1), (Sweep.ar(landedNow, SampleRate.ir) / edgeF).clip(0, 1)]);
        v = v - (loopFrames * (v >= loopFrames));
        ^[rolling, v, Select.ar(rolling, [fadeIn, edge * fadeOut]), c, w, off, start, landedNow]
    }

    // The drums' roller (idea 7, "Drums roll too"): on the drums' and the onset
    // kit's buses after their chain, before their strips (MegaSA), the roll's
    // piece on the engine's playhead (posBus: the position and the loop's
    // length, from the engine), its anchor the beat group's grid point less a
    // little (the hit's front). It captures the first window as it plays and
    // repeats it; not rolling, it hands the buses on as they are.
    *rollerGraph {
        ^{ |inA = 0, inB = 0, posBus = 0, capA = 0, capB = 0|
            var posIn = In.ar(posBus, 2), pos = posIn[0], loopFrames = posIn[1].max(1);
            var roll = LooperSynthDefs.rollOf(pos, loopFrames);
            var rolling = roll[0], gain = roll[2], c = roll[3], w = roll[4], off = roll[5];
            var a = In.ar(inA, 2), b = In.ar(inB, 2);
            var cap = BufFrames.kr(capA);
            // What plays is the live input in the first window (it is being
            // captured), the capture after.
            var held = rolling * (c >= w);
            BufWr.ar(a, capA, c.min(cap - 1), 0);
            BufWr.ar(b, capB, c.min(cap - 1), 0);
            ReplaceOut.ar(inA, Select.ar(held, [a, BufRd.ar(2, capA, off, 0, 1)]) * gain);
            ReplaceOut.ar(inB, Select.ar(held, [b, BufRd.ar(2, capB, off, 0, 1)]) * gain);
        }
    }

    // The engine: plays the loop, overdubs into it, publishes its phase.
    //
    // readInterp and writeInterp are BufRd's interpolation for what is played
    // and for what is written back. The defaults are the engine; the graph as
    // it was before 2026-10-27 is (2, 2), which scripts/sa/nrt-engine-rate.scd
    // builds to show its check catches what changed. `notes` false builds it
    // without the loop's notes (noteSlices) and the roll (rollOf), as it was
    // before 2026-11-27, for scripts/sa/nrt-slices.scd and nrt-roll.scd to
    // hold the new one against.
    *engineGraph { |mono, readInterp = 4, writeInterp = 1, notes = true|
        ^{ |bufnum, in=0, startFrame=0, loopFrames=44100,
            amp=1.0, out=0, rate=1, recEnable=0,
            latencyFrames=0, feedback=1.0, declickFrames=0,
            gateMode=0, gateBus=0, phaseBus=0|
            var input = LooperSynthDefs.input(mono, in);
            // Half-time (docs/dev/rc600-picks.md, 3a): the playhead's speed is
            // `speed` (1 or 0.5) as it was when a reference that always runs
            // at ±1 last wrapped. Until half-time the engine and the reference
            // are the same Phasor, so a speed set at any time in a pass takes
            // over on the sample the loop starts again; at half speed the
            // engine wraps on every other reference wrap, so one set in the
            // second half of its pass takes over on the sample the pass ends.
            // The language picks the pass; the server picks the sample. An
            // audio-rate control, as K2A would ramp a new speed over the block
            // it came in and the latch could take a value between.
            var speed = \speed.ar(1);
            // The direction, ±1 (reverse, 2026-11-06), latched the same way:
            // a pass starts on the loop's seam in either direction, so one
            // set at any time in a pass takes over on the sample the next
            // begins, and the loop's boundaries stay where they were (the
            // drums' bar line with them). Flipped mid-pass, the playhead turned
            // where it was and every boundary after moved. A new engine
            // starts at rate 1 with its direction here; `rate` stays the
            // playback rate the offline checks drive.
            var dir = \dir.ar(1);
            var ref = Phasor.ar(0, rate * BufRateScale.kr(bufnum), startFrame, startFrame + loopFrames);
            var wrapped = (ref - Delay1.ar(ref)).abs > (loopFrames * 0.5);
            var speedNow = Latch.ar(speed, wrapped + Impulse.ar(0));
            var dirNow = Latch.ar(dir, wrapped + Impulse.ar(0));
            // An audio-rate trigger (DC, never fires): with a constant one
            // Phasor reads its rate once a block, and the speed would change
            // on the block after the wrap, not on it.
            var phase = Phasor.ar(DC.ar(0),
                rate * dirNow * speedNow * BufRateScale.kr(bufnum),
                startFrame,
                startFrame + loopFrames);
            // Short fade in/out at the loop seam to kill the wrap-point click
            // (level jump from loop end back to start, plus any record on/off
            // transient baked into the buffer). loopPhase is 0..loopFrames
            // regardless of play direction, so both ends are covered.
            var loopPhase = phase - startFrame;
            // A roll (rollOf): where it reads in the loop, and its gain.
            var roll = if(notes) { LooperSynthDefs.rollOf(loopPhase, loopFrames) };
            var heard = if(notes) { Select.ar(roll[0], [loopPhase, roll[1]]) };
            // The loop's notes, of what is heard (a roll's too): where to read
            // and a gain (noteSlices).
            var noteParts = if(notes) { LooperSynthDefs.noteSlices(heard, loopFrames, declickFrames, loopPhase) };
            // Cubic: at rate ±1 every position is a whole frame, where cubic
            // gives the sample itself, so normal and reverse playback are
            // exact; at any other rate it sounds better than linear.
            var existing = BufRd.ar(2, bufnum,
                if(notes) { Select.ar(noteParts[0], [Select.ar(roll[0], [phase, roll[1] + startFrame]),
                    noteParts[1] + startFrame]) } { phase },
                loop: 0, interpolation: readInterp);
            var df = declickFrames.max(1);
            var declick = (loopPhase / df).min((loopFrames - loopPhase) / df).clip(0, 1);
            // Shift the write head backward (in playback direction) by the
            // round-trip audio latency so an overdub played in time with what's
            // heard lands at the matching loop position. Rounded to whole
            // frames, so the write head has the play head's fraction at any
            // rate (latencyFrames is whole; rate × it need not be).
            var writePhase = (phase - ((rate * dirNow) * latencyFrames).round - startFrame)
                .mod(loopFrames) + startFrame;
            // The sample under the write head, read back WITHOUT interpolation:
            // BufWr writes on every block, recording or not, so in playback
            // this must be an identity. At rate ±1 every position is a whole
            // frame and any interpolation is; at half speed each frame is
            // visited twice, and a linear read would write the average of it
            // and its neighbour back on the second visit — a half-sample shift
            // and a low-pass on every pass, for good.
            var atWrite = BufRd.ar(2, bufnum, writePhase, loop: 0, interpolation: writeInterp);
            // Feedback only applies while overdubbing — in pure playback the
            // buffer must pass through untouched (multiplier = 1).
            var writeFeedback = Select.kr(recEnable, [1.0, feedback]);
            // BBCut mix mode against the cutter: 0 = pass (off / \mix),
            // 1 = mute (\gate), 2 = insert (duck only while gateBus reports a
            // repetition). Lagged so the duck fades rather than clicks.
            var bbGate = Lag.kr(
                Select.kr(gateMode, [1, 0, 1 - In.kr(gateBus)]),
                0.005);
            // Publish where in the loop the playhead is, in seconds, for the
            // overdub analyser to latch at each onset. READ position, not write:
            // a note played along with what is heard reaches the analysis a
            // part of the round trip after the playhead was where it was played
            // (Looper.analysisLagSecs, which the fold takes off), and its audio
            // is written there by the latency-shifted write head.
            Out.kr(phaseBus, A2K.kr(loopPhase) / BufSampleRate.kr(bufnum));
            BufWr.ar((atWrite * writeFeedback) + (input * recEnable),
                bufnum, writePhase);
            // Output the pre-overdub buffer content only — live input is not
            // monitored, so the player only hears their addition on the next
            // loop pass.
            Out.ar(out, if(notes) { existing * amp * declick * bbGate * noteParts[2] * roll[2] }
                { existing * amp * declick * bbGate });
            // When the roll really starts and lands, for the Looper to show
            // (LooperRoll.serverSaid): 1 started, 0 landed.
            if(notes) {
                SendReply.ar(roll[6], '/looperRoll', 1);
                SendReply.ar(roll[7], '/looperRoll', 0);
            };
            // The playhead and the loop's length, for the drums' roller
            // (rollerGraph); with no bus (-1), nothing: + 0 on bus 0.
            if(notes) {
                Out.ar(\posBus.kr(-1).max(0), [loopPhase, K2A.ar(loopFrames)] * (\posBus.kr(-1) >= 0));
            };
        }
    }

    *loadSynthDefs {
        SynthDef(\looperRec,     LooperSynthDefs.recGraph(false)).add;
        SynthDef(\looperRoller, LooperSynthDefs.rollerGraph).add;
        SynthDef(\looperRecMono, LooperSynthDefs.recGraph(true)).add;
        SynthDef(\looperRecAuto,     LooperSynthDefs.recAutoGraph(false)).add;
        SynthDef(\looperRecAutoMono, LooperSynthDefs.recAutoGraph(true)).add;

        // Free-running analysis monitor for the onset-tuning lamp. It shares
        // the recorder's detection chain by construction rather than by hand,
        // which is the whole point: the lamp fires exactly when a real take
        // would detect a hit.
        //
        // TWO reports, on deliberately different clocks:
        //
        //   /looperMonitor       level only, at replyRate — the input meters.
        //                        15 Hz is as fast as a meter can be read; the
        //                        language pays for every one of these frames
        //                        (an OSC dispatch plus whatever the GUI does
        //                        with it), so the rate is the CPU bill.
        //   /looperMonitorOnset  one message per ONSET, sent on the trigger
        //                        itself, carrying its strength and the level
        //                        at that instant.
        //
        // Sending onsets on their own trigger rather than as a flag polled at
        // replyRate is what lets the level rate drop: the report no longer has
        // to be fast enough to catch a single-frame event. It is also strictly
        // more accurate — no Trig1 stretch, no frame quantisation, and no way
        // for two onsets inside one frame to be reported as one.
        // The level meter reads the input as it arrives; the onsets hear it
        // at the automatic level, as a take would. An onset is reported
        // onsetReportDelay after its trigger (the strength's window), which the
        // responder takes off the time it heard it.
        SynthDef(\looperAnalysisMonitor, { |ana=0, onsetThreshold=0.5, replyRate=15, tapGainBus = -1|
            var raw   = SoundIn.ar(ana);
            var sig   = raw * LooperSynthDefs.tapGain(tapGainBus);
            var trig  = LooperSynthDefs.onsetTrig(sig, onsetThreshold);
            var level = Amplitude.kr(raw, 0.005, 0.05);
            var strength = LooperSynthDefs.onsetStrength(sig);
            SendReply.kr(Impulse.kr(replyRate), '/looperMonitor', [level]);
            SendReply.kr(LooperSynthDefs.onsetReport(trig), '/looperMonitorOnset', [A2K.kr(strength), level]);
        }).add;

        // Overdub meter detection. Same chain again, but instead of a Sweep
        // timebase it latches the engine's published loop position at each
        // onset — so events arrive already in LOOP coordinates and no
        // wall-clock arithmetic is needed to fold several passes onto one grid.
        // Must run AFTER the engine in the node order (Synth.tail) or In.kr
        // reads the previous block's phase.
        SynthDef(\looperOverdubAnalysis, { |ana=0, onsetThreshold=0.5, phaseBus=0, tapGainBus = -1|
            var sig  = SoundIn.ar(ana) * LooperSynthDefs.tapGain(tapGainBus);
            var trig = LooperSynthDefs.onsetTrig(sig, onsetThreshold);
            var strength = LooperSynthDefs.onsetStrength(sig);
            var loopPos  = Latch.kr(In.kr(phaseBus), trig);
            SendReply.kr(LooperSynthDefs.onsetReport(trig), '/looperOverdubOnset', [loopPos, A2K.kr(strength)]);
        }).add;

        SynthDef(\looperTapLevel, LooperSynthDefs.tapLevelGraph).add;
        SynthDef(\looperKeyCapture, LooperSynthDefs.keyCaptureGraph).add;

        LooperSessionRecorder.loadSynthDefs;

        SynthDef(\looperRecPlain,     LooperSynthDefs.recPlainGraph(false)).add;
        SynthDef(\looperRecPlainMono, LooperSynthDefs.recPlainGraph(true)).add;

        SynthDef(\looperEngine,     LooperSynthDefs.engineGraph(false)).add;
        SynthDef(\looperEngineMono, LooperSynthDefs.engineGraph(true)).add;
        SynthDef(\looperClick, { |freq=900, amp=0.25|
            var env = EnvGen.kr(Env.perc(0.001, 0.04), doneAction: 2);
            Out.ar(0, (SinOsc.ar(freq) * env * amp).dup);
        }).add;

        // Brick-wall limiter on the summed output of engine + granular, at
        // unity: the loop goes on at the level it was played, and a sum too
        // hot comes out at 0.95 at most. Sits at the tail so it always runs
        // after the audio sources. Its level was a slider on Perform (Looper
        // level, 0.7 to start) until 2026-11-07: a level into the Loop chain
        // set nothing the Loop strip after it does not, so it went.
        SynthDef(\looperMaster, { |inBus, out=0, breakAmp=1|
            var sig = In.ar(inBus, 2);
            // The break gate. 5 ms is fast enough to feel instantaneous under
            // a foot and slow enough not to click.
            //
            // After the limiter, not before: muting ahead of it would pump the
            // gain reduction on the way in and out of every break.
            var gate = Lag.kr(breakAmp, 0.005);
            Out.ar(out, Limiter.ar(sig, 0.95, 0.01) * gate);
        }).add;

        // The granular voice. `morph` is still the meta-control — it sets the
        // BASE of the texture between frozen drone (0) and beat-locked pulsed
        // scan (1) — and every other control bends that base from a NEUTRAL
        // default, so the untouched synth is bit-for-bit the old one.
        //
        // Multiplicative where morph's base is never zero (size, density);
        // ADDITIVE where the base is zero at one pole (scan, spray). A
        // multiplier there would be dead exactly where you want the control:
        // no amount of scaling gets a frozen drone to drift.
        SynthDef(\looperGranular, LooperSynthDefs.granularGraph).add;
        // The Grains with a clock of their own (the Clock engine).
        SynthDef(\looperGrainClock, LooperSynthDefs.grainClockGraph).add;
    }
}
