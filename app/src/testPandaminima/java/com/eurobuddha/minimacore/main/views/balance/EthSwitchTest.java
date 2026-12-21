package com.eurobuddha.minimacore.main.views.balance;

import android.content.SharedPreferences;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/** 2.2.161: the ETH page shows only a node-derived, well-formed pinned address; anything else asks to open the wallet. */
public class EthSwitchTest {
    private static SharedPreferences prefs(String source, String pinned) {
        SharedPreferences p = mock(SharedPreferences.class);
        when(p.getString("source", null)).thenReturn(source);
        when(p.getString("derivedAddr", null)).thenReturn(pinned);
        return p;
    }

    @Test public void showsTheNodeDerivedPinnedAddressInFull() {
        String a = "0x52908400098527886E0F7030069857D2E4169EE7";
        assertEquals(a, EthSwitch.shownAddress(prefs("node", a)));
    }

    @Test public void showsNothingForImportedOrUnsetOrMalformed() {
        String a = "0x52908400098527886E0F7030069857D2E4169EE7";
        assertNull(EthSwitch.shownAddress(prefs("import", a)));
        assertNull(EthSwitch.shownAddress(prefs(null, a)));
        assertNull(EthSwitch.shownAddress(prefs("node", null)));
        assertNull(EthSwitch.shownAddress(prefs("node", "0x1234")));
        assertNull(EthSwitch.shownAddress(prefs("node", a + "00")));
    }

    @Test public void anAddressPinnedBeforeTheWalletChangedIsNotShownUntilConfirmed() {
        String a = "0x52908400098527886E0F7030069857D2E4169EE7";
        SharedPreferences p = prefs("node", a);
        when(p.getBoolean(EthSwitch.UNCONFIRMED, false)).thenReturn(true);
        assertNull(EthSwitch.shownAddress(p));
    }
}
