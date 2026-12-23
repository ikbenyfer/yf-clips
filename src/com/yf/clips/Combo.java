package com.yf.clips;

import java.util.Set;
import java.util.TreeSet;

/** Fires once when all chosen buttons have been down together for holdMs; re-arms after one is released. */
final class Combo {
    static final long COOLDOWN_MS = 1000;
    static final int RIGHT_TRIGGER = 0x137, RIGHT_GRIP = 0x139, META = 0x9f;

    final Set<Integer> want = new TreeSet<>(), held = new TreeSet<>();
    long holdMs = 500; // trigger and grip are often tapped together in games
    private long since = -1, last = -COOLDOWN_MS;
    private boolean fired;

    Combo() { want.add(RIGHT_TRIGGER); want.add(RIGHT_GRIP); }

    /** Format: "304,311;0" (key codes; hold time). Keeps the old setting when the text is unusable. */
    boolean configure(String s) {
        try {
            String[] p = s.trim().split(";");
            Set<Integer> w = codes(p[0]);
            long h = Long.parseLong(p[1]);
            if (w.size() < 2 || h < 0) return false;
            want.clear();
            want.addAll(w);
            holdMs = h;
            since = -1;
            fired = false;
            return true;
        } catch (RuntimeException e) { return false; }
    }

    static Set<Integer> codes(String s) {
        Set<Integer> r = new TreeSet<>();
        for (String x : s.split(",")) if (!x.isEmpty()) r.add(Integer.parseInt(x));
        return r;
    }

    static String text(Set<Integer> codes) {
        StringBuilder b = new StringBuilder();
        for (int c : codes) b.append(b.length() == 0 ? "" : ",").append(c);
        return b.toString();
    }

    static String name(int code) {
        switch (code) {
            case 0x130: return "A";
            case 0x131: return "B";
            case 0x133: return "X";
            case 0x134: return "Y";
            case 0x136: return "Linker trigger";
            case 0x137: return "Rechter trigger";
            case 0x138: return "Linker grip";
            case 0x139: return "Rechter grip";
            case 0x13b: return "Menu";
            case 0x13d: return "Linker stick";
            case 0x13e: return "Rechter stick";
            default: return "Knop " + Integer.toHexString(code);
        }
    }

    void key(int code, boolean down) { if (down) held.add(code); else held.remove(code); }

    /** Call after every key, and again once holdMs has passed. */
    boolean check(long nowMs) {
        if (!held.containsAll(want)) { since = -1; fired = false; return false; }
        if (since < 0) since = nowMs;
        if (fired || nowMs - since < holdMs) return false;
        fired = true;
        if (nowMs - last < COOLDOWN_MS) return false;
        last = nowMs;
        return true;
    }
}
