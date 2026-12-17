package com.msi.openchat.core.ai.storage;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.Entity;
import androidx.room.ForeignKey;
import androidx.room.Index;
import androidx.room.PrimaryKey;

@Entity(
        tableName = "ai_chat_messages",
        foreignKeys = @ForeignKey(
                entity = AiChatSessionEntity.class,
                parentColumns = "id",
                childColumns = "sessionId",
                onDelete = ForeignKey.CASCADE
        ),
        indices = {
                @Index(value = {"sessionId", "createdAtMs"}),
                @Index(value = {"userId"})
        }
)
public class AiChatMessageEntity {

    @PrimaryKey
    @NonNull
    public String id = "";

    @NonNull
    public String sessionId = "";

    @NonNull
    public String userId = "";

    public boolean isUser = false;

    @NonNull
    public String content = "";

    @NonNull
    public String modelOption = "CHAT";

    @Nullable
    public String resolvedAgentLabel;

    public long createdAtMs = 0L;
}
