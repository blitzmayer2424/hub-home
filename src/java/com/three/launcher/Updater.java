package com.three.launcher;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.X509Certificate;
import java.security.spec.X509EncodedKeySpec;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * Manual-only OTA for Hub Home. Nothing runs unless the user taps "Check for updates".
 *
 * Trust model: every update needs a manifest (update.json) signed by OUR private key, which
 * lives only on the laptop. The APK / UI file must then match the SHA-256 and size in that
 * signed manifest. Because all integrity comes from that signature, the transport is NOT
 * trusted: update downloads skip HTTPS certificate checks (old Android 6 root store, wrong
 * radio clock). The worst a network attacker can do is block an update, which they could
 * do anyway; they cannot get anything installed.
 *
 * Two kinds of update:
 *  - APK: full app update (Java changes). Installed silently via PackageInstaller.
 *  - UI:  just index.html (~65 KB), loaded instead of the built-in copy. Rolls back to the
 *         built-in UI automatically if it doesn't report "loaded OK" (see MainActivity).
 */
public final class Updater {

    /** Public half of the laptop's update key (devtools/tools/updatekey/update_public.b64). */
    private static final String PUBKEY =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEIg6dcQLz8sQ0VeDFfbkMmygDJqCmypvo2pcyS3qTMb5Y+KkC5//gKGte+vGEOprNsojVtHU8HCSZw1M4jYZWRg==";

    /** Two independent GitHub paths to the same files. Both are checked; the newest signed manifest wins. */
    private static final String[] SOURCES = {
        "https://github.com/blitzmayer2424/hub-home/releases/latest/download/",
        "https://raw.githubusercontent.com/blitzmayer2424/hub-home/main/ota/"
    };
    /** No built-in "Local" test server: developers enter their own in the Dev tab. Manual switch only. */
    static final String TEST_SOURCE = "";

    private static final int MAX_MANIFEST = 64 * 1024;
    private static final int MAX_FILE = 30 * 1024 * 1024;
    private static final int ATTEMPTS = 3;
    private static final String ACTION_STATUS = "com.three.launcher.OTA_STATUS";

    public interface Report { void send(JSONObject o); }

    private final Context ctx;
    private final Report report;
    private final SharedPreferences sp;
    private JSONObject pending;      // verified manifest of an available update
    private String pendingKind;      // "apk" or "ui"
    private volatile boolean busy;

    Updater(Context ctx, Report report) {
        this.ctx = ctx;
        this.report = report;
        this.sp = ctx.getSharedPreferences("ota", Context.MODE_PRIVATE);
    }

    // ---------------- sources / state ----------------
    boolean testMode() { return sp.getBoolean("test", false); }
    boolean toggleTest() { boolean t = !testMode(); sp.edit().putBoolean("test", t).commit(); return t; }
    String testUrl() { return sp.getString("testUrl", TEST_SOURCE); }
    /** Sets the Local source. Returns the saved URL, or "" if it isn't a plain http(s) base URL. Empty = default. */
    String setTestUrl(String u) {
        u = u == null ? "" : u.trim();
        if (u.length() == 0) { sp.edit().remove("testUrl").commit(); return "cleared"; }
        if (u.length() > 200 || !u.matches("(?i)https?://[A-Za-z0-9.\\-\\[\\]:]+(/[A-Za-z0-9._~\\-/]*)?")) return "";
        if (!u.endsWith("/")) u += "/";
        sp.edit().putString("testUrl", u).commit();
        return u;
    }
    private String[] sources() { return testMode() ? (testUrl().length() > 0 ? new String[]{ testUrl() } : new String[0]) : SOURCES; }
    /** A rolled-back UI is only blocked for the app build it was made for. */
    private boolean uiBlocked(int forApk, int rev) { return (forApk + ":" + rev).equals(sp.getString("uiBadKey", "")); }
    /** Orders manifests: higher versionCode wins, then higher UI rev. */
    private static int newness(JSONObject m) {
        JSONObject ui = m.optJSONObject("ui");
        return m.optInt("versionCode") * 10000 + (ui != null ? Math.min(ui.optInt("rev"), 9999) : 0);
    }

    File uiFile() { return new File(new File(ctx.getFilesDir(), "ui"), "index.html"); }
    /** Rev of the downloaded UI, only if it was built for the APK that's installed now. */
    int uiRev() { return sp.getInt("uiFor", -1) == installedCode() ? sp.getInt("uiRev", 0) : 0; }
    SharedPreferences prefs() { return sp; }

