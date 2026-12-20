package com.eurobuddha.minimacore.main.blockmove;

import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.minima.objects.base.MiniData;
import static org.junit.Assert.*;

/**
 * 2.2.169: the sweep destination is exactly what a block node owns. The list-words block vectors were matched against
 * a real block node on the corsair emulator (20 Dec 2026: `keys` positions 0..3; checkaddress relevant + simple for
 * MxG0832FS3ZHWEUY6Z42649SM9K24U4NBPCR7VRYPA6S5NAKUH2A16WDSYDKMEJ).
 */
public class BlockMoveKeysTest {
    private static JSONArray vectors() throws Exception {
        String json = new String(BlockMoveKeysTest.class.getResourceAsStream("/keyuses-derive-vectors.json").readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8);
        return new JSONObject(json).getJSONArray("vectors");
    }

    @Test public void everyVectorKeyAndAddressIsDerivedFromThePhrase() throws Exception {
        JSONArray vs = vectors();
        int checked = 0;
        for (int i = 0; i < vs.length(); i++) {
            JSONObject v = vs.getJSONObject(i);
            MiniData base = BlockMoveKeys.baseSeed(v.getString("phrase"), v.getBoolean("anyphrase"));
            assertEquals(v.getString("baseseed").toUpperCase(), base.to0xString().toUpperCase());
            boolean block = v.getInt("keysPerLevel") == 128;
            BlockMoveKeys.Key k = BlockMoveKeys.keys(base, block, v.getInt("index") + 1, null).get(v.getInt("index"));
            assertEquals(v.getString("publickey"), k.publicKey);
            assertEquals(v.getString("address").toUpperCase(), k.address.toUpperCase());
            assertEquals(v.getString("mx"), k.mx);
            checked++;
        }
        assertEquals(16, checked);
    }

    @Test public void destinationIsBlockKeyZeroForBothPhraseKinds() throws Exception {
        JSONArray vs = vectors();
        int checked = 0;
        for (int i = 0; i < vs.length(); i++) {
            JSONObject v = vs.getJSONObject(i);
            if (v.getInt("keysPerLevel") != 128 || v.getInt("index") != 0) continue;
            BlockMoveKeys.Key d = BlockMoveKeys.destination(v.getString("phrase"), v.getBoolean("anyphrase"));
            assertEquals(v.getString("mx"), d.mx);
            assertEquals(d.mx, BlockMoveKeys.destination(new MiniData(v.getString("baseseed"))).mx);
            checked++;
        }
        assertEquals(2, checked);
        assertEquals("MxG0832FS3ZHWEUY6Z42649SM9K24U4NBPCR7VRYPA6S5NAKUH2A16WDSYDKMEJ",
                BlockMoveKeys.destination("abandon ability able about above absent absorb abstract absurd abuse access accident account accuse achieve acid acoustic acquire across act action actor actress actual", false).mx);
    }

    /** A list phrase is cleaned (case, spacing) as the node does; an any-phrase is taken exactly as typed. */
    @Test public void listPhraseIsCleanedAnyPhraseIsNot() {
        String p = "abandon ability able about above absent absorb abstract absurd abuse access accident account accuse achieve acid acoustic acquire across act action actor actress actual";
        assertEquals(BlockMoveKeys.baseSeed(p, false).to0xString(),
                BlockMoveKeys.baseSeed("  " + p.toUpperCase().replace(" ", "   ") + " ", false).to0xString());
        assertNotEquals(BlockMoveKeys.baseSeed(p, true).to0xString(), BlockMoveKeys.baseSeed(p.toUpperCase(), true).to0xString());
        try { BlockMoveKeys.baseSeed("   ", false); fail(); } catch (IllegalArgumentException expected) {}
    }

    @Test public void nodeCheckNeedsTheStoredSeedAndEveryClassicKey() throws Exception {
        JSONArray vs = vectors();
        String phrase = null, seed = null;
        List<String> classic = new ArrayList<>();
        for (int i = 0; i < vs.length(); i++) {
            JSONObject v = vs.getJSONObject(i);
            if (v.getBoolean("anyphrase") || v.getInt("keysPerLevel") != 64) continue;
            phrase = org.minima.utils.BIP39.cleanSeedPhrase(v.getString("phrase"));   // what SeedRow stores
            seed = v.getString("baseseed");
            classic.add(v.getString("publickey").toLowerCase().replace("0x", "0X"));   // any spelling
        }
        assertEquals(4, classic.size());
        assertTrue(BlockMoveKeys.matchesNode(phrase, seed, classic, 4));
        assertFalse("seed mismatch", BlockMoveKeys.matchesNode(phrase, "0x" + "00".repeat(32), classic, 4));
        assertFalse("missing key", BlockMoveKeys.matchesNode(phrase, seed, classic.subList(0, 3), 4));
        assertFalse("nothing to check", BlockMoveKeys.matchesNode(phrase, seed, classic, 0));
    }

