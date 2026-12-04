# The drums

megalooper has two drum parts, on the **Drums** view (key **4**):

- **The steps**: two step patterns, a main one and a break, locked to the
  loop's tempo and meter.
- **The onset kit**: a kit played by the loop's own onsets, so the drums
  follow the rhythm you played.

Each part plays a **kit**: a set of samples on pads.

The steps start with every new loop you record. To have them wait instead,
set **New loop** to **Off** in the Drums column on Perform. A new loop then
keeps the drums in time but silent, until you switch them on: the tile at the
top of that column, the switch on the Drums view, a footswitch mapped to it,
or an [AI app](ai.md) asked to start them.
Overdubs leave them as they are. megalooper keeps the choice for the next
start. Whether they also stop with the loop is **Drums follow the loop**, on
the Setup view's Rig page.

## The kits

megalooper ships two kits with their sounds, each on notes 36 to 51:

- **Analog Kit**: sixteen pads synthesized in the manner of the classic analog
  drum machines: a deep kick, snare, clap, rim, three toms, three congas,
  closed and open hi-hats that cut each other off, cymbal, maracas, cowbell
  and claves. It is megalooper's own, made by `scripts/sa/make-analog-kit.scd`,
  so a fresh install has drums from the first start.
- **Bolt Kit**: a big, loud acoustic kit, recorded in a room: a 24-inch kick,
  a tight 12-inch steel snare, sidestick and rimshot, six toms from a 22-inch
  floor tom up, hi-hats, a ride, the ride's edge played as a crash, and a
  stack of trashy cymbals. On most of its drums each of the steps' seven
  velocities plays a recording of its own, so a roll, falling in level,
  moves through different hits. Its trims include **Close mics** and
  **Room (overheads)**, to set how much room you hear, and the drums are
  driven into saturation. Its long recordings take about 90 MB of memory
  while a part plays it. The recordings are Karoryfer
  Samples', from their libraries Big Rusty Drums and Frankensnare;
  `scripts/sa/make-bolt-kit.py` builds the kit from them.

The sounds of both are CC0: use them in your music, or anywhere else, with no
conditions and no credit needed.

The kit menus list the kits whose sounds are on your Mac: on a fresh
install, those two. There are two ways to add more. Both use
`tools/export-live-set.py`, which needs Python 3 and nothing else:
**Import samples…**, at the top of the Drums view, runs it for you on a
folder of your own samples, and with Ableton Live installed it copies the
kits megalooper was built on from Live's own library. Those play samples that
come with Live, which cannot be passed on, so megalooper ships only their
maps, and they appear in the menus once their sounds are here.

## A kit from Ableton Live

With Live 12 Suite installed, this copies the samples of six drum machines
from Live's Core Library into megalooper's kits folder:

```bash
python3 tools/export-live-set.py kits --only core-808,core-909,core-707,core-c78,core-dry-session,core-flares
```

Without `--only` it also builds the kits of the set megalooper was built
after (`carbon`, `carbon-layer`, `one-hit`), which need Live's packs too.

megalooper starts each part on its usual kit. If that kit has no samples
here, it starts on the first kit that has: on a fresh install, Analog Kit.

## A kit from your own samples

Put one-shots (wav, aif, flac or ogg) into a folder. Then, on the Drums view:

1. Press **Import samples…**. It is at the top of the Drums view, beside
   **Reset pattern**, or on the note when no kit has its samples yet. It is
   there whenever you want another kit.
2. Choose the folder.
3. A line by the button says how many pads the kit has and which files it
   could not fit. The Steps part plays the new kit at once, and
   both kit menus list it. There is no restart.

The kit is named after the folder. Its samples are copied into megalooper's
kits folder, so the folder you chose can be moved or deleted afterwards.
Importing the same folder again replaces its kit. megalooper keeps playing
while the import runs.

The same from a terminal, with a key of your choice (megalooper shows the
kit at its next start):

```bash
python3 tools/export-live-set.py kits --folder ~/Samples/MyKit --key mykit
```

Either way, the files are placed on pads by words in their names:

| Word in the file name | Pads (MIDI notes) |
|---|---|
| kick | 36 |
| rim, side | 37 |
| snare | 38, 40 |
| clap | 39 |
| hat closed, chh | 42 |
| hat pedal | 44 |
| hat open, ohh | 46 |
| tom, from low to high | 41, 43, 45, 47, 48, 50 |
| crash | 49 |
| ride | 51 |
| perc, shaker, cowbell and the like | the pads still free, up to 51 |
| no drum word ("Drone 01", "Knock 3") | the pads still free after those, in file order |

