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

    // ---- 2.2.174: the rebuild (step 4) ----------------------------------------------------------------------
    /** swept → converting (phrase proven against the destination, identities recorded, about to wipe; the restore
     *  screens and the post-check follow) → done (post-check passed). */
    public static final String CONVERTING = "converting", DONE = "done";
    /** Key uses for the block restore: the tip when the wipe was decided plus a day of blocks (block keys track the
     *  chain tip; never lower than the tip - minima skill rule 29). */
    static final int KEYUSES_MARGIN = 1728;

    /** Recorded just before the wipe: public identities to compare after the rebuild, and the restore's key uses. */
    public static void converting(Context c, String keets, String max, String eth, long tip) {
        if (tip <= 0 || tip + KEYUSES_MARGIN > com.eurobuddha.minimacore.main.ResyncJob.maxKeyUses(true)) throw new IllegalArgumentException("tip");
        if (!prefs(c).edit().putString("keets", keets == null ? "" : keets).putString("max", max == null ? "" : max)
                .putString("eth", eth == null ? "" : eth).putInt("keyuses", (int) tip + KEYUSES_MARGIN)
                .putString("stage", CONVERTING).putString("wipe", "").putLong("convertedAt", System.currentTimeMillis()).commit())
            throw new IllegalStateException("Could not save the move");
    }

    public static String before(Context c, String what) { return prefs(c).getString(what, ""); }

    /** True while a rebuild is in progress (read by name from main code: prefs "pandaminima_blockmove", "stage"). */
    public static boolean isConverting(Context c) { return CONVERTING.equals(stage(c)); }

    /** The key uses for the block restore, or 0 when no rebuild is in progress. */
    public static int restoreKeyUses(Context c) { return isConverting(c) ? prefs(c).getInt("keyuses", 0) : 0; }

    // ---- 2.2.179: the wipe and the restore are tied to the move -------------------------------------------------
    /** MainActivity.wipeData writes "wipe" = "started" before it deletes anything and "done" after (by name). */
    public static boolean wipeFinished(Context c) { return "done".equals(prefs(c).getString("wipe", "")); }

    public static void wipeFinishedNow(Context c) {
        if (!prefs(c).edit().putString("wipe", "done").commit()) throw new IllegalStateException("Could not save the move");
    }

    public static final int RESTORE_OK = 0, RESTORE_WRONG_PHRASE = 1, RESTORE_LOW_KEYUSES = 2;

    /**
     * The restore that follows the wipe (RestoreWalletSyncActivity, by name; off the UI thread - it derives a key).
     * The funds are at the move's destination, so only the phrase that makes that address may be restored, and its
     * key uses may not go below the figure the move fixed (a block key signs at the chain tip, never under it).
     * RESTORE_OK when no rebuild is in progress.
     */
    public static int restoreCheck(Context c, String phrase, boolean asTyped, int keyUses) {
        if (!isConverting(c)) return RESTORE_OK;
        return restoreCheck(destination(c), prefs(c).getInt("keyuses", 0), phrase, asTyped, keyUses);
    }

    /** Pure: the journalled destination and key uses against what was typed. */
    static int restoreCheck(String dest, int fixedKeyUses, String phrase, boolean asTyped, int keyUses) {
        boolean match;
        try { match = dest != null && phrase != null && dest.equalsIgnoreCase(BlockMoveKeys.destination(BlockMoveKeys.baseSeed(phrase, asTyped)).address); }
        catch (RuntimeException e) { match = false; }
        if (!match) return RESTORE_WRONG_PHRASE;
        return fixedKeyUses <= 0 || keyUses < fixedKeyUses ? RESTORE_LOW_KEYUSES : RESTORE_OK;
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
}
