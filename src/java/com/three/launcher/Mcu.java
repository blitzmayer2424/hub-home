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
                if (m == null) continue;
                pick = mc; md = m; ps = s; break;
            }
            if (pick == null) for (MediaController mc : list) {                // else the first one with a track
                MediaMetadata m = mc.getMetadata();
                if (m == null) continue;
                pick = mc; md = m; ps = mc.getPlaybackState(); break;
            }
            if (pick != null) {
                org.json.JSONObject o = new org.json.JSONObject();
                String title = md.getString(MediaMetadata.METADATA_KEY_TITLE);
                String artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST);
                o.put("title", title == null ? "" : title);
                o.put("artist", artist == null ? "" : artist);
                o.put("playing", soundOut || (ps != null && ps.getState() == android.media.session.PlaybackState.STATE_PLAYING));
                return o.toString();
            }
        } catch (Throwable t) { /* no permission or no session */ }
        return soundOut ? "{\"title\":\"\",\"artist\":\"\",\"playing\":true}" : "{}";
    }
}