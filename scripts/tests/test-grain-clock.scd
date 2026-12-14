// The Grains' Clock engine on the Looper's side (LooperGrains; roadmap item
// 23 idea 2, docs/dev/microsound.md): the beat groups worked out from a
// reading, the engine switch, its args, and its presets. The graph itself is
// rendered by scripts/sa/nrt-grain-clock.scd.

if(~tAssert.isNil) { (thisProcess.nowExecutingPath.dirname +/+ "_harness.scd").load };
~tFile.("test-grain-clock");

// ---- the beat groups (LooperGrains.groupGrid) ---------------------------------
{
var g, r;
// Two bars of 7/8 at 0.2 s an eighth: 2+2+3 twice.
r = (numerator: 7, denominator: 8, tau: 0.2, sub: 1, k: 2, n: 14);
g = LooperGrains.groupGrid(r, 2.8);
~tEq.("7/8 twice: six groups", g[\count], 6);
~tEqArray.("...their heads (0, 0.4, 0.8 a bar)", g[\heads].keep(6), [0, 0.4, 0.8, 1.4, 1.8, 2.2], 1e-9);
~tEqArray.("...their lengths (2+2+3 eighths)", g[\lens].keep(6), [0.4, 0.4, 0.6, 0.4, 0.4, 0.6], 1e-9);
~tEq.("...the beat is an eighth, as the count has it", g[\beat], 0.2);
~tAssert.("...unused heads lie past any time", g[\heads].drop(6).every { |h| h >= 1e9 });
~tEq.("...the arrays fill the buffers' slots", [g[\heads].size, g[\lens].size],
    [LooperSynthDefs.groupSlots, LooperSynthDefs.groupSlots]);

// Uneven bars, 7+7+7+8 at 0.25: three bars of 2+2+3, then 2+2+2+2.
r = (numerator: 7, denominator: 8, tau: 0.25, sub: 1, bars: [7, 7, 7, 8], k: 4);
g = LooperGrains.groupGrid(r, 29 * 0.25);
~tEq.("7+7+7+8: thirteen groups", g[\count], 13);
~tEqArray.("...the eight's four pairs at the end", g[\lens].copyRange(9, 12), [0.5, 0.5, 0.5, 0.5], 1e-9);
~tNear.("...the eight's first group on its downbeat (21 eighths in)", g[\heads][9], 21 * 0.25);

// The downbeat late in the loop: heads moved by it, wrapped, still rising.
r = (numerator: 4, denominator: 4, tau: 0.5, sub: 1, k: 1, downbeatPhase: 1.6);
g = LooperGrains.groupGrid(r, 2.0);
~tEqArray.("a downbeat at 1.6 s: the heads wrap round the loop, in order", g[\heads].keep(4), [0.1, 0.6, 1.1, 1.6], 1e-9);
~tEq.("...the grid's offset is the downbeat", g[\offset], 1.6);

g = LooperGrains.groupGrid(nil, 4.0);
~tEq.("no reading: a beat of a quarter of the loop, no groups", [g[\beat], g[\count]], [1.0, 0]);
}.value;

