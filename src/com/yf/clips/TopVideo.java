package com.yf.clips;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.view.Surface;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;

/** Makes a portrait "ranking" video: the clips count down to number 1, with a title and the list drawn over them. */
final class TopVideo {
    static final class Item {
        ClipStore.Clip clip;
        String caption = "";
        volatile Highlight highlight; // null until the clip has been examined
        long shift; // the user's correction, ms
        Runnable changed; // refreshes the row on screen

        void move(long ms, int seconds, boolean best) {
            long was = part(seconds, best)[0];
            shift += ms;
            if (part(seconds, best)[0] == was) shift -= ms; // already at the edge
            changed.run();
        }

        /** {from, to} in ms. */
        long[] part(int seconds, boolean best) {
            long[] p = TopPlan.part(clip.ms, seconds);
            if (seconds == 0) return p;
            long len = p[1] - p[0], from = best && highlight != null ? highlight.start(clip.ms, len) : p[0];
            from = Math.max(0, Math.min(clip.ms - len, from + shift));
            return new long[]{from, from + len};
        }
    }

    /** Clips for the ranking, from the wanted game or else the game with the most clips. Clips are newest first. */
    static List<Item> auto(List<ClipStore.Clip> all, java.util.Set<String> favs, String wanted) {
        List<String> titles = new ArrayList<>(), games = new ArrayList<>();
        List<Boolean> fav = new ArrayList<>();
        for (ClipStore.Clip k : all) titles.add(k.title());
        for (int i = 0; i < all.size(); i++) {
            // An empty name never matches a game, so replaced clips and earlier top videos drop out.
            String g = all.get(i).game();
            games.add(TopPlan.isTop(g) || TopPlan.replaced(i, titles) ? "" : g);
            fav.add(favs.contains("" + all.get(i).id));
        }
        String game = "";
        for (String g : games) if (!g.isEmpty() && (game.isEmpty() || java.util.Collections.frequency(games, g) > java.util.Collections.frequency(games, game))) game = g;
        if (!wanted.isEmpty() && games.contains(wanted)) game = wanted;
        List<Item> out = new ArrayList<>();
        if (game.isEmpty()) return out;
        for (int i : TopPlan.pick(games, fav, game)) { Item t = new Item(); t.clip = all.get(i); out.add(t); }
        return out;
    }

