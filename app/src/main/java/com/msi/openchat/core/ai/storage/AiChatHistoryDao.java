package com.msi.openchat.core.ai.storage;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import androidx.room.Update;

import java.util.List;

@Dao
public interface AiChatHistoryDao {

    @Query("SELECT * FROM ai_chat_sessions WHERE userId = :userId ORDER BY updatedAtMs DESC")
    List<AiChatSessionEntity> getSessionsForUser(@NonNull String userId);

    @Nullable
    @Query("SELECT * FROM ai_chat_sessions WHERE id = :sessionId AND userId = :userId LIMIT 1")
    AiChatSessionEntity getSessionById(@NonNull String sessionId, @NonNull String userId);

    @Query("SELECT * FROM ai_chat_messages WHERE sessionId = :sessionId AND userId = :userId ORDER BY createdAtMs ASC")
    List<AiChatMessageEntity> getMessagesForSession(@NonNull String sessionId, @NonNull String userId);

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    void insertSession(@NonNull AiChatSessionEntity session);

    @Update
    void updateSession(@NonNull AiChatSessionEntity session);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsertMessage(@NonNull AiChatMessageEntity message);

    @Query("DELETE FROM ai_chat_sessions WHERE id = :sessionId AND userId = :userId")
    void deleteSessionById(@NonNull String sessionId, @NonNull String userId);

    @Query("DELETE FROM ai_chat_sessions WHERE userId = :userId AND id IN (:sessionIds)")
    void deleteSessionsByIds(@NonNull List<String> sessionIds, @NonNull String userId);

    @Query("DELETE FROM ai_chat_sessions WHERE userId = :userId")
    void deleteAllSessionsForUser(@NonNull String userId);
}