So any folder of sounds makes a kit, not only a drum kit. A kit has 16 pads,
36 to 51: the tool prints where each file went and which did not fit. To
choose which sounds a full folder plays, rename them after a drum, or import
a folder holding only those, and import or run it again.

## Choosing a kit

Each part has a kit menu on the Drums pane, listing the kits whose sounds are
here. A kit's line says whether it is ready, how many pads it plays and how
far it was levelled. **— none —** silences a part.

Kits come at the levels their makers gave them, and those differ a lot: most
of the kits megalooper builds play 5 to 10 dB below Kit-Carbon + layer, and
Live's Dry Session Kit about 15 dB below. So every kit is levelled as it
loads. It is measured from its samples, each pad at velocity 100, and
brought to the loudness of the kit its part starts on: Kit-Carbon + layer
for the steps, the One Hit Kit for the onset notes. It is never brought so
far that its loudest hit peaks above theirs, so the Dry Session Kit comes up
10.1 dB, not 15. The faders and the trims work on top of the levelling, and
mean the same with every kit.

![The kits on the Drums view](images/drum-kits.png)

*Fig: The kits on the Drums view: a menu and a line for each part, and the trims in dB under them.*

## The steps

![The Drums view](images/drums.png)

*Fig: The Drums view (4): the Main pattern on its Chance page, its four lanes, and the timing under them.*

There are two patterns, **Main** and **Break**. The button at the top reads
**Main plays**, and **BREAK plays** while the break pattern plays. The
loop's break switches it; a click switches it by hand until the next break.

