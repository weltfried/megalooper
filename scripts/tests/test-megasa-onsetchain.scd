// The onset kit's chain (MegaSA's onsetChain, 2026-12-30): empty from the
// start, on the bus the kit's own effects write, right after them; edited,
// kept and recalled as the others; and what was kept before it unchanged.
// What it sounds like is scripts/sa/nrt-drumchain.scd's.

if(~tAssert.isNil) { (thisProcess.nowExecutingPath.dirname +/+ "_harness.scd").load };
~tFile.("test-megasa-onsetchain");

{
var stub, sa, l, oc, t, kids, d, text, again, bare, old, said, stub2, sa2;
var heard = { |obj, func|
    var got = List.new, c = { |o, what ... args| got.add([what] ++ args) };
    obj.addDependant(c); func.value; obj.removeDependant(c); got.asArray
};
MegaSA.loadSynthDefs;
stub = ~tStubServer.();
sa = ~tMegaSA.(stub);
// A recall needs every chain built, the loop's too.
Synth.tail(stub[\defaultGroup], \looperMaster);
l = ~tLooper.();
Routine { sa.attachLooper(l) }.next;
oc = sa.onsetChain;

// ---- there, empty, after the kit's own effects ---------------------------------
~tEq.("the onset kit has a chain from the start, empty, on the bus its strip reads",
    [oc.track, oc.ids, oc.bus === sa.onsetOutBus, sa.chainFor(\onsetKit) === oc, sa.chains.last === oc],
    [\onsetKit, [], true, true, true]);
~tEq.("...called the onset kit where the player reads it", MegaSASound.trackLabel(\onsetKit), "onset kit");
t = ~tNodeTree.(stub);
kids = (t[\children][sa.drumGroup.nodeID] ? []).asArray;
~tAssert.("its group is right after the kit's effects synth", oc.built
    and: { kids[(kids.indexOf(sa.drums.onsetFxSynth.nodeID) ? -9) + 1] == oc.group.nodeID }, kids.asString);
~tAssert.("the drums' chain is still right before theirs",
    kids[(kids.indexOf(sa.drumsChain.group.nodeID) ? -9) + 1] == sa.drums.fxSynth.nodeID, kids.asString);

// ---- edits -------------------------------------------------------------------------
said = heard.(sa, { d = sa.insertDevice(\onsetKit, nil, \echo) });
~tEq.("an effect goes onto it, and says so", [oc.ids, sa.chainOf(d) === oc, said.select { |x| x[0] == \chain }],
    [[d.id], true, [[\chain, \onsetKit, \insert, d.id, 0]]]);
~tEq.("...its synth on the kit's bus", ~tStartArgs.(stub, d.node)[\bus], sa.onsetOutBus.index);
~tEq.("a device moves to the drums' chain, and undo brings it back",
    { sa.moveDevice(d.id, \drums, 0); [oc.ids, sa.drumsChain.ids, { sa.undo; oc.ids }.value] }.value, [[], [d.id], [d.id]]);
sa.setTempo(100);
~tAssert.("the tempo reaches it", stub[\msgs].any { |x| (x[0] == 15) and: { x[1] == oc.group.nodeID } and: { x[2] == \beatDur } });
~tEq.("a session's header has it, and its delay", [sa.sessionInfo[\chains].last[\track], sa.sessionInfo[\lo]],
    [\onsetKit, oc.latency(sa.sampleRate) / sa.sampleRate]);

// ---- in a sound -----------------------------------------------------------------------
text = sa.sound("with onsets").fileString;
again = MegaSASound.parse(text);
~tAssert.("a sound holds it, and reads back the same", text.contains("{\"track\": \"onsetKit\"") and: { again.fileString == text }
    and: { again.problems.isEmpty }, text);
sa.removeDevice(d.id);
bare = sa.sound("bare").fileString;
~tAssert.("with nothing on it, the file is the one written before it was there", bare.contains("onsetKit").not, bare);
old = MegaSASound.parse(bare);
~tAssert.("a sound from before it reads without a word, its onset chain empty",
    old.problems.isEmpty and: { old.devices(\onsetKit).isEmpty } and: { old.fileString == bare }, old.problems.asString);
sa.applySound(again, nil, false);
~tEq.("a recall puts its effects back", oc.ids, [d.id]);
sa.applySound(old, nil, false);
~tEq.("...and one from before it empties it", oc.ids, []);
sa.free;
~tAssert.("free takes it off the server", oc.built.not);
stub2 = ~tStubServer.();
sa2 = ~tMegaSA.(stub2, nil, nil, again);
~tAssert.("a start with a kept sound has it", (sa2.onsetChain.ids == [d.id]) and: { sa2.onsetChain.devices.first.node.notNil });
sa2.free;

// ---- the Key: numbers kept in sounds mean what they did -------------------------------------
~tEq.("the first five Keys are as they were, the onset kit's new",
    MegaSAFx.param(\compressorKey)[\choices].collect(_[1]),
    ["Itself", "Instrument", "Instrument 2", "Loop", "Drums", "Synth", "Onset kit"]);
~tEq.("...the Envelope Filter's the same", MegaSAFx.param(\filterKey)[\choices], MegaSAFx.param(\compressorKey)[\choices]);
}.value;
