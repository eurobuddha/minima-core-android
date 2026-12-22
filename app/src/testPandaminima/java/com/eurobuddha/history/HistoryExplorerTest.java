package com.eurobuddha.history;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

/** 2.2.234: what the block.minima.global backfill accepts, and what it computes from an explorer document. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = android.app.Application.class)
public class HistoryExplorerTest {
    static final String MINE = "0x76E29C9F2931D0724AF2105CD5D8361B165448AC950A1C1CA2F8EFB584AF448C";
    static final String OTHER = "0xDEADDEADDEADDEAD44";
    static final String ID = "0x00067517F371691C0AB58491CA858ED66CBC8E986CB4B68E68EA2FA0F1554B54";

    static JSONObject coin(String address, String amount, String tokenid) throws Exception {
        return new JSONObject().put("address", address).put("miniaddress", address).put("amount", amount).put("tokenid", tokenid);
    }

    static JSONObject doc(String id, JSONArray ins, JSONArray outs) throws Exception {
        JSONArray inA = new JSONArray(), outA = new JSONArray();
        for (int i = 0; i < ins.length(); i++) inA.put(ins.getJSONObject(i).getString("address"));
        for (int i = 0; i < outs.length(); i++) outA.put(outs.getJSONObject(i).getString("address"));
        return new JSONObject().put("txpow_id", id).put("block", "2302485").put("datetime", 1788801787759L)
                .put("header", new JSONObject().put("block", "2302485").put("timemilli", "1788801787759"))
                .put("input_addresses", inA).put("output_addresses", outA)
                .put("body", new JSONObject().put("txn", new JSONObject().put("inputs", ins).put("outputs", outs)));
    }

    static Ownership mine() {
        Ownership o = new Ownership();
        o.owned.add(MINE.toLowerCase(java.util.Locale.ROOT));
        return o;
    }

    @Test public void aSendIsComputedFromTheWalletsOwnCoins() throws Exception {
        JSONObject d = doc(ID, new JSONArray().put(coin(MINE, "0.4093078", "0x00")),
                new JSONArray().put(coin(OTHER, "0.0000001", "0x00")).put(coin(MINE, "0.4093077", "0x00")));
        assertTrue(HistoryExplorer.mentions(d, MINE.toLowerCase(java.util.Locale.ROOT)));
        JSONObject tx = HistoryExplorer.txpow(d);
        assertNotNull(tx);
        assertFalse(HistoryExplorer.tokenWithoutAmount(tx));
        HistoryEntry e = HistoryEntry.from(tx, null, mine());
        assertEquals(ID, e.txpowid);
        assertEquals(2302485L, e.block);
        assertEquals("sent", e.direction);
        assertEquals("0.0000001", e.amount);
        assertTrue(e.involvesWallet(mine()));
    }

    @Test public void onlyAnExactAddressAndAFullTxpowIdCount() throws Exception {
        JSONObject d = doc(ID, new JSONArray().put(coin(OTHER, "1", "0x00")), new JSONArray().put(coin(OTHER, "1", "0x00")));
        assertFalse(HistoryExplorer.mentions(d, MINE));
        assertNull(HistoryExplorer.txpow(doc("0x1234", new JSONArray(), new JSONArray())));
        assertNull(HistoryExplorer.txpow(new JSONObject().put("txpow_id", ID)));   // no body
    }

    @Test public void aTokenCoinWithoutTokenamountIsSkipped() throws Exception {
        String token = "0x" + "AB".repeat(32);
        JSONObject dust = doc(ID, new JSONArray().put(coin(MINE, "0.000000000000000000000000000000000001", token)),
                new JSONArray().put(coin(OTHER, "0.000000000000000000000000000000000001", token)));
        assertTrue(HistoryExplorer.tokenWithoutAmount(HistoryExplorer.txpow(dust)));
        JSONObject in = coin(MINE, "0.000000000000000000000000000000000001", token).put("tokenamount", "25");
        JSONObject out = coin(OTHER, "0.000000000000000000000000000000000001", token).put("tokenamount", "25");
        assertFalse(HistoryExplorer.tokenWithoutAmount(HistoryExplorer.txpow(doc(ID, new JSONArray().put(in), new JSONArray().put(out)))));
    }

    @Test public void onlyHexAddressesAreLookedUp() {
        Ownership o = new Ownership();
        o.owned.add(MINE.toLowerCase(java.util.Locale.ROOT));
        o.owned.add("mxg083msae9ua9hq1p4ysggbjatgdgr2pa4hb4y18e1p8nztuqz9bq4hhvkgvwf");
        assertEquals(java.util.Collections.singletonList(MINE.toLowerCase(java.util.Locale.ROOT)), HistoryExplorer.addresses(o));
    }
}
