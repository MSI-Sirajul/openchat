package com.msi.openchat.core.notification;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Centralized, versioned, immutable configuration model for OpenChat's Sound & Notification System.
 * Persisted locally on device only — never synchronized with Firebase or remote user state.
 */
public final class NotificationConfig {

    public static final int CURRENT_SCHEMA_VERSION = 1;
    public static final long PERMANENT_MUTE = -1L;
    public static final long DEFAULT_RECONNECT_COOLDOWN_MS = 15_000L;

    public static final class CategoryPreference {
        public final boolean enabled;
        public final boolean soundEnabled;
        public final boolean vibrationEnabled;

        public CategoryPreference(boolean enabled, boolean soundEnabled, boolean vibrationEnabled) {
            this.enabled = enabled;
            this.soundEnabled = soundEnabled;
            this.vibrationEnabled = vibrationEnabled;
        }

        @NonNull
        public CategoryPreference withEnabled(boolean value) {
            return new CategoryPreference(value, soundEnabled, vibrationEnabled);
        }

        @NonNull
        public CategoryPreference withSoundEnabled(boolean value) {
            return new CategoryPreference(enabled, value, vibrationEnabled);
        }

        @NonNull
        public CategoryPreference withVibrationEnabled(boolean value) {
            return new CategoryPreference(enabled, soundEnabled, value);
        }

        @NonNull
        public JSONObject toJson() throws JSONException {
            JSONObject obj = new JSONObject();
            obj.put("enabled", enabled);
            obj.put("sound", soundEnabled);
            obj.put("vibration", vibrationEnabled);
            return obj;
        }

