package com.msi.openchat.core.ai.provider;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.msi.openchat.core.ai.model.AIModelInfo;
import com.msi.openchat.core.ai.model.AIModelManager;
import com.msi.openchat.core.ai.model.ModelCapabilities;
import com.msi.openchat.core.ai.request.AIExecutionMode;
import com.msi.openchat.core.ai.security.AIAuditLogger;
import com.msi.openchat.core.ai.security.AICredentialManager;
import com.msi.openchat.core.ai.security.AIErrorManager;
import com.msi.openchat.core.ai.storage.AIProviderConfigEntity;
import com.msi.openchat.core.ai.storage.AIProviderDao;
import com.msi.openchat.core.ai.storage.AIPersonalSettingsEntity;
import com.msi.openchat.core.ai.storage.AISettingsDao;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Coordinates Gemini, OpenRouter, and Custom OpenAI-compatible providers,
 * active provider selection, fallback routing, endpoint/model verification, and Room persistence.
 */
public final class AIProviderManager {

    public interface OnConfigChangedListener {
        void onConfigChanged(@NonNull String userId);
    }

    private final AICredentialManager credentialManager;
    private final AIProviderDao providerDao;
    private final AISettingsDao settingsDao;
    private final AIModelManager modelManager;
    private final AIAuditLogger auditLogger;

    private final GeminiProvider geminiProvider;
    private final OpenRouterProvider openRouterProvider;
    private final CustomOpenAICompatibleProvider customProvider;
    private final Map<AIProviderType, AIProvider> providers = new EnumMap<>(AIProviderType.class);
    @Nullable private volatile OnConfigChangedListener onConfigChangedListener;

    public AIProviderManager(
            @NonNull AICredentialManager credentialManager,
            @NonNull AIProviderDao providerDao,
            @NonNull AISettingsDao settingsDao,
            @NonNull AIModelManager modelManager,
            @NonNull AIAuditLogger auditLogger
    ) {
        this.credentialManager = credentialManager;
        this.providerDao = providerDao;
        this.settingsDao = settingsDao;
        this.modelManager = modelManager;
        this.auditLogger = auditLogger;

        this.geminiProvider = new GeminiProvider(credentialManager);
        this.openRouterProvider = new OpenRouterProvider(credentialManager);
        this.customProvider = new CustomOpenAICompatibleProvider(credentialManager, providerDao);

        providers.put(AIProviderType.GEMINI, geminiProvider);
        providers.put(AIProviderType.OPENROUTER, openRouterProvider);
        providers.put(AIProviderType.OPENAI, new BuiltInOpenAIProvider(AIProviderType.OPENAI, credentialManager));
        providers.put(AIProviderType.DEEPSEEK, new BuiltInOpenAIProvider(AIProviderType.DEEPSEEK, credentialManager));
        providers.put(AIProviderType.CLAUDE, new AnthropicClaudeProvider(credentialManager));
        providers.put(AIProviderType.GROQ, new BuiltInOpenAIProvider(AIProviderType.GROQ, credentialManager));
        providers.put(AIProviderType.MISTRAL, new BuiltInOpenAIProvider(AIProviderType.MISTRAL, credentialManager));
        providers.put(AIProviderType.XAI, new BuiltInOpenAIProvider(AIProviderType.XAI, credentialManager));
        providers.put(AIProviderType.COHERE, new BuiltInOpenAIProvider(AIProviderType.COHERE, credentialManager));
        providers.put(AIProviderType.CUSTOM_OPENAI, customProvider);
    }

    public void setOnConfigChangedListener(@Nullable OnConfigChangedListener listener) {
        this.onConfigChangedListener = listener;
    }

    private void notifyConfigChanged(@NonNull String userId) {
        OnConfigChangedListener listener = onConfigChangedListener;
        if (listener != null && !userId.trim().isEmpty()) {
            listener.onConfigChanged(userId);
        }
    }

    @NonNull
    public GeminiProvider getGeminiProvider() {
        return geminiProvider;
    }

    @NonNull
    public OpenRouterProvider getOpenRouterProvider() {
        return openRouterProvider;
    }

