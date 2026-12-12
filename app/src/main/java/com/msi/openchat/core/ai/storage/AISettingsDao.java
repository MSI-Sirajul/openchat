package com.msi.openchat.core.ai.storage;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import java.util.List;

@Dao
public interface AISettingsDao {

    @Query("SELECT * FROM ai_personal_settings WHERE userId = :userId LIMIT 1")
    @Nullable
    AIPersonalSettingsEntity getPersonalSettings(@NonNull String userId);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsertPersonalSettings(@NonNull AIPersonalSettingsEntity settings);

    @Query("SELECT * FROM ai_permissions WHERE userId = :userId")
    List<AIPermissionEntity> getPermissionsForUser(@NonNull String userId);

    @Query("SELECT * FROM ai_permissions WHERE permKey = :permKey LIMIT 1")
    @Nullable
    AIPermissionEntity getPermission(@NonNull String permKey);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsertPermission(@NonNull AIPermissionEntity permission);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsertPermissions(@NonNull List<AIPermissionEntity> permissions);

    @Query("DELETE FROM ai_permissions WHERE userId = :userId")
    void clearPermissionsForUser(@NonNull String userId);
}
