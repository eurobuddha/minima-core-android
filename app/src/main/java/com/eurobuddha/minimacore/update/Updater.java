package com.eurobuddha.minimacore.update;

import static com.eurobuddha.minimacore.i18n.R.string.*;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Handler;
import android.os.Looper;

import com.eurobuddha.minimacore.i18n.Language;
import com.eurobuddha.minimacore.utils.logger;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The bear's own update (2.2.140): reads the store catalogue at most every 6 hours while the app is open (and on the
 * user's "Check for updates"), remembers the offer, downloads only when the user taps, verifies sha256 + size and the
 * archive itself (this package, this versionCode, the Minima Family key), then hands it to {@link Installer}.
 * The behaviour follows minimaCore Desktop's main/updater.js: an automatic check that fails is never shown to the user,
 * every hop is https to a known host ({@link UpdateCheck#urlAllowed}), and a row without a sha256 is no update at all.
 *
 * State is application-wide (like PandaApps' Downloads): a download outlives the dialog that started it. Listeners are
 * called on the main thread.
 */
public final class Updater {
    private Updater() {}

    public interface Listener { void onUpdateChanged(); }

    /** Every app we publish is signed with this certificate (same constant as apks/pandaapps PackageUtil). */
    static final String FAMILY_CERT_SHA256 = "eca1383c9d27683a281fbe6355356267877dc2dd14d963d7cc289ca0700e517f";
    private static final String PREFS = "app_update";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    private static boolean checking, downloading, copying;   // copying: the APK is being written into the install session
    private static volatile boolean cancelled;
    private static int percent = -1;
    private static File ready;                 // verified APK, waiting for the restart confirmation
    private static UpdateCheck.Row readyFor;   // the row that APK was verified against
    private static CharSequence error;         // last download/install failure, shown once
    private static int sessionId = -1;
    private static int earlyId = -1;             // a session that ended before install() had recorded its id
    private static CharSequence earlyError;

    public static void addListener(Listener l) { LISTENERS.addIfAbsent(l); }
    public static void removeListener(Listener l) { LISTENERS.remove(l); }
    private static void changed() { MAIN.post(() -> { for (Listener l : LISTENERS) l.onUpdateChanged(); }); }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    public static long installedCode(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.getLongVersionCode();
        } catch (PackageManager.NameNotFoundException impossible) { return Long.MAX_VALUE; }   // never offer blind
    }

    public static String installedName(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException impossible) { return ""; }
    }

    /** The remembered offer, or null - re-checked against what is installed NOW, so an installed update stops showing. */
    public static synchronized UpdateCheck.Row offer(Context c) {
        SharedPreferences p = prefs(c);
        long code = p.getLong("versionCode", 0);
        if (code <= installedCode(c)) return null;
        String feed = p.getString("row", null);
        UpdateCheck.Row row = feed == null ? null : UpdateCheck.pick(feed, c.getPackageName(), installedCode(c));
        return row != null && row.versionCode == code ? row : null;
    }

    public static synchronized boolean downloading() { return downloading; }
    public static synchronized int percent() { return percent; }
    public static synchronized boolean installing() { return copying || sessionId >= 0; }
    /** The verified APK's row, when one is waiting for the user's restart confirmation. */
    public static synchronized UpdateCheck.Row readyRow() { return ready != null && ready.isFile() ? readyFor : null; }
    /** The last failure, once (the UI shows it and it is gone). */
    public static synchronized CharSequence takeError() { CharSequence e = error; error = null; return e; }

    /** The automatic check: at most every 6 hours (a clock moved backwards counts as due), silent on failure. */
    public static void checkIfDue(Context c) {
        long last = prefs(c).getLong("checkedAt", 0), now = System.currentTimeMillis();
        if (now - last >= UpdateCheck.CHECK_EVERY_MS || last > now) check(c, null);
    }

    /** Read the catalogue in the background. {@code done} (main thread, may be null) gets true when the catalogue was read -
     *  the automatic check passes null, so its failure goes only to the log. */
    public static void check(Context any, java.util.function.Consumer<Boolean> done) {
        Context c = any.getApplicationContext();
        synchronized (Updater.class) {
            if (checking) { if (done != null) MAIN.post(() -> done.accept(false)); return; }
            checking = true;
        }
        new Thread(() -> {
            boolean ok = false;
            try {
                String feed = new String(fetch(UpdateCheck.FEED), StandardCharsets.UTF_8);
                UpdateCheck.Row row = UpdateCheck.pick(feed, c.getPackageName(), installedCode(c));
                // Only the chosen row is kept (as a one-row feed, re-validated by the same rules on every read).
                String keep = row == null ? null : "{\"apps\":[" + rowJson(feed, row) + "]}";
                prefs(c).edit().putLong("checkedAt", System.currentTimeMillis())
                        .putLong("versionCode", row == null ? 0 : row.versionCode).putString("row", keep).apply();
                ok = true;
            } catch (Exception e) {
                logger.log("Update check failed: " + e);
            } finally {
                synchronized (Updater.class) { checking = false; }
            }
            final boolean result = ok;
            if (done != null) MAIN.post(() -> done.accept(result));
            changed();
        }, "update-check").start();
    }

    /** The catalogue's own JSON for the chosen row (so a restart re-reads exactly what was offered). */
    private static String rowJson(String feed, UpdateCheck.Row row) throws org.json.JSONException {
        org.json.JSONArray apps = new org.json.JSONObject(feed).getJSONArray("apps");
        for (int i = 0; i < apps.length(); i++) {
            org.json.JSONObject o = apps.optJSONObject(i);
            if (o != null && row.file.equals(o.optString("file")) && o.optLong("versionCode") == row.versionCode) return o.toString();
        }
        throw new org.json.JSONException("chosen row vanished");
    }

    /** Download and verify the offered update. Only ever started by the user's tap. */
    public static void download(Context any, UpdateCheck.Row row) {
        Context c = any.getApplicationContext();
        synchronized (Updater.class) {
            if (downloading || copying || sessionId >= 0) return;
            downloading = true; cancelled = false; percent = 0; error = null;
            discardReady();
        }
        changed();
        new Thread(() -> {
            File dir = new File(c.getCacheDir(), "update");
            File part = new File(dir, c.getPackageName() + "-" + row.versionCode + ".apk.part");
            File done = new File(dir, c.getPackageName() + "-" + row.versionCode + ".apk");
            CharSequence failure = null;
            try {
                deleteAll(dir);
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cache unavailable");
                HttpURLConnection con = open(row.file, "GET", 30_000);
                long total = con.getContentLengthLong(), got = 0;
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                try (InputStream in = con.getInputStream(); FileOutputStream out = new FileOutputStream(part)) {
                    byte[] buf = new byte[65536];
                    int lastPct = -2;
                    for (int n; (n = in.read(buf)) != -1; ) {
                        if (cancelled) throw new InterruptedException();
                        out.write(buf, 0, n); md.update(buf, 0, n); got += n;
                        int pct = total > 0 ? (int) (got * 100 / total) : -1;
                        if (pct != lastPct) { lastPct = pct; synchronized (Updater.class) { percent = pct; } changed(); }
                    }
                    out.getFD().sync();
                } finally { con.disconnect(); }
                String why = UpdateCheck.verify(row, UpdateCheck.hex(md.digest()), got, total);
                if (why != null) failure = Language.msg("sha256".equals(why) ? l10n_update_error_hash : l10n_update_error_size);
                else if ((failure = archiveProblem(c, part, row)) == null && !part.renameTo(done))
                    failure = Language.msg(l10n_update_error_download, "rename");
            } catch (InterruptedException stop) {
                failure = Language.msg(l10n_update_download_cancelled);
            } catch (Exception e) {
                failure = Language.msg(l10n_update_error_download, e.getMessage() == null ? e.toString() : e.getMessage());
            }
            if (failure != null) { deleteAll(dir); logger.log("Update download failed: " + failure); }
            synchronized (Updater.class) {
                downloading = false; percent = -1;
                if (failure == null) { ready = done; readyFor = row; } else error = failure;
            }
            changed();
        }, "update-download").start();
    }

    public static void cancelDownload() { cancelled = true; }

    /** The user declined the restart: the verified file is dropped (it is ~140 MB of cache). */
    public static synchronized void discardReady() {
        if (ready != null) { ready.delete(); ready = null; readyFor = null; }
    }

    /** The user confirmed the restart: open the install session (Android then shows its own confirmation). */
    public static void install(Context any) {
        Context c = any.getApplicationContext();
        File apk;
        synchronized (Updater.class) {
            apk = ready;
            if (apk == null || !apk.isFile() || sessionId >= 0 || copying) return;
            copying = true;   // ~140 MB goes into the session off the main thread
        }
        changed();
        new Thread(() -> {
            int id = Installer.install(c, apk);
            boolean waiting;
            synchronized (Updater.class) {
                copying = false;
                discardReady();   // the session holds its own copy once written
                if (id < 0) error = Language.msg(l10n_update_install_failed);
                else if (id == earlyId) error = earlyError;   // the result beat us here
                else sessionId = id;
                earlyId = -1; earlyError = null;
                waiting = sessionId >= 0;
            }
            changed();
            if (waiting) armTimeout(c, id);
        }, "update-install").start();
    }

    private static void armTimeout(Context c, int id) {
        MAIN.postDelayed(() -> {
            boolean stillWaiting;
            synchronized (Updater.class) { stillWaiting = sessionId == id; }
            if (!stillWaiting) return;
            Installer.abandon(c, id);
            installFinished(id, Language.msg(l10n_update_install_timeout));
        }, Installer.TIMEOUT_MS);
    }

    /** Every outcome of the install session ends here (success is rarely seen: Android ends this process). */
    static void installFinished(int id, CharSequence failure) {
        synchronized (Updater.class) {
            if (copying && sessionId < 0) { earlyId = id; earlyError = failure; return; }
            if (id != sessionId) return;
            sessionId = -1;
            error = failure;
        }
        if (failure != null) logger.log("Update install failed: " + failure);
        changed();
    }

    // ---- network: https only, known hosts only, on every hop ----

    /** HEAD the file for its size (the catalogue rows carry no size today). -1 when unknown. Background thread only. */
    public static long remoteSize(String url) {
        try {
            HttpURLConnection con = open(url, "HEAD", 15_000);
            try { return con.getContentLengthLong(); } finally { con.disconnect(); }
        } catch (Exception e) { return -1; }
    }

    private static byte[] fetch(String url) throws IOException {
        HttpURLConnection con = open(url, "GET", 20_000);
        try (InputStream in = con.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            for (int n; (n = in.read(buf)) != -1; ) {
                out.write(buf, 0, n);
                if (out.size() > UpdateCheck.MAX_FEED_BYTES) throw new IOException("feed too large");
            }
            return out.toByteArray();
        } finally { con.disconnect(); }
    }

    /** Follows redirects BY HAND so every hop is checked (Java follows none across protocols anyway; this makes it explicit). */
    private static HttpURLConnection open(String start, String method, int readTimeoutMs) throws IOException {
        URL url = new URL(start);
        for (int hop = 0; hop <= 5; hop++) {
            if (!UpdateCheck.urlAllowed(url)) throw new IOException("refused " + url.getProtocol() + "://" + url.getHost());
            HttpURLConnection con = (HttpURLConnection) url.openConnection();
            con.setInstanceFollowRedirects(false);
            con.setRequestMethod(method);
            con.setConnectTimeout(15_000);
            con.setReadTimeout(readTimeoutMs);
            con.setRequestProperty("User-Agent", "minimaCore-Android-updater");
            int code = con.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = con.getHeaderField("Location");
                con.disconnect();
                if (loc == null) throw new IOException("redirect without a location");
                url = new URL(url, loc);
                continue;
            }
            if (code != 200) { con.disconnect(); throw new IOException("HTTP " + code); }
            return con;
        }
        throw new IOException("too many redirects");
    }

    // ---- the archive itself ----

    /** Null when the file is THIS app, at the offered versionCode, signed only by the Minima Family key (adapted from
     *  apks/pandaapps PackageUtil.archiveSignerProblem). Checked before the node is ever asked to restart, so a file
     *  Android would refuse never costs the user a restart. */
    static CharSequence archiveProblem(Context c, File apk, UpdateCheck.Row row) {
        PackageManager pm = c.getPackageManager();
        PackageInfo pi = null;
        try { pi = pm.getPackageArchiveInfo(apk.getPath(), PackageManager.GET_SIGNING_CERTIFICATES); } catch (Exception ignored) { }
        Signature[] sigs = pi != null && pi.signingInfo != null ? pi.signingInfo.getApkContentsSigners() : null;
        if (sigs == null || sigs.length == 0) {   // some releases leave signingInfo empty for archives
            try {
                @SuppressWarnings("deprecation") PackageInfo old = pm.getPackageArchiveInfo(apk.getPath(), PackageManager.GET_SIGNATURES);
                if (old != null) { if (pi == null) pi = old; sigs = old.signatures; }
            } catch (Exception ignored) { }
        }
        if (pi == null) return Language.msg(l10n_update_error_not_app);
        if (!c.getPackageName().equals(pi.packageName)) return Language.msg(l10n_update_error_package, pi.packageName);
        if (pi.getLongVersionCode() != row.versionCode)
            return Language.msg(l10n_update_error_version, String.valueOf(pi.getLongVersionCode()), String.valueOf(row.versionCode));
        if (sigs == null || sigs.length != 1) return Language.msg(l10n_update_error_signer, "-");
        try {
            String cert = UpdateCheck.hex(MessageDigest.getInstance("SHA-256").digest(sigs[0].toByteArray()));
            return FAMILY_CERT_SHA256.equals(cert) ? null : Language.msg(l10n_update_error_signer, cert);
        } catch (Exception e) { return Language.msg(l10n_update_error_signer, "-"); }
    }

    private static void deleteAll(File dir) {
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) f.delete();
    }
}
