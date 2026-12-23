package com.yf.clips;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Clips are normal MP4 files in Movies/YF Clips, so the PC sees them too. */
final class ClipStore {
    static final String DIR = Environment.DIRECTORY_MOVIES + "/YF Clips";
    private static final Uri BASE = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);

    static final class Clip {
        Uri uri; long id, ms, bytes, added; String name;
        String title() { return name.endsWith(".mp4") ? name.substring(0, name.length() - 4) : name; }
        String game() { int i = name.indexOf(" - "); return i > 0 ? name.substring(0, i) : "Overig"; }
    }

    interface Body { void write(MediaMuxer m) throws IOException; }

    static String clean(String s) {
        String r = s.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "").replaceAll("^\\.+", "").trim();
        return r.length() > 100 ? r.substring(0, 100).trim() : r;
    }

    static Uri write(Context c, String name, Body body) throws IOException {
        ContentResolver cr = c.getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.Video.Media.DISPLAY_NAME, name + ".mp4");
        v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        v.put(MediaStore.Video.Media.RELATIVE_PATH, DIR);
        v.put(MediaStore.Video.Media.IS_PENDING, 1);
        Uri uri = cr.insert(BASE, v);
        if (uri == null) throw new IOException("Kan geen bestand maken");
        boolean ok = false;
        try {
            try (ParcelFileDescriptor fd = cr.openFileDescriptor(uri, "rw")) {
                if (fd == null) throw new IOException("Kan bestand niet openen");
                MediaMuxer m = new MediaMuxer(fd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                try { body.write(m); m.stop(); } finally { m.release(); }
            }
            v.clear();
            v.put(MediaStore.Video.Media.IS_PENDING, 0);
            cr.update(uri, v, null, null);
            ok = true;
            return uri;
        } catch (IllegalStateException e) {
            throw new IOException("Video schrijven mislukt", e);
        } finally {
            if (!ok) cr.delete(uri, null, null);
        }
    }

    static Uri save(Context c, SampleRing ring, List<SampleRing.Sample> list, MediaFormat vf, MediaFormat af, String game)
            throws IOException {
        long base = Long.MAX_VALUE;
        int max = 0;
        boolean hasAudio = false;
        for (SampleRing.Sample s : list) {
            if (s.track == SampleRing.VIDEO) base = Math.min(base, s.pts); else hasAudio = true;
            max = Math.max(max, s.size);
        }
        final long start = base;
        final int maxSize = max;
        final boolean audio = hasAudio && af != null;
        String when = new SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.ROOT).format(new Date());
        String g = game == null ? "" : clean(game).replace(" - ", " ");
        return write(c, (g.isEmpty() ? "Quest" : g) + " - " + when, m -> {
            int vt = m.addTrack(vf), at = audio ? m.addTrack(af) : -1;
            m.start();
            ByteBuffer b = ByteBuffer.allocateDirect(maxSize);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            for (SampleRing.Sample s : list) {
                if (s.track == SampleRing.AUDIO && !audio) continue;
                if (!ring.read(s, b)) throw new IOException("Opslag te traag voor de buffer");
                info.set(0, s.size, s.pts - start, s.key ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                m.writeSampleData(s.track == SampleRing.VIDEO ? vt : at, b, info);
            }
        });
    }

    /** Lossless cut; the start snaps back to the previous keyframe (at most about a second). */
    static Uri trim(Context c, Clip clip, long fromMs, long toMs) throws IOException {
        MediaExtractor ex = new MediaExtractor();
        try (ParcelFileDescriptor fd = c.getContentResolver().openFileDescriptor(clip.uri, "r")) {
            if (fd == null) throw new IOException("Clip niet gevonden");
            ex.setDataSource(fd.getFileDescriptor());
            return write(c, clip.title() + " knip " + new SimpleDateFormat("HHmmss", Locale.ROOT).format(new Date()), m -> {
                int[] map = new int[ex.getTrackCount()];
                int video = -1, max = 1 << 20;
                for (int i = 0; i < map.length; i++) {
                    MediaFormat f = ex.getTrackFormat(i);
                    map[i] = m.addTrack(f);
                    ex.selectTrack(i);
                    if (f.getString(MediaFormat.KEY_MIME).startsWith("video/")) video = i;
                    if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) max = Math.max(max, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE));
                }
                if (video < 0) throw new IOException("Geen video in dit bestand");
                m.start();
                ByteBuffer b = ByteBuffer.allocateDirect(max);
                MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                // Find the keyframe first: audio may come before it in the file.
                ex.seekTo(fromMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                while (ex.getSampleTrackIndex() >= 0 && ex.getSampleTrackIndex() != video) ex.advance();
                long base = ex.getSampleTime();
                if (base < 0) throw new IOException("Geen video in dit stuk");
                ex.seekTo(fromMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                for (int t; (t = ex.getSampleTrackIndex()) >= 0; ex.advance()) {
                    long pts = ex.getSampleTime();
                    if (pts < base) continue;
                    if (pts > toMs * 1000) { if (t == video) break; else continue; }
                    int n = ex.readSampleData(b, 0);
                    if (n < 0) break;
                    boolean key = (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0;
                    info.set(0, n, pts - base, key ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                    m.writeSampleData(map[t], b, info);
                }
            });
        } finally {
            ex.release();
        }
    }

    static List<Clip> list(Context c) {
        List<Clip> out = new ArrayList<>();
        String[] cols = {MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.SIZE, MediaStore.Video.Media.DATE_ADDED};
        try (Cursor q = c.getContentResolver().query(BASE, cols, MediaStore.Video.Media.RELATIVE_PATH + "=?",
                new String[]{DIR + "/"}, MediaStore.Video.Media.DATE_ADDED + " DESC, " + MediaStore.Video.Media._ID + " DESC")) {
            while (q != null && q.moveToNext()) {
                Clip k = new Clip();
                k.id = q.getLong(0); k.name = q.getString(1); k.ms = q.getLong(2); k.bytes = q.getLong(3); k.added = q.getLong(4);
                k.uri = ContentUris.withAppendedId(BASE, k.id);
                if (k.name != null) out.add(k);
            }
        }
        return out;
    }

    static void rename(Context c, Clip k, String title) {
        ContentValues v = new ContentValues();
        v.put(MediaStore.Video.Media.DISPLAY_NAME, title + ".mp4");
        c.getContentResolver().update(k.uri, v, null, null);
    }
}
