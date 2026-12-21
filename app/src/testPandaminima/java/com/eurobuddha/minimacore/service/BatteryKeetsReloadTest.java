package com.eurobuddha.minimacore.service;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

/** 2.2.220 (battery review #7): the battery screen's reload keeps the running node's Keets state. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class BatteryKeetsReloadTest {

    @Test public void aSavedButNotRestartedKeetsSwitchDoesNotChangeTheRunningNode() {
        Context c = RuntimeEnvironment.getApplication();
        SharedPreferences p = c.getSharedPreferences(BatteryPolicy.PREFS, Context.MODE_PRIVATE);
        p.edit().putBoolean(com.eurobuddha.minimacore.main.StartupMode.PREF_KEETS, true)
                .putString(BatteryPolicy.KEY_PROFILE, BatteryPolicy.Profile.BALANCED.name()).commit();
        BatteryPolicy.load(c);                                   // the service starts the node with keets on
        assertTrue(BatteryPolicy.keets());

        p.edit().putBoolean(com.eurobuddha.minimacore.main.StartupMode.PREF_KEETS, false)   // saved, not restarted
                .putString(BatteryPolicy.KEY_PROFILE, BatteryPolicy.Profile.SAVER.name()).commit();
        BatteryPolicy.loadChoices(c);                            // the battery screen opens
        assertTrue("running node's keets state kept", BatteryPolicy.keets());
        assertEquals("battery choice still re-read", BatteryPolicy.Profile.SAVER, BatteryPolicy.profile());

        BatteryPolicy.load(c);                                   // the node restarts
        assertFalse(BatteryPolicy.keets());
    }
}
