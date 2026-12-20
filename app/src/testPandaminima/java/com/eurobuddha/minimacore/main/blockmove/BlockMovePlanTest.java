package com.eurobuddha.minimacore.main.blockmove;

import java.math.BigDecimal;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.minima.objects.base.MiniData;
import static org.junit.Assert.*;

/** 2.2.170: what the move sweeps, what stops it, the sync window, and the offline seedrandom / ETH derivation. */
public class BlockMovePlanTest {
    private static final String OWN = "0x627F0788C9DEA9B0411889E5934113C4BAF2CD9FFBAE546E16EAA7A22504D26F";
    private static final String STAKE = "0x1111111111111111111111111111111111111111111111111111111111111111";
    private static final String TOKEN = "0x7D39745FBD29049BE29850B55A18BF550E4D442F930F86266E34193D89042A90";

    private static JSONObject coin(String id, String address, String tokenId, String amount, String tokenAmount, String name) throws Exception {
        JSONObject c = new JSONObject().put("coinid", id).put("address", address).put("miniaddress", "Mx" + id.substring(2, 10))
                .put("tokenid", tokenId).put("amount", amount).put("spent", false);
        if (tokenAmount != null) c.put("tokenamount", tokenAmount).put("token", new JSONObject().put("name", new JSONObject().put("name", name)));
        return c;
    }

    @Test public void ownSimpleCoinsSweepScriptCoinsStopTokensUseTokenAmount() throws Exception {
        JSONArray scripts = new JSONArray().put(new JSONObject().put("address", OWN.toLowerCase().replace("0x", "0X")).put("simple", true))
                .put(new JSONObject().put("address", STAKE).put("simple", false));
        JSONArray coins = new JSONArray()
                .put(coin("0xAA00000000000000000000000000000000000000000000000000000000000001", OWN, "0x00", "12.5", null, null))
                .put(coin("0xAA00000000000000000000000000000000000000000000000000000000000002", OWN, "0x00", "0.000000000000000000000000000000000000000001", null, null))
                .put(coin("0xAA00000000000000000000000000000000000000000000000000000000000003", OWN, TOKEN, "0.000000000000000000000000000000000000000000001", "250.123456", "MxUSD"))
                .put(coin("0xAA00000000000000000000000000000000000000000000000000000000000004", STAKE, "0x00", "1000", null, null))
                .put(coin("0xAA00000000000000000000000000000000000000000000000000000000000005", OWN, "0x00", "5", null, null).put("spent", true));
        BlockMovePlan p = BlockMovePlan.of(coins, scripts);
        assertEquals(3, p.sweepable.size());
        assertEquals(1, p.notMovable.size());
        assertEquals(0, new BigDecimal("12.500000000000000000000000000000000000000001").compareTo(p.totals.get("0x00")));
        assertEquals(0, new BigDecimal("250.123456").compareTo(p.totals.get(TOKEN)));
        assertEquals("12.500000000000000000000000000000000000000001 Minima\n250.123456 MxUSD (" + TOKEN + ")", p.totalsText());
        assertTrue(p.notMovableText().contains("0xAA00000000000000000000000000000000000000000000000000000000000004"));
        assertFalse(p.nothingToSweep());
    }

    @Test public void emptyWalletHasNothingToSweep() throws Exception {
        BlockMovePlan p = BlockMovePlan.of(new JSONArray(), new JSONArray());
        assertTrue(p.nothingToSweep());
        assertTrue(p.notMovable.isEmpty());
    }

    @Test public void badAmountIsAnErrorNotZero() throws Exception {
        JSONArray scripts = new JSONArray().put(new JSONObject().put("address", OWN).put("simple", true));
        JSONArray coins = new JSONArray().put(coin("0xAA00000000000000000000000000000000000000000000000000000000000001", OWN, "0x00", "1e", null, null));
        try { BlockMovePlan.of(coins, scripts); fail(); } catch (IllegalStateException expected) {}
    }

    @Test public void syncedOnlyNearTheTip() {
        long now = 1_800_000_000_000L;
        assertTrue(BlockMovePlan.synced(now - 60_000, now));
        assertFalse(BlockMovePlan.synced(now - BlockMovePlan.SYNC_WINDOW_MS, now));
        assertFalse(BlockMovePlan.synced(now + BlockMovePlan.SYNC_WINDOW_MS, now));
        assertFalse(BlockMovePlan.synced(0, now));
    }

    /** seedrandom modifier:ethbridge from a real node (corsair emulator, 20 Dec 2026, classic AND block node, public
     *  list-words test phrase) - the ETH key of that public phrase; never use it for funds. */
    @Test public void seedRandomMatchesTheNodeAndGivesTheEthWalletKey() {
        MiniData base = BlockMoveKeys.baseSeed("abandon ability able about above absent absorb abstract absurd abuse access accident account accuse achieve acid acoustic acquire across act action actor actress actual", false);
        assertEquals("0x19FB1014D868E35530473E219685F47DA09946CD9ED254DFEBEA568D3BFB8EE8".toUpperCase(), BlockMoveKeys.seedRandom(base, "ethbridge").to0xString().toUpperCase());
        com.eurobuddha.ethwallet.eth.EthWallet w = BlockMoveKeys.eth(base);
        assertTrue(w.address().matches("0x[0-9a-f]{40}"));
        assertEquals("0x19FB1014D868E35530473E219685F47DA09946CD9ED254DFEBEA568D3BFB8EE8".toUpperCase(), w.privateKeyHex().toUpperCase());
        assertNotEquals(w.address(), BlockMoveKeys.eth(BlockMoveKeys.baseSeed("correct horse battery staple eurobuddha test vector", true)).address());
    }
}
