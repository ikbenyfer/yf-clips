package com.yf.clips;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Only for the PC. Called by zonder-pc-instellen.bat: "pair" offers the app's ADB key, "start" tries starting without the PC. */
public class PairReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        String a = String.valueOf(i.getAction());
        if (a.startsWith("test-")) { new Thread(() -> test(c.getApplicationContext(), a)).start(); return; }
        if ("start".equals(i.getAction())) SelfStart.start(c); else SelfStart.pair(c);
    }

    /** test-top makes a top video with the default choices; test-voice listens to the file voice.raw. */
    private static void test(Context c, String what) {
        String r;
        try {
            if (what.equals("test-voice")) r = Voice.test(c, new java.io.File(c.getExternalFilesDir(null), "voice.raw"));
            else {
                java.util.List<TopVideo.Item> l = TopVideo.auto(ClipStore.list(c), Prefs.p(c).getStringSet("favs", java.util.Collections.emptySet()), "");
                String game = l.get(0).clip.game();
                long t = System.currentTimeMillis();
                r = "" + new TopVideo(c, l, "TOP " + l.size() + " " + game + " MOMENTS", game, 12, true, true, p -> { }).make();
                r += " in " + (System.currentTimeMillis() - t) + " ms";
                for (TopVideo.Item x : l) r += "\n  " + x.clip.title() + " " + x.clip.ms + " ms: " + java.util.Arrays.toString(x.part(12, true));
            }
        } catch (Throwable e) { android.util.Log.e(ComboReceiver.TAG, "test", e); r = "failed " + e; }
        android.util.Log.i(ComboReceiver.TAG, "test result: " + r);
    }
}
