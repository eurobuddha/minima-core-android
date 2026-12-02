package com.eurobuddha.minimacore.integrated;

import static org.junit.Assert.*;

import android.content.res.Resources;

import java.util.HashMap;
import java.util.Map;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** 2.2.141/2.2.142: Dexicon's open-positions line in the restart confirm is in the user's language - counted pieces with
 *  the right plural form (ru/uk have three), the rest through Dexicon's own dictionary. */
@RunWith(RobolectricTestRunner.class)   // PandamoniumHooks' static colours need Android
@Config(sdk = 34, application = android.app.Application.class)
public class UpdateInFlightDexiconTest {
    private static final Map<String, String> RU = new HashMap<>();
    static { RU.put("orders unreadable", "ордера нечитаемы"); RU.put(" swaps in flight", " обменов в процессе"); }

    @Test public void countedPiecesGoThroughPluralsTheRestThroughTheDictionary() {
        assertEquals("P0:2, P2:1, ордера нечитаемы, a pool payout to collect",
                PandamoniumHooks.localiseDexicon("2 swaps in flight, 1 pool you own, orders unreadable, a pool payout to collect",
                        RU::get, (kind, n) -> "P" + kind + ":" + n));
        assertEquals("P1:3, P3:1", PandamoniumHooks.localiseDexicon("3 live orders, 1 closed pool not yet proven empty",
                english -> null, (kind, n) -> "P" + kind + ":" + n));
    }

    @Test public void everyCountedPieceLegacyPositionsWritesHasAPlural() {
        assertEquals(PandamoniumHooks.DEXICON_COUNTED.length, PandamoniumHooks.DEXICON_PLURALS.length);
        for (String[] forms : PandamoniumHooks.DEXICON_COUNTED)
            for (String form : forms)
                assertFalse(form, PandamoniumHooks.localiseDexicon("7" + form, e -> null, (k, n) -> "X").contains(form));
    }

    @Test @Config(qualifiers = "ru") public void russianFormsFollowTheCount() {
        Resources r = RuntimeEnvironment.getApplication().getResources();
        int swaps = com.eurobuddha.minimacore.i18n.R.plurals.l10n_update_dexicon_swaps;
        assertEquals("1 обмен в процессе", r.getQuantityString(swaps, 1, 1));
        assertEquals("2 обмена в процессе", r.getQuantityString(swaps, 2, 2));
        assertEquals("5 обменов в процессе", r.getQuantityString(swaps, 5, 5));
        assertEquals("21 обмен в процессе", r.getQuantityString(swaps, 21, 21));
    }

    @Test @Config(qualifiers = "uk") public void ukrainianFormsFollowTheCount() {
        Resources r = RuntimeEnvironment.getApplication().getResources();
        int pools = com.eurobuddha.minimacore.i18n.R.plurals.l10n_update_dexicon_pools;
        assertEquals("1 ваш пул", r.getQuantityString(pools, 1, 1));
        assertEquals("3 ваші пули", r.getQuantityString(pools, 3, 3));
        assertEquals("11 ваших пулів", r.getQuantityString(pools, 11, 11));
    }

    @Test public void theRealDictionaryCoversEveryUncountedPiece() throws Exception {
        String[] pieces = {"swap history unreadable", "orders unreadable", "pools unreadable", "pool work unreadable"};
        for (String lang : new String[]{"ru", "uk", "zh-Hans"}) {
            java.nio.file.Path p = java.nio.file.Paths.get("src/pandamonium/assets/dexicon-l10n/" + lang + ".json");
            org.json.JSONObject dict = new org.json.JSONObject(new String(java.nio.file.Files.readAllBytes(p), "UTF-8"));
            for (String piece : pieces) assertTrue(lang + ": " + piece, dict.optString(piece, "").length() > 0);
        }
    }
}
