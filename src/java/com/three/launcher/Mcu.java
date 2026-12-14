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

    public static String nowPlaying(Context ctx) {
        try {
            MediaSessionManager msm = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            List<MediaController> list = msm.getActiveSessions(null);
            for (MediaController mc : list) {
                MediaMetadata md = mc.getMetadata();
                if (md != null) {
                    String title = md.getString(MediaMetadata.METADATA_KEY_TITLE);
                    String artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST);
                    if (title == null) title = "";
                    if (artist == null) artist = "";
                    title = title.replace("\"", "'");
                    artist = artist.replace("\"", "'");
                    return "{\"title\":\"" + title + "\",\"artist\":\"" + artist + "\"}";
                }
            }
        } catch (Throwable t) { /* no permission or no session */ }
        return "{}";
    }
}
