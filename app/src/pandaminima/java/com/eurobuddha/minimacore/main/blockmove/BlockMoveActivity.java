package com.eurobuddha.minimacore.main.blockmove;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import com.eurobuddha.account.WordEntry;
import com.eurobuddha.minimacore.R;
import com.eurobuddha.minimacore.i18n.Language;
import com.eurobuddha.minimacore.main.SeedEntry;
import com.eurobuddha.minimacore.main.StartupMode;
import com.eurobuddha.minimacore.utils.MinimaCMD;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.json.JSONArray;
import org.json.JSONObject;
import org.minima.objects.base.MiniData;

/**
 * 2.2.170 (PandaMinima, Move to block-based keys, step 2): Backup &amp; Recovery → checks → seed choice → report.
 * 2.2.171 (step 3): report → fresh read → one-tap confirm → node-signed batches to the destination → chain watcher
 * (resumes here after process death; never re-plans a journalled batch). The rebuild is step 4. What is kept is
 * {@link BlockMoveState}: the choice kind, the destination address and the sweep journal - never a phrase, seed or key.
 *
 * Checks, all before any phrase is chosen: classic mode; node started with its keys; tip block recent (synced); no open
 * Dexicon trade (owner: refuse, no "continue anyway"); the node's stored phrase hashes to its stored seed and its first
 * classic keys equal BlockMoveKeys' derivation on this phone (guard 1b); coins held by scripts stop the move.
 * The screen is FLAG_SECURE throughout (phrases, words and ETH private keys are shown here); it does not recreate on
 * rotation, so a phrase never goes through saved state.
 */
public class BlockMoveActivity extends AppCompatActivity {

    /** Keys compared in guard 1b: enough to prove base → private seed → TreeKey → public key on this device. */
    static final int NODE_CHECK_KEYS = 4;

    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView title, body, note;
    private LinearLayout options;
    private boolean busy, resumed, following;
    /** The destination derived on this screen from the chosen phrase (the sweep refuses any other). */
    private String reportDest;

