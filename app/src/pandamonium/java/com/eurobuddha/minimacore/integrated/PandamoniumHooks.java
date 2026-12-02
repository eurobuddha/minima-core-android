package com.eurobuddha.minimacore.integrated;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.ItemTouchHelper;
import com.eurobuddha.minimacore.service.MinimaService;
import com.eurobuddha.minimacore.i18n.Language;
import static com.eurobuddha.minimacore.i18n.R.string.*;

/** Native app screens retain their own activities and lifecycle within one APK.
 * DrawerLayout/container pattern reused from Minima Mail; this drawer opens on the left.
 */
public final class PandamoniumHooks {
    private static final String TAG = "pandamonium.navigation.shell";
    static final int BG = Color.rgb(18, 23, 27);
    static final int PANEL = Color.rgb(25, 32, 36);
    static final int TEXT = Color.rgb(244, 244, 235);
    static final int MUTED = Color.rgb(161, 174, 172);
    static final int ACCENT = Color.rgb(218, 225, 153);

    private static final String NAV_PREFS = "pandamonium_navigation";
    private static final String KEY_DISABLED = "app_disabled";
    private static final String KEY_FROZEN = "app_frozen";
    private static final String KEY_FREEZE_INIT = "freeze_initialized";

    private PandamoniumHooks() {}
    public static boolean requiresSecureScreen(android.app.Activity activity) {
        return (activity instanceof com.eurobuddha.wallet.MainActivity
                && ((com.eurobuddha.wallet.MainActivity) activity).isSensitiveScreen())
                || (activity instanceof com.eurobuddha.entropy.MainActivity
                && !((com.eurobuddha.entropy.MainActivity) activity).demoMode());
    }

    // ---- integrated apps (the Apps tab's Internal list) --------------------

    private static java.util.Set<Integer> disabledSet(android.content.SharedPreferences nav) {
        java.util.Set<Integer> out = new java.util.HashSet<>();
        String saved = nav.getString(KEY_DISABLED, "");
        if (saved != null && !saved.isEmpty()) for (String name : saved.split(",")) {
            int idx = PandamoniumDestinations.indexFor(name);
            if (idx > 0) out.add(idx);   // 0 (the host) can never be disabled
        }
        return out;
    }

    // ---- deep freeze: no background work at all until the app is opened ------
    //
    // A frozen app's services, boot and alarm receivers are DISABLED as components (Android
    // itself refuses to start them), its WorkManager jobs are cancelled, and its process-start
    // event subscriptions are dropped. Opening one of its screens thaws it for that visit;
    // a visible app opened that way returns to On for good; a hidden one re-freezes when its last
    // screen stops, unless it now holds money in flight (then it stays awake until a later close
    // or app start finds it settled). Independent of
    // the drawer's Visible/Hidden switch and of the battery profile.

    private static java.util.Set<Integer> idSet(android.content.SharedPreferences nav, String key) {
        java.util.Set<Integer> out = new java.util.HashSet<>();
        String saved = nav.getString(key, "");
        if (saved != null && !saved.isEmpty()) for (String name : saved.split(",")) {
            int idx = PandamoniumDestinations.indexFor(name);
            if (idx > 0) out.add(idx);
        }
        return out;
    }

    private static void saveIdSet(android.content.SharedPreferences nav, String key, java.util.Set<Integer> ids) {
        java.util.List<String> names = new java.util.ArrayList<>();
        for (int d : ids) if (d > 0 && d < PandamoniumDestinations.CLASSES.length) names.add(PandamoniumDestinations.CLASSES[d]);
        nav.edit().putString(key, String.join(",", names)).apply();
    }

    private static android.content.SharedPreferences nav(android.content.Context ctx) {
        return ctx.getSharedPreferences(NAV_PREFS, android.content.Context.MODE_PRIVATE);
    }

    /** The Java packages whose components belong to integrated app {@code id}. */
    static String[] packagesFor(int id) {
        String cls = PandamoniumDestinations.CLASSES[id];
        if (cls.equals(PandamoniumDestinations.DEXICON))   // its maker, keep-alive, boot/heartbeat receivers and pool worker
            return new String[]{"com.eurobuddha.dexicon", "com.eurobuddha.pandapools"};
        if (cls.equals("com.eurobuddha.minimacore.integrated.MallActivity"))
            return new String[]{"com.eurobuddha.merchshop", "com.eurobuddha.merchstudio", "com.eurobuddha.merchinbox"};
        return new String[]{cls.substring(0, cls.lastIndexOf('.'))};
    }

    static boolean belongs(String className, String[] packages) {
        if (className == null) return false;
        for (String pkg : packages) if (className.startsWith(pkg + ".")) return true;
        return false;
    }

    /** Which integrated app an activity class belongs to, or -1 (the host and unknown screens). */
    static int idForClass(String className) {
        int direct = PandamoniumDestinations.indexFor(className);
        if (direct > 0) return direct;
        for (int i = 1; i < PandamoniumDestinations.CLASSES.length; i++) if (belongs(className, packagesFor(i))) return i;
        return -1;
    }

    /** Money the app's background watcher must keep protecting: such an app is never frozen. */
    public static boolean hasMoneyInFlight(android.content.Context ctx, int id) {
        try {
            switch (PandamoniumDestinations.CLASSES[id]) {
                case "com.eurobuddha.futurecashnext.MainActivity":
                    return new com.eurobuddha.futurecashnext.Cfg(ctx).is(com.eurobuddha.futurecashnext.Cfg.GUARDIAN_ON, false);
                case "com.eurobuddha.nftwallet.MainActivity": return com.eurobuddha.nftwallet.MintDriver.hasWork(ctx);
                case "com.eurobuddha.statenft.MainActivity": return com.eurobuddha.statenft.MintService.hasWork(ctx);
                case PandamoniumDestinations.DEXICON: {   // open swaps / orders / pools, or a market or OTC offer published
                    android.content.SharedPreferences doors = ctx.getSharedPreferences("dexicon_doors", android.content.Context.MODE_PRIVATE);
                    return com.eurobuddha.dexicon.account.LegacyPositions.describeAny(ctx) != null
                            || doors.getBoolean("auto_publish", false) || doors.getBoolean("otc_auto", false);
                }
                default: return false;
            }
        } catch (Throwable t) {
            return true;   // unreadable state: never freeze funds
        }
    }