    @NonNull
    public CustomOpenAICompatibleProvider getCustomProvider() {
        return customProvider;
    }

    @NonNull
    public AIProvider getProvider(@NonNull AIProviderType type) {
        AIProvider p = providers.get(type);
        return p != null ? p : geminiProvider;
    }

    @NonNull
    public AIProviderType getActiveProviderType(@NonNull String userId) {
        AIPersonalSettingsEntity settings = settingsDao.getPersonalSettings(userId);
        if (settings != null) {
            return AIProviderType.fromKey(settings.activeProvider);
        }
        return AIProviderType.GEMINI;
    }

    public void setActiveProvider(@NonNull String userId, @NonNull AIProviderType type) {
        AIPersonalSettingsEntity settings = getOrCreatePersonalSettings(userId);
        settings.activeProvider = type.storageKey;
        settings.updatedAtMs = System.currentTimeMillis();
        settingsDao.upsertPersonalSettings(settings);
        auditLogger.log(userId, "PROVIDER_SWITCHED", "Active provider set to " + type.displayName, true);
        notifyConfigChanged(userId);
    }

    @NonNull
    public AIPersonalSettingsEntity getOrCreatePersonalSettings(@NonNull String userId) {
        AIPersonalSettingsEntity existing = settingsDao.getPersonalSettings(userId);
        if (existing != null) return existing;
        AIPersonalSettingsEntity created = new AIPersonalSettingsEntity();
        created.userId = userId;
        created.updatedAtMs = 0L;
        settingsDao.upsertPersonalSettings(created);
        return created;
    }

    @NonNull
    public AIProviderConfigEntity getOrCreateProviderConfig(
            @NonNull String userId,
            @NonNull AIProviderType type
    ) {
        String id = configId(userId, type);
        AIProviderConfigEntity cfg = providerDao.getProviderConfig(id);
        if (cfg != null) return cfg;

        cfg = new AIProviderConfigEntity();
        cfg.id = id;
        cfg.userId = userId;
        cfg.providerType = type.storageKey;
        cfg.displayName = type.displayName;
        cfg.endpointUrl = type.defaultBaseUrl;
        cfg.autoSelectFree = (type == AIProviderType.OPENROUTER);
        cfg.enabled = true;
        cfg.lastStatus = getProvider(type).isConfigured(userId) ? "CONFIGURED" : "UNCONFIGURED";
        cfg.updatedAtMs = 0L;
        providerDao.upsertProviderConfig(cfg);
        return cfg;
    }

    public void saveSelectedModel(
            @NonNull String userId,
            @NonNull AIProviderType type,
            @Nullable String modelId,
            boolean autoSelectFree
    ) {
        AIProviderConfigEntity cfg = getOrCreateProviderConfig(userId, type);
        cfg.selectedModelId = (modelId == null || modelId.trim().isEmpty()) ? null : modelId.trim();
        cfg.autoSelectFree = autoSelectFree;
        cfg.updatedAtMs = System.currentTimeMillis();
        providerDao.upsertProviderConfig(cfg);
        auditLogger.log(
                userId,
                "MODEL_SELECTED",
                type.displayName + " model=" + (cfg.selectedModelId != null ? cfg.selectedModelId : "AUTO_FREE")
                        + " autoFree=" + autoSelectFree,
                true
        );
        notifyConfigChanged(userId);
    }

