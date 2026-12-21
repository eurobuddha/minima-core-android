package com.eurobuddha.minimacore.launcher;

import android.app.Activity;
import android.widget.EditText;

import com.eurobuddha.keyreuses.AuditApi;
import com.eurobuddha.keyreuses.KeyAudit;
import com.eurobuddha.keyreuses.MinimaAddress;
import com.eurobuddha.minimacore.R;
import static com.eurobuddha.minimacore.i18n.R.string.*;
import com.eurobuddha.minimacore.i18n.Language;

import org.minima.objects.base.MiniData;
import org.minima.objects.keys.TreeKey;
import org.minima.utils.BIP39;
import org.minima.utils.Crypto;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 2.2.160 (PandaMinima only): before a restore starts, check the typed phrase's keys in the KeyUses archive, the same
 * check and backend as the KeyUses app (AuditApi: https-only, public keys and addresses only, 512 KB cap).
 *
 * The phrase never leaves this class: it derives the 64 classic and 32 block public keys here (the exact recipe of
 * wallet NodeAuditKeys.derivePublicKey: base seed = SHA3 of the phrase as the node is given it with -anyseed, private
 * seed = hash(base, index), TreeKey 64/3 or 128/4) and sends only public keys and their default addresses.
 * Classic mode: the key-uses box is raised to the archive minimum (highest spend blocks + 256) when it is lower, never
 * lowered. A re-used key, an address the server derives differently, or an unreachable archive is said plainly.
 * Called by name from RestoreWalletSyncActivity (main), so the bears carry none of it.
 */
public final class RestoreArchiveCheck {
    private RestoreArchiveCheck() {}

    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();

    /** Public key for one index, as NodeAuditKeys.derivePublicKey (pinned by RestoreArchiveCheckTest). */
    static String publicKey(MiniData base, int index, int size) {
        MiniData priv = Crypto.getInstance().hashObjects(base, new MiniData(BigInteger.valueOf(index)));
        return new TreeKey(priv, size, size == 64 ? 3 : 4).getPublicKey().to0xString();
    }

    /** All 96 public keys of a phrase: 64 classic (index 0..63, size 64), then 32 block (index 0..31, size 128). */
    static List<KeyAudit.LocalKey> keys(String phrase) { return keys(phrase, done -> {}); }

    /** As above, reporting each key derived (1..96) - 2.2.166: the derivation takes minutes on a slow phone. */
    static List<KeyAudit.LocalKey> keys(String phrase, java.util.function.IntConsumer progress) {
        MiniData base = BIP39.convertStringToSeed(phrase);
        List<KeyAudit.LocalKey> out = new ArrayList<>(96);
        Set<String> seen = new HashSet<>();
        for (int size : new int[]{64, 128}) {
            int count = size == 64 ? 64 : 32;
            for (int index = 0; index < count; index++) {
                String pk = publicKey(base, index, size);
                if (pk == null || !pk.matches("0x[0-9a-fA-F]{64}") || !seen.add(pk.toUpperCase(Locale.ROOT)))
                    throw new IllegalStateException("Invalid derived public key");
                out.add(new KeyAudit.LocalKey(pk, 0, size == 64 ? 262144 : 268435456, size));
                progress.accept(out.size());
            }
        }
        return out;
    }

    /** The key-uses value to show: the higher of what was typed and the archive minimum (never lower). */
    static long raisedFloor(String typed, long archiveMinimum) {
        long current;
        try { current = Long.parseLong(typed.trim()); } catch (NumberFormatException e) { current = 0; }
        return Math.max(current, archiveMinimum);
    }

    /** Put the check button under the restore screen's key-uses box (called by name from RestoreWalletSyncActivity). */
    public static void attach(Activity activity, EditText keyUses, com.eurobuddha.account.WordEntry words, boolean block) {
        android.view.ViewGroup form = (android.view.ViewGroup) keyUses.getParent();
        android.view.View button = activity.getLayoutInflater().inflate(R.layout.pandaminima_onboarding_outlined, form, false);
        Language.setText((android.widget.TextView) button, Language.msg(R.string.l10n_onboard_archive_check));
        button.setOnClickListener(v -> com.eurobuddha.minimacore.main.SeedEntry.resolve(activity, words,
                (phrase, asTyped) -> check(activity, phrase, block, keyUses)));
        form.addView(button, form.indexOfChild(keyUses) + 1);
        com.eurobuddha.minimacore.main.backup.KeyHealth.guard(keyUses, block);   // 2.2.165: classic restore fails closed
    }

