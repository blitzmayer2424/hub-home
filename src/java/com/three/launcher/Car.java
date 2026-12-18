package com.three.launcher;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.os.SystemClock;
import android.provider.Settings;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.Calendar;

/**
 * Car tab features. All settings live in the "cfg" prefs (strings, written by the page via setPref):
 *   carVol "1"/"0", carVolPct  startup volume (% of the radio's max), applied every ignition-on
 *   nightOn "1"/"0", dayAt / nightAt (minutes after midnight), nightPct, dayBri (0-255, from the slider)
 *   wakeT  (ms) when the radio last woke - for the drive timer
 * Every feature defaults to ON for a fresh install.
 */
final class Car {
    static final String ACTION_BRIGHT = "com.three.launcher.BRIGHT";

    /** Lets the open home screen refresh its slider when the clock-based brightness changes. */
    interface Listener { void onBrightness(int v); }
    static volatile Listener listener;

    private Car() {}

    static SharedPreferences cfg(Context c) { return c.getSharedPreferences("cfg", Context.MODE_PRIVATE); }
    private static int num(SharedPreferences p, String k, int def) {
        try { return Integer.parseInt(p.getString(k, "")); } catch (Exception e) { return def; }
    }
    private static boolean on(SharedPreferences p, String k) { return !"0".equals(p.getString(k, "1")); }

    /** Ignition on / boot. */
    static void onWake(Context c) {
        SharedPreferences p = cfg(c);
        p.edit().putString("wakeT", String.valueOf(System.currentTimeMillis())).apply();
        if (on(p, "carVol")) {
            try {
                AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
                int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                int pct = Math.max(0, Math.min(100, num(p, "carVolPct", 25)));
                am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(max * pct / 100f), 0);
            } catch (Exception ignored) {}
        }
        applyBrightness(c);
    }

    static long wakeTime(Context c) {
        try { return Long.parseLong(cfg(c).getString("wakeT", "")); }
        catch (Exception e) { return System.currentTimeMillis() - SystemClock.elapsedRealtime(); }   // never woke yet: since boot
    }

    static int volumeMax(Context c) {
        try { return ((AudioManager) c.getSystemService(Context.AUDIO_SERVICE)).getStreamMaxVolume(AudioManager.STREAM_MUSIC); }
        catch (Exception e) { return 0; }
    }

    // ---------------- night dimming ----------------
    static boolean isNight(SharedPreferences p) {
        int day = num(p, "dayAt", 7 * 60), night = num(p, "nightAt", 20 * 60);
        Calendar k = Calendar.getInstance();
        int now = k.get(Calendar.HOUR_OF_DAY) * 60 + k.get(Calendar.MINUTE);
        if (day == night) return false;
        return day < night ? (now < day || now >= night) : (now >= night && now < day);
    }

    static int systemBrightness(Context c) {
        try { return Settings.System.getInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS); }
        catch (Exception e) { return 180; }
    }

    /** The slider moved: remember it as the day level, or as the night level while it's night. */
    static void rememberSlider(Context c, int v) {
        SharedPreferences p = cfg(c);
        if (on(p, "nightOn") && isNight(p)) p.edit().putString("nightPct", String.valueOf(Math.round(v * 100f / 255))).apply();
        else p.edit().putString("dayBri", String.valueOf(v)).apply();
    }

    /** Sets the brightness for the current time of day and schedules the next day/night switch. */
    static void applyBrightness(Context c) {
        SharedPreferences p = cfg(c);
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        Intent i = new Intent(c, CarReceiver.class).setAction(ACTION_BRIGHT);
        PendingIntent pi = PendingIntent.getBroadcast(c, 1, i, PendingIntent.FLAG_UPDATE_CURRENT);
        if (!p.contains("dayBri")) p.edit().putString("dayBri", String.valueOf(systemBrightness(c))).apply();
        if (!on(p, "nightOn")) { try { am.cancel(pi); } catch (Exception ignored) {} return; }
        int v = isNight(p) ? Math.round(Math.max(2, Math.min(100, num(p, "nightPct", 30))) * 255 / 100f)
                           : Math.max(5, Math.min(255, num(p, "dayBri", 180)));
        set(c, v);
        // next switch
        int day = num(p, "dayAt", 7 * 60), night = num(p, "nightAt", 20 * 60);
        long next = Math.min(nextAt(day), nextAt(night));
        try { am.setExact(AlarmManager.RTC, next, pi); } catch (Exception ignored) {}
    }

    /** Night dimming was switched off: go back to the day level. */
    static void restoreDay(Context c) {
        SharedPreferences p = cfg(c);
        set(c, Math.max(5, Math.min(255, num(p, "dayBri", systemBrightness(c)))));
        applyBrightness(c);   // cancels the alarm
    }

    private static long nextAt(int minutes) {
        Calendar k = Calendar.getInstance();
        k.set(Calendar.HOUR_OF_DAY, minutes / 60); k.set(Calendar.MINUTE, minutes % 60);
        k.set(Calendar.SECOND, 5); k.set(Calendar.MILLISECOND, 0);
        if (k.getTimeInMillis() <= System.currentTimeMillis()) k.add(Calendar.DAY_OF_MONTH, 1);
        return k.getTimeInMillis();
    }

    private static void set(Context c, final int v) {
        try {
            Settings.System.putInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            Settings.System.putInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, v);
        } catch (Exception ignored) {}
        // Night-dimming fix (12-18): ATOTO's brightness code uses Android's stronger "temporary override", which beats
        // the plain setting above, and the screen can wake up at a level Android doesn't know about. So we also set
        // that override ourselves, one step off first and then the real value, which forces a real hardware write.
        pushOverride(v < 255 ? v + 1 : v - 1);
        BRI.postDelayed(new Runnable() { public void run() { pushOverride(v); } }, 350);
        Listener l = listener; if (l != null) l.onBrightness(v);
    }

    private static final android.os.Handler BRI = new android.os.Handler(android.os.Looper.getMainLooper());

    /** Android's temporary brightness override (hidden API, needs DEVICE_POWER: Hub Home is platform-signed). */
    static void pushOverride(int v) {
        try {
            Object b = Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "power");
            Object pm = Class.forName("android.os.IPowerManager$Stub").getMethod("asInterface", android.os.IBinder.class).invoke(null, b);
            pm.getClass().getMethod("setTemporaryScreenBrightnessSettingOverride", int.class).invoke(pm, v);
        } catch (Throwable ignored) {}
    }

    // ---------------- Dev tab ----------------
    /** Highest plausible chip temperature in degrees C, or -1 if the radio doesn't expose one. */
    static int chipTemp() {
        int best = -1;
        for (int z = 0; z < 12; z++) {
            File f = new File("/sys/class/thermal/thermal_zone" + z + "/temp");
            if (!f.canRead()) continue;
            try {
                BufferedReader r = new BufferedReader(new FileReader(f));
                String s = r.readLine(); r.close();
                if (s == null) continue;
                long t = Long.parseLong(s.trim());
                if (t > 1000) t /= 1000;                      // millidegrees
                if (t > 0 && t < 150 && t > best) best = (int) t;
            } catch (Exception ignored) {}
        }
        return best;
    }
}
