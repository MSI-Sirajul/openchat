package com.msi.openchat.core.notification;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Non-exported receiver strictly for internal Quiet Hours AlarmManager boundary transitions.
 */
public class QuietHoursBoundaryReceiver extends BroadcastReceiver {

    private static final String TAG = "OpenChat_QuietBoundary";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        if (QuietHoursScheduler.ACTION_QUIET_HOURS_BOUNDARY.equals(intent.getAction())) {
            Log.d(TAG, "Handling internal quiet-hours boundary");
            Context appCtx = context.getApplicationContext();
            QuietHoursScheduler.scheduleNextTransition(appCtx);
            NotificationChannelHelper.ensureAllChannels(appCtx);
        }
    }
}
