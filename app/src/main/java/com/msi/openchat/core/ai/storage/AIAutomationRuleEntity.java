package com.msi.openchat.core.ai.storage;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "ai_automation_rules")
public class AIAutomationRuleEntity {

    @PrimaryKey
    @NonNull
    public String id = "";

    @NonNull
    public String userId = "";

    @NonNull
    public String name = "";

    @NonNull
    public String description = "";

    @NonNull
    public String triggerType = "MANUAL"; // MANUAL, INCOMING_MESSAGE, CALL_MISSED, CHAT_IDLE

    @NonNull
    public String conditionJson = "{}";

    @NonNull
    public String actionStepsJson = "[]";

    public boolean enabled = true;
    public boolean requireConfirmation = true;
    public int maxSteps = 4;
    public long lastRunAtMs = 0L;

    @NonNull
    public String lastStatus = "IDLE";

    public long createdAtMs = 0L;
}
