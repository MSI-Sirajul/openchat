package com.msi.openchat.core.ai.storage;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import java.util.List;

@Dao
public interface AIProviderDao {

    @Query("SELECT * FROM ai_provider_configs WHERE userId = :userId")
    List<AIProviderConfigEntity> getProviderConfigsForUser(@NonNull String userId);

    @Query("SELECT * FROM ai_provider_configs WHERE id = :id LIMIT 1")
    @Nullable
    AIProviderConfigEntity getProviderConfig(@NonNull String id);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsertProviderConfig(@NonNull AIProviderConfigEntity config);

    @Query("DELETE FROM ai_provider_configs WHERE userId = :userId")
    void clearProviderConfigsForUser(@NonNull String userId);

    @Query("SELECT * FROM ai_model_cache WHERE userId = :userId AND providerType = :providerType ORDER BY isVerifiedFree DESC, displayName ASC")
    List<AIModelCacheEntity> getCachedModels(@NonNull String userId, @NonNull String providerType);

    @Query("SELECT * FROM ai_model_cache WHERE cacheKey = :cacheKey LIMIT 1")
    @Nullable
    AIModelCacheEntity getCachedModel(@NonNull String cacheKey);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsertModels(@NonNull List<AIModelCacheEntity> models);

    @Query("DELETE FROM ai_model_cache WHERE userId = :userId AND providerType = :providerType")
    void deleteModelsForProvider(@NonNull String userId, @NonNull String providerType);
}
