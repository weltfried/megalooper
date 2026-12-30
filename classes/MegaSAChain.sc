// One track's chain of devices (docs/dev/device-chains.md, sections 5 and 6): a
// group of its own, the two-channel bus the chain works on, the synth that
// feeds that bus first in every block (its source: the hardware input, or the
// Looper's output copied), and the devices in order, each a synth after the
// one before it in the group, reading the bus and writing it back with
// ReplaceOut. So the order of the synths is the chain's order.
//
// The model, its devices with their switches and settings, exists from the
// moment the chain is made. build puts it on the server; free takes it off
// again and keeps the model, so the next build (the loop's, for the next
// Looper) starts from the devices as they stand. MegaSA's edits change the
// model here and send the server its part (the node a device goes after:
// anchorFor), as stamped bundles of their own.
MegaSAChain {
    var <track, <bus, <sourceDef, <sourceArgs, <devices;
    var <group, <source, <phaseBus;
    // The busses of MegaSAFx.keyTracks' chains, by index, for a keyed device
    // (the Compressor's Key): MegaSA gives every chain the same ones. Nil,
    // a keyed device hears itself whatever its Key.
    var <>keyBuses;
    // { } answering the onset readers' start controls (MegaSAOnsets.args), or nil.
    var <>onsetArgs;
    // The loop's grid as controls (MegaSAFx.gridControls), or nil for none yet.
    var <grid;

    // track: \guitar, \loop, \drums, \bass, \synth or \onsetKit. bus: a two-channel audio Bus.
    // sourceDef and sourceArgs: the source's SynthDef (\megaSAChainIn,
    // \megaSAChainCopy, \megaSAChainOn) and its controls but the bus.
    *new { |track, bus, sourceDef, sourceArgs|
        ^super.newCopyArgs(track, bus, sourceDef, sourceArgs ? []).init
    }

    init { devices = List.new }

    // A device at the end of the chain, in the model only.
    add { |device| devices.add(device); ^device }

    // In the model only: a device in at `index` (0 the first), or out.
    insertModel { |device, index| devices.insert(index.clip(0, devices.size), device); ^device }

    removeModel { |device| devices.remove(device); ^device }

    indexOf { |device| ^devices.indexOf(device) }

    device { |id| ^devices.detect { |d| d.id == id } }

    // The node a device at `index` runs right after: the nearest one before
    // it that has a synth (one whose build failed has none), or the source.
    // Nil until built.
    anchorFor { |index|
        var i = index - 1;
        while { (i >= 0) and: { devices[i].node.isNil } } { i = i - 1 };
        ^if(i < 0) { source } { devices[i].node }
    }

    ids { ^devices.collect(_.id).asArray }

    built { ^group.notNil }

    // On the server: a group added to `target` by `addAction`, the source at
    // its head, then every device in order, each with the chain's bus, the
    // beat and the key busses. A chain already built is freed first.
    build { |target, addAction = \addToTail, beatDur = 0.6|
        this.free;
        group = Group(target, addAction);
        source = Synth.head(group, sourceDef, sourceArgs ++ [\bus, bus.index]);
        // A device that cannot be built costs that device only: the rest of
        // the chain comes up, in order, and the post window says which.
        devices.do { |d|
            try { d.build(group, \addToTail, bus.index, beatDur, keyBuses, onsetArgs.value) } { |err|
                d.forget;
                ("MegaSA: " ++ d.name ++ " (" ++ d.id ++ ") was not built on the " ++ MegaSASound.trackLabel(track) ++ " chain ("
                    ++ err.errorString ++ "); the chain plays without it.").warn;
            };
        };
        // The loop's phase, for a device that follows it (setPhaseBus), once
        // the devices are there: a group's n_set reaches the nodes in it
        // when it lands, and none that come after.
        phaseBus !? { |b| group.set(\phaseBus, b) };
        // And its grid, for a device that counts in its bars.
        grid !? { |g| group.set(*g) };
        ^group
    }

    // One n_set of the beat to the group, which reaches every device that
    // reads it (a device's own settings never go this way: two devices of a
    // type share their controls' names), and the tempo to each plugin, which
    // reads no synth control.
    setTempo { |beatDur, bpm|
        group !? { |g| g.set(\beatDur, beatDur) };
        devices.do { |d| d.plugin !? { |p| p.setTempo(bpm) } };
    }

    // The Looper's phase bus (its index), for the devices whose type follows
    // the loop's phase (MegaSAFx's `followsPhase`: the Slicer, on the beat):
    // kept, so a build sends it again, and sent to the group, which reaches
    // every device that reads it.
    // The loop's grid (MegaSAFx.gridControls), for the devices that count in
    // its bars (`followsGrid`: the Envelope Filter): kept for a build, and
    // sent to the group, as the phase bus is.
    setGrid { |controls|
        grid = controls;
        controls !? { |c| group !? { |g| g.set(*c) } };
    }

    setPhaseBus { |index|
        phaseBus = index;
        group !? { |g| g.set(\phaseBus, index) };
    }

    // The chain's delay in frames, and what its synths take from the real-
    // time pool: the sums of its devices'.
    latency { |sampleRate = 48000| ^devices.sum { |d| d.latency(sampleRate) } }

    memBytes { |sampleRate = 48000| ^devices.sum { |d| d.memBytes(sampleRate) } }

    // Off the server: the group goes, and with it the source and every
    // device's synth. The model stays.
    free {
        group !? (_.free);
        group = nil;
        source = nil;
        devices.do(_.forget);
    }

    printOn { |stream| stream << "MegaSAChain(" << track << ", " << this.ids << ")" }
}
