package com.msi.openchat.core.ai.storage;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "ai_provider_configs")
public class AIProviderConfigEntity {

    @PrimaryKey
    @NonNull
    public String id = ""; // userId + ":" + providerType

    @NonNull
    public String userId = "";

    @NonNull
    public String providerType = "";

    @NonNull
    public String displayName = "";

    @NonNull
    public String endpointUrl = "";

    @NonNull
    public String chatPath = "/chat/completions";

    @NonNull
    public String modelsPath = "/models";

    public boolean enabled = true;
    public boolean autoSelectFree = true;

    @Nullable
    public String selectedModelId;

    @Nullable
    public String customHeadersJson;

    public long lastTestedAtMs = 0L;

    @NonNull
    public String lastStatus = "UNCONFIGURED";

    public boolean isVerifiedEndpoint = false;
    public long updatedAtMs = 0L;
}
