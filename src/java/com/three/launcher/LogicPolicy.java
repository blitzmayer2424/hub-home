package com.three.launcher;

import java.util.List;

/**
 * ATOTO LogicService recovery: decisions only, free of Android classes so test\LogicTest.java runs exactly this code.
 *
 * Why: ATOTO's ZHLogic (persistent process com.zhonghong.logic) only works once its LogicService runs; that service
 * registers the MCU ACC/power + hard-key listeners and the unmute path. Normally ATOTO's stock launcher starts it
 * (LauncherApplication.onCreate); with Hub as the default Home that launcher may never start, and the radio is left
 * with dead buttons and no sound (radio 12-18/19: service absent in the failing snapshot, present after a reboot).
 *
 * What: when Hub is genuinely in front as the default Home, and only if the service is DEFINITELY not running,
 * send the stock launcher's own plain start intent once: action LOGIC, package com.zhonghong.logic, no extras.
 * If anything can't be established (query failed, other apps' services not visible, component missing), do nothing.
 * A freshly started LogicService runs ATOTO's own startup (MCU source/state, HOME, etc.); Hub being the front Home
 * is what keeps that harmless.
 */
final class LogicPolicy {
    private LogicPolicy() {}

    static final String PKG = "com.zhonghong.logic";
    static final String CLS = "com.zhonghong.logic.service.LogicService";
    static final String ACTION = "zhonghong.intent.action.LOGIC";

    // outcomes (recorded in the "ota" prefs as logicChk)
    static final int STARTED = 1;
    static final int ALREADY_RUNNING = 2;
    static final int NOT_FRONT = 3;          // Hub not resumed + focused + default Home
    static final int UNKNOWN = 4;            // running-services query failed or can't see other apps' services
    static final int NO_COMPONENT = 5;       // the intent doesn't resolve to ZHLogic's LogicService
    static final int START_FAILED = 6;       // Android refused / threw on the one start
    static final int REPEAT = 7;             // already tried for this activity instance

    static String name(int r) {
        switch (r) {
            case STARTED: return "started";
            case ALREADY_RUNNING: return "running";
            case NOT_FRONT: return "not-front";
            case UNKNOWN: return "unknown";
            case NO_COMPONENT: return "no-component";
            case START_FAILED: return "start-failed";
            case REPEAT: return "repeat";
            default: return "?";
        }
    }

    /** What the Android side provides. All methods may throw; any throw means "can't establish" = no start. */
    interface Env {
        boolean hubInFront();                // activity resumed AND window focused AND Hub is the default Home
        String self();                       // Hub's own package
        List<String> runningServices();      // "package/class" of every running service; null if the query failed
        String resolvedService();            // "package/class" the plain intent resolves to; null if nothing
        boolean start(String action, String pkg);   // send exactly: new Intent(action).setPackage(pkg); true if accepted
    }

    /** One check (and at most one start). */
    static int check(Env e) {
        try {
            if (!e.hubInFront()) return NOT_FRONT;
            List<String> svcs = e.runningServices();
            if (svcs == null || svcs.isEmpty()) return UNKNOWN;
            String self = e.self(), target = PKG + "/" + CLS;
            boolean seesOthers = false;
            for (String s : svcs) {
                if (s == null) continue;
                if (s.equals(target)) return ALREADY_RUNNING;
                if (self == null || !s.startsWith(self + "/")) seesOthers = true;
            }
            if (!seesOthers) return UNKNOWN;                     // list may be limited to our own services: not proof
            if (!target.equals(e.resolvedService())) return NO_COMPONENT;
        } catch (Exception ex) {
            return UNKNOWN;
        }
        try {
            return e.start(ACTION, PKG) ? STARTED : START_FAILED;   // the only start; never retried
        } catch (Exception ex) {
            return START_FAILED;
        }
    }

    /** At most one check per activity instance (create a new Once with each MainActivity). */
    static final class Once {
        private boolean done;
        int run(Env e) {
            if (done) return REPEAT;
            done = true;
            return check(e);
        }
    }
}
