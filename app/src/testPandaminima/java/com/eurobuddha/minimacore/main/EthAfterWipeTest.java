package com.eurobuddha.minimacore.main;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

/** 2.2.230 (owner decision): after a wipe the ETH Wallet follows the new wallet's seed; an imported key is kept, unused. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class EthAfterWipeTest {

    @Test public void anImportedEthWalletFollowsTheNewSeedAndItsKeyIsKept() {
        Context c = RuntimeEnvironment.getApplication();
        c.getSharedPreferences("ethwallet", Context.MODE_PRIVATE).edit().putString("source", "import").commit();
        SharedPreferences vault = c.getSharedPreferences("ethwallet_secure", Context.MODE_PRIVATE);
        vault.edit().putString("fixture", "kept").commit();   // stands in for the encrypted imported key

        MainActivity.ethFollowsNewSeed(c);

        assertEquals("node", c.getSharedPreferences("ethwallet", Context.MODE_PRIVATE).getString("source", null));
        assertEquals("kept", vault.getString("fixture", null));
    }

    @Test public void aNodeOrUnchosenSourceIsLeftAsItIs() {
        Context c = RuntimeEnvironment.getApplication();
        SharedPreferences eth = c.getSharedPreferences("ethwallet", Context.MODE_PRIVATE);
        eth.edit().clear().commit();
        MainActivity.ethFollowsNewSeed(c);
        assertNull(eth.getString("source", null));   // the first-open source picker still asks
        eth.edit().putString("source", "node").commit();
        MainActivity.ethFollowsNewSeed(c);
        assertEquals("node", eth.getString("source", null));
    }
}
