package com.eurobuddha.minimacore.main.blockmove;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 2.2.170 (PandaMinima, Move to block-based keys, step 2): what the move would sweep, read from the node's own
 * replies. Pure (JSON in, plan out) so it is unit-tested.
 * <ul><li>Sweepable: an unspent coin at one of the node's own SIMPLE addresses (`scripts`, simple:true) - the node can
 *     sign it with its own classic keys.
 * <li>Not movable: any other relevant coin (stake contract, covenant, multisig, HTLC...). The move stops on these.
 * <li>Amounts: a token coin's value is `tokenamount` (its `amount` is coloured dust); MINIMA (0x00) is `amount`.
 *     Kept as exact decimals, never rounded.</ul>
 */
public final class BlockMovePlan {
    public static final String MINIMA = "0x00";
    /** The tip block must be this recent for the node to count as synced (blocks are ~50 s). */
    public static final long SYNC_WINDOW_MS = 20 * 60 * 1000L;

    /** One coin, every identifier in full. */
    public static final class Coin {
        public final String coinId, address, mx, tokenId, tokenName;
        public final BigDecimal value;
        Coin(String coinId, String address, String mx, String tokenId, String tokenName, BigDecimal value) {
            this.coinId = coinId; this.address = address; this.mx = mx; this.tokenId = tokenId;
            this.tokenName = tokenName; this.value = value;
        }
    }

    public final List<Coin> sweepable = new ArrayList<>();
    public final List<Coin> notMovable = new ArrayList<>();
    /** Sweepable totals per token id (MINIMA first), exact. */
    public final Map<String, BigDecimal> totals = new LinkedHashMap<>();
    /** Token id → display name. */
    public final Map<String, String> names = new LinkedHashMap<>();

    public boolean nothingToSweep() { return sweepable.isEmpty(); }

    /** {@code coins} = `coins relevant:true` response array; {@code scripts} = `scripts` response array. */
    public static BlockMovePlan of(JSONArray coins, JSONArray scripts) {
        Set<String> simple = new HashSet<>();
        for (int i = 0; scripts != null && i < scripts.length(); i++) {
            JSONObject s = scripts.optJSONObject(i);
            if (s != null && truthy(s.opt("simple"))) simple.add(norm(s.optString("address")));
        }
        BlockMovePlan plan = new BlockMovePlan();
        plan.totals.put(MINIMA, BigDecimal.ZERO);
        plan.names.put(MINIMA, "Minima");
        for (int i = 0; coins != null && i < coins.length(); i++) {
            JSONObject c = coins.optJSONObject(i);
            if (c == null || truthy(c.opt("spent"))) continue;
            String tokenId = c.optString("tokenid", MINIMA);
            boolean minima = MINIMA.equalsIgnoreCase(tokenId);
            String raw = minima ? c.optString("amount", "") : c.optString("tokenamount", "");
            BigDecimal value;
            try { value = new BigDecimal(raw); } catch (Exception e) { throw new IllegalStateException("Bad coin amount"); }
            String name = minima ? "Minima" : tokenName(c.opt("token"), tokenId);
            Coin coin = new Coin(c.optString("coinid"), c.optString("address"), c.optString("miniaddress"), tokenId, name, value);
            if (simple.contains(norm(coin.address))) {
                plan.sweepable.add(coin);
                plan.totals.merge(minima ? MINIMA : tokenId, value, BigDecimal::add);
                plan.names.putIfAbsent(tokenId, name);
            } else {
                plan.notMovable.add(coin);
            }
        }
        if (plan.totals.get(MINIMA).signum() == 0 && plan.totals.size() > 1) { plan.totals.remove(MINIMA); }
        return plan;
    }

    /** The node is at the chain tip: its tip block's time is within {@link #SYNC_WINDOW_MS} of now. */
    public static boolean synced(long tipMillis, long nowMillis) {
        return tipMillis > 0 && nowMillis - tipMillis < SYNC_WINDOW_MS && tipMillis - nowMillis < SYNC_WINDOW_MS;
    }

    /** "1,234.5 Minima\n10 MxUSD (0x…full id)" style lines, exact amounts, token ids in full. */
    public String totalsText() {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, BigDecimal> e : totals.entrySet()) {
            if (b.length() > 0) b.append('\n');
            b.append(e.getValue().stripTrailingZeros().toPlainString()).append(' ').append(names.get(e.getKey()));
            if (!MINIMA.equalsIgnoreCase(e.getKey())) b.append(" (").append(e.getKey()).append(')');
        }
        return b.toString();
    }

    /** One line per coin that cannot move: amount, token, coin id and address, all in full. */
    public String notMovableText() {
        StringBuilder b = new StringBuilder();
        for (Coin c : notMovable) {
            if (b.length() > 0) b.append("\n\n");
            b.append(c.value.stripTrailingZeros().toPlainString()).append(' ').append(c.tokenName)
                    .append("\ncoin ").append(c.coinId).append("\nat ").append(c.mx.isEmpty() ? c.address : c.mx);
        }
        return b.toString();
    }

    private static String tokenName(Object token, String id) {
        if (token instanceof JSONObject) {
            Object n = ((JSONObject) token).opt("name");
            if (n instanceof JSONObject) n = ((JSONObject) n).opt("name");
            if (n instanceof String && !((String) n).trim().isEmpty()) return ((String) n).trim();
        }
        return id;
    }

    private static String norm(String hex) { return hex == null ? "" : hex.trim().toUpperCase(Locale.ROOT).replace("0X", "0x"); }

    static boolean truthy(Object o) {
        return Boolean.TRUE.equals(o) || "true".equalsIgnoreCase(String.valueOf(o)) || "1".equals(String.valueOf(o));
    }
}
