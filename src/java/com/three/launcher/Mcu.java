package com.three.launcher;

import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;

import java.lang.reflect.Method;
import java.util.List;

/**
 * Best-effort bridge to the radio's MCU framework (android.zhonghong.mcuservice.*).
 * Every call is wrapped so the launcher runs normally when the API is absent or the
 * app is not installed with system privileges. Features only light up if calls resolve.
 */
public class Mcu {

    private static final String SETTINGS = "android.zhonghong.mcuservice.SettingsProxy";
    private static final String SYSTEM   = "android.zhonghong.mcuservice.SystemProxy";

    private static Class<?> cls(String n) {
        try { return Class.forName(n); } catch (Throwable t) { return null; }
    }

    private static boolean hasMethod(String clsName, String method) {
        Class<?> c = cls(clsName);
        if (c == null) return false;
        for (Method m : c.getMethods()) if (m.getName().equals(method)) return true;
        return false;
    }

    /** Invoke a static method taking a single int, trying common name variants. */
    private static boolean invokeStaticInt(String clsName, String[] names, int arg) {
        Class<?> c = cls(clsName);
        if (c == null) return false;
        for (Method m : c.getMethods()) {
            for (String nm : names) {
                if (m.getName().equals(nm)) {
                    Class<?>[] p = m.getParameterTypes();
                    try {
                        if (p.length == 1 && (p[0] == int.class || p[0] == Integer.class)) {
                            m.invoke(null, arg); return true;
                        }
                    } catch (Throwable t) { /* try next */ }
                }
            }
        }
        return false;
    }

    /** Which optional radio features exist: {"source":bool} (the Media/Radio/AUX switch). */
    public static String status() {
        boolean source = hasMethod(SYSTEM, "setMcuSource") || hasMethod(SYSTEM, "setSource");
        return "{\"source\":" + source + "}";
    }

    public static void setSource(int n) {
        if (!invokeStaticInt(SYSTEM, new String[]{"setMcuSource", "setSource"}, n)) {
            invokeStaticInt(SETTINGS, new String[]{"setMcuSource", "setSource"}, n);
        }
    }

    /** {"title","artist","playing"} of the active media session (a playing one is preferred), or {}.
     *  Headunit Revived (wireless AA) always reports its session as STOPPED with fixed text
     *  ("Android Auto" / "Connected"), even while music plays. So "playing" is also true whenever
     *  Android says music is actually coming out (AudioManager.isMusicActive). */
    public static String nowPlaying(Context ctx) {
        boolean soundOut = false;
        try { soundOut = ((android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE)).isMusicActive(); }
        catch (Throwable t) { /* keep false */ }
        try {
            MediaSessionManager msm = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            List<MediaController> list = msm.getActiveSessions(null);
            // Metadata carries the album art, so fetch it as few times as possible: check the cheap
            // playback state first, and only read metadata for the session we'd actually show.
            MediaController pick = null; MediaMetadata md = null; android.media.session.PlaybackState ps = null;
            for (MediaController mc : list) {                                   // a playing session wins
                android.media.session.PlaybackState s = mc.getPlaybackState();
                if (s == null || s.getState() != android.media.session.PlaybackState.STATE_PLAYING) continue;
                MediaMetadata m = mc.getMetadata();
                if (!hasTitle(m)) continue;
                pick = mc; md = m; ps = s; break;
            }
            // else the first one with a real title (the ATOTO apps keep empty sessions open)
            if (pick == null) for (MediaController mc : list) {
                MediaMetadata m = mc.getMetadata();
                if (!hasTitle(m)) continue;
                pick = mc; md = m; ps = mc.getPlaybackState(); break;
            }
            if (pick != null) {
                lastPick = pick;
                int st = ps == null ? 0 : ps.getState();
                // A real PLAYING/PAUSED report is trusted (instant); only a session stuck on STOPPED
                // (HUR without its "AA now playing" setting) falls back to "is sound coming out".
                boolean playing = st == android.media.session.PlaybackState.STATE_PLAYING
                    || (st != android.media.session.PlaybackState.STATE_PAUSED && soundOut);
                org.json.JSONObject o = new org.json.JSONObject();
                String title = md.getString(MediaMetadata.METADATA_KEY_TITLE);
                String artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST);
                o.put("title", title == null ? "" : title);
                o.put("artist", artist == null ? "" : artist);
                o.put("playing", playing);
                o.put("art", artId(md));
                return o.toString();
            }
        } catch (Throwable t) { /* no permission or no session */ }
        artData = null; artKey = null; lastPick = null;
        return soundOut ? "{\"title\":\"\",\"artist\":\"\",\"playing\":true}" : "{}";
    }

    // ---- Album art: the page polls nowPlaying() every few seconds, so the cover is only
    // re-encoded when it actually changes (cheap pixel fingerprint), and the page only pulls the
    // small JPEG (nowArt) when the "art" id it sees changes. "" = no cover -> page shows the note.
    private static String artKey = null, artData = null;

    private static String artId(MediaMetadata md) {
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

    private static volatile MediaController lastPick = null;

    private static boolean hasTitle(MediaMetadata m) {
        if (m == null) return false;
        String t = m.getString(MediaMetadata.METADATA_KEY_TITLE);
        return t != null && t.trim().length() > 0;
    }

    /** Sends a media key straight to the app shown in the bar. Every ATOTO app (AUX, camera, FM,
     *  media, BT) also claims media buttons, and Android hands a generic key to the most recent of
     *  them while music is paused, which made play slow or ignored. Returns false if there is no
     *  shown app, so the caller can fall back to the generic key. */
    public static boolean mediaKey(int code) {
        MediaController mc = lastPick;
        if (mc == null) return false;
        try {
            boolean a = mc.dispatchMediaButtonEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code));
            boolean b = mc.dispatchMediaButtonEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code));
            return a || b;
        } catch (Throwable t) { lastPick = null; return false; }
    }

    /** The current cover as a small JPEG data: URL, or "" when there is none. */
    public static String nowArt() { String d = artData; return d == null ? "" : d; }
}