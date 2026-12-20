package com.eurobuddha.minimacore.main.blockmove;

import static org.junit.Assert.assertEquals;

import java.util.HashMap;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** 2.2.174, step 4: the post-check's balance at the destination. Public fixtures only; no node, no seed. */
public class BlockMoveRebuildTest {

    static final String DEST = "0xF9C162EB73DB316346E11CBA88D4400F642A7C07472C302E0CF9F9AB91F9DB1D";

    static BlockMoveSweep.Node node(Map<String, JSONObject> replies) { return replies::get; }

    static JSONObject ok(Object response) throws Exception { return new JSONObject().put("status", true).put("response", response); }

    static JSONObject coin(String address, String amount, boolean spent) throws Exception {
        return new JSONObject().put("coinid", "0x572A25733E157136F39149336EF16AA58A788CF4AD2E9B91E500FDA2BF470422")
                .put("address", address).put("amount", amount).put("tokenid", "0x00").put("spent", spent);
    }

    static Map<String, JSONObject> replies(JSONArray coins, boolean simple) throws Exception {
        Map<String, JSONObject> m = new HashMap<>();
        m.put("coins relevant:true address:" + DEST, ok(coins));
        m.put("scripts", ok(new JSONArray().put(new JSONObject().put("address", DEST).put("simple", simple))));
        return m;
    }

    @Test public void balanceAtTheDestination() throws Exception {
        assertEquals("5 Minima", BlockMoveSweepPrep.balanceAt(node(replies(new JSONArray().put(coin(DEST, "5", false)), true)), DEST));
    }

    @Test public void nothingThereIsEmpty() throws Exception {
        assertEquals("", BlockMoveSweepPrep.balanceAt(node(replies(new JSONArray(), true)), DEST));
        assertEquals("spent", "", BlockMoveSweepPrep.balanceAt(node(replies(new JSONArray().put(coin(DEST, "5", true)), true)), DEST));
        assertEquals("not this node's simple address", "",
                BlockMoveSweepPrep.balanceAt(node(replies(new JSONArray().put(coin(DEST, "5", false)), false)), DEST));
    }

    @Test public void failuresAndBadInputAreEmptyNeverThrow() throws Exception {
        assertEquals("", BlockMoveSweepPrep.balanceAt(node(new HashMap<>()), DEST));
        Map<String, JSONObject> refused = replies(new JSONArray().put(coin(DEST, "5", false)), true);
        refused.put("scripts", new JSONObject().put("status", false));
        assertEquals("", BlockMoveSweepPrep.balanceAt(node(refused), DEST));
        assertEquals("", BlockMoveSweepPrep.balanceAt(node(replies(new JSONArray(), true)), "MxG087PZ5HEMSUR65HKDZ8SNA4D8G0FCGY7Z1Q75GZ2S37PV6YP3UER3NA1GEBJ"));
        assertEquals("", BlockMoveSweepPrep.balanceAt(node(replies(new JSONArray(), true)), DEST + " burn:1"));
        Map<String, JSONObject> badAmount = replies(new JSONArray().put(coin(DEST, "five", false)), true);
        assertEquals("", BlockMoveSweepPrep.balanceAt(node(badAmount), DEST));
    }

    @Test public void maxIdentityIgnoresTheRelay() {
        String id = "MAX#0x30819F300D06092A864886F70D010101050003818D0030818902818100A73326F41C7FBF2D199516FFF482D32F195E7E52EB8DE8E9EA3B289DE730346125CEF2D51A81454B4237475FF6B6C06610BBF7CEBB1ADDC35EE6964B304927BF28FB0F384823398F2F10DE8C5729CC2691FDF4113C1E28392D2978958F29322AE22A422568E4E622D5B41B49BC807AAD83B57DECAEE9AF58970A37A65FD77B2D0203010001";
        assertEquals(id, BlockMoveActivity.maxIdentity(id + "#MxG18HGG6FJ038614Y8CW46US6G20810K0070CD00Z83282G60G1N6GADSYR77EHV3BAHBTFEJKHWG32CCGFZSAVJGMBZ6G2U51H933ZM4B9GQFUCVFG3TS0M81BCPWC7CQTFMTMGYV07U3AFBM7FJMQ71HYPVEG0VQGYN20N3ACMETUZ3WN8Y1PJF6226NZES69TJ1JYM4RDP2SD07A5UAVB53Q22BSHCTBJ7JP4D21Z0CGUZA0QYWGYNHBNEQ0C10608006B4GMP9@45.77.246.226:9501"));
        assertEquals(BlockMoveActivity.maxIdentity(id + "#MxA@1.2.3.4:9501"), BlockMoveActivity.maxIdentity(id + "#MxB@5.6.7.8:9501"));
        assertEquals("MAX#0xAA", BlockMoveActivity.maxIdentity("MAX#0xAA"));
        assertEquals("", BlockMoveActivity.maxIdentity(null));
        assertEquals(false, BlockMoveActivity.maxIdentity("MAX#0xAA#Mx@h").equals(BlockMoveActivity.maxIdentity("MAX#0xBB#Mx@h")));
    }

    // ---- 2.2.179: the restore after the wipe takes only the move's phrase and never fewer key uses ---------------

    @Test public void theRestoreTakesOnlyThePhraseThatMakesTheDestination() throws Exception {
        String json = new String(BlockMoveRebuildTest.class.getResourceAsStream("/keyuses-derive-vectors.json").readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8);
        JSONArray vs = new JSONObject(json).getJSONArray("vectors");
        int checked = 0;
        for (int i = 0; i < vs.length(); i++) {
            JSONObject v = vs.getJSONObject(i);
            if (v.getInt("keysPerLevel") != 128 || v.getInt("index") != 0) continue;
            String phrase = v.getString("phrase"), dest = v.getString("address");
            boolean any = v.getBoolean("anyphrase");
            assertEquals(BlockMoveState.RESTORE_OK, BlockMoveState.restoreCheck(dest, 2485494, phrase, any, 2485494));
            assertEquals(BlockMoveState.RESTORE_OK, BlockMoveState.restoreCheck(dest.toLowerCase(), 2485494, phrase, any, 2490000));
            assertEquals("one below the move's figure", BlockMoveState.RESTORE_LOW_KEYUSES, BlockMoveState.restoreCheck(dest, 2485494, phrase, any, 2485493));
            assertEquals("no figure recorded", BlockMoveState.RESTORE_LOW_KEYUSES, BlockMoveState.restoreCheck(dest, 0, phrase, any, 2485494));
            assertEquals("another phrase", BlockMoveState.RESTORE_WRONG_PHRASE, BlockMoveState.restoreCheck(dest, 2485494, phrase + " X", true, 2485494));
            assertEquals("another address", BlockMoveState.RESTORE_WRONG_PHRASE, BlockMoveState.restoreCheck(DEST, 2485494, phrase, any, 2485494));
            assertEquals(BlockMoveState.RESTORE_WRONG_PHRASE, BlockMoveState.restoreCheck(null, 2485494, phrase, any, 2485494));
            assertEquals(BlockMoveState.RESTORE_WRONG_PHRASE, BlockMoveState.restoreCheck(dest, 2485494, null, any, 2485494));
            checked++;
        }
        org.junit.Assert.assertTrue("block key 0 vectors", checked >= 1);
    }
}
