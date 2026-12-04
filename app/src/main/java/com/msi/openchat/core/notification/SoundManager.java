package com.msi.openchat.core.notification;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Coordinates all OpenChat audio playback for incoming call ringtones, general notification alerts,
 * and interactive settings previews.
 *
 * Key guarantees:
 * - Scales volume strictly inside OpenChat's own MediaPlayer/Ringtone streams without modifying
 *   global Android system stream volumes.
 * - Requests and abandons transient AudioFocus safely.
 * - Falls back automatically to built-in/default sounds if a custom SAF URI is missing or revoked.
 * - Prevents overlapping ringtones or lingering preview playback across lifecycle transitions.
 */
public final class SoundManager {

    private static final String TAG = "OpenChat_SoundMgr";

    public interface PreviewStateListener {
        void onPreviewStopped();
    }

    private static final Object LOCK = new Object();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private static MediaPlayer callPlayer;
    private static Ringtone callRingtoneFallback;
    private static String activeRingingCallId;
    private static boolean isCallRingingActive = false;

    private static MediaPlayer notifPlayer;
    private static Ringtone notifRingtoneFallback;
    private static MediaPlayer previewPlayer;
    private static Ringtone previewRingtoneFallback;
    private static PreviewStateListener previewListener;

    private static AudioFocusRequest callFocusRequest;
    private static AudioFocusRequest notifFocusRequest;
    private static AudioFocusRequest previewFocusRequest;
    private static final AudioManager.OnAudioFocusChangeListener NOOP_FOCUS_LISTENER = focusChange -> {};

    private static volatile boolean lastCustomFallbackOccurred = false;
    private static volatile String lastCustomFallbackReason = null;
    private static long lastNotifSoundPlayedAtMs = 0L;
    private static final long NOTIF_SOUND_COOLDOWN_MS = 2000L;
    private static Runnable ascendingRampRunnable;

    private SoundManager() {}

    public static boolean didLastPlaybackFallback() {
        return lastCustomFallbackOccurred;
    }

    @Nullable
    public static String getLastFallbackReason() {
        return lastCustomFallbackReason;
    }

    public static void clearFallbackNotice() {
        lastCustomFallbackOccurred = false;
        lastCustomFallbackReason = null;
    }

    public static void resetNotificationCooldown() {
        synchronized (LOCK) {
            lastNotifSoundPlayedAtMs = 0L;
        }
    }

    public static void resetNotifCooldownForTests() {
        resetNotificationCooldown();
    }

