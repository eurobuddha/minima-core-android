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
 * <li>Not movable: a coin at another script this node tracks (stake contract, covenant, multisig, HTLC...). The move
 *     stops on these: the wallet must release them first.
 * <li>2.2.198 (review #8): a coin at an address the node does not track at all (the node lists it as relevant because
 *     its state names one of the wallet's addresses: a buried NFT, a stranger's coin) is not the wallet's. It stays
 *     behind, listed, and does not stop the move. A script of the exact form RETURN SIGNEDBY(own key) counts as
 *     simple even when another app registered it as not simple (minimaWallet's newscript did that).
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
    /** 2.2.198: coins the node lists but does not own (no tracked script at their address). Not moved, never a stop. */
    public final List<Coin> stayBehind = new ArrayList<>();
    /** The addresses this plan treats as the wallet's own simple addresses (normalised, upper case). */
    public final Set<String> simpleAddresses = new HashSet<>();
    /** Sweepable totals per token id (MINIMA first), exact. */
    public final Map<String, BigDecimal> totals = new LinkedHashMap<>();
    /** Token id → display name. */
    public final Map<String, String> names = new LinkedHashMap<>();

    public boolean nothingToSweep() { return sweepable.isEmpty(); }

    /** {@code coins} = `coins relevant:true` response array; {@code scripts} = `scripts` response array. */
    public static BlockMovePlan of(JSONArray coins, JSONArray scripts) { return of(coins, scripts, null); }

    /** {@code nodeKeys}: the node's own public keys (`keys`), or null when not read. */
    public static BlockMovePlan of(JSONArray coins, JSONArray scripts, Set<String> nodeKeys) {
        Set<String> simple = new HashSet<>(), tracked = new HashSet<>();
        Set<String> own = new HashSet<>();
        if (nodeKeys != null) for (String k : nodeKeys) own.add(norm(k));
        for (int i = 0; scripts != null && i < scripts.length(); i++) {
            JSONObject s = scripts.optJSONObject(i);
            if (s == null) continue;
            String address = norm(s.optString("address"));
            tracked.add(address);
            if (truthy(s.opt("simple")) || ownSignedBy(s.optString("script"), own)) simple.add(address);
        }
        BlockMovePlan plan = new BlockMovePlan();
        plan.simpleAddresses.addAll(simple);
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
            } else if (tracked.contains(norm(coin.address))) {
                plan.notMovable.add(coin);
            } else {
                plan.stayBehind.add(coin);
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

    /** True when {@code script} is exactly RETURN SIGNEDBY(k) for one of the node's own keys k. */
    static boolean ownSignedBy(String script, Set<String> ownKeys) {
        if (script == null || ownKeys.isEmpty()) return false;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("RETURN\\s+SIGNEDBY\\s*\\(\\s*(0x[0-9A-Fa-f]{64})\\s*\\)",
                java.util.regex.Pattern.CASE_INSENSITIVE).matcher(script.trim());
        return m.matches() && ownKeys.contains(norm(m.group(1)));
    }

    /** One line per coin that cannot move: amount, token, coin id and address, all in full. */
    public String notMovableText() { return text(notMovable); }

    /** 2.2.198: one line per coin that stays behind (not the wallet's), all in full. */
    public String stayBehindText() { return text(stayBehind); }

    private static String text(List<Coin> list) {
        StringBuilder b = new StringBuilder();
        for (Coin c : list) {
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
