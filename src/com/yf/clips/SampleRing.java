package com.yf.clips;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** Ring buffer of encoded samples; the oldest ones make room for new ones. No Android types, so it is testable on a PC. */
final class SampleRing {
    static final int VIDEO = 0, AUDIO = 1;

    static final class Sample {
        final int track, size;
        final long pos, pts;
        final boolean key;
        Sample(int track, long pos, int size, long pts, boolean key) {
            this.track = track; this.pos = pos; this.size = size; this.pts = pts; this.key = key;
        }
    }

    private final ByteBuffer buf;
    private final int cap;
    private long head; // ever-growing write position; the real offset is head % cap
    private final ArrayDeque<Sample> samples = new ArrayDeque<>();

    SampleRing(ByteBuffer buf) { this.buf = buf; this.cap = buf.capacity(); }

    synchronized boolean add(int track, ByteBuffer src, long pts, boolean key) {
        int size = src.remaining();
        if (size == 0 || size > cap / 2) return false;
        long pos = head;
        int off = (int) (pos % cap);
        if (off + size > cap) { pos += cap - off; off = 0; }
        long end = pos + size;
        while (!samples.isEmpty() && samples.peekFirst().pos < end - cap) samples.pollFirst();
        ByteBuffer dst = buf.duplicate();
        dst.position(off);
        dst.put(src);
        head = end;
        samples.addLast(new Sample(track, pos, size, pts, key));
        return true;
    }

    /** Everything needed for a clip of at least durUs, starting on a keyframe. Empty when there is no video yet. */
    synchronized List<Sample> last(long durUs) {
        long newest = Long.MIN_VALUE;
        for (Sample s : samples) if (s.track == VIDEO) newest = Math.max(newest, s.pts);
        long start = Long.MIN_VALUE;
        for (Sample s : samples) {
            if (s.track != VIDEO || !s.key) continue;
            if (start == Long.MIN_VALUE || s.pts <= newest - durUs) start = s.pts;
        }
        List<Sample> out = new ArrayList<>();
        if (start == Long.MIN_VALUE) return out;
        for (Sample s : samples) if (s.pts >= start && s.pts <= newest + 50_000) out.add(s);
        return out;
    }

    /** Copies a sample; false when it has been overwritten in the meantime. */
    synchronized boolean read(Sample s, ByteBuffer dst) {
        if (s.pos < head - cap) return false;
        ByteBuffer src = buf.duplicate();
        int off = (int) (s.pos % cap);
        src.limit(off + s.size);
        src.position(off);
        dst.clear();
        dst.put(src);
        dst.flip();
        return true;
    }

    synchronized long bufferedUs() {
        long a = Long.MAX_VALUE, b = Long.MIN_VALUE;
        for (Sample s : samples) if (s.track == VIDEO) { a = Math.min(a, s.pts); b = Math.max(b, s.pts); }
        return b > a ? b - a : 0;
    }
}
