package com.eurobuddha.minimacore.launcher;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import android.app.Application;
import android.content.ServiceConnection;

import java.lang.reflect.Field;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** 2.2.142: opening the app while an update holds the node stopped (its session with Android) says so, and never starts
 *  the node behind the install. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class StartServiceUpdateHoldTest {
    private static void hold(boolean on) throws Exception {
        Field f = com.eurobuddha.minimacore.update.Updater.class.getDeclaredField("state");
        f.setAccessible(true);
        Object state = f.get(null);
        Field stopped = state.getClass().getDeclaredField("nodeStopped");
        stopped.setAccessible(true);
        stopped.setBoolean(state, on);
    }

    @After public void release() throws Exception { hold(false); }

    @Test public void heldNodeIsNotStarted() throws Exception {
        hold(true);
        StartServiceActivity a = mock(StartServiceActivity.class, CALLS_REAL_METHODS);
        doNothing().when(a).showUpdateInProgress();
        a.startMinimaService();
        verify(a).showUpdateInProgress();
        verify(a, never()).startForegroundService(any());
        verify(a, never()).bindService(any(), any(ServiceConnection.class), anyInt());
    }

    @Test public void otherwiseTheNodeStarts() throws Exception {
        hold(false);
        StartServiceActivity a = mock(StartServiceActivity.class, CALLS_REAL_METHODS);
        doReturn("com.eurobuddha.minimacore").when(a).getPackageName();   // the service Intent's component
        doReturn(null).when(a).startForegroundService(any());
        doReturn(true).when(a).bindService(any(), any(ServiceConnection.class), anyInt());
        a.startMinimaService();
        verify(a).startForegroundService(any());
        verify(a, never()).showUpdateInProgress();
    }
}
