// How the Effects editor groups an effect's settings (MegaSAFx.sectionsOf,
// 2026-12-16): every setting but a lane's in exactly one section of its
// type, in the type's order within each; a type of one short row has none.

if(~tAssert.isNil) { (thisProcess.nowExecutingPath.dirname +/+ "_harness.scd").load };
~tFile.("test-fx-sections");

{
var knobs = { |t| MegaSAFx.paramsOf(t).reject { |p| p[\lane].notNil }.collect(_[\name]) };
var sectioned = MegaSAFx.typeKeys.select { |t| MegaSAFx.sectionsOf(t).notNil };
~tEq.("the types of more than a row of settings have sections, the others none",
    sectioned.asSet, MegaSAFx.typeKeys.select { |t| knobs.(t).size > 7 }.asSet);
~tAssert.("every setting of a sectioned type is in exactly one of its sections, and no lane's value",
    sectioned.every { |t|
        var named = MegaSAFx.sectionsOf(t).collect { |s| s[1] }.flatten;
        (named.size == knobs.(t).size) and: { named.asSet == knobs.(t).asSet }
    }, sectioned.reject { |t|
        MegaSAFx.sectionsOf(t).collect { |s| s[1] }.flatten.asSet == knobs.(t).asSet }.asString);
~tAssert.("...each section in its type's own order", sectioned.every { |t|
    MegaSAFx.sectionsOf(t).every { |s| var at = s[1].collect { |n| knobs.(t).indexOf(n) }; at == at.copy.sort } });
~tAssert.("...and every section titled", sectioned.every { |t| MegaSAFx.sectionsOf(t).every { |s| s[0].isString and: { s[0].notEmpty } } });
~tEq.("the filter's: Filter, Envelope, LFO, Steps (which hold the lane's count) and Out",
    [MegaSAFx.sectionsOf(\filter).collect(_[0]),
        MegaSAFx.sectionsOf(\filter).detect { |s| s[1].includes(MegaSAFx.laneCount(\filterSteps)) } !? { |s| s[0] }],
    [["Filter", "Envelope", "LFO", "Steps", "Out"], "Steps"]);
}.value;