// ---- the engine on a Looper ------------------------------------------------------
{
var buf = { |n| (bufnum: n, numFrames: 48000 * 60, copyData: { |self ... args| self }) };
var stubBuf = { |n| (bufnum: n, setn: { |self ... args| self }) };
var r78 = (numerator: 7, denominator: 8, tau: 0.25, sub: 1, k: 2, n: 14, loopDur: 3.5, bpm: 120);
var l, old, made, srv, news;
l = ~tLooper.();
srv = ~tGet.(l, \server);
~tPut.(l, \state, \playing);
~tPut.(l, \buffer, buf.(11));
~tPut.(l, \loopFrames, 168000);
~tPut.(l, \lastResult, r78);
// The s_news sent from `from` on, as [def, node]
news = { |from| srv[\msgs].copyToEnd(from).select { |m| m[0] == 9 }.collect { |m| [m[1].asSymbol, m[2]] } };

// Off: switching sends nothing.
made = srv[\msgs].size;
l.granularEngine = 1;
~tEq.("switching while the Grains are off starts nothing", srv[\msgs].size, made);
~tEq.("...but the engine is set", l.granularEngine, 1);
l.granularEngine = 0;

// No buffers yet (a toggle racing construction): Cloud plays, not a Clock on buffer 0.
l.granularEngine = 1;
made = srv[\msgs].size;
l.toggleGranular;
~tEq.("Clock with no buffers yet: Cloud's synth plays instead", news.(made).collect(_[0]), [\looperGranular]);
~tAssert.("...given none of the Clock's args", ~tLastSet.(l, ~tGet.(l, \granularSynth), \headsBuf).isNil);
l.toggleGranular;
l.granularEngine = 0;

// With its buffers: Cloud on, then switched to Clock while it plays.
~tPut.(l, \hannBuf, stubBuf.(70));
~tPut.(l, \headsBuf, stubBuf.(71));
~tPut.(l, \lensBuf, stubBuf.(72));
l.toggleGranular;
old = ~tGet.(l, \granularSynth);
~tEq.("Cloud on: the Warp1 synth", news.(0).last[0], \looperGranular);
made = srv[\msgs].size;
l.granularDivision = 4;
l.granularEngine = 1;
~tEq.("switched to Clock while playing: a Clock synth starts", news.(made).collect(_[0]), [\looperGrainClock]);
// (The stub server gives every synth node 1000, so the old one's n_set is looked
// for as sent, before the new one's s_new.)
~tAssert.("...the old one fades (amp 0)", srv[\msgs].copyToEnd(made).any { |m|
    (m[0] == 15) and: { m[1] == old.nodeID } and: { m.copyToEnd(2) == [\amp, 0] } });
~tEq.("...the Clock's beat is the reading's eighth, in the loop's time", ~tLastSet.(l, ~tGet.(l, \granularSynth), \tau), 0.25);
~tEq.("...its group buffers and Hann window are the part's", [\headsBuf, \lensBuf, \envbuf].collect { |k|
    ~tLastSet.(l, ~tGet.(l, \granularSynth), k) }, [71, 72, 70]);
~tEq.("...and it starts from the controls set before", ~tLastSet.(l, ~tGet.(l, \granularSynth), \division), 4);

// Half-time: Cloud's window doubles, the Clock's beat stays the loop's.
made = srv[\msgs].size;
l.grainsPart.setTau(0.5);
~tEq.("half-time's tau does not reach the Clock", srv[\msgs].size, made);
~tPut.(l, \loopFrames, 336000);
l.prGranularFollow;
~tEq.("a loop change: the Clock keeps the reading's beat", ~tLastSet.(l, ~tGet.(l, \granularSynth), \tau), 0.25);

// The window menu: Hann is the Clock's own buffer, not Warp1's -1.
l.granularEnv = 1;
l.granularEnv = 0;
~tEq.("the window back to Hann on the Clock: its buffer, never -1", ~tLastSet.(l, ~tGet.(l, \granularSynth), \envbuf), 70);

// Groups: on with a reading, off without one (the grid plays).
l.granularGroups = true;
~tEq.("groups on, with a reading: the synth plays the groups", ~tLastSet.(l, ~tGet.(l, \granularSynth), \groups), 1);
~tPut.(l, \lastResult, nil);
l.granularGroups = true;
~tEq.("...with no reading there are none: the grid", ~tLastSet.(l, ~tGet.(l, \granularSynth), \groups), 0);
l.toggleGranular;
}.value;

