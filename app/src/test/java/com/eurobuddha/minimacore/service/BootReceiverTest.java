package com.eurobuddha.minimacore.service;

import static org.junit.Assert.*;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import com.eurobuddha.minimacore.main.SeedSyncActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** 2.2.141: boot and an update start the node only for a wallet, and never over an interrupted resync or restore. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class BootReceiverTest {
    private SharedPreferences prefs(boolean seed, boolean pending) {
        SharedPreferences p = RuntimeEnvironment.getApplication().getSharedPreferences("main_prefs", Context.MODE_PRIVATE);
        p.edit().clear().putBoolean("SEED_SET", seed).putBoolean(SeedSyncActivity.PREF_PENDING, pending).commit();
        return p;
    }

    @Test public void startsAfterBootOrUpdateForAWallet() {
        assertTrue(BootReceiver.shouldStart(Intent.ACTION_BOOT_COMPLETED, prefs(true, false)));
        assertTrue(BootReceiver.shouldStart(Intent.ACTION_MY_PACKAGE_REPLACED, prefs(true, false)));
    }

    @Test public void neverOverAnInterruptedResyncOrRestore() {
        assertFalse(BootReceiver.shouldStart(Intent.ACTION_BOOT_COMPLETED, prefs(true, true)));
        assertFalse(BootReceiver.shouldStart(Intent.ACTION_MY_PACKAGE_REPLACED, prefs(true, true)));
    }

    @Test public void neverWithoutAWalletOrForOtherActions() {
        assertFalse(BootReceiver.shouldStart(Intent.ACTION_MY_PACKAGE_REPLACED, prefs(false, false)));
        assertFalse(BootReceiver.shouldStart(Intent.ACTION_PACKAGE_REPLACED, prefs(true, false)));
        assertFalse(BootReceiver.shouldStart(null, prefs(true, false)));
    }
}
