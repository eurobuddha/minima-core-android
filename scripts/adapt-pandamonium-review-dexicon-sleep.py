"""2.2.231 (battery review #5, owner decision 22 Dec 2026: "dexicon can sleep if idle (no pool or markets live)").
Dexicon's MakerService ran forever once Dexicon had been opened: a foreground service, a 10 s tick and a 15-min exact
alarm with a wake lock, even with nothing to trade or settle. In PandaMinima (IdleCheck.sSleepWhenIdle, set by the
host) it stops itself after 5 minutes in which, at every check, ALL of these hold:
  - Dexicon's screen is not on show (MainActivity.FOREGROUND false);
  - LegacyPositions.describeAny is null: no swap in flight (or an ERROR swap of the last 14 days whose Minima lock may
    still need its refund), no live order, no pool owned, no closed pool not yet proven empty, no pool work open;
  - no AtomiX market or OTC offer published (dexicon_doors auto_publish / otc_auto);
  - the market maker (ladder) is off;
  - no take of mine waiting for its reply, no fill still settling, no trade or wallet row that can still change;
  - no pool Re-publish queued.
Anything unreadable counts as busy. Opening Dexicon (onResume) starts it again; so do the boot receiver and a pool
stranding notification's Re-publish. Pandamonium and BlackBear unchanged (the flag stays false).
Runs last in adapt-pandamonium-direct.py.
"""
from pathlib import Path

IDLE = '''package com.eurobuddha.dexicon;

import android.content.Context;
import org.json.JSONObject;

/** 2.2.231 (PandaMinima): may Dexicon's background service sleep? See scripts/adapt-pandamonium-review-dexicon-sleep.py. */
public final class IdleCheck {
    private IdleCheck() {}

    /** Set by the PandaMinima host. Off: the service runs as before (Pandamonium, BlackBear). */
    public static volatile boolean sSleepWhenIdle;

    /** Null when nothing needs the service; otherwise why it must stay awake. Unreadable state is busy. */
    public static String busy(Context c, DexDb db) {
        try {
            if (MainActivity.FOREGROUND) return "Dexicon is open";
            String positions = com.eurobuddha.dexicon.account.LegacyPositions.describeAny(c);
            if (positions != null) return positions;
            android.content.SharedPreferences doors = c.getSharedPreferences("dexicon_doors", Context.MODE_PRIVATE);
            if (doors.getBoolean("auto_publish", false) || doors.getBoolean("otc_auto", false)) return "a market or OTC offer is published";
            if (com.eurobuddha.dexicon.maker.Ladder.Config.fromJson(db.meta(com.eurobuddha.dexicon.maker.LadderRunner.CONFIG, "")).enabled)
                return "the market maker is on";
            if (!db.pendings().isEmpty()) return "a take is waiting for its reply";
            for (JSONObject f : db.fills(200)) if ("settling".equals(f.optString("status"))) return "a fill is settling";
            long now = System.currentTimeMillis();
            for (JSONObject a : ActivityLog.list(db)) if (ActivityLog.watch(a, a.optLong("tip"), now)) return "a trade can still change";
            java.util.Set<String> republish = c.getSharedPreferences("dexicon_pool_republish", Context.MODE_PRIVATE).getStringSet("pending", null);
            if (republish != null && !republish.isEmpty()) return "a pool Re-publish is queued";
            return null;
        } catch (Throwable unreadable) {
            return "Dexicon's state could not be read";
        }
    }
}
'''

SERVICE = (
    ('''            if (!paired) {
                long now = System.currentTimeMillis();
                if (now - lastRegisterMs >= REREGISTER_GAP_MS) { lastRegisterMs = now; node.reRegister(); }
                return;
            }
''', '''            if (!paired) {
                long now = System.currentTimeMillis();
                if (now - lastRegisterMs >= REREGISTER_GAP_MS) { lastRegisterMs = now; node.reRegister(); }
                return;
            }
            if (com.eurobuddha.dexicon.IdleCheck.sSleepWhenIdle && maybeSleep()) return;   // 2.2.231: PandaMinima
'''),
    ('    static final String PREFS_REPUBLISH = "dexicon_pool_republish";\n',
     '''    // ---- 2.2.231 (PandaMinima): sleep while there is nothing to trade or settle ----
    static final long IDLE_CHECK_MS = 60_000, IDLE_SLEEP_AFTER_MS = 5 * 60_000;
    private long lastIdleCheckMs, idleSinceMs;

    /** Checked once a minute; sleeps once every check for 5 minutes found nothing (IdleCheck.busy null). */
    private boolean maybeSleep() {
        long now = System.currentTimeMillis();
        if (now - lastIdleCheckMs < IDLE_CHECK_MS) return false;
        lastIdleCheckMs = now;
        String busy = com.eurobuddha.dexicon.IdleCheck.busy(this, db);
        if (busy != null) { idleSinceMs = 0; return false; }
        if (idleSinceMs == 0) { idleSinceMs = now; return false; }
        if (now - idleSinceMs < IDLE_SLEEP_AFTER_MS) return false;
        log("idle: no pool, market, order, swap or settlement - sleeping until Dexicon is opened");
        started = false;
        h.removeCallbacksAndMessages(null);
        HeartbeatReceiver.cancel(this);
        try { if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE); else stopForeground(true); } catch (Exception ignored) {}
        stopSelf();
        return true;
    }

    static final String PREFS_REPUBLISH = "dexicon_pool_republish";
'''),
)

HEARTBEAT = ('    public static void schedule(Context ctx) {\n',
             '''    /** 2.2.231: the idle service stops its heartbeat; the next start schedules it again. */
    public static void cancel(Context ctx) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            PendingIntent pi = PendingIntent.getBroadcast(ctx, REQUEST_CODE, new Intent(ctx, HeartbeatReceiver.class),
                    PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
            if (am != null && pi != null) { am.cancel(pi); pi.cancel(); }
        } catch (Exception ignored) {}
    }

    public static void schedule(Context ctx) {
''')

RESUME = ('        FOREGROUND = true;\n',
          '''        FOREGROUND = true;
        // 2.2.231 (PandaMinima): the background service may have slept while Dexicon was closed - wake it with the screen.
        if (IdleCheck.sSleepWhenIdle) try { ContextCompat.startForegroundService(this, new Intent(this, MakerService.class)); } catch (Exception ignored) {}
''')


def edit(p, pairs):
    s = p.read_text()
    for old, new in pairs:
        assert s.count(old) == 1, ('Dexicon source drift', p.name, old[:60], s.count(old))
        s = s.replace(old, new)
    p.write_text(s)


def adapt(root):
    base = root/'dexicon/src/main/java/com/eurobuddha/dexicon'
    (base/'IdleCheck.java').write_text(IDLE)
    edit(base/'maker/MakerService.java', SERVICE)
    edit(base/'maker/HeartbeatReceiver.java', (HEARTBEAT,))
    edit(base/'MainActivity.java', (RESUME,))


if __name__ == '__main__':
    import sys
    adapt(Path(sys.argv[1]))
