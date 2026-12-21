package com.eurobuddha.minimacore.integrated;

import android.app.Activity;
import com.eurobuddha.minimacore.i18n.Language;

import static com.eurobuddha.minimacore.i18n.R.string.*;

/**
 * 2.2.156: the integrated-app machinery shared by Pandamonium and BlackBear (moved unchanged from Pandamonium's
 * PandamoniumHooks): the Apps tab's Internal list, Off / hidden, the deep freeze and thaw-on-open, the Dexicon tab's
 * visibility, and what a wipe, a seed rebuild or an update restart would interrupt. Each build's app list is its own
 * {@link PandamoniumDestinations}; its per-app specifics are its own {@link IntegratedApps}.
 */
final class IntegratedShell {
    private static final String TAG = "pandamonium.navigation.shell";
    private IntegratedShell() {}

    static final String NAV_PREFS = "pandamonium_navigation";
    static final String KEY_DISABLED = "app_disabled";
    static final String KEY_FROZEN = "app_frozen";
    static final String KEY_FREEZE_INIT = "freeze_initialized";

    // ---- integrated apps (the Apps tab's Internal list) --------------------

    static java.util.Set<Integer> disabledSet(android.content.SharedPreferences nav) {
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

    static java.util.Set<Integer> idSet(android.content.SharedPreferences nav, String key) {
        java.util.Set<Integer> out = new java.util.HashSet<>();
        String saved = nav.getString(key, "");
        if (saved != null && !saved.isEmpty()) for (String name : saved.split(",")) {
            int idx = PandamoniumDestinations.indexFor(name);
            if (idx > 0) out.add(idx);
        }
        return out;
    }

    static void saveIdSet(android.content.SharedPreferences nav, String key, java.util.Set<Integer> ids) {
        java.util.List<String> names = new java.util.ArrayList<>();
        for (int d : ids) if (d > 0 && d < PandamoniumDestinations.CLASSES.length) names.add(PandamoniumDestinations.CLASSES[d]);
        nav.edit().putString(key, String.join(",", names)).apply();
    }

    static android.content.SharedPreferences nav(android.content.Context ctx) {
        return ctx.getSharedPreferences(NAV_PREFS, android.content.Context.MODE_PRIVATE);
    }

    /** The Java packages whose components belong to integrated app {@code id}. */
    static String[] packagesFor(int id) {
        String cls = PandamoniumDestinations.CLASSES[id];
        if (cls.equals(PandamoniumDestinations.DEXICON))   // its maker, keep-alive, boot/heartbeat receivers and pool worker
            return new String[]{"com.eurobuddha.dexicon", "com.eurobuddha.pandapools"};
        String[] own = IntegratedApps.packagesFor(cls);
        if (own != null) return own;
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
                case PandamoniumDestinations.DEXICON: {   // open swaps / orders / pools, or a market or OTC offer published
                    android.content.SharedPreferences doors = ctx.getSharedPreferences("dexicon_doors", android.content.Context.MODE_PRIVATE);
                    return com.eurobuddha.dexicon.account.LegacyPositions.describeAny(ctx) != null
                            || doors.getBoolean("auto_publish", false) || doors.getBoolean("otc_auto", false);
                }
                default: return IntegratedApps.hasMoneyInFlight(ctx, PandamoniumDestinations.CLASSES[id]);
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
        IntegratedApps.syncSubscriptions(ctx);
    }

    /** WorkManager tags every request with its worker's class name: cancel the app's jobs by that. */
    static void cancelWork(android.content.Context ctx, String[] pkgs) {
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

    static final java.util.Map<Integer, Integer> sOpen = new java.util.HashMap<>();

    /** Process start: new installs begin with every integrated app frozen (owner decision,
     *  2026-10-22); then make the component state match the saved choices. Opening thaws. */
    static void initFreeze(android.app.Application app) {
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
        IntegratedApps.syncSubscriptions(app);
        app.registerActivityLifecycleCallbacks(new android.app.Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityPreCreated(Activity a, android.os.Bundle b) { thawFor(a); }
            @Override public void onActivityCreated(Activity a, android.os.Bundle b) { }
            @Override public void onActivityStarted(Activity a) {
                int id = idForClass(a.getClass().getName());
                if (id > 0) synchronized (IntegratedShell.class) { sOpen.merge(id, 1, Integer::sum); }
                thawFor(a);
            }
            @Override public void onActivityResumed(Activity a) { }
            @Override public void onActivityPaused(Activity a) { }
            @Override public void onActivityStopped(Activity a) {
                int id = idForClass(a.getClass().getName());
                if (id <= 0) return;
                int left;
                synchronized (IntegratedShell.class) { left = Math.max(0, sOpen.getOrDefault(id, 1) - 1); sOpen.put(id, left); }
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
    static void thawFor(Activity a) {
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

    /** 2.2.216: is integrated app {@code id} on (in the drawer)? The host always is. */
    public static boolean integratedEnabled(android.content.Context ctx, int id) {
        return id <= 0 || !disabledSet(ctx.getSharedPreferences(NAV_PREFS, android.content.Context.MODE_PRIVATE)).contains(id);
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
    static java.util.List<Integer> drawerOrder(android.content.SharedPreferences nav) {
        java.util.List<Integer> order = PandamoniumOrder.decode(nav.getString("app_order", ""));
        java.util.Set<Integer> disabled = disabledSet(nav);
        order.removeIf(d -> d != 0 && disabled.contains(d));
        return order;
    }

    /** 2.2.222: set by a wipe (Reset Minima, the move to block-based keys); read once the new wallet's node is up. */
    public static final String FRESH_TRADING_IDENTITY = "dexicon_fresh_identity";

    /**
     * 2.2.222, PandaMinima (onboarding audit #7, emulator): a wipe kept Dexicon's AtomiX swap identity, a key of the OLD
     * wallet. On the new wallet - another key mode, or another seed - AtomiX's IdentityWatch found it was not one of the
     * node's keys and halted trading for good ("reinstall required"). The first time the new wallet's node is up, this
     * runs Dexicon's own "Start fresh" (DoorHost.startFreshIdentity: refused while a swap still settles) once - only when
     * Dexicon holds nothing on the old keys (tradingInFlight); otherwise the halt and Dexicon's rescue card stay in charge.
     */
    public static void freshTradingIdentityAfterWipe(android.content.Context ctx) {
        android.content.SharedPreferences main = ctx.getSharedPreferences("main_prefs", android.content.Context.MODE_PRIVATE);
        if (!main.getBoolean(FRESH_TRADING_IDENTITY, false)) return;
        main.edit().remove(FRESH_TRADING_IDENTITY).apply();
        try {
            String pk = ctx.getSharedPreferences("dexicon_doors", android.content.Context.MODE_PRIVATE).getString("swap_pk", "");
            if (pk == null || pk.isEmpty()) return;                                // Dexicon never traded: nothing to move on
            String open = tradingInFlight(ctx);
            if (open != null) {
                com.eurobuddha.minimacore.utils.logger.log("Dexicon keeps its old swap identity after the wipe: " + open);
                return;
            }
            String refused = com.eurobuddha.dexicon.doors.DoorHost.get(ctx.getApplicationContext()).startFreshIdentity();
            com.eurobuddha.minimacore.utils.logger.log(refused == null
                    ? "Dexicon: old swap identity " + pk + " forgotten after the wipe; a key of this wallet is used from now on"
                    : "Dexicon keeps its old swap identity after the wipe: " + refused);
        } catch (RuntimeException e) {
            com.eurobuddha.minimacore.utils.logger.log("Dexicon fresh identity after the wipe failed: " + e);
        }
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
        IntegratedApps.updateInFlightExtras(ctx, lines);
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

    /** 2.2.34: the Dexicon tab - trading on the embedded node's own wallet (replaces AtomiX, PandaPools and PandaDEX). */
    public static com.eurobuddha.minimacore.main.BaseView createTradingTab(
            com.eurobuddha.minimacore.main.MainActivity activity) {
        return new DexiconTabView(activity);
    }
}
