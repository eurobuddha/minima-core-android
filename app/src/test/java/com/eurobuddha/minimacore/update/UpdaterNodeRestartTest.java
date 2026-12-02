package com.eurobuddha.minimacore.update;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.AlarmManager;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Looper;

import com.eurobuddha.minimacore.main.SeedSyncActivity;
import com.eurobuddha.minimacore.service.Alarm;
import com.eurobuddha.minimacore.service.MinimaService;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlarmManager;

/** 2.2.142: the node an update stopped never stays off - not even when this process dies while Android's prompt is open -
 *  and is never started without a wallet or over an interrupted resync/restore. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class UpdaterNodeRestartTest {
    private Application app;

    @Before public void setUp() {
        app = RuntimeEnvironment.getApplication();
        while (shadowOf(app).getNextStartedService() != null) { /* drain */ }
    }

    private void prefs(boolean seed, boolean pending) {
        app.getSharedPreferences("main_prefs", Context.MODE_PRIVATE).edit().clear()
                .putBoolean("SEED_SET", seed).putBoolean(SeedSyncActivity.PREF_PENDING, pending).commit();
    }

    /** The restart runs on its own thread, then on the main looper. */
    private Intent startedWithin(long ms) throws InterruptedException {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle();
            Intent i = shadowOf(app).getNextStartedService();
            if (i != null) return i;
            Thread.sleep(20);
        }
        return null;
    }

    @Test public void restartAlarmOutlivesTheProcess() {
        long before = System.currentTimeMillis();
        Updater.armRestartAlarm(app);
        ShadowAlarmManager alarms = shadowOf((AlarmManager) app.getSystemService(Context.ALARM_SERVICE));
        ShadowAlarmManager.ScheduledAlarm next = alarms.getNextScheduledAlarm();
        assertNotNull(next);
        long due = Installer.TIMEOUT_MS + 60_000;
        assertTrue(next.triggerAtTime >= before + due && next.triggerAtTime <= System.currentTimeMillis() + due);
        Intent fired = shadowOf(next.operation).getSavedIntent();
        assertEquals(Alarm.class.getName(), fired.getComponent().getClassName());
    }

    @Test public void aDeclineSeenByALaterProcessStartsTheNode() throws Exception {
        prefs(true, false);
        assertTrue(MinimaService.isShutdownComplete());   // no node running in this process
        Updater.installFinished(app, 4242, "Install cancelled.");   // a session this process never knew
        Intent started = startedWithin(3000);
        assertNotNull(started);
        assertEquals(MinimaService.class.getName(), started.getComponent().getClassName());
    }

    /** 2.2.143: a stale result while this process holds the node for a CURRENT install leaves the restart to that install. */
    @Test public void aStaleResultNeverRestartsBehindACurrentInstall() throws Exception {
        prefs(true, false);
        java.lang.reflect.Field f = Updater.class.getDeclaredField("state");
        f.setAccessible(true);
        UpdateState state = (UpdateState) f.get(null);
        state.nodeStopped = true;
        try {
            Updater.installFinished(app, 4245, "Install cancelled.");
            assertNull(startedWithin(500));
        } finally { state.nodeStopped = false; }
    }

    @Test public void aStaleSuccessStartsNothing() throws Exception {
        prefs(true, false);
        Updater.installFinished(app, 4243, null);
        assertNull(startedWithin(300));
    }

    @Test public void neverOverAnInterruptedResyncOrRestore() throws Exception {
        prefs(true, true);
        Updater.installFinished(app, 4244, "Install cancelled.");
        assertNull(startedWithin(500));
        Updater.restartNode(app);
        assertNull(startedWithin(500));
    }

    @Test public void neverWithoutAWallet() throws Exception {
        prefs(false, false);
        Updater.restartNode(app);
        assertNull(startedWithin(500));
    }
}
