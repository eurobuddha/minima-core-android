package com.eurobuddha.minimacore.integrated;

import static org.junit.Assert.*;

import java.util.HashMap;
import java.util.Map;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** 2.2.141: Dexicon's open-positions line in the restart confirm goes through Dexicon's own dictionary, piece by piece. */
@RunWith(RobolectricTestRunner.class)   // PandamoniumHooks' static colours need Android
@Config(sdk = 34, application = android.app.Application.class)
public class UpdateInFlightDexiconTest {
    private static final Map<String, String> RU = new HashMap<>();
    static {
        RU.put(" swaps in flight", " обменов в процессе");
        RU.put(" pool you own", " ваш пул");
        RU.put("orders unreadable", "ордера нечитаемы");
    }

    @Test public void countedAndWholePiecesAreTranslated() {
        assertEquals("2 обменов в процессе, 1 ваш пул, ордера нечитаемы",
                PandamoniumHooks.localiseDexicon("2 swaps in flight, 1 pool you own, orders unreadable", RU::get));
    }

    @Test public void unknownPiecesStayEnglishAndEnglishIsUntouched() {
        assertEquals("2 обменов в процессе, a pool payout to collect",
                PandamoniumHooks.localiseDexicon("2 swaps in flight, a pool payout to collect", RU::get));
        String en = "3 live orders, 1 closed pool not yet proven empty";
        assertEquals(en, PandamoniumHooks.localiseDexicon(en, english -> null));
    }

    @Test public void theRealDictionaryCoversEveryCountedPiece() throws Exception {
        // the pieces LegacyPositions.scan writes, against the shipped ru/uk/zh-Hans dictionaries
        String[] pieces = {" swap in flight", " swaps in flight", " live order", " live orders", " pool you own",
                " pools you own", " closed pool not yet proven empty", " closed pools not yet proven empty",
                "swap history unreadable", "orders unreadable", "pools unreadable", "pool work unreadable"};
        for (String lang : new String[]{"ru", "uk", "zh-Hans"}) {
            java.nio.file.Path p = java.nio.file.Paths.get("src/pandamonium/assets/dexicon-l10n/" + lang + ".json");
            org.json.JSONObject dict = new org.json.JSONObject(new String(java.nio.file.Files.readAllBytes(p), "UTF-8"));
            for (String piece : pieces) assertTrue(lang + ": " + piece, dict.optString(piece, "").length() > 0);
        }
    }
}
