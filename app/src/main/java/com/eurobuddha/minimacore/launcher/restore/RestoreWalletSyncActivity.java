package com.eurobuddha.minimacore.launcher.restore;


import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import org.minima.utils.BIP39;
import com.eurobuddha.minimacore.R;
import com.eurobuddha.minimacore.i18n.Language;
import static com.eurobuddha.minimacore.i18n.R.string.*;
import com.eurobuddha.minimacore.utils.KeyboardInsets;
import com.eurobuddha.minimacore.main.ResyncJob;
import com.eurobuddha.minimacore.launcher.LauncherActivity;
import com.eurobuddha.minimacore.utils.logger;

public class RestoreWalletSyncActivity extends AppCompatActivity {

    EditText mSeedInput;
    com.eurobuddha.account.WordEntry mWords;
    EditText mKeyUsesInput;

    EditText mMegaNode;
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.restorewallet_activity);


        Toolbar tb = findViewById(R.id.toolbar);
        Language.toolbarTitle(tb, Language.msg(l10n_launcher_restore_wallet));
        setSupportActionBar(tb);
        KeyboardInsets.install(this, findViewById(R.id.restorewallet_main), tb);

        boolean block = com.eurobuddha.minimacore.main.StartupMode.usesBlockKeys(
                getSharedPreferences("main_prefs", MODE_PRIVATE));
        CharSequence intro = Language.msg(com.eurobuddha.minimacore.BuildConfig.PANDAMONIUM
                ? l10n_restore_intro_pandamonium : block ? l10n_restore_intro_block : l10n_restore_intro_classic);
        if (com.eurobuddha.minimacore.BuildConfig.PANDAMONIUM) {
            intro = Language.join(Language.msg(block ? l10n_drawer_block_mode : l10n_drawer_classic_mode), "\n\n", intro);
        }
        Language.setText(findViewById(R.id.restorewallet_intro), intro);
        Language.setText(findViewById(R.id.restorewallet_keyuses_label), Language.msg(
                com.eurobuddha.minimacore.BuildConfig.BLOCK_KEYUSES ? l10n_restore_key_uses_floor : l10n_restore_key_uses));

        mSeedInput      = findViewById(R.id.restorewallet_seed);
        mKeyUsesInput   = findViewById(R.id.restorewallet_keyuses);
        mMegaNode       = findViewById(R.id.restorewallet_megammr);

        // Guided boxes (one per word) + "My phrase is not 24 list words" - SeedEntry / WordEntry, 13 Nov 2026.
        mWords = com.eurobuddha.minimacore.main.SeedEntry.replace(this, mSeedInput,
                findViewById(R.id.restorewallet_button_check));

        if (com.eurobuddha.minimacore.BuildConfig.PANDAMINIMA) addArchiveCheck(block);
        // 2.2.174, PandaMinima: the restore after Move to block-based keys - key uses = the tip when the wipe was decided
        // plus a margin (BlockMoveState.restoreKeyUses, kept in "pandaminima_blockmove" across the wipe).
        if (com.eurobuddha.minimacore.BuildConfig.PANDAMINIMA) {
            android.content.SharedPreferences move = getSharedPreferences("pandaminima_blockmove", MODE_PRIVATE);
            if ("converting".equals(move.getString("stage", null)) && move.getInt("keyuses", 0) > 0)
                mKeyUsesInput.setText(String.valueOf(move.getInt("keyuses", 0)));
        }

        Button proceedbutton = findViewById(R.id.restorewallet_button_proceed);
        proceedbutton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // Boxes -> Minima's own form; any-phrase -> as typed; list words typed in any-phrase -> the user chooses
                // (SeedEntry.resolve). The node starts with -anyseed, so this exact string is what it hashes.
                com.eurobuddha.minimacore.main.SeedEntry.resolve(RestoreWalletSyncActivity.this, mWords, (seed, asTyped) -> moveCheck(seed, asTyped));
            }
        });
    }

    /** 2.2.179, PandaMinima only: the restore after Move to block-based keys takes only the phrase that makes the
     *  move's destination, and key uses not below the move's figure (BlockMoveState.restoreCheck, by name). */
    private boolean mMoveChecking;
    private void moveCheck(String seed, boolean asTyped) {
        if (!com.eurobuddha.minimacore.BuildConfig.PANDAMINIMA
                || !"converting".equals(getSharedPreferences("pandaminima_blockmove", MODE_PRIVATE).getString("stage", null))) {
            checkThenProceed(seed); return;
        }
        if (mMoveChecking) return;
        final int keyuses;
        try { keyuses = Integer.parseInt(mKeyUsesInput.getText().toString().trim()); }
        catch (NumberFormatException e) { proceed(seed); return; }   // proceed() says so
        mMoveChecking = true;
        new Thread(() -> {
            int result = 1;
            try {
                result = (Integer) Class.forName("com.eurobuddha.minimacore.main.blockmove.BlockMoveState")
                        .getMethod("restoreCheck", android.content.Context.class, String.class, boolean.class, int.class)
                        .invoke(null, getApplicationContext(), seed, asTyped, keyuses);
            } catch (ReflectiveOperationException | RuntimeException e) {
                logger.log("Move restore check failed: " + e);   // fails closed: treated as the wrong phrase
            }
            final int r = result;
            runOnUiThread(() -> {
                mMoveChecking = false;
                if (isFinishing() || isDestroyed()) return;
                android.content.SharedPreferences move = getSharedPreferences("pandaminima_blockmove", MODE_PRIVATE);
                // The move's texts are PandaMinima's own resources: found by name, no other bear carries them.
                int wrong = getResources().getIdentifier("l10n_move_rebuild_wrong", "string", getPackageName());
                int low = getResources().getIdentifier("l10n_move_restore_keyuses", "string", getPackageName());
                if (wrong == 0 || low == 0) return;
                if (r == 1) showDialog(Language.msg(l10n_restore_key_uses), Language.msg(wrong, move.getString("destMx", "")));
                else if (r == 2) {
                    mKeyUsesInput.setText(String.valueOf(move.getInt("keyuses", 0)));
                    showDialog(Language.msg(l10n_restore_key_uses), Language.msg(low, String.valueOf(move.getInt("keyuses", 0))));
                } else if (!String.valueOf(keyuses).equals(mKeyUsesInput.getText().toString().trim())) {
                    moveCheck(seed, asTyped);   // 2.2.193 (review #14): the box changed during the check - check what is there now
                } else checkThenProceed(seed);
            });
        }, "move-restore-check").start();
    }

    /** 2.2.190 (review #1), PandaMinima's first-run route "Minima Classic > Move to block-based keys": a classic phrase
     *  restored in block mode. Its block and classic keys share their top one-time keys (BlockMoveKeysTest), so this
     *  asks first, once, with the limit for the typed block (BlockMoveKeys.classicUsesLimit, by name). */
    private boolean mMigrateAsked;

    private void checkThenProceed(String seed) {
        if (com.eurobuddha.minimacore.BuildConfig.PANDAMINIMA && !mMigrateAsked
                && "migrate".equals(getSharedPreferences("pandaminima_onboarding", MODE_PRIVATE).getString("route", null))
                && !getSharedPreferences("main_prefs", MODE_PRIVATE).getBoolean("SEED_SET", false)) {
            int title = getResources().getIdentifier("l10n_migrate_shared_title", "string", getPackageName());
            int body = getResources().getIdentifier("l10n_migrate_shared_body", "string", getPackageName());
            long limit = 0;
            try {
                long typed = Long.parseLong(mKeyUsesInput.getText().toString().trim());
                limit = (Long) Class.forName("com.eurobuddha.minimacore.main.blockmove.BlockMoveKeys")
                        .getMethod("classicUsesLimit", long.class).invoke(null, typed);
            } catch (NumberFormatException notNumber) {
                proceed(seed); return;   // proceed() says so
            } catch (ReflectiveOperationException | RuntimeException e) {
                logger.log("Classic limit unavailable: " + e);
            }
            if (title != 0 && body != 0) {
                new com.eurobuddha.minimacore.i18n.LanguageDialog(this)
                        .setTitle(Language.msg(title))
                        .setMessage(Language.msg(body, Long.toString(limit)))
                        .setPositiveButton(Language.msg(l10n_wallet_continue), (d, w) -> { mMigrateAsked = true; checkThenProceed(seed); })
                        .setNegativeButton(Language.msg(l10n_common_cancel), null)
                        .show();
                return;
            }
        }
        checkThenProceedKeys(seed);
    }

    /** 2.2.162, PandaMinima only: a number below the archive's safe one asks first (KeyHealth, by name). */
    private void checkThenProceedKeys(String seed) {
        if (com.eurobuddha.minimacore.BuildConfig.PANDAMINIMA) {
            try {
                int typed = Integer.parseInt(mKeyUsesInput.getText().toString().trim());
                Object asked = Class.forName("com.eurobuddha.minimacore.main.backup.KeyHealth")
                        .getMethod("confirmLower", android.app.Activity.class, EditText.class, int.class,
                                java.util.function.IntConsumer.class)
                        .invoke(null, this, mKeyUsesInput, typed, (java.util.function.IntConsumer) n -> proceed(seed));
                if (Boolean.TRUE.equals(asked)) return;
            } catch (NumberFormatException notNumber) {
                // proceed() says so
            } catch (ReflectiveOperationException e) {
                logger.log("KeyHealth unavailable: " + e);
            }
        }
        proceed(seed);
    }

    private void proceed(String seed) {


        String keyusesstr = mKeyUsesInput.getText().toString().trim();
        int keyuses;
        try{
            keyuses = Integer.parseInt(keyusesstr);
        }catch(NumberFormatException exc){
            showDialog(Language.msg(l10n_restore_key_uses), Language.msg(l10n_restore_key_uses_integer));
            return;
        }
        //Same floor as the in-app seed rebuild: keyuses:0 says no key was ever used, and
        //a reused Winternitz index exposes the private key.
        int maxKeyUses = ResyncJob.maxKeyUses(com.eurobuddha.minimacore.main.StartupMode.usesBlockKeys(
                getSharedPreferences("main_prefs", MODE_PRIVATE)));
        if(keyuses < ResyncJob.MIN_KEY_USES || keyuses > maxKeyUses){
            showDialog(Language.msg(l10n_restore_key_uses), Language.msg(l10n_restore_key_uses_range,
                    ResyncJob.MIN_KEY_USES, maxKeyUses));
            return;
        }

        String megammr = mMegaNode.getText().toString().trim();

        //Set the prefs..
        SharedPreferences prefs = getSharedPreferences("main_prefs", MODE_PRIVATE);
        SharedPreferences.Editor editor = prefs.edit();
        editor.putBoolean("SEED_SET", true);
        editor.putString("SEED", seed);
        editor.putInt("KEYUSES", keyuses);
        editor.putString("default_peers", megammr);
        editor.commit();

        //Jump to restore wallet..
        Intent myIntent = new Intent(RestoreWalletSyncActivity.this, SeedSyncServiceActivity.class);
        RestoreWalletSyncActivity.this.startActivity(myIntent);

        //Close the main Laumcher
        LauncherActivity.finishFirstRun();

        finish();
    }

    /** 2.2.160, PandaMinima only: a "check this phrase in the KeyUses archive" button under the key-uses box. The check
     *  (launcher.RestoreArchiveCheck, PandaMinima's source set) is called by name, so no bear carries it. */
    private void addArchiveCheck(boolean block) {
        try {
            Class.forName("com.eurobuddha.minimacore.launcher.RestoreArchiveCheck")
                    .getMethod("attach", android.app.Activity.class, EditText.class,
                            com.eurobuddha.account.WordEntry.class, boolean.class)
                    .invoke(null, this, mKeyUsesInput, mWords, block);
        } catch (ReflectiveOperationException e) {
            logger.log("KeyUses archive check unavailable: " + e);
        }
    }

    public void setSeedText(String zSeed){
        mSeedInput.post(new Runnable() {
            @Override
            public void run() {
                mSeedInput.setText(zSeed);
            }
        });
    }

    private void showDialog(CharSequence title, CharSequence message) {
        logger.showDialog(this, title, message);
    }
}
