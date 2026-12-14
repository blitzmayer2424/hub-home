package com.three.launcher;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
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

    // Preferred order; installed ones appear first, rest fill remaining slots.
    private static final String[] PINNED = {
        "com.andrerinas.headunitrevived",
        "com.spotify.music",
        "com.zhonghong.zhbt",
        "com.mediatek.filemanager",
        "com.claude.simplehub",
        "android.settings"
    };

    // ---- perf log (Dev tab > Performance): wall-clock ms so update steps compare across restarts ----
    private long tCreate, tWeb, tLoad, tPage, msAll, msApps;
    private int nAll, nIcons;

    @Override
    protected void onCreate(Bundle b) {
        tCreate = System.currentTimeMillis();
        super.onCreate(b);
        prefs = getSharedPreferences("cfg", MODE_PRIVATE);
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
        setContentView(web);
        immersive();
        tLoad = System.currentTimeMillis();
        loadUi();
        // Car tab: clock-based brightness changes while we're open update the slider (and drop our window override)
        Car.listener = new Car.Listener() { public void onBrightness(final int v) {
            if (web != null) web.post(new Runnable(){ public void run(){ clearWindowBrightness(); web.evaluateJavascript("window.onBright&&window.onBright(" + v + ")", null); }});
        }};
        Car.applyBrightness(this);
    }

    @Override
    protected void onDestroy() { Car.listener = null; super.onDestroy(); }

    private void clearWindowBrightness() {
        try {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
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
            l.put("lbl", msLabel); l.put("ico", msIcon); l.put("hit", icoHits); l.put("apps", msApps); l.put("icons", nIcons);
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
            }
            e.commit();
        } catch (Exception ignored) {}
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
        InputStream in = new java.io.FileInputStream(f);
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] b = new byte[65536]; int n;
            while ((n = in.read(b)) > 0) bos.write(b, 0, n);
            return bos.toString("UTF-8");
        } finally { in.close(); }
    }

    // Stop all WebView JS/animation while Hub Home is in the background
    // (e.g. behind Android Auto) so the Matrix rain costs zero CPU there.
    @Override
    protected void onPause() {
        super.onPause();
        if (web != null) {
            web.loadUrl("javascript:window.hubPause&&window.hubPause()");
            web.onPause();
            web.pauseTimers();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        clearWindowBrightness();
        if (web != null) {
            web.resumeTimers();
            web.onResume();
            web.loadUrl("javascript:window.hubResume&&window.hubResume()");
            checkHoss();
        }
    }

    // ---- home-screen behaviour (only matters if the user picked Hub Home as their home app) ----
    /** Home pressed while we're already up: close whatever's open and go to page 1. Never reloads. */
    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (web != null) web.postDelayed(new Runnable(){ public void run(){ checkHoss(); }}, 300);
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

    /** Ignition-on with Hoss enabled while the page is already loaded: play it now (cold starts ask via takeHoss). */
    private void checkHoss() {
        if (web == null || !uiOk || !"1".equals(prefs.getString("hossPending", ""))) return;
        prefs.edit().remove("hossPending").apply();
        web.evaluateJavascript("window.hoss&&window.hoss()", null);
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
            try {
                InputStream in = getContentResolver().openInputStream(data.getData());
                FileOutputStream out = new FileOutputStream(wpPath());
                byte[] buf = new byte[8192]; int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                in.close(); out.close();
                final String uri = "file://" + wpPath() + "?t=" + System.currentTimeMillis();
                web.post(new Runnable(){ public void run(){ web.loadUrl("javascript:window.onWallpaperChanged('" + uri + "')"); }});
            } catch (Exception e) {}
        }
    }

    // ---------------- JS bridge ----------------
    class Bridge {

        @JavascriptInterface
        public String listApps() {
            long pt = System.currentTimeMillis();
            PackageManager pm = getPackageManager();
            Intent main = new Intent(Intent.ACTION_MAIN, null);
            main.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> all = pm.queryIntentActivities(main, 0);
            List<String> order = new ArrayList<String>();
            List<ResolveInfo> chosen = new ArrayList<ResolveInfo>();
            // pinned first
            for (String p : PINNED) {
                for (ResolveInfo ri : all) {
                    if (ri.activityInfo.packageName.equals(p) && !order.contains(p)) {
                        chosen.add(ri); order.add(p); break;
                    }
                }
            }
            // fill rest (skip self + already added)
            for (ResolveInfo ri : all) {
                String p = ri.activityInfo.packageName;
                if (order.contains(p)) continue;
                if (p.equals(getPackageName())) continue;
                chosen.add(ri); order.add(p);
                if (chosen.size() >= 10) break;
            }
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < chosen.size() && i < 10; i++) {
                ResolveInfo ri = chosen.get(i);
                String label = String.valueOf(ri.loadLabel(pm)).replace("\\", " ").replace("\"", "'");
                String pkg = ri.activityInfo.packageName;
                String icon = "";
                icon = iconCached(ri, pm);
                if (i > 0) sb.append(",");
                sb.append("{\"label\":\"").append(label).append("\",\"pkg\":\"").append(pkg)
                  .append("\",\"icon\":\"").append(icon).append("\"}");
            }
            sb.append("]");
            msApps += System.currentTimeMillis() - pt; nIcons += Math.min(chosen.size(), 10);
            return sb.toString();
        }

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
        /** Page start: true once if the car just woke with Hoss enabled. */
        @JavascriptInterface public boolean takeHoss() {
            if (!"1".equals(prefs.getString("hossPending", ""))) return false;
            prefs.edit().remove("hossPending").apply();
            return true;
        }
        // ---- Car tab ----
        @JavascriptInterface public int getBrightness() { return Car.systemBrightness(MainActivity.this); }
        /** Re-apply day/night brightness after a Car-tab change (on=false: night dimming was just switched off). */
        @JavascriptInterface public void carApply(boolean nightOn) {
            if (nightOn) Car.applyBrightness(MainActivity.this); else Car.restoreDay(MainActivity.this);
        }
        @JavascriptInterface public String wakeTime() { return String.valueOf(Car.wakeTime(MainActivity.this)); }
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
            Car.rememberSlider(MainActivity.this, val);
            try {
                Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, val);
            } catch (Exception e) {}
            runOnUiThread(new Runnable(){ public void run(){
                try {
                    WindowManager.LayoutParams lp = getWindow().getAttributes();
                    lp.screenBrightness = val / 255f;
                    getWindow().setAttributes(lp);
                } catch (Exception e) {}
            }});
        }

        @JavascriptInterface
        public void media(String cmd) {
            int code = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
            if ("next".equals(cmd)) code = KeyEvent.KEYCODE_MEDIA_NEXT;
            else if ("prev".equals(cmd)) code = KeyEvent.KEYCODE_MEDIA_PREVIOUS;
            try {
                AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
                am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
            } catch (Exception e) {}
        }

        @JavascriptInterface
        public String nowPlaying() { return Mcu.nowPlaying(MainActivity.this); }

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
        public void uiOk() { uiOk = true; updater.prefs().edit().putInt("uiBoots", 0).commit(); }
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

        // ---- MCU best-effort (reflection) ----
        @JavascriptInterface
        public String mcuStatus() { return Mcu.status(); }
        @JavascriptInterface
        public void setLightColor(int c) { Mcu.setLightColor(c); }
        @JavascriptInterface
        public void setSource(int n) { Mcu.setSource(n); }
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

    // ---------------- icon cache ----------------    // Converting icons to PNG is the slowest part of startup on the MT8127 (~25 ms each), so each
    // icon is converted once and kept in cacheDir/icons, keyed by the app's APK file timestamp:
    // if that app updates, its key changes and the icon is regenerated. Any failure = convert fresh.
    private String iconCached(ResolveInfo ri, PackageManager pm) { return iconCached(ri, pm, new String[1]); }
    private String iconCached(ResolveInfo ri, PackageManager pm, String[] hit) {
        String pkg = ri.activityInfo.packageName;
        String cls = ri.activityInfo.name;
        long stamp = 0;
        try { stamp = new File(ri.activityInfo.applicationInfo.sourceDir).lastModified(); } catch (Exception ignored) {}
        File dir = new File(getCacheDir(), "icons");
        String key = (pkg + "_" + Integer.toHexString(cls.hashCode()) + "_" + stamp).replaceAll("[^A-Za-z0-9._-]", "_");
        File f = new File(dir, key);
        if (stamp > 0 && f.length() > 0) {
            try { String s = readFile(f); if (s.length() > 0) { hit[0] = "y"; return s; } } catch (Exception ignored) {}
        }
        String b64 = "";
        try { b64 = iconB64(ri.loadIcon(pm)); } catch (Exception e) { return ""; }
        if (stamp > 0 && b64.length() > 0) {
            try {
                dir.mkdirs();
                String prefix = (pkg + "_" + Integer.toHexString(cls.hashCode()) + "_").replaceAll("[^A-Za-z0-9._-]", "_");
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
