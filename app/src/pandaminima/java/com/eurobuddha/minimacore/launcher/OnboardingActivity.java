package com.eurobuddha.minimacore.launcher;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.Bundle;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import com.eurobuddha.minimacore.R;
import static com.eurobuddha.minimacore.i18n.R.string.*;
import com.eurobuddha.minimacore.i18n.Language;
import com.eurobuddha.minimacore.integrated.PandamoniumDestinations;
import com.eurobuddha.minimacore.integrated.PandamoniumHooks;
import com.eurobuddha.minimacore.launcher.newwallet.NewWalletActivity;
import com.eurobuddha.minimacore.launcher.restore.RestoreWalletSyncActivity;
import com.eurobuddha.minimacore.main.StartupMode;
import com.eurobuddha.minimacore.utils.KeyboardInsets;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 2.2.160: PandaMinima's first run (owner, 19 Dec 2026), the same questions as Pandamonium Desktop's onboarding.js:
 * Do you already have a wallet → which one (Classic 64 keys / Block 32 keys / not sure) → for Classic, move to block
 * keys (minimaWallet keeps the 64 classic addresses) or keep classic → choose apps (all optional) → new wallet / restore.
 *
 * The answers fix the KEY MODE before any key exists (main_prefs PARAM_CLASSIC_MODE, read by StartupMode) and hide the
 * apps not picked (Pandamonium's own hide switch). Every app stays switchable later from the Apps tab. Nothing is sent
 * anywhere and no key is made here.
 */
public class OnboardingActivity extends AppCompatActivity {

    /** Wallet route: a new wallet, a block-keys wallet, a classic wallet kept classic, or a classic wallet moved to block keys. */
    static final String NEW = "new", BLOCK = "block", CLASSIC = "classic", MIGRATE = "migrate";
    static final String PREFS = "pandaminima_onboarding", KEY_ROUTE = "route", KEY_APPS = "apps";

    /** Always present: the host, ETH (inside the wallet), KeyUses (Backup & Recovery) and the Dexicon tab. */
    static final Set<String> ALWAYS = new HashSet<>(java.util.Arrays.asList(
            "com.eurobuddha.minimacore.main.MainActivity", "com.eurobuddha.ethwallet.MainActivity",
            "com.eurobuddha.keyreuses.MainActivity", PandamoniumDestinations.DEXICON));
    static final String MINIMA_WALLET = "com.eurobuddha.wallet.MainActivity";

    private TextView title, body, note;
    private LinearLayout options;
    private String route;
    private final Set<String> picked = new HashSet<>();
    private Runnable step;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        // 2.2.165 (review): a wallet exists (e.g. this screen came back from the back stack after process death) - the
        // questions must never run again over it: they rewrite the key mode.
        if (getSharedPreferences("main_prefs", MODE_PRIVATE).getBoolean("SEED_SET", false)) { finish(); return; }
        setContentView(R.layout.pandaminima_onboarding);
        Toolbar tb = findViewById(R.id.onboard_toolbar);
        tb.setTitle("");
        setSupportActionBar(tb);
        findViewById(R.id.onboard_language).setOnClickListener(v -> Language.choose(this, false));
        KeyboardInsets.install(this, findViewById(R.id.onboard_main), tb);
        LauncherActivity.FIRST_RUN = this;
        Language.setText(findViewById(R.id.onboard_eyebrow), Language.msg(R.string.l10n_onboard_title));
        title = findViewById(R.id.onboard_title);
        body = findViewById(R.id.onboard_body);
        note = findViewById(R.id.onboard_note);
        options = findViewById(R.id.onboard_options);
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        route = saved != null ? saved.getString(KEY_ROUTE) : null;
        String apps = saved != null ? saved.getString(KEY_APPS) : p.getString(KEY_APPS, null);
        if (apps != null) for (String c : apps.split(",")) if (!c.isEmpty()) picked.add(c);
        // 2.2.216 (onboarding audit #2): after Reset Minima the boxes start from the apps that are on NOW (the Apps tab
        // may have changed them since the first run), not from the first run's list.
        if (saved == null && apps != null) {
            picked.clear();
            for (int id : choosable())
                if (PandamoniumHooks.integratedEnabled(this, id)) picked.add(PandamoniumDestinations.CLASSES[id]);
        }
        if (com.eurobuddha.minimacore.main.blockmove.BlockMoveState.isConverting(this)) { moveRestore(); return; }
        if (route == null) welcome(); else apps();
    }

    /** 2.2.174: the node was wiped by Move to block-based keys. No questions: block mode, the app choice kept, straight
     *  to the restore screen (key uses filled in there from the move). */
    private void moveRestore() {
        route = BLOCK;
        step = null;
        options.removeAllViews();
        Language.setText(title, Language.msg(R.string.l10n_move_rebuild_onboard_title));
        body.setVisibility(View.VISIBLE);
        Language.setText(body, Language.msg(R.string.l10n_move_rebuild_onboard,
                String.valueOf(com.eurobuddha.minimacore.main.blockmove.BlockMoveState.restoreKeyUses(this))));
        button(true, R.string.l10n_onboard_continue, v -> {
            if (continuing) return;
            continuing = true;
            // 2.2.179: a wipe that was cut short (the app stopped while it deleted) is finished here, before any node
            // starts: the node folder is the app's files folder (MinimaService "-data").
            if (!com.eurobuddha.minimacore.main.blockmove.BlockMoveState.wipeFinished(this)) {
                // 2.2.197 (review #4): the folder the wipe was deleting (the node's, files/1.1), not the whole files
                // folder - MAX# chats live beside it in files/maxchat and are kept; the keets key goes back in.
                String dir = getSharedPreferences("pandaminima_blockmove", MODE_PRIVATE).getString("wipeDir", "");
                java.io.File node = dir.isEmpty() ? new java.io.File(getFilesDir(), org.minima.system.params.GlobalParams.MINIMA_BASE_VERSION) : new java.io.File(dir);
                if (node.getAbsolutePath().startsWith(getFilesDir().getAbsolutePath() + java.io.File.separator))
                    org.minima.utils.MiniFile.deleteFileOrFolder(node.getAbsolutePath(), node);
                com.eurobuddha.minimacore.main.MainActivity.returnKeetsIdentity(this);
                com.eurobuddha.minimacore.main.MainActivity.wipeAppState(this);   // 2.2.187: pairings, RPC, extra params
                com.eurobuddha.minimacore.main.blockmove.BlockMoveState.wipeFinishedNow(this);
            }
            getSharedPreferences("main_prefs", MODE_PRIVATE).edit().putBoolean(StartupMode.PREF_CLASSIC_MODE, false).commit();
            startActivity(new Intent(this, RestoreWalletSyncActivity.class));
        });
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString(KEY_ROUTE, route);
        out.putString(KEY_APPS, String.join(",", picked));
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        Language.configurationChanged(this);
    }

    @Override protected void onDestroy() {
        if (LauncherActivity.FIRST_RUN == this) LauncherActivity.FIRST_RUN = null;
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        if (step == null) super.onBackPressed(); else step.run();
    }

    // ---- steps ------------------------------------------------------------------------------------------------

    private void welcome() {
        route = null;   // 2.2.185: a route belongs to the app-choice step only; a restored screen never resumes an old one
        show(R.string.l10n_onboard_welcome, 0, null);
        button(true, R.string.l10n_onboard_new, v -> { route = NEW; apps(); });
        button(false, R.string.l10n_onboard_have, v -> type());
        button(false, l10n_menu_params, v -> startActivity(new Intent(this, com.eurobuddha.minimacore.main.ParamsActivity.class)));
    }

    private void type() {
        route = null;
        show(R.string.l10n_onboard_type, R.string.l10n_onboard_type_help, this::welcome);
        button(true, R.string.l10n_onboard_classic, v -> keep());
        button(false, R.string.l10n_onboard_block, v -> { route = BLOCK; apps(); });
        button(false, R.string.l10n_onboard_unsure, v -> Language.setText(note, Language.msg(R.string.l10n_onboard_unsure_help)));
        // 2.2.164: moving from one of the old apps (they cannot be updated: their signing key is lost).
        button(false, R.string.l10n_onboard_move_title, v -> com.eurobuddha.minimacore.utils.logger.showDialog(this,
                Language.msg(R.string.l10n_onboard_move_title), Language.msg(R.string.l10n_onboard_move_body)));
    }

    private void keep() {
        route = null;
        show(R.string.l10n_onboard_keep_title, R.string.l10n_onboard_keep_help, this::type);
        button(true, R.string.l10n_onboard_move, v -> { route = MIGRATE; picked.add(MINIMA_WALLET); apps(); });
        button(false, R.string.l10n_onboard_keep, v -> { route = CLASSIC; picked.remove(MINIMA_WALLET); apps(); });
    }

    private void apps() {
        show(R.string.l10n_onboard_apps, R.string.l10n_onboard_apps_help,
                NEW.equals(route) ? this::welcome : BLOCK.equals(route) ? this::type : this::keep);
        for (int id : choosable()) {
            String cls = PandamoniumDestinations.CLASSES[id];
            CheckBox box = new CheckBox(this);
            box.setText(PandamoniumDestinations.NAMES[id]);
            box.setTextColor(getResources().getColor(R.color.core_text, getTheme()));
            box.setMinHeight(Math.round(48 * getResources().getDisplayMetrics().density));
            box.setChecked(picked.contains(cls));
            box.setOnCheckedChangeListener((b, on) -> { if (on) picked.add(cls); else picked.remove(cls); });
            options.addView(box);
        }
        button(true, R.string.l10n_onboard_continue, v -> finishChoices());
    }

    /** The optional apps, in Pandamonium's list order. */
    static List<Integer> choosable() {
        List<Integer> out = new ArrayList<>();
        for (int i = 1; i < PandamoniumDestinations.CLASSES.length; i++)
            if (!ALWAYS.contains(PandamoniumDestinations.CLASSES[i])) out.add(i);
        return out;
    }

    /** Store the key mode and the app choice, then go on to the existing new-wallet / restore screens. */
    private boolean continuing;   // 2.2.165: one tap starts one wallet screen

    @Override protected void onResume() { super.onResume(); continuing = false; }

    private void finishChoices() {
        if (continuing) return;
        continuing = true;
        boolean classic = CLASSIC.equals(route);
        getSharedPreferences("main_prefs", MODE_PRIVATE).edit()
                .putBoolean(StartupMode.PREF_CLASSIC_MODE, classic).commit();   // 2.2.185: on disk before the wallet screens read it
        for (int id : choosable()) {
            boolean on = picked.contains(PandamoniumDestinations.CLASSES[id]);
            PandamoniumHooks.setIntegratedEnabled(this, id, on);
            // 2.2.216 (onboarding audit #6): an app left unticked is also frozen - no background work, no battery -
            // until it is opened again. Refused (left only hidden) while it has money in flight.
            if (!on) PandamoniumHooks.setIntegratedFrozen(this, id, true);
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString(KEY_ROUTE, route).putString(KEY_APPS, String.join(",", picked)).apply();
        startActivity(new Intent(this, NEW.equals(route) ? NewWalletActivity.class : RestoreWalletSyncActivity.class));
    }

    // ---- view helpers -----------------------------------------------------------------------------------------

    private int shows;

    private void show(int question, int help, Runnable back) {
        step = back;
        final int shown = ++shows;
        options.removeAllViews();
        Language.setText(title, Language.msg(question));
        if (help == 0) { body.setVisibility(View.GONE); }
        else { body.setVisibility(View.VISIBLE); Language.setText(body, Language.msg(help)); }
        Language.setText(note, "");
        if (back != null) {
            View b = getLayoutInflater().inflate(R.layout.pandaminima_onboarding_outlined, options, false);
            Language.setText((TextView) b, Language.msg(R.string.l10n_onboard_back));
            b.setOnClickListener(v -> back.run());
            // 2.2.185: only the step still on screen gets its Back button (two quick taps used to add two).
            options.post(() -> { if (shown == shows) options.addView(b); });
        }
    }

    private void button(boolean primary, int label, View.OnClickListener click) {
        View b = getLayoutInflater().inflate(primary ? R.layout.pandaminima_onboarding_primary
                : R.layout.pandaminima_onboarding_outlined, options, false);
        Language.setText((TextView) b, Language.msg(label));
        b.setOnClickListener(click);
        options.addView(b);
    }
}
