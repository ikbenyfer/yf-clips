package com.yf.clips;

import java.nio.ByteBuffer;
import java.util.*;

public class CoreTest {
    static void spake() throws Exception {
        byte[] p = "123456".getBytes();
        Spake2 a = new Spake2(true, p), b = new Spake2(false, p), wrong = new Spake2(false, "654321".getBytes());
        a.finish(b.message); b.finish(a.message); wrong.finish(a.message);
        ok(new String(b.decrypt(a.encrypt("hoi".getBytes()))).equals("hoi"), "pairing: same code, same key");
        boolean refused = false;
        try { wrong.decrypt(a.encrypt(p)); } catch (java.security.GeneralSecurityException e) { refused = true; }
        ok(refused, "pairing: a wrong code is refused");
    }

    static void ok(boolean b, String m) { if (!b) throw new AssertionError(m); System.out.println("ok  " + m); }

    public static void main(String[] a) throws Exception {
        keys();
        spake();
        top();
        highlight();
        Random rnd = new Random(1);
        SampleRing r = new SampleRing(ByteBuffer.allocate(1_000_003));
        Map<Long, byte[]> truth = new HashMap<>();
        // 100 s at 30 fps, key every second, audio every 21 ms; about 200 kB/s so the ring holds only a few seconds
        long nextAudio = 0;
        for (int f = 0; f < 3000; f++) {
            long pts = f * 33_333L;
            for (; nextAudio <= pts; nextAudio += 21_333) r.add(SampleRing.AUDIO, ByteBuffer.wrap(new byte[400]), nextAudio, true);
            byte[] d = new byte[f % 30 == 0 ? 20000 : 3000 + rnd.nextInt(4000)];
            rnd.nextBytes(d);
            truth.put(pts, d);
            ok2(r.add(SampleRing.VIDEO, ByteBuffer.wrap(d), pts, f % 30 == 0));
        }
        List<SampleRing.Sample> l = r.last(2_000_000);
        long first = -1, last = -1; int audio = 0;
        ByteBuffer b = ByteBuffer.allocate(100_000);
        for (SampleRing.Sample s : l) {
            ok2(r.read(s, b));
            if (s.track == SampleRing.AUDIO) { audio++; continue; }
            if (first < 0) { first = s.pts; ok(s.key, "clip starts on a keyframe"); }
            ok2(s.pts > last); last = s.pts;
            byte[] got = new byte[b.remaining()]; b.get(got);
            if (!Arrays.equals(got, truth.get(s.pts))) throw new AssertionError("corrupt sample");
        }
        ok(true, "all samples intact after wrapping");
        ok(last == 2999 * 33_333L, "clip ends at the newest frame");
        ok(last - first >= 2_000_000 && last - first < 3_100_000, "length is 2 s plus at most one keyframe interval: " + (last - first));
        ok(audio > 90, "audio included");
        ok(!r.last(60_000_000).isEmpty() && r.last(60_000_000).get(0) != null, "asking for more than buffered gives what there is");
        SampleRing.Sample old = l.get(0);
        for (int i = 0; i < 300; i++) r.add(SampleRing.VIDEO, ByteBuffer.wrap(new byte[5000]), 200_000_000L + i, i == 0);
        ok(!r.read(old, b), "overwritten sample is refused");
        ok(new SampleRing(ByteBuffer.allocate(10)).last(1).isEmpty(), "empty buffer gives no clip");

        Combo c = new Combo();
        ok(c.want.size() == 2 && c.holdMs == 500, "default combo");
        c.holdMs = 0;
        c.key(Combo.RIGHT_GRIP, true); ok(!c.check(5000), "grip alone does nothing");
        c.key(0x138, true); ok(!c.check(5010), "other button does nothing");
        c.key(Combo.RIGHT_TRIGGER, true); ok(c.check(5020), "grip + trigger = clip");
        ok(!c.check(5030), "holding does not repeat");
        c.key(Combo.RIGHT_GRIP, false); c.check(6600); c.key(Combo.RIGHT_GRIP, true); ok(c.check(6700), "again after release");
        c.key(Combo.RIGHT_GRIP, false); c.check(6710); c.key(Combo.RIGHT_GRIP, true); ok(!c.check(6720), "cooldown");
        ok(!c.configure("311;0") && !c.configure("x") && !c.configure("") && c.want.contains(Combo.RIGHT_GRIP), "bad or single-button settings are refused");
        ok(c.configure("311,313;1000"), "own combo accepted");
        c.held.clear(); c.check(9000);
        c.key(311, true); c.key(313, true); ok(!c.check(10000) && !c.check(10900), "hold time: not yet");
        ok(c.check(11001), "hold time reached = clip");
        c.key(311, false); c.check(13000); c.key(311, true); c.check(13100); c.key(313, false); c.check(13500);
        c.key(313, true); ok(!c.check(14200), "letting go restarts the hold time");
        ok(Combo.codes(Combo.text(c.want)).equals(c.want), "settings survive saving");
    }
    static void highlight() {
        Random r = new Random(3);
        int n = 300; // 30 s
        for (int at : new int[]{60, 150, 240}) {
            float[] loud = new float[n], move = new float[n];
            for (int i = 0; i < n; i++) {
                loud[i] = -35 + 5 * r.nextFloat() + (i >= at && i < at + 20 ? 18 : 0);
                move[i] = 4000 + 1500 * r.nextFloat() + (i >= at - 5 && i < at + 15 ? 6000 : 0);
            }
            loud[20] = 0; // one bump against the microphone
            for (int i = 288; i < n; i++) loud[i] = -8; // saying "clip that"
            long s = new Highlight(loud, move).start(30000, 12000);
            ok(s <= at * 100 - 0 && s + 12000 >= at * 100 + 2000, "scream at " + at / 10 + " s is inside " + s / 1000.0 + " - " + (s / 1000.0 + 12));
            s = new Highlight(null, move).start(30000, 8000);
            ok2(s <= at * 100 && s + 8000 >= at * 100 + 1500);
            s = new Highlight(loud, null).start(30000, 8000);
            ok2(s <= at * 100 && s + 8000 >= at * 100 + 2000);
        }
        float[] flat = new float[n];
        ok(new Highlight(flat, flat).start(30000, 12000) == 18000 && new Highlight(null, null).start(30000, 12000) == 18000, "nothing special: last part");
        ok(new Highlight(flat, flat).start(6000, 12000) == 0, "short clip: whole clip");
    }
    static void top() {
        List<String> g = Arrays.asList("Gilla", "Overig", "Gilla", "Gilla");
        ok(TopPlan.pick(g, Arrays.asList(false, true, false, true), "Gilla").equals(Arrays.asList(3, 0, 2)), "three clips make a top 3, favourite first");
        ok(TopPlan.pick(Collections.nCopies(9, "Gilla"), Collections.nCopies(9, false), "Gilla").size() == 5, "never more than five");
        List<String> n = Arrays.asList("G - 3", "G - 1 knip 222222", "G - 1 knip 111111", "G - 2", "G - 1");
        ok(!TopPlan.replaced(0, n) && !TopPlan.replaced(1, n) && TopPlan.replaced(2, n) && !TopPlan.replaced(3, n) && TopPlan.replaced(4, n), "a trim replaces its original");
        ok(TopPlan.isTop("Top 3 Gilla") && !TopPlan.isTop("Top Golf") && !TopPlan.isTop("Gilla"), "earlier top videos are recognised");
        ok(TopPlan.part(30000, 12)[0] == 18000 && TopPlan.part(5000, 12)[0] == 0 && TopPlan.part(30000, 0)[0] == 0, "last part of a clip");
        for (int[] s : new int[][]{{1920, 1080}, {1440, 1440}, {720, 1600}}) for (boolean fill : new boolean[]{true, false}) {
            float[] k = TopPlan.scale(s[0], s[1], fill);
            float shape = k[0] * TopPlan.W / (k[1] * TopPlan.H);
            ok2(Math.abs(shape - (float) s[0] / s[1]) < .001);
            ok2(fill ? Math.min(k[0], k[1]) > .999 && Math.max(k[0], k[1]) >= 1 : Math.max(k[0], k[1]) < 1.001);
        }
        ok(true, "picture keeps its shape, filling or fitting");
    }
    static void keys() throws Exception {
        java.io.File f = java.io.File.createTempFile("adb", "key");
        f.delete();
        AdbKey k = AdbKey.load(f), again = AdbKey.load(f);
        f.delete();
        ok(k.pub.equals(again.pub), "key survives a restart");
        java.security.cert.X509Certificate c = k.certificate();
        c.verify(k.pub);
        c.checkValidity();
        ok(c.getPublicKey().equals(k.pub), "certificate is valid and carries the key");
        String s = new String(k.adbPublic(), "UTF-8");
        ByteBuffer b = ByteBuffer.wrap(Base64.getDecoder().decode(s.split(" ")[0])).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        java.math.BigInteger n = k.pub.getModulus(), w = java.math.BigInteger.ONE.shiftLeft(32);
        ok(b.capacity() == 524 && b.getInt(0) == 64 && b.getInt(520) == 65537, "adb key layout");
        ok(n.multiply(java.math.BigInteger.valueOf(b.getInt(4) & 0xffffffffL)).add(java.math.BigInteger.ONE).mod(w).signum() == 0, "adb key n0inv");
        byte[] m = new byte[257];
        for (int i = 0; i < 256; i++) m[256 - i] = b.get(8 + i);
        ok(new java.math.BigInteger(m).equals(n) && s.endsWith("\0"), "adb key modulus");
    }
    static void ok2(boolean b) { if (!b) throw new AssertionError(); }
}
