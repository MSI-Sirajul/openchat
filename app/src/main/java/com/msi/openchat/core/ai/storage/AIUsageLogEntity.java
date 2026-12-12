package com.msi.openchat.core.ai.storage;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "ai_usage_logs")
public class AIUsageLogEntity {

    @PrimaryKey(autoGenerate = true)
    public long id;

    @NonNull
    public String userId = "";

    @NonNull
    public String providerType = "";

    @NonNull
    public String modelId = "";

    @NonNull
    public String executionMode = "BALANCED";

    @NonNull
    public String requestType = "CHAT";

    public int promptTokens = 0;
    public int completionTokens = 0;
    public int totalTokens = 0;
    public long latencyMs = 0L;
    public boolean success = true;

    @NonNull
    public String errorCode = "NONE";

    public long timestampMs = 0L;
}