    /**
     * Resolves the real Android system ringtone or notification sound URI currently set in OS settings.
     */
    @Nullable
    public static Uri getActualSystemDefaultUri(@NonNull Context context, boolean isRingtone) {
        Context appCtx = context.getApplicationContext();
        int type = isRingtone ? RingtoneManager.TYPE_RINGTONE : RingtoneManager.TYPE_NOTIFICATION;
        try {
            Uri actual = RingtoneManager.getActualDefaultRingtoneUri(appCtx, type);
            if (actual != null) return actual;
        } catch (Exception ignored) {
        }
        try {
            Uri fallback = RingtoneManager.getDefaultUri(type);
            if (fallback != null) return fallback;
        } catch (Exception ignored) {
        }
        if (isRingtone) {
            try {
                return RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    /**
     * Resolves the human-readable title of the device's active default tone or a picked Ringtone URI.
     */
    @Nullable
    public static String resolveRingtoneTitle(@NonNull Context context, @Nullable Uri uri) {
        if (uri == null) return null;
        try {
            Ringtone r = RingtoneManager.getRingtone(context.getApplicationContext(), uri);
            if (r != null) {
                String title = r.getTitle(context.getApplicationContext());
                if (title != null && !title.trim().isEmpty()) {
                    String cleaned = title.trim();
                    if (!cleaned.equalsIgnoreCase("Unknown ringtone") && !cleaned.equalsIgnoreCase("Unknown")) {
                        return cleaned;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    @Nullable
    public static String resolveSystemDefaultTitle(@NonNull Context context, boolean isRingtone) {
        Uri uri = getActualSystemDefaultUri(context, isRingtone);
        return resolveRingtoneTitle(context, uri);
    }

    /**
     * Returns the current Android hardware ringer mode (NORMAL, VIBRATE, or SILENT).
     */
    public static int getDeviceRingerMode(@NonNull Context context) {
        try {
            AudioManager am = (AudioManager) context.getApplicationContext().getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return AudioManager.RINGER_MODE_NORMAL;
            return am.getRingerMode();
        } catch (Exception ignored) {
            return AudioManager.RINGER_MODE_NORMAL;
        }
    }

    /**
     * Returns true if the Android device hardware/quick-settings ringer is in Silent or Vibrate mode.
     */
    public static boolean isDeviceRingerSilentOrVibrate(@NonNull Context context) {
        int mode = getDeviceRingerMode(context);
        return mode == AudioManager.RINGER_MODE_SILENT || mode == AudioManager.RINGER_MODE_VIBRATE;
    }

    public static boolean isDeviceRingerSilentOnly(@NonNull Context context) {
        return getDeviceRingerMode(context) == AudioManager.RINGER_MODE_SILENT;
    }

    /**
     * Converts 0..100 slider percentage to perceptual gain in [0.0f, 1.0f].
     */
    public static float percentToGain(int percent) {
        int clamped = Math.max(0, Math.min(100, percent));
        if (clamped == 0) return 0f;
        float linear = clamped / 100f;
        return (float) Math.pow(linear, 1.35);
    }

    public static void startCallRinging(@NonNull Context context) {
        startCallRinging(context, null);
    }

    public static void startCallRinging(@NonNull Context context, @Nullable String callId) {
        Context appCtx = context.getApplicationContext();
        NotificationConfig config = NotificationRepository.getInstance(appCtx).getConfig();

        synchronized (LOCK) {
            if (isCallRingingActive
                    && (callId == null || callId.trim().isEmpty() || callId.equals(activeRingingCallId))) {
                return;
            }
            stopPreviewInternal(appCtx);
            stopCallAudioInternal(appCtx);

            if (!config.callRingtoneEnabled
                    || config.callRingtoneVolumePercent <= 0
                    || config.callRingtoneSource == SoundSourceType.SILENT
                    || (config.respectDeviceRingerMode && isDeviceRingerSilentOrVibrate(appCtx))) {
                activeRingingCallId = callId;
                isCallRingingActive = true;
                return;
            }

            float targetGain = percentToGain(config.callRingtoneVolumePercent);
            float initialGain = config.ascendingCallRingtone ? Math.max(0.08f, targetGain * 0.25f) : targetGain;
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .build();

            requestFocus(appCtx, AudioManager.STREAM_RING, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, attrs, true, false);

            MediaPlayer player = createPreparedMediaPlayer(
                    appCtx,
                    config.callRingtoneSource,
                    config.callRingtoneId,
                    config.callRingtoneCustomUri,
                    SoundAssetOption.DEFAULT_RINGTONE_ID,
                    true,
                    attrs,
                    initialGain,
                    true
            );

            if (player != null) {
                callPlayer = player;
                try {
                    player.start();
                    activeRingingCallId = callId;
                    isCallRingingActive = true;
                    if (config.ascendingCallRingtone && targetGain > initialGain) {
                        scheduleAscendingVolumeRamp(initialGain, targetGain);
                    }
                    Log.d(TAG, "Started incoming call ringtone via MediaPlayer at volume=" + config.callRingtoneVolumePercent + "%");
                    return;
                } catch (Exception e) {
                    Log.w(TAG, "Call MediaPlayer start failed: " + e.getMessage());
                    safeReleasePlayer(player);
                    callPlayer = null;
                }
            }

            // System Ringtone fallback if MediaPlayer could not open OEM system ringtone URI
            try {
                Uri defaultUri = (config.callRingtoneSource == SoundSourceType.DEVICE_PICKED
                        && config.callRingtoneCustomUri != null)
                        ? Uri.parse(config.callRingtoneCustomUri)
                        : getActualSystemDefaultUri(appCtx, true);
                Ringtone ringtone = defaultUri != null ? RingtoneManager.getRingtone(appCtx, defaultUri) : null;
                if (ringtone != null) {
                    ringtone.setAudioAttributes(attrs);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        ringtone.setVolume(initialGain);
                        ringtone.setLooping(true);
                    }
                    ringtone.play();
                    callRingtoneFallback = ringtone;
                    activeRingingCallId = callId;
                    isCallRingingActive = true;
                    if (config.ascendingCallRingtone && targetGain > initialGain) {
                        scheduleAscendingVolumeRamp(initialGain, targetGain);
                    }
                    Log.d(TAG, "Started incoming call ringtone via Ringtone fallback");
                }
            } catch (Exception e) {
                Log.e(TAG, "Fallback ringtone failed: " + e.getMessage());
            }
        }
    }

    private static void scheduleAscendingVolumeRamp(float initialGain, float targetGain) {
        final int steps = 6;
        final long stepDelayMs = 600L;
        final int[] currentStep = new int[]{0};
        ascendingRampRunnable = new Runnable() {
            @Override
            public void run() {
                synchronized (LOCK) {
                    if (!isCallRingingActive) return;
                    currentStep[0]++;
                    float fraction = Math.min(1f, currentStep[0] / (float) steps);
                    float nextGain = initialGain + (targetGain - initialGain) * fraction;
                    try {
                        if (callPlayer != null) {
                            callPlayer.setVolume(nextGain, nextGain);
                        }
                        if (callRingtoneFallback != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            callRingtoneFallback.setVolume(nextGain);
                        }
                    } catch (Exception ignored) {
                    }
                    if (currentStep[0] < steps) {
                        MAIN_HANDLER.postDelayed(this, stepDelayMs);
                    }
                }
            }
        };
        MAIN_HANDLER.postDelayed(ascendingRampRunnable, stepDelayMs);
    }

    public static void stopCallRinging(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        synchronized (LOCK) {
            stopCallAudioInternal(appCtx);
            activeRingingCallId = null;
            isCallRingingActive = false;
        }
    }

    public static void playNotificationSound(@NonNull Context context, @NonNull NotificationCategory category) {
        if (category.isCallCategory()) {
            return;
        }
        Context appCtx = context.getApplicationContext();
        NotificationConfig config = NotificationRepository.getInstance(appCtx).getConfig();
        if (config.notificationVolumePercent <= 0
                || config.notificationSoundSource == SoundSourceType.SILENT
                || (config.respectDeviceRingerMode && isDeviceRingerSilentOrVibrate(appCtx))) {
            return;
        }

        synchronized (LOCK) {
            if (isCallRingingActive) {
                return;
            }
            long now = System.currentTimeMillis();
            if (config.notificationSoundCooldownEnabled && !category.isCritical
                    && (now - lastNotifSoundPlayedAtMs) < NOTIF_SOUND_COOLDOWN_MS) {
                return;
            }
            lastNotifSoundPlayedAtMs = now;
            stopNotifPlayerInternal(appCtx);

            float gain = percentToGain(config.notificationVolumePercent);
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_COMMUNICATION_INSTANT)
                    .build();

            requestFocus(appCtx, AudioManager.STREAM_NOTIFICATION, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, attrs, false, false);

            MediaPlayer player = createPreparedMediaPlayer(
                    appCtx,
                    config.notificationSoundSource,
                    config.notificationSoundId,
                    config.notificationCustomUri,
                    SoundAssetOption.DEFAULT_NOTIFICATION_ID,
                    false,
                    attrs,
                    gain,
                    false
            );
            if (player != null) {
                notifPlayer = player;
                player.setOnCompletionListener(mp -> {
                    synchronized (LOCK) {
                        if (notifPlayer == mp) {
                            stopNotifPlayerInternal(appCtx);
                        } else {
                            safeReleasePlayer(mp);
                        }
                    }
                });
                player.setOnErrorListener((mp, what, extra) -> {
                    synchronized (LOCK) {
                        if (notifPlayer == mp) {
                            stopNotifPlayerInternal(appCtx);
                        } else {
                            safeReleasePlayer(mp);
                        }
                    }
                    return true;
                });
                try {
                    player.start();
                    return;
                } catch (Exception e) {
                    Log.w(TAG, "Notification MediaPlayer start failed: " + e.getMessage());
                    stopNotifPlayerInternal(appCtx);
                }
            }

            // Fallback via system Ringtone API
            try {
                Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
                Ringtone r = uri != null ? RingtoneManager.getRingtone(appCtx, uri) : null;
                if (r != null) {
                    r.setAudioAttributes(attrs);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        r.setVolume(gain);
                    }
                    r.play();
                    notifRingtoneFallback = r;
                }
            } catch (Exception e) {
                Log.w(TAG, "Notification Ringtone fallback failed: " + e.getMessage());
            }
        }
    }

    public static boolean playPreview(
            @NonNull Context context,
            @NonNull SoundSourceType sourceType,
            @NonNull String soundId,
            @Nullable String customUri,
            int volumePercent,
            boolean isRingtone,
            @Nullable PreviewStateListener listener
    ) {
        Context appCtx = context.getApplicationContext();
        synchronized (LOCK) {
            stopPreviewInternal(appCtx);
            previewListener = listener;

            if (volumePercent <= 0 || sourceType == SoundSourceType.SILENT) {
                notifyPreviewStopped();
                return false;
            }

            float gain = percentToGain(volumePercent);
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .setUsage(isRingtone ? AudioAttributes.USAGE_NOTIFICATION_RINGTONE : AudioAttributes.USAGE_NOTIFICATION)
                    .build();

            requestFocus(
                    appCtx,
                    isRingtone ? AudioManager.STREAM_RING : AudioManager.STREAM_NOTIFICATION,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
                    attrs,
                    false,
                    true
            );

            String defaultId = isRingtone ? SoundAssetOption.DEFAULT_RINGTONE_ID : SoundAssetOption.DEFAULT_NOTIFICATION_ID;
            MediaPlayer player = createPreparedMediaPlayer(
                    appCtx,
                    sourceType,
                    soundId,
                    customUri,
                    defaultId,
                    isRingtone,
                    attrs,
                    gain,
                    false
            );

            if (player != null) {
                previewPlayer = player;
                player.setOnCompletionListener(mp -> {
                    synchronized (LOCK) {
                        if (previewPlayer == mp) {
                            stopPreviewInternal(appCtx);
                            notifyPreviewStopped();
                        } else {
                            safeReleasePlayer(mp);
                        }
                    }
                });
                player.setOnErrorListener((mp, what, extra) -> {
                    synchronized (LOCK) {
                        if (previewPlayer == mp) {
                            stopPreviewInternal(appCtx);
                            notifyPreviewStopped();
                        } else {
                            safeReleasePlayer(mp);
                        }
                    }
                    return true;
                });
                try {
                    player.start();
                    return true;
                } catch (Exception e) {
                    Log.w(TAG, "Preview MediaPlayer start failed: " + e.getMessage());
                    stopPreviewInternal(appCtx);
                }
            }

            try {
                Uri fallbackUri = RingtoneManager.getDefaultUri(
                        isRingtone ? RingtoneManager.TYPE_RINGTONE : RingtoneManager.TYPE_NOTIFICATION
                );
                Ringtone r = fallbackUri != null ? RingtoneManager.getRingtone(appCtx, fallbackUri) : null;
                if (r != null) {
                    r.setAudioAttributes(attrs);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        r.setVolume(gain);
                    }
                    r.play();
                    previewRingtoneFallback = r;
                    MAIN_HANDLER.postDelayed(() -> {
                        synchronized (LOCK) {
                            if (previewRingtoneFallback == r) {
                                stopPreviewInternal(appCtx);
                                notifyPreviewStopped();
                            }
                        }
                    }, isRingtone ? 3000L : 1500L);
                    return true;
                }
            } catch (Exception e) {
                Log.w(TAG, "Preview Ringtone fallback failed: " + e.getMessage());
            }

            notifyPreviewStopped();
            return false;
        }
    }

    public static void updatePreviewVolume(int volumePercent) {
        float gain = percentToGain(volumePercent);
        synchronized (LOCK) {
            if (previewPlayer != null) {
                try {
                    previewPlayer.setVolume(gain, gain);
                } catch (Exception ignored) {}
            }
            if (previewRingtoneFallback != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try {
                    previewRingtoneFallback.setVolume(gain);
                } catch (Exception ignored) {}
            }
        }
    }

    public static void stopPreview(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        synchronized (LOCK) {
            boolean wasPlaying = previewPlayer != null || previewRingtoneFallback != null;
            stopPreviewInternal(appCtx);
            if (wasPlaying) {
                notifyPreviewStopped();
            }
        }
    }

    public static boolean isPreviewPlaying() {
        synchronized (LOCK) {
            if (previewPlayer != null) {
                try {
                    if (previewPlayer.isPlaying()) return true;
                } catch (Exception ignored) {}
            }
            return previewRingtoneFallback != null && previewRingtoneFallback.isPlaying();
        }
    }

    @Nullable
    private static MediaPlayer createPreparedMediaPlayer(
            @NonNull Context context,
            @NonNull SoundSourceType sourceType,
            @NonNull String builtinId,
            @Nullable String customUriStr,
            @NonNull String fallbackBuiltinId,
            boolean isRingtone,
            @NonNull AudioAttributes attrs,
            float gain,
            boolean looping
    ) {
        if (sourceType == SoundSourceType.SILENT) {
            return null;
        }

        if (sourceType == SoundSourceType.CUSTOM_URI || sourceType == SoundSourceType.DEVICE_PICKED) {
            if (customUriStr != null && !customUriStr.trim().isEmpty()) {
                boolean readable = (sourceType == SoundSourceType.DEVICE_PICKED)
                        || NotificationRepository.getInstance(context).isUriReadable(customUriStr);
                if (readable) {
                    MediaPlayer mp = tryPrepareUri(context, Uri.parse(customUriStr), attrs, gain, looping);
                    if (mp != null) {
                        clearFallbackNotice();
                        return mp;
                    }
                }
            }
            // Custom/device audio deleted or revoked -> graceful automatic fallback to built-in default
            lastCustomFallbackOccurred = true;
            lastCustomFallbackReason = "Custom audio unavailable";
            Log.w(TAG, "Audio URI inaccessible, falling back to built-in default: " + customUriStr);
            SoundAssetOption defOpt = SoundAssetOption.findOrDefault(fallbackBuiltinId, isRingtone);
            return tryPrepareRaw(context, defOpt.rawResId, attrs, gain, looping);
        }

        if (sourceType == SoundSourceType.BUILTIN) {
            SoundAssetOption opt = SoundAssetOption.findOrDefault(builtinId, isRingtone);
            MediaPlayer mp = tryPrepareRaw(context, opt.rawResId, attrs, gain, looping);
            if (mp != null) return mp;
        }

        // SYSTEM_DEFAULT (or fallback if built-in failed)
        Uri sysUri = getActualSystemDefaultUri(context, isRingtone);
        if (sysUri != null) {
            MediaPlayer mp = tryPrepareUri(context, sysUri, attrs, gain, looping);
            if (mp != null) return mp;
        }

        // Final fallback to bundled raw resource (e.g., emulators without system ringtone file)
        SoundAssetOption defOpt = SoundAssetOption.findOrDefault(fallbackBuiltinId, isRingtone);
        return tryPrepareRaw(context, defOpt.rawResId, attrs, gain, looping);
    }

    @Nullable
    private static MediaPlayer tryPrepareUri(
            @NonNull Context context,
            @NonNull Uri uri,
            @NonNull AudioAttributes attrs,
            float gain,
            boolean looping
    ) {
        MediaPlayer mp = new MediaPlayer();
        try {
            mp.setAudioAttributes(attrs);
            mp.setDataSource(context, uri);
            mp.setLooping(looping);
            mp.prepare();
            mp.setVolume(gain, gain);
            return mp;
        } catch (Exception e) {
            safeReleasePlayer(mp);
            return null;
        }
    }

    @Nullable
    private static MediaPlayer tryPrepareRaw(
            @NonNull Context context,
            int rawResId,
            @NonNull AudioAttributes attrs,
            float gain,
            boolean looping
    ) {
        MediaPlayer mp = new MediaPlayer();
        try (android.content.res.AssetFileDescriptor afd = context.getResources().openRawResourceFd(rawResId)) {
            if (afd == null) {
                safeReleasePlayer(mp);
                return null;
            }
            mp.setAudioAttributes(attrs);
            mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            mp.setLooping(looping);
            mp.prepare();
            mp.setVolume(gain, gain);
            return mp;
        } catch (Exception e) {
            safeReleasePlayer(mp);
            return null;
        }
    }

    private static void stopCallAudioInternal(@NonNull Context context) {
        if (ascendingRampRunnable != null) {
            MAIN_HANDLER.removeCallbacks(ascendingRampRunnable);
            ascendingRampRunnable = null;
        }
        if (callPlayer != null) {
            safeReleasePlayer(callPlayer);
            callPlayer = null;
        }
        if (callRingtoneFallback != null) {
            try {
                if (callRingtoneFallback.isPlaying()) callRingtoneFallback.stop();
            } catch (Exception ignored) {}
            callRingtoneFallback = null;
        }
        abandonFocus(context, true, false);
    }

    private static void stopNotifPlayerInternal(@NonNull Context context) {
        if (notifPlayer != null) {
            safeReleasePlayer(notifPlayer);
            notifPlayer = null;
        }
        if (notifRingtoneFallback != null) {
            try {
                if (notifRingtoneFallback.isPlaying()) notifRingtoneFallback.stop();
            } catch (Exception ignored) {}
            notifRingtoneFallback = null;
        }
        abandonFocus(context, false, false);
    }

    private static void stopPreviewInternal(@NonNull Context context) {
        if (previewPlayer != null) {
            safeReleasePlayer(previewPlayer);
            previewPlayer = null;
        }
        if (previewRingtoneFallback != null) {
            try {
                if (previewRingtoneFallback.isPlaying()) previewRingtoneFallback.stop();
            } catch (Exception ignored) {}
            previewRingtoneFallback = null;
        }
        abandonFocus(context, false, true);
    }

    private static void notifyPreviewStopped() {
        PreviewStateListener l = previewListener;
        previewListener = null;
        if (l != null) {
            MAIN_HANDLER.post(l::onPreviewStopped);
        }
    }

    private static void safeReleasePlayer(@Nullable MediaPlayer mp) {
        if (mp == null) return;
        try {
            if (mp.isPlaying()) mp.stop();
        } catch (Exception ignored) {}
        try {
            mp.reset();
        } catch (Exception ignored) {}
        try {
            mp.release();
        } catch (Exception ignored) {}
    }

    private static void requestFocus(
            @NonNull Context context,
            int legacyStream,
            int focusGain,
            @NonNull AudioAttributes attrs,
            boolean isCall,
            boolean isPreview
    ) {
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                AudioFocusRequest req = new AudioFocusRequest.Builder(focusGain)
                        .setAudioAttributes(attrs)
                        .setAcceptsDelayedFocusGain(false)
                        .setOnAudioFocusChangeListener(NOOP_FOCUS_LISTENER)
                        .build();
                if (isCall) callFocusRequest = req;
                else if (isPreview) previewFocusRequest = req;
                else notifFocusRequest = req;
                am.requestAudioFocus(req);
            } else {
                am.requestAudioFocus(NOOP_FOCUS_LISTENER, legacyStream, focusGain);
            }
        } catch (Exception e) {
            Log.w(TAG, "AudioFocus request warning: " + e.getMessage());
        }
    }

    private static void abandonFocus(@NonNull Context context, boolean isCall, boolean isPreview) {
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                AudioFocusRequest req = isCall ? callFocusRequest : (isPreview ? previewFocusRequest : notifFocusRequest);
                if (req != null) {
                    am.abandonAudioFocusRequest(req);
                }
                if (isCall) callFocusRequest = null;
                else if (isPreview) previewFocusRequest = null;
                else notifFocusRequest = null;
            } else {
                am.abandonAudioFocus(NOOP_FOCUS_LISTENER);
            }
        } catch (Exception ignored) {}
    }
}
