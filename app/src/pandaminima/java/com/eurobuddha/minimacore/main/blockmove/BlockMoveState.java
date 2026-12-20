package com.eurobuddha.minimacore.main.blockmove;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 2.2.170: what a move in progress has decided, kept across process death so a later step resumes and never repeats.
 * Never holds a phrase, seed or key: only the kind of phrase chosen and the destination address (both in full).
 * 2.2.171 adds the sweep journal (batches, coin ids, transaction and txpow ids, status) and the stage reached.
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

    // ---- 2.2.171: the sweep (step 3) ------------------------------------------------------------------------
    /** planned (report shown) → sweeping (a batch was journalled: the move can no longer be cancelled) → swept (every
     *  batch on chain at depth 3 and no coin left at the old addresses). */
    public static final String PLANNED = "planned", SWEEPING = "sweeping", SWEPT = "swept";

    public static void stage(Context c, String stage) {
        if (!prefs(c).edit().putString("stage", stage).commit()) throw new IllegalStateException("Could not save the move");
    }

    /** The sweep journal (see {@link BlockMoveSweep}). An unreadable journal throws: it is never treated as empty. */
    public static BlockMoveSweep.Store store(Context c) {
        final SharedPreferences p = prefs(c);
        return new BlockMoveSweep.Store() {
            @Override public org.json.JSONArray jobs() {
                String raw = p.getString("jobs", null);
                if (raw == null) return new org.json.JSONArray();
                try { return new org.json.JSONArray(raw); }
                catch (org.json.JSONException e) { throw new IllegalStateException("The move's journal is unreadable", e); }
            }
            @Override public void save(org.json.JSONArray jobs) {
                String previous = p.getString("jobs", null);
                if (!p.edit().putString("jobs", jobs.toString()).commit()) {
                    // SharedPreferences may keep the new value in memory when the disk write fails (SalonStore rule).
                    p.edit().putString("jobs", previous).commit();
                    throw new IllegalStateException("Could not save the move's journal");
                }
            }
        };
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
}
