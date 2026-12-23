package com.yf.clips;

import java.util.Arrays;

/**
 * Guesses the most exciting moment of a clip from loudness (shouting, laughing, hits) and movement. It does not
 * know what a kill is; it finds where a lot happens at once. No Android types, so it is testable on a PC.
 */
final class Highlight {
    static final int STEP_MS = 100;
    /** loud: dB per step, or null without sound. motion: bytes per step of the encoded picture. */
    final float[] loud, motion;

    Highlight(float[] loud, float[] motion) { this.loud = loud; this.motion = motion; }

    /** Start in ms of the best part of lenMs; the end part when nothing stands out. */
    long start(long clipMs, long lenMs) {
        long max = Math.max(0, clipMs - lenMs);
        if (max == 0) return 0;
        int n = (int) (clipMs / STEP_MS);
        float[] a = level(loud, n, 6), b = level(motion, n, 0), s = new float[n];
        if (a == null && b == null) return max;
        for (int i = 0; i < n; i++) {
            float x = a == null ? 0 : a[i], y = b == null ? 0 : b[i];
            // Loud and busy together counts for more than either alone; a bit extra towards the end, where you press.
            s[i] = .6f * x + .3f * y + .4f * x * y + .15f * i / n;
        }
        // Average over 1.5 s, so one click or bump does not win. The last 1.5 s is skipped: that is "clip that" itself.
        int w = 15, last = Math.max(w, n - w), peak = -1;
        float sum = 0, best = -1;
        for (int i = 0; i < last; i++) {
            sum += s[i] - (i >= w ? s[i - w] : 0);
            if (i >= w - 1 && sum > best) { best = sum; peak = i - w / 2; }
        }
        // Two thirds build-up, one third reaction.
        return Math.max(0, Math.min(max, (long) peak * STEP_MS - lenMs * 2 / 3));
    }

    /** 0 = normal for this clip, 1 = its loudest or busiest; null when it hardly varies (less than minRange). */
    private static float[] level(float[] v, int n, float minRange) {
        if (v == null || n == 0 || v.length < n / 2) return null;
        float[] x = Arrays.copyOf(v, n), sorted = x.clone();
        for (int i = v.length; i < n; i++) x[i] = v[v.length - 1];
        Arrays.sort(sorted);
        float mid = sorted[n / 2], range = sorted[(int) ((n - 1) * .97)] - mid;
        if (range <= minRange || range < Math.abs(mid) * .1f && minRange == 0) return null;
        for (int i = 0; i < n; i++) x[i] = Math.max(0, Math.min(1.3f, (x[i] - mid) / range));
        return x;
    }
}
