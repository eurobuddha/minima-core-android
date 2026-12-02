package com.eurobuddha.minimacore.integrated;
public final class PandamoniumHooks {
    private PandamoniumHooks() {}
    public static boolean requiresSecureScreen(android.app.Activity activity) { return false; }
    public static com.eurobuddha.minimacore.main.BaseView createUtilityTab(com.eurobuddha.minimacore.main.MainActivity activity) {
        // BlackBear's utility tab is History (Terminal lives in the overflow menu).
        return new HistoryTabView(activity);
    }
    /** Only Pandamonium trades on the node wallet: nothing here can be stranded by a wipe or a seed rebuild. */
    public static String tradingInFlight(android.content.Context context) { return null; }
    public static boolean tradingTabVisible(android.content.Context context) { return false; }
    /** 2.2.140: no integrated app here keeps work in flight that an update's restart could interrupt. */
    public static java.util.List<CharSequence> updateInFlight(android.content.Context context) { return java.util.Collections.emptyList(); }
    /** Only Pandamonium has a trading tab (2.2.34: Dexicon on the embedded node wallet). */
    public static com.eurobuddha.minimacore.main.BaseView createTradingTab(com.eurobuddha.minimacore.main.MainActivity activity) {
        return null;
    }
    public static void initialize(android.content.Context context) {
        // History talks to the embedded node via DirectNodeApi and listens on DirectNodeEvents.
        // No integrated-app host, wallet or salon here — only the node API History needs.
        com.eurobuddha.minimaapi.direct.DirectNodeApi.install(new EmbeddedNodeTransport(context));
        android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        com.eurobuddha.minimaapi.direct.DirectNodeEvents.install(action -> main.post(action));
    }
    public static void install(android.app.Activity activity) {}
    // No integrated-app drawer in this build — the Apps tab shows External only.
    public static java.util.List<IntegratedApp> integratedApps(android.content.Context ctx) {
        return java.util.Collections.emptyList();
    }
    public static void setIntegratedEnabled(android.content.Context ctx, int id, boolean enabled) {}
    public static CharSequence setIntegratedFrozen(android.content.Context ctx, int id, boolean frozen) { return null; }
}
