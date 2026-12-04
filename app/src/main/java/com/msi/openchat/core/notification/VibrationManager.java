package com.msi.openchat.core.notification;

import android.content.Context;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Coordinates call and notification haptics with pattern selection, looping call vibration,
 * and immediate lifecycle cancellation.
 */
public final class VibrationManager {

    private static final String TAG = "OpenChat_VibMgr";
    private static final Object LOCK = new Object();
    private static boolean isCallVibrating = false;

    private VibrationManager() {}

    public static void startCallVibration(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        NotificationConfig config = NotificationRepository.getInstance(appCtx).getConfig();
        if (!config.callVibrationEnabled
                || (config.respectDeviceRingerMode && SoundManager.isDeviceRingerSilentOnly(appCtx))) {
            stopCallVibration(appCtx);
            return;
        }
        synchronized (LOCK) {
            if (isCallVibrating) {
                return;
            }
            vibrateWaveform(appCtx, config.callVibrationPattern.getTimingsCopy(), config.callVibrationPattern.repeatIndex);
            isCallVibrating = true;
        }
    }

    public static void stopCallVibration(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        synchronized (LOCK) {
            if (isCallVibrating) {
                cancelAllVibration(appCtx);
                isCallVibrating = false;
            }
        }
    }

    public static void vibrateNotification(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        NotificationConfig config = NotificationRepository.getInstance(appCtx).getConfig();
        if (config.respectDeviceRingerMode && SoundManager.isDeviceRingerSilentOnly(appCtx)) {
            return;
        }
        synchronized (LOCK) {
            if (isCallVibrating) return;
        }
        vibrateWaveform(appCtx, config.notificationVibrationPattern.getTimingsCopy(), -1);
    }

    public static void previewPattern(@NonNull Context context, @NonNull VibrationPattern pattern) {
        Context appCtx = context.getApplicationContext();
        // Always play a single non-looping preview pulse even for call patterns
        vibrateWaveform(appCtx, pattern.getTimingsCopy(), -1);
    }

    public static void cancelAllVibration(@NonNull Context context) {
        try {
            Vibrator vibrator = getVibrator(context);
            if (vibrator != null) {
                vibrator.cancel();
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed canceling vibration: " + e.getMessage());
        }
    }

    private static void vibrateWaveform(@NonNull Context context, @NonNull long[] timings, int repeatIndex) {
        try {
            Vibrator vibrator = getVibrator(context);
            if (vibrator == null || !vibrator.hasVibrator()) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(timings, repeatIndex));
            } else {
                @SuppressWarnings("deprecation")
                long[] t = timings;
                vibrator.vibrate(t, repeatIndex);
            }
        } catch (Exception e) {
            Log.w(TAG, "Vibration error: " + e.getMessage());
        }
    }

    @Nullable
    private static Vibrator getVibrator(@NonNull Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager vm = (VibratorManager) context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            return vm != null ? vm.getDefaultVibrator() : null;
        }
        @SuppressWarnings("deprecation")
        Vibrator v = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
        return v;
    }
}
