package com.msi.openchat.core.notification;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Restores Quiet Hours schedules across device reboots, system clock changes,
 * timezone shifts, and quiet-hours transition boundaries.
 */
public class QuietHoursReceiver extends BroadcastReceiver {

    private static final String TAG = "OpenChat_QuietReceiver";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        Log.d(TAG, "Received action: " + action);
        if (QuietHoursScheduler.ACTION_QUIET_HOURS_BOUNDARY.equals(action)
                || Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_TIME_CHANGED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            QuietHoursScheduler.scheduleNextTransition(context.getApplicationContext());
            NotificationChannelHelper.ensureAllChannels(context.getApplicationContext());
        }
    }
}
