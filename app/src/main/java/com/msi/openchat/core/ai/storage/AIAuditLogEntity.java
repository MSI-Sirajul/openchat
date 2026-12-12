package com.msi.openchat.core.ai.storage;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "ai_audit_logs")
public class AIAuditLogEntity {

    @PrimaryKey(autoGenerate = true)
    public long id;

    @NonNull
    public String userId = "";

    @NonNull
    public String eventType = "";

    @NonNull
    public String toolName = "";

    @NonNull
    public String permissionCategory = "";

    @NonNull
    public String outcome = "ALLOWED"; // ALLOWED, DENIED, CONFIRMED, CANCELLED, FAILED, BLOCKED_INJECTION

    @NonNull
    public String summary = "";

    @NonNull
    public String detailsJson = "{}";

    public long timestampMs = 0L;
}
