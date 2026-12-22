package com.eurobuddha.minimacore.main;

import com.eurobuddha.minimacore.BuildConfig;
import com.eurobuddha.minimacore.i18n.Language;
import static com.eurobuddha.minimacore.i18n.R.string.*;

import android.Manifest;
import androidx.appcompat.app.AlertDialog;
import com.eurobuddha.minimacore.i18n.LanguageDialog;
import android.view.View;
import android.app.ProgressDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.Menu;
import android.view.MenuItem;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.viewpager.widget.ViewPager;

import com.google.android.material.tabs.TabLayout;

import org.minima.database.MinimaDB;
import org.minima.objects.TxPoW;
import org.minima.system.params.GeneralParams;
import org.minima.utils.MiniFile;
import org.minima.utils.json.JSONObject;
import com.eurobuddha.minimacore.MinimaApplication;
import com.eurobuddha.minimacore.R;
import com.eurobuddha.minimacore.utils.KeyboardInsets;
import com.eurobuddha.minimacore.receiver.ReceiverDB;
import com.eurobuddha.minimacore.service.MinimaService;
import com.eurobuddha.minimacore.service.MinimaServiceListener;
import com.eurobuddha.minimacore.utils.MinimaCMD;
import com.eurobuddha.minimacore.utils.MinimaCMDListener;
import com.eurobuddha.minimacore.utils.logger;

import java.io.File;
import java.util.Date;


public class MainActivity extends AppCompatActivity implements ServiceConnection, MinimaServiceListener {

    public static MainActivity MAIN_ACTIVITY;

    MinimaService mMinimaService = null;

    ViewPager mMainPager;

    MainAdapter mMainAdapter;

