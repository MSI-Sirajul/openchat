package com.msi.openchat.core.ai.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.msi.openchat.core.ai.provider.AIProviderType;
import com.msi.openchat.core.ai.request.AIExecutionMode;
import com.msi.openchat.core.ai.storage.AIModelCacheEntity;
import com.msi.openchat.core.ai.storage.AIProviderDao;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Manages cached and discovered AI models per provider/user, capability metadata,
 * strict verified-free filtering, and smart default/fallback selection.
 */
public final class AIModelManager {

    public enum PricingFilter {
        ALL,
        VERIFIED_FREE_ONLY,
        PAID_ONLY,
        UNKNOWN_PRICING_ONLY
    }

    public static final class CapabilityCheck {
        public final boolean compatible;
        @NonNull public final String reason;

        public CapabilityCheck(boolean compatible, @NonNull String reason) {
            this.compatible = compatible;
            this.reason = reason;
        }
    }

    private final AIProviderDao providerDao;

    public AIModelManager(@NonNull AIProviderDao providerDao) {
        this.providerDao = providerDao;
    }

    public void cacheModels(
            @NonNull String userId,
            @NonNull AIProviderType providerType,
            @NonNull List<AIModelInfo> models
    ) {
        providerDao.deleteModelsForProvider(userId, providerType.storageKey);
        if (models.isEmpty()) return;
        List<AIModelCacheEntity> entities = new ArrayList<>(models.size());
        for (AIModelInfo info : models) {
            AIModelCacheEntity e = new AIModelCacheEntity();
            e.cacheKey = cacheKey(userId, providerType, info.modelId);
            e.userId = userId;
            e.providerType = providerType.storageKey;
            e.modelId = info.modelId;
            e.displayName = info.displayName;
            e.description = info.description;
            e.capabilitiesJson = info.capabilities.toJson().toString();
            e.pricingStatus = info.capabilities.pricing.status.name();
            e.availabilityStatus = info.capabilities.availabilityStatus.name();
            e.isVerifiedFree = info.isVerifiedFree();
            e.lastVerifiedAtMs = info.lastVerifiedAtMs;
            entities.add(e);
        }
        providerDao.upsertModels(entities);
    }

    @NonNull
    public List<AIModelInfo> getCachedModels(
            @NonNull String userId,
            @NonNull AIProviderType providerType
    ) {
        List<AIModelCacheEntity> rows = providerDao.getCachedModels(userId, providerType.storageKey);
        List<AIModelInfo> out = new ArrayList<>(rows.size());
        for (AIModelCacheEntity row : rows) {
            out.add(fromEntity(row, providerType));
        }
        return out;
    }

    @Nullable
    public AIModelInfo findModel(
            @NonNull String userId,
            @NonNull AIProviderType providerType,
            @NonNull String modelId
    ) {
        AIModelCacheEntity entity = providerDao.getCachedModel(cacheKey(userId, providerType, modelId));
        return entity != null ? fromEntity(entity, providerType) : null;
    }

    @NonNull
    public List<AIModelInfo> getVerifiedFreeModels(
            @NonNull String userId,
            @NonNull AIProviderType providerType
    ) {
        return filterModels(
                getCachedModels(userId, providerType),
                PricingFilter.VERIFIED_FREE_ONLY,
                false,
                false,
                false,
                null
        );
    }

