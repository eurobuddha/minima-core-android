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
 * NOTHING is sent and nothing on the node changes here (the sweep is step 3, the rebuild step 4). The only thing kept
 * is {@link BlockMoveState}: the choice kind and the destination address - never a phrase, seed or key.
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
    private boolean busy;

    // Held in memory only, for this screen's life.
    private BlockMovePlan plan;
    private MiniData currentBase;
    private String chosenPhrase;
    private boolean chosenAny;
    private String kind;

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
        intro();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        work.shutdownNow();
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
        work.execute(() -> {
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
        if (!BlockMoveKeys.matchesNode(vault.optString("phrase"), vault.optString("seed"), pks, NODE_CHECK_KEYS))
            return Language.msg(R.string.l10n_move_keys_mismatch);
        currentBase = new MiniData(vault.optString("seed"));
        JSONArray coins = cmd("coins relevant:true").optJSONArray("response");
        JSONArray scripts = cmd("scripts").optJSONArray("response");
        if (coins == null || scripts == null) throw new IllegalStateException("the node did not list its coins");
        plan = BlockMovePlan.of(coins, scripts);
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
        show(R.string.l10n_move_seed_title, Language.msg(R.string.l10n_move_seed_help));
        button(true, R.string.l10n_move_seed_same, v -> { kind = BlockMoveState.SAME; chosenPhrase = null; derive(); });
        button(false, R.string.l10n_move_seed_new, v -> newWords());
        button(false, R.string.l10n_move_seed_any, v -> ownPhrase());
        button(false, R.string.l10n_move_cancel, v -> finish());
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
        show(R.string.l10n_move_any_title, Language.msg(R.string.l10n_move_any_help));
        WordEntry w = SeedEntry.create(this);
        options.addView(w.view);
        button(true, R.string.l10n_onboard_continue, v -> SeedEntry.resolve(this, w, (phrase, asTyped) -> {
            MiniData base = BlockMoveKeys.baseSeed(phrase, asTyped);
            if (currentBase != null && base.isEqual(currentBase)) {
                Language.setText(note, Language.msg(R.string.l10n_move_any_same)); return;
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
        work.execute(() -> {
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
        if (ethImported) parts.add(Language.msg(R.string.l10n_move_report_eth_imported));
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
        button(true, R.string.l10n_move_continue, v -> Language.setText(note, Language.msg(R.string.l10n_move_next_version)));
        if (!ethImported && !r.sameSeed) button(false, R.string.l10n_move_eth_keys, v -> revealEth());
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

    // ---- view helpers (as OnboardingActivity) ------------------------------------------------------------------

    private void stop(CharSequence why) {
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

    private void button(boolean primary, int label, View.OnClickListener click) {
        View b = getLayoutInflater().inflate(primary ? R.layout.pandaminima_onboarding_primary
                : R.layout.pandaminima_onboarding_outlined, options, false);
        Language.setText((TextView) b, Language.msg(label));
        b.setOnClickListener(click);
        options.addView(b);
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
