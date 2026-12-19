package com.three.launcher;

/**
 * AA goodbye decisions, kept free of Android classes so the laptop tests (test\AaTest.java) run exactly this code.
 *
 * Ignition timing this is built on (radio log 12-18): ATOTO sends "zhonghong.accoff" about 16 s before Android
 * goes to sleep; at that sleep ATOTO's framework kills HUR and Hub. So a HUR running after ignition-on is either
 * the same process we parked (ignition came back within those 16 s) or a fresh one that was never parked.
 * Pids: 0 = "HUR not running" / "nothing recorded".
 */
final class AaPolicy {
    private AaPolicy() {}

    static final int NONE = 0;
    static final int DISCONNECT = 1;
    static final int SCAN = 2;

    /** What to send to HUR, and which HUR pid to keep recorded afterwards (0 = none). */
    static final class Step {
        final int action, keepPid;
        Step(int action, int keepPid) { this.action = action; this.keepPid = keepPid; }
    }

    /** Ignition off: goodbye only if the switch is on and HUR is running, once per HUR process. */
    static Step accOff(boolean enabled, int parkedPid, int hurPid) {
        if (!enabled || hurPid <= 0) return new Step(NONE, parkedPid);
        if (parkedPid == hurPid) return new Step(NONE, parkedPid);   // duplicate accoff: already said goodbye
        return new Step(DISCONNECT, hurPid);
    }

    /**
     * Ignition on / boot: always forget the recorded pid (so a duplicate accon does nothing), and undo our goodbye
     * only for the very HUR process we parked if it is still alive. Never on boot, never for another process.
     */
    static Step accOn(boolean boot, int parkedPid, int hurPid) {
        boolean same = !boot && parkedPid > 0 && hurPid == parkedPid;
        return new Step(same ? SCAN : NONE, 0);
    }
}
