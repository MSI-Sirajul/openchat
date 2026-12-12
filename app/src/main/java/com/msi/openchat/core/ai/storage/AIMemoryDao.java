package com.msi.openchat.core.ai.storage;

import androidx.annotation.NonNull;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import java.util.List;

@Dao
public interface AIMemoryDao {

    @Query("SELECT * FROM ai_memories WHERE userId = :userId ORDER BY updatedAtMs DESC")
    List<AIMemoryEntity> getAllMemoriesForUser(@NonNull String userId);

    @Query("SELECT * FROM ai_memories WHERE userId = :userId AND category = :category ORDER BY updatedAtMs DESC")
    List<AIMemoryEntity> getMemoriesByCategory(@NonNull String userId, @NonNull String category);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsertMemory(@NonNull AIMemoryEntity memory);

    @Query("DELETE FROM ai_memories WHERE id = :id AND userId = :userId")
    void deleteMemory(@NonNull String userId, @NonNull String id);

    @Query("DELETE FROM ai_memories WHERE userId = :userId AND category = :category")
    void deleteMemoriesByCategory(@NonNull String userId, @NonNull String category);

    @Query("DELETE FROM ai_memories WHERE userId = :userId")
    void clearAllMemoriesForUser(@NonNull String userId);
}
