package com.msi.openchat.core.ai.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.msi.openchat.core.ai.provider.AIProviderType;
import com.msi.openchat.core.ai.request.AIExecutionMode;
import com.msi.openchat.core.ai.storage.AIModelCacheEntity;
import com.msi.openchat.core.ai.storage.AIProviderDao;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages cached and discovered AI models per provider/user with hot in-memory caching,
 * capability metadata, strict verified-free filtering, ranked model scoring, and smart
 * same-provider best-free fallback resolution.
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

    private static final long MEMORY_CACHE_TTL_MS = 10 * 60 * 1000L;

    private static final String[] CURATED_GEMINI_FREE_TIER_MODELS = new String[]{
            "gemini-4-hydrogen",
            "gemini-3.8-flash",
            "gemini-3.5-flash-lite",
            "gemini-3.1-flash-lite"
    };

    private static final class MemoryCacheEntry {
        final List<AIModelInfo> models;
        final long loadedAtMs;

        MemoryCacheEntry(@NonNull List<AIModelInfo> models, long loadedAtMs) {
            this.models = models;
            this.loadedAtMs = loadedAtMs;
        }
    }

    private final AIProviderDao providerDao;
    private final ConcurrentHashMap<String, MemoryCacheEntry> hotCache = new ConcurrentHashMap<>();

    public AIModelManager(@NonNull AIProviderDao providerDao) {
        this.providerDao = providerDao;
    }

    public void cacheModels(
            @NonNull String userId,
            @NonNull AIProviderType providerType,
            @NonNull List<AIModelInfo> models
    ) {
        String scope = scopeKey(userId, providerType);
        hotCache.remove(scope);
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
        hotCache.put(scope, new MemoryCacheEntry(Collections.unmodifiableList(new ArrayList<>(models)), System.currentTimeMillis()));
    }

    @NonNull
    public List<AIModelInfo> getCachedModels(
            @NonNull String userId,
            @NonNull AIProviderType providerType
    ) {
        String scope = scopeKey(userId, providerType);
        MemoryCacheEntry entry = hotCache.get(scope);
        long now = System.currentTimeMillis();
        if (entry != null && (now - entry.loadedAtMs) <= MEMORY_CACHE_TTL_MS) {
            return entry.models;
        }
        List<AIModelCacheEntity> rows = providerDao.getCachedModels(userId, providerType.storageKey);
        List<AIModelInfo> out = new ArrayList<>(rows.size());
        for (AIModelCacheEntity row : rows) {
            out.add(fromEntity(row, providerType));
        }
        if (!out.isEmpty()) {
            hotCache.put(scope, new MemoryCacheEntry(Collections.unmodifiableList(out), now));
        }
        return out;
    }

    @Nullable
    public AIModelInfo findModel(
            @NonNull String userId,
            @NonNull AIProviderType providerType,
            @NonNull String modelId
    ) {
        String trimmed = modelId.trim();
        MemoryCacheEntry entry = hotCache.get(scopeKey(userId, providerType));
        if (entry != null) {
            for (AIModelInfo info : entry.models) {
                if (info.modelId.equals(trimmed)) return info;
            }
        }
        AIModelCacheEntity entity = providerDao.getCachedModel(cacheKey(userId, providerType, trimmed));
        return entity != null ? fromEntity(entity, providerType) : null;
    }

    @NonNull
    public List<AIModelInfo> getVerifiedFreeModels(
            @NonNull String userId,
            @NonNull AIProviderType providerType
    ) {
        List<AIModelInfo> free = filterModels(
                getCachedModels(userId, providerType),
                PricingFilter.VERIFIED_FREE_ONLY,
                false,
                false,
                false,
                null
        );
        return sortByScore(free, AIExecutionMode.BALANCED, false, false);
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
        String explicitTrimmed = (explicitModelId != null && !explicitModelId.trim().isEmpty())
                ? explicitModelId.trim()
                : null;

        if (explicitTrimmed != null) {
            if (providerType == AIProviderType.OPENROUTER && autoSelectFree) {
                // In Automatic Free mode, check if a better verified-free model is cached
            } else {
                // If user has explicit OpenRouter model cached as PAID and autoSelectFree is off, allow explicit
                // (runtime fallback in AIRequestManager automatically rescues 402/paid errors with verified-free!)
                return explicitTrimmed;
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
            return explicitTrimmed;
        }

        if (!cached.isEmpty()) {
            return pickBestScoredModel(cached, mode, requireTools, requireVision).modelId;
        }

        if (providerType == AIProviderType.GEMINI) {
            return mode == AIExecutionMode.FAST ? "gemini-3.5-flash-lite" : "gemini-3.8-flash";
        }
        return null;
    }

    /**
     * Returns an ordered list of verified-free / free-tier fallback model IDs for the same provider
     * when {@code failedModelId} fails or rejects because it is a paid/unavailable model.
     */
    @NonNull
    public List<String> getRankedFallbackModelIds(
            @NonNull String userId,
            @NonNull AIProviderType providerType,
            @Nullable String failedModelId,
            @NonNull AIExecutionMode mode,
            boolean requireTools,
            boolean requireVision
    ) {
        String failed = failedModelId != null ? failedModelId.trim() : "";
        Set<String> orderedIds = new LinkedHashSet<>();

        List<AIModelInfo> cached = getCachedModels(userId, providerType);
        if (providerType == AIProviderType.OPENROUTER) {
            List<AIModelInfo> free = filterModels(
                    cached, PricingFilter.VERIFIED_FREE_ONLY, requireVision, false, requireTools, null
            );
            if (free.isEmpty()) {
                free = filterModels(cached, PricingFilter.VERIFIED_FREE_ONLY, false, false, false, null);
            }
            for (AIModelInfo info : sortByScore(free, mode, requireTools, requireVision)) {
                if (!info.modelId.equals(failed)) {
                    orderedIds.add(info.modelId);
                }
            }
            return new ArrayList<>(orderedIds);
        }

        if (providerType == AIProviderType.GEMINI) {
            if (!cached.isEmpty()) {
                for (AIModelInfo info : sortByScore(cached, mode, requireTools, requireVision)) {
                    if (info.capabilities.availabilityStatus == ModelAvailabilityStatus.AVAILABLE
                            && !info.modelId.equals(failed)
                            && isGeminiChatFriendly(info.modelId)) {
                        orderedIds.add(info.modelId);
                    }
                }
            }
            for (String curated : CURATED_GEMINI_FREE_TIER_MODELS) {
                if (!curated.equals(failed)) {
                    orderedIds.add(curated);
                }
            }
            return new ArrayList<>(orderedIds);
        }

        // Custom OpenAI-compatible: try other discovered non-paid / cached models excluding failed
        if (!cached.isEmpty()) {
            for (AIModelInfo info : sortByScore(cached, mode, requireTools, requireVision)) {
                if (info.capabilities.availabilityStatus == ModelAvailabilityStatus.AVAILABLE
                        && !info.modelId.equals(failed)) {
                    orderedIds.add(info.modelId);
                }
            }
        }
        return new ArrayList<>(orderedIds);
    }

    @NonNull
    public static List<AIModelInfo> sortByScore(
            @NonNull List<AIModelInfo> candidates,
            @NonNull AIExecutionMode mode,
            boolean requireTools,
            boolean requireVision
    ) {
        List<AIModelInfo> sorted = new ArrayList<>(candidates);
        sorted.sort((a, b) -> Integer.compare(
                scoreModel(b, mode, requireTools, requireVision),
                scoreModel(a, mode, requireTools, requireVision)
        ));
        return sorted;
    }

    @NonNull
    public static AIModelInfo pickBestScoredModel(
            @NonNull List<AIModelInfo> candidates,
            @NonNull AIExecutionMode mode,
            boolean requireTools,
            boolean requireVision
    ) {
        return sortByScore(candidates, mode, requireTools, requireVision).get(0);
    }

    public static int scoreModel(
            @NonNull AIModelInfo info,
            @NonNull AIExecutionMode mode,
            boolean requireTools,
            boolean requireVision
    ) {
        if (info.capabilities.availabilityStatus == ModelAvailabilityStatus.UNAVAILABLE) {
            return -10_000;
        }
        if (info.capabilities.availabilityStatus == ModelAvailabilityStatus.DEPRECATED) {
            return -2_000;
        }
        int score = 0;
        String lower = info.modelId.toLowerCase(Locale.US);

        if (info.capabilities.availabilityStatus == ModelAvailabilityStatus.AVAILABLE) score += 30;
        if (info.isVerifiedFree()) score += 25;
        if (requireTools && info.capabilities.functionCallingSupported) score += 45;
        if (requireVision && info.capabilities.imageUnderstanding) score += 35;
        if (info.capabilities.streamingSupported) score += 12;
        if (info.capabilities.structuredOutputSupported) score += 8;

        // Quality tier preferences across popular free & stable Gemini 3.x / 4 models
        if (lower.contains("gemini-4-hydrogen")) score += 52;
        else if (lower.contains("gemini-3.8-flash")) score += 46;
        else if (lower.contains("gemini-3.5-flash-lite")) score += (mode == AIExecutionMode.FAST ? 50 : 40);
        else if (lower.contains("gemini-3.1-flash-lite")) score += (mode == AIExecutionMode.FAST ? 44 : 36);
        else if (lower.contains("gemini-3")) score += 34;
        else if (lower.contains("gemini-2.0") || lower.contains("gemini-1.5")) score -= 80;

        if (lower.contains("llama-3.3-70b") || lower.contains("llama-3.1-70b")) score += 36;
        else if (lower.contains("deepseek")) score += 34;
        else if (lower.contains("qwen-2.5") || lower.contains("qwen3")) score += 32;
        else if (lower.contains("gemma-3") || lower.contains("mistral")) score += 24;

        if (mode == AIExecutionMode.FAST) {
            if (lower.contains("lite") || lower.contains("mini") || lower.contains("flash")) score += 24;
        } else if (mode == AIExecutionMode.ADVANCED) {
            if (lower.contains("pro") || lower.contains("70b") || lower.contains("r1") || lower.contains("reasoning")) {
                score += 24;
            }
        } else {
            if (lower.contains("flash") || lower.contains("70b") || lower.contains("chat") || lower.contains("instruct")) {
                score += 14;
            }
        }

        if (lower.contains("exp") || lower.contains("preview") || lower.contains("alpha")) {
            score -= 10;
        }
        score += Math.min(24, Math.max(0, info.capabilities.contextLength / 8192));
        return score;
    }

    private static boolean isGeminiChatFriendly(@NonNull String modelId) {
        String lower = modelId.toLowerCase(Locale.US);
        return !lower.contains("embedding")
                && !lower.contains("aqa")
                && !lower.contains("imagen")
                && !lower.contains("veo")
                && !lower.contains("tts")
                && !lower.contains("robotics");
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
    private static String scopeKey(@NonNull String userId, @NonNull AIProviderType providerType) {
        String cleanUser = userId.trim().replaceAll("[^a-zA-Z0-9_]", "_");
        return (cleanUser.isEmpty() ? "guest" : cleanUser) + ":" + providerType.storageKey;
    }

    @NonNull
    public static String cacheKey(
            @NonNull String userId,
            @NonNull AIProviderType providerType,
            @NonNull String modelId
    ) {
        return scopeKey(userId, providerType) + ":" + modelId.trim();
    }
}
