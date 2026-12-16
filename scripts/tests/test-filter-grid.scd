// The Envelope Filter on the loop's grid and with a key (2026-12-15): its
// synced LFO counts in the loop's bars (MegaSAFx.gridControls, filterLfo),
// one cycle a note value from bar 1, a beat group, a bar, two bars or the
// loop; its envelope follows itself or another chain (Key, as the
// Compressor's). Its steps (2026-12-16): sixteen values on the same grid,
// in the loop's key if asked (filterStepped, keyControls). The grid a
// reading makes, the key's controls, the settings, and how the grid, the
// key and the step playing travel between MegaSA and the filter's synth.
// What it sounds like, and when each sweep and step starts, is
// scripts/sa/nrt-filter.scd's.

if(~tAssert.isNil) { (thisProcess.nowExecutingPath.dirname +/+ "_harness.scd").load };
~tFile.("test-filter-grid");

{
var g, real, sync, key, srv, sa, d, sent, ctrls, groupSets, r78;
// A grid's table as the synth reads it, its unused slots (1e9) dropped.
real = { |xs| xs.select { |x| x < 1e8 } };
// A message's controls from `from` on, as name -> value, an array sent in
// scsynth's bracket form ($[ ... $]) read back as one.
ctrls = { |msg, from|
    var out = (), i = from, name, vals;
    while { i < msg.size } {
        name = msg[i];
        if(msg[i + 1] == $[) {
            vals = List.new; i = i + 2;
            while { msg[i] != $] } { vals.add(msg[i]); i = i + 1 };
            out.put(name.asSymbol, vals.asArray); i = i + 1;
        } { out.put(name.asSymbol, msg[i + 1]); i = i + 2 };
    };
    out
};

// ---- the grid of a reading ------------------------------------------------
r78 = (numerator: 7, denominator: 8, tau: 0.25, sub: 1, k: 2, loopDur: 3.5);
g = IdentityDictionary.newFrom(MegaSAFx.gridControls(r78));
~tEq.("7/8, two bars: the groups 2+2+3, in quarter notes (the tempo's beat)",
    real.(g[\gridGroups]), [0, 1, 2, 3.5]);
~tEq.("...a bar of 3.5, two bars of 7, the loop 7, bar 1 at its start",
    [real.(g[\gridBars]), real.(g[\gridPairs]), g[\gridCycle], g[\gridPairCycle], g[\gridLoop], g[\gridOffset]],
    [[0, 3.5], [0, 7], 3.5, 7, 7, 0]);
~tEq.("...each table as long as the synth's, padded past the cycle",
    [g[\gridGroups].size, g[\gridBars].size, g[\gridPairs].size, g[\gridGroups].last], MegaSAFx.gridSlots ++ [1e9]);
g = IdentityDictionary.newFrom(MegaSAFx.gridControls((numerator: 4, denominator: 4, tau: 0.5, sub: 1, k: 2, loopDur: 4)));
~tEq.("4/4: a group a quarter, bars of four", [real.(g[\gridGroups]), real.(g[\gridBars]), g[\gridLoop]],
    [[0, 1, 2, 3, 4], [0, 4], 8]);
g = IdentityDictionary.newFrom(MegaSAFx.gridControls(
    (numerator: 7, denominator: 8, tau: 0.125, sub: 1, k: 8, bars: [7, 7, 7, 8, 7, 7, 7, 8], loopDur: 7.25)));
~tEq.("uneven bars, 7+7+7+8 twice: one cycle of them, its last bar's groups 2+2+2+2",
    [real.(g[\gridBars]), real.(g[\gridGroups]).keep(-5), g[\gridCycle], g[\gridLoop]],
    [[0, 3.5, 7, 10.5, 14.5], [11.5, 12.5, 13.5, 14.5].addFirst(10.5), 14.5, 29]);
~tEq.("...two bars: 7+7, then 7+8", real.(g[\gridPairs]), [0, 7, 14.5]);
g = IdentityDictionary.newFrom(MegaSAFx.gridControls(r78.copy.put(\k, 3).put(\loopDur, 5.25)));
~tEq.("three bars of 7/8: two bars' cycle is two of the bars' (an odd count doubled)",
    [real.(g[\gridPairs]), g[\gridPairCycle], g[\gridLoop]], [[0, 7], 7, 10.5]);
g = IdentityDictionary.newFrom(MegaSAFx.gridControls(
    (numerator: 6, denominator: 8, tau: 0.25, sub: 1, k: 2, loopDur: 3, downbeatPhase: 0.75)));
~tEq.("an overdub's reading: bar 1 where its downbeat is (0.75 s of 3 is 1.5 of 6 quarters); 6/8 in two groups",
    [g[\gridOffset], real.(g[\gridGroups])], [1.5, [0, 1.5, 3]]);
g = IdentityDictionary.newFrom(MegaSAFx.gridControls(nil));
~tEq.("no reading: bars of four quarters and no loop length", [real.(g[\gridBars]), g[\gridLoop], g[\gridOffset]],
    [[0, 4], 1e6, 0]);
~tEq.("...nor with a reading that found no meter",
    MegaSAFx.gridControls((numerator: nil, denominator: nil, bpm: nil, loopDur: 5)), MegaSAFx.gridControls(nil));

// ---- the settings -------------------------------------------------------------
sync = MegaSAFx.param(\filterLfoBeats);
~tEq.("LFO Sync: Groups, 1 bar, 2 bars and Loop after 2/1", sync[\choices].keep(-5).collect(_[1]),
    ["2/1", "Groups", "1 bar", "2 bars", "Loop"]);
~tAssert.("...its values in order, so the menu and constrain find each",
    sync[\choices].collect(_[0]) == sync[\choices].collect(_[0]).copy.sort);
~tEq.("...each one's own value, and 1/4 still the default",
    [MegaSAFx.constrain(\filterLfoBeats, 103), MegaSAFx.constrain(\filterLfoBeats, 2), sync[\spec].default], [103, 2, 1]);
~tEq.("...the spec spans them", sync[\spec].maxval, MegaSAFx.gridSyncs.last[0]);
key = MegaSAFx.param(\filterKey);
~tEq.("Key and Key Filter come after Release, at Itself and 20 kHz",
    [MegaSAFx.paramsOf(\filter).collect(_[\name]).indexOf(\filterKey)
        - MegaSAFx.paramsOf(\filter).collect(_[\name]).indexOf(\filterRelease),
        MegaSAFx.paramsOf(\filter).collect(_[\name]).indexOf(\filterKeyFilter)
        - MegaSAFx.paramsOf(\filter).collect(_[\name]).indexOf(\filterKey),
        key[\spec].default, MegaSAFx.param(\filterKeyFilter)[\spec].default],
    [1, 1, 0, 20000]);
~tEq.("...the Key's menu the Compressor's", key[\choices], MegaSAFx.param(\compressorKey)[\choices]);
~tAssert.("Random leaves the Key where it is, as the Compressor's", MegaSAFx.randomKeeps.includes(\filterKey));
~tEq.("the filter follows the tempo, the loop's phase and its grid, and is keyed",
    [\followsTempo, \followsPhase, \followsGrid, \keyed].collect { |k| MegaSAFx.type(\filter)[k] }, [true, true, true, true]);
~tEq.("...only the filter counts in the grid", MegaSAFx.typeKeys.select { |k| MegaSAFx.type(k)[\followsGrid] == true },
    [\filter]);
~tAssert.("its synth reads the grid, the phase bus and the key",
    [\gridGroups, \gridBars, \gridPairs, \gridCycle, \gridPairCycle, \gridLoop, \gridOffset, \phaseBus, \keyBuses,
        \filterKey, \filterKeyFilter].every { |n|
            MegaSAFx.deviceDef(\filter).asSynthDesc.controlNames.collect(_.asSymbol).includes(n) });

// ---- the grid to the synths ------------------------------------------------------
srv = ~tStubServer.();
sa = ~tMegaSA.(srv);
// The grid sets that reached a chain's group: their controls.
groupSets = { |chain| chain.group !? { |grp| srv[\writes].collect(_[1]).select { |m| (m[0] == 15)
    and: { m[1] == grp.nodeID } and: { m.includes(\gridGroups) } }.collect { |m| ctrls.(m, 2) } } ? [] };
~tEq.("before a reading: no grid, the synths' own defaults stand", [sa.grid, groupSets.(sa.guitarChain)], [nil, []]);
sa.setAnalysis(r78.copy.put(\bpm, 120));
~tEq.("a reading: its grid kept", sa.grid, MegaSAFx.gridControls(r78));
~tEq.("...and sent to every built chain's group, as the tempo is (the loop's is built with a Looper)",
    sa.chains.select(_.built).collect { |c| groupSets.(c).last !? { |s| s[\gridGroups] } },
    MegaSAFx.gridControls(r78)[1] ! sa.chains.select(_.built).size);
~tEq.("...every chain keeping it for its next build", sa.chains.collect(_.grid).asSet.size, 1);
d = sa.insertDevice(\bass, nil, \filter);
sent = srv[\writes].collect(_[1]).select { |m| (m[0] == 15) and: { m[1] == d.node.nodeID } and: { m.includes(\gridGroups) } };
~tEq.("a filter put in a chain after the reading gets the grid after its start (its group heard it before)",
    sent.collect { |m| ctrls.(m, 2)[\gridBars] }, [MegaSAFx.gridControls(r78)[3]]);
~tAssert.("...and the key busses with its start, as a Compressor does",
    srv[\writes].collect(_[1]).detect { |m| (m[0] == 9) and: { m[2] == d.node.nodeID } } !? { |m| m.includes(\keyBuses) } == true);
sa.bassChain.build(sa.guitarChain.group, \addToTail, 0.5);
~tEq.("a chain built again sends its new group the grid", groupSets.(sa.bassChain).size, 1);
sa.free;
}.value;

