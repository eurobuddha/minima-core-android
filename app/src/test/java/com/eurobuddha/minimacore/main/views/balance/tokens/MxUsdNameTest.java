package com.eurobuddha.minimacore.main.views.balance.tokens;

import static org.junit.Assert.*;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.minima.utils.json.JSONObject;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** 2.2.142: the host wallet (balances, coins dialog, Send) names the Minima dollar token MxUSD by its id, whatever the
 *  node calls it on chain ("USDT"); any other token keeps its own name, even one that calls itself USDT. */
@RunWith(RobolectricTestRunner.class)   // IconResolver uses android.util.Base64
@Config(sdk = 34, application = android.app.Application.class)
public class MxUsdNameTest {
    private static final String MXUSD = "0x7D39745FBD29049BE29850B55A18BF550E4D442F930F86266E34193D89042A90";
    private static final String OTHER = "0x1111111111111111111111111111111111111111111111111111111111111111";

    private static JSONObject onChainUsdt() {
        JSONObject name = new JSONObject();
        name.put("name", "USDT"); name.put("ticker", "USDT");
        JSONObject token = new JSONObject();
        token.put("name", name);
        return token;
    }

    @Test public void dollarTokenIsMxUsdById() {
        TokenMeta m = TokenMeta.parse(onChainUsdt(), MXUSD);
        assertEquals("MxUSD", m.name);
        assertEquals("MxUSD", m.ticker);
        assertTrue(m.nameProvided);
        assertEquals("MxUSD", TokenMeta.parse("USDT", MXUSD).name);                 // plain-string name
        assertEquals("MxUSD", TokenMeta.parse(onChainUsdt(), MXUSD.toLowerCase()).name);
        assertEquals("MxUSD", TokenMeta.parse(null, MXUSD).name);                   // no token details at all
    }

    @Test public void balanceRowsAndSendListUseIt() {
        JSONObject row = new JSONObject();
        row.put("tokenid", MXUSD); row.put("token", onChainUsdt());
        assertEquals("MxUSD", com.eurobuddha.minimacore.utils.TokenUtils.getTokenName(row));
        assertEquals("MxUSD", com.eurobuddha.minimacore.utils.TokenUtils.getTokenDisplayName(row).toString());
    }

    /** 2.2.143: a look-alike is shown by its whole id, never as a bare dollar name (Dexicon's Pool.notTheDollar). */
    @Test public void anotherTokenCallingItselfTheDollarShowsItsWholeId() {
        TokenMeta m = TokenMeta.parse(onChainUsdt(), OTHER);
        assertEquals(OTHER, m.name);
        assertEquals("", m.ticker);
        for (String lookAlike : new String[]{"MxUSD", "mxusdt", "USD", " usdt "})
            assertEquals(lookAlike, OTHER, TokenMeta.parse(lookAlike, OTHER).name);
        JSONObject row = new JSONObject();
        row.put("tokenid", OTHER); row.put("token", "MxUSD");
        assertEquals(OTHER, com.eurobuddha.minimacore.utils.TokenUtils.getTokenName(row));
    }

    /** 2.2.144: homoglyphs and invisible characters cannot pass for the dollar token either. */
    static final String[] DISGUISED = {
        "\u041CxUSD",        // Cyrillic Em
        "USD\u0422",         // Cyrillic Te
        "\u200BUSDT",        // zero-width space
        "U S D T",
        "\uFF35\uFF33\uFF24\uFF34",   // fullwidth (NFKC)
        "m\u0425usdt",       // Cyrillic Ha
        "U\u2800SDT"         // braille blank (as Dexicon 0.3.86 strips it)
    };

    @Test public void disguisedDollarNamesShowTheWholeId() {
        for (String d : DISGUISED) assertEquals(d, OTHER, TokenMeta.parse(d, OTHER).name);
        JSONObject name = new JSONObject();
        name.put("name", "Stable"); name.put("ticker", "\u0055SD\u0422");
        JSONObject token = new JSONObject();
        token.put("name", name);
        assertEquals("a disguised ticker is dropped", "", TokenMeta.parse(token, OTHER).ticker);
        assertEquals("MxUSD", TokenMeta.parse("\u041CxUSD", MXUSD).name);   // the real one is decided by id
    }

