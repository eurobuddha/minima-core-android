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
}