// ---- the pulsars ------------------------------------------------------------------
{
var buf = { |n| (bufnum: n, numFrames: 48000 * 60, copyData: { |self ... args| self }) };
var stubBuf = { |n| (bufnum: n, setn: { |self ... args| self }) };
var r78 = (numerator: 7, denominator: 8, tau: 0.25, sub: 1, k: 2, n: 14, loopDur: 3.5, bpm: 120);
var l, g, p, srv, made;
// The ramp's plan: which way, and for how long.
p = LooperGrains.pulsarRampPlan(0, false, nil, 4, 2.0);
~tEq.("the ramp from the grid: up to the tone over the whole 4 loops", [p[\to], p[\dur]], [1, 8.0]);
p = LooperGrains.pulsarRampPlan(0.75, false, nil, 4, 2.0);
~tEq.("...from above the middle: down, for its share of the way", [p[\to], p[\dur]], [0, 6.0]);
p = LooperGrains.pulsarRampPlan(0.3, true, 1, 4, 2.0);
~tEq.("...pressed while it runs up: it turns round, from where it is", [p[\to], p[\dur]], [0, 2.4]);

l = ~tLooper.();
srv = ~tGet.(l, \server);
~tPut.(l, \state, \playing);
~tPut.(l, \buffer, buf.(11));
~tPut.(l, \loopFrames, 168000);
~tPut.(l, \lastResult, r78);
~tPut.(l, \hannBuf, stubBuf.(70));
~tPut.(l, \headsBuf, stubBuf.(71));
~tPut.(l, \lensBuf, stubBuf.(72));

// Refused on Cloud, and said.
made = List.new;
l.addDependant({ |who, what ... args| if(what == \refused) { made.add(args[0]) } });
l.togglePulsarRamp;
~tEq.("the ramp on Cloud: refused, and said", [l.pulsarRamping, made.asArray], [false, [\pulsarRamp]]);

l.granularEngine = 1;
l.granularPulsar = 0.6;
l.granularMask = 0.4;
l.granularOctave = 3;
l.toggleGranular;
g = ~tGet.(l, \granularSynth);
~tEq.("the Clock starts with the pulsars' rate, mask and octave", [\pulsar, \mask, \octave].collect { |k| ~tLastSet.(l, g, k) },
    [0.6, 0.4, 3]);
~tEq.("...and says how many beat groups it has to mask by (7/8 twice: 6)", ~tLastSet.(l, g, \groupCount), 6);
l.granularPulsar = 0.9;
~tEq.("Rate reaches the running synth", ~tLastSet.(l, g, \pulsar), 0.9);
l.granularOctave = 7;
~tEq.("the octave is held to 1..4", l.granularOctave, 4);

// A take of no chords: the key's root in every slot (the pulsars' tone).
~tPut.(l, \keyPart, nil);
~tEq.("no chords and no key: roots of 0", l.prGranularChordArgs[1][3].asSet.asArray, [0]);
l.keyPart.instVarPut(\key, (root: 9));
~tEq.("no chords, a key of A: 9 in every slot", l.prGranularChordArgs[1][3].asSet.asArray, [9]);
~tPut.(l, \lastResult, r78.copy.put(\chordSegments, [(start: 0, root: 2), (start: 1, root: 7)]));
~tEq.("chords: their roots, the key not used", l.prGranularChordArgs[1][3].keep(2), [2, 7]);

// The ramp runs: up from 0.9 is down (above the middle), and says so.
l.togglePulsarRamp;
~tEq.("the ramp starts: running, on its way down from 0.9", [l.pulsarRamping, ~tGet.(l, \pulsarTarget)], [true, 0]);
l.togglePulsarRamp;
~tEq.("...pressed again: still running, turned round, up", [l.pulsarRamping, ~tGet.(l, \pulsarTarget)], [true, 1]);
l.cancelPulsarRamp;
~tEq.("cancelled: stopped where it got to", l.pulsarRamping, false);
l.toggleGranular;
}.value;