**Arc off**, beside it, lets the arc pedal thin the steps
([the arc](manual.md#the-arc--intensity-and-dissolve)). Click it and it reads
**ARC · 4 of 4**, how many lanes play: at heel lane 4 plays alone, and lanes
3, 2 and 1 come in as you press the pedal down, all four from three
quarters of the way. Each step of the pedal has a little give either side, so
a pedal resting on an edge does not flicker a lane in and out. A change
counts from the moment you hear it, as the **ON** switch's does. A lane the
arc holds back is drawn grey, as a muted one is, and keeps its place, so it
comes back in time; its own **Mute** stays as you set it. It works on both
patterns; the onset kit and the synth are not thinned. In the patterns
megalooper ships, lane 4 is the kick and lane 1 the hi-hat, so the kick plays
alone at heel and the hat comes in last. Off, as it starts, the pedal leaves
the drums alone. megalooper remembers the switch for the next start; a preset
does not change it.

**Edit** chooses which pattern the lanes show. That changes nothing you
hear. Each pattern has four lanes. A lane plays one pad (**Note**), and now
and then another (**Alt**).

A lane's sixteen bars mean something else on each **Page**:

- **Chance**: how likely the step plays, from 0 (never) to 6 (always).
- **Alt**: how likely it plays the Alt pad instead.
- **Velo**: how hard it plays.
- **Roll**: how many extra hits follow the note, at the Roll rate.

Click or drag up and down to set a step, drag across to paint a run, and
double-click a step for its default. A dot on a pattern's or a page's tile
means it is edited.

Under each lane:

- **Note** and **Alt**: its two pads.
- **Length**: 2 to 16 steps, for each page on its own. The steps past it are
  dimmed. With **Lock** on, one length plays on every page.
- **Delay**: every hit of the lane later, 0 to 50 ms.
- **Mute**: silences the lane. It keeps its place, so it comes back in time.
- **Rand** gives every step of the lane, on the page shown, a new value.
  **Rand ±1** moves each one up, down or not at all.

**Reset pattern**, at the top, puts the pattern shown back as megalooper
ships it: every step, length, lane setting and its timing.

**Dice**, at the right of the Edit row: the chances, the Alt pads, the rolls,
the repeats and the synth's random parts are dice, and every Start throws new
ones, so each Start plays a variation of its own. When one sounds right, click
**New every Start**: it turns to **KEPT** with a number, and every Start from
then plays that same variation from bar 1. A preset and Start with this keep
it. Click again for new dice from the next Start.

## Timing

Each pattern has its own timing, under the lanes:

- **Clock**: how long a step is. 100 % is a 16th.
- **Roll**: how far apart a roll's extra hits are, from 1/8. to 1/32t.
- **Retrig** and its rate: the lanes start again from their first step every
  1 to 4 bars, uneven bars too. In 7/8 a 16-step lane plays 14 steps a bar.
- **Shuffle len**: how many steps the shuffle's cycle spans, 2 to 8.
- **Shuffle**: a dial for each step of that cycle, and **Global**, which
  scales them all. At 0 %, as megalooper ships it, the steps play straight
  whatever the dials say.

## Mix and trims

- **Drums** and **Onset kit** are the two parts' strips, the same as on
  Setup.
- **Reverb** is the drums' reverb, on the steps kit only. The line under it
  says whether it is wet, or why it plays dry.
- **Offset** moves every hit of both kits later or earlier, −15 to 50 ms,
  to line the drums up with the loop as you hear it.
- **The trims**, under the kit menus, set a layer's balance, each pad the
  lanes play and the onset pad, −24 to 12 dB. They are kept with each kit.
- **Repeats**, beside the steps kit, makes a pad's 16th repeat now and then,
  falling in pitch and level. Only a kit made with repeats has it; it starts
  off. The tile beside it says where they capture, 6/16 into every second bar:
  **On the bars** (the default), the reading's bars, uneven ones too, so a
  capture always falls on the same step of its bar; or **On Live's grid**,
  every 8 quarter notes from the start, as Live's device did, so in 7/8 they
  walk across the bar lines. Click it for the other.

## Presets and Start with this

The preset bar keeps both patterns (every step, length, lane and timing
setting), the kits, their trims, the repeats, the reverb, the offset and the
dice, if they are kept.
Choosing a preset recalls it at once. The switch, the break and the levels
are not in it. From a footswitch or a knob a preset waits for the next bar
line ([MIDI](#midi), below).

**Start with this** keeps the same: the next start begins with them instead
of megalooper's own. A kit set to **— none —** is kept so, and that part
starts silent.

## MIDI

In MIDI MAP mode you can map:

- the **ON** switch, **Main plays**, **Arc**, **Repeats** and **Reverb**;
- each pattern's **Reset pattern** and its timing settings;
- every lane's Note, Alt, Length, Lock, Delay and Mute;
- the trims;
- the **Drums** and **Onset kit** strips, their levels and mutes;
- the **presets**: click the preset menu and pick from its list. Each preset
  is a control of its own, so one footswitch can recall your fill and another
  your half-time groove, and there are **Next preset**, **Previous preset**
  (from the one last recalled, round at the ends) and **Preset**, a knob over
  the list;
- **Show Drums**, the view itself, in the MIDI map's list on Setup.

A preset recalled from MIDI comes in on the **next bar line**: every step
before the line plays the patterns you had, every one from it the preset's,
and the preset bar says what is coming. A line closer than about a tenth of
a second is the one after. Pressed again before then, the last preset pressed
comes in; one chosen from the menu meanwhile wins, and a Stop brings the
preset in at once. A preset with another kit starts it loading at the line,
and the kit you had plays until it is ready. A preset's control follows its
file's name: save again under that name and the footswitch keeps working; a
preset deleted or renamed leaves its control greyed in the MIDI map's list.

## Where things are

- **Kits** are in `presets/sa/drums/kits/` in megalooper's folder: one
  `<key>.json` per kit, with its samples in a folder of the same name. Git
  ignores the audio there. A kit you made shows up in `git status` as a new
  `.json` file.
- **Drum presets** are in `sa/drum-presets/` in your megalooper folder
  (`~/Library/Application Support/SuperCollider/megalooper/`).
- **The drums a start begins with** (the pane's **Start with this**) are in
  `sa/kept-drums/drums.json` there.
- Both are JSON files, safe to hand-edit; nothing in them is run. Presets and
  kept drums saved by an older megalooper were SuperCollider files (`.scd`):
  the first start carries each over to JSON beside it once, and leaves the
  old file where it was.

## The kit file

A kit is JSON. The shortest one that plays:

```json
{ "version": 1, "key": "mykit", "name": "My kit",
  "pads": { "36": { "name": "Kick",
                    "layers": [ { "file": "mykit/Kick 1.wav" } ] } } }
```

`file` is relative to the kits folder. A pad can have several layers, each
with its own level, tuning and velocity range, and pads can choke each other.
Every field and its default is listed at the top of `classes/MegaSAKit.sc`.

To check every kit against its files:

```bash
python3 tools/export-live-set.py kits --check
```
