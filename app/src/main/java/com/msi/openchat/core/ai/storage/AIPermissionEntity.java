package com.msi.openchat.core.ai.storage;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "ai_permissions")
public class AIPermissionEntity {

    @PrimaryKey
    @NonNull
    public String permKey = ""; // userId + ":" + category

    @NonNull
    public String userId = "";

    @NonNull
    public String category = "";

    public boolean granted = false;
    public boolean requireConfirmation = true;
    public long updatedAtMs = 0L;
}