// ---- Repeat and the level (docs/dev/microsound.md, "Uniform, quiet and boring") ----
{
var buf = { |n| (bufnum: n, numFrames: 48000 * 60, copyData: { |self ... args| self }) };
var stubBuf = { |n| (bufnum: n, setn: { |self ... args| self }) };
// A buffer that keeps what it was last sent.
var recBuf = { |n| (bufnum: n, setn: { |self, at, vals| self[\sent] = vals; self }) };
var r78 = (numerator: 7, denominator: 8, tau: 0.25, sub: 1, k: 2, n: 14, loopDur: 3.5, bpm: 120);
var l, g, heads, asked = List.new, said = List.new, rb, sb, t1, t2, seed;
// What a window keeps of the level it reads: its mean square.
~tEqArray.("the windows' power: Hann 3/8, Plateau, Percussive and Swell (the same shape reversed)",
    (0 .. 3).collect { |i| LooperGrains.windowPower(i) }, [0.375, 0.8125, 0.125, 0.125], 0.002);
~tEq.("...one past the menu, or none, is Hann's", [LooperGrains.windowPower(nil), LooperGrains.windowPower(-1)], [0.375, 0.375]);

// Where Repeat reads: each group's head, moved onto the note within 60 ms.
g = LooperGrains.groupGrid(r78, 3.5);
heads = LooperGrains.repeatHeads(g, { |f, within| asked.add(within);
    // a note 20 ms after the head at 1.75 s, and one 10 ms before the one at 2.75 s
    case { f == 84000 } { 84960 } { f == 132000 } { 131520 } { nil } }, 48000);
~tEqArray.("Repeat reads each group's head (7/8 twice: 0, 0.5, 1, 1.75, 2.25, 2.75 s), on its note where one is near",
    heads.keep(6), [0, 0.5, 1.0, 1.77, 2.25, 2.74], 1e-9);
~tEq.("...asking for a note within the roll's 60 ms", asked.asSet.asArray, [0.06 * 48000]);
~tEq.("...a value for every slot, 0 past the groups", [heads.size, heads.drop(6).asSet.asArray],
    [LooperSynthDefs.groupSlots, [0]]);

// Shuffle's table: a note for every slot, drawn by the seed.
t1 = LooperGrains.shuffleTable([0.02, 1.77, 2.5], 1024, 12345);
~tEq.("Shuffle: a note for each of the slots, every one a note of the take", [t1.size, t1.asSet.asArray.sort], [1024, [0.02, 1.77, 2.5]]);
~tEq.("...the same seed, the same order (it repeats every pass)", LooperGrains.shuffleTable([0.02, 1.77, 2.5], 1024, 12345), t1);
t2 = LooperGrains.shuffleTable([0.02, 1.77, 2.5], 1024, 54321);
~tAssert.("...another seed, another order", t1 != t2);
~tAssert.("...each note drawn about as often (a third of the slots each, within 5 %)",
    [0.02, 1.77, 2.5].every { |n| ((t1.occurrencesOf(n) / 1024) - (1 / 3)).abs < 0.05 },
    [0.02, 1.77, 2.5].collect { |n| t1.occurrencesOf(n) }.asString);
~tEq.("...no notes: the fallback's points", LooperGrains.shuffleTable(nil, 8, 7, [0.5, 1.0]).asSet.asArray.sort, [0.5, 1.0]);
~tEq.("...a seed of 2147483646 still draws (Floats: no Integer overflow)",
    LooperGrains.shuffleTable([1, 2], 64, 2147483646).every { |x| (x == 1) or: { x == 2 } }, true);

// On a Looper: the Clock's args, the switch, the window's power.
l = ~tLooper.();
~tPut.(l, \state, \playing);
~tPut.(l, \buffer, buf.(11));
~tPut.(l, \loopFrames, 168000);
~tPut.(l, \lastResult, r78);
~tPut.(l, \hannBuf, stubBuf.(70));
~tPut.(l, \headsBuf, stubBuf.(71));
~tPut.(l, \lensBuf, stubBuf.(72));
rb = recBuf.(73);
~tPut.(l, \repeatBuf, rb);
sb = recBuf.(74);
~tPut.(l, \shuffleBuf, sb);
l.slicesPart.instVarPut(\starts, [960, 84960, 120000]);
l.slicesPart.instVarPut(\period, 168000);
l.addDependant({ |who, what, val| if(what == \granularReads) { said.add(val) } });
l.granularEngine = 1;
l.toggleGranular;
g = ~tGet.(l, \granularSynth);
~tEq.("the Clock starts reading where the loop plays, its Repeat and Shuffle buffers given, made up for Hann, no accent",
    [\reads, \repeatBuf, \shuffleBuf, \shuffleSlots, \winPow, \accent].collect { |k| ~tLastSet.(l, g, k) },
    [0, 73, 74, 1024, 0.375, 0]);
~tEqArray.("...the buffer holds the group heads on their notes (20 ms after 0 and 1.75 s)",
    rb[\sent].keep(6), [0.02, 0.5, 1.0, 1.77, 2.25, 2.75], 1e-9);
l.granularReads = 1;
~tEq.("Repeat: the synth told, and said", [~tLastSet.(l, g, \reads), l.granularReads, said.asArray], [1, 1, [1]]);
sb[\sent] = nil;
l.granularReads = 2;
seed = l.grainsPart.shuffleSeed;
~tEq.("Shuffle: the synth told, a table drawn from the take's notes (0.02, 1.77, 2.5 s) by its seed",
    [~tLastSet.(l, g, \reads), sb[\sent]], [2, LooperGrains.shuffleTable([0.02, 1.77, 2.5], 1024, seed)]);
l.granularReads = 2;
~tAssert.("...chosen again: another order", (l.grainsPart.shuffleSeed != seed) and: { sb[\sent] != LooperGrains.shuffleTable([0.02, 1.77, 2.5], 1024, seed) });
l.granularReads = 9;
~tEq.("...past the names: held to Shuffle", l.granularReads, 2);
l.granularAccent = 0.6;
l.granularAccent = 3;
~tEq.("the accent reaches the synth, held to 0..1", [~tLastSet.(l, g, \accent), l.granularAccent], [1, 1]);
l.granularEnv = 2;
~tEqArray.("a Percussive window: what it keeps reaches the Clock", [~tLastSet.(l, g, \winPow)], [0.125], 0.002);
rb[\sent] = nil;
l.slicesPart.instVarPut(\starts, [960, 48960]);
l.slicesPart.sync;
~tEqArray.("the slices moved: where Repeat reads moves with them (a note 20 ms after 1.0 s now)",
    rb[\sent].keep(3), [0.02, 0.5, 1.02], 1e-9);
~tEq.("...and Shuffle draws from the new notes, in the same order", sb[\sent],
    LooperGrains.shuffleTable([0.02, 1.02], 1024, l.grainsPart.shuffleSeed));
l.granularEngine = 0;
rb[\sent] = nil;
l.slicesPart.sync;
~tEq.("...on Cloud nothing is sent (the Clock sends it when it starts)", rb[\sent], nil);
l.granularEnv = 0;
~tAssert.("...and Cloud's window change sends no winPow", ~tGet.(l, \server)[\msgs].last.includes(\winPow).not);
l.toggleGranular;
}.value;