    @Nullable
    public String resolveModelId(
            @NonNull String userId,
            @NonNull AIProviderType type,
            @Nullable String explicitOverride,
            @NonNull AIExecutionMode mode,
            boolean requireTools,
            boolean requireVision
    ) {
        AIProviderConfigEntity cfg = getOrCreateProviderConfig(userId, type);
        if (explicitOverride != null && !explicitOverride.trim().isEmpty()) {
            return explicitOverride.trim();
        }
        String resolved = modelManager.resolveEffectiveModelId(
                userId,
                type,
                cfg.selectedModelId,
                cfg.autoSelectFree,
                mode,
                requireTools,
                requireVision
        );
        if (resolved == null && type == AIProviderType.OPENROUTER) {
            AIModelInfo liveFree = openRouterProvider.resolveFreeModel(
                    cfg.autoSelectFree, cfg.selectedModelId, requireTools, requireVision
            );
            if (liveFree != null) resolved = liveFree.modelId;
        }
        if (resolved == null) {
            AIProvider p = getProvider(type);
            if (p instanceof BuiltInOpenAIProvider) {
                List<AIModelInfo> curated = ((BuiltInOpenAIProvider) p).getCuratedModels();
                if (!curated.isEmpty()) resolved = curated.get(0).modelId;
            } else if (p instanceof AnthropicClaudeProvider) {
                resolved = "claude-3-5-sonnet-latest";
            }
        }
        return resolved;
    }

    @NonNull
    public AIProvider.DiscoveryResult discoverAndCacheModels(
            @NonNull String userId,
            @NonNull AIProviderType type
    ) {
        AIProvider provider = getProvider(type);
        AIProvider.DiscoveryResult result = provider.discoverModels(userId);
        AIProviderConfigEntity cfg = getOrCreateProviderConfig(userId, type);
        cfg.lastTestedAtMs = System.currentTimeMillis();
        if (result.success) {
            modelManager.cacheModels(userId, type, result.models);
            if (type == AIProviderType.OPENROUTER) {
                openRouterProvider.cacheModels(result.models);
            }
            cfg.lastStatus = "CONNECTED (" + result.models.size() + " models)";
            cfg.isVerifiedEndpoint = true;
            auditLogger.log(userId, "MODEL_DISCOVERY", type.displayName + ": " + result.models.size() + " models", true);
        } else {
            cfg.lastStatus = result.error != null ? result.error.code.name() : "DISCOVERY_FAILED";
            auditLogger.log(
                    userId,
                    "MODEL_DISCOVERY_FAILED",
                    type.displayName + ": " + (result.error != null ? result.error.userMessage : "error"),
                    false
            );
        }
        providerDao.upsertProviderConfig(cfg);
        return result;
    }

    @NonNull
    public AIProvider.ConnectionTestResult testConnection(
            @NonNull String userId,
            @NonNull AIProviderType type,
            @Nullable String optionalModelId
    ) {
        AIProvider.ConnectionTestResult res = getProvider(type).testConnection(userId, optionalModelId);
        AIProviderConfigEntity cfg = getOrCreateProviderConfig(userId, type);
        cfg.lastTestedAtMs = System.currentTimeMillis();
        cfg.isVerifiedEndpoint = res.reachable && res.authenticated;
        cfg.lastStatus = res.reachable && res.authenticated
                ? "CONNECTED"
                : (res.error != null ? res.error.code.name() : "FAILED");
        providerDao.upsertProviderConfig(cfg);
        auditLogger.log(
                userId,
                "PROVIDER_TEST",
                type.displayName + " reachable=" + res.reachable + " auth=" + res.authenticated,
                res.reachable && res.authenticated
        );
        return res;
    }

    @NonNull
    public AIProvider.ConnectionTestResult verifyAndActivateModel(
            @NonNull String userId,
            @NonNull AIProviderType type,
            @NonNull String modelId
    ) {
        AIProvider.ConnectionTestResult res = testConnection(userId, type, modelId);
        if (res.reachable && res.authenticated) {
            saveSelectedModel(userId, type, modelId, false);
        }
        return res;
    }

    @NonNull
    public CustomOpenAICompatibleProvider.SaveValidationResult saveAndVerifyCustomEndpoint(
            @NonNull String userId,
            @NonNull String displayName,
            @NonNull String rawEndpointUrl,
            @Nullable String rawApiKey,
            @Nullable String chatPath,
            @Nullable String modelsPath,
            @Nullable String customHeadersJson
    ) {
        CustomOpenAICompatibleProvider.SaveValidationResult res = customProvider.saveAndVerifyConfiguration(
                userId, displayName, rawEndpointUrl, rawApiKey, chatPath, modelsPath, customHeadersJson
        );
        if (res.valid) {
            modelManager.cacheModels(userId, AIProviderType.CUSTOM_OPENAI, res.discoveredModels);
            auditLogger.log(
                    userId,
                    "CUSTOM_ENDPOINT_VERIFIED",
                    "Verified HTTPS endpoint with " + res.discoveredModels.size() + " discovered models",
                    true
            );
            notifyConfigChanged(userId);
        } else {
            auditLogger.log(
                    userId,
                    "CUSTOM_ENDPOINT_FAILED",
                    res.message,
                    false
            );
        }
        return res;
    }

