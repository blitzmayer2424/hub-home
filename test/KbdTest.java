package com.three.launcher;

// Laptop tests for the Hub Keyboard logic (KeyLayout). Run by test\kbd-check.ps1.
public class KbdTest {
    static int pass = 0, fail = 0;
    static void check(String name, boolean ok, String why) {
        if (ok) pass++; else { fail++; System.out.println("FAIL " + name + (why == null ? "" : ": " + why)); }
    }

    public static void main(String[] a) {
        String[] pageName = {"letters", "?123", "=\\<"};
        // 1. geometry: every row fits in 10 units, keys don't overlap, 4 rows per page
        for (int p = 0; p < 3; p++) {
            KeyLayout.Key[][] rows = KeyLayout.page(p);
            check(pageName[p] + " has 4 rows", rows.length == KeyLayout.ROWS, null);
            for (KeyLayout.Key[] row : rows) {
                float end = 0;
                for (KeyLayout.Key k : row) {
                    check(pageName[p] + " no overlap at '" + k.label + "'", k.x >= end - 1e-4, "x=" + k.x + " prev end=" + end);
                    end = k.x + k.w;
                }
                check(pageName[p] + " row " + row[0].row + " fits", end <= KeyLayout.UNITS + 1e-4, "ends at " + end);
            }
        }
        // 2. every printable ASCII character (Wi-Fi passwords!) can be typed
        StringBuilder missing = new StringBuilder();
        for (char ch = 32; ch < 127; ch++) {
            boolean found = false;
            for (int p = 0; p < 3 && !found; p++)
                for (KeyLayout.Key[] row : KeyLayout.page(p)) for (KeyLayout.Key k : row)
                    if (k.isChar() && (KeyLayout.text(k, false).equals(String.valueOf(ch)) || KeyLayout.text(k, true).equals(String.valueOf(ch)))) found = true;
            if (!found) missing.append(ch);
        }
        check("all 95 printable ASCII typeable", missing.length() == 0, "missing: " + missing);
        // 3. hit test: the centre of every key returns that key (keyboard 1000 x 400 px)
        float W = 1000, H = 400;
        for (int p = 0; p < 3; p++) for (KeyLayout.Key[] row : KeyLayout.page(p)) for (KeyLayout.Key k : row) {
            float cx = (k.x + k.w / 2) / KeyLayout.UNITS * W, cy = (k.row + .5f) * H / KeyLayout.ROWS;
            check(pageName[p] + " hit centre of '" + k.label + "'", KeyLayout.hit(p, cx, cy, W, H) == k, null);
        }
        // 4. edges and gaps snap to the nearest key; outside the keyboard clamps
        check("left gap before 'a' -> a", KeyLayout.hit(0, 10, 150, W, H).label.equals("a"), null);
        check("right gap after 'l' -> l", KeyLayout.hit(0, 995, 150, W, H).label.equals("l"), null);
        check("far left top -> q", KeyLayout.hit(0, -50, -50, W, H).label.equals("q"), null);
        check("far right bottom -> enter", KeyLayout.hit(0, 2000, 900, W, H).code == KeyLayout.ENTER, null);
        // 5. shift: tap = once, letter turns it off; double tap = lock; tap = off; slow second tap = off
        KeyLayout.Shift s = new KeyLayout.Shift();
        s.tap(1000); check("shift tap -> once", s.state == KeyLayout.ONCE, null);
        s.typed();   check("letter after once -> off", s.state == KeyLayout.OFF, null);
        s.tap(2000); s.tap(2200); check("double tap -> lock", s.state == KeyLayout.LOCK, null);
        s.typed(); s.auto(false); check("lock survives letters + auto", s.state == KeyLayout.LOCK, null);
        s.tap(3000); check("tap in lock -> off", s.state == KeyLayout.OFF, null);
        s.tap(4000); s.tap(4900); check("slow second tap -> off", s.state == KeyLayout.OFF, null);
        s.auto(true); check("auto caps -> once", s.state == KeyLayout.ONCE, null);
        s.auto(false); check("auto off -> off", s.state == KeyLayout.OFF, null);
        // 6. letters type upper only when shifted; symbols never change
        KeyLayout.Key q = KeyLayout.page(0)[0][0];
        check("q lower", KeyLayout.text(q, false).equals("q"), null);
        check("q upper", KeyLayout.text(q, true).equals("Q"), null);
        // 7. Enter: actions and labels (EditorInfo values)
        check("GO", KeyLayout.enterAction(2) == 2 && KeyLayout.enterLabel(2).equals("Go"), null);
        check("SEARCH", KeyLayout.enterLabel(3).equals("Search"), null);
        check("DONE", KeyLayout.enterLabel(6).equals("Done"), null);
        check("NONE -> newline", KeyLayout.enterAction(1) == 0 && KeyLayout.enterLabel(1).equals(""), null);
        check("NO_ENTER_ACTION flag -> newline", KeyLayout.enterAction(6 | 0x40000000) == 0, null);
        // 8. start page from input type
        check("text field -> letters", KeyLayout.startPage(0x1) == KeyLayout.LETTERS, null);
        check("password (text) -> letters", KeyLayout.startPage(0x81) == KeyLayout.LETTERS, null);
        check("number -> digits", KeyLayout.startPage(0x2) == KeyLayout.SYM, null);
        check("phone -> digits", KeyLayout.startPage(0x3) == KeyLayout.SYM, null);
        // 9. every page can get back to letters, and letters can reach both symbol pages
        check("letters -> ?123", has(0, KeyLayout.TO_SYM), null);
        check("?123 -> ABC and =\\<", has(1, KeyLayout.TO_ABC) && has(1, KeyLayout.TO_SYM2), null);
        check("=\\< -> ABC and ?123", has(2, KeyLayout.TO_ABC) && has(2, KeyLayout.TO_SYM), null);
        for (int p = 0; p < 3; p++) check(pageName[p] + " has del/enter/space", has(p, KeyLayout.DEL) && has(p, KeyLayout.ENTER) && has(p, ' '), null);

        System.out.println(fail == 0 ? "KBD ALL PASS (" + pass + ")" : "KBD FAILED: " + fail + " of " + (pass + fail));
        System.exit(fail == 0 ? 0 : 1);
    }
    static boolean has(int p, int code) {
        for (KeyLayout.Key[] row : KeyLayout.page(p)) for (KeyLayout.Key k : row) if (k.code == code) return true;
        return false;
    }
}
