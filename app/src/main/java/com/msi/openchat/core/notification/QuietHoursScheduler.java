package com.msi.openchat.core.notification;

import android.app.AlarmManager;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

import androidx.annotation.NonNull;

import java.util.Calendar;
import java.util.Locale;

/**
 * Evaluates and schedules OpenChat Quiet Hours and system Do-Not-Disturb compliance.
 * Supports overnight wrap-around windows (e.g., 22:00 -> 07:00), time-zone changes,
 * and automatic rescheduling after device reboot without requiring restricted exact-alarm permissions.
 */
public final class QuietHoursScheduler {

    private static final String TAG = "OpenChat_QuietHours";
    public static final String ACTION_QUIET_HOURS_BOUNDARY = "com.msi.openchat.action.QUIET_HOURS_BOUNDARY";
    private static final int REQUEST_CODE_BOUNDARY = 7101;

    private QuietHoursScheduler() {}

    public static boolean isQuietOrDndActive(@NonNull Context context) {
        NotificationConfig config = NotificationRepository.getInstance(context).getConfig();
        return isQuietHoursActive(config, Calendar.getInstance())
                || (config.respectSystemDnd && isSystemDndActive(context));
    }

    public static boolean isQuietHoursActiveNow(@NonNull Context context) {
        NotificationConfig config = NotificationRepository.getInstance(context).getConfig();
        return isQuietHoursActive(config, Calendar.getInstance());
    }

    public static boolean isQuietHoursActive(@NonNull NotificationConfig config, @NonNull Calendar now) {
        if (!config.quietHoursEnabled) {
            return false;
        }
        int currentMinutes = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
        return isMinuteWithinWindow(currentMinutes, config.quietHoursStartMinutes, config.quietHoursEndMinutes);
    }

    public static boolean isMinuteWithinWindow(int currentMinute, int startMinute, int endMinute) {
        if (startMinute == endMinute) {
            return false;
        }
        if (startMinute < endMinute) {
            return currentMinute >= startMinute && currentMinute < endMinute;
        } else {
            // Overnight wrap-around (e.g., 22:00 -> 07:00)
            return currentMinute >= startMinute || currentMinute < endMinute;
        }
    }

    public static boolean isSystemDndActive(@NonNull Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return false;
        }
        try {
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return false;
            int filter = nm.getCurrentInterruptionFilter();
            return filter == NotificationManager.INTERRUPTION_FILTER_NONE
                    || filter == NotificationManager.INTERRUPTION_FILTER_ALARMS
                    || filter == NotificationManager.INTERRUPTION_FILTER_PRIORITY;
        } catch (Exception e) {
            Log.w(TAG, "Unable to query interruption filter: " + e.getMessage());
            return false;
        }
    }

    public static void scheduleNextTransition(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        NotificationConfig config = NotificationRepository.getInstance(appCtx).getConfig();
        AlarmManager am = (AlarmManager) appCtx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;

        PendingIntent pi = buildBoundaryPendingIntent(appCtx);
        am.cancel(pi);

        if (!config.quietHoursEnabled || config.quietHoursStartMinutes == config.quietHoursEndMinutes) {
            return;
        }

        long nextTriggerMs = computeNextTransitionEpochMs(
                System.currentTimeMillis(),
                config.quietHoursStartMinutes,
                config.quietHoursEndMinutes
        );
        try {
            am.set(AlarmManager.RTC_WAKEUP, nextTriggerMs, pi);
            Log.d(TAG, "Scheduled next quiet-hours boundary at " + nextTriggerMs);
        } catch (Exception e) {
            Log.w(TAG, "Failed scheduling quiet hours boundary: " + e.getMessage());
        }
    }

    public static long computeNextTransitionEpochMs(long nowMs, int startMinutes, int endMinutes) {
        Calendar now = Calendar.getInstance();
        now.setTimeInMillis(nowMs);
        long startCandidate = nextOccurrenceForMinutes(now, startMinutes);
        long endCandidate = nextOccurrenceForMinutes(now, endMinutes);
        return Math.min(startCandidate, endCandidate);
    }

    private static long nextOccurrenceForMinutes(@NonNull Calendar now, int targetMinutes) {
        Calendar cal = (Calendar) now.clone();
        cal.set(Calendar.HOUR_OF_DAY, targetMinutes / 60);
        cal.set(Calendar.MINUTE, targetMinutes % 60);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= now.getTimeInMillis()) {
            cal.add(Calendar.DAY_OF_YEAR, 1);
        }
        return cal.getTimeInMillis();
    }

    @NonNull
    private static PendingIntent buildBoundaryPendingIntent(@NonNull Context context) {
        Intent intent = new Intent(context, QuietHoursReceiver.class);
        intent.setAction(ACTION_QUIET_HOURS_BOUNDARY);
        intent.setPackage(context.getPackageName());
        return PendingIntent.getBroadcast(
                context,
                REQUEST_CODE_BOUNDARY,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }

    @NonNull
    public static String formatMinutesOfDay(int minutesOfDay) {
        int clamped = ((minutesOfDay % 1440) + 1440) % 1440;
        int hour24 = clamped / 60;
        int min = clamped % 60;
        int hour12 = hour24 % 12;
        if (hour12 == 0) hour12 = 12;
        String amPm = hour24 < 12 ? "AM" : "PM";
        return String.format(Locale.getDefault(), "%d:%02d %s", hour12, min, amPm);
    }
}
