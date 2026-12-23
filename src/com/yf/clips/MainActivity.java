package com.yf.clips;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.util.LruCache;
import android.util.Size;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

public class MainActivity extends Activity {
    private static final int BG = 0xFF0F1115, CARD = 0xFF1A1E26, LINE = 0xFF2A303C, TEXT = 0xFFF2F4F8, DIM = 0xFF9AA3B2,
            ACCENT = 0xFFFFC93C, GREEN = 0xFF4ADE80, RED = 0xFFFF6B6B;
    private static final int REQ_START = 1, REQ_CAPTURE = 2, REQ_READ = 3, REQ_DELETE = 4;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newFixedThreadPool(3);
    private final LruCache<Long, Bitmap> thumbs = new LruCache<>(60);

    private FrameLayout content;
    private TextView navClips, navSettings, dot, status, statusSub, startBtn, clipBtn, warn;
    private String page = "clips";
    private int seenSaved, seenFired = -1;
    private long comboAt;
    private boolean started, autoTried;

    // clips page
    private List<ClipStore.Clip> all = new ArrayList<>(), shown = new ArrayList<>();
    private String filter = "Alles";
    private LinearLayout filters;
    private TextView empty;
    private final BaseAdapter adapter = new Grid();

    // player page
    private VideoView player;
    private ClipStore.Clip open;
    private SeekBar seek, from, to;
    private TextView time, range, playBtn;
    private boolean dragging;

    // settings page
    private TextView test, lampCombo, lengthNote, comboText;
    private LinearLayout keyRow;
    private String keyDrawn;
    private Combo comboCfg = new Combo();

