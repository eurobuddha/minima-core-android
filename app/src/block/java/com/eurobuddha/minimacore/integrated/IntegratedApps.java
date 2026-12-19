package com.eurobuddha.minimacore.integrated;

/**
 * 2.2.156: BlackBear's per-app specifics for {@link IntegratedShell} and {@link PandamoniumHooks}. Its only integrated
 * apps are ETH Wallet and Dexicon, which need nothing beyond the shared code: no wallet screen, no Salon or Terminal
 * subscriptions, no Mail, and no Pandamonium upgrade history (built-in AtomiX / PandaPools / casino) to settle.
 */
final class IntegratedApps {
    private IntegratedApps() {}

    static final String BRAND = "BlackBear";

    static boolean isWalletScreen(android.app.Activity activity) { return false; }

    /** As in Pandamonium, ETH Wallet guards its own secret screens; nothing else here shows a secret. */
    static boolean requiresSecureScreen(android.app.Activity activity) { return false; }

    static void initialize(android.content.Context context, android.os.Handler main) {}

    static String[] packagesFor(String cls) { return null; }

    /** ETH Wallet keeps no background watcher (as in Pandamonium); Dexicon's own test is in IntegratedShell. */
    static boolean hasMoneyInFlight(android.content.Context ctx, String cls) { return false; }

    static void updateInFlightExtras(android.content.Context ctx, java.util.List<CharSequence> lines) {}

    static void syncSubscriptions(android.content.Context ctx) {}
}
