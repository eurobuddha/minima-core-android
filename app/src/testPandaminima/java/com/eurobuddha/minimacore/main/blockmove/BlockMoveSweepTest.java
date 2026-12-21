package com.eurobuddha.minimacore.main.blockmove;

import static org.junit.Assert.*;

import com.eurobuddha.wallet.BlockMoveSweepBridge;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** 2.2.171: the sweep engine against a scripted node (no real node, no broadcast). */
public class BlockMoveSweepTest {
    static final String DEST = "0x627F0788C9DEA9B0411889E5934113C4BAF2CD9FFBAE546E16EAA7A22504D26F";
    static final String C1 = "0x" + "11".repeat(32), C2 = "0x" + "22".repeat(32), C3 = "0x" + "33".repeat(32);
    static final String TOKEN = "0x" + "AB".repeat(32);
    static final String TX = "0x" + "5A".repeat(32), TXPOW = "0x" + "7C".repeat(32);
    static final String ADDR = "0x" + "44".repeat(32);

    static JSONObject coin(String id, String token, String amount, String tokenAmount) throws Exception {
        JSONObject c = new JSONObject().put("coinid", id).put("tokenid", token).put("amount", amount).put("address", ADDR).put("created", "100");
        if (tokenAmount != null) c.put("tokenamount", tokenAmount);
        return c;
    }

    static BlockMoveSweepBridge.Batch batch(boolean whole, String token, JSONObject... coins) throws Exception {
        java.lang.reflect.Constructor<BlockMoveSweepBridge.Batch> k = BlockMoveSweepBridge.Batch.class
                .getDeclaredConstructor(boolean.class, String.class, String.class, List.class, int.class);
        k.setAccessible(true);
        List<JSONObject> list = new ArrayList<>();
        Collections.addAll(list, coins);
        return k.newInstance(whole, token, "Minima", list, 1000);
    }

    /** Memory journal. */
    static final class Mem implements BlockMoveSweep.Store {
        String raw = "[]"; int saves;
        public JSONArray jobs() { try { return new JSONArray(raw); } catch (Exception e) { throw new IllegalStateException(e); } }
        public void save(JSONArray j) { raw = j.toString(); saves++; }
        JSONObject only() { return jobs().optJSONObject(0); }
    }

    /** A node that answers by command verb and records every command. */
    static final class Fake implements BlockMoveSweep.Node {
        final List<String> log = new ArrayList<>();
        Function<String, JSONObject> answer;
        public JSONObject run(String c) { log.add(c); return answer.apply(c); }
        boolean ran(String prefix) { for (String c : log) if (c.startsWith(prefix)) return true; return false; }
    }

    static JSONObject ok(Object response) {
        try { return new JSONObject().put("status", true).put("response", response); } catch (Exception e) { throw new IllegalStateException(e); }
    }

    static JSONObject check(boolean valid, String burn) throws Exception {
        return ok(new JSONObject().put("valid", new JSONObject().put("basic", true).put("mmrproofs", true).put("scripts", valid))
                .put("validamounts", true).put("allsignaturesvalid", true).put("validtransaction", true).put("burn", burn));
    }

    static JSONObject list(String dest, String token, String amount, String tokenAmount, String... inputs) throws Exception {
        JSONArray ins = new JSONArray();
        for (String i : inputs) ins.put(new JSONObject().put("coinid", i));
        JSONObject out = new JSONObject().put("address", dest).put("tokenid", token).put("amount", amount);
        if (tokenAmount != null) out.put("tokenamount", tokenAmount);
        return ok(new JSONObject().put("id", "x").put("transaction", new JSONObject().put("inputs", ins)
                .put("outputs", new JSONArray().put(out)).put("transactionid", TX)));
    }

    static JSONObject postReceipt() throws Exception {
        return ok(new JSONObject().put("txpowid", TXPOW).put("body", new JSONObject().put("txn", new JSONObject().put("transactionid", TX))));
    }