    @NonNull
    public List<AIProviderType> getFallbackProviders(
            @NonNull String userId,
            @NonNull AIProviderType failedType
    ) {
        List<AIProviderType> fallbacks = new ArrayList<>();
        AIPersonalSettingsEntity settings = getOrCreatePersonalSettings(userId);
        if (!settings.allowFallback) return fallbacks;

        AIProviderType[] order = new AIProviderType[]{
                AIProviderType.GEMINI,
                AIProviderType.OPENROUTER,
                AIProviderType.OPENAI,
                AIProviderType.DEEPSEEK,
                AIProviderType.CLAUDE,
                AIProviderType.GROQ,
                AIProviderType.MISTRAL,
                AIProviderType.XAI,
                AIProviderType.COHERE,
                AIProviderType.CUSTOM_OPENAI
        };
        for (AIProviderType candidate : order) {
            if (candidate == failedType) continue;
            AIProviderConfigEntity cfg = getOrCreateProviderConfig(userId, candidate);
            if (cfg.enabled && getProvider(candidate).isConfigured(userId)) {
                fallbacks.add(candidate);
            }
        }
        return fallbacks;
    }

    @Nullable
    public ModelCapabilities getCapabilities(
            @NonNull String userId,
            @NonNull AIProviderType type,
            @NonNull String modelId
    ) {
        AIModelInfo cached = modelManager.findModel(userId, type, modelId);
        if (cached != null) return cached.capabilities;
        return getProvider(type).getCapabilities(userId, modelId);
    }

    @NonNull
    public AICredentialManager.CredentialInspection inspectCredentialStatus(
            @NonNull String userId,
            @NonNull AIProviderType type
    ) {
        return credentialManager.inspectCredential(userId, type);
    }

    public boolean saveProviderApiKey(
            @NonNull String userId,
            @NonNull AIProviderType type,
            @NonNull String rawApiKey
    ) {
        boolean ok = credentialManager.saveUserApiKey(userId, type, rawApiKey);
        AIProviderConfigEntity cfg = getOrCreateProviderConfig(userId, type);
        cfg.lastStatus = ok ? "CONFIGURED" : "KEY_ERROR";
        cfg.updatedAtMs = System.currentTimeMillis();
        providerDao.upsertProviderConfig(cfg);
        auditLogger.log(userId, "CREDENTIAL_UPDATED", "Updated encrypted credential for " + type.displayName, ok);
        if (ok) {
            notifyConfigChanged(userId);
        }
        return ok;
    }

    public void clearProviderApiKey(@NonNull String userId, @NonNull AIProviderType type) {
        credentialManager.clearUserApiKey(userId, type);
        AIProviderConfigEntity cfg = getOrCreateProviderConfig(userId, type);
        cfg.isVerifiedEndpoint = false;
        cfg.lastStatus = getProvider(type).isConfigured(userId) ? "NATIVE_DEFAULT" : "UNCONFIGURED";
        cfg.updatedAtMs = System.currentTimeMillis();
        providerDao.upsertProviderConfig(cfg);
        auditLogger.log(userId, "CREDENTIAL_CLEARED", "Cleared local key for " + type.displayName, true);
        notifyConfigChanged(userId);
    }

    @NonNull
    public static String configId(@NonNull String userId, @NonNull AIProviderType type) {
        String clean = userId.trim().replaceAll("[^a-zA-Z0-9_]", "_");
        return (clean.isEmpty() ? "guest" : clean) + ":" + type.storageKey;
    }
}
