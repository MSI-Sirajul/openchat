package com.msi.openchat.core.ai.usage;

import androidx.annotation.NonNull;

import com.msi.openchat.core.ai.provider.AIProviderType;
import com.msi.openchat.core.ai.request.AIExecutionMode;
import com.msi.openchat.core.ai.storage.AILogDao;
import com.msi.openchat.core.ai.storage.AIUsageLogEntity;

import java.util.List;

/**
 * Tracks AI token estimates, request counts, latency, and error rates per user in Room.
 */
public final class AIUsageManager {

    public static final class UsageSummary {
        public final int totalRequests;
        public final int successfulRequests;
        public final long totalTokens;
        public final long avgLatencyMs;

        public UsageSummary(int totalRequests, int successfulRequests, long totalTokens, long avgLatencyMs) {
            this.totalRequests = totalRequests;
            this.successfulRequests = successfulRequests;
            this.totalTokens = totalTokens;
            this.avgLatencyMs = avgLatencyMs;
        }
    }

    private final AILogDao logDao;

    public AIUsageManager(@NonNull AILogDao logDao) {
        this.logDao = logDao;
    }

    public void recordRequest(
            @NonNull String userId,
            @NonNull AIProviderType providerType,
            @NonNull String modelId,
            @NonNull AIExecutionMode mode,
            @NonNull String requestType,
            int promptTokens,
            int completionTokens,
            long latencyMs,
            boolean success,
            @NonNull String errorCode
    ) {
        AIUsageLogEntity entity = new AIUsageLogEntity();
        entity.userId = userId;
        entity.providerType = providerType.storageKey;
        entity.modelId = modelId;
        entity.executionMode = mode.name();
        entity.requestType = requestType;
        entity.promptTokens = Math.max(0, promptTokens);
        entity.completionTokens = Math.max(0, completionTokens);
        entity.totalTokens = entity.promptTokens + entity.completionTokens;
        entity.latencyMs = Math.max(0L, latencyMs);
        entity.success = success;
        entity.errorCode = errorCode;
        entity.timestampMs = System.currentTimeMillis();
        logDao.insertUsageLog(entity);
    }

    @NonNull
    public UsageSummary getSummary(@NonNull String userId) {
        int total = logDao.getTotalRequestCount(userId);
        int ok = logDao.getSuccessRequestCount(userId);
        long tokens = logDao.getTotalTokensUsed(userId);
        List<AIUsageLogEntity> recent = logDao.getRecentUsageLogs(userId, 50);
        long sumLatency = 0L;
        for (AIUsageLogEntity e : recent) {
            sumLatency += e.latencyMs;
        }
        long avgLatency = recent.isEmpty() ? 0L : (sumLatency / recent.size());
        return new UsageSummary(total, ok, tokens, avgLatency);
    }

    @NonNull
    public List<AIUsageLogEntity> getRecentLogs(@NonNull String userId, int limit) {
        return logDao.getRecentUsageLogs(userId, Math.max(1, limit));
    }

    public void clearUsage(@NonNull String userId) {
        logDao.clearUsageLogsForUser(userId);
    }
}