    Fake happy(JSONObject listReply) {
        Fake f = new Fake();
        f.answer = c -> {
            try {
                if (c.startsWith("txncheck")) return check(true, "0");
                if (c.startsWith("txnlist")) return listReply;
                if (c.startsWith("txnpost")) return postReceipt();
                return ok(new JSONObject());
            } catch (Exception e) { throw new IllegalStateException(e); }
        };
        return f;
    }

    @Test public void commandsArePinnedAndOrdered() throws Exception {
        List<String> c = BlockMoveSweep.commands(batch(false, "0x00", coin(C1, "0x00", "1.5", null), coin(C2, "0x00", "2", null)), "bm_1", DEST);
        assertEquals(List.of("txncreate id:bm_1", "txninput id:bm_1 coinid:" + C1, "txninput id:bm_1 coinid:" + C2,
                "txnoutput id:bm_1 amount:3.5 address:" + DEST + " tokenid:0x00 storestate:false",
                "txnsign id:bm_1 publickey:auto", "txnbasics id:bm_1"), c);
        // A token's value is tokenamount, never its coloured-dust amount.
        List<String> t = BlockMoveSweep.commands(batch(false, TOKEN, coin(C1, TOKEN, "0.000000000000000000000000000000000001", "10.25")), "bm_2", DEST);
        assertEquals("txnoutput id:bm_2 amount:10.25 address:" + DEST + " tokenid:" + TOKEN + " storestate:false", t.get(2));
    }

    @Test public void everyValueIsPatternChecked() throws Exception {
        String[][] bad = {{"0x12;send", "0x00", "1"}, {C1, "0x00", "1;burn:5"}, {C1, "0x00", "-1"}, {C1, "0x00", "1e5"}};
        for (String[] b : bad) {
            try { BlockMoveSweep.commands(batch(false, b[1], coin(b[0], b[1], b[2], null)), "bm", DEST); fail(String.join(",", b)); }
            catch (IllegalArgumentException expected) { }
        }
        try { BlockMoveSweep.commands(batch(false, "0x00", coin(C1, "0x00", "1", null)), "bm", DEST + " burn:1"); fail(); }
        catch (IllegalArgumentException expected) { }
        try { BlockMoveSweep.commands(batch(false, "0x00", coin(C1, "0x00", "1", null)), "bm;quit", DEST); fail(); }
        catch (IllegalArgumentException expected) { }
        try { BlockMoveSweep.commands(batch(false, "0x00", coin(C1, "0x00", "1", null), coin(C1, "0x00", "1", null)), "bm", DEST); fail("duplicate"); }
        catch (IllegalArgumentException expected) { }
    }

    @Test public void wholeCoinCopiesHexStateAndRefusesText() throws Exception {
        JSONObject c = coin(C1, TOKEN, "0.00001", "1");
        c.put("state", new JSONArray().put(new JSONObject().put("port", 0).put("data", "0xABCD")).put(new JSONObject().put("port", 7).put("data", "42")));
        List<String> cmds = BlockMoveSweep.commands(batch(true, TOKEN, c), "bm", DEST);
        assertTrue(cmds.contains("txnoutput id:bm amount:1 address:" + DEST + " tokenid:" + TOKEN + " storestate:true"));
        assertTrue(cmds.contains("txnstate id:bm port:0 value:0xABCD"));
        assertTrue(cmds.contains("txnstate id:bm port:7 value:42"));
        c.put("state", new JSONArray().put(new JSONObject().put("port", 1).put("data", "[hello]")));
        try { BlockMoveSweep.commands(batch(true, TOKEN, c), "bm", DEST); fail(); } catch (IllegalArgumentException expected) { }
    }

