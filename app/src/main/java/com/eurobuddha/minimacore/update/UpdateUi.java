package com.eurobuddha.minimacore.update;

import static com.eurobuddha.minimacore.i18n.R.string.*;

import android.app.Activity;
import android.app.ProgressDialog;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.Toolbar;
import androidx.core.content.ContextCompat;

import com.eurobuddha.minimacore.R;
import com.eurobuddha.minimacore.i18n.Language;
import com.eurobuddha.minimacore.service.NodeHealth;
import com.eurobuddha.minimacore.utils.MinimaCMD;

import java.util.ArrayList;
import java.util.List;

/**
 * The version pill at the top of the main screen (all three bears) and the update dialogs - the Android side of minimaCore
 * Desktop's hdrVer / hdrUpdate pill and Settings update card. The pill reads "v&lt;version&gt;" (2.2.141: without the
 * flavour suffix - the brand is already beside it); when the catalogue has a newer build of THIS app it reads "Update to
 * &lt;version&gt;" and opens the offer: version, the row's description, size, the full sha256, [Download &amp; install].
 * After the download is verified the user is told the node will be stopped and started again - and what is in flight -
 * before Android's own install confirmation. Nothing downloads or installs without a tap.
 */
public final class UpdateUi implements Updater.Listener {

    private final Activity act;
    private final TextView pill;
    private AlertDialog offer, restart, failure;
    private ProgressDialog progress, preparing;

    private UpdateUi(Activity act, TextView pill) { this.act = act; this.pill = pill; }

    /** Puts the pill at the end of the main screen's toolbar (before the overflow menu), never touching a centred title. */
    public static UpdateUi attach(Activity act, Toolbar toolbar) {
        TextView pill = new TextView(act);
        int dp = Math.round(act.getResources().getDisplayMetrics().density);
        pill.setPadding(10 * dp, 3 * dp, 10 * dp, 3 * dp);
        pill.setTextSize(11);
        pill.setSingleLine(true);
        Toolbar.LayoutParams lp = new Toolbar.LayoutParams(Toolbar.LayoutParams.WRAP_CONTENT,
                Toolbar.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL);
        // Toolbar keeps a centred view (Pandamonium's "Minima Core / Pandamonium") clear of end views INCLUDING their
        // margins: 12dp on the start side is the gap (2.2.140 met the title edge to edge on the Fold cover screen).
        lp.leftMargin = 12 * dp; lp.rightMargin = 4 * dp;
        lp.setMarginStart(12 * dp); lp.setMarginEnd(4 * dp);
        toolbar.addView(pill, lp);
        UpdateUi ui = new UpdateUi(act, pill);
        pill.setOnClickListener(v -> ui.pillTapped());
        ui.render();
        return ui;
    }

    public void onStart() {
        Updater.addListener(this);
        Updater.onHostVisible(act);           // a node restart Android refused from the background
        Updater.resumeAfterPermission(act);   // back from "install unknown apps" (survives a process death)
        Updater.checkIfDue(act);
        onUpdateChanged();
    }

    public void onStop() { Updater.removeListener(this); }

    public void onDestroy() {
        Updater.removeListener(this);
        for (android.app.Dialog d : new android.app.Dialog[]{offer, restart, failure, progress, preparing}) if (d != null) d.dismiss();
        restart = null;
    }

    /** The overflow menu's "Check for updates": always reports the outcome (the automatic check never does). */
    public void checkNow() {
        Toast.makeText(act, Language.msg(l10n_update_checking), Toast.LENGTH_SHORT).show();
        Updater.check(act, ok -> {
            if (act.isFinishing() || act.isDestroyed()) return;
            UpdateCheck.Row row = Updater.offer(act);
            if (row != null) showOffer(row);
            else Toast.makeText(act, ok ? Language.msg(l10n_update_up_to_date, UpdateCheck.displayVersion(Updater.installedName(act)))
                    : Language.msg(l10n_update_check_failed), Toast.LENGTH_LONG).show();
        });
    }

    /** 2.2.150: every tap reads the catalogue again before offering. The saved row can be up to 6 hours old, and a row
     *  fixed since (2.2.149's stale size) would otherwise keep failing until the next automatic check. If the catalogue
     *  can't be read, the saved row is offered as before. */
    private void pillTapped() {
        if (Updater.downloading() || Updater.installing()) return;   // its own dialog is showing / Android has it
        checkNow();
    }

