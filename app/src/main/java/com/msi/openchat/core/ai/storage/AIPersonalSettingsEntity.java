package com.msi.openchat.core.ai.storage;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "ai_personal_settings")
public class AIPersonalSettingsEntity {

    @PrimaryKey
    @NonNull
    public String userId = "";

    @NonNull
    public String activeProvider = "gemini";

    @NonNull
    public String executionMode = "BALANCED"; // FAST, BALANCED, ADVANCED

    @NonNull
    public String personality = "HELPFUL"; // HELPFUL, PROFESSIONAL, CONCISE, FRIENDLY, CREATIVE

    @NonNull
    public String responseLength = "BALANCED"; // SHORT, BALANCED, DETAILED

    @NonNull
    public String responseLanguage = "Auto";

    public boolean memoryEnabled = true;
    public boolean userProfileMemoryEnabled = true;
    public boolean conversationMemoryEnabled = true;
    public boolean taskMemoryEnabled = true;

    public boolean smartSuggestionsEnabled = true;
    public boolean messageAssistanceEnabled = true;
    public boolean friendSearchEnabled = true;
    public boolean themeAssistanceEnabled = true;
    public boolean automationEnabled = true;

    public boolean streamingEnabled = true;
    public boolean allowFallback = true;
    public boolean syncPreferencesWithAccount = false;

    public boolean globalAiEnabled = false;
    public boolean externalSearchEnabled = true;
    public boolean webReaderEnabled = true;
    public boolean externalCommandEnabled = true;
    public boolean autoCloudSyncEnabled = true;

    public long updatedAtMs = 0L;
}
