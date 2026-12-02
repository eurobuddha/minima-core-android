package com.eurobuddha.minimacore.service;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import com.eurobuddha.minimacore.main.SeedSyncActivity;
import com.eurobuddha.minimacore.utils.logger;

public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context zContext, Intent intent) {
        logger.log("MINIMA RECEIVER "+intent.getAction());

        SharedPreferences prefs = zContext.getSharedPreferences("main_prefs", Context.MODE_PRIVATE);
        if (!shouldStart(intent.getAction(), prefs)) return;
        try {
            zContext.startForegroundService(new Intent(zContext, MinimaService.class));
        } catch (RuntimeException notAllowed) {
            //A background-start refusal must not crash the receiver; the app starts the node when opened.
            logger.log("MINIMA RECEIVER could not start the node: " + notAllowed);
        }
    }

    /**
     * Boot, or 2.2.140: MY_PACKAGE_REPLACED - an update (in-app or from PandaApps) ends the process, and the node must come
     * back without the user reopening the app. Only a node that has a wallet, and (2.2.141) never over an interrupted
     * resync or restore: SeedSyncActivity owns that state and must see it before any node starts.
     */
    static boolean shouldStart(String action, SharedPreferences prefs) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) return false;
        return nodeMayStart(prefs);
    }

    /** The one test for starting the node without the user (boot, update, an update that did not install): a wallet
     *  exists and no resync or restore was interrupted. */
    public static boolean nodeMayStart(SharedPreferences prefs) {
        return prefs.getBoolean("SEED_SET", false) && !prefs.getBoolean(SeedSyncActivity.PREF_PENDING, false);
    }
}
