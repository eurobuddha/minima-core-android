package com.eurobuddha.dexicon;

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
