package com.eurobuddha.minimacore.service;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import com.eurobuddha.minimacore.utils.logger;

public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context zContext, Intent intent) {
        logger.log("MINIMA RECEIVER "+intent.getAction());

        //2.2.140: MY_PACKAGE_REPLACED too - an update (in-app or from PandaApps) ends the process, and the node
        //must come back without the user reopening the app. Same guard: only a node that has a wallet.
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) {

            //Have we already setup..
            SharedPreferences prefs = zContext.getSharedPreferences("main_prefs", Context.MODE_PRIVATE);
            boolean seedset = prefs.getBoolean("SEED_SET", false);

            if(seedset){
                Intent serviceintent = new Intent(zContext, MinimaService.class);
                zContext.startForegroundService(serviceintent);
            }

            //ServiceStarterJobService.enqueueWork(context, new Intent());
        }
    }

}
