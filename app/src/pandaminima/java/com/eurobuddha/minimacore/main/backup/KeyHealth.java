package com.eurobuddha.minimacore.main.backup;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import com.eurobuddha.keyreuses.KeyAudit;
import com.eurobuddha.minimacore.R;
import com.eurobuddha.minimacore.i18n.Language;
import com.eurobuddha.minimacore.main.ResyncJob;
import com.eurobuddha.minimacore.utils.MinimaCMD;


import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.eurobuddha.minimacore.i18n.R.string.*;

/**
 * 2.2.162 (PandaMinima only; wallet-eth-keyuses.md hardening d/e/f/g): the safe key-uses number for Vault's seed rebuild.
 *
 * Classic mode: the box is AUTO-FILLED from this node's own counters (`keys` maxuses + 256, never below the node floor
 * 1000) with no network use; "Check this phrase in the KeyUses archive" (optional; discloses that public keys go to
 * eurobuddha.com) derives the TYPED phrase's keys (RestoreArchiveCheck) and raises it to the archive minimum. An
 * unreachable archive says so and keeps the local number. A number below the safe one needs an explicit override
 * (Vault rebuild and the first-run restore).
 * Block mode: key uses follow the block height; only the re-use check applies, and the screen says so.
 * Called by name from VaultActivity and RestoreWalletSyncActivity, so no bear carries it.
 */
public final class KeyHealth {
    private KeyHealth() {}

    static final long MARGIN = KeyAudit.KEYUSES_MARGIN;   // 256, the KeyUses margin
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();
    /** The safe number worked out for each open key-uses box (classic mode only). */
    private static final Map<EditText, Long> SAFE = new WeakHashMap<>();

    /** Local floor: the node's highest key use + margin, never below the node's own floor. */
    static long localFloor(long maxUses) { return Math.max(ResyncJob.MIN_KEY_USES, maxUses + MARGIN); }

    /** The higher of what was typed and the safe number (never lowers). */
    static long raise(String typed, long safe) {
        long t;
        try { t = Long.parseLong(typed.trim()); } catch (NumberFormatException e) { t = 0; }
        return Math.max(t, safe);
    }

    /** Below the safe number (and a safe number is known)? */
    static boolean below(long typed, Long safe) { return safe != null && typed < safe; }

    /** Classic-mode key-uses boxes: a start with no safe number known asks first (fails closed). */
    private static final Map<EditText, Boolean> CLASSIC = new WeakHashMap<>();

    /** Mark a key-uses box as classic mode (Vault rebuild here, the first-run restore in RestoreArchiveCheck.attach). */
    public static void guard(EditText uses, boolean block) { if (!block) CLASSIC.put(uses, Boolean.TRUE); }

    /** Remember the safe number for a key-uses box (the higher one wins). Also used by the restore archive check. */
    public static void remember(EditText uses, long safe) {
        Long before = SAFE.get(uses);
        SAFE.put(uses, before == null ? safe : Math.max(before, safe));
    }

    /**
     * Vault rebuild: auto-fill (classic) from this node's own counters, no network; and "Check this phrase in the KeyUses
     * archive" for the TYPED phrase (it may not be this node's seed), the restore screen's check.
     */
    public static void attach(Activity a, ViewGroup box, EditText uses, com.eurobuddha.account.WordEntry words, boolean block) {
        TextView note = new TextView(a);
        note.setTextColor(a.getResources().getColor(R.color.core_text_mid, a.getTheme()));
        note.setTextSize(12.5f);
        note.setPadding(0, dp(a, 6), 0, dp(a, 6));
        box.addView(note);
        View check = a.getLayoutInflater().inflate(R.layout.pandaminima_onboarding_outlined, box, false);
        Language.setText((TextView) check, Language.msg(R.string.l10n_onboard_archive_check));
        check.setOnClickListener(v -> com.eurobuddha.minimacore.main.SeedEntry.resolve(a, words,
                (phrase, asTyped) -> com.eurobuddha.minimacore.launcher.RestoreArchiveCheck.check(a, phrase, block, uses)));
        box.addView(check);
        TextView privacy = new TextView(a);
        privacy.setTextColor(a.getResources().getColor(R.color.core_text_mid, a.getTheme()));
        privacy.setTextSize(11.5f);
        Language.setText(privacy, Language.msg(l10n_keyuses_privacy));
        box.addView(privacy);

        guard(uses, block);
        if (block) {
            Language.setText(note, Language.msg(l10n_keyuses_block_note));
            return;
        }
        WORK.execute(() -> {
            long max = nodeMaxUses();
            a.runOnUiThread(() -> {
                if (a.isFinishing() || a.isDestroyed() || max < 0) return;
                long safe = localFloor(max);
                remember(uses, safe);
                uses.setText(Long.toString(raise(uses.getText().toString(), safe)));
                Language.setText(note, Language.msg(R.string.l10n_keyhealth_local, Long.toString(max), Long.toString(safe)));
            });
        });
    }