    @Test public void happyPathJournalsBeforeSigningAndKeepsTheReceipt() throws Exception {
        Mem store = new Mem();
        Fake node = happy(list(DEST, "0x00", "3", null, C1, C2));
        Function<String, JSONObject> base = node.answer;
        node.answer = c -> {
            // the batch is journalled before anything is built or signed; the POSTING marker is saved before txnpost
            if (c.startsWith("txncreate")) assertEquals(BlockMoveSweep.RESERVED, store.only().optString("status"));
            if (c.startsWith("txnpost")) { assertEquals(BlockMoveSweep.POSTING, store.only().optString("status")); assertEquals(TX, store.only().optString("tx")); }
            return base.apply(c);
        };
        BlockMoveSweep.Result r = BlockMoveSweep.send(node, store, batch(false, "0x00", coin(C1, "0x00", "1", null), coin(C2, "0x00", "2", null)), "bm_1", DEST, 1000);
        assertEquals(BlockMoveSweep.POSTED, r.status);
        assertEquals(TXPOW, r.txpow);
        JSONObject j = store.only();
        assertEquals(BlockMoveSweep.POSTED, j.getString("status"));
        assertEquals(TX, j.getString("tx"));
        assertEquals(TXPOW, j.getString("txpow"));
        assertTrue(node.log.indexOf("txnsign id:bm_1 publickey:auto") < node.log.indexOf("txnbasics id:bm_1"));
        assertTrue(node.log.indexOf("txncheck id:bm_1") < node.log.indexOf("txnpost id:bm_1"));
        assertEquals("txndelete id:bm_1", node.log.get(node.log.size() - 1));
        assertEquals(Set.of(C1.toLowerCase(), C2.toLowerCase()), BlockMoveSweep.activeCoins(store.jobs()));
        // the same coins cannot go into a second batch
        BlockMoveSweep.Result again = BlockMoveSweep.send(happy(list(DEST, "0x00", "1", null, C1)), store, batch(false, "0x00", coin(C1, "0x00", "1", null)), "bm_2", DEST, 2000);
        assertEquals(BlockMoveSweep.REFUSED, again.status);
    }

    @Test public void aFailedCheckDeletesAndNeverPosts() throws Exception {
        String[] cases = {"scripts", "burn", "address", "amount", "inputs"};
        for (String k : cases) {
            Mem store = new Mem();
            Fake node = happy(list("address".equals(k) ? ADDR : DEST, "0x00", "amount".equals(k) ? "2.9" : "3", null,
                    "inputs".equals(k) ? new String[]{C1, C3} : new String[]{C1, C2}));
            Function<String, JSONObject> base = node.answer;
            node.answer = c -> {
                try {
                    if (c.startsWith("txncheck") && "scripts".equals(k)) return check(false, "0");
                    if (c.startsWith("txncheck") && "burn".equals(k)) return check(true, "0.5");
                } catch (Exception e) { throw new IllegalStateException(e); }
                return base.apply(c);
            };
            BlockMoveSweep.Result r = BlockMoveSweep.send(node, store, batch(false, "0x00", coin(C1, "0x00", "1", null), coin(C2, "0x00", "2", null)), "bm", DEST, 1);
            assertEquals(k, BlockMoveSweep.REFUSED, r.status);
            assertFalse(k, node.ran("txnpost"));
            assertTrue(k, node.ran("txndelete id:bm"));
            assertEquals(k, BlockMoveSweep.REFUSED, store.only().getString("status"));
            assertTrue(k, BlockMoveSweep.activeCoins(store.jobs()).isEmpty());
        }
    }

    /** 2.2.192: a RESERVED batch (the app stopped while building or signing) becomes not-sent; posting ones stay. */
    @Test public void reservedBatchesAreAbandonedPostingOnesAreNot() throws Exception {
        Mem store = new Mem();
        JSONArray jobs = new JSONArray()
                .put(new JSONObject().put("id", "a").put("status", BlockMoveSweep.RESERVED).put("coins", new JSONArray().put(C1)))
                .put(new JSONObject().put("id", "b").put("status", BlockMoveSweep.POSTING).put("coins", new JSONArray().put(C3)));
        store.save(jobs);
        assertTrue(BlockMoveSweep.waiting(store.jobs()));
        Fake node = happy(list(DEST, "0x00", "1", null, C1));
        assertEquals(1, BlockMoveSweep.abandonReserved(node, store));
        assertTrue(node.ran("txndelete id:a"));
        assertEquals(BlockMoveSweep.REFUSED, store.jobs().getJSONObject(0).optString("status"));
        assertEquals(BlockMoveSweep.POSTING, store.jobs().getJSONObject(1).optString("status"));
        assertEquals(Set.of(C3.toLowerCase()), BlockMoveSweep.activeCoins(store.jobs()));
        assertEquals(0, BlockMoveSweep.abandonReserved(node, store));
    }