    // ---------------- check ----------------
    void check() {
        if (busy) return;
        busy = true;
        new Thread(new Runnable() { public void run() {
            try {
                pending = null; pendingKind = null;
                JSONObject m = null;
                String lastErr = sources().length == 0 ? "Local source has no address: set one in the Dev tab" : "Couldn't reach the update source";
                // Ask every source (cache-busted, so GitHub's CDN can't hand back a stale copy)
                // and keep the newest manifest that passes the signature + package checks.
                String fresh = "?t=" + System.currentTimeMillis();
                for (String base : sources()) {
                    try {
                        byte[] man = getBytes(base + "update.json" + fresh, MAX_MANIFEST);
                        byte[] sig = getBytes(base + "update.json.sig" + fresh, 4096);
                        if (!verifySig(man, sig)) { lastErr = "Update rejected: bad signature"; continue; }
                        JSONObject cand = new JSONObject(new String(man, "UTF-8"));
                        if (!ctx.getPackageName().equals(cand.optString("package"))) { lastErr = "Update rejected: wrong app"; continue; }
                        if (m == null || newness(cand) > newness(m)) m = cand;
                    } catch (Exception e) {
                        lastErr = "Couldn't reach the update source (" + e.getClass().getSimpleName() + ")";
                    }
                }
                if (m == null) { fail(lastErr); return; }

                int cur = installedCode();
                JSONObject ui = m.optJSONObject("ui");
                JSONObject o = new JSONObject();
                if (m.getInt("versionCode") > cur) {
                    cleanCache(m.getString("sha256"));
                    pending = m; pendingKind = "apk";
                    o.put("notes", m.optString("notes"));
                    o.put("size", m.optLong("size"));
                    send("found", "Update found: v" + m.optString("versionName"), o);
                } else if (ui != null && ui.optInt("forApk") == cur && ui.optInt("rev") > uiRev()
                        && !uiBlocked(cur, ui.optInt("rev"))) {
                    cleanCache(ui.getString("sha256"));
                    pending = m; pendingKind = "ui";
                    o.put("notes", ui.optString("notes"));
                    o.put("size", ui.optLong("size"));
                    send("found", "UI update found: r" + ui.optInt("rev"), o);
                } else {
                    cleanCache(null);
                    send("none", "You're up to date (v" + installedName() + (uiRev() > 0 ? " UI r" + uiRev() : "") + ")", null);
                }
            } catch (Exception e) {
                fail("Check failed (" + e.getClass().getSimpleName() + ")");
            } finally { busy = false; }
        }}).start();
    }

    // ---------------- install ----------------
    void install() {
        if (busy) return;
        final JSONObject m = pending;
        final String kind = pendingKind;
        if (m == null) { fail("Check for updates first"); return; }
        busy = true;
        new Thread(new Runnable() { public void run() {
            try {
                if ("ui".equals(kind)) installUi(m.getJSONObject("ui"));
                else installApk(m);
            } catch (Exception e) {
                fail("Install failed (" + e.getClass().getSimpleName() + ")");
            } finally { busy = false; }
        }}).start();
    }

    private void installApk(JSONObject m) throws Exception {
        File apk = fetchVerified(m.getString("apk"), m.getLong("size"), m.getString("sha256"), "ota.apk");
        if (apk == null) return;
        PackageInfo pi = ctx.getPackageManager().getPackageArchiveInfo(apk.getAbsolutePath(), 0);
        if (pi == null || !ctx.getPackageName().equals(pi.packageName)
                || pi.versionCode != m.getInt("versionCode") || pi.versionCode <= installedCode()) {
            apk.delete();
            fail("Update rejected: APK doesn't match the manifest");
            return;
        }
        send("progress", "Installing... Hub Home will close and reopen", null);
        commit(apk);
    }

    private void installUi(JSONObject ui) throws Exception {
        File f = fetchVerified(ui.getString("file"), ui.getLong("size"), ui.getString("sha256"), "ui.html");
        if (f == null) return;
        File dest = uiFile();
        dest.getParentFile().mkdirs();
        File tmp = new File(dest.getParentFile(), "index.html.new");
        copy(f, tmp);
        f.delete();
        if (!tmp.renameTo(dest)) { dest.delete(); if (!tmp.renameTo(dest)) { fail("Install failed (couldn't save UI)"); return; } }
        sp.edit().putInt("uiFor", installedCode()).putInt("uiRev", ui.getInt("rev")).putInt("uiBoots", 0).commit();
        send("reload", "UI r" + ui.getInt("rev") + " installed, reloading...", null);
    }

