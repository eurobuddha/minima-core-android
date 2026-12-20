package com.eurobuddha.minimacore.main.blockmove;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 2.2.170: what a move in progress has decided, kept across process death so a later step resumes and never repeats.
 * Never holds a phrase, seed or key: only the kind of phrase chosen and the destination address (both in full).
 * Steps 3 and 4 add the sweep's transaction ids and the stage reached.
 */
public final class BlockMoveState {
    private BlockMoveState() {}

    public static final String SAME = "same", NEW = "new", ANY = "any";
    static final String PREFS = "pandaminima_blockmove";

    public static void save(Context c, String kind, String destinationHex, String destinationMx) {
        if (!SAME.equals(kind) && !NEW.equals(kind) && !ANY.equals(kind)) throw new IllegalArgumentException("kind");
        if (destinationHex == null || !destinationHex.matches("0x[0-9A-Fa-f]{64}") || destinationMx == null
                || !destinationMx.startsWith("Mx")) throw new IllegalArgumentException("destination");
        prefs(c).edit().putString("kind", kind).putString("dest", destinationHex).putString("destMx", destinationMx)
                .putString("stage", "planned").putLong("at", System.currentTimeMillis()).commit();
    }

    public static String kind(Context c) { return prefs(c).getString("kind", null); }
    public static String destination(Context c) { return prefs(c).getString("dest", null); }
    public static String destinationMx(Context c) { return prefs(c).getString("destMx", null); }
    public static String stage(Context c) { return prefs(c).getString("stage", null); }

    public static void clear(Context c) { prefs(c).edit().clear().commit(); }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
}
