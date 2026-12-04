package com.msi.openchat.core.notification;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Single source of truth for persisting, migrating, observing, and validating
 * OpenChat's Sound & Notification Configuration locally on the device.
 */
public final class NotificationRepository {

    private static final String TAG = "OpenChat_NotifRepo";
    public static final String PREFS_NAME = "openchat_notification_prefs";
    public static final String KEY_CONFIG_JSON = "notification_config_json_v1";

    public interface ConfigListener {
        void onConfigChanged(@NonNull NotificationConfig config);
    }

    public interface ConfigUpdater {
        @NonNull
        NotificationConfig update(@NonNull NotificationConfig current);
    }

    private static volatile NotificationRepository instance;

    private final Context appContext;
    private final SharedPreferences prefs;
    private final Object lock = new Object();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArraySet<ConfigListener> listeners = new CopyOnWriteArraySet<>();
    private volatile NotificationConfig cachedConfig;

    private NotificationRepository(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        this.cachedConfig = loadInternal();
    }

    @NonNull
    public static NotificationRepository getInstance(@NonNull Context context) {
        NotificationRepository local = instance;
        if (local == null) {
            synchronized (NotificationRepository.class) {
                local = instance;
                if (local == null) {
                    local = new NotificationRepository(context);
                    instance = local;
                }
            }
        }
        return local;
    }

    /**
     * Test-only helper to clear singleton cache when needed across isolated Robolectric test cases.
     */
    public static void resetForTests() {
        synchronized (NotificationRepository.class) {
            instance = null;
        }
    }

    @NonNull
    public NotificationConfig getConfig() {
        NotificationConfig cfg = cachedConfig;
        if (cfg != null) {
            return cfg;
        }
        synchronized (lock) {
            if (cachedConfig == null) {
                cachedConfig = loadInternal();
            }
            return cachedConfig;
        }
    }

    @NonNull
    public NotificationConfig update(@NonNull ConfigUpdater updater) {
        NotificationConfig previous;
        NotificationConfig next;
        synchronized (lock) {
            previous = getConfig();
            next = updater.update(previous);
            saveInternal(next);
            cachedConfig = next;
        }
        applyPolicySafely(previous, next);
        notifyListeners(next);
        return next;
    }

    @NonNull
    public NotificationConfig saveConfig(@NonNull NotificationConfig config) {
        NotificationConfig previous;
        synchronized (lock) {
            previous = cachedConfig;
            saveInternal(config);
            cachedConfig = config;
        }
        applyPolicySafely(previous, config);
        notifyListeners(config);
        return config;
    }

    private void applyPolicySafely(@Nullable NotificationConfig previous, @NonNull NotificationConfig next) {
        try {
            AppNotificationController.applyLivePolicyChanges(appContext, previous, next);
        } catch (Exception e) {
            Log.w(TAG, "Non-fatal error applying live notification policy: " + e.getMessage());
        }
    }

    /**
     * Restores all sound & notification preferences to defaults while leaving
     * user authentication, chat history, contacts, and Firebase state untouched.
     */
    @NonNull
    public NotificationConfig restoreDefaults() {
        NotificationConfig defaults = NotificationConfig.createDefault();
        return saveConfig(defaults);
    }

    public void addListener(@NonNull ConfigListener listener, boolean emitImmediately) {
        listeners.add(listener);
        if (emitImmediately) {
            NotificationConfig current = getConfig();
            listener.onConfigChanged(current);
        }
    }

    public void removeListener(@NonNull ConfigListener listener) {
        listeners.remove(listener);
    }

    /**
     * Attempts to persist read permission for a custom SAF audio URI and validate it can be opened.
     */
    @NonNull
    public CustomAudioPickResult persistAndValidateCustomAudioUri(@NonNull Uri uri) {
        try {
            ContentResolver cr = appContext.getContentResolver();
            try {
                cr.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException se) {
                Log.w(TAG, "takePersistableUriPermission failed (non-fatal if transient): " + se.getMessage());
            }

            if (!isUriReadable(uri)) {
                return new CustomAudioPickResult(false, null, null);
            }
            String displayName = resolveDisplayName(uri);
            return new CustomAudioPickResult(true, uri.toString(), displayName);
        } catch (Exception e) {
            Log.w(TAG, "Failed validating custom audio URI: " + e.getMessage());
            return new CustomAudioPickResult(false, null, null);
        }
    }

    public boolean isUriReadable(@Nullable String uriString) {
        if (uriString == null || uriString.trim().isEmpty()) return false;
        try {
            return isUriReadable(Uri.parse(uriString));
        } catch (Exception e) {
            return false;
        }
    }

    public boolean isUriReadable(@Nullable Uri uri) {
        if (uri == null) return false;
        try (AssetFileDescriptor afd = appContext.getContentResolver().openAssetFileDescriptor(uri, "r")) {
            return afd != null;
        } catch (Exception e) {
            return false;
        }
    }

    @NonNull
    public String resolveDisplayName(@NonNull Uri uri) {
        ContentResolver cr = appContext.getContentResolver();
        try (Cursor cursor = cr.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String name = cursor.getString(idx);
                    if (name != null && !name.trim().isEmpty()) {
                        return name.trim();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        String last = uri.getLastPathSegment();
        return (last != null && !last.trim().isEmpty()) ? last : "Custom Audio";
    }

    @NonNull
    private NotificationConfig loadInternal() {
        String raw = prefs.getString(KEY_CONFIG_JSON, null);
        if (raw == null || raw.trim().isEmpty()) {
            NotificationConfig defaults = NotificationConfig.createDefault();
            saveInternal(defaults);
            return defaults;
        }
        try {
            JSONObject json = new JSONObject(raw);
            int version = json.optInt("schema_version", 0);
            NotificationConfig loaded = NotificationConfig.fromJson(json);
            if (version < NotificationConfig.CURRENT_SCHEMA_VERSION) {
                saveInternal(loaded);
            }
            return loaded;
        } catch (Exception e) {
            Log.e(TAG, "Corrupted notification prefs JSON, resetting safely: " + e.getMessage());
            NotificationConfig defaults = NotificationConfig.createDefault();
            saveInternal(defaults);
            return defaults;
        }
    }

    private void saveInternal(@NonNull NotificationConfig config) {
        try {
            prefs.edit()
                    .putString(KEY_CONFIG_JSON, config.toJson().toString())
                    .apply();
        } catch (Exception e) {
            Log.e(TAG, "Failed saving notification config: " + e.getMessage());
        }
    }

    private void notifyListeners(@NonNull NotificationConfig config) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            for (ConfigListener l : listeners) {
                l.onConfigChanged(config);
            }
        } else {
            mainHandler.post(() -> {
                for (ConfigListener l : listeners) {
                    l.onConfigChanged(config);
                }
            });
        }
    }

    public static final class CustomAudioPickResult {
        public final boolean valid;
        @Nullable public final String uriString;
        @Nullable public final String title;

        public CustomAudioPickResult(boolean valid, @Nullable String uriString, @Nullable String title) {
            this.valid = valid;
            this.uriString = uriString;
            this.title = title;
        }
    }
}
