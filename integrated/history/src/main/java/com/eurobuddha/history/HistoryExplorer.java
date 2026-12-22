package com.eurobuddha.history;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URL;
import java.net.URLEncoder;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.net.ssl.HttpsURLConnection;

/** 2.2.234 (PandaMinima): backfill History from the block.minima.global explorer. See
 *  scripts/adapt-pandamonium-review-history-backfill.py. Runs on a background thread. */
public final class HistoryExplorer {
    private HistoryExplorer() {}

    /** Set by the PandaMinima host. Off: no menu item, nothing is ever sent. */
    public static volatile boolean sEnabled;

    static final String HOST = "https://block.minima.global";
    static final String META_ROWS = "explorer_rows";
    private static final int PER_PAGE = 50, MAX_PAGES = 40, MAX_REQUESTS = 1500;
    private static final int CONNECT_MS = 15000, READ_MS = 30000, MAX_BODY = 8 * 1024 * 1024;
    private static final java.util.regex.Pattern HEX_ADDR = java.util.regex.Pattern.compile("^0x[0-9a-fA-F]{2,}$");
    private static final java.util.regex.Pattern TXPOW_ID = java.util.regex.Pattern.compile("^0x[0-9a-fA-F]{64}$");

    public interface Progress { void at(int address, int addresses, int added); }

    public static final class Result {
        public int added, known, skippedTokens, skippedForeign;
        public String error;   // null when every address was read to its end
    }

    /** The wallet's simple addresses in 0x form, from History's ownership set. */
    static List<String> addresses(Ownership own) {
        List<String> out = new java.util.ArrayList<>();
        for (String a : own.owned) if (HEX_ADDR.matcher(a).matches()) out.add(a);
        java.util.Collections.sort(out);
        return out;
    }

    /** Rows this backfill added (their detail view names the source). */
    static Set<String> rows(HistoryDb db) {
        Set<String> out = new HashSet<>();
        try {
            JSONArray a = new JSONArray(db.getMeta(META_ROWS, "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.optString(i).toLowerCase(Locale.ROOT));
        } catch (Exception ignored) {}
        return out;
    }

    public static Result run(List<String> addresses, Ownership own, HistoryDb db, Progress progress) {
        Result r = new Result();
        Set<String> marked = rows(db);
        int requests = 0;
        for (int n = 0; n < addresses.size(); n++) {
            String address = addresses.get(n);
            if (progress != null) progress.at(n + 1, addresses.size(), r.added);
            for (int page = 1; page <= MAX_PAGES; page++) {
                if (++requests > MAX_REQUESTS) { r.error = "request limit reached"; save(db, marked); return r; }
                JSONArray hits;
                try { hits = search(address, page); }
                catch (Exception e) { r.error = String.valueOf(e.getMessage()); save(db, marked); return r; }
                for (int i = 0; i < hits.length(); i++) {
                    JSONObject doc = hits.optJSONObject(i) == null ? null : hits.optJSONObject(i).optJSONObject("document");
                    if (doc == null || !mentions(doc, address)) continue;
                    JSONObject txpow = txpow(doc);
                    if (txpow == null) continue;
                    if (tokenWithoutAmount(txpow)) { r.skippedTokens++; continue; }
                    HistoryEntry e = HistoryEntry.from(txpow, null, own);
                    if (e.txpowid.isEmpty() || !e.involvesWallet(own)) { r.skippedForeign++; continue; }
                    if (db.insert(e)) { r.added++; marked.add(e.txpowid.toLowerCase(Locale.ROOT)); }
                    else r.known++;
                }
                if (hits.length() < PER_PAGE) break;
            }
        }
        save(db, marked);
        return r;
    }

    private static void save(HistoryDb db, Set<String> marked) {
        JSONArray a = new JSONArray();
        for (String id : marked) a.put(id);
        db.setMeta(META_ROWS, a.toString());
    }

    /** The exact address must be one of the transaction's input or output addresses. */
    static boolean mentions(JSONObject doc, String address) {
        for (String field : new String[]{"input_addresses", "output_addresses"}) {
            JSONArray a = doc.optJSONArray(field);
            if (a != null) for (int i = 0; i < a.length(); i++) if (address.equalsIgnoreCase(a.optString(i))) return true;
        }
        return false;
    }

    /** The explorer document as the node's txpow shape (txpowid, header.block/timemilli, body.txn), or null. */
    static JSONObject txpow(JSONObject doc) {
        try {
            String id = doc.optString("txpow_id", "");
            if (!TXPOW_ID.matcher(id).matches()) return null;
            JSONObject body = doc.optJSONObject("body");
            JSONObject txn = body == null ? null : body.optJSONObject("txn");
            if (txn == null) return null;
            JSONObject header = doc.optJSONObject("header");
            long block = Long.parseLong(header != null ? header.optString("block", doc.optString("block", "")) : doc.optString("block", ""));
            long time = header != null && header.has("timemilli") ? Long.parseLong(header.optString("timemilli")) : doc.optLong("datetime", 0);
            JSONObject h = new JSONObject().put("block", block).put("timemilli", time);
            return new JSONObject().put("txpowid", id).put("header", h).put("body", new JSONObject().put("txn", txn));
        } catch (Exception malformed) { return null; }
    }

    /** A token coin's value is its tokenamount; without one the amount would be coloured dust. */
    static boolean tokenWithoutAmount(JSONObject txpow) {
        JSONObject txn = txpow.optJSONObject("body").optJSONObject("txn");
        for (String side : new String[]{"inputs", "outputs"}) {
            JSONArray coins = txn.optJSONArray(side);
            if (coins != null) for (int i = 0; i < coins.length(); i++) {
                JSONObject c = coins.optJSONObject(i);
                if (c == null) return true;
                if (!Util.isMinima(c.optString("tokenid", "0x00")) && !c.has("tokenamount")) return true;
            }
        }
        return false;
    }

    private static JSONArray search(String address, int page) throws Exception {
        JSONObject params = new JSONObject().put("query", address).put("filter", "all").put("page", page).put("perPage", PER_PAGE);
        String input = new JSONObject().put("0", new JSONObject().put("json", params)).toString();
        URL u = new URL(HOST + "/api/trpc/search.get?batch=1&input=" + URLEncoder.encode(input, "UTF-8"));
        if (!"https".equalsIgnoreCase(u.getProtocol())) throw new IllegalStateException("not https");
        HttpsURLConnection c = (HttpsURLConnection) u.openConnection();
        try {
            c.setConnectTimeout(CONNECT_MS);
            c.setReadTimeout(READ_MS);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("Referer", HOST + "/");
            int code = c.getResponseCode();
            if (code != 200) throw new IllegalStateException("block.minima.global answered HTTP " + code);
            String text;
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int total = 0, k;
                while ((k = in.read(buf)) > 0) {
                    total += k;
                    if (total > MAX_BODY) throw new IllegalStateException("reply too large");
                    out.write(buf, 0, k);
                }
                text = out.toString("UTF-8");
            }
            Object root = new org.json.JSONTokener(text).nextValue();
            JSONObject first = root instanceof JSONArray ? ((JSONArray) root).getJSONObject(0) : (JSONObject) root;
            JSONArray hits = first.getJSONObject("result").getJSONObject("data").getJSONObject("json").optJSONArray("hits");
            return hits == null ? new JSONArray() : hits;
        } finally { c.disconnect(); }
    }
}