    // ---- 2.2.178: one phrase, two key modes ------------------------------------------------------------------

    /** The hazard itself, on minima.jar: the two trees of one key seed share their top-level one-time keys. */
    @Test public void classicAndBlockTreesShareTheirTopLevelOneTimeKeys() throws Exception {
        MiniData seed = new MiniData("0x" + "11".repeat(32));
        org.minima.objects.keys.TreeKey classic = new org.minima.objects.keys.TreeKey(seed, 64, 3);
        org.minima.objects.keys.TreeKey block = new org.minima.objects.keys.TreeKey(seed, 128, 4);
        java.lang.reflect.Field root = org.minima.objects.keys.TreeKey.class.getDeclaredField("mRoot");
        root.setAccessible(true);
        org.minima.objects.keys.TreeKeyNode c = (org.minima.objects.keys.TreeKeyNode) root.get(classic);
        org.minima.objects.keys.TreeKeyNode b = (org.minima.objects.keys.TreeKeyNode) root.get(block);
        for (int n : new int[]{0, 1, 2, 63})
            assertTrue("top-level key " + n, c.getWOTSKey(n).getPublicKey().isEqual(b.getWOTSKey(n).getPublicKey()));
        assertFalse("but they sign different children", c.getChild(1).getPublicKey().isEqual(b.getChild(1).getPublicKey()));
        assertFalse(classic.getPublicKey().isEqual(block.getPublicKey()));
    }

    @Test public void thePhraseIsKeptOnlyBelowTheTopLevelKeyBlockModeSignsWith() {
        assertEquals(4096L, BlockMoveKeys.CLASSIC_TOP_SPAN);
        assertEquals(2097152L, BlockMoveKeys.BLOCK_TOP_SPAN);
        assertEquals("below block 2,097,152 block mode signs with top-level key 0", 0, BlockMoveKeys.classicUsesLimit(2097151));
        assertEquals(4096, BlockMoveKeys.classicUsesLimit(2097152));
        assertEquals(4096, BlockMoveKeys.classicUsesLimit(2483766));
        assertEquals(4096, BlockMoveKeys.classicUsesLimit(4194303));
        assertEquals(8192, BlockMoveKeys.classicUsesLimit(4194304));
        assertTrue("the test node: 1001 uses", BlockMoveKeys.samePhraseSafe(1001, 1 + BlockMoveKeys.SAME_PHRASE_MARGIN, 2483766));
        assertTrue(BlockMoveKeys.samePhraseSafe(4095, 0, 2483766));
        assertFalse("4096 uses: top-level key 1 is next, and block mode signs with it", BlockMoveKeys.samePhraseSafe(4096, 0, 2483766));
        assertFalse("the sweep would cross it", BlockMoveKeys.samePhraseSafe(4000, 96, 2483766));
        assertTrue(BlockMoveKeys.samePhraseSafe(4000, 95, 2483766));
        assertFalse(BlockMoveKeys.samePhraseSafe(20000, 0, 2483766));
        assertTrue("past block 4,194,304 block mode has moved on to top-level key 2", BlockMoveKeys.samePhraseSafe(5000, 0, 4194304));
        assertFalse(BlockMoveKeys.samePhraseSafe(0, 0, 2097151));
        assertFalse("unknown uses", BlockMoveKeys.samePhraseSafe(-1, 0, 2483766));
        assertFalse("unknown tip", BlockMoveKeys.samePhraseSafe(0, 0, 0));
    }

    @Test public void theBusiestKeyIsReadFromTheNodeOrNotAtAll() throws Exception {
        assertEquals(1001, BlockMoveKeys.maxUses(new JSONArray("[{\"uses\":3},{\"uses\":1001},{\"uses\":\"7\"}]")));
        assertEquals(0, BlockMoveKeys.maxUses(new JSONArray("[{\"uses\":0}]")));
        assertEquals(-1, BlockMoveKeys.maxUses(null));
        assertEquals(-1, BlockMoveKeys.maxUses(new JSONArray()));
        assertEquals("a key with no figure", -1, BlockMoveKeys.maxUses(new JSONArray("[{\"uses\":3},{\"publickey\":\"0x01\"}]")));
        assertEquals(-1, BlockMoveKeys.maxUses(new JSONArray("[{\"uses\":\"many\"}]")));
        assertEquals(-1, BlockMoveKeys.maxUses(new JSONArray("[{\"uses\":-4}]")));
        assertEquals(-1, BlockMoveKeys.maxUses(new JSONArray("[{\"uses\":1.5}]")));
    }
}
