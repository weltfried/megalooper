# AI apps

megalooper can be a tool for an AI app on your Mac. Claude Desktop is the
one it was tested with; any app that speaks MCP (the Model Context Protocol)
over stdio should work. You ask in plain words, and the app reads what
megalooper is playing and changes it:

- "Give me a sparse 808 groove that fits this 7/8."
- "Make the hats busier in the second half of the bar."
- "Write a synth line in D dorian that follows the chords you heard."
- "Put a dubby echo on the loop and make the drive gentler."
- "Turn the grains into an octave-down drone."
- "Give the cutter a second voice that cuts three against two."
- "Revert that."

You hear every change at once. **↶ Revert AI change**, at the bottom of the
window, takes the AI's newest change back, and the one before it, up to 32
of them.

Mostly it is for preparing: ask, listen, keep or revert. With the right
workflow it can also play along on stage, as a bandmate (*On stage, as a
bandmate*, below).

## What it can do

| | Read | Change |
|---|---|---|
| **The loop** | Its meter (uneven bars too) and how each bar is grouped (2+2+3), how well the take's loud hits fit that meter's strong beats (the analyser's accent score), tempo and length, and what the first take played: the hits on the bar grid, their pitches and the chords heard | — |
| **Now** | Where the loop is (bar, beat, beat group), half-time, reverse, a break or a dissolve, the arc's intensity, and what lands on a coming boundary; with **Log every action** on, what you and it changed in the last minute | — |
| **Past sets** | Every set recorded with **Record set**: each take, what was played on its bar grid, the meter the analyser applied and its runners-up, and what you changed (readings, bars by hand, the threshold); recorded with **Log every action**, every change and how everything was set at any second of the set | — |
| **The drums** | Their switch, both step patterns, the kits and their pads, whether the arc thins the lanes and how many play, your drum presets | The patterns, the kit the steps play, the drums on or off; load one of your drum presets; save as a drum preset |
| **The synth** | The note sequence and the Wave synth's settings, your synth presets | Both, and the sequencer on or off; load one of your synth presets; save as a synth preset |
| **The effects** | Every chain, its devices, switches and settings | Built-in effects in, out, moved, set and switched; save as a sound |
| **The Grains** | On or off, every setting, the grain window, whether they follow the chords | All of them; save as a granular preset |
| **The Cutter** | On or off, the mode, every voice (procedure, parameters, cut synth, effects, ratio, level, pan) | All of them, voices added and removed; save as a cutter preset |

It cannot change the loop, the mixer, the drums' onset kit, Repeats, reverb
or trims (other than by loading a drum preset of yours, which holds them),
the arc (the pedal's intensity) or the MIDI map, and it only reads the past
sets.

The past sets are there to prepare between rehearsals: "what did the
analyser get wrong on Monday, and what did we play there?", "write drums for
the 7+7+7+8 we played at 10:02". They are the logs of **Record set** in the
`sessions` folder; a set not recorded is not there.

A set recorded with **Log every action** on (Setup's MIDI & AI page, [the
manual](manual.md#every-action)) holds every change you made in it, and
every one the AI made, marked as its own. Then the AI can say what you did
in the part you liked ("what changed at 3:50 on Monday?") and bring a moment
back ("the drums as they were at 4:00, saved as a preset"): it reads how
everything was set at that second and sets it again.

The Grains and the Cutter work on the loop and need a take: the Grains
switch on over a recorded loop, the Cutter over an analysed one, and the
Cutter comes in at the loop's next downbeat.

**Plugins stay yours.** The AI may move a plugin in its chain and switch it
on or off. It cannot add one, remove one, or touch the plugin's own
settings, and it does not see them. The same goes for an instrument plugin
playing the synth, with one exception: a synth preset of yours that you
ask it to load brings the instrument it was saved with, plugin and sound,
as picking it in the Synth view does.

**Your presets.** Ask for one by name ("load the drum preset Groove", "start
from my synth preset Bass Line and make it busier"). The AI recalls it as
the view's menu does, and the menu shows it as loaded. The break, the mixer
and the sequencer's switch stay as they are. Drums that are off, as **New
loop** set to *Off* leaves them after a new loop, wait for a cue: asking the
AI to start, play or bring in drums is one, and it switches them on with the
preset. Asked only to change the drums, it leaves the switch as you set it.

A preset or sound is never saved over one of the same name unless you say
so in the conversation.

## What you need

- **megalooper**, running.
- **An AI app that speaks MCP**, such as Claude Desktop
  (<https://claude.ai/download>). A subscription to the app is all it takes:
  megalooper never sees an API key, and talks to no AI service itself.

For Claude Desktop that is all. Any other app runs megalooper's bridge,
`tools/megalooper-mcp.py`, which needs **Python 3.9 or later** (no packages).
macOS has a `python3` once its command line tools are in
(`xcode-select --install`), or from Homebrew.

## Setting it up

**1. Let AI apps in.** In megalooper's Setup view (5), on its **MIDI & AI**
page, under **AI APPS**, switch **Let AI apps in** to **On**. It stays on
across restarts. While it is off, no app can reach megalooper at all.

![AI APPS on Setup's MIDI & AI page](images/ai-apps.png)

*Fig: AI APPS, at the top right of Setup's MIDI & AI page: the switch, and the buttons that connect an app.*

**2. Connect the app.**

- **Claude Desktop:** click **Install in Claude Desktop**, under AI APPS.
  Claude Desktop opens and asks to install the megalooper extension: say
  Install. Once is enough. (The same file, `megalooper.mcpb`, is attached to
  every [release](https://github.com/weltfried/megalooper/releases):
  double-clicking it does the same.)
- **Any other MCP app:** click **Copy config**, and paste what it copies
  into the app's MCP settings. It names this Mac's `python3` and the bridge
  in this folder:

  ```json
  {
    "mcpServers": {
      "megalooper": {
        "command": "/usr/bin/python3",
        "args": ["/Users/you/megalooper/tools/megalooper-mcp.py"]
      }
    }
  }
  ```

  If the app's config already has other settings, add `"mcpServers"` beside
  them. Paths are full paths: an app started from the Dock does not search
  your shell's `PATH`. Claude Desktop takes this too (Settings → Developer →
  Edit Config), if you would rather not use the extension. Use one or the
  other, not both: both are named megalooper, and with both Claude Desktop
  starts neither.

**3. Try it.** In a new conversation (restart the app first if you edited
its config), with a loop playing, ask "What is megalooper playing? Describe
the drum pattern lane by lane." Then ask for a change.

## What leaves your Mac

megalooper only answers apps on this Mac. When an app asks, megalooper hands
it the set as text: the meter, the patterns, the settings, the take's hits
on the grid, and when asked, the past sets' logs (their takes' hits and
readings, what you changed). **No audio, ever.** The app sends that text to its AI service
as part of your conversation, as it would anything you type. If that is
not wanted for a set, switch AI APPS off.

How the connection is kept local: megalooper listens on SuperCollider's
own port, answers only messages from this Mac (127.0.0.1) that carry a
token it makes new at every start, and keeps that token in `remote.json`,
which only your user account can read. The requests and answers pass as
small files in `remote/`, beside it, in megalooper's folder
(`~/Library/Application Support/SuperCollider/megalooper/` on macOS,
`~/.local/share/SuperCollider/megalooper/` on Linux).

## Taking changes back

- **↶ Revert AI change**, at the bottom right of the window, appears once
  the AI has changed something. Each click takes back its newest change;
  "(3)" after it says how many there are.
- **In the conversation**: "revert that", or "revert the last three".
- Revert puts back the part the AI changed as it was just before: the drums
  (both patterns, the kits, the pad trims, Repeats, the reverb, and their
  switch if the AI switched them), the synth
  (the note sequence, the Wave synth, your table, the instrument, its
  switch), the effects (devices, places, settings, switches), the Grains
  (settings, window, switch) or the Cutter (voices, mode, switch). A
  plugin's own sound is never changed by the AI. When a synth preset it
  loads replaces an instrument plugin, that plugin's sound is written to
  `remote/states/` first, and Revert brings the plugin back with it.
- Reverting a preset's load selects in the Drums or Synth view's menu what
  was there before.
- What you changed by hand in the same part after the AI's change goes back
  with it: Revert restores the whole drums, synth, effects, Grains or Cutter
  as they were.
- Reverting a change that added, removed or moved effects empties the
  Effects view's own undo, as recalling a sound does.
- Switching AI APPS off, or restarting megalooper, keeps what the AI did and
  forgets its list of changes. Keep (on each view) is still how a sound,
  drums or synth become what megalooper starts with.

## On stage, as a bandmate

An answer takes a few seconds, so the AI is no drummer to count on for the
downbeat. It can still make its own moves while you play, and land them on
the loop's grid: you say *when*, it decides *what* (see **Cues and moves on
the grid** below). In an experiment, Claude Desktop ran the
set as the orchestrator: it kept asking megalooper what was playing (the
loop's state and where the loop is now: bar, beat, a break, what is about to
land), and made different decisions from what it saw, one thing while the
loop ran and another when it stopped.

To build such a workflow:

- **Say what to watch and what to do** in plain words, before the set: what
  to look at, how often, and what to change in each case.
- **Let moves land on the grid.** A change to the drums, the synth, the
  Grains or the Cutter can wait for the next bar line, beat group or pass of
  the loop instead of landing at once; ask for it in the brief. Effect chains
  still change at once, so choose effect moves that sound right whenever
  they land.
- **Every look is a question to the AI service.** A long set uses your
  subscription's allowance faster, and the app must stay online all along.
- **Let it see what you do.** With **Log every action** on, each look also
  says what you and it changed in the last minute, so it can follow you (the
  Grains just went on) and leave alone what you just touched.
- **Use megalooper's words for the loop.** "The second loop" can mean a
  second take, an overdub, or the loop's second time round, and an AI
  watching a multiply sees a loop suddenly twice as long. It reads which
  loop is there, counted since megalooper started (a take or a next loop is
  the next one; an overdub or a multiply is not; a Clear does not reset the
  count, so a take after a Clear is the next loop), how many of them were
  takes (a next loop is none), what happened to the
  loop, by name (a take, an overdub, a multiply, an undo, a Clear, a stop,
  half-time…), and which time round the loop is playing (its pass, 1 the
  first time after the take). Say which you mean.
- **Try it in a rehearsal first**, with **↶ Revert AI change** within reach.

### Cues and moves on the grid

**Cues.** Four cues, numbered 1 to 4, tell the AI that now is the time:
map `ai.cue.1` to `ai.cue.4` to footswitches (MIDI map, **Rig**, **AI
cues**), or press **1** to **4** beside **Cue the AI** on the Setup view to
try a brief without them. The AI waits for one instead of asking
megalooper what is playing every few seconds, so a long set spends less of
your allowance. What each number means is up to you and the brief: "1: bring
in the drums, 2: thin them out, 3: the ending".

**Moves on the grid.** When the AI changes the drums, the synth, the Grains
or the Cutter, or loads one of your drum or synth presets, it can ask for the
change to land on the **next bar line**, the **next beat group** (2+2+3 in a
7/8 bar) or the **next pass** of the loop. Perform's count counts down to it
("AI MOVE IN"), so the bass player sees it coming, and the window says what
is armed. Until it lands the AI can cancel it; once in, **↶ Revert AI
change** takes it back like any other change. With the loop stopped, a move
lands at once.

A brief for both, in megalooper's words:

```
Wait for our cues (wait_for_cue) and do nothing between them.
- Cue 1: load our drum preset with the drums on, when: bar.
- Cue 2: thin the drums out (fewer hits on the hats), when: group.
- Cue 3: switch the drums off, when: pass.
Say in one line what you armed.
```

### Briefs: your instructions, kept in megalooper

A **brief** is what you tell the AI before a set: what to watch and what to
do. megalooper keeps your briefs, and the AI app offers them in its prompt
menu: in Claude Desktop, the **+** button by the message box, then
**megalooper**. Pick one at the start of a conversation, add anything for
tonight ("use the drum preset drive"), and send it. The menu reads them from
megalooper's folder, so it has them even with megalooper closed.

The AI writes them for you:

- **"Save this as our drums brief"** after you have worked one out in a
  conversation. It writes the brief in megalooper's own words for the loop
  (takes, passes, a Clear…), so it means one thing, and asks when your words
  could mean more than one gesture.
- **"Change the drums brief so it waits one more pass"** after a rehearsal.
  It saves the whole new text over the old one, once you have said yes.

A brief it saves is in the menu at once, or after the app is restarted.
Your briefs are files in megalooper's folder, `briefs/` beside your presets;
delete one there to take it out of the menu.

### Bringing the drums in

megalooper ships one brief, **Bringing in the drums**: it waits for your
second take and brings the drums in on its second pass. Pick it, name a drum
preset in your message, and send:

```
Tonight you bring in the drums. Read megalooper's context every few
seconds (get_context, parts loop and now).

- When you start, note loop.takes. If we have not named a drum preset,
  ask for one before we play.
- We record a loop, clear it, and record another: each is a take, and
  raises loop.takes by one. A clear, an overdub, a multiply or a next
  loop is no take.
- When the second take after you started plays (loop.takes is two
  more than you noted), wait for now.pass 2, its second time round,
  then load our drum preset with the drums on, whatever their switch
  says now. Do it once.
- Then leave the drums alone unless we ask, and say in one line what
  you did.
```

The drums come in where the AI's look lands, a few seconds into that pass,
on their own grid: a look takes seconds, and the drums start from the moment
they are switched on. To bring them in as soon as the second loop plays,
leave out the pass; after your first overdub instead, write "when
loop.events has an overdubEnd after the first take". Ask the AI to save your
version as a brief of its own.

## Good to know

- **The take is what the analysis heard.** The grid of hits comes from
  onset detection on the first take, and the pitches from the pitch
  tracker. A quiet or noisy input makes a sparse or wrong grid. Ask the AI
  to show you what it sees ("show me what I played, bar by bar") before
  asking it to fit something to it. Overdubs are not in it.
- **It knows the settings by their descriptions.** It cannot hear. What it
  knows about an effect is its name, its range and the tooltip you see in
  the window. Expect a good start, and tune by ear.
- **Seventeen built-in effects.** It works with the effects megalooper has
  (Pitch Shift, Dual Delay, Envelope Filter, Pitch Loops, Tape Echo, Drive,
  Crusher, EQ, Compressor, Noise Gate, Freeze, Slicer, Tremolo, Octave Down,
  Ring Mod, Reverb, Rhythm Echo), in any chain.
- **Chain names.** The AI calls the Instrument chain `guitar`; ask for "the
  instrument chain" and it will find it.

## When it does not connect

| The app says | What to do |
|---|---|
| megalooper is not running, or AI apps are not let in | Start megalooper, and switch AI APPS on (Setup › MIDI & AI) |
| megalooper did not answer in 10 s | megalooper is busy or stuck: restart it |
| The megalooper tool is missing, or shows an error | Claude Desktop: Settings → Extensions shows whether megalooper is installed and on; install it again with the button. Another app: check the two paths in its config, then restart it |
| Claude Desktop's log says "Node.js server requires a resolvable entry point" | megalooper is both an extension and an entry in Claude Desktop's config. Keep one: uninstall the extension (Settings → Extensions), or remove `megalooper` from the config (Settings → Developer → Edit Config); then restart Claude Desktop |
| `python3` is not found (other apps) | Put its full path in `command` (`which python3`), or install it (`xcode-select --install`) |

## The tools

What the app is offered, for reference. You never call these yourself.

| Tool | What it does |
|---|---|
| `get_context` | What is playing and how it is set, the take included; where the loop is now, which time round it is and what is coming; what happened to the loop, by name (a take, an overdub, a multiply…); the AI's own changes by name; with Log every action, what was changed in the last minute |
| `describe` | What every setting of the drums, the synth, the effects, the Grains or the Cutter means |
| `set_drum_pattern` | Change a drum pattern (main or break), the steps' kit, the drums' switch; at once or on the next bar line, beat group or pass (`when`), as `set_synth`, `set_grains`, `set_cutter` and the presets' loads can |
| `set_synth` | Change the note sequence, the Wave synth, the sequencer's switch |
| `set_chain` | Add, remove, move, set and switch effects |
| `set_grains` | Change the Grains' settings, their window, their switch |
| `set_cutter` | Change the Cutter's voices, its mode, its switch |
| `revert` | Take back the newest change, or several |
| `save_drum_preset`, `save_synth_preset`, `save_sound`, `save_grains_preset`, `save_cutter_preset` | Save under a name, in the menus you already use |
| `load_drum_preset`, `load_synth_preset` | Load one of your presets, as picking it in the Drums or Synth view does |
| `list_sets` | The sets recorded before, newest first: each take's meter, what you changed |
| `get_set` | One recorded set in full: every take and what it played, every reading armed, landed or cancelled; with Log every action, every change, and only some seconds of it if asked |
| `get_set_state` | How everything was set at a second of a set recorded with Log every action |
| `save_brief` | Save a brief, or change one, for the prompt menu |
| `wait_for_cue` | Wait for your next cue (a footswitch numbered 1 to 4), up to 50 seconds at a time |
| `cancel_moves` | Take back changes armed for the grid before they land |

Every change is checked before anything happens: a request with one wrong
part changes nothing. Values outside a setting's range are moved into it,
and the app is told which.
