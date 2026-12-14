package com.three.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.SystemClock;
import android.util.SparseArray;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;

// Hub Keyboard: a tiny on-screen keyboard (replaces Gboard). Runs in its own ":kb" process so a
// keyboard problem can never take down the home screen. Layout/shift/Enter logic is in KeyLayout.
public class Kbd extends InputMethodService {
    private KbdView view;
    private int page = KeyLayout.LETTERS;
    private final KeyLayout.Shift shift = new KeyLayout.Shift();
    private String enterLabel = "";

    // ---- keep Hub Keyboard selected ----
    // Android switches the default keyboard away when Hub is force-stopped (and maybe on updates).
    // "chosen" = the user picked Hub Keyboard: set when the keyboard starts as the default; cleared
    // only on a clean shutdown (the user switching to another keyboard). A kill (force-stop/update)
    // skips onDestroy, so the flag survives and restore() puts Hub Keyboard back.
    static final String ID = "com.three.launcher/.Kbd";
    @SuppressWarnings("deprecation")
    static SharedPreferences kp(Context c) { return c.getSharedPreferences("kbd", Context.MODE_MULTI_PROCESS); }

    @Override public void onCreate() { super.onCreate(); kp(this).edit().putBoolean("chosen", true).commit(); }
    @Override public void onDestroy() { kp(this).edit().putBoolean("chosen", false).commit(); super.onDestroy(); }

    /** Re-select Hub Keyboard if the user chose it, it's still enabled, and Android switched away. Safe to call anytime. */
    static void restore(Context c) {
        try {
            if (!kp(c).getBoolean("chosen", false)) return;
            android.content.ContentResolver r = c.getContentResolver();
            String cur = android.provider.Settings.Secure.getString(r, android.provider.Settings.Secure.DEFAULT_INPUT_METHOD);
            if (ID.equals(cur)) return;
            String en = android.provider.Settings.Secure.getString(r, android.provider.Settings.Secure.ENABLED_INPUT_METHODS);
            boolean enabled = false;
            if (en != null) for (String s : en.split(":")) if (s.split(";")[0].equals(ID)) enabled = true;
            if (!enabled) return;                       // user turned it off: respect that
            android.provider.Settings.Secure.putString(r, android.provider.Settings.Secure.DEFAULT_INPUT_METHOD, ID);
        } catch (Exception ignored) {}                  // no permission etc.: just leave the keyboard as is
    }

    @Override public boolean onEvaluateFullscreenMode() { return false; }   // never cover the app in landscape

    @Override public View onCreateInputView() { view = new KbdView(this); return view; }

    @Override public void onStartInputView(EditorInfo ei, boolean restarting) {
        super.onStartInputView(ei, restarting);
        page = KeyLayout.startPage(ei.inputType);
        enterLabel = KeyLayout.enterLabel(ei.imeOptions);
        shift.reset();
        autoCaps();
        if (view != null) { view.accent = readAccent(); view.invalidate(); }
    }

    // Keyboard closing (or the app switching fields): stop a held delete so it can't keep deleting
    // in whatever field gets the keyboard next.
    @Override public void onFinishInputView(boolean finishing) {
        super.onFinishInputView(finishing);
        if (view != null) { view.stopRepeat(); view.down.clear(); }
    }

    @Override public void onUpdateSelection(int os, int oe, int ns, int ne, int cs, int ce) {
        super.onUpdateSelection(os, oe, ns, ne, cs, ce);
        if (shift.state != KeyLayout.LOCK) { int before = shift.state; autoCaps(); if (view != null && before != shift.state) view.invalidate(); }
    }

    // Capitalise at the start of a sentence only if the text field asks for it (passwords never do).
    private void autoCaps() {
        if (page != KeyLayout.LETTERS) return;
        InputConnection ic = getCurrentInputConnection(); EditorInfo ei = getCurrentInputEditorInfo();
        int caps = (ic != null && ei != null && ei.inputType != 0) ? ic.getCursorCapsMode(ei.inputType) : 0;
        shift.auto(caps != 0);
    }

