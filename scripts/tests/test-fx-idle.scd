// The settings that do nothing as a device's settings stand
// (MegaSAFx.idleSettings, 2026-12-16): the Effects editor fades them, as the
// Grains pane fades what its engine does not read. Each type's rules, and
// that every name a rule gives is a setting of its type.

if(~tAssert.isNil) { (thisProcess.nowExecutingPath.dirname +/+ "_harness.scd").load };
~tFile.("test-fx-idle");

{
var idle = { |type, given| MegaSAFx.idleSettings(type, given !? { |g| IdentityDictionary.newFrom(g) }).asSet };
var steps = { |vals| MegaSAFx.filterStepNames.collect { |n, i| [n, vals[i] ? 0] }.flatten };

// ---- the Envelope Filter ------------------------------------------------------------
~tEq.("the filter as it starts: Drive (Type Morph), Key Filter (keyed by itself), LFO Rate (Sync 1/4) and the steps' Amt, Sync, Steps, Glide (all at 0)",
    idle.(\filter), Set[\filterDrive, \filterKeyFilter, \filterLfoHz, \filterStepAmount, \filterStepSync, \filterStepCount, \filterStepGlide]);
~tEq.("...Type High-pass: Morph too", idle.(\filter, [\filterType, 1]) - idle.(\filter), Set[\filterMorph]);
~tEq.("...Type Ladder: Drive no more, Morph faded", [idle.(\filter, [\filterType, 6]).includes(\filterDrive),
    idle.(\filter, [\filterType, 6]).includes(\filterMorph)], [false, true]);
~tEq.("...Type Vowel: Morph and Drive", idle.(\filter, [\filterType, 5]).sect(Set[\filterMorph, \filterDrive, \filterStepKey]),
    Set[\filterMorph, \filterDrive]);
~tEq.("...Type Comb: In key too, as the comb is always in the key",
    idle.(\filter, [\filterType, 7]).sect(Set[\filterMorph, \filterDrive, \filterStepKey]), Set[\filterMorph, \filterDrive, \filterStepKey]);
~tEq.("...keyed by the drums: Key Filter no more", idle.(\filter, [\filterKey, 4]).includes(\filterKeyFilter), false);
~tEq.("...LFO Sync Free: Rate no more", idle.(\filter, [\filterLfoBeats, 0]).includes(\filterLfoHz), false);
~tEq.("...LFO Amt 0: the LFO's Wave, Sync and Rate", idle.(\filter, [\filterLfoAmount, 0]).sect(Set[\filterLfoWave, \filterLfoBeats, \filterLfoHz]),
    Set[\filterLfoWave, \filterLfoBeats, \filterLfoHz]);
~tEq.("...Envelope 0: Sense, Release, Key and Key Filter", idle.(\filter, [\filterEnvAmount, 0, \filterKey, 4]).sect(Set[\filterSense, \filterRelease, \filterKey, \filterKeyFilter]), Set[\filterSense, \filterRelease, \filterKey, \filterKeyFilter]);
~tEq.("...a step drawn: none of the steps' settings", idle.(\filter, steps.([0, 0, 7])).sect(Set[\filterStepAmount,
    \filterStepSync, \filterStepCount, \filterStepGlide]), Set[]);
~tEq.("...a step drawn but Step Amt 0: Sync, Steps and Glide, not Amt itself",
    idle.(\filter, steps.([0, 0, 7]) ++ [\filterStepAmount, 0]).sect(Set[\filterStepAmount, \filterStepSync, \filterStepCount, \filterStepGlide]),
    Set[\filterStepSync, \filterStepCount, \filterStepGlide]);
~tEq.("...In key never but with Comb (it puts Frequency in the key), nor a step's value",
    (idle.(\filter) ++ idle.(\filter, [\filterStepAmount, 0])).select { |n| (n == \filterStepKey) or: { n.asString.beginsWith("filterStep") and: { n.asString.last.isDecDigit } } },
    Set[]);

// ---- the others ---------------------------------------------------------------------
~tEq.("Pitch Shift in FFT mode: Window and the two spreads; PitchShift none",
    [idle.(\shifter, [\shifterMode, 1]), idle.(\shifter)], [Set[\shifterWindow, \shifterPitchSpread, \shifterTimeSpread], Set[]]);
~tEq.("Dual Delay at LFO > Time 0: the wobble's Rate, Min and Max; as it starts none",
    [idle.(\delay, [\delayModDepth, 0]), idle.(\delay)], [Set[\delayLfoHz, \delayLfoMin, \delayLfoMax], Set[]]);
~tEq.("Compressor keyed by itself: Key Filter; by the drums none",
    [idle.(\compressor), idle.(\compressor, [\compressorKey, 4])], [Set[\compressorKeyFilter], Set[]]);
~tEq.("Crusher, Post-Filter off: Post Freq; on none",
    [idle.(\redux), idle.(\redux, [\reduxPostFilter, 1])], [Set[\reduxPostOctaves], Set[]]);
~tEq.("Tremolo synced: Rate; Free none", [idle.(\tremolo, [\tremoloSync, 0.5]), idle.(\tremolo)], [Set[\tremoloRate], Set[]]);
~tEq.("Rhythm Echo from the note: Length and Sense; on the grid none",
    [idle.(\rhythmEcho), idle.(\rhythmEcho, [\rhythmEchoMode, 1])], [Set[\rhythmEchoLength, \rhythmEchoSense], Set[]]);
~tEq.("a type with no rules, or none at all: nothing", [idle.(\echo), idle.(\nothing)], [Set[], Set[]]);

// ---- every rule names its own type's settings ------------------------------------------
~tAssert.("every name a rule can give is a setting of its type",
    MegaSAFx.typeKeys.every { |t|
        var names = MegaSAFx.paramsOf(t).collect(_[\name]);
        // Each setting at its lowest and highest: every rule's both ways.
        var lows = names.collect { |n| [n, MegaSAFx.param(n)[\spec].minval] }.flatten;
        var highs = names.collect { |n| [n, MegaSAFx.param(n)[\spec].maxval] }.flatten;
        (idle.(t, lows) ++ idle.(t, highs) ++ idle.(t)).every { |n| names.includes(n) }
    });
}.value;
