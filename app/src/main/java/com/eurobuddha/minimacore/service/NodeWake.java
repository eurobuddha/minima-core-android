package com.eurobuddha.minimacore.service;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.PowerManager;
import android.os.SystemClock;

import org.minima.utils.MinimaLogger;

/**
 * The node's CPU wakelock (battery step 6, 2026-10-26). It used to be held for the life of the
 * service. Now it is held whenever {@link BatteryPolicy#nodeAwake()} says so; otherwise the CPU may
 * sleep, and an idle-allowed alarm opens a short catch-up window every 10 min (Saver: 20 min) so the
 * node still syncs blocks. Mining (an own transaction or a pulse) always holds its own lock until
 * the node reports it finished, so a transaction the user sent is never left half-mined.
 */
final class NodeWake implements BatteryPolicy.Listener {

    static final String ACTION_WINDOW = "com.eurobuddha.minimacore.NODE_WAKE_WINDOW";
    static final long WINDOW_MS = 60_000;
    /** Safety cap: a lost "mining finished" event must not pin the CPU forever. */
    static final long MINING_MAX_MS = 10 * 60_000;

    private final Context mCtx;
    private final PowerManager.WakeLock mLock, mWindow, mMining;
    private final PendingIntent mWindowIntent;
    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            mWindow.acquire(WINDOW_MS);
            MinimaLogger.log("NODEWAKE catch-up window " + (WINDOW_MS / 1000) + "s");
            apply();
            if (com.eurobuddha.minimacore.BuildConfig.PANDAMINIMA) windowOpened();
        }
    };

    // ---- 2.2.183 (PandaMinima): a window does its job before the phone sleeps again ---------------------------
    /** A tip block this recent means the node caught up (blocks are ~50 s apart). */
    static final long FRESH_MS = 3 * 60_000;
    /** Extra windows in a row: at most 4 more minutes awake when the node cannot catch up (no network). */
    static final int MAX_EXTENSIONS = 4;
    private final android.os.Handler mUi = new android.os.Handler(android.os.Looper.getMainLooper());
    private volatile long mTipMillis;
    private int mExtensions;
    private final Runnable mWindowCheck = this::windowCheck;

    /** From the node's NEWBLOCK event: the block's own time. */
    void block(long zBlockMillis) { if (zBlockMillis > mTipMillis) mTipMillis = zBlockMillis; }

    /** The window stays open while the tip is stale, up to the cap. */
    static boolean extend(long zNow, long zTipMillis, int zExtensions, boolean zNodeAwake) {
        return !zNodeAwake && zExtensions < MAX_EXTENSIONS && zNow - zTipMillis > FRESH_MS;
    }

    private void windowOpened() {
        mExtensions = 0;
        // Chat waits on a 5-minute timer that does not count sleep: a window delivers what the sidecar already holds.
        com.eurobuddha.minimacore.chat.ChatDrainer.poke();
        mUi.removeCallbacks(mWindowCheck);
        mUi.postDelayed(mWindowCheck, WINDOW_MS - 5_000);
    }

    private void windowCheck() {
        if (!extend(System.currentTimeMillis(), mTipMillis, mExtensions, BatteryPolicy.nodeAwake())) return;
        mExtensions++;
        mWindow.acquire(WINDOW_MS);
        MinimaLogger.log("NODEWAKE window extended " + mExtensions + "/" + MAX_EXTENSIONS + ": the tip is not fresh yet");
        mUi.postDelayed(mWindowCheck, WINDOW_MS - 5_000);
    }

    NodeWake(Context zCtx) {
        mCtx = zCtx;
        PowerManager pm = (PowerManager) zCtx.getSystemService(Context.POWER_SERVICE);
        mLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Minima::MiniPower");
        mWindow = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Minima::Window");
        mMining = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Minima::Mining");
        mLock.setReferenceCounted(false);
        mWindow.setReferenceCounted(false);
        mMining.setReferenceCounted(false);
        mWindowIntent = PendingIntent.getBroadcast(zCtx, 7, new Intent(ACTION_WINDOW).setPackage(zCtx.getPackageName()),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    void start() {
        mCtx.registerReceiver(mReceiver, new IntentFilter(ACTION_WINDOW), Context.RECEIVER_NOT_EXPORTED);
        BatteryPolicy.addListener(this);
        apply();
    }

    void stop() {
        BatteryPolicy.removeListener(this);
        try { mCtx.unregisterReceiver(mReceiver); } catch (Exception ignored) { }
        mUi.removeCallbacks(mWindowCheck);
        alarms().cancel(mWindowIntent);
        if (mLock.isHeld()) mLock.release();
        if (mWindow.isHeld()) mWindow.release();
        if (mMining.isHeld()) mMining.release();
    }

    /** 2.2.212: the node is saving and stopping. The policy lock (untimed) gives way to a capped one for the save; no
     *  more windows are scheduled. {@link #stop} still releases everything when the teardown finishes. */
    static final long SHUTDOWN_MAX_MS = 3 * 60_000;
    synchronized void shuttingDown() {
        BatteryPolicy.removeListener(this);
        mUi.removeCallbacks(mWindowCheck);
        alarms().cancel(mWindowIntent);
        mWindow.acquire(SHUTDOWN_MAX_MS);
        if (mLock.isHeld()) mLock.release();
    }

    /** From the node's MINING event. */
    void mining(boolean zStarting) {
        if (zStarting) mMining.acquire(MINING_MAX_MS);
        else if (mMining.isHeld()) mMining.release();
    }

    @Override public void onBatteryPolicyChanged() { apply(); }

    private synchronized void apply() {
        boolean want = BatteryPolicy.nodeAwake();
        if (want && !mLock.isHeld()) {
            mLock.acquire();
            alarms().cancel(mWindowIntent);
            MinimaLogger.log("NODEWAKE held");
        } else if (!want) {
            if (mLock.isHeld()) {
                mLock.release();
                MinimaLogger.log("NODEWAKE released, window every " + (BatteryPolicy.nodeWindowEveryMs() / 60_000) + " min");
            }
            alarms().setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + BatteryPolicy.nodeWindowEveryMs(), mWindowIntent);
        }
    }

    private AlarmManager alarms() { return (AlarmManager) mCtx.getSystemService(Context.ALARM_SERVICE); }
}
