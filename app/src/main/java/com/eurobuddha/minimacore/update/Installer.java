package com.eurobuddha.minimacore.update;

import static com.eurobuddha.minimacore.i18n.R.string.*;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import com.eurobuddha.minimacore.i18n.Language;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Installs the verified update APK through a {@link PackageInstaller} session THIS APP OWNS, and reports the outcome.
 * Vendored from apks/pandaapps Installer.java (2.2.140); changes: the result goes to {@link Updater}, the user's
 * confirmation is REQUIRED explicitly on Android 12+ (never a silent self-update), and the failure lines are localised.
 *
 * WHY A SESSION WE OWN (from PandaApps). The legacy {@code ACTION_VIEW} install intent yields NO callback: on 2026-09-23 an
 * S10+ sat on "Installing…" indefinitely, sessions committed and sealed at {@code mProgress=0.9}, waiting on a Play Protect
 * verification that had timed out and cancelled itself - and the store could not even abandon them (not its sessions).
 * With our own session we get {@link PackageInstaller#EXTRA_STATUS} back, can surface the real failure, and can
 * {@link #abandon} on a timeout, so the UI never hangs forever. That does not guarantee the wedge itself is avoided - but a
 * visible, recoverable failure is strictly better than a silent permanent one.
 */
final class Installer {

    /** Nothing may sit in "Installing…" longer than this before it is abandoned and reported (the wedge sat 8+ minutes).
     *  PandaApps uses 90 s; here the clock also covers the user reading Android's own install prompt, so 5 minutes -
     *  with the node stopped all the while, so not longer. */
    static final long TIMEOUT_MS = 5 * 60_000L;

    private Installer() {}

    /** Android 8+ requires a per-app "install unknown apps" grant before we can install at all (minSdk is 28). */
    static boolean canInstall(Context ctx) {
        return ctx.getPackageManager().canRequestPackageInstalls();
    }

    /** Send the user to this app's "install unknown apps" toggle. */
    static void requestPermission(Activity act) {
        try {
            act.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + act.getPackageName())));
        } catch (Exception e) {
            try { act.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)); }
            catch (Exception ignored) { /* no such settings screen: the next tap explains again */ }
        }
    }

    /**
     * Stream the APK into a session we own, NOT yet committed (2.2.141: the node is stopped between the two). Returns the
     * session id, or -1 if it could not be created or written - nothing is left behind.
     */
    static int write(Context ctx, File apk) {
        PackageInstaller pi = ctx.getPackageManager().getPackageInstaller();
        int sessionId = -1;
        PackageInstaller.Session session = null;
        try {
            PackageInstaller.SessionParams params =
                    new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(ctx.getPackageName());
            params.setSize(apk.length());
            // An app updating itself may be allowed to skip the confirmation on 12+. Never here: the user sees Android's own.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
            sessionId = pi.createSession(params);
            session = pi.openSession(sessionId);
            try (InputStream in = new FileInputStream(apk);
                 OutputStream out = session.openWrite("apk", 0, apk.length())) {
                byte[] buf = new byte[65536];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                session.fsync(out);
            }
            return sessionId;
        } catch (Exception e) {
            // Never leave a half-written session behind - it occupies space and confuses a later retry.
            abandon(ctx, sessionId);
            return -1;
        } finally {
            if (session != null) try { session.close(); } catch (Exception ignored) { /* already closed */ }
        }
    }

    /** Commit a written session; the outcome arrives at {@link InstallReceiver}. False (and abandoned) if it cannot. */
    static boolean commit(Context ctx, int sessionId) {
        try (PackageInstaller.Session session = ctx.getPackageManager().getPackageInstaller().openSession(sessionId)) {
            Intent callback = new Intent(ctx, InstallReceiver.class)
                    .setAction(InstallReceiver.ACTION_RESULT)
                    .setPackage(ctx.getPackageName())
                    .putExtra(InstallReceiver.EXTRA_SESSION, sessionId);
            // FLAG_MUTABLE is required: the installer fills EXTRA_STATUS and friends into this intent.
            int flags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? PendingIntent.FLAG_MUTABLE : 0);
            session.commit(PendingIntent.getBroadcast(ctx, sessionId, callback, flags).getIntentSender());
            return true;
        } catch (Exception e) {
            abandon(ctx, sessionId);
            return false;
        }
    }

    /** True while Android is doing work on the session (installing it after the user confirmed). */
    static boolean active(Context ctx, int sessionId) {
        try {
            PackageInstaller.SessionInfo info = ctx.getPackageManager().getPackageInstaller().getSessionInfo(sessionId);
            return info != null && info.isActive();
        } catch (RuntimeException gone) { return false; }
    }

    /** Abandon a session we own. Safe with -1 or an already-finished id. */
    static void abandon(Context ctx, int sessionId) {
        if (sessionId < 0) return;
        try { ctx.getPackageManager().getPackageInstaller().abandonSession(sessionId); }
        catch (Exception ignored) { /* already finished */ }
    }

    /** A human sentence for a {@link PackageInstaller} status. */
    static CharSequence describe(int status, String message) {
        switch (status) {
            case PackageInstaller.STATUS_FAILURE_ABORTED:      return Language.msg(l10n_update_install_cancelled);
            case PackageInstaller.STATUS_FAILURE_BLOCKED:      return Language.msg(l10n_update_install_blocked);
            case PackageInstaller.STATUS_FAILURE_CONFLICT:     return Language.msg(l10n_update_install_conflict);
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE: return Language.msg(l10n_update_install_incompatible);
            case PackageInstaller.STATUS_FAILURE_INVALID:      return Language.msg(l10n_update_install_invalid);
            case PackageInstaller.STATUS_FAILURE_STORAGE:      return Language.msg(l10n_update_install_storage);
            default:
                return message == null || message.isEmpty() ? Language.msg(l10n_update_install_failed)
                        : Language.msg(l10n_update_install_failed_because, message);
        }
    }
}
