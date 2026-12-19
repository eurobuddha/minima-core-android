package com.eurobuddha.minimacore.update;

import static com.eurobuddha.minimacore.i18n.R.string.*;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Handler;
import android.os.Looper;

import com.eurobuddha.minimacore.i18n.Language;
import com.eurobuddha.minimacore.main.MainActivity;
import com.eurobuddha.minimacore.service.Alarm;
import com.eurobuddha.minimacore.service.BootReceiver;
import com.eurobuddha.minimacore.service.MinimaService;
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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * The bear's own update (2.2.140): reads the store catalogue at most every 6 hours while the app is open (and on the
 * user's "Check for updates"), remembers the offer, downloads only when the user taps, verifies sha256 + size and the
 * archive itself (this package, this versionCode, the Minima Family key), then hands it to {@link Installer}.
 * The behaviour follows minimaCore Desktop's main/updater.js: an automatic check that fails is never shown to the user,
 * every hop is https to a known host ({@link UpdateCheck#urlAllowed}), and a row without a sha256 is no update at all.
 *
 * 2.2.141: the node is stopped CLEANLY (MainActivity.shutdownMinima's path: the service's onDestroy stops keets and
 * ChatDrainer and runs `quit compact:true`) after the session is written and before it is committed, instead of being
 * killed by the package replace; any outcome but success (Android's prompt declined, a failure, the timeout, a commit that
 * could not be made) starts it again. The lifecycle itself is {@link UpdateState}.
 *
 * State is application-wide (like PandaApps' Downloads): a download outlives the dialog that started it. Listeners are
 * called on the main thread.
 */
public final class Updater {
    private Updater() {}

    public interface Listener { void onUpdateChanged(); }

    /** The certificate an update must carry: the Minima family key for the three bears (same constant as apks/pandaapps
     *  PackageUtil); PandaMinima pins its own key, and an empty pin accepts no update (2.2.158, app/build.gradle). */
    static final String FAMILY_CERT_SHA256 = com.eurobuddha.minimacore.BuildConfig.UPDATE_CERT_SHA256;
    private static final String PREFS = "app_update";
    /** A clean stop runs `quit compact:true`; a large store can take a while, but an install never waits for ever. */
    private static final long NODE_STOP_MS = 120_000L;
    /** With no size from the row or the server, a download larger than this is not a bear. */
    private static final long UNKNOWN_SIZE_CAP = 512L * 1024 * 1024;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    private static final UpdateState state = new UpdateState();
    private static boolean checking, restartPending;
    private static final List<Consumer<Boolean>> checkWaiters = new ArrayList<>();
    private static volatile boolean cancelled;
    private static int percent = -1;
    private static CharSequence error;         // last download/install failure, shown once

    public static void addListener(Listener l) { LISTENERS.addIfAbsent(l); }
    public static void removeListener(Listener l) { LISTENERS.remove(l); }
    private static void changed() { MAIN.post(() -> { for (Listener l : LISTENERS) l.onUpdateChanged(); }); }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
    private static File dir(Context c) { return new File(c.getCacheDir(), "update"); }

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

    public static synchronized boolean downloading() { return state.downloading; }
    public static synchronized int percent() { return percent; }
    /** Writing the session and stopping the node: the UI shows that it is happening. */
    public static synchronized boolean preparing() { return state.preparing; }
    public static synchronized boolean installing() { return state.preparing || state.sessionId >= 0; }
    /** The verified APK's row, when its restart confirm is due (never while an install is being prepared or is with Android). */
    public static synchronized UpdateCheck.Row readyRow() {
        if (state.ready != null && !state.ready.isFile()) state.discard();
        return state.readyRow();
    }
    /** A verified APK is kept (after a failure): the failure dialog can offer "Try again". */
    public static synchronized boolean canRetry() { return state.hasReady() && state.ready.isFile(); }
    public static synchronized void confirmShown() { state.confirmShown(); }
    public static void retry() {
        synchronized (Updater.class) { if (!state.retry(state.readyFor)) return; }
        changed();
    }
    /** The last failure, once (the UI shows it and it is gone). */
    public static synchronized CharSequence takeError() { CharSequence e = error; error = null; return e; }

    /** The automatic check: at most every 6 hours (a clock moved backwards counts as due), silent on failure. Also drops
     *  update files nothing refers to any more (a download from before the process ended). */
    public static void checkIfDue(Context c) {
        synchronized (Updater.class) {
            File[] files = dir(c).listFiles();
            if (files != null) for (File f : files) if (!state.inUse(f)) f.delete();
        }
        long last = prefs(c).getLong("checkedAt", 0), now = System.currentTimeMillis();
        if (now - last >= UpdateCheck.CHECK_EVERY_MS || last > now) check(c, null);
    }

    /** Read the catalogue in the background. {@code done} (main thread, may be null) gets true when the catalogue was read.
     *  A check already running is joined, not refused: a manual check during the automatic one gets its real answer. */
    public static void check(Context any, Consumer<Boolean> done) {
        Context c = any.getApplicationContext();
        synchronized (Updater.class) {
            if (done != null) checkWaiters.add(done);
            if (checking) return;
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
            }
            List<Consumer<Boolean>> waiting;
            synchronized (Updater.class) {
                checking = false;
                waiting = new ArrayList<>(checkWaiters);
                checkWaiters.clear();
            }
            final boolean result = ok;
            MAIN.post(() -> { for (Consumer<Boolean> w : waiting) w.accept(result); });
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

    // ---- "install unknown apps": the user's "download" survives the trip to Settings, and a process death ----

    public static void awaitPermission(Context c, UpdateCheck.Row row) {
        prefs(c).edit().putLong("awaitPermission", row.versionCode).apply();
    }

    /** Back on screen: if the user went to grant the install permission for an offer, start that download now. */
    public static void resumeAfterPermission(Context c) {
        long code = prefs(c).getLong("awaitPermission", 0);
        if (code == 0) return;
        prefs(c).edit().remove("awaitPermission").apply();   // once: granted or not, the next tap decides again
        UpdateCheck.Row row = offer(c);
        if (row != null && row.versionCode == code && Installer.canInstall(c)) download(c, row);
    }

    // ---- download ----

    /** Download and verify the offered update. Only ever started by the user's tap; a file already verified for this row
     *  is used again (no second download after a declined prompt). */
    public static void download(Context any, UpdateCheck.Row row) {
        Context c = any.getApplicationContext();
        File stale;
        synchronized (Updater.class) {
            if (state.retry(row)) { changed(); return; }
            if (state.downloading || state.preparing || state.sessionId >= 0) return;
            stale = state.discard();
            state.downloading = true; cancelled = false; percent = 0; error = null;
        }
        if (stale != null) stale.delete();
        changed();
        new Thread(() -> {
            File dir = dir(c);
            File part = new File(dir, c.getPackageName() + "-" + row.versionCode + ".apk.part");
            File done = new File(dir, c.getPackageName() + "-" + row.versionCode + ".apk");
            CharSequence failure = null;
            try {
                deleteAll(dir);
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cache unavailable");
                HttpURLConnection con = open(row.file, "GET", 30_000);
                long total = con.getContentLengthLong(), got = 0;
                long expected = row.size > 0 ? row.size : total;
                long cap = expected > 0 ? expected : UNKNOWN_SIZE_CAP;
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                try (InputStream in = con.getInputStream(); FileOutputStream out = new FileOutputStream(part)) {
                    byte[] buf = new byte[65536];
                    int lastPct = -2;
                    for (int n; (n = in.read(buf)) != -1; ) {
                        if (cancelled) throw new InterruptedException();
                        got += n;
                        if (got > cap) break;   // larger than the row / server said: stop now, refused as "size" below
                        out.write(buf, 0, n); md.update(buf, 0, n);
                        int pct = total > 0 ? (int) (got * 100 / total) : -1;
                        if (pct != lastPct) { lastPct = pct; synchronized (Updater.class) { percent = pct; } changed(); }
                    }
                    out.getFD().sync();
                } finally { con.disconnect(); }
                String why = got > cap ? "size" : UpdateCheck.verify(row, UpdateCheck.hex(md.digest()), got, total);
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
                state.downloading = false; percent = -1;
                if (failure == null) state.verified(done, row); else error = failure;
            }
            changed();
        }, "update-download").start();
    }

    public static void cancelDownload() { cancelled = true; }

    /** "Not now": the verified file is dropped (it is ~140 MB of cache). */
    public static void discardReady() {
        File f;
        synchronized (Updater.class) { f = state.discard(); }
        if (f != null) f.delete();
        changed();
    }

    // ---- install: write the session, stop the node cleanly, commit ----

    /** "Install and restart" (the user confirmed the node restart). */
    public static void install(Context any) {
        Context c = any.getApplicationContext();
        File apk;
        synchronized (Updater.class) {
            if (state.ready != null && !state.ready.isFile()) {   // the cache was cleared under us
                state.discard();
                error = Language.msg(l10n_update_error_file_gone);
                apk = null;
            } else apk = state.beginInstall();
        }
        changed();
        if (apk == null) return;
        new Thread(() -> {
            CharSequence failure = null;
            boolean stopFailed = false;   // the node never stopped: it keeps running, nothing to say about a restart
            int id = Installer.write(c, apk);   // ~140 MB, while the node still runs
            if (id < 0) failure = Language.msg(l10n_update_install_failed);
            else {
                synchronized (Updater.class) { state.sessionOpened(id); state.nodeStopped = true; }
                if (!stopNode(c)) {
                    stopFailed = true;
                    Installer.abandon(c, id);
                    failure = Language.msg(l10n_update_error_node_stop);
                } else if (!Installer.commit(c, id)) failure = Language.msg(l10n_update_install_failed);
            }
            if (failure != null) {
                boolean restart;
                synchronized (Updater.class) {
                    restart = state.failed();
                    error = restart && !stopFailed ? withRestart(failure) : failure;
                }
                logger.log("Update install failed: " + failure);
                if (restart) restartNode(c);
            } else {
                synchronized (Updater.class) { state.preparing = false; }
                armTimeout(c, id);
            }
            changed();
        }, "update-install").start();
    }

    private static void armTimeout(Context c, int id) { armTimeout(c, id, 2); }

    private static void armTimeout(Context c, int id, int extensions) {
        MAIN.postDelayed(() -> {
            boolean stillWaiting;
            synchronized (Updater.class) { stillWaiting = state.sessionId == id; }
            if (!stillWaiting) return;
            // Android may already be installing it (the user confirmed): never abandon - and restart the node behind - a
            // session that is doing work. Bounded: after two more periods it is treated as the wedge PandaApps saw.
            if (extensions > 0 && Installer.active(c, id)) { armTimeout(c, id, extensions - 1); return; }
            Installer.abandon(c, id);
            installFinished(c, id, Language.msg(l10n_update_install_timeout));
        }, Installer.TIMEOUT_MS);
    }

    /** Every outcome of the install session ends here. Success is rarely seen (Android ends this process; BootReceiver
     *  starts the node of the new version); anything else starts the node again and keeps the verified file. */
    static void installFinished(Context any, int id, CharSequence failure) {
        Context c = any.getApplicationContext();
        Boolean restart;
        synchronized (Updater.class) {
            restart = state.finished(id, failure == null);
            if (restart != null && failure != null) error = restart ? withRestart(failure) : failure;
        }
        if (restart == null) {
            if (holdsNode()) return;   // this process holds the node for a CURRENT install: that install owns the restart
            // Not a session this process knows: the process that stopped the node for it died while Android's prompt
            // was open (its timer and state went with it). A decline or failure still means the node must run again.
            if (failure != null) { logger.log("Update install ended in a later process: " + failure); restartNode(c); }
            return;
        }
        if (failure != null) logger.log("Update install failed: " + failure);
        if (restart) restartNode(c);
        changed();
    }

    private static CharSequence withRestart(CharSequence failure) {
        return Language.join(failure, "\n\n", Language.msg(l10n_update_node_restarted));
    }

    /** True while this update holds the node stopped: MainActivity must not start it behind the install. */
    public static synchronized boolean holdsNode() { return state.nodeStopped; }

    /** MainActivity is visible again: a restart Android refused from the background is made now. */
    public static void onHostVisible(Context c) {
        boolean again;
        synchronized (Updater.class) { again = restartPending; restartPending = false; }
        if (again) restartNode(c.getApplicationContext());
    }

    /** Background thread. MainActivity.shutdownMinima's path without its dialog or finish(): alarm cancelled, unbound,
     *  service stopped; its onDestroy stops keets/ChatDrainer and runs `quit compact:true`. True once it has finished. */
    private static boolean stopNode(Context c) {
        armRestartAlarm(c);
        CountDownLatch issued = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicBoolean wanted = new java.util.concurrent.atomic.AtomicBoolean(true);
        MAIN.post(() -> {
            // Only while the install still wants it: a hand-off that timed out must not stop the node later, with nobody
            // left to start it again.
            if (!wanted.compareAndSet(true, false)) return;
            try {
                MainActivity a = MainActivity.MAIN_ACTIVITY;
                if (a != null) a.stopNodeForUpdate();
                else { MinimaService.cancelAlarm(); c.stopService(new Intent(c, MinimaService.class)); }
            } finally { issued.countDown(); }
        });
        try {
            if (!issued.await(10, TimeUnit.SECONDS)) {
                if (wanted.compareAndSet(true, false)) return false;   // never ran, and now never will
                issued.await();                                        // running right now: it finishes in a moment
            }
            long end = System.currentTimeMillis() + NODE_STOP_MS;
            while (!MinimaService.isShutdownComplete()) {
                if (System.currentTimeMillis() > end) return false;
                Thread.sleep(250);
            }
            return true;
        } catch (InterruptedException e) { return false; }
    }

    /**
     * The safety net that survives this process (2.2.142): if the process dies while Android's prompt is open, the 5-minute
     * timer and the state that would start the node again die with it, and stopNodeForUpdate cancelled the hourly alarm.
     * One alarm after the longest wait starts the node (Alarm, as after an automatic resync); harmless after a success -
     * the new version is already running by then.
     */
    static void armRestartAlarm(Context c) {
        new Alarm().setOnce(c, Installer.TIMEOUT_MS + 60_000);
    }

    /** Start the node again once the stop has finished (never over one still shutting down; never a second one; never
     *  without a wallet or over an interrupted resync/restore - BootReceiver's own test). */
    static void restartNode(Context c) {
        if (!BootReceiver.nodeMayStart(c.getSharedPreferences("main_prefs", Context.MODE_PRIVATE))) {
            logger.log("Update: node not started again (no wallet, or a resync/restore is pending)");
            return;
        }
        new Thread(() -> {
            long end = System.currentTimeMillis() + 3 * NODE_STOP_MS;
            while (!MinimaService.isShutdownComplete()) {
                if (!MinimaService.haveStartedShutdown()) return;   // it is running (never stopped, or started already)
                if (System.currentTimeMillis() > end) { logger.log("Update: node still stopping, not restarted"); return; }
                try { Thread.sleep(250); } catch (InterruptedException e) { return; }
            }
            MAIN.post(() -> {
                try {
                    MainActivity a = MainActivity.MAIN_ACTIVITY;
                    if (a != null && !a.isFinishing() && !a.isDestroyed()) a.startMinimaService();   // starts AND binds
                    else c.startForegroundService(new Intent(c, MinimaService.class));
                    logger.log("Update did not install: node started again");
                } catch (RuntimeException notFromBackground) {
                    // Android 12+ refuses a foreground service started from the background: MainActivity retries on show.
                    synchronized (Updater.class) { restartPending = true; }
                    logger.log("Update: node restart deferred until the app is visible: " + notFromBackground);
                }
            });
        }, "update-node-restart").start();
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
            return !FAMILY_CERT_SHA256.isEmpty() && FAMILY_CERT_SHA256.equals(cert) ? null : Language.msg(l10n_update_error_signer, cert);
        } catch (Exception e) { return Language.msg(l10n_update_error_signer, "-"); }
    }

    private static void deleteAll(File dir) {
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) f.delete();
    }
}
