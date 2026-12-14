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
    private static final String STATE    = "android.zhonghong.mcuservice.StateHelper";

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

    public static String status() {
        boolean light  = hasMethod(SETTINGS, "setLightColor");
        boolean source = hasMethod(SYSTEM, "setMcuSource") || hasMethod(SYSTEM, "setSource");
        boolean acc    = hasMethod(SYSTEM, "isAccOn");
        boolean rev    = cls(STATE) != null;
        return "{\"light\":" + light + ",\"source\":" + source + ",\"acc\":" + acc + ",\"reverse\":" + rev + "}";
    }

    public static void setLightColor(int c) {
        invokeStaticInt(SETTINGS, new String[]{"setLightColor"}, c);
    }

    public static void setSource(int n) {
        if (!invokeStaticInt(SYSTEM, new String[]{"setMcuSource", "setSource"}, n)) {
            invokeStaticInt(SETTINGS, new String[]{"setMcuSource", "setSource"}, n);
        }
    }

    /** {"title","artist","playing"} of the active media session (a playing one is preferred), or {}. */
    public static String nowPlaying(Context ctx) {
        try {
            MediaSessionManager msm = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            List<MediaController> list = msm.getActiveSessions(null);
            MediaController pick = null;
            for (MediaController mc : list) {
                if (mc.getMetadata() == null) continue;
                android.media.session.PlaybackState ps = mc.getPlaybackState();
                boolean playing = ps != null && ps.getState() == android.media.session.PlaybackState.STATE_PLAYING;
                if (pick == null || playing) pick = mc;
                if (playing) break;
            }
            if (pick != null) {
                MediaMetadata md = pick.getMetadata();
                android.media.session.PlaybackState ps = pick.getPlaybackState();
                org.json.JSONObject o = new org.json.JSONObject();
                String title = md.getString(MediaMetadata.METADATA_KEY_TITLE);
                String artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST);
                o.put("title", title == null ? "" : title);
                o.put("artist", artist == null ? "" : artist);
                o.put("playing", ps != null && ps.getState() == android.media.session.PlaybackState.STATE_PLAYING);
                return o.toString();
            }
        } catch (Throwable t) { /* no permission or no session */ }
        return "{}";
    }
}