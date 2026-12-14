package com.three.launcher;

import android.content.Context;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;

/**
 * Now playing for the bottom bar: which media app is shown, its track, cover and play state, and
 * media keys aimed straight at it.
 *
 * Push, not poll: watch() asks Android to report session, track and play-state changes. Each
 * session's metadata (which carries the full-size cover) is copied only when it changes, the
 * result is cached, and the page is pinged only when what it shows actually changed. If watching
 * cannot start, nowPlaying() falls back to reading the sessions on every call (the old way).
 *
 * Notes from the A6:
 *  - Every ATOTO app (AUX, camera, FM, media, BT) keeps an empty session open, so only sessions
 *    with a real title are shown.
 *  - Headunit Revived reports a real PLAYING/PAUSED only with its "AA now playing on media
 *    session" setting on; otherwise it says STOPPED, so "playing" then falls back to whether
 *    Android is outputting music (AudioManager.isMusicActive).
 */
public class Media {

    public interface Listener { void changed(); }

    private static final class S {                    // one watched session
        final MediaController mc; MediaMetadata md; PlaybackState ps; MediaController.Callback cb;
        S(MediaController mc) { this.mc = mc; }
    }

    private static AudioManager audio;
    private static MediaSessionManager msm;
    private static MediaSessionManager.OnActiveSessionsChangedListener sessionsListener;
    private static Listener listener;
    private static Handler handler;
    private static final List<S> watched = new ArrayList<S>();
    private static boolean watching = false;

    private static S pick = null;
    private static String json = "{}";
    private static String artKey = null, artData = null;
    private static MediaMetadata artMd = null;        // the metadata artKey/artData were made from

    /** Start push updates (call on the main thread). Safe to call again. */
    public static synchronized void watch(Context ctx, Listener l) {
        listener = l;
        if (watching) return;
        try {
            audio = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            msm = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            handler = new Handler(Looper.getMainLooper());
            sessionsListener = new MediaSessionManager.OnActiveSessionsChangedListener() {
                public void onActiveSessionsChanged(List<MediaController> list) { rebind(list); }
            };
            msm.addOnActiveSessionsChangedListener(sessionsListener, null, handler);
            watching = true;
            rebind(msm.getActiveSessions(null));
        } catch (Throwable t) { watching = false; }
    }

    public static synchronized void unwatch() {
        try { if (msm != null && sessionsListener != null) msm.removeOnActiveSessionsChangedListener(sessionsListener); }
        catch (Throwable t) { }
        for (S s : watched) try { s.mc.unregisterCallback(s.cb); } catch (Throwable t) { }
        watched.clear(); watching = false; listener = null; pick = null;
    }

    private static synchronized void rebind(List<MediaController> list) {
        for (S s : watched) try { s.mc.unregisterCallback(s.cb); } catch (Throwable t) { }
        watched.clear();
        if (list != null) for (MediaController mc : list) {
            final S s = new S(mc);
            try { s.md = mc.getMetadata(); s.ps = mc.getPlaybackState(); } catch (Throwable t) { }
            s.cb = new MediaController.Callback() {
                public void onMetadataChanged(MediaMetadata m) { synchronized (Media.class) { s.md = m; } update(); }
                public void onPlaybackStateChanged(PlaybackState p) { synchronized (Media.class) { s.ps = p; } update(); }
                public void onSessionDestroyed() { update(); }
            };
            try { mc.registerCallback(s.cb, handler); } catch (Throwable t) { }
            watched.add(s);
        }
        update();
    }

    /** Recompute from the cached sessions; ping the page only if what it shows changed. */
    private static void update() {
        Listener l = null;
        synchronized (Media.class) {
            String before = json;
            compute(watched);
            if (!json.equals(before)) l = listener;
        }
        if (l != null) try { l.changed(); } catch (Throwable t) { }
    }