    // ---------- small view helpers ----------

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private GradientDrawable round(int color, int radius, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    private void press(View v, int color, int radius, int stroke) {
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), round(color, radius, stroke), null));
    }

    private TextView button(String s, boolean primary, Runnable r) {
        TextView b = text(s, 15, primary ? 0xFF15171C : TEXT, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(18), 0, dp(18), 0);
        b.setMinHeight(dp(48)); // big enough to hit with a controller ray
        press(b, primary ? ACCENT : 0xFF262C38, 12, 0);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    private LinearLayout box(boolean vertical) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        if (!vertical) l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private static LinearLayout.LayoutParams lp(int w, int h, float weight) { return new LinearLayout.LayoutParams(w, h, weight); }

    private LinearLayout.LayoutParams gap(LinearLayout.LayoutParams p, int left, int top) {
        p.leftMargin = dp(left);
        p.topMargin = dp(top);
        return p;
    }

    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT, FULL = ViewGroup.LayoutParams.MATCH_PARENT;

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    static String clock(long ms) { return String.format(Locale.ROOT, "%d:%02d", ms / 60000, ms / 1000 % 60); }

    // ---------- frame ----------

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        comboCfg = ComboReceiver.config(this);
        LinearLayout root = box(false);
        root.setBackgroundColor(BG);
        root.setGravity(Gravity.TOP);

        LinearLayout side = box(true);
        side.setPadding(dp(18), dp(22), dp(18), dp(18));
        side.setBackgroundColor(0xFF14171D);
        side.addView(text("YF Clips", 24, TEXT, true));
        navClips = nav("Mijn clips", "clips");
        navSettings = nav("Instellingen", "settings");
        side.addView(navClips, gap(lp(FULL, dp(48), 0), 0, 22));
        side.addView(navSettings, gap(lp(FULL, dp(48), 0), 0, 6));
        side.addView(new View(this), lp(1, 0, 1));

        warn = text("De knoppencombinatie staat nog uit. Tik hier om hem in te stellen.", 13, 0xFF15171C, true);
        warn.setPadding(dp(12), dp(10), dp(12), dp(10));
        press(warn, ACCENT, 12, 0);
        warn.setOnClickListener(v -> { if (SelfStart.working()) return; if (SelfStart.ready(this) && SelfStart.status == null) SelfStart.start(this); else comboHelp(); });
        side.addView(warn, gap(lp(FULL, WRAP, 0), 0, 0));

        LinearLayout card = box(true);
        card.setBackground(round(CARD, 16, LINE));
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        LinearLayout line = box(false);
        dot = text("●", 14, DIM, false);
        status = text("", 16, TEXT, true);
        line.addView(dot);
        line.addView(status, gap(lp(WRAP, WRAP, 0), 8, 0));
        card.addView(line);
        statusSub = text("", 13, DIM, false);
        card.addView(statusSub, gap(lp(FULL, WRAP, 0), 0, 4));
        startBtn = button("", true, this::toggle);
        card.addView(startBtn, gap(lp(FULL, dp(48), 0), 0, 12));
        clipBtn = button("Clip nu", false, RecorderService::clip);
        card.addView(clipBtn, gap(lp(FULL, dp(48), 0), 0, 8));
        side.addView(card, gap(lp(FULL, WRAP, 0), 0, 12));

        root.addView(side, lp(dp(250), FULL, 0));
        content = new FrameLayout(this);
        root.addView(content, lp(0, FULL, 1));
        setContentView(root);
        show("clips");
    }

    private TextView nav(String s, String target) {
        TextView t = text(s, 16, TEXT, true);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(dp(14), 0, dp(14), 0);
        t.setOnClickListener(v -> show(target));
        return t;
    }

    private void show(String p) {
        closePlayer();
        page = p;
        testMode();
        press(navClips, p.equals("settings") ? Color.TRANSPARENT : 0xFF262C38, 12, 0);
        press(navSettings, p.equals("settings") ? 0xFF262C38 : Color.TRANSPARENT, 12, 0);
        content.removeAllViews();
        lampCombo = null;
        if (p.equals("settings")) content.addView(settings()); else { content.addView(clips()); reload(); }
        tick();
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        testMode();
        reload();
        loop.run();
    }

    @Override protected void onResume() {
        super.onResume();
        if (!autoTried && Prefs.auto(this) && !RecorderService.running) toggle();
        autoTried = true;
    }

    @Override protected void onStop() {
        super.onStop();
        started = false;
        ComboReceiver.testing = false;
        ui.removeCallbacks(loop);
        if (player != null) player.pause();
    }

    /** Only while this window has focus: a panel left open behind a game must not swallow the combo. */
    private void testMode() {
        ComboReceiver.testing = started && page.equals("settings") && hasWindowFocus();
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        testMode();
    }

    @Override protected void onDestroy() { io.shutdown(); super.onDestroy(); }

    @Override public void onBackPressed() {
        if (page.equals("clips")) super.onBackPressed(); else show("clips");
    }

    private final Runnable loop = new Runnable() {
        @Override public void run() {
            ui.removeCallbacks(this);
            tick();
            if (started) ui.postDelayed(this, 150);
        }
    };

    private void tick() {
        boolean on = RecorderService.running, busy = RecorderService.busy();
        dot.setTextColor(on ? GREEN : DIM);
        status.setText(on ? "Buffer aan" : busy ? "Even geduld" : "Buffer uit");
        String err = RecorderService.error;
        int max = RecorderService.maxSeconds();
        statusSub.setText(err != null ? err : on
                ? RecorderService.bufferedSeconds() + " van " + max + " s klaar\n" + Prefs.how(this) + (Voice.status == null ? "" : "\n" + Voice.status)
                : "Zet de buffer aan en start je game");
        statusSub.setTextColor(err != null ? RED : DIM);
        startBtn.setText(on ? "Stop buffer" : "Start buffer");
        startBtn.setEnabled(!busy);
        startBtn.setAlpha(busy ? .5f : 1);
        clipBtn.setVisibility(on ? View.VISIBLE : View.GONE);
        ComboReceiver.State keys = ComboReceiver.state(this);
        if (started) SelfStart.ifNeeded(this);
        String self = SelfStart.status;
        warn.setVisibility(Prefs.buttons(this) && (keys == null || SelfStart.working()) ? View.VISIBLE : View.GONE);
        warn.setText(self != null ? self : SelfStart.ready(this) ? "Knoppenlezer starten..." : "De knoppencombinatie staat nog uit. Tik hier om hem in te stellen.");
        if (seenSaved != RecorderService.saved) { seenSaved = RecorderService.saved; reload(); }

        if (lampCombo != null) {
            if (keys != null) {
                if (seenFired >= 0 && keys.fired > seenFired) comboAt = SystemClock.elapsedRealtime();
                seenFired = keys.fired;
            }
            lamp(lampCombo, comboAt > 0 && SystemClock.elapsedRealtime() - comboAt < 1500);
            drawKeys(keys);
            lengthNote.setVisibility(on && Prefs.seconds(this) > max ? View.VISIBLE : View.GONE);
        }
        if (player != null) playBtn.setText(player.isPlaying() ? "Pauze" : "Speel");
        if (player != null && !dragging && player.isPlaying()) {
            int at = player.getCurrentPosition();
            if (at >= to.getProgress() && to.getProgress() < to.getMax()) { player.pause(); player.seekTo(from.getProgress()); }
            seek.setProgress(at);
            time.setText(clock(at) + " / " + clock(seek.getMax()));
        }
    }

    /** One chip per button the Quest has passed on; yellow = part of the combo, green edge = down right now. */
    private void drawKeys(ComboReceiver.State k) {
        Set<Integer> seen = new TreeSet<>(), show = new TreeSet<>(comboCfg.want);
        for (String x : Prefs.p(this).getString("seen", "").split(",")) if (!x.isEmpty()) seen.add(Integer.parseInt(x));
        if (k != null && seen.addAll(k.seen)) Prefs.p(this).edit().putString("seen", Combo.text(seen)).apply();
        show.addAll(seen);
        Set<Integer> held = k == null ? Collections.emptySet() : k.held;
        String now = show + " " + held + comboCfg.want + comboCfg.holdMs;
        if (now.equals(keyDrawn)) return;
        keyDrawn = now;
        keyRow.removeAllViews();
        for (int code : show) {
            boolean on = comboCfg.want.contains(code);
            chip(keyRow, Combo.name(code), on, () -> pickKey(code));
            if (held.contains(code)) keyRow.getChildAt(keyRow.getChildCount() - 1).setBackground(round(GREEN, 20, 0));
        }
        StringBuilder missing = new StringBuilder();
        for (int code : comboCfg.want) if (!seen.contains(code)) missing.append(missing.length() == 0 ? "" : ", ").append(Combo.name(code));
        comboText.setText(ComboReceiver.describe(comboCfg));
        test.setText(missing.length() == 0 ? "Tik op een knop om hem te kiezen of weg te halen."
                : "Nog niet gezien: " + missing + ". Druk erop om te testen; blijft dit staan, dan geeft de Quest die knop niet door.");
        test.setTextColor(missing.length() == 0 ? DIM : ACCENT);
    }

    private void pickKey(int code) {
        Set<Integer> w = new TreeSet<>(comboCfg.want);
        if (!w.remove(code)) w.add(code);
        if (w.size() < 2) { toast("Kies minstens twee knoppen"); return; }
        saveCombo(w, comboCfg.holdMs);
    }

    private void saveCombo(Set<Integer> w, long hold) {
        if (!ComboReceiver.save(this, w, hold)) toast("Opslaan mislukt");
        comboCfg = ComboReceiver.config(this);
        keyDrawn = null;
        tick();
    }

    private void lamp(TextView t, boolean on) {
        t.setBackground(round(on ? GREEN : 0xFF262C38, 12, 0));
        t.setTextColor(on ? 0xFF0B1F12 : DIM);
    }

    // ---------- start / stop ----------

    private void toggle() {
        if (RecorderService.running) {
            startService(new Intent(this, RecorderService.class).setAction(RecorderService.STOP));
            return;
        }
        if (RecorderService.busy()) return;
        List<String> ask = new ArrayList<>();
        if ((Prefs.audio(this) || Prefs.mic(this) || Prefs.voice(this)) && !has(Manifest.permission.RECORD_AUDIO)) ask.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS)) ask.add(Manifest.permission.POST_NOTIFICATIONS);
        if (ask.isEmpty()) capture(); else requestPermissions(ask.toArray(new String[0]), REQ_START);
    }

    private boolean has(String p) { return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

    private void capture() {
        MediaProjectionManager m = getSystemService(MediaProjectionManager.class);
        // Ask for the whole view: a single-app capture would stop at the first game you leave.
        Intent i = Build.VERSION.SDK_INT >= 34 ? m.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                : m.createScreenCaptureIntent();
        try { startActivityForResult(i, REQ_CAPTURE); }
        catch (Exception e) { RecorderService.error = "Schermopname openen lukt niet: " + e.getMessage(); }
    }

    @Override public void onRequestPermissionsResult(int req, String[] p, int[] r) {
        // Refusing sound or notifications still allows clips, just without them.
        if (req == REQ_START) capture();
        if (req == REQ_READ) reload();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == REQ_CAPTURE) {
            if (res != RESULT_OK || data == null) { toast("Zonder toestemming kan er niets worden opgenomen"); return; }
            startForegroundService(new Intent(this, RecorderService.class).setAction(RecorderService.START).putExtra("code", res).putExtra("data", data));
        }
        if (req == REQ_DELETE && res == RESULT_OK) show("clips");
    }

    /** Pairing without a PC. The settings open in a window of their own, next to this one. */
    private void comboHelp() {
        LinearLayout l = box(true);
        l.setPadding(dp(24), dp(12), dp(24), 0);
        l.addView(text("Dit hoef je maar één keer te doen. Wifi moet aanstaan en je Quest moet in ontwikkelaarsmodus staan.\n\n"
                + "1. Tik op Open instellingen en zet Draadloze foutopsporing (Wireless debugging) aan.\n"
                + "2. Tik op die regel en kies Koppelen met koppelingscode (Pair device with pairing code).\n"
                + "3. Laat dat venster open en typ de 6 cijfers hieronder over.\n\n"
                + "YF Clips mag daarna zelf draadloze foutopsporing kort aanzetten om de knoppen te lezen. Zonder koppelen werken Clip nu en \"clip that\" ook.", 14, TEXT, false));
        EditText code = new EditText(this);
        code.setHint("Code van 6 cijfers");
        code.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        code.setSingleLine();
        l.addView(code, gap(lp(FULL, WRAP, 0), 0, 10));
        ScrollView sc = new ScrollView(this);
        sc.addView(l);
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Knoppencombinatie instellen").setView(sc)
                .setPositiveButton("Koppelen", null).setNeutralButton("Open instellingen", null)
                .setNegativeButton(SelfStart.ready(this) ? "Opnieuw proberen" : "Annuleren", (x, w) -> { if (SelfStart.ready(this)) SelfStart.start(this); }).create();
        d.setCanceledOnTouchOutside(false);
        d.show();
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> openDeveloperSettings());
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String c = code.getText().toString().replaceAll("\\D", "");
            if (c.length() != 6) { toast("De code heeft 6 cijfers"); return; }
            if (!SelfStart.wirelessOn(this)) { toast("Zet eerst draadloze foutopsporing aan"); return; }
            SelfStart.pairWithCode(this, c);
            d.dismiss();
        });
    }

    /**
     * By name and not by action: the Quest answers the actions with Meta's own settings, which have no pairing code.
     * The first screen only exists while developer options are on; the others are the Android settings themselves.
     */
    private void openDeveloperSettings() {
        Bundle row = new Bundle();
        row.putString(":settings:fragment_args_key", "toggle_adb_wireless");
        for (String name : new String[]{"Settings$DevelopmentSettingsDashboardActivity", "Settings", "homepage.SettingsHomepageActivity"})
            try {
                startActivity(new Intent(Intent.ACTION_MAIN).setClassName("com.android.settings", "com.android.settings." + name)
                        .putExtra(":settings:fragment_args_key", "toggle_adb_wireless").putExtra(":settings:show_fragment_args", row)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT));
                android.util.Log.i(ComboReceiver.TAG, "opened " + name);
                if (!name.contains("Development")) toast("Zoek naar Systeem > Opties voor ontwikkelaars > Draadloze foutopsporing");
                return;
            } catch (RuntimeException e) { android.util.Log.w(ComboReceiver.TAG, "settings " + name + ": " + e); }
        toast("De Android-instellingen konden niet worden geopend");
    }

    // ---------- clips ----------

    private Set<String> favs() { return Prefs.p(this).getStringSet("favs", Collections.emptySet()); }

    private View clips() {
        LinearLayout l = box(true);
        l.setPadding(dp(24), dp(22), dp(24), 0);
        LinearLayout head = box(false);
        head.addView(text("Mijn clips", 26, TEXT, true), lp(0, WRAP, 1));
        head.addView(button("Maak top-video", false, this::top));
        l.addView(head);
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        filters = box(false);
        hs.addView(filters);
        l.addView(hs, gap(lp(FULL, WRAP, 0), 0, 12));
        FrameLayout f = new FrameLayout(this);
        GridView g = new GridView(this);
        g.setNumColumns(GridView.AUTO_FIT);
        g.setColumnWidth(dp(230));
        g.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        g.setHorizontalSpacing(dp(14));
        g.setVerticalSpacing(dp(14));
        g.setPadding(0, 0, 0, dp(24));
        g.setClipToPadding(false);
        g.setSelector(android.R.color.transparent);
        g.setAdapter(adapter);
        g.setOnItemClickListener((a, v, i, id) -> play(shown.get(i)));
        f.addView(g);
        empty = text("", 16, DIM, false);
        empty.setGravity(Gravity.CENTER);
        empty.setLineSpacing(dp(4), 1);
        f.addView(empty, new FrameLayout.LayoutParams(FULL, FULL));
        l.addView(f, gap(lp(FULL, 0, 1), 0, 14));
        return l;
    }

    private void reload() {
        if (io.isShutdown()) return;
        io.execute(() -> {
            List<ClipStore.Clip> r;
            try { r = ClipStore.list(this); }
            catch (Exception e) { return; }
            ui.post(() -> { all = r; refilter(); });
        });
    }

    private void refilter() {
        if (filters == null) return;
        Set<String> games = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (ClipStore.Clip k : all) games.add(k.game());
        List<String> names = new ArrayList<>();
        names.add("Alles");
        names.add("★ Favorieten");
        names.addAll(games);
        if (!names.contains(filter)) filter = "Alles";
        filters.removeAllViews();
        for (String n : names) chip(filters, n, n.equals(filter), () -> { filter = n; refilter(); });
        Set<String> fav = favs();
        shown = new ArrayList<>();
        for (ClipStore.Clip k : all)
            if (filter.equals("Alles") || (filter.startsWith("★") ? fav.contains("" + k.id) : k.game().equals(filter))) shown.add(k);
        empty.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
        empty.setText(!all.isEmpty() ? "Geen clips in dit filter."
                : "Nog geen clips.\nZet de buffer aan, start een game en gebruik\n" + Prefs.how(this) + ".");
        adapter.notifyDataSetChanged();
    }

    private void chip(LinearLayout row, String s, boolean on, Runnable r) {
        TextView t = text(s, 14, on ? 0xFF15171C : TEXT, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), 0, dp(16), 0);
        press(t, on ? ACCENT : 0xFF262C38, 20, 0);
        t.setOnClickListener(v -> r.run());
        row.addView(t, gap(lp(WRAP, dp(40), 0), row.getChildCount() == 0 ? 0 : 8, 0));
    }

    private static final class Cell { ImageView img; TextView name, info, len; long id; }

    private final class Grid extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int i) { return shown.get(i); }
        @Override public long getItemId(int i) { return shown.get(i).id; }

        @Override public View getView(int i, View v, ViewGroup parent) {
            Cell c;
            if (v == null) {
                c = new Cell();
                LinearLayout l = box(true);
                l.setBackground(round(CARD, 14, LINE));
                l.setClipToOutline(true);
                FrameLayout f = new FrameLayout(MainActivity.this);
                c.img = new ImageView(MainActivity.this);
                c.img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                c.img.setBackgroundColor(0xFF0A0C10);
                f.addView(c.img, new FrameLayout.LayoutParams(FULL, FULL));
                c.len = text("", 12, TEXT, true);
                c.len.setBackground(round(0xCC000000, 6, 0));
                c.len.setPadding(dp(7), dp(2), dp(7), dp(2));
                FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.END | Gravity.BOTTOM);
                p.setMargins(0, 0, dp(8), dp(8));
                f.addView(c.len, p);
                l.addView(f, lp(FULL, dp(135), 0));
                LinearLayout t = box(true);
                t.setPadding(dp(12), dp(10), dp(12), dp(12));
                c.name = text("", 15, TEXT, true);
                c.name.setSingleLine();
                c.name.setEllipsize(TextUtils.TruncateAt.END);
                c.info = text("", 12, DIM, false);
                t.addView(c.name);
                t.addView(c.info, gap(lp(FULL, WRAP, 0), 0, 2));
                l.addView(t);
                l.setTag(c);
                v = l;
            } else c = (Cell) v.getTag();
            ClipStore.Clip k = shown.get(i);
            c.id = k.id;
            c.name.setText((favs().contains("" + k.id) ? "★ " : "") + k.title());
            c.info.setText(when(k) + "  ·  " + mb(k));
            c.len.setText(clock(k.ms));
            Bitmap b = thumbs.get(k.id);
            c.img.setImageBitmap(b);
            if (b == null) io.execute(() -> {
                try {
                    Bitmap x = getContentResolver().loadThumbnail(k.uri, new Size(480, 270), null);
                    ui.post(() -> { thumbs.put(k.id, x); if (c.id == k.id) c.img.setImageBitmap(x); });
                } catch (Exception ignored) { }
            });
            return v;
        }
    }

    private static String when(ClipStore.Clip k) {
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, new Locale("nl")).format(new Date(k.added * 1000));
    }

    private static String mb(ClipStore.Clip k) { return Math.max(1, k.bytes / 1_000_000) + " MB"; }

    // ---------- top video ----------

    private final List<TopVideo.Item> ranking = new ArrayList<>();
    private int topSeconds = 12;
    private boolean topFill = true, topBest = true, topBusy;

    /** Fills the ranking by itself from the game in the filter, or else the game with the most clips. */
    private void top() {
        if (topBusy) { toast("Er wordt al een top-video gemaakt"); return; }
        List<TopVideo.Item> r = TopVideo.auto(all, favs(), filter);
        if (r.size() < TopPlan.MIN) { toast("Je hebt minstens 2 clips van dezelfde game nodig"); return; }
        ranking.clear();
        ranking.addAll(r);
        String game = r.get(0).clip.game();
        topPage(game);
    }

    private void topPage(String game) {
        closePlayer();
        page = "top";
        filters = null;
        content.removeAllViews();
        ScrollView sc = new ScrollView(this);
        LinearLayout l = box(true);
        l.setPadding(dp(24), dp(16), dp(24), dp(24));
        sc.addView(l);
        LinearLayout head = box(false);
        head.addView(button("‹ Terug", false, () -> show("clips")));
        head.addView(text("Top-video van " + game, 22, TEXT, true), gap(lp(0, WRAP, 1), 14, 0));
        l.addView(head);

        LinearLayout t = section(l, "Titel", null);
        EditText title = new EditText(this);
        title.setSingleLine();
        title.setText("TOP " + ranking.size() + " " + game + " MOMENTS");
        t.addView(title, lp(FULL, WRAP, 0));

        LinearLayout r = section(l, "Volgorde", "De video telt af: nummer 1 komt als laatste. De tekst verschijnt naast het nummer. Met ‹ en › schuif je het gekozen stuk 2 seconden.");
        LinearLayout rows = box(true);
        r.addView(rows, lp(FULL, WRAP, 0));
        Runnable[] draw = new Runnable[1];
        draw[0] = () -> {
            rows.removeAllViews();
            for (int i = 0; i < ranking.size(); i++) {
                int n = i;
                TopVideo.Item it = ranking.get(i);
                LinearLayout row = box(false);
                row.addView(text((i + 1) + ".", 20, ACCENT, true), lp(dp(34), WRAP, 0));
                ImageView img = new ImageView(this);
                img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                img.setImageBitmap(thumbs.get(it.clip.id));
                img.setBackgroundColor(0xFF0A0C10);
                row.addView(img, lp(dp(96), dp(54), 0));
                EditText cap = new EditText(this);
                cap.setSingleLine();
                cap.setHint("Tekst bij dit moment");
                cap.setText(it.caption);
                cap.addTextChangedListener(new android.text.TextWatcher() {
                    @Override public void beforeTextChanged(CharSequence s, int a, int b, int d) { }
                    @Override public void onTextChanged(CharSequence s, int a, int b, int d) { it.caption = s.toString(); }
                    @Override public void afterTextChanged(android.text.Editable s) { }
                });
                row.addView(cap, gap(lp(0, WRAP, 1), 10, 0));
                TextView when = text("", 13, DIM, false);
                Runnable range = () -> {
                    long[] p = it.part(topSeconds, topBest);
                    when.setText((topBest && topSeconds > 0 && it.highlight == null ? "zoeken... " : "") + clock(p[0]) + " - " + clock(p[1]));
                };
                it.changed = range;
                range.run();
                row.addView(button("‹", false, () -> it.move(-2000, topSeconds, topBest)), gap(lp(WRAP, WRAP, 0), 8, 0));
                row.addView(when, gap(lp(WRAP, WRAP, 0), 8, 0));
                row.addView(button("›", false, () -> it.move(2000, topSeconds, topBest)), gap(lp(WRAP, WRAP, 0), 8, 0));
                row.addView(button("▲", false, () -> { if (n > 0) { Collections.swap(ranking, n, n - 1); draw[0].run(); } }), gap(lp(WRAP, WRAP, 0), 8, 0));
                row.addView(button("✕", false, () -> {
                    if (ranking.size() <= TopPlan.MIN) { toast("Een top-video heeft minstens 2 clips nodig"); return; }
                    String was = "TOP " + ranking.size() + " ";
                    ranking.remove(n);
                    String s = title.getText().toString();
                    if (s.startsWith(was)) title.setText("TOP " + ranking.size() + " " + s.substring(was.length()));
                    draw[0].run();
                }), gap(lp(WRAP, WRAP, 0), 8, 0));
                rows.addView(row, gap(lp(FULL, WRAP, 0), 0, 8));
            }
        };
        draw[0].run();
        for (TopVideo.Item it : ranking) io.execute(() -> {
            try { it.highlight = TopVideo.examine(this, it.clip); }
            catch (Exception e) { android.util.Log.w(ComboReceiver.TAG, "examine", e); it.highlight = new Highlight(null, null); }
            // Only this text: redrawing the rows would take the keyboard away from someone typing a caption.
            ui.post(() -> it.changed.run());
        });

        LinearLayout o = section(l, "Beeld", "Staand (1080 x 1920), voor YouTube Shorts en TikTok. Het beste moment is waar het hard klinkt en veel beweegt.");
        choice(o, "Stuk", new String[]{"Beste moment", "Laatste stuk"}, topBest ? 0 : 1, i -> { topBest = i == 0; for (TopVideo.Item it : ranking) it.shift = 0; draw[0].run(); });
        int[] secs = {8, 12, 20, 0};
        int at = 1;
        for (int i = 0; i < secs.length; i++) if (secs[i] == topSeconds) at = i;
        choice(o, "Per clip", new String[]{"8 s", "12 s", "20 s", "Hele clip"}, at, i -> { topSeconds = secs[i]; draw[0].run(); });
        choice(o, "Uitsnede", new String[]{"Vult het scherm", "Hele beeld"}, topFill ? 0 : 1, i -> topFill = i == 0);

        TextView go = button("Maak de video", true, () -> { });
        go.setOnClickListener(v -> {
            if (topBusy) return;
            topBusy = true;
            List<TopVideo.Item> copy = new ArrayList<>(ranking);
            String s = title.getText().toString();
            go.setText("Bezig: 0%");
            new Thread(() -> {
                String msg;
                try {
                    new TopVideo(getApplicationContext(), copy, s, game, topSeconds, topBest, topFill, p -> ui.post(() -> go.setText("Bezig: " + Math.min(99, p) + "%"))).make();
                    msg = "Top-video staat bij Mijn clips";
                } catch (Exception e) {
                    android.util.Log.e(ComboReceiver.TAG, "top video", e);
                    msg = "Top-video maken mislukt: " + e.getMessage();
                }
                String m = msg;
                ui.post(() -> {
                    topBusy = false;
                    go.setText("Maak de video");
                    Toast.makeText(getApplicationContext(), m, Toast.LENGTH_LONG).show();
                    if (page.equals("top")) show("clips"); else reload();
                });
            }, "top-video").start();
        });
        l.addView(go, gap(lp(FULL, dp(52), 0), 0, 16));
        l.addView(text("Laat YF Clips open tot de video klaar is.", 13, DIM, false), gap(lp(FULL, WRAP, 0), 0, 8));
        content.addView(sc);
    }

    // ---------- player ----------

    private void closePlayer() {
        if (player != null) player.stopPlayback();
        player = null;
        open = null;
    }

    private void play(ClipStore.Clip k) {
        closePlayer();
        page = "player";
        open = k;
        filters = null;
        content.removeAllViews();
        LinearLayout l = box(true);
        l.setPadding(dp(24), dp(16), dp(24), dp(16));
        LinearLayout top = box(false);
        top.addView(button("‹ Terug", false, () -> show("clips")));
        TextView title = text(k.title(), 18, TEXT, true);
        title.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(title, gap(lp(0, WRAP, 1), 14, 0));
        l.addView(top);

        FrameLayout stage = new FrameLayout(this);
        stage.setBackgroundColor(Color.BLACK);
        player = new VideoView(this);
        // Do not take audio focus, or watching a clip would pause a game that is still running.
        player.setAudioFocusRequest(android.media.AudioManager.AUDIOFOCUS_NONE);
        stage.addView(player, new FrameLayout.LayoutParams(FULL, FULL, Gravity.CENTER));
        l.addView(stage, gap(lp(FULL, 0, 1), 0, 12));

        int max = (int) Math.max(1000, k.ms);
        LinearLayout bar = box(false);
        TextView pp = button("Pauze", true, () -> { });
        pp.setOnClickListener(v -> {
            if (player.isPlaying()) player.pause(); else player.start();
        });
        playBtn = pp;
        bar.addView(pp, lp(dp(100), dp(48), 0));
        seek = slider(max, 0, v -> { player.seekTo(v); time.setText(clock(v) + " / " + clock(seek.getMax())); });
        bar.addView(seek, gap(lp(0, dp(48), 1), 8, 0));
        time = text("0:00 / " + clock(max), 14, DIM, false);
        bar.addView(time);
        l.addView(bar, gap(lp(FULL, WRAP, 0), 0, 8));

        LinearLayout cut = box(false);
        cut.addView(text("Van", 14, DIM, false));
        from = slider(max, 0, v -> { if (v > to.getProgress() - 1000) from.setProgress(Math.max(0, to.getProgress() - 1000)); cutText(); player.seekTo(from.getProgress()); });
        cut.addView(from, lp(0, dp(44), 1));
        cut.addView(text("Tot", 14, DIM, false));
        to = slider(max, max, v -> { if (v < from.getProgress() + 1000) to.setProgress(Math.min(max, from.getProgress() + 1000)); cutText(); player.seekTo(to.getProgress()); });
        cut.addView(to, lp(0, dp(44), 1));
        range = text("", 14, DIM, false);
        cut.addView(range);
        cut.addView(button("Knip", false, this::trim), gap(lp(WRAP, dp(44), 0), 12, 0));
        l.addView(cut);
        cutText();

        LinearLayout acts = box(false);
        TextView[] star = new TextView[1];
        star[0] = button(favs().contains("" + k.id) ? "★ Favoriet" : "☆ Favoriet", false, () -> {
            Set<String> f = new HashSet<>(favs());
            boolean add = f.add("" + k.id);
            if (!add) f.remove("" + k.id);
            Prefs.p(this).edit().putStringSet("favs", f).apply();
            star[0].setText(add ? "★ Favoriet" : "☆ Favoriet");
        });
        acts.addView(star[0]);
        acts.addView(button("Delen", false, this::share), gap(lp(WRAP, WRAP, 0), 8, 0));
        acts.addView(button("Naam wijzigen", false, this::rename), gap(lp(WRAP, WRAP, 0), 8, 0));
        acts.addView(new View(this), lp(0, 1, 1));
        TextView del = button("Verwijderen", false, this::delete);
        del.setTextColor(RED);
        acts.addView(del);
        l.addView(acts, gap(lp(FULL, WRAP, 0), 0, 8));
        content.addView(l);

        player.setOnErrorListener((m, a, b) -> { toast("Deze clip kan niet worden afgespeeld"); return true; });
        player.setVideoURI(k.uri);
        player.start();
    }

    private void cutText() { range.setText(clock(to.getProgress() - from.getProgress())); }

    private SeekBar slider(int max, int at, IntConsumer moved) {
        SeekBar s = new SeekBar(this);
        s.setMax(max);
        s.setProgress(at);
        s.setProgressTintList(ColorStateList.valueOf(ACCENT));
        s.setThumbTintList(ColorStateList.valueOf(ACCENT));
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean user) { if (user) moved.accept(v); }
            @Override public void onStartTrackingTouch(SeekBar b) { dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar b) { dragging = false; }
        });
        return s;
    }

    private void trim() {
        ClipStore.Clip k = open;
        long a = from.getProgress(), b = to.getProgress();
        toast("Bezig met knippen");
        io.execute(() -> {
            String msg;
            try { ClipStore.trim(this, k, a, b); msg = "Knip opgeslagen als nieuwe clip"; }
            catch (Exception e) { msg = "Knippen mislukt: " + e.getMessage(); }
            String m = msg;
            ui.post(() -> { toast(m); reload(); });
        });
    }

    private void share() {
        Intent i = new Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, open.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(Intent.createChooser(i, "Clip delen")); } catch (Exception e) { toast("Er is geen app om mee te delen"); }
    }

    private void rename() {
        ClipStore.Clip k = open;
        EditText e = new EditText(this);
        e.setSingleLine();
        e.setText(k.title());
        e.selectAll();
        new AlertDialog.Builder(this).setTitle("Naam wijzigen").setView(e).setNegativeButton("Annuleren", null)
                .setPositiveButton("Opslaan", (d, w) -> {
                    String n = ClipStore.clean(e.getText().toString());
                    if (n.isEmpty()) return;
                    try { ClipStore.rename(this, k, n); show("clips"); }
                    catch (Exception x) { toast("Naam wijzigen mislukt; bestaat deze naam al?"); }
                }).show();
    }

    private void delete() {
        ClipStore.Clip k = open;
        new AlertDialog.Builder(this).setTitle("Clip verwijderen?").setMessage(k.title() + "\nDit kan niet ongedaan worden gemaakt.")
                .setNegativeButton("Annuleren", null).setPositiveButton("Verwijderen", (d, w) -> {
                    try { getContentResolver().delete(k.uri, null, null); show("clips"); }
                    catch (SecurityException x) {
                        // A clip from before a reinstall belongs to nobody; Android then asks for confirmation itself.
                        try {
                            startIntentSenderForResult(MediaStore.createDeleteRequest(getContentResolver(), Collections.singletonList(k.uri))
                                    .getIntentSender(), REQ_DELETE, null, 0, 0, 0);
                        } catch (Exception y) { toast("Verwijderen mislukt"); }
                    }
                }).show();
    }

    // ---------- settings ----------

    private LinearLayout section(LinearLayout parent, String title, String sub) {
        LinearLayout c = box(true);
        c.setBackground(round(CARD, 16, LINE));
        c.setPadding(dp(18), dp(16), dp(18), dp(16));
        c.addView(text(title, 17, TEXT, true));
        if (sub != null) c.addView(text(sub, 13, DIM, false), gap(lp(FULL, WRAP, 0), 0, 2));
        parent.addView(c, gap(lp(FULL, WRAP, 0), 0, 14));
        return c;
    }

    private void choice(LinearLayout parent, String label, String[] names, int at, IntConsumer pick) {
        LinearLayout r = box(false);
        r.addView(text(label, 15, TEXT, false), lp(dp(110), WRAP, 0));
        LinearLayout row = box(false);
        int[] cur = {at};
        Runnable[] draw = new Runnable[1];
        draw[0] = () -> {
            row.removeAllViews();
            for (int i = 0; i < names.length; i++) {
                int n = i;
                chip(row, names[i], i == cur[0], () -> { cur[0] = n; pick.accept(n); draw[0].run(); });
            }
        };
        draw[0].run();
        r.addView(row);
        parent.addView(r, gap(lp(FULL, WRAP, 0), 0, 12));
    }

    private void toggleRow(LinearLayout parent, String label, String sub, boolean on, Consumer<Boolean> set) {
        LinearLayout r = box(false), t = box(true);
        t.addView(text(label, 15, TEXT, false));
        if (sub != null) t.addView(text(sub, 12, DIM, false));
        r.addView(t, lp(0, WRAP, 1));
        Switch s = new Switch(this);
        s.setChecked(on);
        s.setOnCheckedChangeListener((b, v) -> set.accept(v));
        r.addView(s);
        r.setMinimumHeight(dp(48));
        r.setOnClickListener(v -> s.toggle());
        parent.addView(r, gap(lp(FULL, WRAP, 0), 0, 6));
    }

    private View settings() {
        filters = null;
        ScrollView sc = new ScrollView(this);
        LinearLayout l = box(true);
        l.setPadding(dp(24), dp(22), dp(24), dp(24));
        sc.addView(l);
        l.addView(text("Instellingen", 26, TEXT, true));

        LinearLayout len = section(l, "Lengte van een clip", "Zoveel seconden vóór het indrukken komen in de clip.");
        TextView val = text("", 30, ACCENT, true);
        len.addView(val, gap(lp(WRAP, WRAP, 0), 0, 8));
        LinearLayout quick = box(false);
        SeekBar[] bar = new SeekBar[1];
        IntConsumer[] set = new IntConsumer[1];
        int[] presets = {15, 30, 60, 90, 120, 180, 300};
        set[0] = v -> {
            Prefs.set(this, "seconds", v);
            val.setText(v + " seconden");
            bar[0].setProgress(v - Prefs.MIN_SECONDS);
            quick.removeAllViews();
            for (int s : presets) chip(quick, s < 60 || s % 60 != 0 ? s + " s" : s / 60 + " min", s == v, () -> set[0].accept(s));
        };
        bar[0] = slider(Prefs.MAX_SECONDS - Prefs.MIN_SECONDS, 0, v -> set[0].accept(v + Prefs.MIN_SECONDS));
        len.addView(bar[0], lp(FULL, dp(48), 0));
        len.addView(quick, gap(lp(FULL, WRAP, 0), 0, 4));
        lengthNote = text("Je buffer is nu korter. Zet hem uit en weer aan voor deze lengte.", 13, ACCENT, false);
        len.addView(lengthNote, gap(lp(FULL, WRAP, 0), 0, 8));
        set[0].accept(Prefs.seconds(this));

        LinearLayout h = section(l, "Clip maken met", null);
        toggleRow(h, "Knoppencombinatie", "Uit: je controllerknoppen maken geen clips meer.", Prefs.buttons(this), b -> { Prefs.set(this, "buttons", b); tick(); });
        toggleRow(h, "Zeg \"clip that\"", "Luistert op de Quest zelf, alleen als de buffer aanstaat. Er wordt niets verstuurd. Start de buffer opnieuw na het omzetten.",
                Prefs.voice(this), b -> { Prefs.set(this, "voice", b); tick(); });

        choice(h, "Gevoeligheid", new String[]{"Streng", "Normaal", "Gevoelig"}, Prefs.voiceLevel(this), i -> Prefs.set(this, "voiceLevel", i));

        LinearLayout t = section(l, "Knoppencombinatie", "Druk op een knop van je controller en hij verschijnt hier. Kies er twee of meer.");
        comboText = text("", 22, ACCENT, true);
        t.addView(comboText, gap(lp(FULL, WRAP, 0), 0, 8));
        HorizontalScrollView ks = new HorizontalScrollView(this);
        keyRow = box(false);
        ks.addView(keyRow);
        t.addView(ks, gap(lp(FULL, WRAP, 0), 0, 8));
        test = text("", 13, DIM, false);
        t.addView(test, gap(lp(FULL, WRAP, 0), 0, 8));
        long[] holds = {0, 500, 1000, 2000};
        int at = 0;
        for (int i = 0; i < holds.length; i++) if (holds[i] == comboCfg.holdMs) at = i;
        choice(t, "Vasthouden", new String[]{"Direct", "0,5 s", "1 s", "2 s"}, at, i -> saveCombo(comboCfg.want, holds[i]));
        lampCombo = lampView("Test: wordt groen als de combinatie werkt");
        t.addView(lampCombo, gap(lp(FULL, dp(48), 0), 0, 12));
        keyDrawn = null;

        String[] fps = new String[Prefs.FPS.length];
        for (int i = 0; i < fps.length; i++) fps[i] = Prefs.FPS[i] + " fps";
        LinearLayout v = section(l, "Beeld", "Geldt vanaf de volgende keer dat je de buffer start. Lager is lichter voor je game.");
        choice(v, "Resolutie", Prefs.SIZE_NAMES, Prefs.size(this), i -> Prefs.set(this, "size", i));
        choice(v, "Beelden", fps, Prefs.fps(this), i -> Prefs.set(this, "fps", i));
        choice(v, "Kwaliteit", Prefs.MBPS_NAMES, Prefs.quality(this), i -> Prefs.set(this, "quality", i));

        LinearLayout a = section(l, "Geluid", "Geldt vanaf de volgende keer dat je de buffer start.");
        toggleRow(a, "Gamegeluid", "Sommige games staan dit niet toe; hun clips hebben dan geen gamegeluid.", Prefs.audio(this), b -> Prefs.set(this, "audio", b));
        toggleRow(a, "Microfoon", "Neemt je stem op, samen met de game.", Prefs.mic(this), b -> Prefs.set(this, "mic", b));

        LinearLayout o = section(l, "Overig", null);
        toggleRow(o, "Piepje na een clip", "Hoor je zelf, maar komt niet in de clip.", Prefs.sound(this), b -> Prefs.set(this, "sound", b));
        toggleRow(o, "Buffer starten bij openen", "De Quest vraagt daarbij elke keer om toestemming.", Prefs.auto(this), b -> Prefs.set(this, "auto", b));
        String read = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_VIDEO : Manifest.permission.READ_EXTERNAL_STORAGE;
        if (!has(read)) o.addView(button("Ook clips van een vorige installatie tonen", false,
                () -> requestPermissions(new String[]{read}, REQ_READ)), gap(lp(WRAP, WRAP, 0), 0, 10));
        o.addView(text("Clips staan op de Quest in Movies/YF Clips.", 13, DIM, false), gap(lp(FULL, WRAP, 0), 0, 10));
        return sc;
    }

    private TextView lampView(String s) {
        TextView t = text(s, 14, DIM, true);
        t.setGravity(Gravity.CENTER);
        return t;
    }
}