    /** 2.2.199 (review #3): inputs gone from the node's unspent coins, after the release wait, can be accepted by hand. */
    @Test public void inputsGoneOnlyWhenEveryInputIsGoneAndLate() throws Exception {
        Mem store = new Mem();
        store.save(new JSONArray().put(new JSONObject().put("id", "p").put("status", BlockMoveSweep.POSTED).put("at", 0)
                .put("coins", new JSONArray().put(C1).put(C3))));
        JSONObject job = store.only();
        Fake gone = new Fake();
        gone.answer = c -> { try { return new JSONObject().put("status", true).put("response", new JSONArray()); } catch (Exception e) { throw new IllegalStateException(e); } };
        assertFalse(BlockMoveSweep.inputsGone(gone, job, BlockMoveSweep.RELEASE_AFTER_MS - 1));
        assertTrue(BlockMoveSweep.inputsGone(gone, job, BlockMoveSweep.RELEASE_AFTER_MS));
        Fake one = new Fake();
        one.answer = c -> { try { return new JSONObject().put("status", true).put("response", c.contains(C3) ? new JSONArray().put(new JSONObject()) : new JSONArray()); } catch (Exception e) { throw new IllegalStateException(e); } };
        assertFalse(BlockMoveSweep.inputsGone(one, job, BlockMoveSweep.RELEASE_AFTER_MS));
        Fake silent = new Fake();
        silent.answer = c -> null;
        assertFalse(BlockMoveSweep.inputsGone(silent, job, BlockMoveSweep.RELEASE_AFTER_MS));
        BlockMoveSweep.acceptInputsGone(store, "p");
        assertEquals(BlockMoveSweep.CONFIRMED, store.only().optString("status"));
        assertTrue(BlockMoveSweep.allConfirmed(store.jobs()));
    }

    @Test public void postOutcomes() throws Exception {
        // definite refusal: nothing broadcast, coins free again
        Mem store = new Mem();
        Fake node = happy(list(DEST, "0x00", "1", null, C1));
        Function<String, JSONObject> base = node.answer;
        node.answer = c -> {
            if (c.startsWith("txnpost")) { try { return new JSONObject().put("command", "txnpost").put("status", false).put("error", "TxPoW size too large.. 70000/65536"); } catch (Exception e) { throw new IllegalStateException(e); } }
            return base.apply(c);
        };
        assertEquals(BlockMoveSweep.REFUSED, BlockMoveSweep.send(node, store, batch(false, "0x00", coin(C1, "0x00", "1", null)), "bm", DEST, 1).status);
        assertTrue(BlockMoveSweep.activeCoins(store.jobs()).isEmpty());

        // no answer: UNKNOWN, the coins stay reserved, nothing deleted
        Mem s2 = new Mem();
        Fake n2 = happy(list(DEST, "0x00", "1", null, C1));
        Function<String, JSONObject> b2 = n2.answer;
        n2.answer = c -> c.startsWith("txnpost") ? null : b2.apply(c);
        BlockMoveSweep.Result r = BlockMoveSweep.send(n2, s2, batch(false, "0x00", coin(C1, "0x00", "1", null)), "bm", DEST, 1);
        assertEquals(BlockMoveSweep.POSTING, r.status);
        assertFalse(n2.ran("txndelete"));
        assertEquals(Set.of(C1.toLowerCase()), BlockMoveSweep.activeCoins(s2.jobs()));
        assertFalse(BlockMoveSweep.allConfirmed(s2.jobs()));

        // 2.2.188: an interrupted call (no "command": not the node's reply) is UNKNOWN - the post may still run
        Mem s4 = new Mem();
        Fake n4 = happy(list(DEST, "0x00", "1", null, C1));
        Function<String, JSONObject> b4 = n4.answer;
        n4.answer = c -> {
            if (!c.startsWith("txnpost")) return b4.apply(c);
            try { return new JSONObject().put("status", false).put("error", "java.lang.InterruptedException"); }
            catch (Exception e) { throw new IllegalStateException(e); }
        };
        assertEquals(BlockMoveSweep.POSTING, BlockMoveSweep.send(n4, s4, batch(false, "0x00", coin(C1, "0x00", "1", null)), "bm", DEST, 1).status);
        assertEquals(BlockMoveSweep.POSTING, s4.only().optString("status"));
        assertFalse(n4.ran("txndelete"));
        assertEquals(Set.of(C1.toLowerCase()), BlockMoveSweep.activeCoins(s4.jobs()));

        // a receipt for another transaction is not a receipt
        Mem s3 = new Mem();
        Fake n3 = happy(list(DEST, "0x00", "1", null, C1));
        Function<String, JSONObject> b3 = n3.answer;
        n3.answer = c -> {
            if (!c.startsWith("txnpost")) return b3.apply(c);
            try { return ok(new JSONObject().put("txpowid", TXPOW).put("body", new JSONObject().put("txn", new JSONObject().put("transactionid", C3)))); }
            catch (Exception e) { throw new IllegalStateException(e); }
        };
        assertEquals(BlockMoveSweep.POSTING, BlockMoveSweep.send(n3, s3, batch(false, "0x00", coin(C1, "0x00", "1", null)), "bm", DEST, 1).status);
    }