// ---- presets ---------------------------------------------------------------------
{
var l = ~tLooper.(), data, clean, warnings = List.new;
l.granularReads = 2;
l.granularAccent = 0.4;
data = l.granularPresetData("shuffle");
~tEq.("a preset keeps what the Clock reads, by name, and its accent, and reads them back",
    [data[\reads], data[\accent], l.prValidateGranularPreset(data, warnings)[\reads], l.prValidateGranularPreset(data, warnings)[\accent]],
    ["Shuffle", 0.4, 2, 0.4]);
data.removeAt(\reads); data.removeAt(\accent);
~tEq.("...one from before them reads where the loop plays, every grain as loud, without a warning",
    [l.prValidateGranularPreset(data, warnings)[\reads], l.prValidateGranularPreset(data, warnings)[\accent], warnings.size], [0, 0.0, 0]);
data[\repeat] = true;
~tEq.("...one of Repeat's first build (repeat: true) repeats", l.prValidateGranularPreset(data, warnings)[\reads], 1);
data.removeAt(\repeat);
data[\reads] = "Backwards";
~tEq.("...an unknown one reads where the loop plays, and is said", [l.prValidateGranularPreset(data, warnings)[\reads], warnings.size], [0, 1]);
l.applyGranularPreset(l.granularPresetData("x").put(\reads, "Repeat"));
~tEq.("...applied, it sets what the Clock reads", l.granularReads, 1);
warnings = List.new;
l.granularEngine = 1;
l.granularGroups = true;
l.granularDivision = 3;
l.granularScatter = 0.4;
l.granularLength = 2;
data = l.granularPresetData("clock");
~tEq.("a Clock preset says its engine by name", data[\engine], "Clock");
clean = l.prValidateGranularPreset(data, warnings);
~tEq.("...and reads back as it was", [clean[\engine], clean[\groups], clean[\division], clean[\scatter], clean[\length]],
    [1, true, 3.0, 0.4, 2.0]);
~tEq.("...with nothing to correct", warnings.size, 0);
// A preset from before the Clock: Cloud, the Clock's controls at their defaults, no warnings.
data.removeAt(\engine); data.removeAt(\groups); data.removeAt(\division); data.removeAt(\scatter); data.removeAt(\length);
warnings = List.new;
clean = l.prValidateGranularPreset(data, warnings);
~tEq.("an older preset: Cloud, a grain a beat, on the grid, half a pulse", [clean[\engine], clean[\groups], clean[\division],
    clean[\scatter], clean[\length]], [0, false, 1.0, 0.0, 0.5]);
~tEq.("...without a warning", warnings.size, 0);
data[\engine] = "Pulsar";
warnings = List.new;
clean = l.prValidateGranularPreset(data, warnings);
~tEq.("an unknown engine: Cloud, and said", [clean[\engine], warnings.size], [0, 1]);
l.applyGranularPreset(l.granularPresetData("x").put(\engine, "Cloud"));
~tEq.("applying a Cloud preset sets the engine back", l.granularEngine, 0);
}.value;

