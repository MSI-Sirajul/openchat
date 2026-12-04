package com.msi.openchat.core.notification;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.StringRes;

import com.example.R;
import com.msi.openchat.core.common.Constants;

/**
 * Defines all notification categories managed by OpenChat, along with their
 * safety guarantees (mandatory incoming calls and critical security/account alerts),
 * default behaviors, and Android NotificationChannel mappings.
 */
public enum NotificationCategory {
    INCOMING_AUDIO_CALL(
            "incoming_audio_call",
            Constants.CHANNEL_INCOMING_CALLS,
            R.string.notif_cat_incoming_audio_call,
            R.string.notif_cat_incoming_audio_call_desc,
            R.drawable.outline_call_24,
            true,
            true,
            true,
            true,
            true
    ),
    INCOMING_VIDEO_CALL(
            "incoming_video_call",
            Constants.CHANNEL_INCOMING_VIDEO_CALLS,
            R.string.notif_cat_incoming_video_call,
            R.string.notif_cat_incoming_video_call_desc,
            R.drawable.ic_video_call_24,
            true,
            true,
            true,
            true,
            true
    ),
    INCOMING_MESSAGES(
            "incoming_messages",
            Constants.CHANNEL_MESSAGES,
            R.string.notif_cat_incoming_messages,
            R.string.notif_cat_incoming_messages_desc,
            R.drawable.ic_chat_24,
            false,
            false,
            true,
            true,
            true
    ),
    GROUP_MESSAGES(
            "group_messages",
            Constants.CHANNEL_GROUP_MESSAGES,
            R.string.notif_cat_group_messages,
            R.string.notif_cat_group_messages_desc,
            R.drawable.ic_group_24,
            false,
            false,
            true,
            true,
            true
    ),
    INCOMING_FRIEND_REQUESTS(
            "incoming_friend_requests",
            Constants.CHANNEL_FRIEND_REQUESTS,
            R.string.notif_cat_friend_requests,
            R.string.notif_cat_friend_requests_desc,
            R.drawable.ic_person_add_24,
            false,
            false,
            true,
            true,
            true
    ),
    FRIEND_REQUEST_ACCEPTED(
            "friend_request_accepted",
            Constants.CHANNEL_FRIEND_ACCEPTED,
            R.string.notif_cat_friend_accepted,
            R.string.notif_cat_friend_accepted_desc,
            R.drawable.ic_check_24,
            false,
            false,
            true,
            true,
            true
    ),
    NEW_FRIEND_ADDED(
            "new_friend_added",
            Constants.CHANNEL_FRIENDS,
            R.string.notif_cat_new_friend_added,
            R.string.notif_cat_new_friend_added_desc,
            R.drawable.ic_person_24,
            false,
            false,
            true,
            true,
            true
    ),
    MISSED_AUDIO_CALLS(
            "missed_audio_calls",
            Constants.CHANNEL_MISSED_CALLS,
            R.string.notif_cat_missed_audio_calls,
            R.string.notif_cat_missed_audio_calls_desc,
            R.drawable.ic_call_missed_24,
            false,
            false,
            true,
            true,
            true
    ),
    MISSED_VIDEO_CALLS(
            "missed_video_calls",
            Constants.CHANNEL_MISSED_VIDEO_CALLS,
            R.string.notif_cat_missed_video_calls,
            R.string.notif_cat_missed_video_calls_desc,
            R.drawable.ic_video_call_24,
            false,
            false,
            true,
            true,
            true
    ),
    NEW_FEATURE_ANNOUNCEMENTS(
            "new_feature_announcements",
            Constants.CHANNEL_ANNOUNCEMENTS,
            R.string.notif_cat_announcements,
            R.string.notif_cat_announcements_desc,
            R.drawable.ic_sparkles_24,
            false,
            false,
            true,
            false,
            false
    ),
    APP_UPDATES(
            "app_updates",
            Constants.CHANNEL_APP_UPDATES,
            R.string.notif_cat_app_updates,
            R.string.notif_cat_app_updates_desc,
            R.drawable.ic_download_24,
            false,
            false,
            true,
            false,
            false
    ),
    SECURITY_ALERTS(
            "security_alerts",
            Constants.CHANNEL_SECURITY_ALERTS,
            R.string.notif_cat_security_alerts,
            R.string.notif_cat_security_alerts_desc,
            R.drawable.ic_security_24,
            false,
            true,
            true,
            true,
            true
    ),
    IMPORTANT_ACCOUNT_NOTIFICATIONS(
            "important_account_notifications",
            Constants.CHANNEL_IMPORTANT_ACCOUNT,
            R.string.notif_cat_important_account,
            R.string.notif_cat_important_account_desc,
            R.drawable.ic_notifications_24,
            false,
            true,
            true,
            true,
            true
    );

    @NonNull
    public final String key;
    @NonNull
    public final String channelId;
    @StringRes
    public final int titleRes;
    @StringRes
    public final int descriptionRes;
    @DrawableRes
    public final int iconRes;
    public final boolean isMandatoryCall;
    public final boolean isCritical;
    public final boolean defaultEnabled;
    public final boolean defaultSoundEnabled;
    public final boolean defaultVibrationEnabled;

    NotificationCategory(
            @NonNull String key,
            @NonNull String channelId,
            @StringRes int titleRes,
            @StringRes int descriptionRes,
            @DrawableRes int iconRes,
            boolean isMandatoryCall,
            boolean isCritical,
            boolean defaultEnabled,
            boolean defaultSoundEnabled,
            boolean defaultVibrationEnabled
    ) {
        this.key = key;
        this.channelId = channelId;
        this.titleRes = titleRes;
        this.descriptionRes = descriptionRes;
        this.iconRes = iconRes;
        this.isMandatoryCall = isMandatoryCall;
        this.isCritical = isCritical;
        this.defaultEnabled = defaultEnabled;
        this.defaultSoundEnabled = defaultSoundEnabled;
        this.defaultVibrationEnabled = defaultVibrationEnabled;
    }

    /**
     * Returns true if this category should appear in the user-editable
     * Notification Categories list inside Sound & Notification Settings.
     * Incoming calls are managed in the dedicated Call Sound & Vibration section
     * and kept protected as mandatory.
     */
    public boolean isListedInCategorySection() {
        return !isMandatoryCall;
    }

    public boolean isCallCategory() {
        return this == INCOMING_AUDIO_CALL || this == INCOMING_VIDEO_CALL;
    }

    @NonNull
    public static NotificationCategory fromKey(@NonNull String key) {
        for (NotificationCategory c : values()) {
            if (c.key.equals(key)) {
                return c;
            }
        }
        return INCOMING_MESSAGES;
    }
}
