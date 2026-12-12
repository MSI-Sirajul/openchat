package com.msi.openchat.core.ai.storage;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "ai_memories")
public class AIMemoryEntity {

    @PrimaryKey
    @NonNull
    public String id = "";

    @NonNull
    public String userId = "";

    @NonNull
    public String category = "CONVERSATION"; // USER_PROFILE, CONVERSATION, TASK_AUTOMATION

    @NonNull
    public String title = "";

    @NonNull
    public String content = "";

    @Nullable
    public String sourceConversationId;

    public int importance = 1;
    public boolean syncWithAccount = false;
    public long createdAtMs = 0L;
    public long updatedAtMs = 0L;
}
