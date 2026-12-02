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

    @Test public void anotherTokenCalledUsdtKeepsItsName() throws Exception {
        assertEquals("USDT", com.eurobuddha.history.TokenMeta.parse(usdt(), OTHER).name);
        assertEquals("USDT", com.eurobuddha.wallet.Util.tokenName(usdt(), OTHER));
        assertEquals("USDT", com.eurobuddha.utxo.TokenMeta.parse(usdt(), OTHER).name);
        assertEquals("USDT", com.eurobuddha.blockexplorer.Util.tokenLabel(new JSONObject().put("tokenid", OTHER).put("token", usdt())));
    }

    @Test public void utxoHistoryRowsStoredAsUsdtReadBackAsMxUsd() {
        com.eurobuddha.utxo.HistoryDb db = new com.eurobuddha.utxo.HistoryDb(RuntimeEnvironment.getApplication());
        com.eurobuddha.utxo.HistoryRow r = new com.eurobuddha.utxo.HistoryRow();
        r.internalid = "uw_test"; r.txnid = "uw_test"; r.status = "posted"; r.recipient = "Mx0"; r.amount = "1";
        r.tokenid = MXUSD; r.tokenName = "USDT"; r.ts = 1;
        assertTrue(db.insertPosting(r));
        assertEquals("MxUSD", db.list(10).get(0).tokenName);
        db.close();
    }
}