// ---- what each engine leaves alone (LooperGrains.idleKeys) ------------------------
// The Grains pane fades them. A control is idle on an engine exactly when
// that engine's synth has no input for it: checked against the two graphs,
// so a control one of them gains or loses shows here.
{
var cloud = LooperSynthDefs.granularGraph.def.argNames, clock = LooperSynthDefs.grainClockGraph.def.argNames;
// Every control the pane shows, and the synth input it sets (the pulsars'
// Ramp and its loops run Rate, \pulsar).
var inputs = LooperGrains.presetFields.collect { |f| [f[1], if(f[0] == \spray) { \sprayMs } { f[0] }] }
    ++ [[\granularGroups, \groups], [\granularReads, \reads], [\granularEnv, \envbuf],
        [\granularFollowChords, \follow], [\pulsarRamp, \pulsar], [\pulsarLoops, \pulsar]];
var idleOn = { |names| inputs.reject { |kv| names.includes(kv[1]) }.collect(_[0]).asSet };
~tEq.("Cloud leaves alone just the controls its graph has no input for",
    LooperGrains.idleKeys(0).asSet, idleOn.(cloud));
~tEq.("the Clock leaves alone just the controls its graph has no input for",
    LooperGrains.idleKeys(1).asSet, idleOn.(clock));
~tEq.("...the Clock: Morph, Size, Density, Size random, Scan and Gravity",
    LooperGrains.idleKeys(1).copy.sort, [\granularDensity, \granularGravity, \granularMorph, \granularScan, \granularSize, \granularSizeRand]);
~tAssert.("Level, Pitch, Detune, Position, Spray, the window and Chords are both engines'",
    [\granularAmp, \granularPitch, \granularDetune, \granularPosition, \granularSpray, \granularEnv, \granularFollowChords]
        .every { |k| LooperGrains.idleKeys(0).includes(k).not and: { LooperGrains.idleKeys(1).includes(k).not } });
}.value;

~tReport.();
