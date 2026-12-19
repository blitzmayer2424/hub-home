package com.three.launcher;

// Laptop tests for the AA goodbye decisions (AaPolicy, the exact code Aa.java runs). Run by test\aa-check.ps1.
// "parked" = HUR pid Hub recorded at its last goodbye (0 = none); "hur" = HUR pid now (0 = not running).
public class AaTest {
    static int pass = 0, fail = 0;
    static void check(String name, boolean ok) { if (ok) pass++; else { fail++; System.out.println("FAIL " + name); } }
    static boolean is(AaPolicy.Step s, int action, int keep) { return s.action == action && s.keepPid == keep; }

    // the recorded pid, carried between events exactly like Aa.java's "aa" prefs
    static int parked = 0;
    static int off(boolean on, int hur) {
        if (!on) return AaPolicy.NONE;                 // Aa.accOff returns before anything else when the switch is off
        AaPolicy.Step s = AaPolicy.accOff(true, parked, hur); parked = s.keepPid; return s.action;
    }
    static int onEvt(boolean boot, int hur) {
        if (parked == 0) return AaPolicy.NONE;         // Aa.accOn returns early when nothing is recorded
        AaPolicy.Step s = AaPolicy.accOn(boot, parked, boot ? 0 : hur); parked = s.keepPid; return s.action;
    }

    public static void main(String[] a) {
        final int N = AaPolicy.NONE, D = AaPolicy.DISCONNECT, S = AaPolicy.SCAN;

        // 1. default off: nothing is sent and nothing recorded, HUR running or not
        check("default off, HUR running: no goodbye", is(AaPolicy.accOff(false, 0, 4321), N, 0));
        parked = 0; check("default off via Aa flow: no action", off(false, 4321) == N && parked == 0);
        check("default off then accon: nothing to undo", onEvt(false, 4321) == N);

        // 2. enabled + HUR running: one disconnect, pid recorded
        check("enabled, HUR running: disconnect", is(AaPolicy.accOff(true, 0, 4321), D, 4321));

        // 3. enabled, no HUR: nothing sent, nothing recorded (never starts HUR)
        check("enabled, no HUR: nothing", is(AaPolicy.accOff(true, 0, 0), N, 0));

        // 4. same-pid wake (ignition back on before ATOTO's kill): scan, record cleared
        check("same pid at accon: scan", is(AaPolicy.accOn(false, 4321, 4321), S, 0));

        // 5. changed pid at wake (HUR killed and restarted fresh): no scan, record cleared
        check("changed pid at accon: no scan", is(AaPolicy.accOn(false, 4321, 5555), N, 0));
        check("HUR gone at accon: no scan", is(AaPolicy.accOn(false, 4321, 0), N, 0));
        check("nothing recorded at accon: no scan", is(AaPolicy.accOn(false, 0, 4321), N, 0));

        // 6. boot: never scans, even if the recorded pid happens to match; record cleared
        check("boot with record, same pid: no scan", is(AaPolicy.accOn(true, 4321, 4321), N, 0));
        check("boot with record, other pid: no scan", is(AaPolicy.accOn(true, 4321, 77), N, 0));

        // 7. duplicate broadcasts
        check("duplicate accoff, same HUR: no second goodbye", is(AaPolicy.accOff(true, 4321, 4321), N, 4321));
        check("accoff after HUR restarted: goodbye to the new process", is(AaPolicy.accOff(true, 4321, 5555), D, 5555));
        parked = 0;
        check("seq: accoff -> disconnect", off(true, 4321) == D && parked == 4321);
        check("seq: duplicate accoff -> nothing", off(true, 4321) == N && parked == 4321);
        check("seq: accon same pid -> scan", onEvt(false, 4321) == S && parked == 0);
        check("seq: duplicate accon -> nothing", onEvt(false, 4321) == N && parked == 0);

        // 8. the real ignition cycle: goodbye, ATOTO kills HUR ~16 s later, HUR comes back with a new pid
        parked = 0;
        check("cycle: accoff -> disconnect", off(true, 7249) == D);
        check("cycle: accon with restarted HUR -> no scan", onEvt(false, 9001) == N && parked == 0);
        check("cycle: HUR not back yet at accon -> no scan", off(true, 7249) == D && onEvt(false, 0) == N && parked == 0);

        // 9. switch turned off after a goodbye: the recorded goodbye is still undone for that same process
        parked = 0; off(true, 4321);
        check("switch off later, same pid accon: still undoes our goodbye", onEvt(false, 4321) == S);

        // 10. boot after a goodbye clears the record; a later accon does nothing
        parked = 0; off(true, 4321);
        check("boot clears record", onEvt(true, 4321) == N && parked == 0 && onEvt(false, 4321) == N);

        System.out.println("AA tests: " + pass + " passed, " + fail + " failed");
        System.out.println(fail == 0 ? "AA ALL PASS" : "AA FAIL");
        System.exit(fail == 0 ? 0 : 1);
    }
}
