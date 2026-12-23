package com.yf.clips;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Set;

/** Called by KeyReader when the combo is pressed. The manifest lets only the adb shell user call this. */
public class ComboReceiver extends BroadcastReceiver {
    static final String TAG = "YfClips";
    /** True while the button test is on screen: then the combo must not make a clip. */
    static volatile boolean testing;
    static volatile String game;

    @Override public void onReceive(Context c, Intent i) {
        if (testing || !Prefs.buttons(c)) return;
        String pkg = i.getStringExtra("pkg");
        if (pkg == null || pkg.isEmpty() || pkg.equals(c.getPackageName()) || pkg.startsWith("com.oculus.") || pkg.startsWith("com.meta.")) game = null;
        else try {
            PackageManager pm = c.getPackageManager();
            game = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) { game = null; }
        if (RecorderService.running) RecorderService.clip();
        else Toast.makeText(c.getApplicationContext(), "YF Clips: de buffer staat uit", Toast.LENGTH_SHORT).show();
    }

    static final class State { int fired; Set<Integer> held, seen; }

    /** Null when the reader is not running. */
    static State state(Context c) {
        File f = new File(c.getExternalFilesDir(null), "keys");
        if (System.currentTimeMillis() - f.lastModified() > 15_000) return null;
        String[] p = read(f).split(";", -1);
        // Caught halfway through a write: skip this one, the next look is 150 ms later.
        if (p.length != 4) return last;
        State s = new State();
        s.fired = Integer.parseInt(p[0]);
        s.held = Combo.codes(p[1]);
        s.seen = Combo.codes(p[2]);
        return last = s;
    }

    private static State last;

    static Combo config(Context c) {
        Combo k = new Combo();
        k.configure(read(new File(c.getExternalFilesDir(null), "combo")));
        return k;
    }

    static boolean save(Context c, Set<Integer> want, long holdMs) {
        try {
            Files.write(new File(c.getExternalFilesDir(null), "combo").toPath(), (Combo.text(want) + ";" + holdMs).getBytes());
            return true;
        } catch (IOException e) { return false; }
    }

    private static String read(File f) {
        try { return new String(Files.readAllBytes(f.toPath())); } catch (IOException e) { return ""; }
    }

    static String describe(Combo k) {
        StringBuilder b = new StringBuilder();
        for (int x : k.want) b.append(b.length() == 0 ? "" : " + ").append(Combo.name(x));
        return b.toString();
    }
}
