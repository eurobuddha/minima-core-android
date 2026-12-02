package com.eurobuddha.minimacore.update;

import static com.eurobuddha.minimacore.i18n.R.string.*;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;

import com.eurobuddha.minimacore.i18n.Language;

/**
 * Where the update's {@link PackageInstaller} session says what actually happened. Vendored from apks/pandaapps
 * InstallReceiver.java (2.2.140): every terminal state reaches {@link Updater#installFinished}, so the update never sits
 * on "Installing…" - success, failure and the user declining Android's confirmation all end the wait, and every outcome
 * but success starts the node again (2.2.141). (Success itself is rarely seen: Android replaces this app and ends its
 * process.) Not exported: only our own PendingIntent reaches it.
 */
public class InstallReceiver extends BroadcastReceiver {

    static final String ACTION_RESULT = "com.eurobuddha.minimacore.UPDATE_INSTALL_RESULT";
    static final String EXTRA_SESSION = "minimacore.update.session";

    @Override public void onReceive(Context ctx, Intent intent) {
        if (intent == null) return;
        int sessionId = intent.getIntExtra(EXTRA_SESSION, -1);
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);

        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            // Android's own confirmation. Launch it; the real result comes back here afterwards. If it cannot be launched,
            // that is itself a terminal failure - said, never a wait for a dialog that never appeared.
            Intent confirm = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    ? intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class)
                    : intent.<Intent>getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try { ctx.startActivity(confirm); return; }
                catch (Exception e) { /* fall through to the failure below */ }
            }
            Installer.abandon(ctx, sessionId);
            Updater.installFinished(ctx, sessionId, Language.msg(l10n_update_install_no_confirm));
            return;
        }

        if (status == PackageInstaller.STATUS_SUCCESS) {
            Updater.installFinished(ctx, sessionId, null);
            return;
        }

        // Any other status is terminal; abandoning a finished id is harmless and guards the paths where it is not.
        Installer.abandon(ctx, sessionId);
        Updater.installFinished(ctx, sessionId, Installer.describe(status, message));
    }
}
