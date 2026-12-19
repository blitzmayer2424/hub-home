package com.three.launcher;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Base64;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.webkit.WebSettings;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {

    private WebView web;
    private SharedPreferences prefs;
    private Updater updater;
    private static final int RC_WALLPAPER = 101;


    // ---- perf log (Dev tab > Performance): wall-clock ms so update steps compare across restarts ----
    private long tCreate, tWeb, tLoad, tPage, msAll;
    private int nAll;

    @Override
    protected void onCreate(Bundle b) {
        tCreate = System.currentTimeMillis();
        super.onCreate(b);
        prefs = getSharedPreferences("cfg", MODE_PRIVATE);
        // native rain safety: if Hub died within 8 s of starting it last time, turn the test switch off (no crash loop in the car)
        if ("1".equals(prefs.getString("rainArm", ""))) prefs.edit().putString("rainNative", "0").putString("rainArm", "").commit();
        Kbd.restore(this);                    // Hub restarting (e.g. after a force-stop) can mean the keyboard got switched away
        web = new WebView(this);
        tWeb = System.currentTimeMillis();
        web.setWebViewClient(new android.webkit.WebViewClient() {
            @Override public void onPageFinished(WebView v, String url) { if (tPage == 0) tPage = System.currentTimeMillis(); }
        });
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        s.setDomStorageEnabled(true);
        web.setBackgroundColor(0xFF0A0A0C);
        web.addJavascriptInterface(new Bridge(), "Android");
        updater = new Updater(this, new Updater.Report() {
            public void send(final org.json.JSONObject o) {
                web.post(new Runnable(){ public void run(){
                    web.evaluateJavascript("window.onUpd&&window.onUpd(" + o.toString() + ")", null);
                    if ("reload".equals(o.optString("state"))) web.postDelayed(new Runnable(){ public void run(){ loadUi(); }}, 800);
                }});
            }
        });
        root = new android.widget.FrameLayout(this);   // native rain (test switch) goes behind the page here
        root.addView(web, new android.widget.FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        immersive();
        tLoad = System.currentTimeMillis();
        loadUi();
        // Car tab: clock-based brightness changes while we're open update the slider (and drop our window override)
        Car.listener = new Car.Listener() { public void onBrightness(final int v) {
            if (web != null) web.post(new Runnable(){ public void run(){ briSaved = -1; clearWindowBrightness(); web.evaluateJavascript("window.onBright&&window.onBright(" + v + ")", null); }});
        }};
        Car.applyBrightness(this);
        // Now playing: Android pushes track/state changes; the page is pinged to re-read the cache.
        Media.watch(this, new Media.Listener() { public void changed() {
            if (web != null) web.post(new Runnable(){ public void run(){ web.evaluateJavascript("window.npPush&&window.npPush()", null); }});
        }});
    }

    @Override
    protected void onDestroy() { Car.listener = null; Media.unwatch(); if (rain != null) rain.quit(); super.onDestroy(); }

    // ---- native Matrix rain (Dev test switch): a GPU surface behind a transparent page ----
    private android.widget.FrameLayout root;
    private Rain rain;
    private String rainCol = "#ff6a1a"; private int rainFr = 24; private float rainSp = 1f;   // last values from the page
    private void rainShow(boolean on) {
        if (on) {
            if (rain == null) {
                prefs.edit().putString("rainArm", "1").commit();
                web.postDelayed(new Runnable(){ public void run(){ prefs.edit().putString("rainArm", "").apply(); }}, 8000);
                rain = new Rain(this); rain.setColor(rainCol); rain.setRate(rainFr); rain.setSpeed(rainSp); root.addView(rain, 0, new android.widget.FrameLayout.LayoutParams(-1, -1));
            }
            web.setBackgroundColor(0);
        } else {
            if (rain != null) { rain.stopRain(); root.removeView(rain); rain.quit(); rain = null; }
            web.setBackgroundColor(0xFF0A0A0C);
        }
    }

    /** The only apps the Dev tab may switch off. NEVER add com.google.android.webview (Hub's own engine)
     *  or Play services here without testing: Gboard/Gmail/Play Store are de-Google stage 2. */
    private static boolean isExtra(String pkg) {
        return pkg != null && (pkg.equals("com.adups.fota") || pkg.startsWith("com.adups.") || pkg.equals("com.google.android.partnersetup")
            || pkg.equals("com.google.android.inputmethod.latin")    // Gboard (Hub Keyboard replaces it)
            || pkg.equals("com.google.android.gm")                   // Gmail
            || pkg.equals("com.android.vending"));                   // Play Store
    }

    /** De-Google stage 3: switched together as one "Google services" row. Play services first.
     *  com.google.android.webview is deliberately NOT here (Hub Home runs on it). */
    private static final String GMS_KEY = "group:google-services";
    private static final String[] GMS_GROUP = { "com.google.android.gms", "com.google.android.gsf", "com.google.android.gsf.login",
        "com.google.android.configupdater", "com.google.android.feedback", "com.google.android.backuptransport" };

    private static boolean installed(PackageManager pm, String p) {
        try { pm.getApplicationInfo(p, PackageManager.GET_DISABLED_COMPONENTS); return true; } catch (Exception e) { return false; }
    }
    private static boolean isOn(PackageManager pm, String p) {
        try {
            int st = pm.getApplicationEnabledSetting(p);
            return st == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT ? pm.getApplicationInfo(p, PackageManager.GET_DISABLED_COMPONENTS).enabled
                 : st == PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
        } catch (Exception e) { return false; }
    }

    private boolean wifiConnected() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            android.net.NetworkInfo ni = cm.getNetworkInfo(android.net.ConnectivityManager.TYPE_WIFI);
            return ni != null && ni.isConnected();
        } catch (Exception e) { return true; }   // can't tell: don't show it as off
    }
    private final android.content.BroadcastReceiver wifiWatch = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (web != null) web.evaluateJavascript("window.onWifi&&window.onWifi(" + wifiConnected() + ")", null);
        }
    };

    // ---- brightness slider: save the final value once the finger stops (UI thread only) ----
    private int briPending = -1, briSaved = -1;
    private final Runnable briSave = new Runnable() { public void run() { saveBrightness(); } };
    private void saveBrightness() {
        int v = briPending; briPending = -1;
        if (v < 0 || v == briSaved) return;
        briSaved = v;
        Car.rememberSlider(this, v);
        try {
            Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, v);
        } catch (Exception e) {}
        Car.pushOverride(v);                    // keep Android's stronger override in step, or it would undo the drag
    }

    private void clearWindowBrightness() {
        try {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            if (lp.screenBrightness == WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) return;   // nothing to clear
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
            getWindow().setAttributes(lp);
        } catch (Exception ignored) {}
    }

    /** Called when the page reports ready: saves this launch's timings (and the update's, if one just happened). */
    private void savePerf(String js) {
        try {
            long now = System.currentTimeMillis();
            org.json.JSONObject l = new org.json.JSONObject();
            l.put("web", tWeb - tCreate); l.put("shell", tLoad - tWeb);
            l.put("page", tPage > 0 ? tPage - tLoad : -1); l.put("ready", now - tCreate);
            l.put("all", msAll); l.put("nAll", nAll); l.put("fast", msFast);
            l.put("lbl", msLabel); l.put("ico", msIcon); l.put("hit", icoHits);
            if (js != null && js.length() < 2000) l.put("js", new org.json.JSONObject(js));
            SharedPreferences ota = updater.prefs();
            SharedPreferences.Editor e = ota.edit().putString("perfLaunch", l.toString());
            if (ota.getBoolean("otaPending", false)) {
                long t0 = ota.getLong("otaT0", 0), t1 = ota.getLong("otaT1", 0);
                org.json.JSONObject u = new org.json.JSONObject();
                u.put("install", t1 > 0 ? t1 - t0 : -1);          // download done -> Android finished installing + compiling
                u.put("signal", t1 > 0 ? tCreate - t1 : -1);      // "app updated" signal -> app process started
                u.put("start", now - tCreate);                    // app start -> home screen ready
                u.put("total", now - t0);
                e.putString("perfUpdate", u.toString()).putBoolean("otaPending", false).remove("otaT1");
                if (t1 > 0) {                                    // split "install+compile" using Android's own log, off the UI path
                    final long a = t0, b = t1; final String base = u.toString();
                    new Thread(new Runnable() { public void run() { installBreakdown(a, b, base); }}).start();
                }
            }
            e.apply();                 // perf log only: no need to block the page on a disk write
        } catch (Exception ignored) {}
    }

    /**
     * After a self-update: reads Android's log (allowed because Hub Home is system-signed) to split
     * "install+compile" into: before compiling (copy, checks), compiling (dex2oat), after (swap + restart signal).
     * Saves "pre"/"dex"/"post" (ms) into perfUpdate. Leaves things as they were if the log doesn't have it.
     */
    private void installBreakdown(long t0, long t1, String base) {
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            java.lang.Process lp = Runtime.getRuntime().exec(new String[]{ "logcat", "-d", "-v", "time" });
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(lp.getInputStream()));
            String me = getPackageName(), line;
            long parse = -1, parsed = -1, swap = -1;
            // Android's own install steps (PackageManager), then every app it starts while announcing the change
            java.util.regex.Pattern startP = java.util.regex.Pattern.compile("Start proc \\d+:([^/ ]+)/\\S+ for (.+)$");
            java.util.LinkedHashMap<String, String> woke = new java.util.LinkedHashMap<String, String>();
            java.util.ArrayList<String[]> starts = new java.util.ArrayList<String[]>();   // {time, name, reason}
            while ((line = r.readLine()) != null) {
                long t = logTime(line);
                if (t < t0 - 2000 || t > t1 + 500) continue;                // only this update
                if (line.contains(me)) {
                    if (parse < 0 && line.contains("Start parsing apk")) parse = t;
                    else if (parsed < 0 && line.contains("Parsing done for apk")) parsed = t;
                    else if (swap < 0 && line.contains("Renaming") ) swap = t;
                }
                if (t <= t1 && line.contains("Start proc")) {
                    java.util.regex.Matcher m = startP.matcher(line);
                    if (m.find()) {
                        String why = m.group(2).startsWith("content provider") ? "provider" : m.group(2).split(" ")[0];
                        starts.add(new String[]{ String.valueOf(t), m.group(1), why });
                    }
                }
            }
            r.close(); lp.destroy();
            org.json.JSONObject u = new org.json.JSONObject(base);
            u.remove("log");
            if (parse > 0 && parsed >= parse && swap >= parsed) {
                u.put("pre", parse - t0);                 // hand-off -> Android starts reading the new APK (copy)
                u.put("dex", swap - parse);               // read + compile + checks, until the new version is put in place
                u.put("post", Math.max(0, t1 - swap));    // Android announcing "an app changed" to every listening app
            } else u.put("pre", -2);
            for (String[] st : starts) {
                long t = Long.parseLong(st[0]);
                if (swap > 0 && t < swap) continue;      // only the wait after the swap
                if (st[1].equals(me) || woke.containsKey(st[1])) continue;
                woke.put(st[1], String.format(java.util.Locale.US, "%s (%+.1fs, %s)", st[1], (t - t0) / 1000.0, st[2]));
            }
            StringBuilder sb = new StringBuilder();
            sb.append(woke.size()).append(woke.size() == 1 ? " app" : " apps").append(" started while Android announced the update");
            int i = 0;
            for (String w : woke.values()) { if (i++ >= 20) { sb.append("\n...and ").append(woke.size() - 20).append(" more"); break; } sb.append("\n").append(w); }
            u.put("woke", sb.toString());
            updater.prefs().edit().putString("perfUpdate", u.toString()).apply();
        } catch (Exception e) {
            try {
                org.json.JSONObject u = new org.json.JSONObject(base);
                u.put("pre", -2); u.put("woke", "log read failed: " + e);
                updater.prefs().edit().putString("perfUpdate", u.toString()).apply();
            } catch (Exception ignored) {}
        }
    }
    /** "12-14 05:40:01.123 ..." (logcat -v time, local time, no year) -> epoch ms, or -1. */
    private static long logTime(String line) {
        try {
            if (line.length() < 18 || line.charAt(2) != '-' || line.charAt(5) != ' ') return -1;
            java.util.Calendar k = java.util.Calendar.getInstance();
            int y = k.get(java.util.Calendar.YEAR);
            k.set(y, Integer.parseInt(line.substring(0, 2)) - 1, Integer.parseInt(line.substring(3, 5)),
                  Integer.parseInt(line.substring(6, 8)), Integer.parseInt(line.substring(9, 11)), Integer.parseInt(line.substring(12, 14)));
            k.set(java.util.Calendar.MILLISECOND, Integer.parseInt(line.substring(15, 18)));
            long t = k.getTimeInMillis();
            if (t > System.currentTimeMillis() + 86400000L) { k.add(java.util.Calendar.YEAR, -1); t = k.getTimeInMillis(); }   // New Year's Eve
            return t;
        } catch (Exception e) { return -1; }
    }

    // ---- UI loading with automatic rollback ----
    // A downloaded (signed, hash-checked) UI replaces the built-in index.html only if it was made
    // for this exact APK version. If it doesn't call Android.uiOk() within 10 s, or failed to on
    // the last 2 launches, we delete it and fall back to the built-in UI.
    private volatile boolean uiOk;
    private String uiNote = "";

    private void loadUi() {
        uiOk = false;
        SharedPreferences sp = updater.prefs();
        final File f = updater.uiFile();
        final int rev = updater.uiRev();
        if (rev <= 0) {
            if (f.exists()) f.delete();      // left over from an older APK: built-in is newer
            web.loadUrl("file:///android_asset/index.html");
            return;
        }
        int boots = sp.getInt("uiBoots", 0);
        String html = null;
        if (boots < 2 && f.exists()) { try { html = readFile(f); } catch (Exception ignored) {} }
        if (html == null) { rollbackUi(rev, "UI r" + rev + " didn't start, rolled back to built-in"); return; }
        sp.edit().putInt("uiBoots", boots + 1).commit();
        web.loadDataWithBaseURL("file:///android_asset/", html, "text/html", "utf-8", null);
        web.postDelayed(new Runnable(){ public void run(){
            if (!uiOk && updater.uiRev() == rev) rollbackUi(rev, "UI r" + rev + " didn't load, rolled back to built-in");
        }}, 10000);
    }

    private void rollbackUi(int rev, String note) {
        updater.uiFile().delete();
        updater.prefs().edit().putInt("uiRev", 0).putInt("uiBoots", 0)
            .putString("uiBadKey", updater.installedCode() + ":" + rev).commit();
        uiNote = note;
        uiOk = false;
        web.loadUrl("file:///android_asset/index.html");
    }

    private static String readFile(File f) throws Exception {
        long len = f.length();
        if (len <= 0) return "";
        if (len > 32L * 1024 * 1024) throw new java.io.IOException("too big: " + f);
        byte[] b = new byte[(int) len];
        java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(f));
        try { in.readFully(b); } finally { in.close(); }
        return new String(b, "UTF-8");
    }

    // Stop all WebView JS/animation while Hub Home is in the background
    // (e.g. behind Android Auto) so the Matrix rain costs zero CPU there.
    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        if (web != null) web.removeCallbacks(briSave);
        try { unregisterReceiver(wifiWatch); } catch (Exception ignored) {}
        saveBrightness();                       // left mid-drag: still save where the slider ended
        Beat.stop();                            // DJ cat beat finder: never runs behind another app
        if (rain != null) { rain.stopRain(); rain.onPause(); }   // native rain never runs behind another app
        if (web != null) {
            web.loadUrl("javascript:window.hubPause&&window.hubPause()");
            web.onPause();
            web.pauseTimers();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        clearWindowBrightness();
        // Wi-Fi chip: Android tells us when the connection changes (only while we're in front)
        try { registerReceiver(wifiWatch, new android.content.IntentFilter(android.net.ConnectivityManager.CONNECTIVITY_ACTION)); } catch (Exception ignored) {}
        if (rain != null) rain.onResume();      // the page restarts it (hubResume -> MX.start)
        if (web != null) {
            web.resumeTimers();
            web.onResume();
            web.loadUrl("javascript:window.hubResume&&window.hubResume()");
        }
    }

    // ---- home-screen behaviour (only matters if the user picked Hub Home as their home app) ----
    /** Home pressed while we're already up: close whatever's open and go to page 1. Never reloads. */
    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (web != null && i != null && i.hasCategory(Intent.CATEGORY_HOME)) {
            web.evaluateJavascript("window.hubHome&&window.hubHome()", null);
        }
    }

    /** Back closes Settings / the chill screen. As the home screen it never closes Hub Home itself. */
    @Override
    public void onBackPressed() {
        if (web == null) { super.onBackPressed(); return; }
        web.evaluateJavascript("window.hubBack?String(window.hubBack()):'false'", new android.webkit.ValueCallback<String>() {
            public void onReceiveValue(String v) {
                if (v != null && v.contains("true")) return;                  // the page handled it
                if (!isDefaultHome()) MainActivity.super.onBackPressed();      // normal app: back = leave
            }
        });
    }

    private boolean isDefaultHome() {
        try {
            Intent h = new Intent(Intent.ACTION_MAIN); h.addCategory(Intent.CATEGORY_HOME);
            ResolveInfo r = getPackageManager().resolveActivity(h, PackageManager.MATCH_DEFAULT_ONLY);
            return r != null && r.activityInfo != null && getPackageName().equals(r.activityInfo.packageName);
        } catch (Exception e) { return false; }
    }

    @Override
    public void onWindowFocusChanged(boolean f) {
        super.onWindowFocusChanged(f);
        if (f) immersive();
        if (f && resumed) ensureLogicService();   // resumed + focused = Hub really in front; one try per activity instance
    }

    // ---- ATOTO LogicService recovery (decisions + reasons: LogicPolicy) ----
    private boolean resumed;
    private final LogicPolicy.Once logicOnce = new LogicPolicy.Once();

    private void ensureLogicService() {
        int r = logicOnce.run(new LogicPolicy.Env() {
            public boolean hubInFront() { return resumed && hasWindowFocus() && isDefaultHome(); }
            public String self() { return getPackageName(); }
            public java.util.List<String> runningServices() {
                java.util.List<android.app.ActivityManager.RunningServiceInfo> rs =
                    ((android.app.ActivityManager) getSystemService(Context.ACTIVITY_SERVICE)).getRunningServices(500);
                if (rs == null) return null;
                java.util.List<String> out = new java.util.ArrayList<String>();
                for (android.app.ActivityManager.RunningServiceInfo si : rs)
                    if (si != null && si.service != null) out.add(si.service.getPackageName() + "/" + si.service.getClassName());
                return out;
            }
            public String resolvedService() {
                ResolveInfo ri = getPackageManager().resolveService(new Intent(LogicPolicy.ACTION).setPackage(LogicPolicy.PKG), 0);
                return ri == null || ri.serviceInfo == null ? null : ri.serviceInfo.packageName + "/" + ri.serviceInfo.name;
            }
            public boolean start(String action, String pkg) {
                return startService(new Intent(action).setPackage(pkg)) != null;   // no extras, on purpose
            }
        });
        if (r == LogicPolicy.REPEAT) return;
        try {   // diagnostics like the perf log: last outcome in the "ota" prefs (readable over ADB)
            getSharedPreferences("ota", MODE_PRIVATE).edit()
                .putString("logicChk", System.currentTimeMillis() + "|" + LogicPolicy.name(r)).apply();
        } catch (Exception ignored) {}
    }

    private void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_FULLSCREEN
            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    private String wpPath() { return new File(getFilesDir(), "wallpaper.jpg").getAbsolutePath(); }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == RC_WALLPAPER && res == RESULT_OK && data != null && data.getData() != null) {
            final Uri src = data.getData();
            new Thread(new Runnable() { public void run() {
                String err = copyWallpaper(src);
                final String js = err == null
                    ? "window.onWallpaperChanged('file://" + wpPath() + "?t=" + System.currentTimeMillis() + "')"
                    : "window.onWallpaperError&&window.onWallpaperError('" + err + "')";
                web.post(new Runnable(){ public void run(){ web.evaluateJavascript(js, null); }});
            }}).start();
        }
    }

    static final long MAX_WALLPAPER = 25L * 1024 * 1024;   // bigger pictures: shrink them first

    /** Copies the picked image to wallpaper.jpg. Returns null when done, or a short reason. Never breaks the current one. */
    private String copyWallpaper(Uri src) {
        File tmp = new File(wpPath() + ".tmp");
        InputStream in = null; FileOutputStream out = null;
        try {
            in = getContentResolver().openInputStream(src);
            if (in == null) return "Couldn't open that picture";
            out = new FileOutputStream(tmp);
            byte[] buf = new byte[8192]; int n; long total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > MAX_WALLPAPER) return "That picture is over 25 MB. Shrink it first, then pick it again";
                out.write(buf, 0, n);
            }
            out.close(); out = null;
            File dst = new File(wpPath());
            if (!tmp.renameTo(dst)) { dst.delete(); if (!tmp.renameTo(dst)) return "Couldn't save that picture"; }
            return null;
        } catch (Exception e) {
            return "Couldn't read that picture";
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) {}
            try { if (out != null) out.close(); } catch (Exception ignored) {}
            if (tmp.exists()) tmp.delete();
        }
    }

    // ---------------- JS bridge ----------------
    class Bridge {

        /** Restart the page the same way every launch loads it (built-in or downloaded page, with the 10 s rollback).
         *  Used instead of location.reload(), which isn't proven safe on a downloaded page. */
        @JavascriptInterface public void reloadUi() { runOnUiThread(new Runnable(){ public void run(){ loadUi(); }}); }

        // native rain (Dev test switch); the page's MX object routes here when the switch is on
        @JavascriptInterface public boolean rainAvail() { return true; }
        @JavascriptInterface public void rainShow(final boolean on) { runOnUiThread(new Runnable(){ public void run(){ MainActivity.this.rainShow(on); }}); }   // MainActivity's, not this bridge method (that recursed)
        @JavascriptInterface public void rainStart() { runOnUiThread(new Runnable(){ public void run(){ if (rain != null) rain.startRain(); }}); }
        @JavascriptInterface public void rainStop() { runOnUiThread(new Runnable(){ public void run(){ if (rain != null) rain.stopRain(); }}); }
        @JavascriptInterface public void rainColor(final String c) { runOnUiThread(new Runnable(){ public void run(){ rainCol = c; if (rain != null) rain.setColor(c); }}); }
        @JavascriptInterface public void rainRate(final int f) { runOnUiThread(new Runnable(){ public void run(){ rainFr = f; if (rain != null) rain.setRate(f); }}); }
        @JavascriptInterface public void rainSpeed(final float sp) { runOnUiThread(new Runnable(){ public void run(){ rainSp = sp; if (rain != null) rain.setSpeed(sp); }}); }
        @JavascriptInterface public void rainFps(final boolean on) {
            runOnUiThread(new Runnable(){ public void run(){ if (rain != null) rain.setFps(on, new Rain.Fps(){ public void report(final int f){
                web.post(new Runnable(){ public void run(){ web.evaluateJavascript("window.onRainFps&&window.onRainFps(" + f + ")", null); }}); }}); }});
        }

        /** DJ cat: start the beat finder. Asks once for the audio-level permission; false until granted. */
        @JavascriptInterface
        public boolean beatStart() {
            if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                if (!"1".equals(prefs.getString("beatAsked", ""))) {
                    prefs.edit().putString("beatAsked", "1").apply();
                    runOnUiThread(new Runnable(){ public void run(){ requestPermissions(new String[]{ android.Manifest.permission.RECORD_AUDIO }, 42); }});
                }
                return false;
            }
            return Beat.start();
        }

        @JavascriptInterface
        public void beatStop() { Beat.stop(); }

        /** "period,lastOnset" in ms (period 0 = no steady beat yet). */
        @JavascriptInterface
        public String beat() { return Beat.state(); }

        @JavascriptInterface
        public String listAllApps() { return buildAllApps(); }

        /**
         * Startup path: returns the saved app list instantly, then re-checks in the background and
         * tells the page (window.onAppsChanged) only if something was installed/removed/renamed.
         * No saved list yet (first run) = build it now, like listAllApps.
         */
        @JavascriptInterface
        public String listAllAppsFast() {
            long pt = System.currentTimeMillis();
            final File f = new File(getFilesDir(), "apps.json");
            String cached = null;
            if (f.length() > 2) { try { cached = readFile(f); } catch (Exception ignored) {} }
            if (cached != null && cached.startsWith("[") && cached.endsWith("]")) {
                final String old = cached;
                new Thread(new Runnable() { public void run() {
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                    try { Thread.sleep(2000); } catch (InterruptedException ignored) {}   // let startup finish first
                    String fresh = buildAllApps();
                    if (!fresh.equals(old)) {
                        writeAtomic(f, fresh);
                        web.post(new Runnable(){ public void run(){
                            web.evaluateJavascript("window.onAppsChanged&&window.onAppsChanged()", null);
                        }});
                    }
                }}).start();
                msFast = System.currentTimeMillis() - pt;
                return cached;
            }
            String fresh = buildAllApps();
            writeAtomic(f, fresh);
            return fresh;
        }
        // ---- Car tab ----
        @JavascriptInterface public int getBrightness() { return Car.systemBrightness(MainActivity.this); }
        /** Re-apply day/night brightness after a Car-tab change (on=false: night dimming was just switched off). */
        @JavascriptInterface public void carApply(boolean nightOn) {
            if (nightOn) Car.applyBrightness(MainActivity.this); else Car.restoreDay(MainActivity.this);
        }
        @JavascriptInterface public String wakeTime() { return String.valueOf(Car.wakeTime(MainActivity.this)); }
        /** Dev tab test: run exactly what the ignition-on broadcast runs. */
        @JavascriptInterface public void simWake() { Car.onWake(MainActivity.this); }
        /** Wi-Fi chip: connected to Wi-Fi right now? */
        @JavascriptInterface public boolean wifiOn() { return wifiConnected(); }
        /** Wi-Fi chip held 2.5 s: Android's Wi-Fi settings. */
        @JavascriptInterface public void openWifi() {
            runOnUiThread(new Runnable(){ public void run(){
                try { startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception ignored) {}
            }});
        }
        /**
         * Dev tab "Background extras": apps that slow updates down and aren't needed on this radio.
         * Only ADUPS (com.adups.*) and Google Partner Setup can ever be switched here. Off = Android's
         * own "Disable" (reversible, nothing is deleted).
         */
        @JavascriptInterface public String listExtras() {
            org.json.JSONArray a = new org.json.JSONArray();
            try {
                PackageManager pm = getPackageManager();
                for (android.content.pm.ApplicationInfo ai : pm.getInstalledApplications(PackageManager.GET_DISABLED_COMPONENTS)) {
                    if (!isExtra(ai.packageName)) continue;
                    int st = pm.getApplicationEnabledSetting(ai.packageName);
                    boolean on = st == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT ? ai.enabled
                               : st == PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
                    org.json.JSONObject o = new org.json.JSONObject();
                    o.put("pkg", ai.packageName); o.put("label", String.valueOf(ai.loadLabel(pm))); o.put("on", on);
                    a.put(o);
                }
                // De-Google stage 3: one switch for the whole Google services core (they only make sense as a set)
                if (installed(pm, GMS_GROUP[0])) {
                    org.json.JSONObject o = new org.json.JSONObject();
                    o.put("pkg", GMS_KEY); o.put("label", "Google services (Play services + framework, 6 parts)");
                    o.put("on", isOn(pm, GMS_GROUP[0]));
                    a.put(o);
                }
            } catch (Exception ignored) {}
            return a.toString();
        }
        /** Returns the new state (true = on), or the unchanged state if it couldn't switch. */
        @JavascriptInterface public boolean setExtra(String pkg, boolean on) {
            if (GMS_KEY.equals(pkg)) {
                PackageManager pm = getPackageManager();
                for (String p : GMS_GROUP) {
                    if (!installed(pm, p)) continue;
                    try { pm.setApplicationEnabledSetting(p, on ? PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                                                                : PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER, 0); } catch (Exception ignored) {}
                }
                return isOn(pm, GMS_GROUP[0]);
            }
            if (!isExtra(pkg)) return !on;
            try {
                getPackageManager().setApplicationEnabledSetting(pkg,
                    on ? PackageManager.COMPONENT_ENABLED_STATE_DEFAULT : PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER, 0);
                return getPackageManager().getApplicationEnabledSetting(pkg) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER;
            } catch (Exception e) { return !on; }
        }
        @JavascriptInterface public int volMax() { return Car.volumeMax(MainActivity.this); }
        /** Dev tab: {"up": ms since boot, "temp": chip degrees C or -1}. */
        @JavascriptInterface public String sysInfo() {
            return "{\"up\":" + android.os.SystemClock.elapsedRealtime() + ",\"temp\":" + Car.chipTemp() + "}";
        }

        /** Dev tab: system RAM in MB, {"avail":..,"total":..,"low":bool}. */
        @JavascriptInterface
        public String memInfo() {
            try {
                android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
                android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                return "{\"avail\":" + (mi.availMem >> 20) + ",\"total\":" + (mi.totalMem >> 20) + ",\"low\":" + mi.lowMemory + "}";
            } catch (Exception e) { return "{}"; }
        }

        /** Long-press on a tile: Android's "App info" page for that app. */
        @JavascriptInterface
        public void appInfo(String id) {
            final String pkg = id == null ? null : (id.indexOf('/') > 0 ? id.substring(0, id.indexOf('/')) : id);
            if (pkg == null || !pkg.matches("[A-Za-z0-9_.]{1,200}")) return;
            runOnUiThread(new Runnable(){ public void run(){
                try {
                    Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null));
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                } catch (Exception ignored) {}
            }});
        }

        @JavascriptInterface
        public void launch(final String pkg) {
            runOnUiThread(new Runnable(){ public void run(){
                try {
                    Intent i;
                    int slash = pkg.indexOf('/');
                    if (slash > 0) {                                   // a specific icon: "package/activity"
                        i = new Intent(Intent.ACTION_MAIN);
                        i.addCategory(Intent.CATEGORY_LAUNCHER);
                        i.setComponent(new android.content.ComponentName(pkg.substring(0, slash), pkg.substring(slash + 1)));
                        i.addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                    } else {
                        i = getPackageManager().getLaunchIntentForPackage(pkg);
                    }
                    if (i != null) { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(i); }
                } catch (Exception e) {}
            }});
        }

        @JavascriptInterface
        public void pickWallpaper() {
            runOnUiThread(new Runnable(){ public void run(){
                try {
                    Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                    i.setType("image/*");
                    startActivityForResult(Intent.createChooser(i, "Wallpaper"), RC_WALLPAPER);
                } catch (Exception e) {}
            }});
        }

        @JavascriptInterface
        public String getWallpaper() {
            File f = new File(wpPath());
            return f.exists() ? ("file://" + f.getAbsolutePath() + "?t=" + f.lastModified()) : "";
        }

        @JavascriptInterface
        public void clearWallpaper() {
            try { new File(wpPath()).delete(); } catch (Exception e) {}
        }

        @JavascriptInterface
        public void setBrightness(int v) {
            if (v < 5) v = 5; if (v > 255) v = 255;
            final int val = v;
            // The screen follows the finger instantly (window brightness); the system setting and the
            // saved day/night level are written once, ~200 ms after the slider stops moving.
            runOnUiThread(new Runnable(){ public void run(){
                try {
                    WindowManager.LayoutParams lp = getWindow().getAttributes();
                    lp.screenBrightness = val / 255f;
                    getWindow().setAttributes(lp);
                } catch (Exception e) {}
                briPending = val;
                web.removeCallbacks(briSave);
                web.postDelayed(briSave, 200);
            }});
        }

        @JavascriptInterface
        public void media(String cmd) {
            int code = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
            if ("next".equals(cmd)) code = KeyEvent.KEYCODE_MEDIA_NEXT;
            else if ("prev".equals(cmd)) code = KeyEvent.KEYCODE_MEDIA_PREVIOUS;
            if (Media.mediaKey(code)) return;          // aimed at the app shown in the bar
            try {
                AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
                am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
            } catch (Exception e) {}
        }

        @JavascriptInterface
        public String nowPlaying() { return Media.nowPlaying(MainActivity.this); }

        @JavascriptInterface
        public String nowArt() { return Media.nowArt(); }

        @JavascriptInterface
        public String getPref(String k) { return prefs.getString(k, ""); }

        @JavascriptInterface
        public void setPref(String k, String v) { prefs.edit().putString(k, v).apply(); }

        // ---- OTA (manual only: nothing runs until the user taps) ----
        @JavascriptInterface
        public String appVersion() {
            int r = updater.uiRev();
            return updater.installedName() + " (" + updater.installedCode() + ")" + (r > 0 ? " UI r" + r : "")
                + (updater.testMode() ? "  [TEST SOURCE: local]" : "");
        }
        /** Dev tab: the Local test server's base URL. */
        @JavascriptInterface
        public String getTestSource() { return updater.testUrl(); }
        /** Returns the saved URL, or "" if rejected. Empty input restores the default. */
        @JavascriptInterface
        public String setTestSource(String url) { return updater.setTestUrl(url); }
        /** The page calls this once it finished starting; stops the rollback watchdog. */
        @JavascriptInterface
        public void uiOk() {
            uiOk = true;
            SharedPreferences sp = updater.prefs();
            if (sp.getInt("uiBoots", 0) != 0) sp.edit().putInt("uiBoots", 0).commit();   // only write when there's something to reset
        }
        /** Like uiOk, plus the page's own timings (JSON). */
        @JavascriptInterface
        public void uiReady(String js) { uiOk(); savePerf(js); }
        /** Dev tab: {"launch":{...},"update":{...}} from the last launch / last self-update. */
        @JavascriptInterface
        public String perfInfo() {
            SharedPreferences o = updater.prefs();
            return "{\"launch\":" + o.getString("perfLaunch", "null") + ",\"update\":" + o.getString("perfUpdate", "null") + "}";
        }
        /** One-time note for the Updates row, e.g. after an automatic rollback. */
        @JavascriptInterface
        public String uiStatus() { String n = uiNote; uiNote = ""; return n; }
        /** Dev tab: switches between GitHub and the Local test server. */
        @JavascriptInterface
        public boolean toggleTestSource() { return updater.toggleTest(); }
        @JavascriptInterface
        public void checkUpdate() { updater.check(); }
        @JavascriptInterface
        public void installUpdate() { updater.install(); }
    }

    // ---------------- app list ----------------
    private volatile long msFast = -1, msLabel, msIcon;
    private volatile int icoHits;

    /** All launchable apps (except us), sorted by name, as JSON with base64 icons. Labels are loaded once. */
    private String buildAllApps() {
        long pt = System.currentTimeMillis();
        PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN, null);
        main.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> all = pm.queryIntentActivities(main, 0);
        final java.util.HashMap<ResolveInfo, String> names = new java.util.HashMap<ResolveInfo, String>();
        List<ResolveInfo> keep = new ArrayList<ResolveInfo>();
        java.util.HashSet<String> seen = new java.util.HashSet<String>();
        long tl = System.currentTimeMillis();
        // One entry per launcher ICON (some apps have two, e.g. Bluetooth + Bluetooth Music).
        // The app's first icon keeps the plain package name as its id, so saved home grids still match;
        // any extra icon gets "package/activity".
        final java.util.HashMap<ResolveInfo, String> ids = new java.util.HashMap<ResolveInfo, String>();
        java.util.HashSet<String> pkgs = new java.util.HashSet<String>();
        for (ResolveInfo ri : all) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(getPackageName())) continue;
            String id = pkgs.add(pkg) ? pkg : pkg + "/" + ri.activityInfo.name;
            if (!seen.add(id)) continue;
            ids.put(ri, id);
            names.put(ri, String.valueOf(ri.loadLabel(pm)));
            keep.add(ri);
        }
        java.util.Collections.sort(keep, new java.util.Comparator<ResolveInfo>() {
            public int compare(ResolveInfo a, ResolveInfo b) { return names.get(a).compareToIgnoreCase(names.get(b)); }
        });
        long ti = System.currentTimeMillis();
        int hits = 0;
        org.json.JSONArray arr = new org.json.JSONArray();
        for (ResolveInfo ri : keep) {
            String[] hit = new String[1];
            String icon = iconCached(ri, pm, hit);
            if (hit[0] != null) hits++;
            try {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("label", names.get(ri)); o.put("pkg", ids.get(ri)); o.put("icon", icon);
                arr.put(o);
            } catch (Exception ignored) {}
        }
        long done = System.currentTimeMillis();
        msLabel = ti - tl; msIcon = done - ti; icoHits = hits;
        msAll = done - pt; nAll = keep.size();
        return arr.toString();
    }

    private static void writeAtomic(File f, String s) {
        try {
            File tmp = new File(f.getPath() + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            out.write(s.getBytes("UTF-8")); out.close();
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f); }
        } catch (Exception ignored) {}
    }

    // ---------------- icon cache ----------------
    // Converting icons to PNG is the slowest part of startup on the MT8127 (~25 ms each), so each
    // icon is converted once and kept in cacheDir/icons, keyed by the app's APK file timestamp:
    // if that app updates, its key changes and the icon is regenerated. Any failure = convert fresh.
    private static final java.util.regex.Pattern UNSAFE = java.util.regex.Pattern.compile("[^A-Za-z0-9._-]");
    private String iconCached(ResolveInfo ri, PackageManager pm, String[] hit) {
        String pkg = ri.activityInfo.packageName;
        String cls = ri.activityInfo.name;
        long stamp = 0;
        try { stamp = new File(ri.activityInfo.applicationInfo.sourceDir).lastModified(); } catch (Exception ignored) {}
        File dir = new File(getCacheDir(), "icons");
        String prefix = UNSAFE.matcher(pkg + "_" + Integer.toHexString(cls.hashCode()) + "_").replaceAll("_");
        String key = prefix + stamp;
        File f = new File(dir, key);
        if (stamp > 0 && f.length() > 0) {
            try { String s = readFile(f); if (s.length() > 0) { hit[0] = "y"; return s; } } catch (Exception ignored) {}
        }
        String b64 = "";
        try { b64 = iconB64(ri.loadIcon(pm)); } catch (Exception e) { return ""; }
        if (stamp > 0 && b64.length() > 0) {
            try {
                dir.mkdirs();
                File[] old = dir.listFiles();
                if (old != null) for (File o : old) if (o.getName().startsWith(prefix)) o.delete();   // drop the stale version
                File tmp = new File(dir, key + ".tmp");
                FileOutputStream out = new FileOutputStream(tmp);
                out.write(b64.getBytes("US-ASCII")); out.close();
                if (!tmp.renameTo(f)) tmp.delete();
            } catch (Exception ignored) {}
        }
        return b64;
    }

    // ---------------- icon helper ----------------
    private static String iconB64(Drawable d) {
        int sz = 96;
        Bitmap bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        d.setBounds(0, 0, sz, sz);
        d.draw(c);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.PNG, 100, bos);
        return Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP);
    }
}
