// The players' briefs (MegaRemote's save_brief, roadmap item 25, idea 11):
// standing instructions for the AI in a set, saved by the AI into the briefs
// folder as one JSON file each, which the bridges offer as the app's prompts
// (tools/test-megalooper-mcp.py checks that side). A name taken is refused
// unless overwrite is true; no name, no text, too long, no folder: refused,
// nothing written. The brief megalooper ships is one, and boot copies it into
// a briefs folder of the player's that is not there yet.

if(~tAssert.isNil) { (thisProcess.nowExecutingPath.dirname +/+ "_harness.scd").load };
~tFile.("test-megaremote-briefs");

{
var ask = { |remote, args| MegaFiles.parseObject(MegaFiles.json(remote.handle(
    MegaFiles.json(MegaRemote.obj([\command, "save_brief", \args, args]))))) };
var root = ~tTempPath.("megaremote-briefs"), dir, said = List.new, r, got, read, path, shipped, copied;
File.mkdir(root);
dir = root +/+ "briefs";
protect {
    r = MegaRemote({ (looper: nil, sa: nil, profile: \sa, briefsDir: dir, say: { |m| said.add(m) }) });
    read = { |p| MegaFiles.readEvent(p, MegaRemote.briefFormat, 1, "brief", { |why| ("unread: " ++ why).postln }) };

    got = ask.(r, MegaRemote.obj([\name, "  Bringing in the drums ", \text, "Wait for our second take.\n- Then the drums.",
        \description, "Drums on the second take"]));
    path = dir +/+ "bringing-in-the-drums.json";
    ~tEq.("a brief saved: its folder made, its file named by its slug, said",
        [got.at("ok"), got.at("result").at("saved"), got.at("result").at("name"), File.exists(path), said.last],
        [true, "bringing-in-the-drums", "Bringing in the drums", true, "The AI saved the brief \"Bringing in the drums\""]);
    got = read.(path);
    ~tEq.("...the file a megalooper brief: its name trimmed, its line, its whole text, newlines kept",
        [got[\version], got[\name], got[\description], got[\text]],
        [1, "Bringing in the drums", "Drums on the second take", "Wait for our second take.\n- Then the drums."]);
    got = ask.(r, MegaRemote.obj([\name, "bringing in the DRUMS", \text, "Something else."]));
    ~tEq.("a name taken (whatever its case) is refused, the brief as it was",
        [got.at("ok"), got.at("error").contains("overwrite: true"), read.(path)[\text]],
        [false, true, "Wait for our second take.\n- Then the drums."]);
    got = ask.(r, MegaRemote.obj([\name, "Bringing in the drums", \text, "Wait one more pass.", \overwrite, true]));
    ~tEq.("...overwrite: true replaces it; no line given, an empty one",
        [got.at("ok"), read.(path)[\text], read.(path)[\description]], [true, "Wait one more pass.", ""]);

    [
        ["no name", MegaRemote.obj([\text, "x"]), "name the brief"],
        ["a blank name", MegaRemote.obj([\name, "  ", \text, "x"]), "name the brief"],
        ["a name too long", MegaRemote.obj([\name, String.fill(81, $a), \text, "x"]), "80 characters"],
        ["no text", MegaRemote.obj([\name, "Empty"]), "whole text"],
        ["a blank text", MegaRemote.obj([\name, "Empty", \text, " \n "]), "whole text"],
        ["a text too long", MegaRemote.obj([\name, "Long", \text, String.fill(20001, $a)]), "20000 characters"],
        ["a line that is no text", MegaRemote.obj([\name, "Odd", \text, "x", \description, 3]), "line of text"]
    ].do { |c|
        got = ask.(r, c[1]);
        ~tEq.(c[0] ++ ": refused, saying why, nothing written",
            [got.at("ok"), got.at("error").contains(c[2]), (dir +/+ "*.json").pathMatch.size], [false, true, 1]);
    };
    got = MegaFiles.parseObject(MegaFiles.json(MegaRemote({ (looper: nil, sa: nil) }).handle(
        "{\"command\": \"save_brief\", \"args\": {\"name\": \"x\", \"text\": \"y\"}}")));
    ~tEq.("no briefs folder: refused", [got.at("ok"), got.at("error")], [false, "there is no folder for briefs"]);
    ~tAssert.("save_brief is one of the commands", MegaRemote.commands.includesEqual("save_brief"));

    // ---- the one megalooper ships ----
    shipped = (Looper.repoRoot +/+ "presets" +/+ "briefs" +/+ "*.json").pathMatch;
    ~tEq.("megalooper ships one brief", shipped.collect(_.basename), ["bringing-in-the-drums.json"]);
    got = read.(shipped[0]);
    ~tAssert.("...a brief: named, a line, its text in the context's words (loop.takes, now.pass, the drums on)",
        got.notNil and: { got[\name] == "Bringing in the drums" } and: { got[\description].size > 10 }
            and: { #["loop.takes", "now.pass", "drums on"].every { |w| got[\text].contains(w) } }, got.asString);
    ~tAssert.("...under the length a saved one may have",
        got.notNil and: { got[\text].size <= MegaRemote.briefTextMax } and: { got[\name].size <= MegaRemote.briefNameMax });
    copied = MegaFiles.adopt(Looper.repoRoot +/+ "presets" +/+ "briefs", root +/+ "fresh-briefs", ["*.json", "*.scd"]);
    ~tEq.("boot's copy into a briefs folder not there yet: the shipped brief", copied, ["bringing-in-the-drums.json"]);
    ~tEq.("...and only then: a folder there is left as it is",
        MegaFiles.adopt(Looper.repoRoot +/+ "presets" +/+ "briefs", root +/+ "fresh-briefs", ["*.json", "*.scd"]), nil);
    ~tAssert.("boot copies the briefs as it does the presets",
        File.readAllString(Looper.repoRoot +/+ "scripts" +/+ "boot.scd").contains("[~briefsDir, \"briefs\", \"AI briefs\"]"));
    ~tAssert.("...and the AI's side is given the folder",
        File.readAllString(Looper.repoRoot +/+ "scripts" +/+ "setup-remote.scd").contains("briefsDir: ~briefsDir"));
} {
    ~tRemoveTree.(root);
};
}.value;