    /** Reads the whole sound and the size of every picture, without decoding the picture: about a second per clip. */
    static Highlight examine(Context c, ClipStore.Clip k) throws IOException {
        int n = (int) (k.ms / Highlight.STEP_MS) + 1;
        float[] motion = new float[n];
        MediaExtractor ex = open(c, k);
        try {
            int t = track(ex, "video/");
            if (t < 0) return new Highlight(null, null);
            ex.selectTrack(t);
            for (; ex.getSampleTime() >= 0; ex.advance()) {
                // Keyframes are always big, whatever happens in the picture.
                if ((ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0) continue;
                int i = (int) (ex.getSampleTime() / 1000 / Highlight.STEP_MS);
                if (i < n) motion[i] += ex.getSampleSize();
            }
        } finally { ex.release(); }
        return new Highlight(loudness(c, k, n), motion);
    }

    private static float[] loudness(Context c, ClipStore.Clip k, int n) throws IOException {
        MediaExtractor ex = open(c, k);
        MediaCodec dec = null;
        try {
            int t = track(ex, "audio/");
            if (t < 0) return null;
            ex.selectTrack(t);
            MediaFormat f = ex.getTrackFormat(t);
            int perSecond = f.getInteger(MediaFormat.KEY_SAMPLE_RATE) * f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            dec = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
            dec.configure(f, null, null, 0);
            dec.start();
            double[] sum = new double[n];
            int[] count = new int[n];
            MediaCodec.BufferInfo di = new MediaCodec.BufferInfo();
            boolean fed = false;
            while (true) {
                int i;
                if (!fed && (i = dec.dequeueInputBuffer(5000)) >= 0) {
                    int size = ex.readSampleData(dec.getInputBuffer(i), 0);
                    fed = size < 0;
                    dec.queueInputBuffer(i, 0, Math.max(0, size), fed ? 0 : ex.getSampleTime(), fed ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                    if (!fed) ex.advance();
                }
                int o = dec.dequeueOutputBuffer(di, 5000);
                if (o < 0) continue;
                if (di.size > 0) {
                    ByteBuffer b = dec.getOutputBuffer(o);
                    b.position(di.offset).limit(di.offset + di.size);
                    java.nio.ShortBuffer pcm = b.order(ByteOrder.nativeOrder()).asShortBuffer();
                    for (int j = 0; pcm.hasRemaining(); j++) {
                        double v = pcm.get() / 32768.0;
                        int at = (int) ((di.presentationTimeUs / 1000 + j * 1000L / perSecond) / Highlight.STEP_MS);
                        if (at >= 0 && at < n) { sum[at] += v * v; count[at]++; }
                    }
                }
                dec.releaseOutputBuffer(o, false);
                if ((di.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
            }
            float[] db = new float[n];
            for (int i = 0; i < n; i++) db[i] = (float) Math.max(-60, 10 * Math.log10(count[i] == 0 ? 1e-9 : sum[i] / count[i] + 1e-9));
            return db;
        } finally {
            if (dec != null) dec.release();
            ex.release();
        }
    }

    private static final int W = TopPlan.W, H = TopPlan.H;
    private static final int[] COLORS = {0xFFFFD21F, 0xFFC9D1DC, 0xFFFF8A2A, Color.WHITE, Color.WHITE};

    private final Context c;
    private final List<Item> items; // number 1 first
    private final String title, game;
    private final int seconds;
    private final boolean fill, best;
    private final IntConsumer progress;

    private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
    private EGLContext context = EGL14.EGL_NO_CONTEXT;
    private EGLSurface window = EGL14.EGL_NO_SURFACE;
    private MediaCodec encoder;
    private Surface encoderIn;
    private MediaMuxer mux;
    private MediaFormat audioFormat;
    private int videoTrack = -1, audioTrack = -1, oesProgram, bitmapProgram, oesTexture, overlayTexture;
    private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
    private final float[] texMatrix = new float[16];
    private final Object frameLock = new Object();
    private boolean frameReady;
    private long lastOut = -1;

    TopVideo(Context c, List<Item> items, String title, String game, int seconds, boolean best, boolean fill, IntConsumer progress) {
        this.c = c; this.items = items; this.title = title; this.game = game; this.seconds = seconds; this.fill = fill; this.best = best; this.progress = progress;
    }

    Uri make() throws IOException {
        String name = "Top " + items.size() + " " + ClipStore.clean(game) + " - " + new SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.ROOT).format(new Date());
        return ClipStore.write(c, name, m -> {
            mux = m;
            HandlerThread frames = new HandlerThread("top-frames");
            frames.start();
            SurfaceTexture st = null;
            Surface out = null;
            try {
                audioFormat = firstAudio();
                openEncoder();
                openGl();
                st = new SurfaceTexture(oesTexture);
                st.setOnFrameAvailableListener(x -> { synchronized (frameLock) { frameReady = true; frameLock.notifyAll(); } }, new Handler(frames.getLooper()));
                out = new Surface(st);
                long base = 0;
                for (int n = items.size() - 1; n >= 0; n--) {
                    overlay(n);
                    base += segment(items.get(n), base, st, out, items.size() - 1 - n);
                }
                encoder.signalEndOfInputStream();
                drain(true);
            } catch (InterruptedException e) {
                throw new IOException("gestopt");
            } finally {
                if (out != null) out.release();
                if (st != null) st.release();
                closeGl();
                if (encoder != null) { try { encoder.stop(); } catch (IllegalStateException ignored) { } encoder.release(); }
                if (encoderIn != null) encoderIn.release();
                frames.quitSafely();
            }
        });
    }

    // ---------- media ----------

    private static int track(MediaExtractor ex, String kind) {
        for (int i = 0; i < ex.getTrackCount(); i++) if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME).startsWith(kind)) return i;
        return -1;
    }

    private MediaExtractor open(ClipStore.Clip k) throws IOException { return open(c, k); }

    private static MediaExtractor open(Context c, ClipStore.Clip k) throws IOException {
        MediaExtractor ex = new MediaExtractor();
        try (ParcelFileDescriptor fd = c.getContentResolver().openFileDescriptor(k.uri, "r")) {
            if (fd == null) throw new IOException("Clip niet gevonden");
            ex.setDataSource(fd.getFileDescriptor());
            return ex;
        } catch (IOException e) { ex.release(); throw e; }
    }

    private MediaFormat firstAudio() throws IOException {
        for (int n = items.size() - 1; n >= 0; n--) {
            MediaExtractor ex = open(items.get(n).clip);
            try {
                int t = track(ex, "audio/");
                if (t >= 0) return ex.getTrackFormat(t);
            } finally { ex.release(); }
        }
        return null;
    }

    /** Sound is copied unchanged, which only works when it has the same form as the first; the app's own clips always do. */
    private boolean sameAudio(MediaFormat f) {
        return audioFormat != null && f.getString(MediaFormat.KEY_MIME).equals(audioFormat.getString(MediaFormat.KEY_MIME))
                && f.getInteger(MediaFormat.KEY_SAMPLE_RATE) == audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                && f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) == audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
    }

