// megalooper — the loop's waveform (2026-12-11), for the bar grid on Perform:
// the loop's audio boiled down to `columns` peaks, each the loudest sample of
// either channel in its share of the loop, from its start (the grid's left
// edge) to its end. The window draws them once into a picture and lays that
// under the beats, so a repaint costs one image (gui-status.scd).
//
//   - Read when the loop's audio changes: the take is in (its length is
//     final), an overdub ends (and once a pass while it goes on, for loops
//     up to a minute, so the overdub grows on screen), a multiply, the next
//     loop swapped in. An undo brings back the peaks its snapshot had; a
//     new take and a clear forget them.
//   - The audio comes to the language a chunk at a time (reader:
//     MegaFiles.readBuffer), so a five-minute loop never sits in memory whole,
//     and the peaks are found in a Routine that lets the clocks run every
//     `slice` seconds (as LooperSlices does): the drums decide their hits
//     100 ms ahead on SystemClock. A long loop is looked at every `stride`th
//     frame: at 256 frames a column it looks the same at screen width.
//   - Something changing the loop while a read runs (a take, a clear, an
//     undo, another read) drops that read: its audio may be another's.
//
// A part of the Looper (as LooperSlices is): it asks the Looper for its
// buffer and its loop, and says its changes as the Looper's (\wavePeaks).
LooperWave {
    var looper;
    // The peaks, 0..1, one a column (FloatArray), or nil for none.
    var <peaks;
    var <>columns = 1024;
    // Frames per chunk read, and how long the search works between waits.
    var <>chunkFrames = 262144, <>slice = 0.003;
    // A pass of an overdub reads again only for loops this long or shorter.
    var <>overdubFollowSecs = 60;
    // How the audio comes to the language: { |buf, from, frames, action| },
    // action.(FloatArray, interleaved); how the reading runs: { |fn| }, a
    // Routine on SystemClock; how a later read waits: { |secs, fn| }. A test
    // hands its own.
    var <>reader, <>runner, <>later;
    var serial = 0;

    *new { |looper| ^super.newCopyArgs(looper).init }

    init {
        // A temporary file of its own (MegaFiles.readBuffer): the slices
        // read the same loop at the same time.
        reader = { |buf, from, frames, action| MegaFiles.readBuffer(buf, from, frames, { |data| action.value(data) }) };
        runner = { |fn| Routine(fn).play(SystemClock) };
        later = { |secs, fn| SystemClock.sched(secs, { fn.value; nil }) };
    }

    // Every `stride`th frame for a loop `frames` long: at least
    // `perColumn` frames looked at in each column.
    *strideFor { |frames, columns = 1024, perColumn = 256|
        ^(frames / (columns * perColumn)).floor.asInteger.max(1)
    }

    // Folds a chunk of interleaved audio (`chans` channels) that starts
    // `offset` frames into a loop `total` frames long into `out` (columns
    // peaks), every `stride`th frame of the loop. `pause` is called now and
    // then (a Routine's chance to let the clocks run).
    *foldInto { |out, data, chans, offset, total, stride = 1, pause|
        var n = data.size div: chans, cols = out.size, f, col, v, a, k = 0;
        // The first frame of the loop's stride grid in this chunk.
        f = (stride - (offset % stride)) % stride;
        while { f < n } {
            col = ((offset + f) * cols / total).floor.asInteger.min(cols - 1);
            v = out[col];
            chans.do { |c| a = data[(f * chans) + c].abs; if(a > v) { v = a } };
            out[col] = v;
            f = f + stride;
            k = k + 1;
            if((k % 4096) == 0) { pause.value };
        };
        ^out
    }

    // The peaks of a whole loop held in one array (a test's, a render's).
    *peaksOf { |data, chans = 2, columns = 1024, stride = 1|
        var total = data.size div: chans;
        if(total <= 0) { ^nil };
        ^this.foldInto(FloatArray.fill(columns, 0), data, chans, 0, total, stride).collect { |p| p.min(1) }
    }

    // Beat Shift (Looper.prBeatShiftLands): the loop `frames` later round its
    // `total`: the peaks with it, to the nearest column (a read on its way is
    // for the loop as it was, and is dropped).
    rotate { |frames, total|
        var k;
        serial = serial + 1;
        if(peaks.isNil or: { total.isNil } or: { total <= 0 }) { ^this };
        k = (frames / total * peaks.size).round.asInteger;
        // (an Array's rotate: a FloatArray has none, and its asArray is itself)
        peaks = FloatArray.newFrom(Array.newFrom(peaks).rotate(k));
        this.prSay;
    }

    // ---- Reading ------------------------------------------------------------------

    // The loop's peaks, read from its audio as it is now, `delay` seconds
    // from now (an overdub's end lets the recorder's fade out first). The
    // window hears \wavePeaks when they are in.
    read { |delay = 0|
        var mySerial;
        serial = serial + 1;
        mySerial = serial;
        if(delay > 0) { later.value(delay, { if(mySerial == serial) { this.prRead(mySerial) } }) } {
            this.prRead(mySerial)
        };
    }

    prRead { |mySerial|
        var region = looper.prLoopRegion, buf = region[0], start = region[1], total = region[2];
        var chans, stride;
        if(buf.isNil or: { total.isNil } or: { total <= 0 }) { ^this };
        chans = buf.numChannels ? 2;
        stride = this.class.strideFor(total, columns);
        runner.value({
            var out = FloatArray.fill(columns, 0), at = 0, mark = Main.elapsedTime, cond, got, n;
            // Waits from now, not from the Routine's logical time, which
            // stands still while it works (LooperKey.prHear).
            var pause = {
                if((Main.elapsedTime - mark) > slice) {
                    ((Main.elapsedTime - thisThread.seconds).max(0) + 0.001).wait;
                    mark = Main.elapsedTime;
                };
            };
            while { (at < total) and: { mySerial == serial } } {
                n = chunkFrames.min(total - at);
                cond = Condition(false);
                got = nil;
                reader.value(buf, start + at, n, { |data| got = data; cond.test = true; cond.signal });
                cond.wait;
                if(got.notNil and: { mySerial == serial }) {
                    this.class.foldInto(out, got, chans, at, total, stride, pause);
                };
                at = at + n;
            };
            if(mySerial == serial) {
                peaks = out.collect { |p| p.min(1) };
                this.prSay;
                this.prFollowOverdub(mySerial);
            };
        });
    }

    // An overdub starts: its first pass read when it is through (a loop up
    // to overdubFollowSecs long), and each after it (prFollowOverdub).
    overdubStarted {
        var dur = looper.loopDuration;
        if((dur > 0) and: { dur <= overdubFollowSecs }) { this.read(dur) };
    }

    // While the loop is overdubbed, read again a pass later.
    prFollowOverdub { |mySerial|
        var dur = looper.loopDuration;
        if((looper.state == \overdubbing) and: { dur > 0 } and: { dur <= overdubFollowSecs }) {
            later.value(dur, {
                if((mySerial == serial) and: { looper.state == \overdubbing }) { this.read };
            });
        };
    }

    // ---- The loop gone, an undo -----------------------------------------------------

    // Cmd-period, a new take: a read on its way is for a loop that is gone.
    forget { serial = serial + 1 }

    clear {
        serial = serial + 1;
        if(peaks.notNil) { peaks = nil; this.prSay };
    }

    // What an undo snapshot keeps (Looper.snapshotForUndo), and brings back.
    takeState { ^(wavePeaks: peaks) }

    restoreTake { |st|
        serial = serial + 1;
        peaks = st[\wavePeaks];
        this.prSay;
    }

    prSay { looper.changed(\wavePeaks, (peaks ? []).size) }
}