    /** {"title","artist","playing","art","push"} of the shown session, or {} / playing-only. */
    public static synchronized String nowPlaying(Context ctx) {
        if (watching) { compute(watched); return json; }       // cached: no metadata copies
        try {                                                  // fallback: read the sessions now
            if (audio == null) audio = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            MediaSessionManager m = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            List<S> now = new ArrayList<S>();
            for (MediaController mc : m.getActiveSessions(null)) {
                S s = new S(mc); s.ps = mc.getPlaybackState(); s.md = mc.getMetadata(); now.add(s);
            }
            compute(now);
        } catch (Throwable t) { compute(new ArrayList<S>()); }
        return json;
    }

    private static void compute(List<S> list) {
        boolean soundOut = false;
        try { soundOut = audio != null && audio.isMusicActive(); } catch (Throwable t) { }
        S p = null;
        for (S s : list) if (isPlaying(s.ps) && hasTitle(s.md)) { p = s; break; }   // a playing one wins
        if (p == null) for (S s : list) if (hasTitle(s.md)) { p = s; break; }      // else first with a title
        pick = p;
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            if (p != null) {
                int st = p.ps == null ? 0 : p.ps.getState();
                boolean playing = st == PlaybackState.STATE_PLAYING
                    || (st != PlaybackState.STATE_PAUSED && soundOut);
                String title = p.md.getString(MediaMetadata.METADATA_KEY_TITLE);
                String artist = p.md.getString(MediaMetadata.METADATA_KEY_ARTIST);
                o.put("title", title == null ? "" : title);
                o.put("artist", artist == null ? "" : artist);
                o.put("playing", playing);
                o.put("art", artId(p.md));
            } else {
                artMd = null; artKey = null; artData = null;
                if (soundOut) { o.put("title", ""); o.put("artist", ""); o.put("playing", true); }
            }
            if (watching) o.put("push", true);
            json = o.toString();
        } catch (Throwable t) { json = "{}"; }
    }

    private static boolean isPlaying(PlaybackState ps) { return ps != null && ps.getState() == PlaybackState.STATE_PLAYING; }

    private static boolean hasTitle(MediaMetadata m) {
        if (m == null) return false;
        String t = m.getString(MediaMetadata.METADATA_KEY_TITLE);
        return t != null && t.trim().length() > 0;
    }

    // ---- Album art: made once per new metadata (a cheap pixel fingerprint skips re-encoding the
    // same cover), as a 96 px JPEG data: URL the page pulls with nowArt() only when "art" changes.
    // "" = no cover -> the page shows the music note.
    private static String artId(MediaMetadata md) {
        if (md == artMd) return artKey == null ? "" : artKey;
        artMd = md;
        try {
            android.graphics.Bitmap b = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (b == null) b = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
            if (b == null) b = md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
            if (b == null || b.getWidth() < 2 || b.getHeight() < 2) { artKey = null; artData = null; return ""; }
            int w = b.getWidth(), h = b.getHeight(), f = w * 31 + h;
            for (int y = 0; y < 4; y++) for (int x = 0; x < 4; x++)
                f = f * 31 + b.getPixel((2 * x + 1) * w / 8, (2 * y + 1) * h / 8);
            String key = Integer.toHexString(f);
            if (!key.equals(artKey)) {
                android.graphics.Bitmap s = android.graphics.Bitmap.createScaledBitmap(b, 96, 96, true);
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                s.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out);
                if (s != b) s.recycle();
                artData = "data:image/jpeg;base64," + android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP);
                artKey = key;
            }
            return artKey;
        } catch (Throwable t) { artKey = null; artData = null; return ""; }
    }

    /** The current cover as a small JPEG data: URL, or "" when there is none. */
    public static synchronized String nowArt() { return artData == null ? "" : artData; }

    /** Sends a media key straight to the shown app. A generic key would go to the most recent of
     *  the ATOTO apps' sessions while music is paused, which made play slow or ignored. Returns
     *  false when no app is shown, so the caller can fall back to the generic key. */
    public static boolean mediaKey(int code) {
        S p; synchronized (Media.class) { p = pick; }
        if (p == null) return false;
        try {
            boolean a = p.mc.dispatchMediaButtonEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code));
            boolean b = p.mc.dispatchMediaButtonEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code));
            return a || b;
        } catch (Throwable t) { return false; }
    }
}
