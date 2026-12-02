package com.eurobuddha.minimacore.service;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.Context;
import android.content.Intent;

import com.eurobuddha.minimacore.main.SeedSyncActivity;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** 2.2.142: the hourly and one-shot alarms start the node only for a wallet and never over an interrupted resync/restore. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class AlarmStartGateTest {
    private Application app;

    @Before public void setUp() {
        app = RuntimeEnvironment.getApplication();
        while (shadowOf(app).getNextStartedService() != null) { /* drain */ }
    }

    private Intent fire(boolean seed, boolean pending) {
        app.getSharedPreferences("main_prefs", Context.MODE_PRIVATE).edit().clear()
                .putBoolean("SEED_SET", seed).putBoolean(SeedSyncActivity.PREF_PENDING, pending).commit();
        new Alarm().onReceive(app, new Intent(app, Alarm.class));
        return shadowOf(app).getNextStartedService();
    }

    @Test public void startsTheNodeForAWallet() {
        Intent started = fire(true, false);
        assertNotNull(started);
        assertEquals(MinimaService.class.getName(), started.getComponent().getClassName());
    }

    @Test public void neverOverAnInterruptedResyncOrRestore() { assertNull(fire(true, true)); }

    @Test public void neverWithoutAWallet() { assertNull(fire(false, false)); }

    /** 2.2.143: an update in this process holding the node stopped owns the restart; the alarm keeps out of it. */
    @Test public void neverWhileAnUpdateInThisProcessHoldsTheNode() throws Exception {
        java.lang.reflect.Field f = com.eurobuddha.minimacore.update.Updater.class.getDeclaredField("state");
        f.setAccessible(true);
        Object state = f.get(null);
        java.lang.reflect.Field stopped = state.getClass().getDeclaredField("nodeStopped");
        stopped.setAccessible(true);
        stopped.setBoolean(state, true);
        try { assertNull(fire(true, false)); }
        finally { stopped.setBoolean(state, false); }
        assertNotNull("released: the alarm starts it again", fire(true, false));
    }
}
