// The loop's waveform for the bar grid (LooperWave): the peaks a loop's audio
// boils down to, read a chunk at a time and every stride-th frame of a long
// loop, and the part's reads (when they land, when they are dropped, a pass
// at a time while overdubbing, undo and clear). A stub Looper; the audio is a
// FloatArray the test's reader hands out, the clock a list of what waits.

if(~tAssert.isNil) { (thisProcess.nowExecutingPath.dirname +/+ "_harness.scd").load };
~tFile.("test-wave");

// ---------------------------------------------------------------- rules --
{
var c = LooperWave, n = 4096, data, whole, chunked, at;
~tEq.("a 10 s loop is looked at whole", c.strideFor(480000), 1);
~tEq.("a 5 min loop every 54th frame (256 frames a column)", c.strideFor(14400000), 54);
thisThread.randSeed = 3;
data = FloatArray.fill(n * 2, { 0.01.rand2 });
data[(1000 * 2) + 1] = 0.8;    // right channel, frame 1000: column 1 of 8
data[3000 * 2] = -0.5;         // left channel, frame 3000: column 5 of 8
whole = c.peaksOf(data, 2, 8);
~tEq.("the loudest sample of either channel in each column, a negative one too",
    whole.collect { |p| (p * 100).round.asInteger }.as(Array), [1, 80, 1, 1, 1, 50, 1, 1]);
~tEq.("nothing to read: no peaks", c.peaksOf(FloatArray[], 2, 8), nil);
// The same loop folded a chunk at a time (as the part reads it) at a stride
// that does not divide the chunks.
whole = c.peaksOf(data, 2, 64, 3);
chunked = FloatArray.fill(64, 0);
at = 0;
while { at < n } {
    var k = 1000.min(n - at);
    c.foldInto(chunked, data.copyRange(at * 2, ((at + k) * 2) - 1), 2, at, n, 3);
    at = at + k;
};
~tEq.("read in chunks of 1000 frames at stride 3: the same peaks as at once",
    chunked.as(Array), whole.as(Array));
}.value;

// ----------------------------------------------------------- the part --
{
var l = ~tLooper.(), w, said = List.new, waits = List.new, calls = List.new, audio, held = List.new;
var sr = 48000, frames = 9000, start = 500;
thisThread.randSeed = 5;
audio = FloatArray.fill((start + frames + 100) * 2, { 0.02.rand2 });
audio[(start + 4500) * 2] = 0.9;    // the middle of the loop
audio[(start - 10) * 2] = 1.0;      // before the loop: not in it
~tPut.(l, \buffer, Buffer.newCopyArgs(nil, 0, start + frames + 100, 2));    // never sent: no server
~tPut.(l, \startFrame, start);
~tPut.(l, \loopFrames, frames);
~tPut.(l, \state, \playing);
w = l.wavePart;
w.columns = 16;
w.chunkFrames = 2000;
w.slice = 1e9;
w.reader = { |buf, from, n, action|
    calls.add([from, n]);
    action.value(audio.copyRange(from * 2, ((from + n) * 2) - 1));
};
w.runner = { |fn| fn.value };
w.later = { |secs, fn| waits.add([secs, fn]) };
SimpleController(l).put(\wavePeaks, { |m, what, count| said.add(count) });

~tEq.("no peaks before a read", l.wavePeaks, nil);
w.read;
~tEq.("read a chunk at a time, from the loop's start in its buffer",
    calls.asArray, [[500, 2000], [2500, 2000], [4500, 2000], [6500, 2000], [8500, 1000]]);
~tEq.("...every 2nd frame (16 columns of 256 frames looked at), as strideFor says", LooperWave.strideFor(frames, 16), 2);
~tEq.("...the loop's peaks, the loudest in the middle, nothing from before the loop",
    l.wavePeaks.as(Array), LooperWave.peaksOf(audio.copyRange(start * 2, ((start + frames) * 2) - 1), 2, 16, 2).as(Array));
~tNear.("...the middle column holds the 0.9", l.wavePeaks[8], 0.9, 1e-6);
~tEq.("...said: 16 peaks", said.asArray, [16]);
~tEq.("...playing, not overdubbing: no read waits", waits.size, 0);

// An undo's snapshot, a clear, the undo.
held = w.takeState;
w.clear;
~tEq.("clear: no peaks, said as 0", [l.wavePeaks, said.last], [nil, 0]);
w.restoreTake(held);
~tEq.("an undo brings back its snapshot's peaks", l.wavePeaks.as(Array), held[\wavePeaks].as(Array));

// The loop changing while a read is under way (the clear lands between two
// chunks): the read stops there and lands nothing.
calls.clear;
w.reader = { |buf, from, n, action|
    calls.add([from, n]);
    if(calls.size == 2) { w.clear };
    action.value(audio.copyRange(from * 2, ((from + n) * 2) - 1));
};
said.clear;
w.read;
~tEq.("a read overtaken by a clear lands nothing and reads no further",
    [l.wavePeaks, said.asArray, calls.size], [nil, [0], 2]);

// A read that waits (an overdub's end), dropped by a newer change.
w.reader = { |buf, from, n, action| action.value(audio.copyRange(from * 2, ((from + n) * 2) - 1)) };
w.runner = { |fn| fn.value };
w.read(0.1);
~tEq.("read(0.1): it waits", [waits.size, waits.last[0]], [1, 0.1]);
w.clear;
waits.last[1].value;
~tEq.("...a clear before it is due: nothing read", l.wavePeaks, nil);

// An overdub: a read a pass later, and again each pass while it goes on.
waits.clear;
~tPut.(l, \state, \overdubbing);
w.overdubStarted;
~tNear.("an overdub: a read when its first pass is through (the loop's length)", waits.last[0], frames / sr, 1e-9);
waits.last[1].value;
~tAssert.("...read", l.wavePeaks.notNil);
~tEq.("...and the next pass's asked for", waits.size, 2);
~tPut.(l, \state, \playing);
waits.last[1].value;
~tEq.("...the overdub over: no more", waits.size, 2);
~tPut.(l, \state, \overdubbing);
~tPut.(l, \loopFrames, sr * 90);
waits.clear;
w.overdubStarted;
~tEq.("a 90 s loop overdubbed: read only at the overdub's end", waits.size, 0);
~tPut.(l, \loopFrames, 0);
w.clear;
w.read;
~tEq.("no loop: nothing read", l.wavePeaks, nil);
}.value;