    // Hub's accent colour, read from Hub's own settings file (changes show up next time the keyboard opens).
    private int readAccent() {
        try {
            @SuppressWarnings("deprecation")
            SharedPreferences p = getSharedPreferences("cfg", Context.MODE_MULTI_PROCESS);
            return Color.parseColor(p.getString("accent", "#ff6a1a"));
        } catch (Exception e) { return 0xffff6a1a; }
    }

    void press(KeyLayout.Key k) {
        InputConnection ic = getCurrentInputConnection();
        switch (k.code) {
            case KeyLayout.SHIFT:   shift.tap(SystemClock.uptimeMillis()); break;
            case KeyLayout.DEL:     sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL); break;
            case KeyLayout.TO_SYM:  page = KeyLayout.SYM; break;
            case KeyLayout.TO_SYM2: page = KeyLayout.SYM2; break;
            case KeyLayout.TO_ABC:  page = KeyLayout.LETTERS; shift.reset(); autoCaps(); break;
            case KeyLayout.ENTER: {
                EditorInfo ei = getCurrentInputEditorInfo();
                int a = ei == null ? 0 : KeyLayout.enterAction(ei.imeOptions);
                if (a != 0 && ic != null) ic.performEditorAction(a); else sendKeyChar('\n');
                break;
            }
            default:
                if (ic == null) break;
                boolean letter = Character.isLetter(k.code);
                ic.commitText(KeyLayout.text(k, letter && shift.upper()), 1);
                if (letter) shift.typed();
        }
        if (view != null) view.invalidate();
    }

    // ---------------- drawing + touch ----------------
    final class KbdView extends View {
        final float dp = getResources().getDisplayMetrics().density;
        final float rowH = 54 * dp, pad = 4 * dp, inset = 3 * dp, radius = 8 * dp;
        final Paint bg = new Paint(), key = new Paint(Paint.ANTI_ALIAS_FLAG), txt = new Paint(Paint.ANTI_ALIAS_FLAG), icon = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF r = new RectF(); final Path path = new Path();
        final SparseArray<KeyLayout.Key> down = new SparseArray<KeyLayout.Key>();   // pointer id -> key
        final Handler h = new Handler();
        int accent = 0xffff6a1a;
        boolean repeating;
        final Runnable repeat = new Runnable() { public void run() {
            if (!repeating) return; sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL); h.postDelayed(this, 55); } };

        KbdView(Context c) {
            super(c);
            bg.setColor(0xff0a0a0c);
            txt.setColor(0xffe8e8ea); txt.setTextAlign(Paint.Align.CENTER);
            icon.setStyle(Paint.Style.STROKE); icon.setStrokeWidth(2 * dp); icon.setStrokeCap(Paint.Cap.ROUND); icon.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override protected void onMeasure(int wSpec, int hSpec) {
            setMeasuredDimension(MeasureSpec.getSize(wSpec), Math.round(KeyLayout.ROWS * rowH + 2 * pad));
        }

        float kw() { return (getWidth() - 2 * pad) / KeyLayout.UNITS; }

        @Override protected void onDraw(Canvas c) {
            c.drawRect(0, 0, getWidth(), getHeight(), bg);
            float u = kw();
            boolean upper = shift.upper();
            for (KeyLayout.Key[] row : KeyLayout.page(page)) for (KeyLayout.Key k : row) {
                r.set(pad + k.x * u + inset, pad + k.row * rowH + inset, pad + (k.x + k.w) * u - inset, pad + (k.row + 1) * rowH - inset);
                boolean pressed = down.indexOfValue(k) >= 0;
                int fill = k.isChar() ? 0xff1f1f24 : 0xff2c2c33;
                if (k.code == KeyLayout.ENTER || (k.code == KeyLayout.SHIFT && shift.state == KeyLayout.LOCK)) fill = accent;
                if (pressed) fill = 0xff4a4a54;   // same grey for every key, so it shows with any accent (incl. white)
                key.setColor(fill);
                c.drawRoundRect(r, radius, radius, key);
                int ink = (k.code == KeyLayout.ENTER && !pressed) ? 0xff0a0a0c : 0xffe8e8ea;
                if (k.code == KeyLayout.SHIFT && shift.state == KeyLayout.ONCE) ink = accent;
                if (k.code == KeyLayout.SHIFT && shift.state == KeyLayout.LOCK) ink = 0xff0a0a0c;
                if (k.code == KeyLayout.SHIFT) drawShift(c, ink);
                else if (k.code == KeyLayout.DEL) drawDel(c, ink);
                else if (k.code == KeyLayout.ENTER && enterLabel.length() == 0) drawEnter(c, ink);
                else {
                    String label = k.code == KeyLayout.ENTER ? enterLabel : k.isChar() ? KeyLayout.text(k, upper && Character.isLetter(k.code)) : k.label;
                    txt.setColor(ink);
                    txt.setTextSize((k.isChar() && k.code != ' ' ? 24 : 17) * dp);
                    c.drawText(label, r.centerX(), r.centerY() - (txt.descent() + txt.ascent()) / 2, txt);
                }
            }
        }

        // icons drawn as lines so they never depend on the radio's fonts
        void drawShift(Canvas c, int ink) {
            float cx = r.centerX(), cy = r.centerY(), s = 9 * dp;
            path.reset(); path.moveTo(cx, cy - s); path.lineTo(cx + s, cy); path.lineTo(cx + s / 2, cy);
            path.lineTo(cx + s / 2, cy + s); path.lineTo(cx - s / 2, cy + s); path.lineTo(cx - s / 2, cy); path.lineTo(cx - s, cy); path.close();
            icon.setColor(ink); c.drawPath(path, icon);
        }
        void drawDel(Canvas c, int ink) {
            float cx = r.centerX(), cy = r.centerY(), s = 8 * dp;
            path.reset(); path.moveTo(cx - 2 * s, cy); path.lineTo(cx - s, cy - s); path.lineTo(cx + 1.5f * s, cy - s);
            path.lineTo(cx + 1.5f * s, cy + s); path.lineTo(cx - s, cy + s); path.close();
            path.moveTo(cx - s / 4, cy - s / 2.2f); path.lineTo(cx + s * .65f, cy + s / 2.2f);
            path.moveTo(cx + s * .65f, cy - s / 2.2f); path.lineTo(cx - s / 4, cy + s / 2.2f);
            icon.setColor(ink); c.drawPath(path, icon);
        }
        void drawEnter(Canvas c, int ink) {
            float cx = r.centerX(), cy = r.centerY(), s = 8 * dp;
            path.reset(); path.moveTo(cx + s, cy - s); path.lineTo(cx + s, cy + s / 2); path.lineTo(cx - s, cy + s / 2);
            path.moveTo(cx - s / 2, cy); path.lineTo(cx - s, cy + s / 2); path.lineTo(cx - s / 2, cy + s);
            icon.setColor(ink); c.drawPath(path, icon);
        }

        KeyLayout.Key at(MotionEvent e, int i) {
            return KeyLayout.hit(page, e.getX(i) - pad, e.getY(i) - pad, getWidth() - 2 * pad, getHeight() - 2 * pad);
        }

        // A key fires when its finger lifts (or when another finger lands first, for fast typing).
        // Delete fires on touch and repeats while held.
        @Override public boolean onTouchEvent(MotionEvent e) {
            int a = e.getActionMasked(), i = e.getActionIndex(), id = e.getPointerId(i);
            switch (a) {
                case MotionEvent.ACTION_DOWN:
                case MotionEvent.ACTION_POINTER_DOWN: {
                    for (int n = down.size() - 1; n >= 0; n--) { KeyLayout.Key k = down.valueAt(n); if (k != null && k.code != KeyLayout.DEL) press(k); }
                    stopRepeat(); down.clear();
                    KeyLayout.Key k = at(e, i);
                    if (k.code == KeyLayout.DEL) { press(k); repeating = true; h.postDelayed(repeat, 400); }
                    down.put(id, k); invalidate(); break;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_POINTER_UP: {
                    KeyLayout.Key k = down.get(id); down.remove(id);
                    if (k != null) { if (k.code == KeyLayout.DEL) stopRepeat(); else press(k); }
                    invalidate(); break;
                }
                case MotionEvent.ACTION_CANCEL: stopRepeat(); down.clear(); invalidate(); break;
            }
            return true;
        }
        void stopRepeat() { repeating = false; h.removeCallbacks(repeat); }

        @Override protected void onDetachedFromWindow() { stopRepeat(); down.clear(); super.onDetachedFromWindow(); }
    }
}
