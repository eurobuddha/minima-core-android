package com.eurobuddha.minimacore.main.blockmove;

import com.eurobuddha.wallet.BlockMoveSweepBridge;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * 2.2.171 (PandaMinima, Move to block-based keys, step 3): sends the planned batches to the block-mode destination,
 * NODE-signed, and follows them to the chain. Android-free (a {@link Node} and a {@link Store}) so it is unit-tested.
 *
 * <p>Per batch (minima skill rules 9-12, 26, 28):
 * <ol><li>every value that goes into a command is checked against an exact full-string pattern first (no escaping);
 * <li>the batch and its coin ids are written to the journal ({@link #RESERVED}) BEFORE anything is built or signed;
 * <li>txncreate → txninput… → txnoutput (+ txnstate for a whole coin) → txnsign publickey:auto → txnbasics;
 * <li>gate: txncheck (basic, mmrproofs, amounts, scripts, all signatures, valid transaction, burn 0) and txnlist (the
 *     inputs are exactly the planned coins; every output is at the destination, right token and amount);
 * <li>{@link #POSTING} with the signed transaction id is saved, then txnpost;
 * <li>a strict receipt (same transaction id, 64-hex txpow id) → {@link #POSTED}; a definite refusal (status false) →
 *     {@link #REFUSED}, nothing was sent; no answer or a malformed one stays POSTING (UNKNOWN), never retried here.</ol>
 * txndelete runs on every build-stage error and after a receipt. Inclusion = the wallet's strict check (depth &ge; 3).
 */
public final class BlockMoveSweep {
    private BlockMoveSweep() {}

    /** The full node reply ({status, response, error}); null when the node gave none. */
    public interface Node { JSONObject run(String command); }

    /** The journal. {@link #save} must be durable (commit) or throw. */
    public interface Store { JSONArray jobs(); void save(JSONArray jobs); }

    public static final String RESERVED = "reserved", POSTING = "posting", POSTED = "posted", CONFIRMED = "confirmed",
            REFUSED = "refused", RELEASED = "released";

    /** A transaction still unproven for this long, with every input still unspent, may be released by the user. */
    public static final long RELEASE_AFTER_MS = 15 * 60 * 1000L;

    static final Pattern HEX64 = Pattern.compile("0x[0-9A-Fa-f]{64}");
    static final Pattern TOKEN = Pattern.compile("0x00|0x[0-9A-Fa-f]{64}");
    static final Pattern AMOUNT = Pattern.compile("[0-9]{1,30}(\\.[0-9]{1,60})?");
    static final Pattern STATE_VALUE = Pattern.compile("0x[0-9A-Fa-f]{1,4096}|-?[0-9]{1,30}(\\.[0-9]{1,60})?");
    static final Pattern TXN_ID = Pattern.compile("[A-Za-z0-9_]{1,40}");

    public static final class Result {
        public final String status, txpow, problem;
        Result(String status, String txpow, String problem) { this.status = status; this.txpow = txpow; this.problem = problem; }
    }

    // ---- building ------------------------------------------------------------------------------------------

    /** A coin's value: tokenamount for a token (its amount is coloured dust), amount for MINIMA. */
    static BigDecimal value(JSONObject coin) {
        boolean minima = "0x00".equalsIgnoreCase(coin.optString("tokenid", "0x00"));
        String raw = minima ? coin.optString("amount", "") : coin.optString("tokenamount", "");
        if (!AMOUNT.matcher(raw).matches()) throw new IllegalArgumentException("Bad amount on coin " + coin.optString("coinid"));
        return new BigDecimal(raw);
    }

    static String plain(BigDecimal v) {
        String s = v.stripTrailingZeros().toPlainString();
        if (!AMOUNT.matcher(s).matches()) throw new IllegalArgumentException("Bad amount " + s);
        return s;
    }

    /** The exact command list for one batch. Throws (nothing built) when any value fails its pattern. */
    public static List<String> commands(BlockMoveSweepBridge.Batch b, String txnId, String dest) {
        if (!TXN_ID.matcher(txnId).matches()) throw new IllegalArgumentException("Bad transaction name");
        if (!HEX64.matcher(dest).matches()) throw new IllegalArgumentException("Bad destination");
        if (!TOKEN.matcher(b.tokenId).matches()) throw new IllegalArgumentException("Bad token id " + b.tokenId);
        if (b.coins.isEmpty()) throw new IllegalArgumentException("Empty batch");
        List<String> out = new ArrayList<>();
        out.add("txncreate id:" + txnId);
        BigDecimal total = BigDecimal.ZERO;
        Set<String> seen = new HashSet<>();
        for (JSONObject c : b.coins) {
            String id = c.optString("coinid");
            if (!HEX64.matcher(id).matches() || !seen.add(id.toLowerCase(Locale.ROOT))) throw new IllegalArgumentException("Bad coin id " + id);
            if (!b.tokenId.equalsIgnoreCase(c.optString("tokenid", "0x00"))) throw new IllegalArgumentException("Mixed tokens in a batch");
            out.add("txninput id:" + txnId + " coinid:" + id);
            total = total.add(value(c));
        }
        if (total.signum() <= 0) throw new IllegalArgumentException("Nothing to send");
        if (b.whole) {
            if (b.coins.size() != 1) throw new IllegalArgumentException("A whole transfer is one coin");
            JSONObject c = b.coins.get(0);
            out.add("txnoutput id:" + txnId + " amount:" + plain(total) + " address:" + dest + " tokenid:" + b.tokenId + " storestate:true");
            JSONArray state = c.optJSONArray("state");
            for (int i = 0; state != null && i < state.length(); i++) {
                JSONObject s = state.optJSONObject(i);
                if (s == null) throw new IllegalArgumentException("Bad state on coin " + c.optString("coinid"));
                String port = String.valueOf(s.opt("port")), data = s.optString("data");
                if (!port.matches("[0-9]{1,3}") || Integer.parseInt(port) > 255 || !STATE_VALUE.matcher(data).matches())
                    throw new IllegalArgumentException("State the move cannot copy exactly on coin " + c.optString("coinid"));
                out.add("txnstate id:" + txnId + " port:" + port + " value:" + data);
            }
        } else {
            out.add("txnoutput id:" + txnId + " amount:" + plain(total) + " address:" + dest + " tokenid:" + b.tokenId + " storestate:false");
        }
        out.add("txnsign id:" + txnId + " publickey:auto");
        out.add("txnbasics id:" + txnId);
        return out;
    }

    // ---- gate ------------------------------------------------------------------------------------------------

    /** Null when the signed transaction is exactly the plan; otherwise why it must not be posted. */
    public static String problem(JSONObject check, JSONObject list, BlockMoveSweepBridge.Batch b, String dest) {
        if (!truthy(check, "status")) return "the node could not check the transaction";
        JSONObject r = check.optJSONObject("response"), valid = r == null ? null : r.optJSONObject("valid");
        if (!truthy(valid, "basic")) return "basic checks failed";
        if (!truthy(valid, "mmrproofs")) return "an input coin is already spent or its proof is invalid";
        if (!truthy(r, "validamounts")) return "the amounts do not balance";
        if (!truthy(valid, "scripts")) return "a script refuses the transaction";
        if (!truthy(r, "allsignaturesvalid")) return "the signatures are not all valid";
        if (!truthy(r, "validtransaction")) return "the node did not validate the transaction";
        Object burn = r.opt("burn");
        if (burn != null && !"0".equals(String.valueOf(burn))) {
            try { if (new BigDecimal(String.valueOf(burn)).signum() != 0) return "the transaction would burn " + burn; }
            catch (NumberFormatException e) { return "unreadable burn " + burn; }
        }
        JSONObject txn = transaction(list);
        if (txn == null) return "the node did not list the transaction";
        JSONArray ins = txn.optJSONArray("inputs"), outs = txn.optJSONArray("outputs");
        if (ins == null || outs == null || ins.length() != b.coins.size() || outs.length() != 1) return "inputs or outputs are not the plan";
        Set<String> want = new HashSet<>(), got = new HashSet<>();
        for (JSONObject c : b.coins) want.add(c.optString("coinid").toLowerCase(Locale.ROOT));
        for (int i = 0; i < ins.length(); i++) got.add(ins.optJSONObject(i) == null ? "" : ins.optJSONObject(i).optString("coinid").toLowerCase(Locale.ROOT));
        if (!want.equals(got)) return "the inputs are not the planned coins";
        JSONObject o = outs.optJSONObject(0);
        if (o == null || !dest.equalsIgnoreCase(o.optString("address"))) return "the output is not at the destination";
        if (!b.tokenId.equalsIgnoreCase(o.optString("tokenid"))) return "the output carries the wrong token";
        BigDecimal total = BigDecimal.ZERO;
        for (JSONObject c : b.coins) total = total.add(value(c));
        String outAmount = "0x00".equalsIgnoreCase(b.tokenId) ? o.optString("amount") : o.optString("tokenamount");
        try { if (new BigDecimal(outAmount).compareTo(total) != 0) return "the output amount " + outAmount + " is not " + plain(total); }
        catch (NumberFormatException e) { return "unreadable output amount " + outAmount; }
        return null;
    }

    /** The transaction object of a txnlist reply (single row or a one-element list). */
    static JSONObject transaction(JSONObject list) {
        if (list == null || !truthy(list, "status")) return null;
        Object resp = list.opt("response");
        if (resp instanceof JSONArray) resp = ((JSONArray) resp).length() == 1 ? ((JSONArray) resp).optJSONObject(0) : null;
        if (!(resp instanceof JSONObject)) return null;
        JSONObject row = (JSONObject) resp;
        return row.optJSONObject("transaction");
    }

    // ---- sending -----------------------------------------------------------------------------------------------

    /** Build, check, sign and post one batch. Never throws past the reservation: the journal says what happened. */
    public static Result send(Node node, Store store, BlockMoveSweepBridge.Batch b, String txnId, String dest, long now) {
        List<String> cmds;
        try { cmds = commands(b, txnId, dest); }
        catch (IllegalArgumentException e) { return new Result(REFUSED, null, e.getMessage()); }

        // 1. Journal first: these coins belong to this batch before anything is signed.
        JSONArray jobs = store.jobs();
        Set<String> busy = activeCoins(jobs);
        JSONObject job = new JSONObject();
        try {
            JSONArray ids = new JSONArray();
            for (JSONObject c : b.coins) {
                String id = c.optString("coinid");
                if (busy.contains(id.toLowerCase(Locale.ROOT))) return new Result(REFUSED, null, "coin " + id + " is already in an earlier sweep transaction");
                ids.put(id);
            }
            BigDecimal total = BigDecimal.ZERO;
            for (JSONObject c : b.coins) total = total.add(value(c));
            job.put("id", txnId).put("label", b.label).put("token", b.tokenId).put("coins", ids).put("status", RESERVED)
                    .put("dest", dest).put("amount", plain(total))
                    .put("tx", "").put("txpow", "").put("at", now);
            jobs.put(job);
        } catch (JSONException e) { return new Result(REFUSED, null, "journal"); }
        store.save(jobs);

        // 2. Build + sign.
        for (String c : cmds) {
            JSONObject r = node.run(c);
            if (!truthy(r, "status")) return refuse(node, store, txnId, c.split(" ")[0] + ": " + error(r));
        }
        JSONObject check = node.run("txncheck id:" + txnId), list = node.run("txnlist id:" + txnId);
        String why = problem(check, list, b, dest);
        if (why != null) return refuse(node, store, txnId, why);
        JSONObject txn = transaction(list);
        String tx = txn.optString("transactionid");
        if (!BlockMoveSweepBridge.validId(tx)) return refuse(node, store, txnId, "no transaction id");

        // 3. POSTING marker, then post. From here an unclear answer is UNKNOWN, never "not sent".
        update(store, txnId, POSTING, "tx", tx);
        JSONObject post;
        try { post = node.run("txnpost id:" + txnId); }
        catch (RuntimeException e) { return new Result(POSTING, null, "no answer from txnpost"); }
        if (post == null) return new Result(POSTING, null, "no answer from txnpost");
        // 2.2.188 (review #5): only the node's own reply is a refusal. Every node reply names its command (minima.jar
        // Command.getJSONReply); an interrupted or failed call (screen closed, node stopping) is {status:false, error}
        // without it, and the post may still run on the node's command thread: that is UNKNOWN, not "not sent".
        if (Boolean.FALSE.equals(post.opt("status")) && !post.has("response")) {
            if (!post.has("command")) return new Result(POSTING, null, "txnpost: " + error(post));
            return refuse(node, store, txnId, "txnpost: " + error(post));
        }
        String txpow;
        try { txpow = BlockMoveSweepBridge.receiptId(tx, post); }
        catch (RuntimeException e) { return new Result(POSTING, null, "txnpost reply does not match the signed transaction"); }
        update(store, txnId, POSTED, "txpow", txpow, "postedAt", now, "out", outputCoins(post));
        node.run("txndelete id:" + txnId);
        return new Result(POSTED, txpow, null);
    }

    private static Result refuse(Node node, Store store, String txnId, String why) {
        try { node.run("txndelete id:" + txnId); } catch (RuntimeException ignored) { }
        update(store, txnId, REFUSED, "why", why);
        return new Result(REFUSED, null, why);
    }

    // ---- following ------------------------------------------------------------------------------------------

    /** One pass: POSTED → CONFIRMED on strict inclusion; POSTING (no receipt) → POSTED if the node's relevant txpows
     *  hold the signed transaction. Read-only on the node. Returns true when something changed. */
    public static boolean follow(Node node, Store store) {
        boolean changed = false;
        JSONArray jobs = store.jobs();
        for (int i = 0; i < jobs.length(); i++) {
            JSONObject j = jobs.optJSONObject(i);
            if (j == null) continue;
            String status = j.optString("status");
            if (POSTED.equals(status) || (RELEASED.equals(status) && BlockMoveSweepBridge.validId(j.optString("txpow")))) {
                JSONObject r = node.run("txpow onchain:" + j.optString("txpow"));
                if (BlockMoveSweepBridge.included(r)) {
                    update(store, j.optString("id"), CONFIRMED, "block", r.optJSONObject("response").optString("block"), "evidence", "txpow");
                    changed = true;
                } else {
                    // Emulator, 20 Dec 2026: mining changes the TxPoW id, so the id txnpost returned is never found
                    // on chain (minima skill rule 26). Then the evidence is the exact expected output coin.
                    if (j.optJSONArray("out") == null || j.optJSONArray("out").length() == 0) {
                        JSONObject mined = minedReceipt(node, j.optString("tx"));
                        if (mined != null) { update(store, j.optString("id"), status, "out", outputCoins(mined)); j = find(store.jobs(), j.optString("id")); }
                    }
                    String block = outputDepthBlock(node, j);
                    if (block != null) { update(store, j.optString("id"), CONFIRMED, "block", block, "evidence", "output"); changed = true; }
                }
            } else if (POSTING.equals(status) && BlockMoveSweepBridge.validId(j.optString("tx"))) {
                JSONObject receipt = minedReceipt(node, j.optString("tx"));
                if (receipt != null) {
                    update(store, j.optString("id"), POSTED, "txpow", BlockMoveSweepBridge.receiptId(j.optString("tx"), receipt),
                            "postedAt", j.optLong("at"), "out", outputCoins(receipt));
                    changed = true;
                }
            }
        }
        // A waiting batch whose coins a CONFIRMED batch spent can never mine: it was superseded (a release + resend
        // where the first transaction mined after all). Same destination either way.
        jobs = store.jobs();
        Set<String> spent = new HashSet<>();
        for (int i = 0; i < jobs.length(); i++) {
            JSONObject j = jobs.optJSONObject(i);
            if (j == null || !CONFIRMED.equals(j.optString("status"))) continue;
            JSONArray c = j.optJSONArray("coins");
            for (int k = 0; c != null && k < c.length(); k++) spent.add(c.optString(k).toLowerCase(Locale.ROOT));
        }
        for (int i = 0; i < jobs.length(); i++) {
            JSONObject j = jobs.optJSONObject(i);
            if (j == null || !(POSTED.equals(j.optString("status")) || POSTING.equals(j.optString("status")))) continue;
            JSONArray c = j.optJSONArray("coins");
            boolean overlap = false;
            for (int k = 0; c != null && k < c.length(); k++) overlap |= spent.contains(c.optString(k).toLowerCase(Locale.ROOT));
            if (overlap) { update(store, j.optString("id"), RELEASED, "why", "superseded"); changed = true; }
        }
        return changed;
    }

    // ---- 2.2.199 (review #3): evidence that does not expire ------------------------------------------------------
    /** The output coin and `txpow onchain:` are only seen for about a day of blocks; a batch looked at later can never
     *  be proven that way. What stays true is the node's own view of its coins: a POSTED batch, older than
     *  {@link #RELEASE_AFTER_MS}, none of whose input coins is still unspent at the node, has left the old addresses.
     *  That is not proof of WHERE they went (minima skill rule 26), so it is never automatic: the user accepts it, and
     *  the rebuild's post-check reads the destination on the new node, which owns it for good. */
    public static boolean inputsGone(Node node, JSONObject job, long now) {
        if (job == null || !POSTED.equals(job.optString("status")) || now - job.optLong("at") < RELEASE_AFTER_MS) return false;
        JSONArray coins = job.optJSONArray("coins");
        if (coins == null || coins.length() == 0) return false;
        for (int i = 0; i < coins.length(); i++) {
            String id = coins.optString(i);
            if (!HEX64.matcher(id).matches()) return false;
            JSONObject r = node.run("coins relevant:true coinid:" + id);
            JSONArray a = r == null ? null : r.optJSONArray("response");
            if (!truthy(r, "status") || a == null || a.length() != 0) return false;   // still there, or no clear answer
        }
        return true;
    }

    /** The user accepted {@link #inputsGone}: CONFIRMED with that evidence named. */
    public static void acceptInputsGone(Store store, String txnId) {
        JSONObject j = find(store.jobs(), txnId);
        if (j == null || !POSTED.equals(j.optString("status"))) throw new IllegalStateException("not a posted batch");
        update(store, txnId, CONFIRMED, "block", "", "evidence", "inputs spent (accepted; checked after the rebuild)");
    }

    /** A POSTING/POSTED batch may be released (its coins swept again) only when the user asks, after
     *  {@link #RELEASE_AFTER_MS}, with every input still unspent at the node. Whichever transaction then mines, the
     *  coins go to the same destination: no loss, and the node never reuses a key (it is the only signer). */
    public static String release(Node node, Store store, String txnId, long now) {
        JSONObject j = find(store.jobs(), txnId);
        if (j == null) return "unknown transaction";
        String status = j.optString("status");
        if (!POSTING.equals(status) && !POSTED.equals(status)) return "not waiting";
        if (now - j.optLong("at") < RELEASE_AFTER_MS) return "too early";
        JSONObject tip = node.run("block");
        if (!truthy(tip, "status") || tip.optJSONObject("response") == null) return "the node is not ready";
        JSONArray coins = j.optJSONArray("coins");
        for (int i = 0; coins != null && i < coins.length(); i++) {
            String id = coins.optString(i);
            if (!HEX64.matcher(id).matches()) return "bad coin id";
            JSONObject r = node.run("coins coinid:" + id);
            JSONArray a = r == null ? null : r.optJSONArray("response");
            if (!truthy(r, "status") || a == null || a.length() != 1) return "coin " + id + " is no longer unspent";
        }
        update(store, txnId, RELEASED, "releasedAt", now);
        return null;
    }

    /** The node's own relevant TxPoW carrying this signed transaction id (as a receipt), or null. Read-only. */
    static JSONObject minedReceipt(Node node, String tx) {
        if (!BlockMoveSweepBridge.validId(tx)) return null;
        JSONObject r = node.run("txpow relevant:true max:20");
        JSONArray list = r == null ? null : r.optJSONArray("response");
        for (int k = 0; list != null && k < list.length(); k++) {
            try {
                JSONObject receipt = new JSONObject().put("status", true).put("response", list.getJSONObject(k));
                BlockMoveSweepBridge.receiptId(tx, receipt);
                return receipt;
            } catch (Exception otherTransaction) { /* not this one */ }
        }
        return null;
    }

    /** The output coin ids a txnpost reply (or a relevant txpow) carries: the node computes the real ids before mining. */
    static JSONArray outputCoins(JSONObject reply) {
        JSONArray out = new JSONArray();
        JSONObject r = reply == null ? null : reply.optJSONObject("response");
        if (r != null && r.optJSONObject("txpow") != null) r = r.optJSONObject("txpow");
        JSONObject body = r == null ? null : r.optJSONObject("body"), txn = body == null ? null : body.optJSONObject("txn");
        JSONArray outs = txn == null ? null : txn.optJSONArray("outputs");
        for (int i = 0; outs != null && i < outs.length(); i++) {
            String id = outs.optJSONObject(i) == null ? "" : outs.optJSONObject(i).optString("coinid");
            if (BlockMoveSweepBridge.validId(id)) out.put(id);
        }
        return out;
    }

    /**
     * Inclusion from the exact expected output: the batch's single output coin exists unspent at the journalled
     * destination with the journalled token and amount, created in a block at least 3 below the tip. Returns that block,
     * or null when the evidence is not complete. (A conflicting transaction with the same first input would give the
     * same coin id but, being ours, could only pay the same destination; address, token and amount are still checked.)
     */
    static String outputDepthBlock(Node node, JSONObject job) {
        JSONArray out = job.optJSONArray("out");
        String dest = job.optString("dest"), token = job.optString("token"), amount = job.optString("amount");
        if (out == null || out.length() != 1 || !HEX64.matcher(out.optString(0)).matches() || !HEX64.matcher(dest).matches()
                || !TOKEN.matcher(token).matches() || !AMOUNT.matcher(amount).matches()) return null;
        JSONObject tipReply = node.run("block");
        JSONObject tip = tipReply == null ? null : tipReply.optJSONObject("response");
        if (!truthy(tipReply, "status") || tip == null || !tip.optString("block").matches("[0-9]{1,18}")) return null;
        JSONObject r = node.run("coins coinid:" + out.optString(0));
        JSONArray list = r == null ? null : r.optJSONArray("response");
        if (!truthy(r, "status") || list == null || list.length() != 1) return null;
        JSONObject c = list.optJSONObject(0);
        if (c == null || truthy(c, "spent") || !out.optString(0).equalsIgnoreCase(c.optString("coinid"))
                || !dest.equalsIgnoreCase(c.optString("address")) || !token.equalsIgnoreCase(c.optString("tokenid", "0x00"))) return null;
        String has = "0x00".equalsIgnoreCase(token) ? c.optString("amount") : c.optString("tokenamount");
        try { if (new BigDecimal(has).compareTo(new BigDecimal(amount)) != 0) return null; } catch (NumberFormatException e) { return null; }
        String created = c.optString("created");
        if (!created.matches("[0-9]{1,18}") || Long.parseLong(created) <= 0) return null;
        return Long.parseLong(tip.optString("block")) - Long.parseLong(created) >= 3 ? created : null;
    }

    // ---- journal helpers ------------------------------------------------------------------------------------

    /** Coin ids held by a batch that is not REFUSED or RELEASED. */
    public static Set<String> activeCoins(JSONArray jobs) {
        Set<String> out = new HashSet<>();
        for (int i = 0; jobs != null && i < jobs.length(); i++) {
            JSONObject j = jobs.optJSONObject(i);
            if (j == null || REFUSED.equals(j.optString("status")) || RELEASED.equals(j.optString("status"))) continue;
            JSONArray c = j.optJSONArray("coins");
            for (int k = 0; c != null && k < c.length(); k++) out.add(c.optString(k).toLowerCase(Locale.ROOT));
        }
        return out;
    }

    /** True when at least one batch was sent and every batch that was sent is CONFIRMED. */
    /** True while a batch may still be on its way: reserved, posting or posted. */
    public static boolean waiting(JSONArray jobs) {
        for (int i = 0; jobs != null && i < jobs.length(); i++) {
            String s = jobs.optJSONObject(i) == null ? "" : jobs.optJSONObject(i).optString("status");
            if (RESERVED.equals(s) || POSTING.equals(s) || POSTED.equals(s)) return true;
        }
        return false;
    }

    /** 2.2.192 (review #7): a batch still RESERVED when no send is running was never posted - the POSTING marker is
     *  saved before txnpost - so the app stopped while it was built or signed. It becomes not-sent (its coins free
     *  again) and the node's unposted transaction is deleted. Call only when no send runs in this process. */
    public static int abandonReserved(Node node, Store store) {
        int n = 0;
        JSONArray jobs = store.jobs();
        for (int i = 0; i < jobs.length(); i++) {
            JSONObject j = jobs.optJSONObject(i);
            if (j == null || !RESERVED.equals(j.optString("status"))) continue;
            refuse(node, store, j.optString("id"), "not sent: the app stopped before posting");
            n++;
        }
        return n;
    }

    public static boolean allConfirmed(JSONArray jobs) {
        boolean any = false;
        for (int i = 0; jobs != null && i < jobs.length(); i++) {
            String s = jobs.optJSONObject(i) == null ? "" : jobs.optJSONObject(i).optString("status");
            if (RESERVED.equals(s) || POSTING.equals(s) || POSTED.equals(s)) return false;
            if (CONFIRMED.equals(s)) any = true;
        }
        return any;
    }

    static JSONObject find(JSONArray jobs, String id) {
        for (int i = 0; jobs != null && i < jobs.length(); i++)
            if (jobs.optJSONObject(i) != null && id.equals(jobs.optJSONObject(i).optString("id"))) return jobs.optJSONObject(i);
        return null;
    }

    private static void update(Store store, String txnId, String status, Object... kv) {
        JSONArray jobs = store.jobs();
        JSONObject j = find(jobs, txnId);
        if (j == null) throw new IllegalStateException("journal lost " + txnId);
        try {
            j.put("status", status);
            for (int i = 0; i + 1 < kv.length; i += 2) j.put((String) kv[i], kv[i + 1]);
        } catch (JSONException e) { throw new IllegalStateException(e); }
        store.save(jobs);
    }

    static String error(JSONObject r) {
        if (r == null) return "no answer";
        String e = r.optString("error", "");
        return e.isEmpty() ? "refused" : e;
    }

    static boolean truthy(JSONObject o, String key) {
        Object v = o == null ? null : o.opt(key);
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) return "1".equals(v.toString());
        if (v instanceof String) { String s = ((String) v).trim(); return s.equals("1") || s.equalsIgnoreCase("true"); }
        return false;
    }
}
