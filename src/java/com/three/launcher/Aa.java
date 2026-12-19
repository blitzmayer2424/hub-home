package com.three.launcher;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.util.List;

/**
 * Android Auto goodbye at ignition off (HUR = Headunit Revived 4.1.0).
 *
 * ATOTO sends "zhonghong.accoff" about 16 s before Android sleeps and its framework kills HUR (radio log 12-18).
 * If the Car tab switch "AA goodbye at ignition off" is on (pref "aaBye", OFF by default) and HUR is running,
 * Hub sends HUR's own exported automation command ACTION_DISCONNECT: HUR sends the AA ByeBye, closes the
 * session and won't redial (HUR AutomationReceiver -> AapService ACTION_DISCONNECT -> commManager.disconnect()).
 * At ignition on, only if that same HUR process is still alive (ignition came back before the kill), Hub sends
 * ACTION_START_WIRELESS_SCAN to undo the goodbye. A fresh or restarted HUR process is never touched.
 * Decisions live in AaPolicy (laptop-tested); this class only reads state and carries them out.
 *
 * Receiver work stays small: one process-list query, one async broadcast, one async prefs write. No waits.
 */
final class Aa {
    private Aa() {}

    static final String HUR = "com.andrerinas.headunitrevived";
    static final String HUR_RX = "com.andrerinas.openheadunit.automation.AutomationReceiver";
    static final String ACT_DISCONNECT = "com.andrerinas.openheadunit.ACTION_DISCONNECT";
    static final String ACT_SCAN = "com.andrerinas.openheadunit.ACTION_START_WIRELESS_SCAN";
    static final String PREF_ON = "aaBye";                 // Car tab switch, "1" = on; anything else (default) = off

    private static SharedPreferences state(Context c) { return c.getSharedPreferences("aa", Context.MODE_PRIVATE); }

    static boolean enabled(Context c) { return "1".equals(Car.cfg(c).getString(PREF_ON, "0")); }

    /** pid of HUR's main process, 0 if it isn't running. */
    static int hurPid(Context c) {
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            List<ActivityManager.RunningAppProcessInfo> ps = am.getRunningAppProcesses();
            if (ps != null) for (ActivityManager.RunningAppProcessInfo pi : ps) if (HUR.equals(pi.processName)) return pi.pid;
        } catch (Exception ignored) {}
        return 0;
    }

    private static void tellHur(Context c, String action) {
        Intent i = new Intent(action).setComponent(new ComponentName(HUR, HUR_RX));
        i.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
        c.sendBroadcast(i);                                   // async; HUR answers on its own
    }

    private static void run(Context c, SharedPreferences s, int parked, AaPolicy.Step st, boolean off) {
        if (st.action == AaPolicy.DISCONNECT) tellHur(c, ACT_DISCONNECT);
        else if (st.action == AaPolicy.SCAN) tellHur(c, ACT_SCAN);
        if (st.keepPid != parked) {
            SharedPreferences.Editor e = s.edit();
            if (st.keepPid > 0) e.putInt("parkedPid", st.keepPid); else e.remove("parkedPid");
            if (off) e.putLong("byeT", System.currentTimeMillis());
            e.apply();
        }
    }

    /** Ignition off. */
    static void accOff(Context c) {
        try {
            boolean on = enabled(c);
            if (!on) return;                                  // default: do nothing at all (pre-2.34 behaviour)
            SharedPreferences s = state(c);
            int parked = s.getInt("parkedPid", 0);
            run(c, s, parked, AaPolicy.accOff(true, parked, hurPid(c)), true);
        } catch (Exception ignored) {}
    }

    /** Ignition on (boot = BOOT_COMPLETED). */
    static void accOn(Context c, boolean boot) {
        try {
            SharedPreferences s = state(c);
            int parked = s.getInt("parkedPid", 0);
            if (parked == 0) return;                          // nothing of ours to undo: no process query
            run(c, s, parked, AaPolicy.accOn(boot, parked, boot ? 0 : hurPid(c)), false);
        } catch (Exception ignored) {}
    }
}