    /** The node's `keys` maxuses, or -1 when unavailable. */
    static long nodeMaxUses() {
        try {
            org.minima.utils.json.JSONObject r = MinimaCMD.execute("keys");
            Object resp = r == null ? null : r.get("response");
            Object max = resp instanceof org.minima.utils.json.JSONObject ? ((org.minima.utils.json.JSONObject) resp).get("maxuses") : null;
            return max == null ? -1 : Long.parseLong(String.valueOf(max));
        } catch (Exception e) { return -1; }
    }

    /**
     * Before the rebuild starts: a classic-mode number below the safe one asks first. Returns true when it has taken
     * over (the dialog runs {@code proceed} with the safe or the typed number); false = nothing to ask, carry on.
     */
    public static boolean confirmLower(Activity a, EditText uses, int typed, java.util.function.IntConsumer proceed) {
        Long safe = SAFE.get(uses);
        if (safe == null) {
            // 2.2.165 (review): classic mode with no safe number known - the node's counters could not be read yet, or the
            // archive was not checked - never goes ahead silently.
            if (!Boolean.TRUE.equals(CLASSIC.get(uses))) return false;
            new com.eurobuddha.minimacore.i18n.LanguageDialog(a)
                    .setTitle(Language.msg(R.string.l10n_keyhealth_unknown_title))
                    .setMessage(Language.msg(R.string.l10n_keyhealth_unknown_body, Integer.toString(typed)))
                    .setPositiveButton(Language.msg(R.string.l10n_keyhealth_override), (d, w) -> proceed.accept(typed))
                    .setNegativeButton(Language.msg(l10n_common_cancel), null)
                    .show();
            return true;
        }
        if (!below(typed, safe)) {
            // 2.2.189 (review #2): the figure is a minimum, never proof. The archive counts spend blocks, not key
            // positions (a phrase restored before at 1000 that sent 30 times has used 1000-1029; the archive says 30),
            // and this node's counters belong to this node's phrase, which may not be the one typed. So a classic
            // restore always asks once, naming both numbers.
            if (!Boolean.TRUE.equals(CLASSIC.get(uses))) return false;
            new com.eurobuddha.minimacore.i18n.LanguageDialog(a)
                    .setTitle(Language.msg(R.string.l10n_keyhealth_minimum_title))
                    .setMessage(Language.msg(R.string.l10n_keyhealth_minimum_body, Integer.toString(typed), Long.toString(safe)))
                    .setPositiveButton(Language.msg(R.string.l10n_keyhealth_override), (d, w) -> proceed.accept(typed))
                    .setNegativeButton(Language.msg(l10n_common_cancel), null)
                    .show();
            return true;
        }
        int safeInt = (int) Math.min(Integer.MAX_VALUE, safe);
        new com.eurobuddha.minimacore.i18n.LanguageDialog(a)
                .setTitle(Language.msg(R.string.l10n_keyhealth_lower_title))
                .setMessage(Language.msg(R.string.l10n_keyhealth_lower_body, Integer.toString(typed), Long.toString(safe)))
                .setPositiveButton(Language.msg(R.string.l10n_keyhealth_use_safe, Long.toString(safe)), (d, w) -> {
                    uses.setText(Long.toString(safe));
                    proceed.accept(safeInt);
                })
                .setNeutralButton(Language.msg(R.string.l10n_keyhealth_override), (d, w) -> proceed.accept(typed))
                .setNegativeButton(Language.msg(l10n_common_cancel), null)
                .show();
        return true;
    }

    private static int dp(Activity a, int v) { return Math.round(v * a.getResources().getDisplayMetrics().density); }
}
