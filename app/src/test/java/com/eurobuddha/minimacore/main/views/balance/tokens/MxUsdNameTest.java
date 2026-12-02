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
}