    @Test public void followConfirmsRecoversAndSupersedes() throws Exception {
        Mem store = new Mem();
        store.raw = new JSONArray()
                .put(new JSONObject().put("id", "a").put("coins", new JSONArray().put(C1)).put("status", "posted").put("tx", TX).put("txpow", TXPOW).put("at", 0))
                .put(new JSONObject().put("id", "b").put("coins", new JSONArray().put(C2)).put("status", "posting").put("tx", TX).put("txpow", "").put("at", 0))
                .put(new JSONObject().put("id", "c").put("coins", new JSONArray().put(C1)).put("status", "posted").put("tx", TX).put("txpow", "0x" + "99".repeat(32)).put("at", 0))
                .toString();
        Fake node = new Fake();
        node.answer = c -> {
            try {
                if (c.equals("txpow onchain:" + TXPOW))
                    return ok(new JSONObject().put("found", true).put("blockid", "0x" + "0A".repeat(32)).put("block", "2481400").put("tip", "2481403").put("confirmations", "3"));
                if (c.startsWith("txpow onchain:")) return ok(new JSONObject().put("found", false));
                if (c.startsWith("txpow relevant:true")) return ok(new JSONArray().put(postReceipt().getJSONObject("response")));
                return null;
            } catch (Exception e) { throw new IllegalStateException(e); }
        };
        assertTrue(BlockMoveSweep.follow(node, store));
        JSONArray j = store.jobs();
        assertEquals("confirmed", j.getJSONObject(0).getString("status"));
        assertEquals("2481400", j.getJSONObject(0).getString("block"));
        assertEquals("posted", j.getJSONObject(1).getString("status"));            // receipt recovered, no re-sign
        assertEquals(TXPOW, j.getJSONObject(1).getString("txpow"));
        assertEquals("released", j.getJSONObject(2).getString("status"));          // its coin was spent by "a"
        assertFalse(BlockMoveSweep.allConfirmed(j));
        // too shallow is not inclusion
        Fake shallow = new Fake();
        shallow.answer = c -> { try { return ok(new JSONObject().put("found", true).put("blockid", "0x" + "0A".repeat(32)).put("block", "10").put("tip", "12").put("confirmations", "2")); } catch (Exception e) { throw new IllegalStateException(e); } };
        BlockMoveSweep.follow(shallow, store);
        assertEquals("posted", store.jobs().getJSONObject(1).getString("status"));
    }

