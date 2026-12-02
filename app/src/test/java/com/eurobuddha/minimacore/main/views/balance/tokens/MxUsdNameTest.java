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

    @Test public void anotherTokenCalledUsdtKeepsItsName() {
        assertEquals("USDT", TokenMeta.parse(onChainUsdt(), OTHER).name);
        assertEquals("Minima", TokenMeta.parse(null, "0x00").name);
    }
}