    @Test public void honestNamesStay() {
        assertEquals("USD Coin", TokenMeta.parse("USD Coin", OTHER).name);
        assertEquals("Tether Gold", TokenMeta.parse("Tether Gold", OTHER).name);
        // fold-table guard: LooksLikeDollarTest.foldTablesLineUp
    }

    @Test public void otherNamesAreUntouched() {
        JSONObject name = new JSONObject();
        name.put("name", "Tether Gold"); name.put("ticker", "USDT");
        JSONObject token = new JSONObject();
        token.put("name", name);
        TokenMeta m = TokenMeta.parse(token, OTHER);
        assertEquals("Tether Gold", m.name);
        assertEquals("a dollar-looking ticker is dropped, the honest name stays", "", m.ticker);
        assertEquals("USDT Bridge", TokenMeta.parse("USDT Bridge", OTHER).name);
        assertEquals("Minima", TokenMeta.parse(null, "0x00").name);
    }

    // ---- 2.2.144: the final review's LooksLikeDollar vectors (main() of the reviewer's file, unchanged) ----
    static final String[] CAUGHT = {
        "USDT",
        "usdt ",
        "USD",
        "MxUSD",
        "mxUSDT",
        "MXUSDT",
        "Usd",
        "\u041CxUSD",
        "USD\u0422",
        "U\u0405DT",
        "u\u0455dt",
        "\u039CxUSD",
        "m\u0425usdt",
        "\u200BUSDT",
        "US\u00ADDT",
        "US\u2060DT",
        "US\u180EDT",
        "U S D T",
        "USD\u00A0T",
        "US\u3000DT",
        "\uFF35\uFF33\uFF24\uFF34",
        "\uD835\uDC14\uD835\uDC12\uD835\uDC03\uD835\uDC13",
        "\u24CA\u24C8\u24B9\u24C9",
        "\uA4F4\uA4E2\uA4D3\uA4D4",
        "\uA4DFx\uA4F4\uA4E2\uA4D3",
        "U\u13DA\u13A0\u13A2",
        "\u054DSDT",
        "\u057Dsdt",
        "U\u054FDT",
        "US\u0500T",
        "us\u0501t",
        "\u1D1C\uA731\u1D05\u1D1B",
        "\u144CS\u15EAT",
        "M\u166DUSD",
        "US\u034FDT",
        "USD\uFE0FT",
        "USD\uDB40\uDD00T",
        "USD\uFFA0T",
        "USD\u3164T",
        "US\u115FDT",
        "USD\u2800T",
        "U\u0301SDT",
        "\uDB40\uDC55\uDB40\uDC53USDT",
    };
    static final String[] KEPT = {
        "USD Coin",
        "USDC",
        "Tether USD",
        "Tether Gold",
        "USDT0",
        "XUSD",
        "TUSD",
        "sUSD",
        "USDe",
        "USDS",
        "DAI",
        "Gold",
        "musdt",
        "MINIMA",
        "Minima",
        "\u0420\u0443\u0431\u043B\u044C",
        "\u6BD4\u7279\u5E01",
        "",
        " ",
    };

    @Test public void foldTablesLineUp() throws Exception {
        java.lang.reflect.Field from = TokenMeta.class.getDeclaredField("FOLD_FROM"), to = TokenMeta.class.getDeclaredField("FOLD_TO");
        from.setAccessible(true); to.setAccessible(true);
        assertEquals(((String) from.get(null)).length(), ((String) to.get(null)).length());
        assertEquals(57, ((String) from.get(null)).length());   // the reviewer's tables as written (57 pairs)
    }

    @Test public void everyDisguiseIsCaught() {
        assertEquals(43, CAUGHT.length);
        for (String s : CAUGHT) assertTrue(s, TokenMeta.looksLikeDollar(s));
    }

    @Test public void everyHonestNameIsKept() {
        assertEquals(19, KEPT.length);
        for (String s : KEPT) assertFalse(s, TokenMeta.looksLikeDollar(s));
    }

    @Test public void aCaughtNameOnAnotherTokenShowsItsWholeId() {
        for (String s : CAUGHT) assertEquals(s, OTHER, TokenMeta.parse(s, OTHER).name);
        for (String s : KEPT) if (!s.trim().isEmpty()) assertEquals(s, s, TokenMeta.parse(s, OTHER).name);
    }
}