    /** Emulator, 20 Dec 2026: the mined TxPoW id differed from the one txnpost returned; inclusion then comes from the
     *  exact output coin (id from the receipt or the node's own mined txpow, destination, token, amount, depth 3). */
    @Test public void confirmsFromTheOutputCoinWhenTheTxpowIdChanged() throws Exception {
        final String OUT = "0x" + "57".repeat(32);
        for (String k : new String[]{"ok", "shallow", "address", "amount", "recover"}) {
            Mem store = new Mem();
            JSONObject job = new JSONObject().put("id", "a").put("coins", new JSONArray().put(C1)).put("status", "posted").put("tx", TX)
                    .put("txpow", TXPOW).put("at", 0).put("dest", DEST).put("token", "0x00").put("amount", "5");
            if (!"recover".equals(k)) job.put("out", new JSONArray().put(OUT));
            store.raw = new JSONArray().put(job).toString();
            final JSONObject notFound = ok(new JSONObject().put("found", false));
            final JSONObject tip = ok(new JSONObject().put("block", "shallow".equals(k) ? "1001" : "1003"));
            final JSONObject coin = ok(new JSONArray().put(new JSONObject().put("coinid", OUT).put("address", "address".equals(k) ? ADDR : DEST)
                    .put("tokenid", "0x00").put("amount", "amount".equals(k) ? "4" : "5").put("spent", false).put("created", "1000")));
            JSONObject mined = postReceipt().getJSONObject("response");
            mined.getJSONObject("body").getJSONObject("txn").put("outputs", new JSONArray().put(new JSONObject().put("coinid", OUT)));
            final JSONObject relevant = ok(new JSONArray().put(mined));
            Fake node = new Fake();
            node.answer = c -> c.startsWith("txpow onchain:") ? notFound : c.equals("block") ? tip
                    : c.equals("coins coinid:" + OUT) ? coin : c.startsWith("txpow relevant:true") ? relevant : null;
            BlockMoveSweep.follow(node, store);
            JSONObject after = store.only();
            boolean want = "ok".equals(k) || "recover".equals(k);
            assertEquals(k, want ? "confirmed" : "posted", after.getString("status"));
            if (want) { assertEquals(k, "1000", after.getString("block")); assertEquals(k, "output", after.getString("evidence")); }
        }
    }

    @Test public void postReceiptKeepsTheOutputCoinIds() throws Exception {
        final String OUT = "0x" + "57".repeat(32);
        Mem store = new Mem();
        Fake node = happy(list(DEST, "0x00", "1", null, C1));
        Function<String, JSONObject> base = node.answer;
        JSONObject receipt = postReceipt();
        receipt.getJSONObject("response").getJSONObject("body").getJSONObject("txn").put("outputs", new JSONArray().put(new JSONObject().put("coinid", OUT)));
        node.answer = c -> c.startsWith("txnpost") ? receipt : base.apply(c);
        assertEquals(BlockMoveSweep.POSTED, BlockMoveSweep.send(node, store, batch(false, "0x00", coin(C1, "0x00", "1", null)), "bm", DEST, 1).status);
        assertEquals(OUT, store.only().getJSONArray("out").getString(0));
        assertEquals(DEST, store.only().getString("dest"));
        assertEquals("1", store.only().getString("amount"));
    }

    @Test public void releaseOnlyWhenLateAndUnspent() throws Exception {
        Mem store = new Mem();
        store.raw = new JSONArray().put(new JSONObject().put("id", "a").put("coins", new JSONArray().put(C1)).put("status", "posted").put("tx", TX).put("txpow", TXPOW).put("at", 0)).toString();
        final JSONObject tip = ok(new JSONObject().put("block", "5"));
        final JSONObject one = ok(new JSONArray().put(new JSONObject().put("coinid", C1)));
        Fake unspent = new Fake();
        unspent.answer = c -> c.startsWith("coins coinid:") ? one : tip;
        assertEquals("too early", BlockMoveSweep.release(unspent, store, "a", BlockMoveSweep.RELEASE_AFTER_MS - 1));
        Fake spent = new Fake();
        spent.answer = c -> c.startsWith("coins coinid:") ? ok(new JSONArray()) : tip;
        assertNotNull(BlockMoveSweep.release(spent, store, "a", BlockMoveSweep.RELEASE_AFTER_MS));
        assertEquals("posted", store.only().getString("status"));
        assertNull(BlockMoveSweep.release(unspent, store, "a", BlockMoveSweep.RELEASE_AFTER_MS));
        assertEquals("released", store.only().getString("status"));
        assertTrue(BlockMoveSweep.activeCoins(store.jobs()).isEmpty());
    }
}
