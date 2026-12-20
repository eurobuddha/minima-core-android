package com.eurobuddha.wallet;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 2.2.171 (PandaMinima, Move to block-based keys, step 3): the wallet's own Sweep pieces, reused rather than rewritten
 * (owner, 20 Dec 2026: "we have the sweepflow inside minimaWallet companion app"). Same package as the integrated
 * wallet so its package-private planner and receipt checks are called as they are, unchanged:
 * <ul><li>{@link SweepPlanner#plan}: whole-coin vs pooled classification, unstamped-locked refusal, and its chunk
 *     limits (10 inputs, 4 keys, 48 KiB estimate per transaction under the 64 KiB TxPoW cap);
 * <li>{@link SweepPending#receiptId} and {@link SweepPending#included}: the strict receipt (matches the signed
 *     transaction id) and current-chain inclusion (non-zero block id, tip - block == confirmations, depth &ge; 3).</ul>
 * What differs from the wallet's Sweep: the NODE signs (txnsign publickey:auto), because these coins are at the node's
 * own classic keys and the node is their only signer (one seed, one signer).
 */
public final class BlockMoveSweepBridge {
    private BlockMoveSweepBridge() {}

    /** One planned transaction, coins as org.json copies of the node's coin JSON. */
    public static final class Batch {
        public final boolean whole;
        public final String tokenId, label;
        public final List<org.json.JSONObject> coins;
        public final int estimatedBytes;
        Batch(boolean whole, String tokenId, String label, List<org.json.JSONObject> coins, int estimatedBytes) {
            this.whole = whole; this.tokenId = tokenId; this.label = label; this.coins = coins; this.estimatedBytes = estimatedBytes;
        }
    }

    public static final class Plan {
        public final List<Batch> batches = new ArrayList<>();
        /** One line per coin the wallet's planner will not sweep (full coin id + reason). */
        public final List<String> skipped = new ArrayList<>();
        public final List<String> oversized = new ArrayList<>();
        public int signatures, locked;
    }

    /**
     * @param coins          `coins relevant:true` response (the node's own JSON type)
     * @param simpleAddresses the node's simple:true script addresses (0x hex, any case)
     * @param pending        coin ids already in an earlier, unfinished sweep transaction
     */
    public static Plan plan(org.minima.utils.json.JSONArray coins, Set<String> simpleAddresses, Set<String> pending) {
        final Set<String> own = new HashSet<>();
        for (String a : simpleAddresses) own.add(a.toUpperCase(Locale.ROOT));
        SweepPlanner.Plan p = SweepPlanner.plan(coins, a -> own.contains(a == null ? "" : a.toUpperCase(Locale.ROOT)) ? 0 : null, pending);
        Plan out = new Plan();
        out.skipped.addAll(p.skipped);
        out.oversized.addAll(p.oversizedWarnings);
        out.signatures = p.signatures;
        out.locked = p.lockedCount;
        for (SweepPlanner.Job j : p.jobs) {
            List<org.json.JSONObject> list = new ArrayList<>();
            for (org.minima.utils.json.JSONObject c : j.coins) {
                try { list.add(new org.json.JSONObject(c.toString())); }
                catch (org.json.JSONException e) { throw new IllegalArgumentException("Invalid coin", e); }
            }
            out.batches.add(new Batch(j.whole, j.tokenid, j.label, list, j.estBytes));
        }
        return out;
    }

    public static String receiptId(String transactionId, org.json.JSONObject postReply) {
        return SweepPending.receiptId(transactionId, postReply);
    }

    public static boolean included(org.json.JSONObject onchainReply) { return SweepPending.included(onchainReply); }

    public static boolean validId(String id) { return SweepPending.validId(id); }
}
