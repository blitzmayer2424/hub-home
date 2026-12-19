package com.three.launcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

// Laptop tests for the ATOTO LogicService recovery (LogicPolicy, the exact code MainActivity runs). Run by test\logic-check.ps1.
public class LogicTest {
    static int pass = 0, fail = 0;
    static void check(String name, boolean ok) { if (ok) pass++; else { fail++; System.out.println("FAIL " + name); } }

    static final String SELF = "com.three.launcher";
    static final String TARGET = LogicPolicy.PKG + "/" + LogicPolicy.CLS;
    static final List<String> OTHERS = Arrays.asList("com.android.systemui/com.android.systemui.SystemUIService",
        "com.zhonghong.canbus/com.zhonghong.canbus.service.CanBusService", SELF + "/com.three.launcher.Kbd");

    /** Fake Android side; records every start exactly as it would be sent (only action + package exist: no extras). */
    static class Fake implements LogicPolicy.Env {
        boolean front = true; List<String> svcs = new ArrayList<String>(OTHERS); String resolved = TARGET;
        boolean accept = true; boolean throwOnQuery = false, throwOnStart = false;
        final List<String[]> starts = new ArrayList<String[]>();
        public boolean hubInFront() { return front; }
        public String self() { return SELF; }
        public List<String> runningServices() { if (throwOnQuery) throw new SecurityException("no"); return svcs; }
        public String resolvedService() { return resolved; }
        public boolean start(String action, String pkg) {
            starts.add(new String[]{action, pkg});
            if (throwOnStart) throw new SecurityException("refused");
            return accept;
        }
    }
    static Fake fake() { return new Fake(); }

    public static void main(String[] a) {
        Fake f;

        // 1. already running -> no start
        f = fake(); f.svcs.add(TARGET);
        check("running: result", LogicPolicy.check(f) == LogicPolicy.ALREADY_RUNNING);
        check("running: no start", f.starts.isEmpty());

        // 2. absent while Hub is in front -> exactly one start, exact action + package, nothing else
        f = fake();
        check("absent+front: started", LogicPolicy.check(f) == LogicPolicy.STARTED);
        check("absent+front: exactly one start", f.starts.size() == 1);
        check("absent+front: action", f.starts.size() == 1 && "zhonghong.intent.action.LOGIC".equals(f.starts.get(0)[0]));
        check("absent+front: package", f.starts.size() == 1 && "com.zhonghong.logic".equals(f.starts.get(0)[1]));
        check("absent+front: only action+package passed (no extras)", f.starts.size() == 1 && f.starts.get(0).length == 2);

        // 3. not in front (not resumed/focused/default Home) -> no start
        f = fake(); f.front = false;
        check("not front: result", LogicPolicy.check(f) == LogicPolicy.NOT_FRONT);
        check("not front: no start", f.starts.isEmpty());

        // 4. service state can't be established -> no start (no unconditional fallback)
        f = fake(); f.svcs = null;
        check("query null: unknown, no start", LogicPolicy.check(f) == LogicPolicy.UNKNOWN && f.starts.isEmpty());
        f = fake(); f.svcs = new ArrayList<String>();
        check("query empty: unknown, no start", LogicPolicy.check(f) == LogicPolicy.UNKNOWN && f.starts.isEmpty());
        f = fake(); f.throwOnQuery = true;
        check("query throws: unknown, no start", LogicPolicy.check(f) == LogicPolicy.UNKNOWN && f.starts.isEmpty());
        f = fake(); f.svcs = new ArrayList<String>(Arrays.asList(SELF + "/com.three.launcher.Kbd"));
        check("only own services visible: unknown, no start", LogicPolicy.check(f) == LogicPolicy.UNKNOWN && f.starts.isEmpty());

        // 5. component missing or resolving elsewhere -> no start
        f = fake(); f.resolved = null;
        check("component missing: no start", LogicPolicy.check(f) == LogicPolicy.NO_COMPONENT && f.starts.isEmpty());
        f = fake(); f.resolved = "com.zhonghong.logic/com.zhonghong.logic.Other";
        check("resolves to another class: no start", LogicPolicy.check(f) == LogicPolicy.NO_COMPONENT && f.starts.isEmpty());

        // 6. the one start fails -> reported, never retried
        f = fake(); f.accept = false;
        check("start refused: start-failed, one attempt", LogicPolicy.check(f) == LogicPolicy.START_FAILED && f.starts.size() == 1);
        f = fake(); f.throwOnStart = true;
        check("start throws: start-failed, one attempt", LogicPolicy.check(f) == LogicPolicy.START_FAILED && f.starts.size() == 1);

        // 7. one try per activity instance: later focus/resume callbacks do nothing
        f = fake(); LogicPolicy.Once once = new LogicPolicy.Once();
        check("once: first run starts", once.run(f) == LogicPolicy.STARTED);
        check("once: second run is repeat", once.run(f) == LogicPolicy.REPEAT);
        check("once: third run is repeat", once.run(f) == LogicPolicy.REPEAT);
        check("once: exactly one start in total", f.starts.size() == 1);
        f = fake(); f.front = false; once = new LogicPolicy.Once();
        check("once: not-front first try uses up the instance", once.run(f) == LogicPolicy.NOT_FRONT);
        f.front = true;
        check("once: later in-front focus does not start", once.run(f) == LogicPolicy.REPEAT && f.starts.isEmpty());
        f = fake(); check("new activity instance: new try", new LogicPolicy.Once().run(f) == LogicPolicy.STARTED && f.starts.size() == 1);

        // 8. outcome names for the logicChk record
        check("names", "started".equals(LogicPolicy.name(LogicPolicy.STARTED)) && "running".equals(LogicPolicy.name(LogicPolicy.ALREADY_RUNNING))
            && "unknown".equals(LogicPolicy.name(LogicPolicy.UNKNOWN)) && "no-component".equals(LogicPolicy.name(LogicPolicy.NO_COMPONENT)));

        System.out.println("Logic tests: " + pass + " passed, " + fail + " failed");
        System.out.println(fail == 0 ? "LOGIC ALL PASS" : "LOGIC FAIL");
        System.exit(fail == 0 ? 0 : 1);
    }
}