    private void render() {
        UpdateCheck.Row row = Updater.offer(act);
        boolean on = row != null;
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(100f);
        bg.setColor(ContextCompat.getColor(act, on ? R.color.minima_orange : R.color.core_surface_variant));
        bg.setStroke(Math.round(act.getResources().getDisplayMetrics().density), ContextCompat.getColor(act,
                on ? R.color.minima_orange : R.color.core_outline));
        pill.setBackground(bg);
        pill.setTextColor(ContextCompat.getColor(act, on ? R.color.on_primary : R.color.core_text_mid));
        if (Updater.downloading()) Language.setText(pill, Language.msg(l10n_update_pill_downloading, Math.max(0, Updater.percent())));
        else if (on) Language.setText(pill, Language.msg(l10n_update_pill, UpdateCheck.displayVersion(row.version)));
        else Language.setText(pill, "v" + UpdateCheck.displayVersion(Updater.installedName(act)));
    }

    @Override public void onUpdateChanged() {
        if (act.isFinishing() || act.isDestroyed()) return;
        render();
        if (Updater.downloading()) showProgress();
        else if (progress != null) { progress.dismiss(); progress = null; }
        showPreparing(Updater.preparing());
        CharSequence error = Updater.takeError();
        if (error != null) showFailure(error);
        UpdateCheck.Row ready = Updater.readyRow();
        if (ready != null && restart == null) confirmRestart(ready);
    }

    /** A failure. With the verified file still kept, "Try again" goes straight back to the restart confirm. */
    private void showFailure(CharSequence error) {
        if (failure != null) failure.dismiss();
        AlertDialog.Builder b = new AlertDialog.Builder(act)
                .setTitle(Language.msg(l10n_update_failed_title))
                .setMessage(error);
        if (Updater.canRetry()) {
            b.setPositiveButton(Language.msg(l10n_update_try_again), (d, w) -> Updater.retry())
             .setNegativeButton(Language.msg(l10n_update_not_now), (d, w) -> { Updater.discardReady(); render(); });
        } else b.setPositiveButton(android.R.string.ok, null);
        failure = b.show();
    }

    private void showOffer(UpdateCheck.Row row) {
        if (offer != null && offer.isShowing()) return;
        offer = new AlertDialog.Builder(act)
                .setTitle(Language.msg(l10n_update_title))
                .setMessage(offerText(row, row.size > 0 ? UpdateCheck.megabytes(row.size) : Language.text(act, l10n_update_size_checking)))
                .setPositiveButton(Language.msg(l10n_update_download), (d, w) -> startDownload(row))
                .setNegativeButton(Language.msg(l10n_update_later), null)
                .show();
        selectable(offer);
        if (row.size <= 0) {   // the catalogue carries no size today: ask the server, show it when known
            AlertDialog shown = offer;
            new Thread(() -> {
                long size = Updater.remoteSize(row.file);
                act.runOnUiThread(() -> {
                    if (shown.isShowing()) shown.setMessage(offerText(row, size > 0 ? UpdateCheck.megabytes(size)
                            : Language.text(act, l10n_update_size_unknown)));
                });
            }, "update-size").start();
        }
    }

    private CharSequence offerText(UpdateCheck.Row row, String size) {
        return Language.msg(l10n_update_offer_body, row.version, Updater.installedName(act), size, row.sha256,
                row.description.isEmpty() ? "-" : row.description);
    }

    private void startDownload(UpdateCheck.Row row) {
        if (!Installer.canInstall(act)) {
            new AlertDialog.Builder(act)
                    .setTitle(Language.msg(l10n_update_permission_title))
                    .setMessage(Language.msg(l10n_update_permission_body))
                    .setPositiveButton(Language.msg(l10n_update_open_settings), (d, w) -> {
                        Updater.awaitPermission(act, row);
                        Installer.requestPermission(act);
                    })
                    .setNegativeButton(Language.msg(l10n_common_cancel), null)
                    .show();
            return;
        }
        Updater.download(act, row);
    }