        @NonNull
        public static CategoryPreference fromJson(@Nullable JSONObject obj, @NonNull NotificationCategory cat) {
            if (obj == null) {
                return new CategoryPreference(cat.defaultEnabled, cat.defaultSoundEnabled, cat.defaultVibrationEnabled);
            }
            boolean en = obj.optBoolean("enabled", cat.defaultEnabled);
            boolean snd = obj.optBoolean("sound", cat.defaultSoundEnabled);
            boolean vib = obj.optBoolean("vibration", cat.defaultVibrationEnabled);
            if (cat.isMandatoryCall || cat.isCritical) {
                en = true;
            }
            return new CategoryPreference(en, snd, vib);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof CategoryPreference)) return false;
            CategoryPreference that = (CategoryPreference) o;
            return enabled == that.enabled
                    && soundEnabled == that.soundEnabled
                    && vibrationEnabled == that.vibrationEnabled;
        }

        @Override
        public int hashCode() {
            int result = (enabled ? 1 : 0);
            result = 31 * result + (soundEnabled ? 1 : 0);
            result = 31 * result + (vibrationEnabled ? 1 : 0);
            return result;
        }
    }

    public final int schemaVersion;

    // 1. Call Sound & Vibration Settings
    public final boolean callRingtoneEnabled;
    @NonNull public final SoundSourceType callRingtoneSource;
    @NonNull public final String callRingtoneId;
    @Nullable public final String callRingtoneCustomUri;
    @Nullable public final String callRingtoneCustomTitle;
    public final int callRingtoneVolumePercent; // 0..100 (in-app playback scaling only)
    public final boolean callVibrationEnabled;
    @NonNull public final VibrationPattern callVibrationPattern;
    public final boolean ascendingCallRingtone;
    public final boolean mandatoryIncomingCallNotifications; // protected invariant: always true

    // 2. General Sound & Vibration Settings
    public final boolean masterNotificationSoundEnabled;
    public final boolean masterNotificationVibrationEnabled;
    public final int notificationVolumePercent; // 0..100 (in-app playback scaling only)
    @NonNull public final SoundSourceType notificationSoundSource;
    @NonNull public final String notificationSoundId;
    @Nullable public final String notificationCustomUri;
    @Nullable public final String notificationCustomTitle;
    @NonNull public final VibrationPattern notificationVibrationPattern;
    public final boolean respectDeviceRingerMode;
    public final boolean notificationSoundCooldownEnabled;

    // 3. Per-Category Preferences
    @NonNull private final EnumMap<NotificationCategory, CategoryPreference> categoryPreferences;

    // 4. Background Service & Connection Notification Settings
    public final boolean backgroundSyncNotificationVisible;
    public final boolean keepBackgroundSyncActiveWhenHidden;
    public final boolean reconnectingNotificationEnabled;
    public final boolean reconnectionSoundEnabled;
    public final boolean reconnectionVibrationEnabled;
    public final boolean connectionRestoredNotificationEnabled;
    public final boolean connectionLostNotificationEnabled;
    public final boolean suppressRepeatedReconnectionAlerts;

    // 5. Advanced Controls
    public final boolean quietHoursEnabled;
    public final int quietHoursStartMinutes; // 0..1439 (e.g., 22*60 = 1320)
    public final int quietHoursEndMinutes;   // 0..1439 (e.g., 7*60  = 420)
    public final boolean respectSystemDnd;
    public final boolean hideLockScreenContent;
    public final boolean notificationBadgesEnabled;
    public final boolean notificationGroupingEnabled;

    // 6. Per-Conversation Mutes: conversationId -> epochMs (-1 = permanent)
    @NonNull private final HashMap<String, Long> conversationMutes;

    private NotificationConfig(Builder b) {
        this.schemaVersion = CURRENT_SCHEMA_VERSION;
        this.callRingtoneEnabled = b.callRingtoneEnabled;
        this.callRingtoneSource = b.callRingtoneSource;
        this.callRingtoneId = b.callRingtoneId;
        this.callRingtoneCustomUri = b.callRingtoneCustomUri;
        this.callRingtoneCustomTitle = b.callRingtoneCustomTitle;
        this.callRingtoneVolumePercent = clampPercent(b.callRingtoneVolumePercent);
        this.callVibrationEnabled = b.callVibrationEnabled;
        this.callVibrationPattern = b.callVibrationPattern;
        this.ascendingCallRingtone = b.ascendingCallRingtone;
        this.mandatoryIncomingCallNotifications = true; // Never allow disabling incoming call alerts

        this.masterNotificationSoundEnabled = b.masterNotificationSoundEnabled;
        this.masterNotificationVibrationEnabled = b.masterNotificationVibrationEnabled;
        this.notificationVolumePercent = clampPercent(b.notificationVolumePercent);
        this.notificationSoundSource = b.notificationSoundSource;
        this.notificationSoundId = b.notificationSoundId;
        this.notificationCustomUri = b.notificationCustomUri;
        this.notificationCustomTitle = b.notificationCustomTitle;
        this.notificationVibrationPattern = b.notificationVibrationPattern;
        this.respectDeviceRingerMode = b.respectDeviceRingerMode;
        this.notificationSoundCooldownEnabled = b.notificationSoundCooldownEnabled;

        this.categoryPreferences = new EnumMap<>(NotificationCategory.class);
        for (NotificationCategory cat : NotificationCategory.values()) {
            CategoryPreference pref = b.categoryPreferences.get(cat);
            if (pref == null) {
                pref = new CategoryPreference(cat.defaultEnabled, cat.defaultSoundEnabled, cat.defaultVibrationEnabled);
            } else if ((cat.isMandatoryCall || cat.isCritical) && !pref.enabled) {
                pref = pref.withEnabled(true);
            }
            this.categoryPreferences.put(cat, pref);
        }

        this.backgroundSyncNotificationVisible = b.backgroundSyncNotificationVisible;
        this.keepBackgroundSyncActiveWhenHidden = b.keepBackgroundSyncActiveWhenHidden;
        this.reconnectingNotificationEnabled = b.reconnectingNotificationEnabled;
        this.reconnectionSoundEnabled = b.reconnectionSoundEnabled;
        this.reconnectionVibrationEnabled = b.reconnectionVibrationEnabled;
        this.connectionRestoredNotificationEnabled = b.connectionRestoredNotificationEnabled;
        this.connectionLostNotificationEnabled = b.connectionLostNotificationEnabled;
        this.suppressRepeatedReconnectionAlerts = b.suppressRepeatedReconnectionAlerts;

        this.quietHoursEnabled = b.quietHoursEnabled;
        this.quietHoursStartMinutes = clampMinutes(b.quietHoursStartMinutes);
        this.quietHoursEndMinutes = clampMinutes(b.quietHoursEndMinutes);
        this.respectSystemDnd = b.respectSystemDnd;
        this.hideLockScreenContent = b.hideLockScreenContent;
        this.notificationBadgesEnabled = b.notificationBadgesEnabled;
        this.notificationGroupingEnabled = b.notificationGroupingEnabled;

        this.conversationMutes = new HashMap<>(b.conversationMutes);
    }

    private static int clampPercent(int value) {
        return Math.max(0, Math.min(100, value));
    }

    private static int clampMinutes(int minutes) {
        int m = minutes % 1440;
        return m < 0 ? m + 1440 : m;
    }

    @NonNull
    public static NotificationConfig createDefault() {
        return new Builder().build();
    }

    @NonNull
    public CategoryPreference getCategoryPreference(@NonNull NotificationCategory category) {
        CategoryPreference pref = categoryPreferences.get(category);
        if (pref == null) {
            return new CategoryPreference(
                    category.defaultEnabled,
                    category.defaultSoundEnabled,
                    category.defaultVibrationEnabled
            );
        }
        return pref;
    }

    @NonNull
    public Map<NotificationCategory, CategoryPreference> getAllCategoryPreferences() {
        return Collections.unmodifiableMap(categoryPreferences);
    }

    @NonNull
    public Map<String, Long> getConversationMutes() {
        return Collections.unmodifiableMap(conversationMutes);
    }

    @NonNull
    public Builder toBuilder() {
        return new Builder(this);
    }

    @NonNull
    public JSONObject toJson() throws JSONException {
        JSONObject root = new JSONObject();
        root.put("schema_version", schemaVersion);

        root.put("call_ringtone_enabled", callRingtoneEnabled);
        root.put("call_ringtone_source", callRingtoneSource.storageKey);
        root.put("call_ringtone_id", callRingtoneId);
        if (callRingtoneCustomUri != null) root.put("call_ringtone_custom_uri", callRingtoneCustomUri);
        if (callRingtoneCustomTitle != null) root.put("call_ringtone_custom_title", callRingtoneCustomTitle);
        root.put("call_ringtone_volume", callRingtoneVolumePercent);
        root.put("call_vibration_enabled", callVibrationEnabled);
        root.put("call_vibration_pattern", callVibrationPattern.storageKey);
        root.put("ascending_call_ringtone", ascendingCallRingtone);

        root.put("master_sound_enabled", masterNotificationSoundEnabled);
        root.put("master_vibration_enabled", masterNotificationVibrationEnabled);
        root.put("notification_volume", notificationVolumePercent);
        root.put("notif_sound_source", notificationSoundSource.storageKey);
        root.put("notif_sound_id", notificationSoundId);
        if (notificationCustomUri != null) root.put("notif_custom_uri", notificationCustomUri);
        if (notificationCustomTitle != null) root.put("notif_custom_title", notificationCustomTitle);
        root.put("notif_vibration_pattern", notificationVibrationPattern.storageKey);
        root.put("respect_device_ringer_mode", respectDeviceRingerMode);
        root.put("notif_sound_cooldown", notificationSoundCooldownEnabled);

        JSONObject cats = new JSONObject();
        for (Map.Entry<NotificationCategory, CategoryPreference> entry : categoryPreferences.entrySet()) {
            cats.put(entry.getKey().key, entry.getValue().toJson());
        }
        root.put("categories", cats);

        root.put("bg_sync_visible", backgroundSyncNotificationVisible);
        root.put("bg_sync_active_when_hidden", keepBackgroundSyncActiveWhenHidden);
        root.put("reconnecting_notif", reconnectingNotificationEnabled);
        root.put("reconnection_sound", reconnectionSoundEnabled);
        root.put("reconnection_vibration", reconnectionVibrationEnabled);
        root.put("connection_restored_notif", connectionRestoredNotificationEnabled);
        root.put("connection_lost_notif", connectionLostNotificationEnabled);
        root.put("suppress_repeated_reconnect", suppressRepeatedReconnectionAlerts);

        root.put("quiet_hours_enabled", quietHoursEnabled);
        root.put("quiet_hours_start_min", quietHoursStartMinutes);
        root.put("quiet_hours_end_min", quietHoursEndMinutes);
        root.put("respect_system_dnd", respectSystemDnd);
        root.put("hide_lockscreen_content", hideLockScreenContent);
        root.put("notif_badges_enabled", notificationBadgesEnabled);
        root.put("notif_grouping_enabled", notificationGroupingEnabled);

        JSONObject mutesJson = new JSONObject();
        for (Map.Entry<String, Long> entry : conversationMutes.entrySet()) {
            if (entry.getKey() != null && !entry.getKey().trim().isEmpty() && entry.getValue() != null) {
                mutesJson.put(entry.getKey(), entry.getValue());
            }
        }
        root.put("conversation_mutes", mutesJson);

        return root;
    }

    @NonNull
    public static NotificationConfig fromJson(@Nullable JSONObject root) {
        if (root == null) return createDefault();
        int version = root.optInt("schema_version", 0);
        // Perform forward/legacy schema migration cleanly if schemaVersion < CURRENT_SCHEMA_VERSION
        Builder b = new Builder();

        b.callRingtoneEnabled = root.optBoolean("call_ringtone_enabled", true);
        b.callRingtoneSource = SoundSourceType.fromKey(root.optString("call_ringtone_source", SoundSourceType.SYSTEM_DEFAULT.storageKey));
        b.callRingtoneId = root.optString("call_ringtone_id", SoundAssetOption.DEFAULT_RINGTONE_ID);
        if (root.has("call_ringtone_custom_uri") && !root.isNull("call_ringtone_custom_uri")) {
            b.callRingtoneCustomUri = root.optString("call_ringtone_custom_uri", null);
        }
        if (root.has("call_ringtone_custom_title") && !root.isNull("call_ringtone_custom_title")) {
            b.callRingtoneCustomTitle = root.optString("call_ringtone_custom_title", null);
        }
        b.callRingtoneVolumePercent = root.optInt("call_ringtone_volume", 85);
        b.callVibrationEnabled = root.optBoolean("call_vibration_enabled", true);
        b.callVibrationPattern = VibrationPattern.fromKey(root.optString("call_vibration_pattern", VibrationPattern.CALL_DEFAULT.storageKey), true);
        b.ascendingCallRingtone = root.optBoolean("ascending_call_ringtone", true);

        b.masterNotificationSoundEnabled = root.optBoolean("master_sound_enabled", true);
        b.masterNotificationVibrationEnabled = root.optBoolean("master_vibration_enabled", true);
        b.notificationVolumePercent = root.optInt("notification_volume", 80);
        b.notificationSoundSource = SoundSourceType.fromKey(root.optString("notif_sound_source", SoundSourceType.SYSTEM_DEFAULT.storageKey));
        b.notificationSoundId = root.optString("notif_sound_id", SoundAssetOption.DEFAULT_NOTIFICATION_ID);
        if (root.has("notif_custom_uri") && !root.isNull("notif_custom_uri")) {
            b.notificationCustomUri = root.optString("notif_custom_uri", null);
        }
        if (root.has("notif_custom_title") && !root.isNull("notif_custom_title")) {
            b.notificationCustomTitle = root.optString("notif_custom_title", null);
        }
        b.notificationVibrationPattern = VibrationPattern.fromKey(root.optString("notif_vibration_pattern", VibrationPattern.NOTIF_DEFAULT.storageKey), false);
        b.respectDeviceRingerMode = root.optBoolean("respect_device_ringer_mode", true);
        b.notificationSoundCooldownEnabled = root.optBoolean("notif_sound_cooldown", true);

        JSONObject cats = root.optJSONObject("categories");
        if (cats != null) {
            for (NotificationCategory cat : NotificationCategory.values()) {
                JSONObject catJson = cats.optJSONObject(cat.key);
                if (catJson != null) {
                    b.categoryPreferences.put(cat, CategoryPreference.fromJson(catJson, cat));
                }
            }
        }

        b.backgroundSyncNotificationVisible = root.optBoolean("bg_sync_visible", true);
        b.keepBackgroundSyncActiveWhenHidden = root.optBoolean("bg_sync_active_when_hidden", true);
        b.reconnectingNotificationEnabled = root.optBoolean("reconnecting_notif", true);
        b.reconnectionSoundEnabled = root.optBoolean("reconnection_sound", false);
        b.reconnectionVibrationEnabled = root.optBoolean("reconnection_vibration", false);
        b.connectionRestoredNotificationEnabled = root.optBoolean("connection_restored_notif", true);
        b.connectionLostNotificationEnabled = root.optBoolean("connection_lost_notif", true);
        b.suppressRepeatedReconnectionAlerts = root.optBoolean("suppress_repeated_reconnect", true);

        b.quietHoursEnabled = root.optBoolean("quiet_hours_enabled", false);
        b.quietHoursStartMinutes = root.optInt("quiet_hours_start_min", 22 * 60);
        b.quietHoursEndMinutes = root.optInt("quiet_hours_end_min", 7 * 60);
        b.respectSystemDnd = root.optBoolean("respect_system_dnd", true);
        b.hideLockScreenContent = root.optBoolean("hide_lockscreen_content", false);
        b.notificationBadgesEnabled = root.optBoolean("notif_badges_enabled", true);
        b.notificationGroupingEnabled = root.optBoolean("notif_grouping_enabled", true);

        JSONObject mutesJson = root.optJSONObject("conversation_mutes");
        if (mutesJson != null) {
            Iterator<String> keys = mutesJson.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                long val = mutesJson.optLong(key, 0L);
                if (key != null && !key.trim().isEmpty() && (val == PERMANENT_MUTE || val > 0L)) {
                    b.conversationMutes.put(key, val);
                }
            }
        }

        // Handle schema migrations cleanly if older version detected
        if (version < CURRENT_SCHEMA_VERSION) {
            b.keepBackgroundSyncActiveWhenHidden = true;
        }

        return b.build();
    }

    public static final class Builder {
        private boolean callRingtoneEnabled = true;
        private SoundSourceType callRingtoneSource = SoundSourceType.SYSTEM_DEFAULT;
        private String callRingtoneId = SoundAssetOption.DEFAULT_RINGTONE_ID;
        private String callRingtoneCustomUri = null;
        private String callRingtoneCustomTitle = null;
        private int callRingtoneVolumePercent = 85;
        private boolean callVibrationEnabled = true;
        private VibrationPattern callVibrationPattern = VibrationPattern.CALL_DEFAULT;
        private boolean ascendingCallRingtone = true;

        private boolean masterNotificationSoundEnabled = true;
        private boolean masterNotificationVibrationEnabled = true;
        private int notificationVolumePercent = 80;
        private SoundSourceType notificationSoundSource = SoundSourceType.SYSTEM_DEFAULT;
        private String notificationSoundId = SoundAssetOption.DEFAULT_NOTIFICATION_ID;
        private String notificationCustomUri = null;
        private String notificationCustomTitle = null;
        private VibrationPattern notificationVibrationPattern = VibrationPattern.NOTIF_DEFAULT;
        private boolean respectDeviceRingerMode = true;
        private boolean notificationSoundCooldownEnabled = true;

        private final EnumMap<NotificationCategory, CategoryPreference> categoryPreferences =
                new EnumMap<>(NotificationCategory.class);

        private boolean backgroundSyncNotificationVisible = true;
        private boolean keepBackgroundSyncActiveWhenHidden = true;
        private boolean reconnectingNotificationEnabled = true;
        private boolean reconnectionSoundEnabled = false;
        private boolean reconnectionVibrationEnabled = false;
        private boolean connectionRestoredNotificationEnabled = true;
        private boolean connectionLostNotificationEnabled = true;
        private boolean suppressRepeatedReconnectionAlerts = true;

        private boolean quietHoursEnabled = false;
        private int quietHoursStartMinutes = 22 * 60;
        private int quietHoursEndMinutes = 7 * 60;
        private boolean respectSystemDnd = true;
        private boolean hideLockScreenContent = false;
        private boolean notificationBadgesEnabled = true;
        private boolean notificationGroupingEnabled = true;

        private final HashMap<String, Long> conversationMutes = new HashMap<>();

        public Builder() {
            for (NotificationCategory cat : NotificationCategory.values()) {
                categoryPreferences.put(cat, new CategoryPreference(
                        cat.defaultEnabled,
                        cat.defaultSoundEnabled,
                        cat.defaultVibrationEnabled
                ));
            }
        }

        public Builder(@NonNull NotificationConfig src) {
            this.callRingtoneEnabled = src.callRingtoneEnabled;
            this.callRingtoneSource = src.callRingtoneSource;
            this.callRingtoneId = src.callRingtoneId;
            this.callRingtoneCustomUri = src.callRingtoneCustomUri;
            this.callRingtoneCustomTitle = src.callRingtoneCustomTitle;
            this.callRingtoneVolumePercent = src.callRingtoneVolumePercent;
            this.callVibrationEnabled = src.callVibrationEnabled;
            this.callVibrationPattern = src.callVibrationPattern;
            this.ascendingCallRingtone = src.ascendingCallRingtone;

            this.masterNotificationSoundEnabled = src.masterNotificationSoundEnabled;
            this.masterNotificationVibrationEnabled = src.masterNotificationVibrationEnabled;
            this.notificationVolumePercent = src.notificationVolumePercent;
            this.notificationSoundSource = src.notificationSoundSource;
            this.notificationSoundId = src.notificationSoundId;
            this.notificationCustomUri = src.notificationCustomUri;
            this.notificationCustomTitle = src.notificationCustomTitle;
            this.notificationVibrationPattern = src.notificationVibrationPattern;
            this.respectDeviceRingerMode = src.respectDeviceRingerMode;
            this.notificationSoundCooldownEnabled = src.notificationSoundCooldownEnabled;

            this.categoryPreferences.putAll(src.categoryPreferences);

            this.backgroundSyncNotificationVisible = src.backgroundSyncNotificationVisible;
            this.keepBackgroundSyncActiveWhenHidden = src.keepBackgroundSyncActiveWhenHidden;
            this.reconnectingNotificationEnabled = src.reconnectingNotificationEnabled;
            this.reconnectionSoundEnabled = src.reconnectionSoundEnabled;
            this.reconnectionVibrationEnabled = src.reconnectionVibrationEnabled;
            this.connectionRestoredNotificationEnabled = src.connectionRestoredNotificationEnabled;
            this.connectionLostNotificationEnabled = src.connectionLostNotificationEnabled;
            this.suppressRepeatedReconnectionAlerts = src.suppressRepeatedReconnectionAlerts;

            this.quietHoursEnabled = src.quietHoursEnabled;
            this.quietHoursStartMinutes = src.quietHoursStartMinutes;
            this.quietHoursEndMinutes = src.quietHoursEndMinutes;
            this.respectSystemDnd = src.respectSystemDnd;
            this.hideLockScreenContent = src.hideLockScreenContent;
            this.notificationBadgesEnabled = src.notificationBadgesEnabled;
            this.notificationGroupingEnabled = src.notificationGroupingEnabled;

            this.conversationMutes.putAll(src.conversationMutes);
        }

        public Builder setCallRingtoneEnabled(boolean v) { this.callRingtoneEnabled = v; return this; }
        public Builder setCallRingtoneSource(@NonNull SoundSourceType v) { this.callRingtoneSource = v; return this; }
        public Builder setCallRingtoneId(@NonNull String v) { this.callRingtoneId = v; return this; }
        public Builder setCallRingtoneCustomUri(@Nullable String v) { this.callRingtoneCustomUri = v; return this; }
        public Builder setCallRingtoneCustomTitle(@Nullable String v) { this.callRingtoneCustomTitle = v; return this; }
        public Builder setCallRingtoneVolumePercent(int v) { this.callRingtoneVolumePercent = v; return this; }
        public Builder setCallVibrationEnabled(boolean v) { this.callVibrationEnabled = v; return this; }
        public Builder setCallVibrationPattern(@NonNull VibrationPattern v) { this.callVibrationPattern = v; return this; }
        public Builder setAscendingCallRingtone(boolean v) { this.ascendingCallRingtone = v; return this; }

        public Builder setMasterNotificationSoundEnabled(boolean v) { this.masterNotificationSoundEnabled = v; return this; }
        public Builder setMasterNotificationVibrationEnabled(boolean v) { this.masterNotificationVibrationEnabled = v; return this; }
        public Builder setNotificationVolumePercent(int v) { this.notificationVolumePercent = v; return this; }
        public Builder setNotificationSoundSource(@NonNull SoundSourceType v) { this.notificationSoundSource = v; return this; }
        public Builder setNotificationSoundId(@NonNull String v) { this.notificationSoundId = v; return this; }
        public Builder setNotificationCustomUri(@Nullable String v) { this.notificationCustomUri = v; return this; }
        public Builder setNotificationCustomTitle(@Nullable String v) { this.notificationCustomTitle = v; return this; }
        public Builder setNotificationVibrationPattern(@NonNull VibrationPattern v) { this.notificationVibrationPattern = v; return this; }
        public Builder setRespectDeviceRingerMode(boolean v) { this.respectDeviceRingerMode = v; return this; }
        public Builder setNotificationSoundCooldownEnabled(boolean v) { this.notificationSoundCooldownEnabled = v; return this; }

        public Builder setCategoryPreference(@NonNull NotificationCategory cat, @NonNull CategoryPreference pref) {
            this.categoryPreferences.put(cat, (cat.isMandatoryCall || cat.isCritical) ? pref.withEnabled(true) : pref);
            return this;
        }

        public Builder setBackgroundSyncNotificationVisible(boolean v) { this.backgroundSyncNotificationVisible = v; return this; }
        public Builder setKeepBackgroundSyncActiveWhenHidden(boolean v) { this.keepBackgroundSyncActiveWhenHidden = v; return this; }
        public Builder setReconnectingNotificationEnabled(boolean v) { this.reconnectingNotificationEnabled = v; return this; }
        public Builder setReconnectionSoundEnabled(boolean v) { this.reconnectionSoundEnabled = v; return this; }
        public Builder setReconnectionVibrationEnabled(boolean v) { this.reconnectionVibrationEnabled = v; return this; }
        public Builder setConnectionRestoredNotificationEnabled(boolean v) { this.connectionRestoredNotificationEnabled = v; return this; }
        public Builder setConnectionLostNotificationEnabled(boolean v) { this.connectionLostNotificationEnabled = v; return this; }
        public Builder setSuppressRepeatedReconnectionAlerts(boolean v) { this.suppressRepeatedReconnectionAlerts = v; return this; }

        public Builder setQuietHoursEnabled(boolean v) { this.quietHoursEnabled = v; return this; }
        public Builder setQuietHoursStartMinutes(int v) { this.quietHoursStartMinutes = v; return this; }
        public Builder setQuietHoursEndMinutes(int v) { this.quietHoursEndMinutes = v; return this; }
        public Builder setRespectSystemDnd(boolean v) { this.respectSystemDnd = v; return this; }
        public Builder setHideLockScreenContent(boolean v) { this.hideLockScreenContent = v; return this; }
        public Builder setNotificationBadgesEnabled(boolean v) { this.notificationBadgesEnabled = v; return this; }
        public Builder setNotificationGroupingEnabled(boolean v) { this.notificationGroupingEnabled = v; return this; }

        public Builder putConversationMute(@NonNull String conversationId, long untilEpochMs) {
            this.conversationMutes.put(conversationId, untilEpochMs);
            return this;
        }

        public Builder removeConversationMute(@NonNull String conversationId) {
            this.conversationMutes.remove(conversationId);
            return this;
        }

        public Builder clearAllConversationMutes() {
            this.conversationMutes.clear();
            return this;
        }

        @NonNull
        public NotificationConfig build() {
            return new NotificationConfig(this);
        }
    }
}
