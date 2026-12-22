package com.eurobuddha.minimacore.integrated;

import com.eurobuddha.minimacore.i18n.Language;

import static com.eurobuddha.minimacore.i18n.R.string.*;

/** 2.2.156: Pandamonium's per-app specifics for {@link IntegratedShell} (moved unchanged from PandamoniumHooks). */
final class IntegratedApps {
    private IntegratedApps() {}

    // 2.2.158: PandaMinima shares this file; it names itself through SHELL_BRAND (Pandamonium's is empty: unchanged).
    static final String BRAND = com.eurobuddha.minimacore.BuildConfig.SHELL_BRAND.isEmpty()
            ? "Pandamonium" : com.eurobuddha.minimacore.BuildConfig.SHELL_BRAND;

    static boolean isWalletScreen(android.app.Activity activity) { return activity instanceof com.eurobuddha.wallet.MainActivity; }

    static boolean requiresSecureScreen(android.app.Activity activity) {
        return (activity instanceof com.eurobuddha.wallet.MainActivity
                && ((com.eurobuddha.wallet.MainActivity) activity).isSensitiveScreen())
                || (activity instanceof com.eurobuddha.entropy.MainActivity
                && !((com.eurobuddha.entropy.MainActivity) activity).demoMode());
    }

    /** Pandamonium's own start-up steps, called from PandamoniumHooks.initialize (moved unchanged). */
    static void initialize(android.content.Context context, android.os.Handler main) {
        if (com.eurobuddha.minimacore.BuildConfig.PANDAMINIMA) {   // 2.2.223: ids in full, never shortened
            com.eurobuddha.statenft.Util.sFullIds = true;
            com.eurobuddha.salon.Util.sFullIds = true;
            com.eurobuddha.blockexplorer.Util.sFullIds = true;
            com.eurobuddha.utxo.Util.sFullIds = true;
            com.eurobuddha.nftwallet.Util.sFullIds = true;
            com.eurobuddha.terminalide.txn.TxnView.sFullIds = true;
            com.eurobuddha.terminalide.ide.ScriptsView.sFullIds = true;
            com.eurobuddha.mail.MainActivity.sFullIds = true;   // 2.2.224
            com.eurobuddha.mail.MainActivity.sReplies = true;   // 2.2.237: Mail 0.5.34 reply
            com.eurobuddha.mail.integratedcomms.CommsScanner.sHistory = true;   // 2.2.237: Mail 0.5.35/0.5.36 Fetch older mail
            com.eurobuddha.wallet.SweepFlow.sForgetSpent = true;   // 2.2.227: Forget proven-spent sweep records
            com.eurobuddha.dexicon.IdleCheck.sSleepWhenIdle = true;   // 2.2.231: Dexicon sleeps when nothing is live
            com.eurobuddha.history.HistoryExplorer.sEnabled = true;   // 2.2.234: History backfill from block.minima.global
        }
        com.eurobuddha.wallet.MainActivity.installScreenshotPolicy(() ->
                com.eurobuddha.minimacore.MinimaApplication.screenshotsAllowed(context));
        com.eurobuddha.wallet.EmbeddedWallet.install(() ->
                EmbeddedNodeTransport.canExecute(org.minima.system.Main.getInstance())
                && (!com.eurobuddha.minimacore.lock.AppLock.isEnabled(context)
                    || com.eurobuddha.minimacore.lock.AppLock.get().isUnlocked()));
        com.eurobuddha.salon.MaximaLink.install(context,
                com.eurobuddha.minimacore.maxchat.MaxChat::node,
                com.eurobuddha.minimacore.maxchat.MaxChat::media,
                com.eurobuddha.minimacore.utils.BackgroundWork.pool(2, 16), action -> main.post(action));
        com.eurobuddha.minimacore.maxchat.MaxChat.APPLICATION_LISTENERS.add(com.eurobuddha.salon.MaximaLink::onMessage);
        com.eurobuddha.minimacore.maxchat.MaxChat.UI_LISTENERS.add(com.eurobuddha.salon.MaximaLink::refresh);
        settleDexiconUpgrade(context);
        retireCasino(context);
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

    /**
     * 2.2.34 upgrade from the built-in AtomiX / PandaPools / PandaDEX. Android keeps a component's enabled state across an
     * update: the old deep freeze disabled every service and receiver of a frozen app, and Dexicon's vendored PandaPools
     * keeps the SAME component name (com.eurobuddha.pandapools.PoolKeepAliveService) - a frozen PandaPools would leave the
     * Dexicon pool keep-alive silently off. Dexicon is a tab, never frozen: every one of its components goes back to its
     * manifest default at each start. The removed apps' WorkManager jobs name classes that no longer exist: cancelled.
     */
    static void settleDexiconUpgrade(android.content.Context context) {
        // ONCE: from 2.2.39 Dexicon can be frozen, and a reset on every start would undo that.
        android.content.SharedPreferences once = IntegratedShell.nav(context);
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

    /** Java packages of an app whose components live outside its screen's package, or null for the default. */
    static String[] packagesFor(String cls) {
        if (cls.equals("com.eurobuddha.minimacore.integrated.MallActivity"))
            return new String[]{"com.eurobuddha.merchshop", "com.eurobuddha.merchstudio", "com.eurobuddha.merchinbox"};
        return null;
    }

    /** Money an app's background watcher must keep protecting (Dexicon's own test is in IntegratedShell). */
    static boolean hasMoneyInFlight(android.content.Context ctx, String cls) {
        switch (cls) {
            case "com.eurobuddha.futurecashnext.MainActivity":
                return new com.eurobuddha.futurecashnext.Cfg(ctx).is(com.eurobuddha.futurecashnext.Cfg.GUARDIAN_ON, false);
            case "com.eurobuddha.nftwallet.MainActivity": return com.eurobuddha.nftwallet.MintDriver.hasWork(ctx);
            case "com.eurobuddha.statenft.MainActivity": return com.eurobuddha.statenft.MintService.hasWork(ctx);
            default: return false;
        }
    }

    /** Mail's outgoing messages still posting, for the update restart warning. */
    static void updateInFlightExtras(android.content.Context ctx, java.util.List<CharSequence> lines) {
        int mail = mailPosting(ctx);
        if (mail != 0) lines.add(mail < 0 ? Language.msg(l10n_update_inflight_mail_unknown)
                : Language.msg(l10n_update_inflight_mail, String.valueOf(mail)));
    }

    // Process-start subscriptions of Terminal IDE (every node log line into SQLite) and the Salon.
    private static com.eurobuddha.minimaapi.direct.DirectNodeEvents.Listener sTerminalLog, sSalonEvents;
    private static boolean sTerminalOn, sSalonOn;

    static void syncSubscriptions(android.content.Context ctx) {
        synchronized (IntegratedShell.class) { syncLocked(ctx); }
    }

    private static void syncLocked(android.content.Context ctx) {
        int term = PandamoniumDestinations.indexFor("com.eurobuddha.terminalide.MainActivity");
        int salon = PandamoniumDestinations.indexFor("com.eurobuddha.salon.MainActivity");
        boolean termWant = !IntegratedShell.isFrozen(ctx, term) || IntegratedShell.sOpen.getOrDefault(term, 0) > 0;
        boolean salonWant = !IntegratedShell.isFrozen(ctx, salon) || IntegratedShell.sOpen.getOrDefault(salon, 0) > 0;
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
}
