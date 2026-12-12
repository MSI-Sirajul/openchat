package com.msi.openchat.core.ai.storage;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "ai_model_cache")
public class AIModelCacheEntity {

    @PrimaryKey
    @NonNull
    public String cacheKey = ""; // userId + ":" + providerType + ":" + modelId

    @NonNull
    public String userId = "";

    @NonNull
    public String providerType = "";

    @NonNull
    public String modelId = "";

    @NonNull
    public String displayName = "";

    @NonNull
    public String description = "";

    @NonNull
    public String capabilitiesJson = "{}";

    @NonNull
    public String pricingStatus = "UNKNOWN_PRICING";

    @NonNull
    public String availabilityStatus = "AVAILABLE";

    public boolean isVerifiedFree = false;
    public long lastVerifiedAtMs = 0L;
}
