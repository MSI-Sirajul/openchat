package com.msi.openchat.feature.ai.settings;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import com.example.R;

/**
 * Enumerates all 12 native XML screens within OpenChat AI Studio.
 */
public enum OpenChatAISettingsSection {
    DASHBOARD("dashboard", R.string.ai_sec_dashboard, 0, R.drawable.ic_sparkles_24),
    GLOBAL_AI("global_ai", R.string.ai_sec_global, R.string.ai_dash_global_desc, R.drawable.ic_public_globe_24),
    PERSONAL_AI("personal_ai", R.string.ai_sec_personal, R.string.ai_dash_personal_desc, R.drawable.ic_person_24),
    PROVIDERS("providers", R.string.ai_sec_providers, R.string.ai_dash_provider_desc, R.drawable.ic_sync_24),
    MODEL_DISCOVERY("model_discovery", R.string.ai_sec_discovery, R.string.ai_dash_discovery_desc, R.drawable.ic_search_24),
    MODEL_SELECTION("model_selection", R.string.ai_sec_model_select, R.string.ai_dash_model_desc, R.drawable.ic_widgets_24),
    CUSTOM_ENDPOINT("custom_endpoint", R.string.ai_sec_custom_endpoint, R.string.ai_dash_custom_desc, R.drawable.ic_key_24),
    PERMISSIONS("permissions", R.string.ai_sec_permissions, R.string.ai_dash_perms_desc, R.drawable.ic_security_24),
    THEME_CONTROL("theme_control", R.string.ai_sec_theme, R.string.ai_dash_theme_desc, R.drawable.ic_palette_24),
    AUTOMATION("automation", R.string.ai_sec_automation, R.string.ai_dash_auto_desc, R.drawable.ic_timer_24),
    MEMORY_CONTEXT("memory_context", R.string.ai_sec_memory, R.string.ai_dash_memory_desc, R.drawable.ic_file_24),
    USAGE_DIAGNOSTICS("usage_diagnostics", R.string.ai_sec_diagnostics, R.string.ai_dash_diag_desc, R.drawable.ic_settings_24),
    CAPABILITIES("capabilities", R.string.ai_sec_capabilities, R.string.ai_dash_caps_desc, R.drawable.ic_info_24);

    @NonNull public final String key;
    @StringRes public final int titleRes;
    @StringRes public final int descRes;
    @DrawableRes public final int iconRes;

    OpenChatAISettingsSection(
            @NonNull String key,
            @StringRes int titleRes,
            @StringRes int descRes,
            @DrawableRes int iconRes
    ) {
        this.key = key;
        this.titleRes = titleRes;
        this.descRes = descRes;
        this.iconRes = iconRes;
    }

    @NonNull
    public static OpenChatAISettingsSection fromKey(@Nullable String raw) {
        if (raw != null) {
            for (OpenChatAISettingsSection s : values()) {
                if (s.key.equalsIgnoreCase(raw.trim())) return s;
            }
        }
        return DASHBOARD;
    }
}