    // Held in memory only, for this screen's life.
    private BlockMovePlan plan;
    private MiniData currentBase;
    private String chosenPhrase;
    private boolean chosenAny;
    private String kind;
    /** 2.2.178: the busiest classic key's uses and the tip block, read in the checks (see BlockMoveKeys.classicUsesLimit). */
    private long maxClassicUses = -1, tipBlock;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        setContentView(R.layout.pandaminima_onboarding);
        Toolbar tb = findViewById(R.id.onboard_toolbar);
        tb.setTitle("");
        setSupportActionBar(tb);
        findViewById(R.id.onboard_language).setVisibility(View.GONE);
        Language.setText(findViewById(R.id.onboard_eyebrow), Language.msg(R.string.l10n_move_title));
        title = findViewById(R.id.onboard_title);
        body = findViewById(R.id.onboard_body);
        note = findViewById(R.id.onboard_note);
        options = findViewById(R.id.onboard_options);
        String stage = BlockMoveState.stage(this);
        // 2.2.187: a finished move does not lock a classic wallet out of moving: a classic node (restored later) starts
        // a new move; the block node that the move made keeps its report.
        if (BlockMoveState.DONE.equals(stage) && !com.eurobuddha.minimacore.main.StartupMode.usesBlockKeys(
                getSharedPreferences("main_prefs", MODE_PRIVATE))) { BlockMoveState.clear(this); stage = null; }
        // 2.2.171: once a batch is journalled the move resumes at the watcher; it is never planned again.
        if (BlockMoveState.CONVERTING.equals(stage) || BlockMoveState.DONE.equals(stage)) afterRebuild();
        else if (BlockMoveState.SWEEPING.equals(stage) || BlockMoveState.SWEPT.equals(stage)) follow();
        else intro();
    }

    @Override protected void onResume() {
        super.onResume(); resumed = true;
        if (following) ui.post(poll);
        if (checkingDone) ui.post(donePoll);
    }
    @Override protected void onPause() { super.onPause(); resumed = false; ui.removeCallbacks(poll); ui.removeCallbacks(donePoll); }

    /** 2.2.188: work after the screen closed is dropped (the executor is shut down, never interrupted). */
    private void background(Runnable r) {
        try { work.execute(r); } catch (java.util.concurrent.RejectedExecutionException closed) { /* screen gone */ }
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        // 2.2.188 (review #5): never interrupt a command in flight - an interrupted txnpost may still be posted.
        work.shutdown();
        chosenPhrase = null; currentBase = null;
    }

    // ---- 1. intro + checks ----------------------------------------------------------------------------------

    private void intro() {
        show(R.string.l10n_move_title, Language.msg(R.string.l10n_move_intro));
        button(true, R.string.l10n_move_start, v -> runChecks());
        button(false, R.string.l10n_move_cancel, v -> finish());
    }

    private void runChecks() {
        if (busy) return;
        if (StartupMode.usesBlockKeys(getSharedPreferences("main_prefs", MODE_PRIVATE))) {
            stop(Language.msg(R.string.l10n_move_not_classic)); return;
        }
        String trading = com.eurobuddha.minimacore.integrated.PandamoniumHooks.tradingInFlight(this);
        if (trading != null) { stop(Language.msg(R.string.l10n_move_trading, trading)); return; }
        busy = true;
        show(R.string.l10n_move_title, Language.msg(R.string.l10n_move_checking));
        background(() -> {
            CharSequence problem;
            try { problem = check(); }
            catch (Exception e) { problem = Language.msg(R.string.l10n_move_error, String.valueOf(e.getMessage())); }
            final CharSequence p = problem;
            ui.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                busy = false;
                if (p != null) stop(p); else seedChoice();
            });
        });
    }

    /** Off the UI thread. Returns the reason to stop, or null when every check passed (plan + currentBase set). */
    private CharSequence check() throws Exception {
        if (!com.eurobuddha.minimacore.main.backup.NodeKeys.read().ready) return Language.msg(R.string.l10n_move_not_ready);
        JSONObject block = response("block");
        long tip = block.optLong("timemilli", 0);
        if (!BlockMovePlan.synced(tip, System.currentTimeMillis()))
            return Language.msg(R.string.l10n_move_not_synced, Language.stamp(tip, "yMMMdHms"));
        JSONObject vault = response("vault");
        if (BlockMovePlan.truthy(vault.opt("locked")) || vault.optString("phrase").isEmpty() || vault.optString("seed").isEmpty())
            return Language.msg(R.string.l10n_move_locked);
        JSONArray keys = response("keys").optJSONArray("keys");
        List<String> pks = new ArrayList<>();
        for (int i = 0; keys != null && i < keys.length(); i++) pks.add(keys.getJSONObject(i).optString("publickey"));
        maxClassicUses = BlockMoveKeys.maxUses(keys);
        try { tipBlock = Long.parseLong(block.optString("block", "0")); } catch (NumberFormatException e) { tipBlock = 0; }
        if (!BlockMoveKeys.matchesNode(vault.optString("phrase"), vault.optString("seed"), pks, NODE_CHECK_KEYS))
            return Language.msg(R.string.l10n_move_keys_mismatch);
        currentBase = new MiniData(vault.optString("seed"));
        JSONArray coins = cmd("coins relevant:true").optJSONArray("response");
        JSONArray scripts = cmd("scripts").optJSONArray("response");
        if (coins == null || scripts == null) throw new IllegalStateException("the node did not list its coins");
        plan = BlockMovePlan.of(coins, scripts, new java.util.HashSet<>(pks));
        if (!plan.notMovable.isEmpty()) return Language.msg(R.string.l10n_move_script_coins, plan.notMovableText());
        return null;
    }

    /** The in-process node reply as org.json (MinimaCMD returns Minima's own JSON type). */
    private static JSONObject cmd(String command) {
        org.minima.utils.json.JSONObject r = MinimaCMD.execute(command);
        if (r == null) throw new IllegalStateException(command + " failed");
        try { return new JSONObject(r.toString()); }
        catch (org.json.JSONException e) { throw new IllegalStateException(command + " failed"); }
    }

    private static JSONObject response(String command) {
        JSONObject r = cmd(command);
        if (r == null || !BlockMovePlan.truthy(r.opt("status")) || r.optJSONObject("response") == null)
            throw new IllegalStateException(command + " failed");
        return r.optJSONObject("response");
    }

    // ---- 2. seed choice --------------------------------------------------------------------------------------

    private void seedChoice() {
        // 2.2.178: the phrase may be kept only while no classic key has reached the one-time keys block mode signs with.
        boolean keep = samePhraseAllowed();
        show(R.string.l10n_move_seed_title, Language.msg(R.string.l10n_move_seed_help));
        // 2.2.239 (owner): the keep choice is always on screen. When it cannot be taken it is greyed out with the reason
        // directly under it; hiding it left the user typing their own phrase into "My own phrase", which then refused it.
        View same = button(keep, R.string.l10n_move_seed_same, keep ? v -> { kind = BlockMoveState.SAME; chosenPhrase = null; derive(); } : null);
        if (!keep) {
            same.setEnabled(false);
            same.setAlpha(0.45f);
            TextView why = new TextView(this);
            Language.setText(why, samePhraseRefusal());
            why.setTextColor(getColor(R.color.core_text));
            why.setTextSize(13f);
            why.setPadding(0, dp(4), 0, dp(16));
            options.addView(why);
        }
        button(!keep, R.string.l10n_move_seed_new, v -> newWords());
        button(false, R.string.l10n_move_seed_any, v -> ownPhrase());
        button(false, R.string.l10n_move_cancel, v -> finish());
    }

    /** Every sweepable coin may cost its key one more signature before the wipe. */
    private boolean samePhraseAllowed() {
        return BlockMoveKeys.samePhraseSafe(maxClassicUses, (plan == null ? 0 : plan.sweepable.size()) + BlockMoveKeys.SAME_PHRASE_MARGIN, tipBlock);
    }

    private CharSequence samePhraseRefusal() {
        return Language.msg(R.string.l10n_move_seed_same_unsafe, maxClassicUses < 0 ? "?" : String.valueOf(maxClassicUses),
                String.valueOf(BlockMoveKeys.classicUsesLimit(tipBlock)));
    }

    private void newWords() {
        String[] words = org.minima.utils.BIP39.getNewWordList();
        show(R.string.l10n_move_words_title, Language.msg(R.string.l10n_move_words_help));
        TextView list = new TextView(this);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < words.length; i++) b.append(i + 1).append(". ").append(words[i]).append(i % 3 == 2 ? "\n" : "    ");
        list.setText(b.toString().trim());
        list.setTextIsSelectable(false);
        list.setTextSize(16f);
        list.setTypeface(android.graphics.Typeface.MONOSPACE);
        list.setTextColor(getColor(R.color.core_text));
        list.setPadding(0, 0, 0, dp(16));
        options.addView(list);
        final String shown = org.minima.utils.BIP39.cleanSeedPhrase(String.join(" ", words));
        button(true, R.string.l10n_move_words_done, v -> typeBack(shown));
        button(false, R.string.l10n_move_cancel, v -> seedChoice());
    }

    private void typeBack(String shown) {
        show(R.string.l10n_move_typeback_title, null);
        WordEntry w = new WordEntry(this, getColor(R.color.core_text), null, null);
        options.addView(w.view);
        button(true, R.string.l10n_onboard_continue, v -> {
            String typed = w.phrase();
            if (typed == null) { Language.setText(note, w.problem()); return; }
            if (!shown.equals(org.minima.utils.BIP39.cleanSeedPhrase(typed))) {
                Language.setText(note, Language.msg(R.string.l10n_move_typeback_wrong)); return;
            }
            kind = BlockMoveState.NEW; chosenPhrase = shown; chosenAny = false;
            derive();
        });
        button(false, R.string.l10n_onboard_back, v -> seedChoice());
    }

    private void ownPhrase() {
        show(R.string.l10n_move_any_title, Language.join(Language.msg(R.string.l10n_move_any_help), "\n\n",
                Language.msg(R.string.l10n_move_any_classic, String.valueOf(BlockMoveKeys.classicUsesLimit(tipBlock)))));
        WordEntry w = SeedEntry.create(this);
        options.addView(w.view);
        button(true, R.string.l10n_onboard_continue, v -> SeedEntry.resolve(this, w, (phrase, asTyped) -> {
            MiniData base = BlockMoveKeys.baseSeed(phrase, asTyped);
            if (currentBase != null && base.isEqual(currentBase)) {
                Language.setText(note, samePhraseAllowed() ? Language.msg(R.string.l10n_move_any_same)
                        : Language.join(Language.msg(R.string.l10n_move_any_same_blocked), "\n\n", samePhraseRefusal()));
                return;
            }
            kind = BlockMoveState.ANY; chosenPhrase = phrase; chosenAny = asTyped;
            derive();
        }));
        button(false, R.string.l10n_onboard_back, v -> seedChoice());
    }

    // ---- 3. report -------------------------------------------------------------------------------------------

    private void derive() {
        if (busy) return;
        busy = true;
        show(R.string.l10n_move_report_title, Language.msg(R.string.l10n_move_deriving));
        final String phrase = chosenPhrase;
        final boolean any = chosenAny;
        final MiniData current = currentBase;
        if (phrase == null && !samePhraseAllowed()) { busy = false; stop(samePhraseRefusal()); return; }
        background(() -> {
            Report r = null; String error = null;
            try {
                MiniData newBase = phrase == null ? current : BlockMoveKeys.baseSeed(phrase, any);
                r = new Report();
                r.dest = BlockMoveKeys.destination(newBase);
                r.sameSeed = newBase.isEqual(current);
                r.ethOld = BlockMoveKeys.eth(current).address();
                r.ethNew = r.sameSeed ? r.ethOld : BlockMoveKeys.eth(newBase).address();
            } catch (Exception e) { error = String.valueOf(e.getMessage()); }
            final Report fr = r; final String fe = error;
            ui.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                busy = false;
                if (fr == null) stop(Language.msg(R.string.l10n_move_error, fe)); else report(fr);
            });
        });
    }

    static final class Report { BlockMoveKeys.Key dest; boolean sameSeed; String ethOld, ethNew; }

    private void report(Report r) {
        List<Object> parts = new ArrayList<>();
        parts.add(Language.msg(R.string.l10n_move_report_dest, r.dest.mx));
        parts.add(plan.nothingToSweep() ? Language.msg(R.string.l10n_move_report_nothing)
                : Language.msg(R.string.l10n_move_report_coins, plan.totalsText()));
        boolean ethImported = !"node".equals(getSharedPreferences("ethwallet", MODE_PRIVATE).getString("source", "node"));
        if (ethImported) parts.add(Language.msg(R.string.l10n_move_report_eth_imported, r.ethNew));   // 2.2.230: the wipe moves ETH to this seed
        else if (r.sameSeed) parts.add(Language.msg(R.string.l10n_move_report_eth_same, r.ethOld));
        else parts.add(Language.msg(R.string.l10n_move_report_eth_new, r.ethOld, r.ethNew));
        if (!r.sameSeed) parts.add(Language.msg(R.string.l10n_move_report_ids));
        CharSequence none = Language.msg(R.string.l10n_move_report_chat_none);
        String keets = com.eurobuddha.minimacore.main.backup.ChatBackup.currentKeetsPubkey();
        String max = com.eurobuddha.minimacore.maxchat.MaxChat.permanentAddress();
        parts.add(Language.msg(R.string.l10n_move_report_chat,
                keets == null || keets.isEmpty() ? none : keets, max == null || max.isEmpty() ? none : max));
        parts.add(Language.msg(R.string.l10n_move_report_lost));
        parts.add(Language.msg(R.string.l10n_move_report_later));
        List<Object> spaced = new ArrayList<>();
        for (Object p : parts) { if (!spaced.isEmpty()) spaced.add("\n\n"); spaced.add(p); }

        show(R.string.l10n_move_report_title, null);
        TextView text = new TextView(this);
        Language.setText(text, Language.join(spaced.toArray()));
        text.setTextIsSelectable(false);
        text.setTextColor(getColor(R.color.core_text));
        text.setPadding(0, 0, 0, dp(16));
        options.addView(text);
        BlockMoveState.save(this, kind, r.dest.address, r.dest.mx);
        reportDest = r.dest.address;
        button(true, R.string.l10n_move_continue, v -> prepareSweep());
        if (!r.sameSeed) button(false, R.string.l10n_move_eth_keys, v -> revealEth());   // 2.2.230: imported too - the ETH Wallet follows the new seed
        button(false, R.string.l10n_move_cancel, v -> { BlockMoveState.clear(this); finish(); });
    }

    /** Old and new ETH private keys, derived only when asked, shown once, never copied, logged or kept. */
    private void revealEth() {
        if (currentBase == null) return;
        MiniData newBase = chosenPhrase == null ? currentBase : BlockMoveKeys.baseSeed(chosenPhrase, chosenAny);
        com.eurobuddha.ethwallet.eth.EthWallet now = BlockMoveKeys.eth(currentBase), next = BlockMoveKeys.eth(newBase);
        TextView t = new TextView(this);
        t.setTextIsSelectable(false);
        t.setTypeface(android.graphics.Typeface.MONOSPACE);
        t.setPadding(dp(24), dp(12), dp(24), 0);
        Language.setText(t, Language.msg(R.string.l10n_move_eth_keys_body,
                now.address(), now.privateKeyHex(), next.address(), next.privateKeyHex()));
        androidx.appcompat.app.AlertDialog d = new com.eurobuddha.minimacore.i18n.LanguageDialog(this)
                .setTitle(Language.msg(R.string.l10n_move_eth_keys))
                .setView(t)
                .setPositiveButton(Language.msg(android.R.string.ok), null)
                .create();
        // A dialog is its own window: FLAG_SECURE before it shows (as VaultActivity's phrase dialog).
        d.getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        d.show();
    }

    // ---- 4. the sweep (2.2.171, step 3) ------------------------------------------------------------------------

    /** The node as {@link BlockMoveSweep} sees it: full replies as org.json; never throws. */
    static final BlockMoveSweep.Node NODE = command -> {
        try { return cmd(command); } catch (RuntimeException e) { return null; }
    };

    private BlockMoveSweepPrep prep;

    /** Fresh read of the node, then the one-tap confirm. */
    private void prepareSweep() {
        if (busy) return;
        String trading = com.eurobuddha.minimacore.integrated.PandamoniumHooks.tradingInFlight(this);
        if (trading != null) { stop(Language.msg(R.string.l10n_move_trading, trading)); return; }
        final String dest = BlockMoveState.destination(this);
        if (reportDest == null || !reportDest.equalsIgnoreCase(dest)) { stop(Language.msg(R.string.l10n_move_sweep_dest_changed)); return; }
        busy = true;
        show(R.string.l10n_move_sweep_title, Language.msg(R.string.l10n_move_checking));
        final BlockMoveSweep.Store store = BlockMoveState.store(this);
        background(() -> {
            BlockMoveSweepPrep p; CharSequence why = null;
            try { p = BlockMoveSweepPrep.read(NODE, store.jobs()); }
            catch (Exception e) { p = null; why = Language.msg(R.string.l10n_move_error, String.valueOf(e.getMessage())); }
            final BlockMoveSweepPrep fp = p; final CharSequence fw = why;
            ui.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                busy = false;
                if (fp == null) { stop(fw); return; }
                confirmSweep(fp);
            });
        });
    }

    private void confirmSweep(BlockMoveSweepPrep p) {
        pauseFollow();   // 2.2.202 (review): the watcher's 20 s redraw must not replace this screen
        if (p.stopReason == BlockMoveSweepPrep.NOT_SYNCED) { stop(Language.msg(R.string.l10n_move_not_synced, Language.stamp(p.tipMillis, "yMMMdHms"))); return; }
        if (p.stopReason == BlockMoveSweepPrep.SCRIPT_COINS) { stop(Language.msg(R.string.l10n_move_script_coins, p.detail)); return; }
        if (p.stopReason == BlockMoveSweepPrep.YOUNG) { stop(Language.msg(R.string.l10n_move_sweep_young)); return; }
        if (p.stopReason == BlockMoveSweepPrep.SKIPPED) { stop(Language.msg(R.string.l10n_move_sweep_skipped, p.detail)); return; }
        if (p.plan.batches.isEmpty()) {
            if (BlockMoveSweep.allConfirmed(BlockMoveState.store(this).jobs()) || BlockMoveState.store(this).jobs().length() == 0) {
                BlockMoveState.stage(this, BlockMoveState.SWEPT);
                follow();
            } else follow();
            return;
        }
        prep = p;
        show(R.string.l10n_move_sweep_title, null);
        TextView text = new TextView(this);
        Language.setText(text, Language.msg(R.string.l10n_move_sweep_body, p.totals.totalsText(), BlockMoveState.destinationMx(this),
                String.valueOf(p.plan.batches.size()), String.valueOf(p.plan.signatures)));
        text.setTextIsSelectable(false);
        text.setTextColor(getColor(R.color.core_text));
        text.setPadding(0, 0, 0, dp(16));
        options.addView(text);
        if (!p.totals.stayBehind.isEmpty()) {   // 2.2.198 (review #8): listed in full, never a stop
            TextView behind = new TextView(this);
            Language.setText(behind, Language.msg(R.string.l10n_move_stay_behind, p.totals.stayBehindText()));
            behind.setTextIsSelectable(true);
            behind.setTextColor(getColor(R.color.core_text_mid));
            behind.setPadding(0, 0, 0, dp(16));
            options.addView(behind);
        }
        button(true, R.string.l10n_move_sweep_send, v -> sendAll());
        button(false, R.string.l10n_move_cancel, v -> {
            if (BlockMoveState.store(this).jobs().length() == 0) BlockMoveState.clear(this);
            finish();
        });
    }

    /** One tap: every batch, in order; stops at the first one that is not posted cleanly. */
    private void sendAll() {
        if (busy || prep == null) return;
        busy = true;
        final BlockMoveSweepPrep p = prep;
        prep = null;
        final String dest = BlockMoveState.destination(this);
        final BlockMoveSweep.Store store = BlockMoveState.store(this);
        BlockMoveState.stage(this, BlockMoveState.SWEEPING);
        SENDING = true;
        show(R.string.l10n_move_sweep_title, Language.msg(R.string.l10n_move_sweep_sending, "1", String.valueOf(p.plan.batches.size())));
        background(() -> {
            String stopped = null;
            long stamp = System.currentTimeMillis();
            for (int i = 0; i < p.plan.batches.size(); i++) {
                final int n = i + 1;
                ui.post(() -> Language.setText(body, Language.msg(R.string.l10n_move_sweep_sending, String.valueOf(n), String.valueOf(p.plan.batches.size()))));
                BlockMoveSweep.Result r;
                try { r = BlockMoveSweep.send(NODE, store, p.plan.batches.get(i), "blockmove_" + stamp + "_" + n, dest, System.currentTimeMillis()); }
                catch (RuntimeException e) { stopped = String.valueOf(e.getMessage()); break; }
                if (!BlockMoveSweep.POSTED.equals(r.status)) { stopped = p.plan.batches.get(i).label + ": " + r.problem; break; }
            }
            SENDING = false;
            final String fs = stopped;
            ui.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                busy = false;
                follow();
                if (fs != null) Language.setText(note, Language.msg(R.string.l10n_move_sweep_stopped, fs));
            });
        });
    }

    private final Runnable poll = new Runnable() { @Override public void run() { refreshFollow(); } };
    /** 2.2.192: a send is running in this process (a reopened screen must not treat its RESERVED batch as abandoned). */
    private static volatile boolean SENDING;

    /** The watcher: every batch with its full txpow id and status; polls the chain every 20 s while visible. */
    private void follow() {
        following = true;
        show(R.string.l10n_move_follow_title, null);
        renderFollow(BlockMoveState.store(this).jobs(), null);
        ui.removeCallbacks(poll);
        if (resumed) ui.post(poll);
    }

    private void refreshFollow() {
        if (busy || !following) return;
        busy = true;
        final BlockMoveSweep.Store store = BlockMoveState.store(this);
        final boolean swept = BlockMoveState.SWEPT.equals(BlockMoveState.stage(this));
        background(() -> {
            BlockMoveSweepPrep rest = null;
            List<String> gone = new ArrayList<>();
            try {
                if (!SENDING) BlockMoveSweep.abandonReserved(NODE, store);
                BlockMoveSweep.follow(NODE, store);
                // 2.2.192 (review #7): read what is left whenever nothing is on its way - also with no batch journalled
                // or only released / not-sent ones - so the watcher always has a way forward.
                if (!BlockMoveSweep.waiting(store.jobs()) || swept) rest = BlockMoveSweepPrep.read(NODE, store.jobs());
                JSONArray now = store.jobs();
                for (int i = 0; i < now.length(); i++)
                    if (BlockMoveSweep.inputsGone(NODE, now.optJSONObject(i), System.currentTimeMillis())) gone.add(now.optJSONObject(i).optString("id"));
            } catch (Exception ignored) { }
            final BlockMoveSweepPrep fr = rest;
            goneIds = gone;
            ui.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                busy = false;
                if (!following) return;   // 2.2.202: another screen took over while this read ran
                JSONArray jobs = store.jobs();
                if (fr != null && fr.stopReason == BlockMoveSweepPrep.OK && fr.plan.batches.isEmpty()
                        && fr.totals.notMovable.isEmpty()) BlockMoveState.stage(this, BlockMoveState.SWEPT);
                renderFollow(jobs, fr);
                ui.removeCallbacks(poll);
                if (resumed && following && !BlockMoveState.SWEPT.equals(BlockMoveState.stage(this))) ui.postDelayed(poll, 20_000);
            });
        });
    }

    private void renderFollow(JSONArray jobs, BlockMoveSweepPrep rest) {
        options.removeAllViews();
        boolean swept = BlockMoveState.SWEPT.equals(BlockMoveState.stage(this));
        List<Object> lines = new ArrayList<>();
        boolean waiting = false;
        for (int i = 0; i < jobs.length(); i++) {
            JSONObject j = jobs.optJSONObject(i);
            if (j == null) continue;
            String st = j.optString("status");
            CharSequence what;
            if (BlockMoveSweep.CONFIRMED.equals(st)) what = Language.msg(R.string.l10n_move_st_confirmed, j.optString("block"));
            else if (BlockMoveSweep.POSTED.equals(st)) { what = Language.msg(R.string.l10n_move_st_posted); waiting = true; }
            else if (BlockMoveSweep.POSTING.equals(st) || BlockMoveSweep.RESERVED.equals(st)) { what = Language.msg(R.string.l10n_move_st_posting); waiting = true; }
            else if (BlockMoveSweep.REFUSED.equals(st)) what = Language.msg(R.string.l10n_move_st_refused, j.optString("why"));
            else what = Language.msg(R.string.l10n_move_st_released);
            if (!lines.isEmpty()) lines.add("\n\n");
            lines.add(j.optString("label") + "\n");
            lines.add(what);
            // The transaction id survives mining; the TxPoW id txnpost returned may not (emulator, 20 Dec 2026).
            String tx = j.optString("tx");
            if (!tx.isEmpty()) lines.add("\n" + Language.msg(R.string.l10n_move_follow_tx, tx));
            JSONArray out = j.optJSONArray("out");
            for (int k = 0; out != null && k < out.length(); k++) lines.add("\n" + Language.msg(R.string.l10n_move_follow_coin, out.optString(k)));
        }
        Language.setText(title, Language.msg(swept ? R.string.l10n_move_swept_title : R.string.l10n_move_follow_title));
        if (swept) Language.setText(body, Language.msg(R.string.l10n_move_swept, BlockMoveState.destinationMx(this)));
        else Language.setText(body, Language.msg(R.string.l10n_move_follow_body));
        body.setVisibility(View.VISIBLE);
        TextView t = new TextView(this);
        Language.setText(t, lines.isEmpty() ? "" : Language.join(lines.toArray()));
        t.setTextIsSelectable(true);
        t.setTextColor(getColor(R.color.core_text));
        t.setPadding(0, 0, 0, dp(16));
        options.addView(t);
        if (!swept && !waiting && rest != null && rest.stopReason == BlockMoveSweepPrep.OK && !rest.plan.batches.isEmpty()) {
            TextView more = new TextView(this);
            Language.setText(more, Language.msg(R.string.l10n_move_more_coins, rest.totals.totalsText()));
            more.setTextColor(getColor(R.color.core_text));
            more.setPadding(0, 0, 0, dp(16));
            options.addView(more);
            final BlockMoveSweepPrep fr = rest;
            button(true, R.string.l10n_move_follow_rest, v -> { reportDest = BlockMoveState.destination(this); confirmSweep(fr); });
        } else if (!swept && !waiting) {
            // 2.2.192: nothing on its way and no plan read (or a stop reason): Send the rest reads again and says why.
            button(true, R.string.l10n_move_follow_rest, v -> { reportDest = BlockMoveState.destination(this); prepareSweep(); });
        }
        if (waiting) button(false, R.string.l10n_move_follow_release, v -> releaseStuck());
        if (waiting && !goneIds.isEmpty()) button(false, R.string.l10n_move_inputs_gone, v -> acceptGone());
        if (swept) button(true, R.string.l10n_move_rebuild, v -> rebuildIntro());
        button(!hasButtons(), R.string.l10n_move_follow_close, v -> finish());
    }

    private boolean hasButtons() { return options.getChildCount() > 1; }

    /** 2.2.202: another screen of the move is showing - the watcher stops redrawing until follow() shows it again. */
    private void pauseFollow() { following = false; ui.removeCallbacks(poll); }

    /** 2.2.199 (review #3): posted batches whose coins have left the old addresses (read in refreshFollow). */
    private volatile List<String> goneIds = new ArrayList<>();

    private void acceptGone() {
        final List<String> ids = new ArrayList<>(goneIds);
        if (ids.isEmpty()) return;
        new com.eurobuddha.minimacore.i18n.LanguageDialog(this)
                .setTitle(Language.msg(R.string.l10n_move_inputs_gone))
                .setMessage(Language.msg(R.string.l10n_move_inputs_gone_body, BlockMoveState.destinationMx(this)))
                .setPositiveButton(Language.msg(R.string.l10n_move_inputs_gone), (d, w) -> {
                    BlockMoveSweep.Store store = BlockMoveState.store(this);
                    for (String id : ids) {
                        try { BlockMoveSweep.acceptInputsGone(store, id); } catch (IllegalStateException alreadyMoved) { }
                    }
                    goneIds = new ArrayList<>();
                    refreshFollow();
                })
                .setNegativeButton(Language.msg(android.R.string.cancel), null)
                .show();
    }

    /** 2.2.199 (review #3): one follow pass, off the UI thread, when the app opens with a move sweeping - so a batch is
     *  confirmed while its output is still visible to the node, not only while the move screen is open. */
    public static void followInBackground(android.content.Context c) {
        if (SENDING || !BlockMoveState.SWEEPING.equals(BlockMoveState.stage(c))) return;
        final android.content.Context app = c.getApplicationContext();
        new Thread(() -> {
            try { BlockMoveSweep.follow(NODE, BlockMoveState.store(app)); }
            catch (RuntimeException e) { com.eurobuddha.minimacore.utils.logger.log("Move follow at start: " + e); }
        }, "blockmove-follow").start();
    }

    /** True when a batch of the move reached the chain (then the destination must hold something). */
    private boolean movedAnything() {
        JSONArray jobs = BlockMoveState.store(this).jobs();
        for (int i = 0; i < jobs.length(); i++)
            if (jobs.optJSONObject(i) != null && BlockMoveSweep.CONFIRMED.equals(jobs.optJSONObject(i).optString("status"))) return true;
        return false;
    }


    private void releaseStuck() {
        if (busy) return;
        busy = true;
        final BlockMoveSweep.Store store = BlockMoveState.store(this);
        background(() -> {
            List<String> released = new ArrayList<>();
            JSONArray jobs = store.jobs();
            for (int i = 0; i < jobs.length(); i++) {
                JSONObject j = jobs.optJSONObject(i);
                if (j != null && BlockMoveSweep.release(NODE, store, j.optString("id"), System.currentTimeMillis()) == null)
                    released.add(j.optString("label"));
            }
            ui.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                busy = false;
                follow();
                Language.setText(note, released.isEmpty() ? Language.msg(R.string.l10n_move_follow_release_none)
                        : Language.msg(R.string.l10n_move_follow_released, String.join(", ", released)));
            });
        });
    }

    // ---- 5. the rebuild (2.2.174, step 4) ---------------------------------------------------------------------

    /** Backups first (recommended), then the phrase. Only reachable once every batch is on chain (stage swept). */
    private void rebuildIntro() {
        if (!BlockMoveState.SWEPT.equals(BlockMoveState.stage(this))) { follow(); return; }
        following = false;
        ui.removeCallbacks(poll);
        show(R.string.l10n_move_rebuild_title, Language.msg(R.string.l10n_move_rebuild_body, BlockMoveState.destinationMx(this)));
        button(false, R.string.l10n_move_rebuild_chat, v -> startActivity(new android.content.Intent(this,
                com.eurobuddha.minimacore.main.backup.ChatBackupActivity.class)));
        button(false, R.string.l10n_move_rebuild_node, v -> startActivity(new android.content.Intent(this,
                com.eurobuddha.minimacore.main.backup.BackupCreateActivity.class)));
        button(true, R.string.l10n_move_rebuild_next, v -> rebuildPhrase());
        button(false, R.string.l10n_onboard_back, v -> follow());
    }

    /** The phrase must make the journalled destination before anything is wiped (guard 2). */
    private void rebuildPhrase() {
        show(R.string.l10n_move_rebuild_phrase_title, null);
        WordEntry w = SeedEntry.create(this);
        options.addView(w.view);
        button(true, R.string.l10n_onboard_continue, v -> SeedEntry.resolve(this, w, (phrase, asTyped) -> {
            if (busy) return;
            busy = true;
            Language.setText(note, Language.msg(R.string.l10n_move_rebuild_checking));
            final String dest = BlockMoveState.destination(this);
            background(() -> {
                String eth = null; boolean match = false; String problem = null;
                try {
                    MiniData base = BlockMoveKeys.baseSeed(phrase, asTyped);
                    match = dest != null && dest.equalsIgnoreCase(BlockMoveKeys.destination(base).address);
                    if (match) eth = BlockMoveKeys.eth(base).address();
                } catch (Exception e) { problem = String.valueOf(e.getMessage()); }
                final boolean fm = match; final String fe = eth, fp = problem;
                ui.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    busy = false;
                    if (fp != null) { Language.setText(note, Language.msg(R.string.l10n_move_error, fp)); return; }
                    if (!fm) { Language.setText(note, Language.msg(R.string.l10n_move_rebuild_wrong, BlockMoveState.destinationMx(this))); return; }
                    rebuildConfirm(fe);
                });
            });
        }));
        button(false, R.string.l10n_onboard_back, v -> rebuildIntro());
    }

    private void rebuildConfirm(String ethExpected) {
        if (busy) return;
        busy = true;
        background(() -> {
            long tip = 0;
            try { tip = Long.parseLong(response("block").optString("block", "0")); } catch (Exception ignored) { }
            // 2.2.178: the sweep signed with the classic keys. Keeping the phrase is checked again on the figures as
            // they are now, with nothing left to sign: a key that reached the limit must not go on in block mode.
            long uses = 0; boolean same = BlockMoveState.SAME.equals(BlockMoveState.kind(this));
            if (same && tip > 0) {
                try { uses = BlockMoveKeys.maxUses(response("keys").optJSONArray("keys")); } catch (Exception e) { uses = -1; }
            }
            // 2.2.179: "swept" can be old. Anything that arrived at the old addresses since is swept first.
            final boolean leftover = leftoverNow();
            final long ft = tip, fu = uses;
            final boolean unsafe = same && !BlockMoveKeys.samePhraseSafe(uses, 0, tip);
            ui.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                busy = false;
                if (ft <= 0) { stop(Language.msg(R.string.l10n_move_not_ready)); return; }
                if (leftover) { backToSweep(); return; }
                if (unsafe) {
                    stop(Language.msg(R.string.l10n_move_seed_same_late, fu < 0 ? "?" : String.valueOf(fu),
                            String.valueOf(BlockMoveKeys.classicUsesLimit(ft)), BlockMoveState.destinationMx(this)));
                    return;
                }
                show(R.string.l10n_move_rebuild_confirm_title, Language.msg(R.string.l10n_move_rebuild_confirm,
                        String.valueOf(ft + BlockMoveState.KEYUSES_MARGIN), BlockMoveState.destinationMx(this)));
                button(true, R.string.l10n_move_rebuild_go, v -> wipeAndRebuild(ethExpected, ft));
                button(false, R.string.l10n_move_cancel, v -> rebuildIntro());
            });
        });
    }

    /** Record the public identities, fix block mode, then MainActivity's own wipe (Reset Minima's path, no second
     *  question) restarts the app into the restore screens. Open Dexicon trades refuse here too. */
    private void wipeAndRebuild(String ethExpected, long tip) {
        if (busy) return;
        String trading = com.eurobuddha.minimacore.integrated.PandamoniumHooks.tradingInFlight(this);
        if (trading != null) { stop(Language.msg(R.string.l10n_move_trading, trading)); return; }
        if (!BlockMoveState.SWEPT.equals(BlockMoveState.stage(this))) { follow(); return; }
        busy = true;
        // 2.2.193 (review #14): the old addresses are read again at the tap, not only when the confirmation was drawn -
        // a coin that arrived while it sat on screen is swept before anything is wiped. The identities are read here
        // too, off the UI thread (the keets one asks the sidecar).
        background(() -> {
            final boolean leftover = leftoverNow();
            final String keets = com.eurobuddha.minimacore.main.backup.ChatBackup.currentKeetsPubkey();
            final String max = com.eurobuddha.minimacore.maxchat.MaxChat.permanentAddress();
            ui.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                busy = false;
                if (leftover) { backToSweep(); return; }
                if (!BlockMoveState.SWEPT.equals(BlockMoveState.stage(this))) { follow(); return; }
                boolean nodeEth = "node".equals(getSharedPreferences("ethwallet", MODE_PRIVATE).getString("source", "node"));
                BlockMoveState.converting(this, keets, max, nodeEth ? ethExpected : "", tip);
                // 2.2.179: the key mode is NOT changed here. It changes after the wipe, on the restore screens
                // (OnboardingActivity moveRestore), so an app that stops before the wipe still starts its classic node.
                startActivity(new android.content.Intent(this, com.eurobuddha.minimacore.main.MainActivity.class)
                        .putExtra(WIPE_EXTRA, true)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP));
                finish();
            });
        });
    }

    /** Background thread: true when any coin is left at the old addresses, or the read failed (fails closed). */
    private boolean leftoverNow() {
        try {
            BlockMoveSweepPrep rest = BlockMoveSweepPrep.read(NODE, BlockMoveState.store(this).jobs());
            return !(rest.stopReason == BlockMoveSweepPrep.OK && rest.plan.batches.isEmpty() && rest.totals.notMovable.isEmpty());
        } catch (Exception e) { return true; }
    }

    private void backToSweep() {
        BlockMoveState.stage(this, BlockMoveState.SWEEPING);
        android.widget.Toast.makeText(this, Language.msg(R.string.l10n_move_rebuild_leftover), android.widget.Toast.LENGTH_LONG).show();
        follow();
    }

    /** MainActivity (main source) reads this extra by name; it wipes only while the move is converting. */
    public static final String WIPE_EXTRA = "pandaminima_blockmove_wipe";

    // ---- 6. after the rebuild: the post-check ----------------------------------------------------------------

    private boolean checkingDone;
    private final Runnable donePoll = new Runnable() { @Override public void run() { refreshDone(); } };

    private void afterRebuild() {
        checkingDone = true;
        show(R.string.l10n_move_done_title, Language.msg(R.string.l10n_move_done_checking));
        if (resumed) ui.post(donePoll);
    }

    /** A MAX# address is MAX#&lt;identity public key&gt;#&lt;relay's Mx address&gt;@&lt;relay host&gt;: the relay part changes
     *  whenever the node picks another relay (emulator, 2.2.175), the identity is what must survive the move. */
    static String maxIdentity(String address) {
        if (address == null) return "";
        int second = address.startsWith("MAX#") ? address.indexOf('#', 4) : -1;
        return second > 0 ? address.substring(0, second) : address;
    }

    static final class Done { boolean ready, owned, keetsOk, maxOk, ethOk; String balance = "", keets = "", max = "", eth = ""; }

    private void refreshDone() {
        if (busy || !checkingDone) return;
        busy = true;
        final String dest = BlockMoveState.destination(this);
        final String keetsBefore = BlockMoveState.before(this, "keets"), maxBefore = BlockMoveState.before(this, "max"),
                ethBefore = BlockMoveState.before(this, "eth");
        background(() -> {
            Done d = new Done();
            try {
                d.ready = com.eurobuddha.minimacore.main.backup.NodeKeys.read().ready
                        && BlockMovePlan.synced(response("block").optLong("timemilli", 0), System.currentTimeMillis());
                if (d.ready) {
                    JSONObject ca = response("checkaddress address:" + dest);
                    d.owned = BlockMovePlan.truthy(ca.opt("relevant")) && BlockMovePlan.truthy(ca.opt("simple"));
                    d.balance = BlockMoveSweepPrep.balanceAt(NODE, dest);
                    d.keets = com.eurobuddha.minimacore.main.backup.ChatBackup.currentKeetsPubkey();
                    d.max = com.eurobuddha.minimacore.maxchat.MaxChat.permanentAddress();
                    d.keetsOk = keetsBefore.isEmpty() || keetsBefore.equals(d.keets);
                    d.maxOk = maxBefore.isEmpty() || maxIdentity(maxBefore).equals(maxIdentity(d.max));
                    if (ethBefore.isEmpty()) d.ethOk = true;
                    else {
                        JSONObject vault = response("vault");
                        if (!vault.optString("seed").isEmpty()) d.eth = BlockMoveKeys.eth(new MiniData(vault.optString("seed"))).address();
                        d.ethOk = ethBefore.equalsIgnoreCase(d.eth);
                    }
                }
            } catch (Exception e) { d.ready = false; }
            final Done fd = d;
            ui.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                busy = false;
                renderDone(fd, keetsBefore, maxBefore, ethBefore);
                ui.removeCallbacks(donePoll);
                boolean ok = fd.ready && fd.owned && (!fd.balance.isEmpty() || !movedAnything()) && fd.keetsOk && fd.maxOk && fd.ethOk;
                if (ok && !BlockMoveState.DONE.equals(BlockMoveState.stage(this))) BlockMoveState.stage(this, BlockMoveState.DONE);
                if (!ok && resumed && checkingDone) ui.postDelayed(donePoll, 20_000);
            });
        });
    }

    private void renderDone(Done d, String keetsBefore, String maxBefore, String ethBefore) {
        options.removeAllViews();
        Language.setText(title, Language.msg(R.string.l10n_move_done_title));
        body.setVisibility(View.VISIBLE);
        if (!d.ready) { Language.setText(body, Language.msg(R.string.l10n_move_done_syncing)); button(false, R.string.l10n_move_follow_close, v -> finish()); return; }
        List<Object> lines = new ArrayList<>();
        lines.add((d.owned ? "✓ " : "✗ ")); lines.add(Language.msg(R.string.l10n_move_done_dest, BlockMoveState.destinationMx(this)));
        lines.add("\n\n" + (d.balance.isEmpty() ? "✗ " : "✓ "));
        lines.add(Language.msg(R.string.l10n_move_done_balance, d.balance.isEmpty() ? Language.msg(R.string.l10n_move_done_none) : d.balance));
        lines.add("\n\n" + (d.keetsOk ? "✓ " : "✗ "));
        lines.add(Language.msg(R.string.l10n_move_done_keets, d.keetsOk ? (d.keets.isEmpty() ? keetsBefore : d.keets)
                : Language.msg(R.string.l10n_move_done_changed, keetsBefore, d.keets)));
        lines.add("\n\n" + (d.maxOk ? "✓ " : "✗ "));
        lines.add(Language.msg(R.string.l10n_move_done_max, d.maxOk ? (d.max.isEmpty() ? maxBefore : d.max)
                : Language.msg(R.string.l10n_move_done_changed, maxBefore, d.max)));
        if (!ethBefore.isEmpty()) {
            lines.add("\n\n" + (d.ethOk ? "✓ " : "✗ "));
            lines.add(Language.msg(R.string.l10n_move_done_eth, d.ethOk ? d.eth : Language.msg(R.string.l10n_move_done_changed, ethBefore, d.eth)));
        }
        boolean ok = d.owned && (!d.balance.isEmpty() || !movedAnything()) && d.keetsOk && d.maxOk && d.ethOk;
        lines.add("\n\n"); lines.add(Language.msg(ok ? R.string.l10n_move_done_ok : R.string.l10n_move_done_bad));
        Language.setText(body, Language.join(lines.toArray()));
        if (ok) button(true, R.string.l10n_move_done_finish, v -> finish());
        else {
            // 2.2.192 (review #10): a check that cannot pass (keets not running, no MAX# relay, a balance that arrives
            // later) must not keep the move converting for ever - that forces its words on every later restore.
            button(false, R.string.l10n_move_done_accept, v -> new com.eurobuddha.minimacore.i18n.LanguageDialog(this)
                    .setTitle(Language.msg(R.string.l10n_move_done_accept))
                    .setMessage(Language.msg(R.string.l10n_move_done_accept_body, BlockMoveState.destinationMx(this)))
                    .setPositiveButton(Language.msg(R.string.l10n_move_done_accept), (dd, w) -> {
                        BlockMoveState.stage(this, BlockMoveState.DONE);
                        checkingDone = false;
                        finish();
                    })
                    .setNegativeButton(Language.msg(android.R.string.cancel), null)
                    .show());
            button(false, R.string.l10n_move_follow_close, v -> finish());
        }
    }

    // ---- view helpers (as OnboardingActivity) ------------------------------------------------------------------

    private void stop(CharSequence why) {
        pauseFollow();
        show(R.string.l10n_move_title, why);
        button(true, android.R.string.ok, v -> finish());
    }

    private void show(int heading, CharSequence text) {
        options.removeAllViews();
        Language.setText(title, Language.msg(heading));
        if (text == null) body.setVisibility(View.GONE);
        else { body.setVisibility(View.VISIBLE); Language.setText(body, text); }
        Language.setText(note, "");
    }

    private View button(boolean primary, int label, View.OnClickListener click) {
        View b = getLayoutInflater().inflate(primary ? R.layout.pandaminima_onboarding_primary
                : R.layout.pandaminima_onboarding_outlined, options, false);
        Language.setText((TextView) b, Language.msg(label));
        if (click != null) b.setOnClickListener(click);
        options.addView(b);
        return b;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