    private final java.util.Set<AlertDialog> languageDialogs = new java.util.HashSet<>();
    private LanguageDialog languageDialog() {
        return new LanguageDialog(this) {
            @Override public AlertDialog create() {
                AlertDialog dialog = super.create();
                languageDialogs.add(dialog);
                dialog.getWindow().getDecorView().addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                    @Override public void onViewAttachedToWindow(View v) { languageDialogs.add(dialog); }
                    @Override public void onViewDetachedFromWindow(View v) { languageDialogs.remove(dialog); }
                });
                return dialog;
            }
        };
    }

    ProgressDialog mShutdownDialog = null;

    boolean WIPE_ON_SHUTDOWN = false;

    //Set by ParamsActivity's Save & Restart - the service is started again after
    //the graceful shutdown completes instead of finishing the activity
    boolean RESTART_ON_SHUTDOWN = false;

    /** 2.2.140: the version / update pill in the toolbar and the in-app update dialogs (all three bears). */
    com.eurobuddha.minimacore.update.UpdateUi mUpdateUi;

    TextView mFooterLeft;
    /** 2.2.186: the node's own key-uses line, read from `keys` (null until the node has answered). */
    private CharSequence mKeyLine;
    TextView mFooterRight;
    private boolean hostVisible;
    private final android.os.Handler displayHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final com.eurobuddha.minimacore.utils.CoalescingRefresh<JSONObject> footerRefresh =
            new com.eurobuddha.minimacore.utils.CoalescingRefresh<>(MinimaCMD.readExecutor(),
                    displayHandler::post, () -> MinimaCMD.execute("keys"), this::renderFooterKeys,
                    error -> logger.log("Footer refresh failed: " + error));

    private boolean canRenderFooter() {
        return (!BuildConfig.INTEGRATED || hostVisible) && !isFinishing() && !isDestroyed();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        //App-open lock wins over everything else: show the PIN screen before any content.
        if (com.eurobuddha.minimacore.lock.LockActivity.redirectIfLocked(this)) return;

        if (SeedSyncActivity.redirectIfPending(this)) return;

        MAIN_ACTIVITY = this;

        //Start the Service.. unless an update stopped it and is with Android's installer (2.2.141): the update
        //starts it again itself on any outcome but success.
        if (!com.eurobuddha.minimacore.update.Updater.holdsNode()) startMinimaService();

        //AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);

        setContentView(R.layout.activity_main);


        Toolbar tb = findViewById(R.id.toolbar);
        tb.setTitle("Minima Core");

        setSupportActionBar(tb);
        // SKU brand line (e.g. "BlackBear") persists under the title, like Pandamonium's brand.
        if (!BuildConfig.INTEGRATED && !BuildConfig.SHELL_BRAND.isEmpty() && getSupportActionBar() != null)
            getSupportActionBar().setSubtitle(BuildConfig.SHELL_BRAND);
        // 2.2.207 (trust review #7): with no release certificate pinned (PandaMinima until the owner's new key exists) no
        // update can ever be accepted, so none is offered - no automatic check, no download that fails at the end.
        if (!BuildConfig.UPDATE_CERT_SHA256.isEmpty())
            mUpdateUi = com.eurobuddha.minimacore.update.UpdateUi.attach(this, tb);
        KeyboardInsets.install(this, findViewById(R.id.main), tb,
                findViewById(R.id.tabs), findViewById(R.id.main_footer));

        mFooterLeft  = findViewById(R.id.main_footer_left);
        Language.setText(mFooterLeft, Language.msg(l10n_core_awaiting_blocks));
        mFooterRight = findViewById(R.id.main_footer_right);

        mMainAdapter = new MainAdapter(this);

        //Chat QR scanner: launchers must register before STARTED (SendActivity pattern).
        //No Chat tab (keets transport off) = no ChatView: register anyway, wire nothing.
        androidx.activity.result.ActivityResultLauncher<com.journeyapps.barcodescanner.ScanOptions> chatScan =
                registerForActivityResult(new com.journeyapps.barcodescanner.ScanContract(), result -> {
                    com.eurobuddha.minimacore.chat.ChatView chat =
                            (com.eurobuddha.minimacore.chat.ChatView) mMainAdapter.getChatView();
                    if (chat != null && result != null && result.getContents() != null) {
                        chat.onScanResult(result.getContents());
                    }
                });
        com.eurobuddha.minimacore.chat.ChatView chatView =
                (com.eurobuddha.minimacore.chat.ChatView) mMainAdapter.getChatView();
        if (chatView != null) chatView.setOnScanRequest(() ->
                chatScan.launch(new com.journeyapps.barcodescanner.ScanOptions()
                        .setDesiredBarcodeFormats(com.journeyapps.barcodescanner.ScanOptions.QR_CODE)
                        .setPrompt(Language.text(this, l10n_core_scan_keets))
                        .setBeepEnabled(false)
                        .setOrientationLocked(false)));

        mMainPager = findViewById(R.id.main_pager);
        mMainPager.setAdapter(mMainAdapter);

        TabLayout tabs = findViewById(R.id.tabs);
        tabs.setupWithViewPager(mMainPager);

        // Tab labels and content share the adapter positions for this build.
        tabs.getTabAt(MainAdapter.HOME_POSITION).setText(Language.text(this, BuildConfig.PANDA_SHELL ? l10n_tab_node : l10n_tab_home));
        tabs.getTabAt(MainAdapter.HOME_POSITION).setIcon(BuildConfig.PANDA_SHELL
                ? R.drawable.ic_node : R.drawable.ic_drawer_home);

        tabs.getTabAt(MainAdapter.WALLET_POSITION).setText(Language.text(this, l10n_tab_wallet));
        tabs.getTabAt(MainAdapter.WALLET_POSITION).setIcon(R.drawable.ic_minima);

        tabs.getTabAt(MainAdapter.UTILITY_POSITION).setText(Language.text(this, BuildConfig.PANDA_SHELL ? l10n_tab_history : l10n_tab_terminal));
        tabs.getTabAt(MainAdapter.UTILITY_POSITION).setIcon(R.drawable.ic_edit_note);

        tabs.getTabAt(MainAdapter.APPS_POSITION).setText(Language.text(this, l10n_tab_apps));
        tabs.getTabAt(MainAdapter.APPS_POSITION).setIcon(R.drawable.ic_dapps);

        // Pandamonium 2.2.34: Dexicon, trading on this node's own wallet (a name, not translated).
        if (MainAdapter.DEXICON_POSITION >= 0) {
            tabs.getTabAt(MainAdapter.DEXICON_POSITION).setText("Dexicon");
            tabs.getTabAt(MainAdapter.DEXICON_POSITION).setIcon(R.drawable.ic_transfer);
        }

        if (MainAdapter.CHAT_POSITION >= 0) {
            tabs.getTabAt(MainAdapter.CHAT_POSITION).setText(Language.text(this, l10n_tab_chat));
            tabs.getTabAt(MainAdapter.CHAT_POSITION).setIcon(R.drawable.ic_chat);
        }
        // 2.2.215, PandaMinima (UX audit): six tabs kept the default 12 dp padding each side, which cut "Dexicon" to
        // "Dexic..."; 2 dp gives each label the whole width of its tab.
        if (BuildConfig.PANDAMINIMA && tabs.getChildAt(0) instanceof android.view.ViewGroup) {
            android.view.ViewGroup strip = (android.view.ViewGroup) tabs.getChildAt(0);
            int pad = Math.round(2 * getResources().getDisplayMetrics().density);
            for (int i = 0; i < strip.getChildCount(); i++) {
                View tab = strip.getChildAt(i);
                tab.setPaddingRelative(pad, tab.getPaddingTop(), pad, tab.getPaddingBottom());
            }
        }

        //Slightly smaller tab icons. TabLayout has no icon-size attribute, so inset each icon to
        //shrink the glyph (~24dp -> ~18dp).
        int inset = Math.round(getResources().getDisplayMetrics().density * 3);
        for (int i = 0; i < tabs.getTabCount(); i++) {
            TabLayout.Tab t = tabs.getTabAt(i);
            if (t != null && t.getIcon() != null) {
                t.setIcon(new android.graphics.drawable.InsetDrawable(t.getIcon(), inset));
            }
        }

        tabs.setOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                // Pandamonium: an Off (hidden) Dexicon is skipped by a swipe, in the swipe's direction.
                refreshTradingTab();
                int at = tab.getPosition();
                if (at == MainAdapter.DEXICON_POSITION
                        && !com.eurobuddha.minimacore.integrated.PandamoniumHooks.tradingTabVisible(MainActivity.this)) {
                    mMainPager.setCurrentItem(lastTab > at ? at - 1 : at + 1, true);
                    return;
                }
                lastTab = at;
                //Refresh View
                mMainAdapter.selectPage(tab.getPosition());

                //Reflect the current tab in the toolbar title
                setToolbarTitle(tab.getPosition());
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {}

            @Override
            public void onTabReselected(TabLayout.Tab tab) {
                //Refresh View
                mMainAdapter.refreshPagerView(tab.getPosition());
            }
        });

        //Get Files Permission
        String[] perms = new String[]{
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
        };
        checkPermission(perms,99);

        //Notifications (chat, node health) get their OWN prompt on Android 13+: the storage
        //perms above are never granted there, so a combined request re-fires every launch
        //and two taps on "Don't allow" silently lose the notification prompt for good.
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            checkPermission(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 98);
        }

        checkBattery();

        // Pandamonium 2.2.34: back on the Dexicon tab goes to Dexicon first (its rooms, pages and dialogs), as in its own app.
        if (MainAdapter.DEXICON_POSITION >= 0) getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                BaseView t = tradingView();
                if (t != null && mMainPager != null && mMainPager.getCurrentItem() == MainAdapter.DEXICON_POSITION && t.onBack()) return;
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
                setEnabled(true);
            }
        });
        // Only on a fresh start: a recreated Activity keeps its launch intent and must not re-follow an old notification.
        if (savedInstanceState == null) openTradingTabFor(getIntent());
        if (savedInstanceState == null) blockMoveWipeFor(getIntent());
    }

    // ---- PandaMinima 2.2.174: Move to block-based keys, step 4 (the rebuild). BlockMoveActivity (PandaMinima's source
    //      set) records the move as "converting" and asks for the wipe with an extra; this Activity owns the node, so it
    //      runs Reset Minima's own path. Read by name: no other bear has the move. ----
    private static final String BLOCKMOVE_PREFS = "pandaminima_blockmove";
    private static boolean sBlockMoveChecked;
    /** Set when the wipe is asked for, cleared after it: the post-check must not fire on the old node (2.2.174 emulator). */
    private static boolean sBlockMoveWiping;

    private boolean blockMoveConverting() {
        return BuildConfig.PANDAMINIMA && "converting".equals(getSharedPreferences(BLOCKMOVE_PREFS, MODE_PRIVATE).getString("stage", null));
    }

    private void blockMoveWipeFor(android.content.Intent intent) {
        if (intent == null || !intent.getBooleanExtra("pandaminima_blockmove_wipe", false)) return;
        intent.removeExtra("pandaminima_blockmove_wipe");
        if (!blockMoveConverting() || !getSharedPreferences("main_prefs", MODE_PRIVATE).getBoolean("SEED_SET", false)) return;
        // Owner: open Dexicon trades REFUSE the move (no "continue anyway", unlike Reset's TradingGuard). Checked again
        // here, the moment before the wipe; a refusal puts the move back to "swept" with nothing wiped.
        String open = com.eurobuddha.minimacore.integrated.PandamoniumHooks.tradingInFlight(this);
        if (open != null) {
            getSharedPreferences(BLOCKMOVE_PREFS, MODE_PRIVATE).edit().putString("stage", "swept").commit();
            getSharedPreferences("main_prefs", MODE_PRIVATE).edit().putBoolean(StartupMode.PREF_CLASSIC_MODE, true).commit();
            Toast.makeText(this, open, Toast.LENGTH_LONG).show();
            return;
        }
        sBlockMoveWiping = true;
        logger.log("Move to block-based keys: WIPE STARTED");
        WIPE_ON_SHUTDOWN = true;
        shutdownMinima();
    }

    /** After the wipe: straight back to the first-run screens (PandaMinima), where the move's restore continues. */
    private void restartAfterWipe() {
        if (!BuildConfig.PANDAMINIMA) return;
        sBlockMoveWiping = false;
        sBlockMoveChecked = false;
        startActivity(new android.content.Intent(this, com.eurobuddha.minimacore.launcher.LauncherActivity.class)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK));
    }

    /** 2.2.199, PandaMinima: a move that is sweeping is followed each time the app comes to the front (by name). */
    private void blockMoveFollow() {
        if (!BuildConfig.PANDAMINIMA || !MinimaCMD.checkMinimaStarted()
                || !"sweeping".equals(getSharedPreferences(BLOCKMOVE_PREFS, MODE_PRIVATE).getString("stage", null))) return;
        try {
            Class.forName("com.eurobuddha.minimacore.main.blockmove.BlockMoveActivity")
                    .getMethod("followInBackground", android.content.Context.class).invoke(null, this);
        } catch (ReflectiveOperationException e) { logger.log("Move follow unavailable: " + e); }
    }

    /** 2.2.203, PandaMinima: a staged chat restore that failed at the node start is told once, with the way to retry. */
    private void chatRestoreFailed() {
        if (!BuildConfig.PANDAMINIMA) return;
        android.content.SharedPreferences p = getSharedPreferences("main_prefs", MODE_PRIVATE);
        String why = p.getString(com.eurobuddha.minimacore.main.backup.ChatBackup.FAILED_PREF, null);
        int title = getResources().getIdentifier("l10n_chat_restore_failed", "string", getPackageName());
        int body = getResources().getIdentifier("l10n_chat_restore_failed_body", "string", getPackageName());
        if (why == null || title == 0 || body == 0) return;
        p.edit().remove(com.eurobuddha.minimacore.main.backup.ChatBackup.FAILED_PREF).apply();
        new LanguageDialog(this).setTitle(Language.msg(title))
                .setMessage(Language.msg(body, why))
                .setPositiveButton(Language.msg(l10n_chatbak_title), (d, w) -> startActivity(new android.content.Intent(this,
                        com.eurobuddha.minimacore.main.backup.ChatBackupActivity.class)))
                .setNegativeButton(Language.msg(l10n_common_ok), null)
                .show();
    }

    /** After the restore: once per process, the move's post-check opens by itself. */
    private void blockMoveCheckAfterRestore() {
        if (sBlockMoveChecked || sBlockMoveWiping || !blockMoveConverting() || !getSharedPreferences("main_prefs", MODE_PRIVATE).getBoolean("SEED_SET", false)) return;
        if (!StartupMode.usesBlockKeys(getSharedPreferences("main_prefs", MODE_PRIVATE))) {
            // 2.2.179: converting, yet this is still the classic node - the app stopped before the wipe. Nothing was
            // wiped: the move goes back to "swept" and the rebuild is offered again from Backup & Recovery.
            android.content.SharedPreferences move = getSharedPreferences(BLOCKMOVE_PREFS, MODE_PRIVATE);
            if (move.getString("wipe", "").isEmpty()) move.edit().putString("stage", "swept").commit();
            return;
        }
        sBlockMoveChecked = true;
        startActivity(new android.content.Intent().setClassName(this, "com.eurobuddha.minimacore.main.blockmove.BlockMoveActivity"));
    }

    // ---- Pandamonium 2.2.34: the Dexicon tab is a whole screen; it gets this Activity's results, permission answers,
    //      new intents (a Dexicon notification opens the tab) and configuration changes. Other builds have no such tab. ----
    /** Pandamonium: the Dexicon tab is full screen - no top bar, tab row, dividers or footer (owner, 14 Nov: "it needs
     *  more space"). Back, or Dexicon's ✕, returns to Wallet with them restored. */
    public void setFullScreen(boolean on) {
        if (mMainPager == null) return;
        int v = on ? android.view.View.GONE : android.view.View.VISIBLE;
        findViewById(R.id.toolbar).setVisibility(v);
        android.view.ViewGroup column = (android.view.ViewGroup) mMainPager.getParent();
        int at = column.indexOfChild(mMainPager);
        if (at > 0) column.getChildAt(at - 1).setVisibility(v);                          // divider under the tabs
        if (at + 1 < column.getChildCount()) column.getChildAt(at + 1).setVisibility(v); // divider above the footer
        com.eurobuddha.minimacore.utils.KeyboardInsets.hideChrome(findViewById(R.id.main), on);
    }

    public void showWallet() { if (mMainPager != null) mMainPager.setCurrentItem(MainAdapter.WALLET_POSITION, false); }

    private BaseView tradingView() { return mMainAdapter == null ? null : mMainAdapter.getTradingView(); }

    /** Dexicon switched Off in the Apps tab: its tab disappears (and is skipped when swiping); On brings it back. */
    private int lastTab;

    private void refreshTradingTab() {
        if (MainAdapter.DEXICON_POSITION < 0 || mMainPager == null) return;
        TabLayout tabs = findViewById(R.id.tabs);
        TabLayout.Tab tab = tabs == null ? null : tabs.getTabAt(MainAdapter.DEXICON_POSITION);
        boolean show = com.eurobuddha.minimacore.integrated.PandamoniumHooks.tradingTabVisible(this);
        if (tab != null) tab.view.setVisibility(show ? android.view.View.VISIBLE : android.view.View.GONE);
        if (!show && mMainPager.getCurrentItem() == MainAdapter.DEXICON_POSITION) showWallet();
    }

    private void openTradingTabFor(android.content.Intent intent) {
        BaseView t = tradingView();
        if (t != null && !com.eurobuddha.minimacore.integrated.PandamoniumHooks.tradingTabVisible(this)) return;
        if (t == null || intent == null || !"dexicon".equals(intent.getStringExtra("pandamonium_tab"))) return;
        if (mMainPager != null) mMainPager.setCurrentItem(MainAdapter.DEXICON_POSITION, false);
        t.onNewIntent(intent);
    }

    @Override protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        openTradingTabFor(intent);
        blockMoveWipeFor(intent);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        BaseView t = tradingView();
        if (t != null) t.onActivityResult(requestCode, resultCode, data);
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        BaseView t = tradingView();
        if (t != null) t.onRequestPermissionsResult(requestCode, permissions, results);
    }

    public void setToolbarTitle(int zPosition){
        String title;
        if (zPosition == MainAdapter.WALLET_POSITION)        title = Language.text(this, l10n_tab_wallet);
        else if (zPosition == MainAdapter.UTILITY_POSITION)  title = Language.text(this, BuildConfig.PANDA_SHELL ? l10n_tab_history : l10n_tab_terminal);
        else if (zPosition == MainAdapter.APPS_POSITION)     title = Language.text(this, l10n_tab_apps);
        else if (zPosition == MainAdapter.CHAT_POSITION)     title = Language.text(this, l10n_tab_chat);
        else title = BuildConfig.INTEGRATED ? "" : "Minima Core";
        if(getSupportActionBar() != null){
            getSupportActionBar().setTitle(BuildConfig.INTEGRATED ? "" : title);
            // Keep the SKU brand (e.g. "BlackBear") under the title as the user switches tabs.
            if (!BuildConfig.INTEGRATED && !BuildConfig.SHELL_BRAND.isEmpty())
                getSupportActionBar().setSubtitle(BuildConfig.SHELL_BRAND);
        }
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        Language.configurationChanged(this);
        refreshShutdownLabels();
        if (mMainAdapter != null) mMainAdapter.languageChanged();
        BaseView trading = tradingView();
        if (trading != null) trading.onConfigurationChanged(config);
        // Relabel retained tabs without selecting a page or restarting display work.
        TabLayout tabs = findViewById(R.id.tabs);
        if (tabs != null && mMainAdapter != null && tabs.getTabCount() == mMainAdapter.getCount()) {
            tabs.getTabAt(MainAdapter.HOME_POSITION).setText(Language.text(this,
                    BuildConfig.PANDA_SHELL ? l10n_tab_node : l10n_tab_home));
            tabs.getTabAt(MainAdapter.WALLET_POSITION).setText(Language.text(this, l10n_tab_wallet));
            tabs.getTabAt(MainAdapter.UTILITY_POSITION).setText(Language.text(this,
                    BuildConfig.PANDA_SHELL ? l10n_tab_history : l10n_tab_terminal));
            tabs.getTabAt(MainAdapter.APPS_POSITION).setText(Language.text(this, l10n_tab_apps));
            if (MainAdapter.CHAT_POSITION >= 0)
                tabs.getTabAt(MainAdapter.CHAT_POSITION).setText(Language.text(this, l10n_tab_chat));
        }
        if (mMainPager != null) setToolbarTitle(mMainPager.getCurrentItem());
        invalidateOptionsMenu();
    }

    public void checkBattery() {

        String packageName = getPackageName();
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            // 2.2.210, PandaMinima (battery audit): asked once, not at every start - a "Don't allow" is the user's choice.
            // The Battery screen shows whether Android limits the node, and asks again from there with one tap.
            if (BuildConfig.PANDAMINIMA) {
                SharedPreferences p = getSharedPreferences("main_prefs", MODE_PRIVATE);
                if (p.getBoolean("battery_exemption_asked", false)) return;
                p.edit().putBoolean("battery_exemption_asked", true).apply();
            }

            //Run intent and get the result
            ActivityResultLauncher<Intent> startActivityForResult = registerForActivityResult(
                    new ActivityResultContracts.StartActivityForResult(),
                    result -> {}
            );

            Intent intent = new Intent();
            intent.setAction(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            intent.setData(Uri.parse("package:" + packageName));

            startActivityForResult.launch(intent);
        }
    }

    public void checkPermission(String[] permissions, int requestCode){

        //Check all the requested permissions
        boolean allok = true;
        for(String perm : permissions){
            if(ContextCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED){
                allok = false;
                break;
            }
        }

        //Ask for all the permissions
        if(!allok){
            ActivityCompat.requestPermissions(this, permissions , requestCode);
        }
    }

    @Override protected void onStart() {
        super.onStart();
        hostVisible = true;
        if (mUpdateUi != null) mUpdateUi.onStart();
        if (mMainAdapter != null) mMainAdapter.setHostVisible(true, mMainPager.getCurrentItem());
        if (BuildConfig.INTEGRATED && mFooterLeft != null) setFooterText();
    }

    @Override protected void onResume() {
        super.onResume();
        refreshTradingTab();   // Dexicon may have been switched Off / On in the Apps tab
        blockMoveCheckAfterRestore();
        blockMoveFollow();
        chatRestoreFailed();
        if (BuildConfig.PANDAMINIMA && MinimaCMD.checkMinimaStarted())   // 2.2.222: once, after a wipe
            com.eurobuddha.minimacore.integrated.PandamoniumHooks.freshTradingIdentityAfterWipe(this);
        // ViewPager restores its selected page after onStart during recreation.
        if (BuildConfig.INTEGRATED && mMainAdapter != null) {
            mMainAdapter.setHostVisible(hostVisible, mMainPager.getCurrentItem());
            // Returning from an overlay can resume an already-active page without onShown.
            mMainAdapter.refreshPagerView(mMainPager.getCurrentItem());
        }
    }

    @Override protected void onStop() {
        hostVisible = false;
        if (mUpdateUi != null) mUpdateUi.onStop();
        if (mMainAdapter != null) mMainAdapter.setHostVisible(false, mMainPager.getCurrentItem());
        if (BuildConfig.INTEGRATED) footerRefresh.invalidate();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        for (AlertDialog dialog : new java.util.ArrayList<>(languageDialogs)) dialog.dismiss();
        languageDialogs.clear();
        if (mUpdateUi != null) mUpdateUi.onDestroy();
        if (mShutdownDialog != null) { mShutdownDialog.dismiss(); mShutdownDialog = null; }
        footerRefresh.close();
        displayHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
        if (MAIN_ACTIVITY == this) MAIN_ACTIVITY = null;

        //Drop any dialog a tab still has open, or its window leaks on rotation
        if(mMainAdapter != null){
            mMainAdapter.destroyAllViews();
        }

        //Unbind from the service..
        if(mMinimaService != null) {
            if (mMinimaService.mServiceListener == this) mMinimaService.mServiceListener = null;
            mMinimaService = null;
            unbindService(this);
        }
    }

    public void startMinimaService(){
        //Start the Minima Service..
        Intent minimaintent = new Intent(getBaseContext(), MinimaService.class);
        startForegroundService(minimaintent);

        bindService(minimaintent, this, Context.BIND_AUTO_CREATE);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.optionsmenu, menu);
        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        menu.findItem(R.id.mainmenu_logs).setTitle(Language.text(this, l10n_menu_logs));
        menu.findItem(R.id.mainmenu_terminal).setTitle(Language.text(this, l10n_tab_terminal));
        menu.findItem(R.id.mainmenu_backup).setTitle(Language.text(this, l10n_menu_backup));
        menu.findItem(R.id.mainmenu_params).setTitle(Language.text(this, l10n_menu_params));
        menu.findItem(R.id.mainmenu_locknow).setTitle(Language.text(this, l10n_menu_lock_now));
        menu.findItem(R.id.mainmenu_applock).setTitle(Language.text(this, l10n_menu_app_lock));
        menu.findItem(R.id.mainmenu_shutdown).setTitle(Language.text(this, l10n_menu_shutdown));
        menu.findItem(R.id.mainmenu_wipeminima).setTitle(Language.text(this, l10n_menu_reset));
        menu.findItem(R.id.mainmenu_screenshots).setTitle(Language.text(this, l10n_menu_screenshots));
        menu.findItem(R.id.mainmenu_language).setTitle(Language.text(this, l10n_language_title));
        menu.findItem(R.id.mainmenu_battery).setTitle(Language.text(this, l10n_menu_battery));
        menu.findItem(R.id.mainmenu_update).setTitle(Language.text(this, l10n_update_menu))
                .setVisible(!BuildConfig.UPDATE_CERT_SHA256.isEmpty());   // 2.2.207: see onCreate
        //Reflect the persisted screenshot preference in the checkbox
        MenuItem ss = menu.findItem(R.id.mainmenu_screenshots);
        if(ss != null){
            ss.setChecked(MinimaApplication.screenshotsAllowed(this));
        }
        //"Lock now" only makes sense once a PIN is set - otherwise there would be no way back in.
        MenuItem lock = menu.findItem(R.id.mainmenu_locknow);
        if(lock != null){
            lock.setVisible(com.eurobuddha.minimacore.lock.AppLock.isEnabled(this));
        }
        return super.onPrepareOptionsMenu(menu);
    }

    /** Battery profile picker (three-dot menu). Every profile keeps validating blocks and posting txns. */
    private void showBatteryDialog() {
        if (BuildConfig.PANDAMINIMA) com.eurobuddha.minimacore.service.BatteryPolicy.loadChoices(this);   // 2.2.220
        else com.eurobuddha.minimacore.service.BatteryPolicy.load(this);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);
        android.widget.RadioGroup group = new android.widget.RadioGroup(this);
        com.eurobuddha.minimacore.service.BatteryPolicy.Profile[] profiles =
                com.eurobuddha.minimacore.service.BatteryPolicy.Profile.values();
        int[] labels = {l10n_battery_instant, l10n_battery_balanced, l10n_battery_saver};
        for (int i = 0; i < profiles.length; i++) {
            android.widget.RadioButton rb = new android.widget.RadioButton(this);
            rb.setId(android.view.View.generateViewId());
            rb.setText(Language.text(this, labels[i]));
            rb.setTag(profiles[i]);
            rb.setPadding(0, pad / 4, 0, pad / 4);
            group.addView(rb);
            if (profiles[i] == com.eurobuddha.minimacore.service.BatteryPolicy.profile()) rb.setChecked(true);
        }
        box.addView(group);
        android.widget.TextView dhtTitle = new android.widget.TextView(this);
        dhtTitle.setText(Language.text(this, l10n_battery_dht_relay));
        dhtTitle.setPadding(0, pad / 2, 0, 0);
        dhtTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        //No DHT with the keets transport off: the relay rows are built (so OK keeps the saved
        //choice for when keets returns) but not shown.
        boolean keets = com.eurobuddha.minimacore.service.BatteryPolicy.keets();
        if (keets) box.addView(dhtTitle);
        android.widget.RadioGroup dhtGroup = new android.widget.RadioGroup(this);
        android.widget.RadioButton dhtAlways = new android.widget.RadioButton(this);
        dhtAlways.setId(android.view.View.generateViewId());
        dhtAlways.setText(Language.text(this, l10n_battery_dht_always));
        android.widget.RadioButton dhtPlugged = new android.widget.RadioButton(this);
        dhtPlugged.setId(android.view.View.generateViewId());
        dhtPlugged.setText(Language.text(this, l10n_battery_dht_plugged));
        android.widget.RadioButton dhtWifi = new android.widget.RadioButton(this);
        dhtWifi.setId(android.view.View.generateViewId());
        dhtWifi.setText(Language.text(this, l10n_battery_dht_wifi));
        dhtGroup.addView(dhtAlways);
        dhtGroup.addView(dhtWifi);
        dhtGroup.addView(dhtPlugged);
        com.eurobuddha.minimacore.service.BatteryPolicy.DhtRelay relayNow = com.eurobuddha.minimacore.service.BatteryPolicy.dhtRelay();
        (relayNow == com.eurobuddha.minimacore.service.BatteryPolicy.DhtRelay.PLUGGED ? dhtPlugged
                : relayNow == com.eurobuddha.minimacore.service.BatteryPolicy.DhtRelay.WIFI_OR_PLUGGED ? dhtWifi : dhtAlways).setChecked(true);
        if (keets) box.addView(dhtGroup);
        android.widget.CheckBox charger = new android.widget.CheckBox(this);
        charger.setText(Language.text(this, l10n_battery_full_on_charger));
        charger.setChecked(com.eurobuddha.minimacore.service.BatteryPolicy.fullOnCharger());
        box.addView(charger);
        android.widget.TextView note = new android.widget.TextView(this);
        note.setText(Language.text(this, l10n_battery_chain_note));
        note.setPadding(0, pad / 2, 0, 0);
        box.addView(note);
        if (BuildConfig.PANDAMINIMA) batteryTruth(box, pad, group, dhtAlways, dhtWifi, dhtPlugged, charger);
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(Language.text(this, l10n_battery_title))
                .setView(box)
                .setNegativeButton(Language.text(this, l10n_common_cancel), null)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    android.view.View sel = group.findViewById(group.getCheckedRadioButtonId());
                    if (sel != null) com.eurobuddha.minimacore.service.BatteryPolicy.setProfile(this,
                            (com.eurobuddha.minimacore.service.BatteryPolicy.Profile) sel.getTag());
                    com.eurobuddha.minimacore.service.BatteryPolicy.setFullOnCharger(this, charger.isChecked());
                    com.eurobuddha.minimacore.service.BatteryPolicy.setDhtRelay(this, dhtPlugged.isChecked()
                            ? com.eurobuddha.minimacore.service.BatteryPolicy.DhtRelay.PLUGGED
                            : dhtWifi.isChecked() ? com.eurobuddha.minimacore.service.BatteryPolicy.DhtRelay.WIFI_OR_PLUGGED
                            : com.eurobuddha.minimacore.service.BatteryPolicy.DhtRelay.ALWAYS);
                });
        if ("samsung".equalsIgnoreCase(android.os.Build.MANUFACTURER)) {
            b.setNeutralButton(Language.text(this, l10n_battery_never_sleep), (d, w) -> openSamsungNeverSleep());
        }
        b.show();
    }

    /** 2.2.181, PandaMinima: the battery screen says what the choice on it really does with the screen off (a phone
     *  that relays for the keets network never sleeps, so Balanced and Saver saved nothing with "Always on"), picking a
     *  level picks the relay that lets it work (the user can still change it), and it shows whether Android itself
     *  may stop the node. The texts are PandaMinima's own resources, found by name. */
    private void batteryTruth(android.widget.LinearLayout box, int pad, android.widget.RadioGroup group,
                              android.widget.RadioButton dhtAlways, android.widget.RadioButton dhtWifi,
                              android.widget.RadioButton dhtPlugged, android.widget.CheckBox charger) {
        final int[] texts = new int[6];
        String[] names = {"l10n_battery_now_instant", "l10n_battery_now_charging", "l10n_battery_now_relaying",
                "l10n_battery_now_sleeps", "l10n_battery_exempt_ok", "l10n_battery_exempt_no"};
        for (int i = 0; i < names.length; i++) {
            texts[i] = getResources().getIdentifier(names[i], "string", getPackageName());
            if (texts[i] == 0) return;
        }
        android.widget.TextView now = new android.widget.TextView(this);
        now.setTypeface(null, android.graphics.Typeface.BOLD);
        now.setPadding(0, 0, 0, pad / 2);
        box.addView(now, 0);
        final Runnable show = () -> {
            android.view.View sel = group.findViewById(group.getCheckedRadioButtonId());
            com.eurobuddha.minimacore.service.BatteryPolicy.Profile p = sel == null
                    ? com.eurobuddha.minimacore.service.BatteryPolicy.profile()
                    : (com.eurobuddha.minimacore.service.BatteryPolicy.Profile) sel.getTag();
            // 2.2.202 (review): with keets off there is no relay - the node is never kept awake by one.
            com.eurobuddha.minimacore.service.BatteryPolicy.DhtRelay relay = !com.eurobuddha.minimacore.service.BatteryPolicy.keets() || dhtPlugged.isChecked()
                    ? com.eurobuddha.minimacore.service.BatteryPolicy.DhtRelay.PLUGGED
                    : dhtWifi.isChecked() ? com.eurobuddha.minimacore.service.BatteryPolicy.DhtRelay.WIFI_OR_PLUGGED
                    : com.eurobuddha.minimacore.service.BatteryPolicy.DhtRelay.ALWAYS;
            int state = com.eurobuddha.minimacore.service.BatteryPolicy.screenOffState(p, charger.isChecked(), relay);
            Language.setText(now, Language.msg(texts[state],
                    String.valueOf(com.eurobuddha.minimacore.service.BatteryPolicy.windowMinutes(p))));
        };
        group.setOnCheckedChangeListener((g, id) -> {
            android.view.View sel = g.findViewById(id);
            if (sel != null && com.eurobuddha.minimacore.service.BatteryPolicy.keets()) {   // every change here is the user's: the saved choice was set before this listener.
                // 2.2.202 (review): with keets off the relay rows are hidden, so a level never changes them unseen.
                com.eurobuddha.minimacore.service.BatteryPolicy.DhtRelay r = com.eurobuddha.minimacore.service.BatteryPolicy
                        .relayFor((com.eurobuddha.minimacore.service.BatteryPolicy.Profile) sel.getTag());
                (r == com.eurobuddha.minimacore.service.BatteryPolicy.DhtRelay.PLUGGED ? dhtPlugged
                        : r == com.eurobuddha.minimacore.service.BatteryPolicy.DhtRelay.WIFI_OR_PLUGGED ? dhtWifi : dhtAlways).setChecked(true);
            }
            show.run();
        });
        ((android.widget.RadioGroup) dhtAlways.getParent()).setOnCheckedChangeListener((g, id) -> show.run());
        charger.setOnCheckedChangeListener((v, on) -> show.run());
        show.run();

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        boolean exempt = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        android.widget.TextView limits = new android.widget.TextView(this);
        Language.setText(limits, Language.msg(texts[exempt ? 4 : 5]));
        limits.setPadding(0, pad / 2, 0, 0);
        if (!exempt) {
            limits.setTextColor(0xFFD32F2F);
            limits.setOnClickListener(v -> {
                try {
                    startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                            .setData(Uri.parse("package:" + getPackageName())));
                } catch (RuntimeException e) {
                    try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); }
                    catch (RuntimeException ignored) { }
                }
            });
        }
        box.addView(limits);
    }

    /** Samsung's "Never sleeping apps" list; falls back to this app's battery settings. */
    private void openSamsungNeverSleep() {
        try {
            startActivity(new Intent("com.samsung.android.sm.ACTION_OPEN_CHECKABLE_LISTACTIVITY")
                    .setPackage("com.samsung.android.lool")
                    .putExtra("activity_type", 2));
        } catch (Exception e) {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:" + getPackageName())));
            } catch (Exception ignored) { }
        }
    }

    public void toggleScreenshots(MenuItem zItem){
        boolean allow = !MinimaApplication.screenshotsAllowed(this);

        ((MinimaApplication) getApplication()).setScreenshotsAllowed(allow);

        zItem.setChecked(allow);

        Toast.makeText(this, Language.text(this, allow ? l10n_menu_screenshots_allowed : l10n_menu_screenshots_blocked),
                Toast.LENGTH_SHORT).show();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {

        switch (item.getItemId())
        {
//            case R.id.mainmenu_addpeer :
//
//                addPeerDialog();
//
//                return true;

            case R.id.mainmenu_language :
                Language.choose(this, false);
                return true;

            case R.id.mainmenu_battery :
                showBatteryDialog();
                return true;

            case R.id.mainmenu_update :
                if (mUpdateUi != null) mUpdateUi.checkNow();
                return true;

            case R.id.mainmenu_screenshots :

                toggleScreenshots(item);

                return true;

            case R.id.mainmenu_logs :

                MainActivity.this.startActivity(new Intent(MainActivity.this,
                        com.eurobuddha.minimacore.main.views.logs.LogsActivity.class));

                return true;

            case R.id.mainmenu_terminal :

                MainActivity.this.startActivity(new Intent(MainActivity.this,
                        com.eurobuddha.minimacore.main.views.terminal.TerminalActivity.class));

                return true;

            case R.id.mainmenu_backup :

                MainActivity.this.startActivity(new Intent(MainActivity.this,
                        com.eurobuddha.minimacore.main.backup.BackupActivity.class));

                return true;

            case R.id.mainmenu_params :

                MainActivity.this.startActivity(new Intent(MainActivity.this, ParamsActivity.class));

                return true;

            case R.id.mainmenu_applock :

                MainActivity.this.startActivity(new Intent(MainActivity.this,
                        com.eurobuddha.minimacore.lock.LockSettingsActivity.class));

                return true;

            case R.id.mainmenu_locknow :

                //Lock on demand: only if a PIN is set, else there is no way back in.
                if (com.eurobuddha.minimacore.lock.AppLock.isEnabled(this)) {
                    com.eurobuddha.minimacore.lock.AppLock.get().lock();
                    MainActivity.this.startActivity(new Intent(MainActivity.this,
                            com.eurobuddha.minimacore.lock.LockActivity.class));
                }

                return true;

            case R.id.mainmenu_shutdown :
                //Wipe everything..
                shutdownMinima();

                return true;

            case R.id.mainmenu_wipeminima :

                //Wipe everything..
                wipeMinima();

                return true;

            default:
                return super.onOptionsItemSelected(item);
        }
    }

    public void addPeerDialog(){

        LanguageDialog builder = languageDialog();
        builder.setTitle(Language.msg(l10n_core_peer_title));

        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        builder.setView(input);

        builder.setPositiveButton(Language.msg(l10n_core_add_peer), new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                String peer = input.getText().toString();

                MinimaCMD.runMinima("peers action:addpeers peerslist:"+peer);

                Toast.makeText(MainActivity.this, Language.msg(l10n_core_peer_added), Toast.LENGTH_SHORT).show();
            }
        });
        builder.setNegativeButton(Language.msg(l10n_common_cancel), new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                dialog.cancel();
            }
        });

        builder.show();
    }

    /**
     * 2.2.141 in-app update: stop the node cleanly before Android replaces the app - shutdownMinima's steps (alarm
     * cancelled, unbound, service stopped: its onDestroy stops keets/ChatDrainer and runs `quit compact:true`) without its
     * dialog, and without this Activity finishing when the service reports the shutdown. Main thread.
     */
    public void stopNodeForUpdate() {
        MinimaService.cancelAlarm();
        if (mMinimaService != null) {
            if (mMinimaService.mServiceListener == this) mMinimaService.mServiceListener = null;
            mMinimaService = null;
            try { unbindService(this); } catch (Exception notBound) { /* already unbound */ }
        }
        stopService(new Intent(this, MinimaService.class));
    }

    /** Save & Restart from ParamsActivity - clean shutdown then start again. */
    public void restartMinima(){
        RESTART_ON_SHUTDOWN = true;
        shutdownMinima();
    }

    private void refreshShutdownLabels() {
        if (mShutdownDialog == null) return;
        mShutdownDialog.setTitle(Language.text(this, l10n_core_shutting_down));
        mShutdownDialog.setMessage(Language.text(this, l10n_core_wait));
    }

    public void shutdownMinima(){

        //Has the service shutdown
        if(MinimaService.haveStartedShutdown()){

            //Restarting? Just start it again..
            if(RESTART_ON_SHUTDOWN){
                RESTART_ON_SHUTDOWN = false;
                startMinimaService();
                Toast.makeText(this, Language.msg(l10n_core_restarting), Toast.LENGTH_SHORT).show();
                return;
            }

            Toast.makeText(this, Language.msg(l10n_core_stopped), Toast.LENGTH_SHORT).show();

            //Are we WIPING..
            if(WIPE_ON_SHUTDOWN){
                wipeData();
                if (BuildConfig.PANDAMINIMA) { restartAfterWipe(); finish(); }
            }

            return;
        }

        //Cancel the alarm
        if(mMinimaService != null){
            mMinimaService.cancelAlarm();
        }

        //Show a shutdown spinning dialog
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                mShutdownDialog = new ProgressDialog(MainActivity.this); // this = YourActivity
                mShutdownDialog.setProgressStyle(ProgressDialog.STYLE_SPINNER);
                refreshShutdownLabels();
                mShutdownDialog.setIndeterminate(true);

                mShutdownDialog.setCanceledOnTouchOutside(true);

                mShutdownDialog.show();
            }
        });

        //Unbind from service
        if(mMinimaService !=null) {
            mMinimaService = null;
            try{
                unbindService(this);
            }catch(Exception exc){

            }
        }

        Intent minimaintent = new Intent(MainActivity.this, MinimaService.class);
        boolean stopped = stopService(minimaintent);
    }

    public void wipeMinima(){ TradingGuard.run(this, this::wipeMinimaConfirmed); }

    private void wipeMinimaConfirmed(){

        languageDialog()
                .setTitle(Language.msg(l10n_core_reset_title))
                // 2.2.186, PandaMinima: the warning says "back up your key uses" - show the figure to write down.
                .setMessage(BuildConfig.PANDAMINIMA && mKeyLine != null
                        ? Language.join(Language.msg(l10n_core_reset_warning), "\n\n", mKeyLine)
                        : Language.msg(l10n_core_reset_warning))
                .setIcon(R.drawable.ic_minima)
                .setPositiveButton(Language.msg(android.R.string.yes), new DialogInterface.OnClickListener(){
                    public void onClick(DialogInterface dialog, int whichButton) {
                        //Now in shutdopwn mode..
                        logger.log("Minima WIPE STARTED");

                        WIPE_ON_SHUTDOWN = true;

                        shutdownMinima();
                    }})
                .setNegativeButton(Language.msg(android.R.string.no), null).show();
    }

    public void wipeData(){
        logger.log("WIPING BASE FOLDER");

        // 2.2.179, PandaMinima's move: say the wipe began and forget the old wallet FIRST, so an app that stops in the
        // middle comes back on the restore screens (which finish the wipe) and never starts a node on half a folder.
        boolean move = blockMoveConverting();
        if (move) {
            // 2.2.197 (review #4): the move keeps the chat address. The keets key lives in the node folder this wipe
            // deletes, so it is set aside first and put back after; the folder is recorded for a wipe cut short.
            keepKeetsIdentity(this);
            getSharedPreferences(BLOCKMOVE_PREFS, MODE_PRIVATE).edit().putString("wipe", "started")
                    .putString("wipeDir", GeneralParams.BASE_FILE_FOLDER).commit();
            getSharedPreferences("main_prefs", MODE_PRIVATE).edit().putBoolean("SEED_SET", false).commit();
        }

        MiniFile.deleteFileOrFolder(GeneralParams.BASE_FILE_FOLDER, new File(GeneralParams.BASE_FILE_FOLDER));
        if (move) returnKeetsIdentity(this);

        wipeAppState(this);
        if (move) getSharedPreferences(BLOCKMOVE_PREFS, MODE_PRIVATE).edit().putString("wipe", "done").commit();
        // 2.2.187, PandaMinima: a Reset that is not the move's own wipe ends any move of the wiped wallet. Its plan,
        // journal and destination belonged to that wallet; kept, a different wallet restored later resumed them.
        else if (BuildConfig.PANDAMINIMA) getSharedPreferences(BLOCKMOVE_PREFS, MODE_PRIVATE).edit().clear().commit();
    }

    private static File keptKeets(android.content.Context c) { return new File(c.getNoBackupFilesDir(), "blockmove_keets_keypair"); }

    /** 2.2.197: the keets key (the chat address) out of the node folder before the move's wipe. Copies, then the copy
     *  is the one that counts: a failed copy leaves the original where it is and the wipe goes on (logged). */
    public static void keepKeetsIdentity(android.content.Context c){
        try{
            File key = com.eurobuddha.minimacore.main.backup.ChatBackup.keypairFile(c);
            if (!key.isFile() || key.length() != 32) return;
            File tmp = new File(c.getNoBackupFilesDir(), "blockmove_keets_keypair.tmp");
            java.nio.file.Files.copy(key.toPath(), tmp.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            if (!tmp.renameTo(keptKeets(c))) throw new java.io.IOException("rename");
        }catch(Exception exc){
            logger.log("Move: could not set the keets key aside : "+exc);
        }
    }

    /** Puts a kept keets key back into the (new) node folder, then forgets the kept copy. Safe to run twice. */
    public static void returnKeetsIdentity(android.content.Context c){
        File kept = keptKeets(c);
        if (!kept.isFile()) return;
        try{
            File key = com.eurobuddha.minimacore.main.backup.ChatBackup.keypairFile(c);
            if (!key.getParentFile().isDirectory() && !key.getParentFile().mkdirs()) throw new java.io.IOException("mkdirs");
            java.nio.file.Files.copy(kept.toPath(), key.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            if (key.length() == 32) kept.delete();
        }catch(Exception exc){
            logger.log("Move: could not put the keets key back : "+exc);
        }
    }

    /** Everything a wipe resets outside the node folder. 2.2.187: one method, so the move's restore screen, which
     *  finishes a wipe that was cut short, resets exactly what an uninterrupted wipe does. Safe to run twice. */
    public static void wipeAppState(android.content.Context c){
        //Companion pairings live in receive.db, not the node folder. A reset is a new wallet and
        //must not hand every previously-enabled app - ADMIN included - straight to it.
        try{
            ReceiverDB pairings = new ReceiverDB(c);
            pairings.wipeDB();
            pairings.close();
        }catch(Exception exc){
            logger.log("Could not wipe companion pairings : "+exc);
        }

        //reset prefs..
        SharedPreferences prefs = c.getSharedPreferences("main_prefs", MODE_PRIVATE);
        SharedPreferences.Editor editor = prefs.edit();
        editor.putBoolean("SEED_SET", false);
        editor.putString("SEED", "");
        editor.putInt("KEYUSES", 0);
        editor.putBoolean(ParamsActivity.PREF_PARAM_SERVER, false);
        editor.putBoolean(ParamsActivity.PREF_PARAM_MEGAMMR, false);
        editor.putBoolean(ParamsActivity.PREF_PARAM_RPC, false);
        editor.putString(ParamsActivity.PREF_EXTRA_PARAMS, "");
        // 2.2.222, PandaMinima: Dexicon moves its swap identity to the new wallet once its node is up (see the hook).
        if (BuildConfig.PANDAMINIMA) editor.putBoolean(com.eurobuddha.minimacore.integrated.PandamoniumHooks.FRESH_TRADING_IDENTITY, true);
        editor.commit();
        ethAddressUnconfirmed(c);
        if (BuildConfig.PANDAMINIMA) ethFollowsNewSeed(c);
    }

    /** 2.2.230, PandaMinima (owner decision 22 Dec 2026): a wipe makes a new wallet, and the ETH Wallet follows ITS seed.
     *  A wallet that used an imported private key goes back to the address derived from the node. The imported key is
     *  NOT deleted: it stays, unused, in the ETH Wallet's encrypted store, because deleting it could destroy the only
     *  copy of a key that still holds ETH (the move's report says the address changes and funds there stay there). */
    public static void ethFollowsNewSeed(android.content.Context c) {
        SharedPreferences eth = c.getSharedPreferences("ethwallet", MODE_PRIVATE);
        if ("import".equals(eth.getString("source", null))) eth.edit().putString("source", "node").commit();
    }

    /** 2.2.208, PandaMinima (trust review #4): this phone's wallet changed, so its ETH address is re-checked before the
     *  Wallet tab shows one again (the ETH Wallet keeps its pin, to warn when the address really changed). */
    public static void ethAddressUnconfirmed(android.content.Context c) {
        if (!BuildConfig.PANDAMINIMA) return;
        c.getSharedPreferences("ethwallet", MODE_PRIVATE).edit().putBoolean("pinUnconfirmed", true).commit();
    }

    @Override
    public void MinimaServiceShutdown(){

        // 2.2.217, PandaMinima (emulator finding E2): the wipe deletes the whole node folder (chain, archive: tens of MB)
        // - off the main thread, with the shutdown dialog still up, then on to the first-run screens.
        if (BuildConfig.PANDAMINIMA && WIPE_ON_SHUTDOWN && !RESTART_ON_SHUTDOWN) {
            new Thread(() -> {
                try { wipeData(); }
                catch (Throwable t) { logger.log("Wipe failed : " + t); }
                runOnUiThread(() -> {
                    if (mShutdownDialog != null && mShutdownDialog.isShowing()) mShutdownDialog.dismiss();
                    restartAfterWipe();
                    finish();
                });
            }, "minima-wipe").start();
            return;
        }

        //Are we WIPING..
        boolean wiped = WIPE_ON_SHUTDOWN;
        if(WIPE_ON_SHUTDOWN){
            wipeData();
        }

        //Hide the window
        if(mShutdownDialog!=null){
            if(mShutdownDialog.isShowing()){
                mShutdownDialog.dismiss();
            }
        }

        //Restarting with new params? Start the service again instead of closing
        if(RESTART_ON_SHUTDOWN){
            RESTART_ON_SHUTDOWN = false;

            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    //Small delay so the old service instance fully releases (DB locks etc)
                    mMainPager.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            //The Keets transport switch changes the tab shell (Chat tab or not),
                            //which only onCreate builds: recreate() rebuilds it and starts the service.
                            boolean keetsNow = com.eurobuddha.minimacore.main.StartupMode.keetsEnabled(
                                    getSharedPreferences("main_prefs", MODE_PRIVATE));
                            if ((MainAdapter.CHAT_POSITION >= 0) != keetsNow) {
                                recreate();
                                return;
                            }
                            startMinimaService();
                            Toast.makeText(MainActivity.this,
                                    Language.msg(l10n_core_restart_params), Toast.LENGTH_LONG).show();
                        }
                    }, 2000);
                }
            });
            return;
        }

        //And shutdown.. (PandaMinima: a wipe goes back to the first-run screens instead of leaving the app closed)
        if (wiped) restartAfterWipe();
        finish();
    }

    @Override
    public void MinimaNewBlock() {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || mMainAdapter == null) return;
            mMainAdapter.refreshHomeView();
            setFooterText();
            // 2.2.222: the app usually resumes before the new wallet's node is up; the first block is the moment.
            if (BuildConfig.PANDAMINIMA) com.eurobuddha.minimacore.integrated.PandamoniumHooks.freshTradingIdentityAfterWipe(this);
        });
    }

    /**
     * NEWBALANCE - funds have actually moved on chain.
     *
     * This is the honest confirmation point: a `send` reply only means the transaction was
     * built and posted, not that it was mined. Refresh the wallet so its figures and the
     * "updated ..." stamp are current, and say so once.
     */
    @Override
    public void MinimaNewBalance() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try{
                    // Refresh the wallet by its build-specific position.
                    mMainAdapter.refreshPagerView(MainAdapter.WALLET_POSITION);
                    Toast.makeText(MainActivity.this, Language.msg(l10n_core_balance_updated), Toast.LENGTH_SHORT).show();

                }catch(Throwable exc){
                    logger.log("NEWBALANCE refresh failed : "+exc);
                }
            }
        });
    }

    public void setFooterText(){

        if (!canRenderFooter()) return;

        //Have we started
        if(!MinimaCMD.checkMinimaStarted()){
            return;
        }

        mFooterRight.post(new Runnable() {
            @Override
            public void run() {
                //Re-check inside the Runnable: the tip can be gone by the time this runs
                //(mid-resync), and an NPE here is on the main thread.
                if(!canRenderFooter() || !MinimaCMD.checkMinimaStarted()) return;
                TxPoW txp = MinimaDB.getDB().getTxPoWTree().getTip().getTxPoW();

                int block = txp.getBlockNumber().getAsInt();

                long timemilli  = txp.getTimeMilli().getAsLong();
                Language.setText(mFooterRight, Language.join(block, " @ ", Language.stamp(timemilli, "Hms")));
            }
        });

        //Run some Minima Commands..
        footerRefresh.request();
    }

    /** 2.2.205, PandaMinima classic mode: main_prefs key - the wallet's highest key use before a backup file restore. */
    public static final String RESTORE_USES_BEFORE = "restore_uses_before";
    private boolean mRestoreUsesAsked;

    /** The node's `keys` maxuses, or -1 when unavailable (call off the UI thread). */
    public static long nodeMaxUses() {
        try {
            JSONObject r = MinimaCMD.execute("keys");
            Object resp = r == null ? null : r.get("response");
            Object max = resp instanceof JSONObject ? ((JSONObject) resp).get("maxuses") : null;
            return max == null ? -1 : Long.parseLong(String.valueOf(max));
        } catch (Exception e) { return -1; }
    }

    /**
     * 2.2.205 (trust review #1), PandaMinima classic mode: after a backup file restore, the restored key uses are compared
     * with the wallet's before it. Fewer = a send could sign with a one-time key already used: the app asks for a phrase
     * rebuild with a higher number at every open until the node's count is back above it (then the record goes).
     */
    private void restoreUsesCheck(long now) {
        if (!BuildConfig.PANDAMINIMA || GeneralParams.USE_BLOCK_AS_KEYUSES) return;
        android.content.SharedPreferences p = getSharedPreferences("main_prefs", MODE_PRIVATE);
        long before = p.getLong(RESTORE_USES_BEFORE, -1);
        if (before < 0) return;
        if (now >= before) { p.edit().remove(RESTORE_USES_BEFORE).apply(); return; }
        if (mRestoreUsesAsked || isFinishing() || isDestroyed()) return;
        int title = getResources().getIdentifier("l10n_restore_uses_title", "string", getPackageName());
        int body = getResources().getIdentifier("l10n_restore_uses_body", "string", getPackageName());
        if (title == 0 || body == 0) return;
        mRestoreUsesAsked = true;
        long safe = Math.max(com.eurobuddha.minimacore.main.ResyncJob.MIN_KEY_USES, before + 256);
        new LanguageDialog(this).setTitle(Language.msg(title))
                .setMessage(Language.msg(body, String.valueOf(now), String.valueOf(before), String.valueOf(safe)))
                .setPositiveButton(Language.msg(l10n_backup_private_keys), (d, w) -> startActivity(new android.content.Intent(this,
                        com.eurobuddha.minimacore.main.backup.VaultActivity.class)))
                .setNegativeButton(Language.msg(l10n_common_ok), null)
                .show();
    }

    private void renderFooterKeys(JSONObject result) {
        if (!canRenderFooter() || !MinimaCMD.checkMinimaStarted()) return;
        try {
            JSONObject resp = (JSONObject) result.get("response");
            Object maxuses = resp.get("maxuses");
            if (maxuses != null) {
                mKeyLine = Language.msg(GeneralParams.USE_BLOCK_AS_KEYUSES ? l10n_core_last_key_block : l10n_core_key_uses,
                        String.valueOf(maxuses));
                Language.setText(mFooterLeft, mKeyLine);
                // After the footer, on its own: a failure here never hides the key count.
                if (BuildConfig.PANDAMINIMA) try { restoreUsesCheck(Long.parseLong(String.valueOf(maxuses))); } catch (Exception ignored) { }
            }
        } catch (Exception ignored) {}
    }

    @Override
    public void MinimaLoadKeys(int zKeys, boolean zFinished) {}

    @Override
    public void onServiceConnected(ComponentName componentName, IBinder iBinder) {
        MinimaService.MyBinder binder = (MinimaService.MyBinder)iBinder;
        mMinimaService = binder.getService();

        //Tell the service Who we are..
        mMinimaService.mServiceListener = this;

        //Get the Database
        mMainAdapter.getAppsView().setDatabase(mMinimaService.getReceiverDatabase());

        //Now refresh the views..
        mMainAdapter.refreshAllViews();

        //Set the footer Text
        setFooterText();
    }

    @Override
    public void onServiceDisconnected(ComponentName componentName) {
        mMinimaService = null;
    }
}