    private void openEncoder() throws IOException {
        MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, W, H);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE, 12_000_000);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        encoder.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        encoderIn = encoder.createInputSurface();
        encoder.start();
    }

    /** Returns how long this part lasts, in us. */
    private long segment(Item it, long base, SurfaceTexture st, Surface out, int done) throws IOException, InterruptedException {
        ClipStore.Clip k = it.clip;
        if (best && seconds > 0 && it.highlight == null) it.highlight = examine(c, k);
        long[] part = it.part(seconds, best);
        long from = part[0] * 1000, to = part[1] * 1000, first = -1, end = 0;
        MediaExtractor ex = open(k);
        MediaCodec dec = null;
        try {
            int t = track(ex, "video/");
            if (t < 0) throw new IOException("Geen video in " + k.title());
            ex.selectTrack(t);
            ex.seekTo(from, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            MediaFormat f = ex.getTrackFormat(t);
            int w = f.getInteger(MediaFormat.KEY_WIDTH), h = f.getInteger(MediaFormat.KEY_HEIGHT);
            dec = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
            dec.configure(f, out, null, 0);
            dec.start();
            MediaCodec.BufferInfo di = new MediaCodec.BufferInfo();
            boolean fed = false;
            while (true) {
                int i;
                if (!fed && (i = dec.dequeueInputBuffer(5000)) >= 0) {
                    int n = ex.readSampleData(dec.getInputBuffer(i), 0);
                    fed = n < 0 || ex.getSampleTime() > to;
                    dec.queueInputBuffer(i, 0, fed ? 0 : n, fed ? 0 : ex.getSampleTime(), fed ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                    if (!fed) ex.advance();
                }
                int o = dec.dequeueOutputBuffer(di, 5000);
                if (o >= 0) {
                    boolean last = (di.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    long pts = di.presentationTimeUs;
                    if (first < 0 && pts >= from && di.size > 0) first = pts;
                    long at = base + pts - first;
                    // 30 fps is enough here, so a 60 fps clip gives every other frame.
                    boolean show = first >= 0 && di.size > 0 && pts >= from && (lastOut < 0 || at - lastOut > 25_000);
                    dec.releaseOutputBuffer(o, show);
                    if (show) {
                        await(st);
                        draw(w, h);
                        EGLExt.eglPresentationTimeANDROID(display, window, at * 1000);
                        EGL14.eglSwapBuffers(display, window);
                        lastOut = at;
                        end = pts - first;
                        drain(false);
                        progress.accept((int) (100 * (done + (double) (pts - from) / Math.max(1, to - from)) / items.size()));
                    }
                    if (last) break;
                }
            }
        } finally {
            if (dec != null) { try { dec.stop(); } catch (IllegalStateException ignored) { } dec.release(); }
            ex.release();
        }
        if (first < 0) throw new IOException("Geen beeld in " + k.title());
        audio(k, base, first, first + end);
        return end + 33_333;
    }

    private void audio(ClipStore.Clip k, long base, long from, long to) throws IOException {
        // The muxer starts at the encoder's first output; with a few seconds of video behind us it must be there.
        for (int i = 0; i < 200 && videoTrack < 0; i++) drain(false);
        if (audioTrack < 0 || videoTrack < 0) return;
        MediaExtractor ex = open(k);
        try {
            int t = track(ex, "audio/");
            if (t < 0 || !sameAudio(ex.getTrackFormat(t))) return;
            ex.selectTrack(t);
            ex.seekTo(from, MediaExtractor.SEEK_TO_CLOSEST_SYNC);
            ByteBuffer b = ByteBuffer.allocateDirect(1 << 16);
            MediaCodec.BufferInfo ai = new MediaCodec.BufferInfo();
            for (int n; (n = ex.readSampleData(b, 0)) >= 0 && ex.getSampleTime() <= to; ex.advance()) {
                if (ex.getSampleTime() < from) continue;
                ai.set(0, n, base + ex.getSampleTime() - from, MediaCodec.BUFFER_FLAG_KEY_FRAME);
                mux.writeSampleData(audioTrack, b, ai);
            }
        } finally { ex.release(); }
    }

    private void drain(boolean end) {
        while (true) {
            int i = encoder.dequeueOutputBuffer(info, end ? 20_000 : 0);
            if (i == MediaCodec.INFO_TRY_AGAIN_LATER) { if (end) continue; else return; }
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                videoTrack = mux.addTrack(encoder.getOutputFormat());
                if (audioFormat != null) audioTrack = mux.addTrack(audioFormat);
                mux.start();
            }
            if (i < 0) continue;
            if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) mux.writeSampleData(videoTrack, encoder.getOutputBuffer(i), info);
            encoder.releaseOutputBuffer(i, false);
            if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
        }
    }

    // ---------- drawing ----------

    private void await(SurfaceTexture st) throws IOException, InterruptedException {
        synchronized (frameLock) {
            long until = System.nanoTime() + 3_000_000_000L;
            while (!frameReady) {
                long left = (until - System.nanoTime()) / 1_000_000;
                if (left <= 0) throw new IOException("Beeld decoderen duurt te lang");
                frameLock.wait(left);
            }
            frameReady = false;
        }
        st.updateTexImage();
        st.getTransformMatrix(texMatrix);
    }

    private void draw(int w, int h) {
        GLES20.glViewport(0, 0, W, H);
        GLES20.glClearColor(0, 0, 0, 1);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        GLES20.glDisable(GLES20.GL_BLEND);
        // When the whole picture must fit, a dark zoomed copy fills the empty space above and below.
        if (!fill) quad(oesProgram, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexture, TopPlan.scale(w, h, true), texMatrix, .25f);
        quad(oesProgram, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexture, TopPlan.scale(w, h, fill), texMatrix, 1);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        // Bitmaps start at the top, GL at the bottom.
        quad(bitmapProgram, GLES20.GL_TEXTURE_2D, overlayTexture, new float[]{1, 1}, new float[]{1, 0, 0, 0, 0, -1, 0, 0, 0, 0, 1, 0, 0, 1, 0, 1}, 1);
    }

    private static final FloatBuffer CORNERS = (FloatBuffer) ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer()
            .put(new float[]{-1, -1, 1, -1, -1, 1, 1, 1}).position(0);

    private void quad(int program, int target, int texture, float[] scale, float[] matrix, float light) {
        GLES20.glUseProgram(program);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(target, texture);
        int p = GLES20.glGetAttribLocation(program, "p");
        GLES20.glEnableVertexAttribArray(p);
        GLES20.glVertexAttribPointer(p, 2, GLES20.GL_FLOAT, false, 0, CORNERS);
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "s"), scale[0], scale[1]);
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "m"), 1, false, matrix, 0);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "l"), light);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
    }

    private void openGl() throws IOException {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] v = new int[2];
        EGL14.eglInitialize(display, v, 0, v, 1);
        EGLConfig[] cfg = new EGLConfig[1];
        int[] n = new int[1];
        EGL14.eglChooseConfig(display, new int[]{EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGLExt.EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE}, 0, cfg, 0, 1, n, 0);
        if (n[0] == 0) throw new IOException("Geen geschikte grafische modus");
        context = EGL14.eglCreateContext(display, cfg[0], EGL14.EGL_NO_CONTEXT, new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        window = EGL14.eglCreateWindowSurface(display, cfg[0], encoderIn, new int[]{EGL14.EGL_NONE}, 0);
        if (!EGL14.eglMakeCurrent(display, window, window, context)) throw new IOException("Grafisch deel starten mislukt");
        String vs = "attribute vec2 p; uniform vec2 s; uniform mat4 m; varying vec2 t;"
                + "void main(){ gl_Position = vec4(p * s, 0., 1.); t = (m * vec4(p * .5 + .5, 0., 1.)).xy; }";
        String fs = "precision mediump float; varying vec2 t; uniform float l; uniform %s x; void main(){ vec4 c = texture2D(x, t); gl_FragColor = vec4(c.rgb * l, c.a); }";
        oesProgram = program(vs, "#extension GL_OES_EGL_image_external : require\n" + String.format(fs, "samplerExternalOES"));
        bitmapProgram = program(vs, String.format(fs, "sampler2D"));
        int[] t = new int[2];
        GLES20.glGenTextures(2, t, 0);
        oesTexture = t[0];
        overlayTexture = t[1];
        for (int i = 0; i < 2; i++) {
            int target = i == 0 ? GLES11Ext.GL_TEXTURE_EXTERNAL_OES : GLES20.GL_TEXTURE_2D;
            GLES20.glBindTexture(target, t[i]);
            GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        }
    }

    private static int program(String vs, String fs) throws IOException {
        int p = GLES20.glCreateProgram();
        for (int i = 0; i < 2; i++) {
            int s = GLES20.glCreateShader(i == 0 ? GLES20.GL_VERTEX_SHADER : GLES20.GL_FRAGMENT_SHADER);
            GLES20.glShaderSource(s, i == 0 ? vs : fs);
            GLES20.glCompileShader(s);
            GLES20.glAttachShader(p, s);
        }
        GLES20.glLinkProgram(p);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new IOException("Shader: " + GLES20.glGetProgramInfoLog(p));
        return p;
    }

    private void closeGl() {
        if (display == EGL14.EGL_NO_DISPLAY) return;
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
        if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window);
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context);
        // Not eglTerminate: the display is shared with the app's own window.
        EGL14.eglReleaseThread();
    }

    /** Title and list; the captions of clips that have been on stay visible, like in the videos on YouTube. */
    private void overlay(int current) {
        Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas g = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(Typeface.create("sans-serif-black", Typeface.NORMAL));
        p.setStrokeJoin(Paint.Join.ROUND);
        title(g, p);
        int step = Math.min(190, 950 / items.size());
        for (int i = 0; i < items.size(); i++) {
            float y = 560 + i * step;
            p.setTextSize(i == current ? 92 : 72);
            outlined(g, p, (i + 1) + ".", 44, y, COLORS[i]);
            String s = items.get(i).caption.trim();
            if (i < current || s.isEmpty()) continue;
            p.setTextSize(54);
            fit(p, s, W - 170 - 50);
            outlined(g, p, s, 170, y - 6, Color.WHITE);
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTexture);
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0);
        b.recycle();
    }

    private void title(Canvas g, Paint p) {
        String s = title.trim().toUpperCase(Locale.ROOT), name = game.toUpperCase(Locale.ROOT);
        int at = s.indexOf(name);
        // White before the game's name, the name red, the rest yellow.
        List<String> parts = new ArrayList<>();
        if (at < 0 || name.isEmpty()) { parts.add(s); parts.add(""); parts.add(""); }
        else { parts.add(s.substring(0, at)); parts.add(name); parts.add(s.substring(at + name.length())); }
        p.setTextSize(84);
        fit(p, s, W - 80);
        float x = (W - p.measureText(s)) / 2;
        int[] col = {Color.WHITE, 0xFFFF2D2D, 0xFFFFE02E};
        for (int i = 0; i < 3; i++) { outlined(g, p, parts.get(i), x, 230, col[i]); x += p.measureText(parts.get(i)); }
    }

    private static void fit(Paint p, String s, float width) {
        float w = p.measureText(s);
        if (w > width) p.setTextSize(p.getTextSize() * width / w);
    }

    private static void outlined(Canvas g, Paint p, String s, float x, float y, int color) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(p.getTextSize() / 5);
        p.setColor(Color.BLACK);
        g.drawText(s, x, y, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        g.drawText(s, x, y, p);
    }
}