    @NonNull
    public List<AIModelInfo> filterModels(
            @NonNull List<AIModelInfo> source,
            @NonNull PricingFilter pricingFilter,
            boolean requireVision,
            boolean requireAudio,
            boolean requireTools,
            @Nullable String query
    ) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.US);
        List<AIModelInfo> result = new ArrayList<>();
        for (AIModelInfo info : source) {
            switch (pricingFilter) {
                case VERIFIED_FREE_ONLY:
                    if (!info.isVerifiedFree()) continue;
                    break;
                case PAID_ONLY:
                    if (info.capabilities.pricing.status != PricingInfo.PricingStatus.PAID) continue;
                    break;
                case UNKNOWN_PRICING_ONLY:
                    if (info.capabilities.pricing.status != PricingInfo.PricingStatus.UNKNOWN_PRICING) continue;
                    break;
                case ALL:
                default:
                    break;
            }
            if (requireVision && !info.capabilities.imageUnderstanding) continue;
            if (requireAudio && !info.capabilities.audioCapabilities) continue;
            if (requireTools && !info.capabilities.functionCallingSupported) continue;
            if (!q.isEmpty()) {
                boolean matchId = info.modelId.toLowerCase(Locale.US).contains(q);
                boolean matchName = info.displayName.toLowerCase(Locale.US).contains(q);
                boolean matchDesc = info.description.toLowerCase(Locale.US).contains(q);
                if (!matchId && !matchName && !matchDesc) continue;
            }
            result.add(info);
        }
        return result;
    }

    @NonNull
    public CapabilityCheck checkCapabilities(
            @Nullable ModelCapabilities caps,
            boolean requireVision,
            boolean requireAudio,
            boolean requireTools,
            boolean requireJson
    ) {
        if (caps == null) {
            return new CapabilityCheck(true, "Capabilities uncached; proceeding with conservative defaults.");
        }
        if (caps.availabilityStatus == ModelAvailabilityStatus.UNAVAILABLE) {
            return new CapabilityCheck(false, "Selected model is currently marked unavailable.");
        }
        if (requireVision && !caps.imageUnderstanding) {
            return new CapabilityCheck(false, "Selected model does not support image understanding.");
        }
        if (requireAudio && !caps.audioCapabilities) {
            return new CapabilityCheck(false, "Selected model does not support audio input.");
        }
        if (requireTools && !caps.functionCallingSupported) {
            return new CapabilityCheck(false, "Selected model does not support function/tool calling.");
        }
        if (requireJson && !caps.structuredOutputSupported) {
            return new CapabilityCheck(false, "Selected model does not guarantee structured JSON output.");
        }
        return new CapabilityCheck(true, "All required capabilities supported.");
    }

    @Nullable
    public String resolveEffectiveModelId(
            @NonNull String userId,
            @NonNull AIProviderType providerType,
            @Nullable String explicitModelId,
            boolean autoSelectFree,
            @NonNull AIExecutionMode mode,
            boolean requireTools,
            boolean requireVision
    ) {
        List<AIModelInfo> cached = getCachedModels(userId, providerType);
        if (explicitModelId != null && !explicitModelId.trim().isEmpty()) {
            String trimmed = explicitModelId.trim();
            if (providerType == AIProviderType.OPENROUTER && autoSelectFree) {
                // In Automatic Free mode, ignore stale manual choice if a better verified-free model fits
            } else {
                return trimmed;
            }
        }

        if (providerType == AIProviderType.OPENROUTER) {
            List<AIModelInfo> free = filterModels(
                    cached, PricingFilter.VERIFIED_FREE_ONLY, requireVision, false, requireTools, null
            );
            if (free.isEmpty()) {
                free = filterModels(
                        cached, PricingFilter.VERIFIED_FREE_ONLY, false, false, false, null
                );
            }
            if (!free.isEmpty()) {
                return pickBestScoredModel(free, mode, requireTools, requireVision).modelId;
            }
            return explicitModelId != null && !explicitModelId.trim().isEmpty()
                    ? explicitModelId.trim()
                    : null;
        }

        if (!cached.isEmpty()) {
            return pickBestScoredModel(cached, mode, requireTools, requireVision).modelId;
        }

        if (providerType == AIProviderType.GEMINI) {
            return mode == AIExecutionMode.FAST ? "gemini-2.5-flash-lite" : "gemini-2.5-flash";
        }
        return null;
    }

    @NonNull
    private static AIModelInfo pickBestScoredModel(
            @NonNull List<AIModelInfo> candidates,
            @NonNull AIExecutionMode mode,
            boolean requireTools,
            boolean requireVision
    ) {
        AIModelInfo best = candidates.get(0);
        int bestScore = Integer.MIN_VALUE;
        for (AIModelInfo info : candidates) {
            if (info.capabilities.availabilityStatus == ModelAvailabilityStatus.UNAVAILABLE) continue;
            int score = 0;
            String lower = info.modelId.toLowerCase(Locale.US);
            if (info.capabilities.availabilityStatus == ModelAvailabilityStatus.AVAILABLE) score += 25;
            if (requireTools && info.capabilities.functionCallingSupported) score += 40;
            if (requireVision && info.capabilities.imageUnderstanding) score += 30;
            if (info.capabilities.streamingSupported) score += 10;
            if (mode == AIExecutionMode.FAST && (lower.contains("lite") || lower.contains("mini") || lower.contains("flash"))) {
                score += 20;
            } else if (mode == AIExecutionMode.ADVANCED && (lower.contains("pro") || lower.contains("70b") || lower.contains("reasoning"))) {
                score += 20;
            }
            score += Math.min(20, info.capabilities.contextLength / 8192);
            if (score > bestScore) {
                bestScore = score;
                best = info;
            }
        }
        return best;
    }

    @NonNull
    private static AIModelInfo fromEntity(
            @NonNull AIModelCacheEntity e,
            @NonNull AIProviderType providerType
    ) {
        ModelCapabilities caps;
        try {
            caps = ModelCapabilities.fromJson(new JSONObject(e.capabilitiesJson));
        } catch (Exception ex) {
            caps = new ModelCapabilities.Builder().build();
        }
        return new AIModelInfo(
                providerType,
                e.modelId,
                e.displayName,
                e.description,
                caps,
                e.lastVerifiedAtMs
        );
    }

    @NonNull
    public static String cacheKey(
            @NonNull String userId,
            @NonNull AIProviderType providerType,
            @NonNull String modelId
    ) {
        String cleanUser = userId.trim().replaceAll("[^a-zA-Z0-9_]", "_");
        return (cleanUser.isEmpty() ? "guest" : cleanUser)
                + ":" + providerType.storageKey
                + ":" + modelId.trim();
    }
}