    /**
     * Downloads a file named in the signed manifest, resuming and retrying across sources,
     * then checks exact size + SHA-256. Returns the verified file, or null after reporting.
     */
    private File fetchVerified(String name, long size, String sha, String localName) throws Exception {
        if (size <= 0 || size > MAX_FILE) { fail("Update rejected: bad size"); return null; }
        String want = sha.toLowerCase();
        if (!want.matches("[0-9a-f]{64}")) { fail("Update rejected: bad checksum"); return null; }
        File part = new File(ctx.getCacheDir(), localName + "-" + want.substring(0, 16) + ".part");
        String lastErr = "Download incomplete, tap Install to resume";
        String[] src = sources();
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            for (String base : src) {
                send("progress", "Downloading..." + (attempt > 0 ? " (retry " + attempt + ")" : ""), null);
                try {
                    fetchResume(base + name, part, size);
                } catch (Exception e) {
                    lastErr = "Download incomplete, tap Install to resume";
                    continue;
                }
                if (part.length() != size) { lastErr = "Download incomplete, tap Install to resume"; continue; }
                send("progress", "Verifying...", null);
                if (want.equals(sha256(part))) {
                    File done = new File(ctx.getCacheDir(), localName);
                    done.delete();
                    if (!part.renameTo(done)) return part;
                    return done;
                }
                part.delete();               // corrupt or tampered: start clean from the next source
                lastErr = "Update rejected: file doesn't match";
            }
            if (attempt < ATTEMPTS - 1) try { Thread.sleep(2000L * (attempt + 1)); } catch (InterruptedException ignored) {}
        }
        fail(lastErr);
        return null;
    }

    private void commit(File apk) throws Exception {
        PackageInstaller pkgi = ctx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(ctx.getPackageName());
        p.setSize(apk.length());
        int id = pkgi.createSession(p);
        PackageInstaller.Session s = pkgi.openSession(id);
        try {
            InputStream in = new FileInputStream(apk);
            OutputStream out = s.openWrite("hubhome", 0, apk.length());
            byte[] b = new byte[65536]; int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            s.fsync(out);
            in.close(); out.close();
            ctx.getApplicationContext().registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) {
                    int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                    if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                        // Firmware didn't allow a silent install: show Android's own confirm screen.
                        Intent confirm = (Intent) i.getParcelableExtra(Intent.EXTRA_INTENT);
                        if (confirm != null) { confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); c.startActivity(confirm); }
                        send("progress", "Tap Install on the confirm screen", null);
                    } else if (st == PackageInstaller.STATUS_SUCCESS) {
                        send("progress", "Installed", null);
                    } else {
                        String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                        fail("Install refused: " + (msg != null ? msg : ("status " + st)));
                    }
                    try { c.getApplicationContext().unregisterReceiver(this); } catch (Exception ignored) {}
                }
            }, new IntentFilter(ACTION_STATUS));
            PendingIntent pi = PendingIntent.getBroadcast(ctx, id, new Intent(ACTION_STATUS).setPackage(ctx.getPackageName()), 0);
            sp.edit().putLong("otaT0", System.currentTimeMillis()).putBoolean("otaPending", true).commit();  // perf log
            s.commit(pi.getIntentSender());
        } finally { s.close(); }
    }

    // ---------------- network ----------------
    private static SSLSocketFactory relaxed;
    private static final HostnameVerifier ANY_HOST = new HostnameVerifier() {
        public boolean verify(String h, SSLSession s) { return true; }
    };

    /** TLS without certificate checks: integrity comes from our signature, not from TLS. */
    private static synchronized SSLSocketFactory relaxedFactory() throws Exception {
        if (relaxed == null) {
            SSLContext tls = SSLContext.getInstance("TLS");
            tls.init(null, new TrustManager[]{ new X509TrustManager() {
                public void checkClientTrusted(X509Certificate[] c, String a) {}
                public void checkServerTrusted(X509Certificate[] c, String a) {}
                public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            }}, new SecureRandom());
            relaxed = tls.getSocketFactory();
        }
        return relaxed;
    }

    /** Opens a GET, following up to 5 redirects by hand so every hop uses the same TLS settings. */
    private static HttpURLConnection open(String url, long rangeFrom) throws Exception {
        URL u = new URL(url);
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) u.openConnection();
            if (c instanceof HttpsURLConnection) {
                ((HttpsURLConnection) c).setSSLSocketFactory(relaxedFactory());
                ((HttpsURLConnection) c).setHostnameVerifier(ANY_HOST);
            }
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            c.setUseCaches(false);
            c.setRequestProperty("User-Agent", "HubHome-OTA");
            if (rangeFrom > 0) c.setRequestProperty("Range", "bytes=" + rangeFrom + "-");
            int code = c.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new IOException("redirect without location");
                u = new URL(u, loc);
                continue;
            }
            return c;
        }
        throw new IOException("too many redirects");
    }

    private static byte[] getBytes(String url, int max) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            HttpURLConnection c = null;
            try {
                c = open(url, 0);
                if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
                InputStream in = c.getInputStream();
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] b = new byte[8192]; int n;
                while ((n = in.read(b)) > 0) { bos.write(b, 0, n); if (bos.size() > max) throw new IOException("too big"); }
                return bos.toByteArray();
            } catch (Exception e) {
                last = e;
            } finally { if (c != null) c.disconnect(); }
        }
        throw last;
    }

    /** Appends to `part` from where it left off (HTTP Range), never past `size` bytes. */
    private static void fetchResume(String url, File part, long size) throws Exception {
        long have = part.exists() ? part.length() : 0;
        if (have > size) { part.delete(); have = 0; }
        if (have == size) return;
        HttpURLConnection c = open(url, have);
        try {
            int code = c.getResponseCode();
            boolean append;
            if (code == 206 && have > 0) append = true;
            else if (code == 200) { append = false; have = 0; }
            else throw new IOException("HTTP " + code);
            InputStream in = c.getInputStream();
            FileOutputStream out = new FileOutputStream(part, append);
            try {
                byte[] b = new byte[65536]; int n;
                long total = have;
                while ((n = in.read(b)) > 0) {
                    if (total + n > size) throw new IOException("too big");
                    out.write(b, 0, n);
                    total += n;
                }
            } finally { out.close(); }
        } finally { c.disconnect(); }
    }

    // ---------------- helpers ----------------
    /** Deletes old update downloads, except a partial one for the update still on offer (so it can resume). */
    private void cleanCache(String keepSha) {
        String keep = keepSha == null || keepSha.length() < 16 ? null : keepSha.toLowerCase().substring(0, 16);
        File[] fs = ctx.getCacheDir().listFiles();
        if (fs == null) return;
        for (File f : fs) {
            String n = f.getName();
            if (!(n.startsWith("ota.apk") || n.startsWith("ui.html"))) continue;
            if (keep != null && n.endsWith(keep + ".part")) continue;
            f.delete();
        }
    }

    private static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        InputStream in = new FileInputStream(f);
        try {
            byte[] b = new byte[65536]; int n;
            while ((n = in.read(b)) > 0) md.update(b, 0, n);
        } finally { in.close(); }
        StringBuilder sb = new StringBuilder();
        for (byte x : md.digest()) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    private static void copy(File a, File b) throws Exception {
        InputStream in = new FileInputStream(a);
        OutputStream out = new FileOutputStream(b);
        try {
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } finally { in.close(); out.close(); }
    }

    private boolean verifySig(byte[] data, byte[] sigB64) {
        try {
            PublicKey k = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(Base64.decode(PUBKEY, Base64.DEFAULT)));
            Signature s = Signature.getInstance("SHA256withECDSA");
            s.initVerify(k);
            s.update(data);
            return s.verify(Base64.decode(new String(sigB64, "US-ASCII").trim(), Base64.DEFAULT));
        } catch (Exception e) { return false; }
    }

    // The installed version can't change while this process runs (an APK update restarts the app),
    // so ask Android once instead of on every call.
    private volatile android.content.pm.PackageInfo self;
    private android.content.pm.PackageInfo self() {
        android.content.pm.PackageInfo p = self;
        if (p == null) {
            try { p = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0); self = p; } catch (Exception e) { return null; }
        }
        return p;
    }

    int installedCode() { android.content.pm.PackageInfo p = self(); return p == null ? 0 : p.versionCode; }

    String installedName() { android.content.pm.PackageInfo p = self(); return p == null ? "?" : p.versionName; }

    private void fail(String msg) { send("error", msg, null); }

    private void send(String state, String msg, JSONObject extra) {
        try {
            JSONObject o = extra != null ? extra : new JSONObject();
            o.put("state", state);
            o.put("msg", msg);
            report.send(o);
        } catch (Exception ignored) {}
    }
}
