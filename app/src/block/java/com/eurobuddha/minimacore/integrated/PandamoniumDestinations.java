package com.eurobuddha.minimacore.integrated;

/**
 * Explicit allowlist: navigation never launches an external package or untrusted class name.
 * 2.2.156 (owner, 19 Dec 2026: "a Pandamonium build, but as BlackBear, with only an ETH wallet bundle"): BlackBear's
 * integrated apps are ETH Wallet and the Dexicon tab, with the same names, icons and screens as Pandamonium's.
 */
public final class PandamoniumDestinations {
    private PandamoniumDestinations() {}
    /** The Dexicon tab's screen: an app-list entry that opens the tab (never started as an Activity). */
    public static final String DEXICON = "com.eurobuddha.dexicon.MainActivity";
    public static final String[] NAMES = {"Minima Core", "ETH Wallet", "Dexicon"};
    // Existing launcher artwork, indexed by destination identity rather than display order.
    public static final int[] ICONS = {
        com.eurobuddha.minimacore.R.drawable.ic_minima,
        com.eurobuddha.ethwallet.R.mipmap.pm_ethwallet_ic_launcher,
        com.eurobuddha.dexicon.R.mipmap.pm_dexicon_ic_launcher
    };
    public static final String[] CLASSES = {
        "com.eurobuddha.minimacore.main.MainActivity", "com.eurobuddha.ethwallet.MainActivity", DEXICON
    };

    public static int indexFor(String activityClass) {
        for (int i = 0; i < CLASSES.length; i++) {
            if (CLASSES[i].equals(activityClass)) return i;
        }
        return -1;
    }
}
