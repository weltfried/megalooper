// The variation a device was last set to (2026-12-16): MegaSA.setVariation
// names it, the Effects tile says it ("Envelope Filter · My Variation";
// check-gui-effects.scd), Reset and Random let it go, Undo random takes it
// back with the settings, and a sound keeps it.

if(~tAssert.isNil) { (thisProcess.nowExecutingPath.dirname +/+ "_harness.scd").load };
~tFile.("test-megasa-variation");

{
var sa, d, heard, said, text, again, sound, wrap, notes, other;
// What a MegaSA says while `f` runs.
heard = { |model, f|
    var got = List.new, dep = { |obj, what ...args| got.add([what] ++ args) };
    model.addDependant(dep);
    f.value;
    model.removeDependant(dep);
    got.asArray
};

// ---- named, and let go -------------------------------------------------------------
sa = ~tMegaSA.(~tStubServer.());
d = sa.device(\filter);
~tEq.("a device starts named for no variation", d.variation, nil);
said = heard.(sa, { sa.setVariation(\filter, "  My Variation ") });
~tEq.("named: kept on the device (trimmed), and said", [d.variation, said], ["My Variation", [[\fxVariation, \filter, "My Variation"]]]);
~tEq.("...the same name again says nothing", heard.(sa, { sa.setVariation(\filter, "My Variation") }), []);
sa.setParam(\filter, \filterFreq, 900);
~tEq.("a setting moved keeps the name (the tile marks it)", d.variation, "My Variation");
said = heard.(sa, { sa.randomizeFx(\filter) });
~tEq.("Random lets it go, and says so", [d.variation, said.select { |x| x[0] == \fxVariation }],
    [nil, [[\fxVariation, \filter, nil]]]);
sa.undoRandomFx(\filter);
~tEq.("Undo random takes it back with the settings", [d.variation, d.param(\filterFreq)], ["My Variation", 900]);
sa.randomizeFx(\filter);
sa.setVariation(\filter, "Other");
sa.randomizeFx(\filter);
sa.undoRandomFx(\filter);
~tEq.("...each draw its own: the name before the last draw", d.variation, "Other");
sa.undoRandomFx(\filter);
~tEq.("...then the one before the first", d.variation, "My Variation");
sa.resetFx(\filter);
~tEq.("Reset lets it go", d.variation, nil);
sa.setVariation(\filter, "");
~tEq.("an empty name is none", d.variation, nil);
~tEq.("a plugin is named for none; no device, nothing", [sa.setVariation(\plugin1, "x"); sa.device(\plugin1) !? { |p| p.variation },
    sa.setVariation(\nothing, "x") === sa], [nil, true]);
~tAssert.("\\fxVariation is in MegaSA's table", MegaSA.notifications.includesKey(\fxVariation));

// ---- kept with a sound ------------------------------------------------------------------
sa.setVariation(\filter, "My Variation");
sound = sa.sound("t");
~tEq.("a sound of the chains holds the name", sound.device(\filter)[\variation], "My Variation");
~tEq.("...and only for a device named for one", sound.device(\delay)[\variation], nil);
text = sound.fileString;
~tAssert.("its file says it on the device's line",
    text.split($\n).any { |l| l.contains("\"id\": \"filter\"") and: { l.contains("\"variation\": \"My Variation\"") } },
    text);
again = MegaSASound.parse(text);
~tEq.("...read back the same, nothing to say", [again.device(\filter)[\variation], again.problems.asArray, again.fileString],
    ["My Variation", [], text]);
sa.setVariation(\filter, nil);
sa.applySound(again);
~tEq.("a sound recalled names its devices as it has them", d.variation, "My Variation");
sa.applySound(MegaSASound.parse(sa.sound("u").fileString.replace("\"variation\": \"My Variation\"", "\"variation\": \"Next\"")));
~tEq.("...another name, that one", d.variation, "Next");
sa.applySound(MegaSASound.default(nil));
~tEq.("...a sound naming none, none", d.variation, nil);
sa.free;

// A file somebody edited: a variation that is no name is none, and said.
wrap = { |dev| "{\"format\": \"megalooper sound\", \"version\": 1, \"name\": \"t\", \"tracks\": ["
    ++ "{\"track\": \"guitar\", \"devices\": [" ++ dev ++ "]}, {\"track\": \"loop\", \"devices\": []}]}" };
again = MegaSASound.parse(wrap.("{\"id\": \"filter\", \"type\": \"filter\", \"name\": \"Envelope Filter\", \"on\": false, \"variation\": 7}"));
~tEq.("a variation that is no name: none, and said", [again.device(\filter)[\variation], again.problems.asArray],
    [nil, ["filter: its variation is no name: none"]]);
again = MegaSASound.parse(wrap.("{\"id\": \"plugin1\", \"type\": \"plugin\", \"name\": \"P\", \"on\": true, \"layout\": [1, 1], \"variation\": \"v\"}"));
~tAssert.("a plugin's is kept as the file had it, and written back",
    again.fileString.contains("\"variation\": \"v\"") and: { again.device(\plugin1)[\variation].isNil }, again.fileString);
}.value;