// ---- the steps --------------------------------------------------------------------
{
var g, key, srv, sa, l, names, knobs, lane, steps, sync, heard, ctl, node;
g = IdentityDictionary.newFrom(MegaSAFx.gridControls(
    (numerator: 7, denominator: 8, tau: 0.125, sub: 1, k: 8, bars: [7, 7, 7, 8, 7, 7, 7, 8], loopDur: 7.25)));
~tEq.("the grid says how many segments a cycle holds: 7+7+7+8's thirteen groups, four bars, two pairs",
    [g[\gridGroupCount], g[\gridBarCount], g[\gridPairCount]], [13, 4, 2]);
g = IdentityDictionary.newFrom(MegaSAFx.gridControls(nil));
~tEq.("...with no reading, four quarters, a bar, a pair (the bar twice)",
    [g[\gridGroupCount], g[\gridBarCount], g[\gridPairCount]], [4, 1, 1]);

// The loop's key as the In key reads it.
key = MegaSAFx.keyControls((root: 4, pcs: [2, 4, 7, 9, 11], cents: 26));
~tEq.("E minor pentatonic, 26 cents sharp: each pitch class to its nearest note, the lower on a tie, and the tuning",
    key, [\keySnap, [-1, 1, 0, -1, 0, -1, 1, 0, -1, 0, -1, 0], \keyTune, 0.26]);
~tEq.("...every snap lands on one of its notes",
    (0 .. 11).every { |pc| [2, 4, 7, 9, 11].includes((pc + key[1][pc]).mod(12)) }, true);
~tEq.("no key: the nearest semitone, untuned", MegaSAFx.keyControls(nil), [\keySnap, 0 ! 12, \keyTune, 0]);
// (D halfway between C and E goes to C; A to G, a whole tone down, not B
// flat's three up; B flat to C.)
~tEq.("a triad (an unsure key) snaps to its three notes",
    MegaSAFx.keyControls((root: 0, pcs: [0, 4, 7], cents: 0))[1], [0, -1, -2, 1, 0, -1, 1, 0, -1, -2, 2, 1]);

// The settings.
names = MegaSAFx.paramsOf(\filter).collect(_[\name]);
knobs = MegaSAFx.paramsOf(\filter).reject { |p| p[\lane].notNil }.collect(_[\name]);
lane = MegaSAFx.paramsOf(\filter).select { |p| p[\lane].notNil };
~tEq.("the five step settings come after the LFO's, before Makeup and Output",
    knobs.copyRange(knobs.indexOf(\filterLfoHz), knobs.size - 1),
    [\filterLfoHz, \filterStepAmount, \filterStepSync, \filterStepCount, \filterStepGlide, \filterStepKey,
        \filterMakeup, \filterOutput]);
~tEq.("...and the sixteen values are one lane, in order, -36..36 semitones from 0",
    [lane.collect(_[\name]), lane.collect(_[\step]), lane.collect(_[\lane]).asSet.asArray,
        lane.collect { |p| [p[\spec].minval, p[\spec].maxval, p[\spec].step, p[\spec].default] }.asSet.asArray],
    [MegaSAFx.filterStepNames, (0 .. 15), [\filterSteps], [[-36, 36, 1, 0]]]);
~tEq.("...which says its count and title", [MegaSAFx.laneCount(\filterSteps), MegaSAFx.laneTitle(\filterSteps)],
    [\filterStepCount, "Cutoff steps"]);
sync = MegaSAFx.param(\filterStepSync);
~tEq.("Step Sync: note values, then Groups, 1 bar and 2 bars; Groups by default",
    [sync[\choices].collect(_[1]), sync[\spec].default],
    [["1/16", "1/8 T", "1/8", "1/4 T", "1/8 D", "1/4", "1/4 D", "1/2", "1/1", "Groups", "1 bar", "2 bars"], 101]);
~tAssert.("...its values in order, so the menu and constrain find each",
    sync[\choices].collect(_[0]) == sync[\choices].collect(_[0]).copy.sort);
~tEq.("...each its own value; Steps 1..16, 16 by default; a step held to its range",
    [MegaSAFx.constrain(\filterStepSync, 102), MegaSAFx.constrain(\filterStepSync, 1 / 3),
        MegaSAFx.constrain(\filterStepCount, 0), MegaSAFx.constrain(\filterStepCount, 40),
        MegaSAFx.param(\filterStepCount)[\spec].default, MegaSAFx.constrain(\filterStep4, 50)],
    [102, 1 / 3, 1, 16, 16, 36]);
~tEq.("as they start the steps move nothing: all at 0, Step Amt 100 %, Glide 0, In key Off",
    [MegaSAFx.filterStepNames.collect { |n| MegaSAFx.param(n)[\spec].default }.asSet.asArray,
        MegaSAFx.param(\filterStepAmount)[\spec].default, MegaSAFx.param(\filterStepGlide)[\spec].default,
        MegaSAFx.param(\filterStepKey)[\spec].default],
    [[0], 1, 0, 0]);
~tAssert.("its synth reads the steps, the grid's counts and the key",
    (MegaSAFx.filterStepNames ++ [\filterStepAmount, \filterStepSync, \filterStepCount, \filterStepGlide,
        \filterStepKey, \gridGroupCount, \gridBarCount, \gridPairCount, \keySnap, \keyTune]).every { |n|
            MegaSAFx.deviceDef(\filter).asSynthDesc.controlNames.collect(_.asSymbol).includes(n) });

// The key and the step playing, between MegaSA and the synth.
srv = ~tStubServer.();
sa = ~tMegaSA.(srv);
l = ~tLooper.();
Routine { sa.attachLooper(l) }.next;
~tEq.("a Looper with no key: no key controls, the synths' own stand", sa.grid, nil);
l.changed(\loopKey, (root: 4, pcs: [2, 4, 7, 9, 11], cents: 26));
~tEq.("the Looper's key goes with the grid", sa.grid, MegaSAFx.keyControls((root: 4, pcs: [2, 4, 7, 9, 11], cents: 26)));
ctl = { |chain| chain.group !? { |grp| srv[\writes].collect(_[1]).select { |m| (m[0] == 15)
    and: { m[1] == grp.nodeID } and: { m.includes(\keySnap) } } } ? [] };
~tAssert.("...to every built chain's group", sa.chains.select(_.built).every { |c| ctl.(c).size == 1 });
sa.setAnalysis((numerator: 7, denominator: 8, tau: 0.25, sub: 1, k: 2, loopDur: 3.5, bpm: 120));
~tEq.("a reading after it: the grid and the key together",
    sa.grid, MegaSAFx.gridControls((numerator: 7, denominator: 8, tau: 0.25, sub: 1, k: 2, loopDur: 3.5, bpm: 120))
        ++ MegaSAFx.keyControls((root: 4, pcs: [2, 4, 7, 9, 11], cents: 26)));
l.changed(\loopKey, nil);
~tEq.("the key cleared: back to no key, the grid kept",
    sa.grid.keep(-4), MegaSAFx.keyControls(nil));
heard = List.new;
sa.addDependant({ |obj, what ...args| if(what == \fxStep) { heard.add(args) } });
node = sa.device(\filter).node;
sa.prStepHeard(node.nodeID, 5);
sa.prStepHeard(99999, 2);
~tEq.("the filter's synth says its step: kept by the device and said; a node of no device's, nothing",
    [sa.fxSteps[\filter], heard.asArray], [5, [[\filter, 5]]]);
sa.free;
}.value;