    @SuppressWarnings("deprecation")   // ProgressDialog, as MainActivity's own shutdown dialog
    private void showProgress() {
        if (progress == null) {
            progress = new ProgressDialog(act);
            progress.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
            progress.setTitle(Language.msg(l10n_update_downloading_title));
            progress.setMessage(Language.msg(l10n_update_downloading_body));
            progress.setMax(100);
            progress.setCancelable(false);
            progress.setButton(ProgressDialog.BUTTON_NEGATIVE, Language.msg(l10n_common_cancel), (d, w) -> Updater.cancelDownload());
            progress.show();
        }
        int pct = Updater.percent();
        progress.setIndeterminate(pct < 0);
        if (pct >= 0) progress.setProgress(pct);
    }

    /** "Install and restart" was tapped: the session is written and the node stopped cleanly (can take a while). */
    @SuppressWarnings("deprecation")
    private void showPreparing(boolean on) {
        if (on && preparing == null) {
            preparing = new ProgressDialog(act);
            preparing.setProgressStyle(ProgressDialog.STYLE_SPINNER);
            preparing.setIndeterminate(true);
            preparing.setMessage(Language.msg(l10n_update_preparing));
            preparing.setCancelable(false);
            preparing.show();
        } else if (!on && preparing != null) { preparing.dismiss(); preparing = null; }
    }

    /** The verified file is ready. Say that the node is stopped and restarted, and what is in flight, BEFORE Android's
     *  install prompt. */
    private void confirmRestart(UpdateCheck.Row row) {
        Updater.confirmShown();   // asked once; a later state change must not raise it again
        // Placeholder while the in-flight state is read off the main thread (a busy node can be slow to answer `status`);
        // "Not now" works throughout.
        restart = new AlertDialog.Builder(act)
                .setTitle(Language.msg(l10n_update_restart_title))
                .setMessage(Language.msg(l10n_update_inflight_reading))
                .setCancelable(false)
                .setNegativeButton(Language.msg(l10n_update_not_now), (d, w) -> { restart = null; Updater.discardReady(); render(); })
                .show();
        final AlertDialog reading = restart;
        new Thread(() -> {
            List<CharSequence> lines = inFlight();
            act.runOnUiThread(() -> {
                if (restart != reading) return;   // declined meanwhile, or the screen went away
                reading.dismiss();
                if (act.isFinishing() || act.isDestroyed()) { restart = null; return; }
                StringBuilder text = new StringBuilder(Language.text(act, l10n_update_restart_body, row.version));
                if (!lines.isEmpty()) {
                    text.append("\n\n").append(Language.text(act, l10n_update_inflight_header));
                    for (CharSequence line : lines) text.append("\n• ").append(line);
                    text.append("\n\n").append(Language.text(act, l10n_update_inflight_advice));
                }
                restart = new AlertDialog.Builder(act)
                        .setTitle(Language.msg(l10n_update_restart_title))
                        .setMessage(text)
                        .setCancelable(false)
                        .setPositiveButton(Language.msg(l10n_update_install_now), (d, w) -> { restart = null; Updater.install(act); })
                        .setNegativeButton(Language.msg(l10n_update_not_now), (d, w) -> { restart = null; Updater.discardReady(); render(); })
                        .show();
            });
        }, "update-inflight").start();
    }

    /** Background thread: the node's mempool (the node cannot say which entries are this wallet's, so it is labelled as
     *  the node's), then whatever this build's integrated apps report. */
    private List<CharSequence> inFlight() {
        List<CharSequence> lines = new ArrayList<>();
        if (MinimaCMD.checkMinimaStarted()) {
            NodeHealth.Metrics m = NodeHealth.read(MinimaCMD.execute("status"));
            if (m == null) lines.add(Language.msg(l10n_update_inflight_node_unknown));
            else if (m.mempool > 0) lines.add(Language.msg(l10n_update_inflight_mempool, String.valueOf(m.mempool)));
        }
        try { lines.addAll(com.eurobuddha.minimacore.integrated.PandamoniumHooks.updateInFlight(act)); }
        catch (RuntimeException unreadable) { lines.add(Language.msg(l10n_update_inflight_apps_unknown)); }
        return lines;
    }

    /** The sha256 (and everything else) can be selected and copied whole from the dialog. */
    private static void selectable(AlertDialog d) {
        TextView message = d.findViewById(android.R.id.message);
        if (message != null) message.setTextIsSelectable(true);
    }
}
