package com.eurobuddha.minimacore.integrated;

import static org.junit.Assert.*;

import android.app.Application;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** 2.2.142 (scripts/adapt-pandamonium-mxusd-names.py): every bundled app names the Minima dollar token MxUSD by its id -
 *  History, minimaWallet, UTXO Wallet, Vestr, NFT Wallet and Explorer were showing the node's on-chain "USDT". */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class HostAppsMxUsdNameTest {
    private static final String MXUSD = "0x7D39745FBD29049BE29850B55A18BF550E4D442F930F86266E34193D89042A90";
    private static final String OTHER = "0x1111111111111111111111111111111111111111111111111111111111111111";

    private static JSONObject usdt() throws Exception {
        return new JSONObject().put("name", new JSONObject().put("name", "USDT").put("ticker", "USDT"));
    }

    @Test public void tokenMetaInEveryApp() throws Exception {
        assertEquals("MxUSD", com.eurobuddha.history.TokenMeta.parse(usdt(), MXUSD).name);
        assertEquals("MxUSD", com.eurobuddha.wallet.TokenMeta.parse(usdt(), MXUSD).name);
        assertEquals("MxUSD", com.eurobuddha.wallet.TokenMeta.parse(usdt(), MXUSD).ticker);
        com.eurobuddha.utxo.TokenMeta u = com.eurobuddha.utxo.TokenMeta.parse(usdt(), MXUSD);
        assertEquals("MxUSD", u.name); assertEquals("MxUSD", u.ticker); assertTrue(u.nameProvided);
        assertEquals("MxUSD", com.eurobuddha.vestr.TokenMeta.parse(usdt(), MXUSD).name);
        com.eurobuddha.nftwallet.TokenMeta n = com.eurobuddha.nftwallet.TokenMeta.parse(usdt(), MXUSD);
        assertEquals("MxUSD", n.name); assertTrue(n.nameProvided);
    }

    @Test public void tokenNameHelpersInEveryApp() throws Exception {
        assertEquals("MxUSD", com.eurobuddha.history.Util.tokenName(usdt(), MXUSD));
        assertEquals("MxUSD", com.eurobuddha.history.Util.tokenName("USDT", MXUSD));   // History's stored rows
        assertEquals("MxUSD", com.eurobuddha.wallet.Util.tokenName(usdt(), MXUSD));
        assertEquals("MxUSD", com.eurobuddha.utxo.Util.tokenName(usdt(), MXUSD));
        assertTrue(com.eurobuddha.utxo.Util.tokenNameProvided(null, MXUSD));
        assertEquals("MxUSD", com.eurobuddha.vestr.Util.tokenName(usdt(), MXUSD));
        assertEquals("MxUSD", com.eurobuddha.nftwallet.Util.tokenName(usdt(), MXUSD));
        JSONObject coin = new JSONObject().put("tokenid", MXUSD).put("token", usdt());
        assertEquals("MxUSD", com.eurobuddha.blockexplorer.Util.tokenLabel(coin));
    }

    /** 2.2.143: a look-alike shows its whole id in every app, never a bare "USDT" / "MxUSD". */
    @Test public void anotherTokenCallingItselfTheDollarShowsItsWholeId() throws Exception {
        JSONObject mx = new JSONObject().put("name", "MxUSD");
        for (com.eurobuddha.history.TokenMeta m : new com.eurobuddha.history.TokenMeta[]{
                com.eurobuddha.history.TokenMeta.parse(usdt(), OTHER), com.eurobuddha.history.TokenMeta.parse(mx, OTHER)}) {
            assertEquals(OTHER, m.name); assertEquals("", m.ticker);
        }
        assertEquals(OTHER, com.eurobuddha.history.Util.tokenName("USDT", OTHER));
        assertEquals(OTHER, com.eurobuddha.wallet.TokenMeta.parse(usdt(), OTHER).name);
        assertEquals(OTHER, com.eurobuddha.wallet.Util.tokenName(mx, OTHER));
        assertEquals(OTHER, com.eurobuddha.utxo.TokenMeta.parse(usdt(), OTHER).name);
        assertEquals(OTHER, com.eurobuddha.utxo.Util.tokenName(usdt(), OTHER));
        assertEquals(OTHER, com.eurobuddha.vestr.TokenMeta.parse(usdt(), OTHER).name);
        assertEquals(OTHER, com.eurobuddha.vestr.Util.tokenName(usdt(), OTHER));
        assertEquals(OTHER, com.eurobuddha.nftwallet.TokenMeta.parse(usdt(), OTHER).name);
        assertEquals(OTHER, com.eurobuddha.nftwallet.Util.tokenName(usdt(), OTHER));
        assertEquals(OTHER, com.eurobuddha.blockexplorer.Util.tokenLabel(new JSONObject().put("tokenid", OTHER).put("token", usdt())));
    }

    /** 2.2.144: the final review's LooksLikeDollar vectors through every app's name sources. */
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

    @Test public void everyDisguiseShowsTheWholeIdInEveryApp() throws Exception {
        assertEquals(43, CAUGHT.length);
        for (String d : CAUGHT) {
            JSONObject t = new JSONObject().put("name", d);
            assertEquals(d, OTHER, com.eurobuddha.history.TokenMeta.parse(t, OTHER).name);
            assertEquals(d, OTHER, com.eurobuddha.wallet.TokenMeta.parse(t, OTHER).name);
            assertEquals(d, OTHER, com.eurobuddha.wallet.Util.tokenName(t, OTHER));
            assertEquals(d, OTHER, com.eurobuddha.utxo.TokenMeta.parse(t, OTHER).name);
            assertEquals(d, OTHER, com.eurobuddha.utxo.Util.tokenName(t, OTHER));
            assertEquals(d, OTHER, com.eurobuddha.vestr.TokenMeta.parse(t, OTHER).name);
            assertEquals(d, OTHER, com.eurobuddha.vestr.Util.tokenName(t, OTHER));
            assertEquals(d, OTHER, com.eurobuddha.nftwallet.TokenMeta.parse(t, OTHER).name);
            assertEquals(d, OTHER, com.eurobuddha.nftwallet.Util.tokenName(t, OTHER));
            assertEquals(d, OTHER, com.eurobuddha.blockexplorer.Util.tokenLabel(new JSONObject().put("tokenid", OTHER).put("token", t)));
        }
    }

    @Test public void everyHonestNameIsKeptInEveryApp() throws Exception {
        assertEquals(19, KEPT.length);
        for (String k : KEPT) {
            if (k.trim().isEmpty()) continue;   // not a name
            JSONObject t = new JSONObject().put("name", k);
            assertEquals(k, k, com.eurobuddha.history.TokenMeta.parse(t, OTHER).name);
            assertEquals(k, k, com.eurobuddha.wallet.Util.tokenName(t, OTHER));
            assertEquals(k, k, com.eurobuddha.utxo.TokenMeta.parse(t, OTHER).name);
            assertEquals(k, k, com.eurobuddha.vestr.Util.tokenName(t, OTHER));
            assertEquals(k, k, com.eurobuddha.nftwallet.Util.tokenName(t, OTHER));
            assertEquals(k, k, com.eurobuddha.blockexplorer.Util.tokenLabel(new JSONObject().put("tokenid", OTHER).put("token", t)));
        }
    }

    @Test public void otherNamesAreUntouched() throws Exception {
        JSONObject gold = new JSONObject().put("name", new JSONObject().put("name", "Tether Gold").put("ticker", "XAUT"));
        assertEquals("Tether Gold", com.eurobuddha.wallet.Util.tokenName(gold, OTHER));
        assertEquals("XAUT", com.eurobuddha.utxo.TokenMeta.parse(gold, OTHER).ticker);
        assertEquals("Tether Gold", com.eurobuddha.blockexplorer.Util.tokenLabel(new JSONObject().put("tokenid", OTHER).put("token", gold)));
    }

    @Test public void utxoHistoryRowsStoredAsUsdtReadBackAsMxUsd() {
        com.eurobuddha.utxo.HistoryDb db = new com.eurobuddha.utxo.HistoryDb(RuntimeEnvironment.getApplication());
        com.eurobuddha.utxo.HistoryRow r = new com.eurobuddha.utxo.HistoryRow();
        r.internalid = "uw_test"; r.txnid = "uw_test"; r.status = "posted"; r.recipient = "Mx0"; r.amount = "1";
        r.tokenid = MXUSD; r.tokenName = "USDT"; r.ts = 1;
        assertTrue(db.insertPosting(r));
        assertEquals("MxUSD", db.list(10).get(0).tokenName);
        com.eurobuddha.utxo.HistoryRow other = new com.eurobuddha.utxo.HistoryRow();
        other.internalid = "uw_other"; other.txnid = "uw_other"; other.status = "posted"; other.recipient = "Mx0"; other.amount = "1";
        other.tokenid = OTHER; other.tokenName = "USDT"; other.ts = 2;
        assertTrue(db.insertPosting(other));
        assertEquals("a look-alike stored as USDT reads back as its whole id", OTHER, db.list(10).get(0).tokenName);
        db.close();
    }
}