    /** Run the check; {@code block} is the key mode chosen in onboarding. Results arrive as a dialog. */
    public static void check(Activity activity, String phrase, boolean block, EditText keyUses) {
        android.app.ProgressDialog wait = new android.app.ProgressDialog(activity);
        wait.setMessage(Language.msg(l10n_future_auditing));
        // 2.2.218 (onboarding audit #10): the check can be cancelled - a slow archive or a long derivation no longer
        // holds the restore screen. A cancelled check drops its result and closes its connection.
        java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        AuditApi api = new AuditApi(activity);
        wait.setCancelable(true);
        wait.setCanceledOnTouchOutside(false);
        wait.setButton(android.content.DialogInterface.BUTTON_NEGATIVE, activity.getText(android.R.string.cancel),
                (d, w) -> d.cancel());
        wait.setOnCancelListener(d -> { if (cancelled.compareAndSet(false, true)) api.onDestroy(); });
        wait.show();
        WORK.execute(() -> {
            if (cancelled.get()) return;
            final List<KeyAudit.LocalKey> keys;
            final List<String> pks = new ArrayList<>(), hex = new ArrayList<>();
            final List<MinimaAddress.Result> addresses = new ArrayList<>();
            try {
                keys = keys(phrase, done -> activity.runOnUiThread(() -> {
                    if (!activity.isFinishing() && !activity.isDestroyed() && done < 96)
                        wait.setMessage(Language.msg(l10n_keyuses_progress, done));
                    else if (!activity.isFinishing() && !activity.isDestroyed())
                        wait.setMessage(Language.msg(l10n_future_auditing));
                }));
                for (KeyAudit.LocalKey k : keys) {
                    MinimaAddress.Result a = MinimaAddress.fromPublicKey(k.publicKey);
                    pks.add(k.publicKey); addresses.add(a); hex.add(a == null ? null : a.hex);
                }
            } catch (RuntimeException e) {
                if (cancelled.get()) return;
                activity.runOnUiThread(() -> done(activity, wait, api,
                        Language.msg(l10n_keyuses_unavailable)));
                return;
            }
            if (cancelled.get()) return;
            activity.runOnUiThread(() -> { if (!cancelled.get()) api.audit(pks, hex, new AuditApi.Cb() {
                @Override public void onResult(List<KeyAudit.Usage> usage, List<KeyAudit.Reuse> reuse, long tip) {
                    if (cancelled.get()) return;
                    KeyAudit.Result r = KeyAudit.join(keys, usage, reuse, addresses);
                    done(activity, wait, api, report(activity, r, tip, block, keyUses));
                }
                @Override public void onError(String message) {
                    if (cancelled.get()) return;
                    done(activity, wait, api, Language.join(Language.msg(R.string.l10n_keyhealth_unchecked), "\n\n",
                            Language.msg(l10n_future_error_audit_connection)));
                }
            }); });
        });
    }

    private static CharSequence report(Activity activity, KeyAudit.Result r, long tip, boolean block, EditText keyUses) {
        List<CharSequence> parts = new ArrayList<>();
        if (r.derivationMismatch) {
            parts.add(Language.msg(l10n_keyuses_mismatch));
        } else {
            if (r.verdict == KeyAudit.Verdict.REUSE_RISK) parts.add(Language.msg(l10n_keyuses_reuse_title));
            else if (r.verdict == KeyAudit.Verdict.OK) parts.add(Language.msg(l10n_future_clear_audit));
            if (block) {
                parts.add(Language.msg(l10n_keyuses_block_note));
                // 2.2.168 (emulator): block positions come from the block, but the node still takes no less than
                // 1000 - fill that in so Proceed is not refused; a higher typed number is never lowered.
                String typed = keyUses.getText().toString();
                long shown = raisedFloor(typed, com.eurobuddha.minimacore.main.ResyncJob.MIN_KEY_USES);
                if (!Long.toString(shown).equals(typed.trim())) keyUses.setText(Long.toString(shown));
            } else {
                // highest classic spend blocks + 256, never below the node's own floor (2.2.166: an unused phrase gave
                // 256, which Proceed then refused as out of range)
                long archive = Math.max(com.eurobuddha.minimacore.main.ResyncJob.MIN_KEY_USES, r.recommendedKeyUses);
                String typed = keyUses.getText().toString();
                long shown = raisedFloor(typed, archive);
                com.eurobuddha.minimacore.main.backup.KeyHealth.remember(keyUses, archive);
                if (shown <= Integer.MAX_VALUE && !Long.toString(shown).equals(typed.trim())) keyUses.setText(Long.toString(shown));
                parts.add(Language.msg(R.string.l10n_onboard_archive_floor, Long.toString(archive)));
            }
        }
        parts.add(Language.msg(l10n_keyuses_coverage, tip > 0 ? Long.toString(tip) : "—"));
        List<Object> spaced = new ArrayList<>();
        for (CharSequence part : parts) { if (!spaced.isEmpty()) spaced.add("\n\n"); spaced.add(part); }
        return Language.join(spaced.toArray());
    }

    private static void done(Activity activity, android.app.ProgressDialog wait, AuditApi api, CharSequence message) {
        api.onDestroy();
        if (activity.isFinishing() || activity.isDestroyed()) return;
        wait.dismiss();
        com.eurobuddha.minimacore.utils.logger.showDialog(activity,
                Language.msg(R.string.l10n_onboard_archive_check), message);
    }
}