    public static boolean isFrozen(android.content.Context ctx, int id) {
        return id > 0 && idSet(nav(ctx), KEY_FROZEN).contains(id);
    }

    /** Freeze or unfreeze an integrated app. Returns null on success, or why it was refused. */
    public static CharSequence setIntegratedFrozen(android.content.Context ctx, int id, boolean frozen) {
        if (id <= 0) return null;                           // the host is never frozen
        if (frozen && hasMoneyInFlight(ctx, id)) {
            return com.eurobuddha.minimacore.i18n.Language.msg(com.eurobuddha.minimacore.i18n.R.string.l10n_apps_freeze_refused,
                    PandamoniumDestinations.NAMES[id]);
        }
        android.content.SharedPreferences nav = nav(ctx);
        java.util.Set<Integer> set = idSet(nav, KEY_FROZEN);
        if (frozen) set.add(id); else set.remove(id);
        saveIdSet(nav, KEY_FROZEN, set);
        if (!frozen || sOpen.getOrDefault(id, 0) == 0) applyFrozen(ctx, id, frozen);
        return null;
    }

    /** Enable or disable the app's background components; on freeze also stop and cancel them. */
    static void applyFrozen(android.content.Context ctx, int id, boolean frozen) {
        String[] pkgs = packagesFor(id);
        android.content.pm.PackageManager pm = ctx.getPackageManager();
        String self = ctx.getPackageName();
        try {
            android.content.pm.PackageInfo pi = pm.getPackageInfo(self, android.content.pm.PackageManager.GET_SERVICES
                    | android.content.pm.PackageManager.GET_RECEIVERS
                    | android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS);
            java.util.List<String> names = new java.util.ArrayList<>();
            java.util.List<String> services = new java.util.ArrayList<>();
            if (pi.services != null) for (android.content.pm.ServiceInfo si : pi.services) if (belongs(si.name, pkgs)) { names.add(si.name); services.add(si.name); }
            if (pi.receivers != null) for (android.content.pm.ActivityInfo ri : pi.receivers) if (belongs(ri.name, pkgs)) names.add(ri.name);
            int want = frozen ? android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    : android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
            if (frozen) for (String svc : services) {
                try { ctx.stopService(new android.content.Intent().setClassName(self, svc)); } catch (Exception ignored) {}
            }
            for (String n : names) {
                android.content.ComponentName cn = new android.content.ComponentName(self, n);
                if (pm.getComponentEnabledSetting(cn) != want)
                    pm.setComponentEnabledSetting(cn, want, android.content.pm.PackageManager.DONT_KILL_APP);
            }
        } catch (Exception e) {
            android.util.Log.w(TAG, "freeze " + id + ": " + e);
        }
        if (frozen) cancelWork(ctx, pkgs);
        syncSubscriptions(ctx);
    }

    /** WorkManager tags every request with its worker's class name: cancel the app's jobs by that. */
    private static void cancelWork(android.content.Context ctx, String[] pkgs) {
        com.eurobuddha.minimacore.utils.BackgroundWork.pool(1, 4).execute(() -> {
            try {
                androidx.work.WorkManager wm = androidx.work.WorkManager.getInstance(ctx);
                java.util.List<androidx.work.WorkInfo> infos = wm.getWorkInfos(androidx.work.WorkQuery.fromStates(
                        androidx.work.WorkInfo.State.ENQUEUED, androidx.work.WorkInfo.State.RUNNING,
                        androidx.work.WorkInfo.State.BLOCKED)).get();
                for (androidx.work.WorkInfo info : infos) for (String tag : info.getTags())
                    if (belongs(tag, pkgs)) { wm.cancelWorkById(info.getId()); break; }
            } catch (Exception e) {
                android.util.Log.w(TAG, "freeze work cancel: " + e);
            }
        });
    }

    // Process-start subscriptions of Terminal IDE (every node log line into SQLite) and the Salon.
    private static com.eurobuddha.minimaapi.direct.DirectNodeEvents.Listener sTerminalLog, sSalonEvents;
    private static boolean sTerminalOn, sSalonOn;
    private static final java.util.Map<Integer, Integer> sOpen = new java.util.HashMap<>();

    private static synchronized void syncSubscriptions(android.content.Context ctx) {
        int term = PandamoniumDestinations.indexFor("com.eurobuddha.terminalide.MainActivity");
        int salon = PandamoniumDestinations.indexFor("com.eurobuddha.salon.MainActivity");
        boolean termWant = !isFrozen(ctx, term) || sOpen.getOrDefault(term, 0) > 0;
        boolean salonWant = !isFrozen(ctx, salon) || sOpen.getOrDefault(salon, 0) > 0;
        if (termWant != sTerminalOn) {
            if (termWant) {
                if (sTerminalLog == null) sTerminalLog = new com.eurobuddha.terminalide.receiver.MinimaNotifyReceiver(ctx);
                com.eurobuddha.minimaapi.direct.DirectNodeEvents.subscribe(sTerminalLog,
                        com.eurobuddha.minimacore.utils.BackgroundWork.pool(1, 8), "MINIMALOG");
            } else if (sTerminalLog != null) com.eurobuddha.minimaapi.direct.DirectNodeEvents.unsubscribe(sTerminalLog);
            sTerminalOn = termWant;
        }
        if (salonWant != sSalonOn) {
            if (salonWant) {
                if (sSalonEvents == null) sSalonEvents = new com.eurobuddha.salon.SalonNotifyReceiver(ctx);
                com.eurobuddha.minimaapi.direct.DirectNodeEvents.subscribe(sSalonEvents,
                        com.eurobuddha.minimacore.utils.BackgroundWork.pool(1, 8), "NEWBLOCK", "NEWCOIN", "NOTIFYCOIN");
            } else if (sSalonEvents != null) com.eurobuddha.minimaapi.direct.DirectNodeEvents.unsubscribe(sSalonEvents);
            sSalonOn = salonWant;
        }
    }

