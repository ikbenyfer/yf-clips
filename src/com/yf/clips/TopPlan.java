package com.yf.clips;

import java.util.ArrayList;
import java.util.List;

/** The choices behind a "top 5" video, without Android types so they can be tested on a PC. */
final class TopPlan {
    static final int MIN = 2, MAX = 5, W = 1080, H = 1920;

    /** Names are newest first. Picks favourites first, then the newest; never an earlier top video. */
    static List<Integer> pick(List<String> games, List<Boolean> favs, String game) {
        List<Integer> out = new ArrayList<>();
        for (int pass = 0; pass < 2; pass++) for (int i = 0; i < games.size() && out.size() < MAX; i++)
            if (games.get(i).equals(game) && favs.get(i) == (pass == 0)) out.add(i);
        return out;
    }

    /** A trimmed clip replaces its original (and the newest trim wins), or the same moment would be in twice. */
    static boolean replaced(int i, List<String> titles) {
        String me = titles.get(i), base = base(me);
        for (int j = 0; j < titles.size(); j++) {
            String t = titles.get(j);
            if (j == i || !base(t).equals(base) || t.equals(base)) continue;
            if (me.equals(base) || j < i) return true;
        }
        return false;
    }

    private static String base(String title) { return title.replaceAll("( knip \\d{6})+$", ""); }

    static boolean isTop(String game) { return game.matches("Top \\d .*"); }

    /** The last part of the clip: you press the buttons just after the moment. Returns {from, to} in ms. */
    static long[] part(long clipMs, int seconds) {
        return new long[]{seconds == 0 ? 0 : Math.max(0, clipMs - seconds * 1000L), clipMs};
    }

    /** Half-sizes (x, y) in GL units for a w*h picture in the portrait frame: filling it, or fitting inside it. */
    static float[] scale(int w, int h, boolean fill) {
        float x = 1, y = 1, src = (float) w / h, dst = (float) W / H;
        if (src > dst == fill) x = src / dst; else y = dst / src;
        return new float[]{x, y};
    }
}
