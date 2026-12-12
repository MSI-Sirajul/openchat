package com.msi.openchat.core.ai.storage;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import java.util.List;

@Dao
public interface AILogDao {

    @Insert
    long insertUsageLog(@NonNull AIUsageLogEntity log);

    @Query("SELECT * FROM ai_usage_logs WHERE userId = :userId ORDER BY timestampMs DESC LIMIT :limit")
    List<AIUsageLogEntity> getRecentUsageLogs(@NonNull String userId, int limit);

    @Query("SELECT COUNT(*) FROM ai_usage_logs WHERE userId = :userId")
    int getTotalRequestCount(@NonNull String userId);

    @Query("SELECT COUNT(*) FROM ai_usage_logs WHERE userId = :userId AND success = 1")
    int getSuccessRequestCount(@NonNull String userId);

    @Query("SELECT COALESCE(SUM(totalTokens), 0) FROM ai_usage_logs WHERE userId = :userId")
    long getTotalTokensUsed(@NonNull String userId);

    @Query("DELETE FROM ai_usage_logs WHERE userId = :userId")
    void clearUsageLogsForUser(@NonNull String userId);

    @Insert
    long insertAuditLog(@NonNull AIAuditLogEntity log);

    @Query("SELECT * FROM ai_audit_logs WHERE userId = :userId ORDER BY timestampMs DESC LIMIT :limit")
    List<AIAuditLogEntity> getRecentAuditLogs(@NonNull String userId, int limit);

    @Query("DELETE FROM ai_audit_logs WHERE userId = :userId")
    void clearAuditLogsForUser(@NonNull String userId);

    @Query("SELECT * FROM ai_automation_rules WHERE userId = :userId ORDER BY createdAtMs DESC")
    List<AIAutomationRuleEntity> getAutomationRulesForUser(@NonNull String userId);

    @Query("SELECT * FROM ai_automation_rules WHERE id = :id AND userId = :userId LIMIT 1")
    @Nullable
    AIAutomationRuleEntity getAutomationRule(@NonNull String userId, @NonNull String id);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsertAutomationRule(@NonNull AIAutomationRuleEntity rule);

    @Query("DELETE FROM ai_automation_rules WHERE id = :id AND userId = :userId")
    void deleteAutomationRule(@NonNull String userId, @NonNull String id);

    @Query("DELETE FROM ai_automation_rules WHERE userId = :userId")
    void clearAutomationRulesForUser(@NonNull String userId);
}