    /** Process start: new installs begin with every integrated app frozen (owner decision,
     *  2026-10-22); then make the component state match the saved choices. Opening thaws. */
    private static void initFreeze(android.app.Application app) {
        android.content.SharedPreferences nav = nav(app);
        if (!nav.getBoolean(KEY_FREEZE_INIT, false)) {
            try {
                android.content.pm.PackageInfo pi = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
                if (pi.firstInstallTime == pi.lastUpdateTime) {
                    java.util.Set<Integer> all = new java.util.HashSet<>();
                    for (int i = 1; i < PandamoniumDestinations.CLASSES.length; i++) all.add(i);
                    saveIdSet(nav, KEY_FROZEN, all);
                }
            } catch (Exception ignored) {}
            nav.edit().putBoolean(KEY_FREEZE_INIT, true).apply();
        }
        for (int id : idSet(nav, KEY_FROZEN)) if (!hasMoneyInFlight(app, id)) applyFrozen(app, id, true);
        syncSubscriptions(app);
        app.registerActivityLifecycleCallbacks(new android.app.Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityPreCreated(Activity a, android.os.Bundle b) { thawFor(a); }
            @Override public void onActivityCreated(Activity a, android.os.Bundle b) { }
            @Override public void onActivityStarted(Activity a) {
                int id = idForClass(a.getClass().getName());
                if (id > 0) synchronized (PandamoniumHooks.class) { sOpen.merge(id, 1, Integer::sum); }
                thawFor(a);
            }
            @Override public void onActivityResumed(Activity a) { }
            @Override public void onActivityPaused(Activity a) { }
            @Override public void onActivityStopped(Activity a) {
                int id = idForClass(a.getClass().getName());
                if (id <= 0) return;
                int left;
                synchronized (PandamoniumHooks.class) { left = Math.max(0, sOpen.getOrDefault(id, 1) - 1); sOpen.put(id, left); }
                if (left == 0 && isFrozen(a, id) && !a.isChangingConfigurations() && !hasMoneyInFlight(a, id)) {
                    applyFrozen(a.getApplicationContext(), id, true);
                }
            }
            @Override public void onActivitySaveInstanceState(Activity a, android.os.Bundle b) { }
            @Override public void onActivityDestroyed(Activity a) { }
        });
    }

    /**
     * Opening a frozen app's screen, before its own code starts anything: a visible app goes back
     * to On for good (the owner's rule); a hidden one opened some other way wakes for this visit only
     * and re-freezes when its last screen stops.
     */
    private static void thawFor(Activity a) {
        int id = idForClass(a.getClass().getName());
        if (id <= 0 || !isFrozen(a, id)) return;
        android.content.Context ctx = a.getApplicationContext();
        if (!idSet(nav(ctx), KEY_DISABLED).contains(id)) setIntegratedFrozen(ctx, id, false);
        else applyFrozen(ctx, id, false);
    }

    /** The Dexicon tab is shown unless Dexicon is switched Off (hidden) in the Apps tab. */
    public static boolean tradingTabVisible(android.content.Context ctx) {
        int id = PandamoniumDestinations.indexFor(PandamoniumDestinations.DEXICON);
        return id > 0 && !disabledSet(nav(ctx)).contains(id);
    }

    /** Opening the Dexicon tab thaws a frozen Dexicon for good (a visible app opened returns to On - the owner's rule). */
    public static void thawTradingTab(android.content.Context ctx) {
        int id = PandamoniumDestinations.indexFor(PandamoniumDestinations.DEXICON);
        if (id > 0 && isFrozen(ctx, id)) setIntegratedFrozen(ctx.getApplicationContext(), id, false);
    }

    /** All of our integrated apps with their on/off state, for the Apps tab. */
    public static java.util.List<IntegratedApp> integratedApps(android.content.Context ctx) {
        android.content.SharedPreferences nav =
                ctx.getSharedPreferences(NAV_PREFS, android.content.Context.MODE_PRIVATE);
        java.util.Set<Integer> disabled = disabledSet(nav);
        java.util.List<IntegratedApp> out = new java.util.ArrayList<>();
        for (int i = 0; i < PandamoniumDestinations.NAMES.length; i++) {
            android.graphics.drawable.Drawable icon = androidx.appcompat.content.res.AppCompatResources
                    .getDrawable(ctx, PandamoniumDestinations.ICONS[i]);
            boolean locked = (i == 0);                       // Minima Core — the host
            boolean enabled = locked || !disabled.contains(i);
            boolean frozen = !locked && isFrozen(ctx, i);
            out.add(new IntegratedApp(i, PandamoniumDestinations.NAMES[i], icon, enabled, locked, frozen));
        }
        return out;
    }

    /** Turn an integrated app on/off. Off apps drop out of the drawer until re-enabled. */
    public static void setIntegratedEnabled(android.content.Context ctx, int id, boolean enabled) {
        if (id <= 0) return;                                 // never disable the host
        android.content.SharedPreferences nav =
                ctx.getSharedPreferences(NAV_PREFS, android.content.Context.MODE_PRIVATE);
        java.util.Set<Integer> disabled = disabledSet(nav);
        if (enabled) disabled.remove(id); else disabled.add(id);
        java.util.List<String> names = new java.util.ArrayList<>();
        for (int d : disabled) if (d > 0 && d < PandamoniumDestinations.CLASSES.length) {
            names.add(PandamoniumDestinations.CLASSES[d]);
        }
        nav.edit().putString(KEY_DISABLED, String.join(",", names)).apply();
    }

    /** The drawer's destination order with disabled apps removed (host always kept). */
    private static java.util.List<Integer> drawerOrder(android.content.SharedPreferences nav) {
        java.util.List<Integer> order = PandamoniumOrder.decode(nav.getString("app_order", ""));
        java.util.Set<Integer> disabled = disabledSet(nav);
        order.removeIf(d -> d != 0 && disabled.contains(d));
        return order;
    }

    public static void initialize(android.content.Context context) {
        com.eurobuddha.minimaapi.ethereum.EthereumTransactions.initialize(context);
        com.eurobuddha.wallet.MainActivity.installScreenshotPolicy(() ->
                com.eurobuddha.minimacore.MinimaApplication.screenshotsAllowed(context));
        com.eurobuddha.minimaapi.direct.DirectNodeApi.install(new EmbeddedNodeTransport(context));
        com.eurobuddha.wallet.EmbeddedWallet.install(() ->
                EmbeddedNodeTransport.canExecute(org.minima.system.Main.getInstance())
                && (!com.eurobuddha.minimacore.lock.AppLock.isEnabled(context)
                    || com.eurobuddha.minimacore.lock.AppLock.get().isUnlocked()));
        android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        com.eurobuddha.minimaapi.direct.DirectNodeEvents.install(action -> main.post(action));
        com.eurobuddha.salon.MaximaLink.install(context,
                com.eurobuddha.minimacore.maxchat.MaxChat::node,
                com.eurobuddha.minimacore.maxchat.MaxChat::media,
                com.eurobuddha.minimacore.utils.BackgroundWork.pool(2, 16), action -> main.post(action));
        com.eurobuddha.minimacore.maxchat.MaxChat.APPLICATION_LISTENERS.add(com.eurobuddha.salon.MaximaLink::onMessage);
        com.eurobuddha.minimacore.maxchat.MaxChat.UI_LISTENERS.add(com.eurobuddha.salon.MaximaLink::refresh);
        settleDexiconUpgrade(context);
        retireCasino(context);
        // Dexicon speaks Pandamonium's language (tab, dialogs, toasts and its notifications - even before the tab opens).
        com.eurobuddha.dexicon.HostMode.setTranslator(new DexiconTranslations(context));
        // Terminal IDE's log store and the Salon's event watcher follow each app's freeze state.
        if (context.getApplicationContext() instanceof android.app.Application)
            initFreeze((android.app.Application) context.getApplicationContext());
        else syncSubscriptions(context);
    }

    public static void install(Activity raw) {
        if (!(raw instanceof AppCompatActivity)) return;
        AppCompatActivity activity = (AppCompatActivity) raw;
        int selected = PandamoniumDestinations.indexFor(activity.getClass().getName());
        if (selected < 0) return; // no drawer during seed entry, restoration or onboarding
        ViewGroup content = activity.findViewById(android.R.id.content);
        if (content == null || content.getChildCount() == 0 || content.findViewWithTag(TAG) != null) return;

        DrawerLayout drawer = new DrawerLayout(activity);
        drawer.setTag(TAG);
        drawer.setBackgroundColor(BG);
        new androidx.core.view.WindowInsetsControllerCompat(activity.getWindow(), activity.getWindow().getDecorView())
                .setAppearanceLightStatusBars(false);
        drawer.setScrimColor(0x99000000);
        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(BG);
        header.setPadding(dp(activity, 16), 0, dp(activity, 8), 0);
        LinearLayout titles = new LinearLayout(activity);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView brand = text(activity, "Minima Core", 16, TEXT);
        titles.addView(brand);
        titles.addView(text(activity, "Pandamonium", 12, MUTED));
        titles.setGravity(Gravity.CENTER);
        titles.setTag("pandamonium.navigation.brand");
        Button menu = new Button(activity);
        menu.setText("☰");
        menu.setTextSize(25);
        menu.setTextColor(ACCENT);
        menu.setBackgroundColor(Color.TRANSPARENT);
        menu.setPadding(0, 0, 0, 0);
        Language.description(menu, Language.msg(l10n_drawer_open));

        boolean coreScreen = activity instanceof com.eurobuddha.minimacore.main.MainActivity;
        boolean walletScreen = activity instanceof com.eurobuddha.wallet.MainActivity;
        if (!coreScreen) {
            if (walletScreen) header.addView(menu, new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)));
            header.addView(titles, new LinearLayout.LayoutParams(0, dp(activity, 52), 1));
            column.addView(header);
        }
        LinearLayout original = new LinearLayout(activity);
        original.setOrientation(LinearLayout.VERTICAL);
        while (content.getChildCount() > 0) {
            View child = content.getChildAt(0);
            content.removeView(child);
            original.addView(child, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        }
        if (!walletScreen) installMenu(activity, original, column, menu);
        if (coreScreen) {
            androidx.appcompat.widget.Toolbar toolbar = original.findViewById(com.eurobuddha.minimacore.R.id.toolbar);
            toolbar.addView(titles, new androidx.appcompat.widget.Toolbar.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        }
        column.addView(original, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        drawer.addView(column, new DrawerLayout.LayoutParams(-1, -1));

        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(PANEL);
        panel.setPadding(dp(activity, 16), dp(activity, 18), dp(activity, 16), dp(activity, 12));
        TextView heading = text(activity, "Minima Core", 25, TEXT);
        panel.addView(heading);
        TextView subtitle = text(activity, "Pandamonium", 12, MUTED);
        subtitle.setPadding(0, dp(activity, 4), 0, dp(activity, 16));
        panel.addView(subtitle);
        android.content.SharedPreferences navigation = activity.getSharedPreferences("pandamonium_navigation", android.content.Context.MODE_PRIVATE);
        RecyclerView entries = new RecyclerView(activity);
        entries.setTag("pandamonium.navigation.entries");
        entries.setLayoutManager(new LinearLayoutManager(activity));
        class AppList extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
            final java.util.List<Integer> order = drawerOrder(navigation);
            boolean dragging;
            AppList() { setHasStableIds(true); }
            void reload() {
                java.util.List<Integer> saved = drawerOrder(navigation);
                if (!dragging && !order.equals(saved)) { order.clear(); order.addAll(saved); notifyDataSetChanged(); }
            }
            @Override public long getItemId(int position) { return order.get(position); }
            @Override public int getItemCount() { return order.size(); }
            @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
                TextView entry = text(activity, "", 16, TEXT);
                entry.setGravity(Gravity.CENTER_VERTICAL);
                entry.setPadding(dp(activity, 16), 0, dp(activity, 12), 0);
                entry.setCompoundDrawablePadding(dp(activity, 12));
                RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(-1, dp(activity, 50));
                lp.bottomMargin = dp(activity, 4);
                entry.setLayoutParams(lp);
                return new RecyclerView.ViewHolder(entry) {};
            }
            @Override public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
                final int destination = order.get(position);
                TextView entry = (TextView) holder.itemView;
                entry.setText(PandamoniumDestinations.NAMES[destination]);
                android.graphics.drawable.Drawable icon = androidx.appcompat.content.res.AppCompatResources
                        .getDrawable(activity, PandamoniumDestinations.ICONS[destination]).mutate();
                if (destination == 0) icon.setTint(destination == selected ? BG : TEXT);
                icon.setBounds(0, 0, dp(activity, 30), dp(activity, 30));
                entry.setCompoundDrawablesRelative(icon, null, null, null);
                entry.setTextColor(destination == selected ? BG : TEXT);
                Language.description(entry, destination == selected
                        ? Language.msg(l10n_drawer_selected, PandamoniumDestinations.NAMES[destination])
                        : PandamoniumDestinations.NAMES[destination]);
                entry.setSelected(destination == selected);
                GradientDrawable shape = new GradientDrawable();
                shape.setColor(destination == selected ? ACCENT : PANEL);
                shape.setCornerRadius(dp(activity, 10));
                entry.setBackground(shape);
                entry.setOnClickListener(v -> {
                    if (dragging) return;
                    drawer.closeDrawer(Gravity.LEFT);
                    if (PandamoniumDestinations.CLASSES[destination].equals(activity.getClass().getName())) return;
                    if (destination != 0 && (MinimaService.minima == null || MinimaService.haveStartedShutdown())) {
                        Toast.makeText(activity, Language.text(activity, l10n_drawer_start_node), Toast.LENGTH_LONG).show();
                        return;
                    }
                    Intent intent = new Intent();
                    if (PandamoniumDestinations.DEXICON.equals(PandamoniumDestinations.CLASSES[destination])) {
                        intent.setClass(activity, com.eurobuddha.minimacore.main.MainActivity.class).putExtra("pandamonium_tab", "dexicon");
                        intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                        activity.startActivity(intent);
                        return;
                    }
                    intent.setClassName(activity.getPackageName(), PandamoniumDestinations.CLASSES[destination]);
                    intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                    activity.startActivity(intent);
                });
            }
        }
        AppList appList = new AppList();
        entries.setAdapter(appList);
        new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) {
            @Override public int getDragDirs(RecyclerView view, RecyclerView.ViewHolder holder) {
                return holder.getBindingAdapterPosition() > 0 ? super.getDragDirs(view, holder) : 0;
            }
            @Override public boolean onMove(RecyclerView view, RecyclerView.ViewHolder from, RecyclerView.ViewHolder to) {
                int start = from.getBindingAdapterPosition(), end = to.getBindingAdapterPosition();
                if (start <= 0 || end <= 0 || start >= appList.order.size() || end >= appList.order.size()) return false;
                appList.order.add(end, appList.order.remove(start));
                appList.notifyItemMoved(start, end);
                navigation.edit().putString("app_order", PandamoniumOrder.encode(appList.order)).apply();
                return true;
            }
            @Override public void onSwiped(RecyclerView.ViewHolder holder, int direction) {}
            @Override public void onSelectedChanged(RecyclerView.ViewHolder holder, int state) {
                appList.dragging = state == ItemTouchHelper.ACTION_STATE_DRAG;
                if (appList.dragging && holder != null) {
                    holder.itemView.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                    holder.itemView.setAlpha(.8f);
                }
                super.onSelectedChanged(holder, state);
            }
            @Override public void clearView(RecyclerView view, RecyclerView.ViewHolder holder) {
                super.clearView(view, holder);
                holder.itemView.setAlpha(1f);
            }
        }).attachToRecyclerView(entries);
        panel.addView(entries, new LinearLayout.LayoutParams(-1, 0, 1));
        Button language = new Button(activity);
        language.setTag("pandamonium.navigation.language");
        Language.setText(language, Language.msg(l10n_language_title));
        language.setAllCaps(false);
        language.setTextColor(ACCENT);
        language.setBackgroundColor(Color.TRANSPARENT);
        language.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        language.setMinHeight(dp(activity, 48));
        language.setOnClickListener(v -> {
            drawer.closeDrawer(Gravity.LEFT);
            Language.choose(activity, false);
        });
        panel.addView(language, new LinearLayout.LayoutParams(-1, -2));
        TextView mode = text(activity, modeLabel(), 11, MUTED);
        mode.setPadding(0, dp(activity, 12), 0, 0);
        panel.addView(mode);
        int width = Math.min(dp(activity, 330), (int)(activity.getResources().getDisplayMetrics().widthPixels * .88f));
        drawer.addView(panel, new DrawerLayout.LayoutParams(width, -1, Gravity.LEFT));
        drawer.setDrawerTitle(Gravity.LEFT, Language.text(activity, l10n_drawer_apps));
        menu.setOnClickListener(v -> {
            appList.reload();
            Language.setText(mode, modeLabel());
            drawer.openDrawer(Gravity.LEFT);
        });

        OnBackPressedCallback back = new OnBackPressedCallback(false) {
            @Override public void handleOnBackPressed() { drawer.closeDrawer(Gravity.LEFT); }
        };
        activity.getOnBackPressedDispatcher().addCallback(activity, back);
        drawer.addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
            @Override public void onDrawerOpened(View view) {
                appList.reload();
                Language.setText(mode, modeLabel());
                drawer.setDrawerTitle(Gravity.LEFT, Language.text(activity, l10n_drawer_apps));
                back.setEnabled(true);
            }
            @Override public void onDrawerClosed(View view) { back.setEnabled(false); menu.requestFocus(); }
        });
        content.addView(drawer, new ViewGroup.LayoutParams(-1, -1));
        ViewCompat.setOnApplyWindowInsetsListener(drawer, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            // DrawerLayout positions children using margins, ignoring its own padding.
            // Keep both the header and drawer title below the status bar/cutout.
            DrawerLayout.LayoutParams bodyParams = (DrawerLayout.LayoutParams) column.getLayoutParams();
            DrawerLayout.LayoutParams panelParams = (DrawerLayout.LayoutParams) panel.getLayoutParams();
            if (bodyParams.topMargin != bars.top || bodyParams.leftMargin != bars.left || bodyParams.rightMargin != bars.right) {
                bodyParams.topMargin = bars.top; bodyParams.leftMargin = bars.left; bodyParams.rightMargin = bars.right;
                column.setLayoutParams(bodyParams);
            }
            if (panelParams.topMargin != bars.top || panelParams.leftMargin != bars.left) {
                panelParams.topMargin = bars.top; panelParams.leftMargin = bars.left;
                panel.setLayoutParams(panelParams);
            }
            panel.setPadding(dp(activity, 16), dp(activity, 18), dp(activity, 16), dp(activity, 12) + bars.bottom);
            // Existing app roots still handle bottom/IME insets. Avoid counting the status bar twice.
            return new WindowInsetsCompat.Builder(insets)
                    .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, 0, 0, bars.bottom))
                    .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.NONE).build();
        });
        ViewCompat.requestApplyInsets(drawer);
    }

    public static com.eurobuddha.minimacore.main.BaseView createUtilityTab(
            com.eurobuddha.minimacore.main.MainActivity activity) {
        return new HistoryTabView(activity);
    }

    /** Dexicon's open positions on the node's keys (unsettled swaps, live orders, owned pools), or null. A wipe or a seed
     *  rebuild would strand them: only these keys can claim, refund or withdraw (apks/atomix CLAUDE.md: drain first). */
    public static String tradingInFlight(android.content.Context context) {
        try { return com.eurobuddha.dexicon.account.LegacyPositions.describeAny(context); }
        catch (RuntimeException unreadable) { return "Dexicon's trading records could not be read"; }
    }

    /**
     * 2.2.140: what an app update's restart would interrupt, one line each (empty = nothing found). 2.2.141: the apps come
     * from {@link #hasMoneyInFlight} over every destination - the same test that refuses a freeze - so Future Cash's
     * Guardian, Dexicon's published market / OTC offers, NFT Wallet and Atelier mints and airdrops are all covered without
     * a second list; Dexicon's open swaps, orders, pools and pool work are named in the user's language (Dexicon's own
     * dictionary); Mail's outgoing messages still posting are added. Unreadable state is said, never taken as "nothing".
     */
    public static java.util.List<CharSequence> updateInFlight(android.content.Context ctx) {
        java.util.List<CharSequence> lines = new java.util.ArrayList<>();
        for (int id = 1; id < PandamoniumDestinations.CLASSES.length; id++) {
            if (!hasMoneyInFlight(ctx, id)) continue;   // unreadable state answers true
            if (PandamoniumDestinations.DEXICON.equals(PandamoniumDestinations.CLASSES[id])) {
                String open = tradingInFlight(ctx);
                lines.add(open == null ? Language.msg(l10n_update_inflight_dexicon_offers)
                        : Language.msg(l10n_update_inflight_dexicon, localiseDexicon(open, new DexiconTranslations(ctx)::translate)));
            } else lines.add(Language.msg(l10n_update_inflight_app, PandamoniumDestinations.NAMES[id]));
        }
        int mail = mailPosting(ctx);
        if (mail != 0) lines.add(mail < 0 ? Language.msg(l10n_update_inflight_mail_unknown)
                : Language.msg(l10n_update_inflight_mail, String.valueOf(mail)));
        return lines;
    }

    /** The counted pieces LegacyPositions.scan writes (singular, plural), and the host plural that says each one with the
     *  right form for any count (ru/uk have three) - Dexicon's dictionary has only one translation per English text. */
    static final String[][] DEXICON_COUNTED = {
        {" swap in flight", " swaps in flight"}, {" live order", " live orders"},
        {" pool you own", " pools you own"}, {" closed pool not yet proven empty", " closed pools not yet proven empty"}};
    static final int[] DEXICON_PLURALS = {
        com.eurobuddha.minimacore.i18n.R.plurals.l10n_update_dexicon_swaps, com.eurobuddha.minimacore.i18n.R.plurals.l10n_update_dexicon_orders,
        com.eurobuddha.minimacore.i18n.R.plurals.l10n_update_dexicon_pools, com.eurobuddha.minimacore.i18n.R.plurals.l10n_update_dexicon_closed_pools};

    static String localiseDexicon(String english, java.util.function.Function<String, String> translate) {
        return localiseDexicon(english, translate, (kind, n) -> Language.count(DEXICON_PLURALS[kind], n));
    }

    /** Dexicon's English summary ("2 swaps in flight, 1 pool you own") in the user's language, piece by piece: a counted
     *  piece through {@code plural} (kind = its row in {@link #DEXICON_COUNTED}), any other piece through Dexicon's own
     *  dictionary ({@code translate}: null for English or an unknown text). Anything unknown stays English. */
    static String localiseDexicon(String english, java.util.function.Function<String, String> translate,
                                  java.util.function.BiFunction<Integer, Integer, CharSequence> plural) {
        StringBuilder out = new StringBuilder();
        for (String piece : english.split(", ")) {
            java.util.regex.Matcher counted = java.util.regex.Pattern.compile("^(\\d+)(\\D.*)$").matcher(piece);
            String t = null;
            if (counted.matches()) {
                for (int kind = 0; kind < DEXICON_COUNTED.length && t == null; kind++)
                    if (DEXICON_COUNTED[kind][0].equals(counted.group(2)) || DEXICON_COUNTED[kind][1].equals(counted.group(2)))
                        t = plural.apply(kind, Integer.parseInt(counted.group(1))).toString();
                if (t == null) { String rest = translate.apply(counted.group(2)); t = rest == null ? piece : counted.group(1) + rest; }
            } else { String whole = translate.apply(piece); t = whole == null ? piece : whole; }
            if (out.length() > 0) out.append(", ");
            out.append(t);
        }
        return out.toString();
    }

    /** Mail's outgoing rows still 'posting' (integrated/mail CommsDb, table messages), read-only; 0 when Mail was never
     *  opened (no database is created here), -1 when it cannot be read. */
    static int mailPosting(android.content.Context ctx) {
        java.io.File db = ctx.getDatabasePath("minima_mail.db");
        if (!db.isFile()) return 0;
        try (android.database.sqlite.SQLiteDatabase d = android.database.sqlite.SQLiteDatabase.openDatabase(
                     db.getPath(), null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY);
             android.database.Cursor c = d.rawQuery(
                     "SELECT COUNT(*) FROM messages WHERE incoming=0 AND status='posting'", null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        } catch (RuntimeException unreadable) { return -1; }
    }

    /** 2.2.34: the Dexicon tab - trading on the embedded node's own wallet (replaces AtomiX, PandaPools and PandaDEX). */
    public static com.eurobuddha.minimacore.main.BaseView createTradingTab(
            com.eurobuddha.minimacore.main.MainActivity activity) {
        return new DexiconTabView(activity);
    }

    /**
     * 2.2.34 upgrade from the built-in AtomiX / PandaPools / PandaDEX. Android keeps a component's enabled state across an
     * update: the old deep freeze disabled every service and receiver of a frozen app, and Dexicon's vendored PandaPools
     * keeps the SAME component name (com.eurobuddha.pandapools.PoolKeepAliveService) - a frozen PandaPools would leave the
     * Dexicon pool keep-alive silently off. Dexicon is a tab, never frozen: every one of its components goes back to its
     * manifest default at each start. The removed apps' WorkManager jobs name classes that no longer exist: cancelled.
     */
    /**
     * 2.2.111: the Zero Edge Casino is out of the APK pending an audit (integrated/casino/README.md). An installed older
     * build may have left its WorkManager job (its worker class no longer exists) and its notification channels:
     * cancelled and deleted at every start, both idempotent. Its bet secrets (EncryptedSharedPreferences
     * "casino_secrets") are KEPT, so a later build that brings the casino back can still reveal and resolve.
     */
    static void retireCasino(android.content.Context context) {
        try { androidx.work.WorkManager.getInstance(context).cancelUniqueWork("casino_auto_process"); }
        catch (RuntimeException ignored) { /* WorkManager not initialised yet: nothing was scheduled */ }
        android.app.NotificationManager nm = context.getSystemService(android.app.NotificationManager.class);
        if (nm != null) for (String channel : new String[]{"casino_fg", "casino_alert", "casino_timeouts"}) {
            try { nm.deleteNotificationChannel(channel); } catch (RuntimeException ignored) { /* never created */ }
        }
    }

    static void settleDexiconUpgrade(android.content.Context context) {
        // ONCE: from 2.2.39 Dexicon can be frozen, and a reset on every start would undo that.
        android.content.SharedPreferences once = nav(context);
        if (once.getBoolean("dexicon_settled", false)) return;
        once.edit().putBoolean("dexicon_settled", true).apply();
        android.content.pm.PackageManager pm = context.getPackageManager();
        for (String cls : new String[]{"com.eurobuddha.dexicon.maker.MakerService", "com.eurobuddha.pandapools.PoolKeepAliveService",
                "com.eurobuddha.dexicon.maker.HeartbeatReceiver", "com.eurobuddha.dexicon.maker.BootReceiver",
                "com.eurobuddha.dexicon.IntegratedFileProvider"}) {
            try {
                android.content.ComponentName c = new android.content.ComponentName(context, cls);
                if (pm.getComponentEnabledSetting(c) != android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
                    pm.setComponentEnabledSetting(c, android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                            android.content.pm.PackageManager.DONT_KILL_APP);
            } catch (RuntimeException ignored) { /* not in this build */ }
        }
        try {
            androidx.work.WorkManager wm = androidx.work.WorkManager.getInstance(context);
            for (String job : new String[]{"atomix_watch", "pandapools_watch", "pandadex_watch"}) wm.cancelUniqueWork(job);
        } catch (RuntimeException ignored) { /* WorkManager not initialised yet: nothing was scheduled */ }
        // The old built-in AtomiX kept its swap identity, market, OTC and pending-withdrawal state in prefs "atomix" under the
        // SAME keys Dexicon reads from "dexicon_doors" (same engine lineage). Carry them over once, so orders and OTC offers
        // already published under the old identity keep being served and withdrawn - never over anything Dexicon has.
        try {
            android.content.SharedPreferences old = context.getSharedPreferences("atomix", android.content.Context.MODE_PRIVATE);
            android.content.SharedPreferences doors = context.getSharedPreferences("dexicon_doors", android.content.Context.MODE_PRIVATE);
            if (!doors.getBoolean("migrated_builtin_atomix", false)) {
                android.content.SharedPreferences.Editor e = doors.edit();
                if (!doors.contains("swap_pk")) for (java.util.Map.Entry<String, ?> kv : old.getAll().entrySet()) {
                    if (doors.contains(kv.getKey())) continue;
                    Object v = kv.getValue();
                    if (v instanceof String) e.putString(kv.getKey(), (String) v);
                    else if (v instanceof Boolean) e.putBoolean(kv.getKey(), (Boolean) v);
                    else if (v instanceof Integer) e.putInt(kv.getKey(), (Integer) v);
                    else if (v instanceof Long) e.putLong(kv.getKey(), (Long) v);
                    else if (v instanceof Float) e.putFloat(kv.getKey(), (Float) v);
                    else if (v instanceof java.util.Set) { @SuppressWarnings("unchecked") java.util.Set<String> set = (java.util.Set<String>) v; e.putStringSet(kv.getKey(), set); }
                }
                e.putBoolean("migrated_builtin_atomix", true).commit();
            }
        } catch (RuntimeException ignored) { /* best effort: Dexicon then picks a fresh identity, as on a new install */ }
        // The old built-ins' notifications were tagged "pandamonium.atomix.*" / "pandamonium.pandapools"; their Activities are
        // gone, so a tap would do nothing - clear them (Dexicon re-raises anything still true).
        try {
            android.app.NotificationManager nm = context.getSystemService(android.app.NotificationManager.class);
            if (nm != null) for (android.service.notification.StatusBarNotification n : nm.getActiveNotifications()) {
                String tag = n.getTag();
                if (tag != null && (tag.startsWith("pandamonium.atomix") || tag.equals("pandamonium.pandapools"))) nm.cancel(tag, n.getId());
            }
        } catch (RuntimeException ignored) { /* best effort */ }
    }

    private static void installMenu(AppCompatActivity activity, ViewGroup original,
                                    LinearLayout column, Button menu) {
        // An app that REBUILDS its header at runtime (AtomiX re-renders every ~30s)
        // draws its own nav button each rebuild and opts out here - anything we
        // insert once would die with the first rebuild.
        if (original.findViewWithTag("pandamonium.app.toolbar.self") != null) return;
        View target = activity instanceof com.eurobuddha.minimacore.main.MainActivity
                ? original.findViewById(com.eurobuddha.minimacore.R.id.toolbar)
                : original.findViewWithTag("pandamonium.app.toolbar");
        if (target instanceof androidx.appcompat.widget.Toolbar) {
            androidx.appcompat.widget.Toolbar toolbar = (androidx.appcompat.widget.Toolbar) target;
            if (activity instanceof com.eurobuddha.minimacore.main.MainActivity) toolbar.setTitle("");
            androidx.appcompat.graphics.drawable.DrawerArrowDrawable icon =
                    new androidx.appcompat.graphics.drawable.DrawerArrowDrawable(activity);
            icon.setColor(ACCENT);
            toolbar.setNavigationIcon(icon);
            Language.navigationDescription(toolbar, Language.msg(l10n_drawer_open));
            toolbar.setNavigationOnClickListener(v -> menu.performClick());
        } else if (target instanceof LinearLayout && ((LinearLayout) target).getOrientation() == LinearLayout.HORIZONTAL) {
            ((LinearLayout) target).addView(menu, 0, new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)));
        } else if (target != null && target.getParent() instanceof ViewGroup) {
            // Entropy's header is vertical; keep its controls together beside navigation.
            ViewGroup parent = (ViewGroup) target.getParent();
            int index = parent.indexOfChild(target);
            ViewGroup.LayoutParams params = target.getLayoutParams();
            parent.removeView(target);
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(menu, new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)));
            row.addView(target, new LinearLayout.LayoutParams(0, -2, 1));
            parent.addView(row, index, params);
        } else {
            // Secondary IDE editor has no app header tag; navigation remains below the brand.
            LinearLayout row = new LinearLayout(activity);
            row.addView(menu, new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)));
            column.addView(row);
        }
    }

    private static CharSequence modeLabel() {
        return org.minima.system.params.GeneralParams.USE_BLOCK_AS_KEYUSES
                ? Language.msg(l10n_drawer_block_mode) : Language.msg(l10n_drawer_classic_mode);
    }

    static TextView text(Activity a, CharSequence value, int size, int color) {
        TextView view = new TextView(a); Language.setText(view, value); view.setTextSize(size); view.setTextColor(color);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); return view;
    }
    static int dp(Activity a, int value) { return Math.round(value * a.getResources().getDisplayMetrics().density); }
}
