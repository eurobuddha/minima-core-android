package com.eurobuddha.minimacore.main.blockmove;

import com.eurobuddha.wallet.BlockMoveSweepBridge;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 2.2.171 (step 3): a fresh read of the node right before the one-tap confirm (and after the batches confirm, to find
 * coins that arrived later). Coins already held by an unfinished batch of the journal are left out: they are on their
 * way. Pure apart from the {@link BlockMoveSweep.Node} it reads, so it is unit-tested.
 */
final class BlockMoveSweepPrep {
    static final int OK = 0, NOT_SYNCED = 1, SCRIPT_COINS = 2, YOUNG = 3, SKIPPED = 4;
    /** Coins need this many confirmations before the node's wallet will spend them (GlobalParams.MINIMA_CONFIRM_DEPTH). */
    static final long MIN_DEPTH = 3;
    /** Any well-formed address: the pre-check builds the commands only to see that every coin can be copied. */
    static final String PROBE_DEST = "0x" + "00".repeat(32);

    int stopReason = OK;
    String detail = "";
    long tipMillis;
    /** Exact totals and coins not at a simple address (BlockMovePlan). */
    BlockMovePlan totals;
    /** The wallet planner's batches. */
    BlockMoveSweepBridge.Plan plan;

    static BlockMoveSweepPrep read(BlockMoveSweep.Node node, JSONArray journal) throws Exception {
        BlockMoveSweepPrep p = new BlockMoveSweepPrep();
        JSONObject block = response(node, "block");
        p.tipMillis = block.optLong("timemilli", 0);
        long tip = Long.parseLong(block.optString("block", "0"));
        if (tip <= 0 || !BlockMovePlan.synced(p.tipMillis, System.currentTimeMillis())) { p.stopReason = NOT_SYNCED; return p; }
        JSONObject coinsReply = node.run("coins relevant:true"), scriptsReply = node.run("scripts");
        JSONArray coins = coinsReply == null ? null : coinsReply.optJSONArray("response");
        JSONArray scripts = scriptsReply == null ? null : scriptsReply.optJSONArray("response");
        if (!BlockMoveSweep.truthy(coinsReply, "status") || !BlockMoveSweep.truthy(scriptsReply, "status") || coins == null || scripts == null)
            throw new IllegalStateException("the node did not list its coins");
        Set<String> active = BlockMoveSweep.activeCoins(journal);
        JSONArray open = new JSONArray();
        for (int i = 0; i < coins.length(); i++) {
            JSONObject c = coins.getJSONObject(i);
            if (!active.contains(c.optString("coinid").toLowerCase(Locale.ROOT))) open.put(c);
        }
        p.totals = BlockMovePlan.of(open, scripts, nodeKeys(node));
        if (!p.totals.notMovable.isEmpty()) { p.stopReason = SCRIPT_COINS; p.detail = p.totals.notMovableText(); return p; }
        for (int i = 0; i < open.length(); i++) {
            JSONObject c = open.getJSONObject(i);
            long created = Long.parseLong(c.optString("created", "0"));
            if (created <= 0 || tip - created < MIN_DEPTH) { p.stopReason = YOUNG; return p; }
        }
        // 2.2.198 (review #8): the planner gets only the wallet's own coins; a coin that stays behind is not planned
        // (it would come back as "cannot send" and stop the move).
        Set<String> simple = new HashSet<>(p.totals.simpleAddresses);
        Set<String> behind = new HashSet<>();
        for (BlockMovePlan.Coin c : p.totals.stayBehind) behind.add(c.coinId.toLowerCase(Locale.ROOT));
        JSONArray mine = new JSONArray();
        for (int i = 0; i < open.length(); i++)
            if (!behind.contains(open.getJSONObject(i).optString("coinid").toLowerCase(Locale.ROOT))) mine.put(open.getJSONObject(i));
        open = mine;
        org.minima.utils.json.JSONArray raw = (org.minima.utils.json.JSONArray) new org.minima.utils.json.parser.JSONParser().parse(open.toString());
        p.plan = BlockMoveSweepBridge.plan(raw, simple, active);
        List<String> skipped = new java.util.ArrayList<>(p.plan.skipped);
        // 2.2.191 (review #9): every batch is built here, before the confirmation, exactly as the send will build it.
        // A coin the move cannot copy (a text state value, for one) is listed now; found during the send, it stopped
        // the whole sweep with nothing journalled.
        for (BlockMoveSweepBridge.Batch b : p.plan.batches) {
            try { BlockMoveSweep.commands(b, "bm_check", PROBE_DEST); }
            catch (IllegalArgumentException e) { skipped.add(b.label + ": " + e.getMessage()); }
        }
        if (!skipped.isEmpty()) { p.stopReason = SKIPPED; p.detail = String.join("\n\n", skipped); }
        return p;
    }

    /** 2.2.174, the post-check: what the rebuilt node holds at {@code destHex} (unspent coins, totals as the plan
     *  writes them), or "" when it holds nothing there yet. Never throws. */
    static String balanceAt(BlockMoveSweep.Node node, String destHex) {
        try {
            if (destHex == null || !destHex.matches("0x[0-9A-Fa-f]{64}")) return "";
            JSONObject c = node.run("coins relevant:true address:" + destHex), s = node.run("scripts");
            if (!BlockMoveSweep.truthy(c, "status") || !BlockMoveSweep.truthy(s, "status")) return "";
            BlockMovePlan held = BlockMovePlan.of(c.optJSONArray("response"), s.optJSONArray("response"));
            return held.nothingToSweep() ? "" : held.totalsText();
        } catch (RuntimeException e) { return ""; }
    }

    /** The node's own public keys, or null when `keys` cannot be read (then only simple:true rows count as simple). */
    static Set<String> nodeKeys(BlockMoveSweep.Node node) {
        try {
            JSONArray keys = response(node, "keys").optJSONArray("keys");
            if (keys == null) return null;
            Set<String> out = new HashSet<>();
            for (int i = 0; i < keys.length(); i++) out.add(keys.getJSONObject(i).optString("publickey"));
            return out;
        } catch (RuntimeException | org.json.JSONException e) { return null; }
    }

    private static JSONObject response(BlockMoveSweep.Node node, String command) {
        JSONObject r = node.run(command);
        if (!BlockMoveSweep.truthy(r, "status") || r.optJSONObject("response") == null) throw new IllegalStateException(command + " failed");
        return r.optJSONObject("response");
    }
}
