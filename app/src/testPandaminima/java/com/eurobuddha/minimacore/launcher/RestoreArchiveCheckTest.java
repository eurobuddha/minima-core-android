package com.eurobuddha.minimacore.launcher;

import com.eurobuddha.keyreuses.KeyAudit;
import com.eurobuddha.keyreuses.MinimaAddress;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.minima.objects.base.MiniData;
import static org.junit.Assert.*;

/** 2.2.160: the restore check derives exactly what KeyUses and the node derive, and only ever raises key uses. */
public class RestoreArchiveCheckTest {
    @Test public void derivationMatchesTheKeyUsesGoldenVectors() throws Exception {
        String json = new String(getClass().getResourceAsStream("/keyuses-derive-vectors.json").readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8);
        JSONArray vectors = new JSONObject(json).getJSONArray("vectors");
        assertTrue(vectors.length() > 0);
        for (int i = 0; i < vectors.length(); i++) {
            JSONObject v = vectors.getJSONObject(i);
            String pk = RestoreArchiveCheck.publicKey(new MiniData(v.getString("baseseed")), v.getInt("index"), v.getInt("keysPerLevel"));
            assertEquals(v.getString("publickey"), pk);
            MinimaAddress.Result a = MinimaAddress.fromPublicKey(pk);
            assertEquals(v.getString("address").toUpperCase(), a.hex.toUpperCase());
            assertEquals(v.getString("mx"), a.mx);
        }
    }

    /** The phrase as the node is handed it (-anyseed): any-phrase as typed, list words in Minima's cleaned form. */
    @Test public void phraseFormsGiveTheVectorKeys() throws Exception {
        String json = new String(getClass().getResourceAsStream("/keyuses-derive-vectors.json").readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8);
        JSONArray vectors = new JSONObject(json).getJSONArray("vectors");
        java.util.Map<String, List<KeyAudit.LocalKey>> cache = new java.util.HashMap<>();
        for (int i = 0; i < vectors.length(); i++) {
            JSONObject v = vectors.getJSONObject(i);
            String handed = v.getBoolean("anyphrase") ? v.getString("phrase")
                    : org.minima.utils.BIP39.cleanSeedPhrase(v.getString("phrase"));
            List<KeyAudit.LocalKey> keys = cache.computeIfAbsent(handed, RestoreArchiveCheck::keys);
            int at = v.getInt("keysPerLevel") == 64 ? v.getInt("index") : 64 + v.getInt("index");
            assertEquals(v.getString("publickey"), keys.get(at).publicKey);
        }
    }

    @Test public void derivesAll96DistinctKeysInKeyUsesOrder() {
        List<KeyAudit.LocalKey> keys = RestoreArchiveCheck.keys("restore archive check fixture");
        assertEquals(96, keys.size());
        for (int i = 0; i < 64; i++) { assertEquals(64, keys.get(i).size); assertEquals(0, keys.get(i).uses); }
        for (int i = 64; i < 96; i++) { assertEquals(128, keys.get(i).size); assertEquals(0, keys.get(i).uses); }
    }

    @Test public void keyUsesAreRaisedNeverLowered() {
        assertEquals(1256, RestoreArchiveCheck.raisedFloor("10", 1256));
        assertEquals(5000, RestoreArchiveCheck.raisedFloor("5000", 1256));
        assertEquals(256, RestoreArchiveCheck.raisedFloor("", 256));
        assertEquals(256, RestoreArchiveCheck.raisedFloor("abc", 256));
    }
}
