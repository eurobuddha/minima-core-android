"""2.2.234 (owner 22 Dec 2026: "All my history is also gone from the resync ... I should also have the ability to sync
from the chain, from block. I know it's external, but that should be an option as well, so we can backfill history").

A resync starts the node from today's chain state, so its `history` - all the History tab can read - holds nothing older.
In PandaMinima (HistoryExplorer.sEnabled, set by the host) the History menu gains "Backfill from block.minima.global":
after a confirm that says exactly what is sent where, every simple address of this wallet is looked up on the
block.minima.global explorer (its tRPC search.get, the same call the fleet's explorer_addr_backfill.py uses) and each
transaction found is stored through the History's own HistoryEntry.from + reconcile, so direction and amounts are
computed from its coins against this wallet's own addresses exactly as for node rows.

Rules: https only, no redirects, hard timeouts, a capped body, a cap on requests; a hit counts only if the address is
really one of its input/output addresses (not a fuzzy search match) and its txpow id is 0x + 64 hex; a transaction with
a token coin that lacks tokenamount is SKIPPED (amount is coloured dust, never a token value); rows that touch none of
this wallet's addresses are skipped; an existing row is never overwritten (node rows win). Every row it adds is
remembered and its detail view says it came from block.minima.global, not from this node. Pandamonium and BlackBear
unchanged. Runs last in adapt-pandamonium-direct.py.
"""
from pathlib import Path

EXPLORER = r'''package com.eurobuddha.history;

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
'''

SCREEN = (
    ('''        m.getMenu().add(0, 4, 3, Language.msg(l10n_history_hide_foreign)).setCheckable(true).setChecked(hideForeign);
''', '''        m.getMenu().add(0, 4, 3, Language.msg(l10n_history_hide_foreign)).setCheckable(true).setChecked(hideForeign);
        if (HistoryExplorer.sEnabled) m.getMenu().add(0, 5, 4, Language.msg(l10n_history_backfill));   // 2.2.234
'''),
    ('''                case 4:
                    hideForeign = !hideForeign;''', '''                case 5: confirmBackfill(); return true;
                case 4:
                    hideForeign = !hideForeign;'''),
    ('''    /** Write the whole local DB to a user-chosen JSON file (Downloads, Drive, …). */
''', '''    // ---- 2.2.234 (PandaMinima): backfill from the block.minima.global explorer ----
    private boolean backfilling;

    private void confirmBackfill() {
        if (backfilling) return;
        final Ownership snapshot = own;
        if (!snapshot.isLoaded()) { Language.setText(status, Language.msg(l10n_history_backfill_not_ready)); return; }
        final List<String> addresses = HistoryExplorer.addresses(snapshot);
        if (addresses.isEmpty()) { Language.setText(status, Language.msg(l10n_history_backfill_not_ready)); return; }
        new LanguageDialog(this)
                .setTitle(Language.msg(l10n_history_backfill))
                .setMessage(Language.msg(l10n_history_backfill_body, addresses.size()))
                .setPositiveButton(Language.msg(l10n_history_backfill_go), (d, w) -> backfill(addresses, snapshot))
                .setNegativeButton(Language.msg(l10n_common_cancel), null)
                .show();
    }

    private void backfill(List<String> addresses, Ownership snapshot) {
        backfilling = true;
        backfillNote(Language.msg(l10n_history_backfill_progress, 0, addresses.size(), 0));
        io.execute(() -> {
            HistoryExplorer.Result r = HistoryExplorer.run(addresses, snapshot, db, (at, of, added) ->
                    ui.post(() -> { if (!closed) backfillNote(Language.msg(l10n_history_backfill_progress, at, of, added)); }));
            ui.post(() -> {
                backfilling = false;
                if (closed) return;
                explorerRows = null;
                CharSequence done = Language.msg(l10n_history_backfill_done, r.added, r.known, r.skippedTokens + r.skippedForeign);
                backfillNote(r.error == null ? done : Language.join(done, "\\n", Language.msg(l10n_history_backfill_failed, r.error)));
                reloadList();
            });
        });
    }

    /** The backfill's progress / result: a line under the status line that a list reload keeps. */
    private CharSequence backfillNote;
    private void backfillNote(CharSequence note) { backfillNote = note; updateStatus(); }

    private java.util.Set<String> explorerRows;

    /** Rows the backfill added say where they came from. */
    private void explorerSource(LinearLayout box, String txpowid) {
        if (!HistoryExplorer.sEnabled || txpowid == null) return;
        if (explorerRows == null) explorerRows = HistoryExplorer.rows(db);
        if (!explorerRows.contains(txpowid.toLowerCase(java.util.Locale.ROOT))) return;
        TextView note = new TextView(this);
        Language.setText(note, Language.msg(l10n_history_backfill_source));
        note.setTextColor(HistoryDesign.ACCENT);
        note.setTextSize(12f);
        note.setPadding(0, dp(6), 0, dp(2));
        box.addView(note);
    }

    /** Write the whole local DB to a user-chosen JSON file (Downloads, Drive, …). */
'''),
    ('''        if (!last.isEmpty()) { try { s = Language.join(s, " · ", relative(Long.parseLong(last))); } catch (Exception ignored) {} }
        Language.setText(status, s);
''', '''        if (!last.isEmpty()) { try { s = Language.join(s, " · ", relative(Long.parseLong(last))); } catch (Exception ignored) {} }
        if (backfillNote != null) s = Language.join(s, "\\n", backfillNote);   // 2.2.234
        Language.setText(status, s);
'''),
    ('''        kv(box, "Created at height (not confirmation)", String.valueOf(e.block));
        showChainStatus(box,e.txpowid);
''', '''        kv(box, "Created at height (not confirmation)", String.valueOf(e.block));
        showChainStatus(box,e.txpowid);
        explorerSource(box, e.txpowid);   // 2.2.234
'''),
)


def adapt(root):
    base = root / 'history/src/main/java/com/eurobuddha/history'
    (base / 'HistoryExplorer.java').write_text(EXPLORER)
    p = base / 'HistoryScreen.java'
    s = p.read_text()
    for old, new in SCREEN:
        assert s.count(old) == 1, ('History source drift', old[:60], s.count(old))
        s = s.replace(old, new)
    p.write_text(s)


if __name__ == '__main__':
    import sys
    adapt(Path(sys.argv[1]))
