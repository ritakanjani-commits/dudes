package com.dudes.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import androidx.core.content.ContextCompat;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            SharedPreferences prefs = context.getSharedPreferences(DudesNotifyService.PREFS_NAME, Context.MODE_PRIVATE);
            String phone = prefs.getString(DudesNotifyService.KEY_PHONE, null);
            if (phone != null && !phone.isEmpty()) {
                ContextCompat.startForegroundService(context, new Intent(context, DudesNotifyService.class));
            }
        }
    }
}
