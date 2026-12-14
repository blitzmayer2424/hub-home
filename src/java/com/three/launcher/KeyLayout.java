package com.three.launcher;

// Hub Keyboard: layouts, hit testing, shift and Enter logic. Plain Java (no Android classes)
// so test\kbd-check.ps1 can test all of it on the laptop. Kbd.java only draws and sends text.
final class KeyLayout {
    // special key codes (anything >= 32 is a character)
    static final int SHIFT = -1, DEL = -2, ENTER = -3, TO_SYM = -4, TO_ABC = -5, TO_SYM2 = -6;
    static final int LETTERS = 0, SYM = 1, SYM2 = 2;
    static final int ROWS = 4;
    static final float UNITS = 10f;       // every row is 10 key-widths wide

    static final class Key {
        final String label; final int code; final float x, w; final int row;
        Key(String label, int code, float x, float w, int row) { this.label = label; this.code = code; this.x = x; this.w = w; this.row = row; }
        boolean isChar() { return code >= 32; }
    }

    private static final Key[][][] PAGES = { build(LETTERS), build(SYM), build(SYM2) };
    static Key[][] page(int p) { return PAGES[p]; }

    // spec: "c" = char key (1 wide), "~w:CODE:label" = special key, GAP+"w" = empty space
    // (the "~" key itself is a 1-char string, so it can't be mistaken for a special key)
    private static final String GAP = "\u0001";
    private static Key[][] build(int p) {
        String[][] rows;
        if (p == LETTERS) rows = new String[][] {
            chars("qwertyuiop"),
            cat(new String[]{GAP + "0.5"}, chars("asdfghjkl")),
            cat(new String[]{"~1.5:-1:shift"}, chars("zxcvbnm"), new String[]{"~1.5:-2:del"}),
            {"~1.5:-4:?123", ",", "~5:32: ", ".", "~1.5:-3:enter"} };
        else if (p == SYM) rows = new String[][] {
            chars("1234567890"),
            chars("@#$_&-+()/"),
            cat(new String[]{"~1.5:-6:=\\<"}, chars("*\"':;!?"), new String[]{"~1.5:-2:del"}),
            {"~1.5:-5:ABC", ",", "~5:32: ", ".", "~1.5:-3:enter"} };
        else rows = new String[][] {
            chars("~`|^%{}[]\\"),
            chars("<>=€£¥°•©…"),
            cat(new String[]{"~1.5:-4:?123"}, chars("±×÷¡¿«»"), new String[]{"~1.5:-2:del"}),
            {"~1.5:-5:ABC", ",", "~5:32: ", ".", "~1.5:-3:enter"} };
        Key[][] out = new Key[rows.length][];
        for (int r = 0; r < rows.length; r++) {
            java.util.ArrayList<Key> ks = new java.util.ArrayList<Key>();
            float x = 0;
            for (String s : rows[r]) {
                if (s.startsWith(GAP)) { x += Float.parseFloat(s.substring(1)); continue; }   // leading gap
                if (s.length() > 1 && s.startsWith("~")) {
                    String[] f = s.substring(1).split(":", 3);
                    float w = Float.parseFloat(f[0]);
                    ks.add(new Key(f[2], Integer.parseInt(f[1]), x, w, r)); x += w;
                } else { ks.add(new Key(s, s.charAt(0), x, 1f, r)); x += 1f; }
            }
            out[r] = ks.toArray(new Key[0]);
        }
        return out;
    }
    private static String[] chars(String s) { String[] a = new String[s.length()]; for (int i = 0; i < a.length; i++) a[i] = String.valueOf(s.charAt(i)); return a; }
    private static String[] cat(String[]... parts) { java.util.ArrayList<String> l = new java.util.ArrayList<String>(); for (String[] p : parts) for (String s : p) l.add(s); return l.toArray(new String[0]); }

    // Key under a touch. fx/fy are view pixels; the view is w x h. Touches in a row's side gaps
    // snap to the nearest key so the whole keyboard area is live.
    static Key hit(int p, float fx, float fy, float w, float h) {
        Key[][] rows = PAGES[p];
        int r = (int) (fy / (h / ROWS));
        if (r < 0) r = 0; if (r >= ROWS) r = ROWS - 1;
        float u = fx / w * UNITS;
        Key[] row = rows[r];
        if (u < row[0].x) return row[0];
        for (Key k : row) if (u < k.x + k.w) return k;
        return row[row.length - 1];
    }

    // What a character key types.
    static String text(Key k, boolean upper) { return upper ? k.label.toUpperCase(java.util.Locale.ROOT) : k.label; }

    // ---- shift: tap = next letter only, double tap (<400 ms) = caps lock, tap again = off ----
    static final int OFF = 0, ONCE = 1, LOCK = 2;
    static final class Shift {
        int state = OFF; private long lastTap = -1000;
        void tap(long now) {
            if (state == LOCK) state = OFF;
            else if (state == ONCE && now - lastTap < 400) state = LOCK;
            else state = (state == ONCE) ? OFF : ONCE;
            lastTap = now;
        }
        void typed() { if (state == ONCE) state = OFF; }          // after a letter
        void auto(boolean capsHere) { if (state != LOCK) state = capsHere ? ONCE : OFF; }
        void reset() { state = OFF; lastTap = -1000; }
        boolean upper() { return state != OFF; }
    }

    // ---- Enter key: EditorInfo.imeOptions -> action to perform (0 = type a newline) ----
    static final int IME_MASK_ACTION = 0xff, IME_FLAG_NO_ENTER_ACTION = 0x40000000;
    static int enterAction(int imeOptions) {
        if ((imeOptions & IME_FLAG_NO_ENTER_ACTION) != 0) return 0;
        int a = imeOptions & IME_MASK_ACTION;
        return (a >= 2 && a <= 7) ? a : 0;          // GO, SEARCH, SEND, NEXT, DONE, PREVIOUS
    }
    static String enterLabel(int imeOptions) {
        switch (enterAction(imeOptions)) {
            case 2: return "Go"; case 3: return "Search"; case 4: return "Send";
            case 5: return "Next"; case 6: return "Done"; case 7: return "Prev";
            default: return "";                       // "" = draw the return arrow
        }
    }

    // Number / phone / date fields open on the digits page.
    static int startPage(int inputType) {
        int cls = inputType & 0xf;                    // InputType.TYPE_MASK_CLASS
        return (cls == 2 || cls == 3 || cls == 4) ? SYM : LETTERS;
    }
}
