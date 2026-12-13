package com.msi.openchat.feature.ai.settings;

import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.R;
import com.example.databinding.ActivityOpenchatAiSettingsBinding;
import com.example.databinding.IncludeAiSecDiagnosticsBinding;
import com.example.databinding.IncludeAiSecDiscoveryBinding;
import com.example.databinding.IncludeAiSecModelSelectBinding;
import com.example.databinding.ItemAiModelCardBinding;
import com.msi.openchat.core.ai.OpenChatAIEngine;
import com.msi.openchat.core.ai.model.AIModelInfo;
import com.msi.openchat.core.ai.model.AIModelManager;
import com.msi.openchat.core.ai.model.ModelCapabilities;
import com.msi.openchat.core.ai.provider.AIProvider;
import com.msi.openchat.core.ai.provider.AIProviderType;
import com.msi.openchat.core.ai.request.AIExecutionMode;
import com.msi.openchat.core.ai.security.AICredentialManager;
import com.msi.openchat.core.ai.security.NativeCredentialManager;
import com.msi.openchat.core.ai.storage.AIAuditLogEntity;
import com.msi.openchat.core.ai.storage.AIPersonalSettingsEntity;
import com.msi.openchat.core.ai.storage.AIProviderConfigEntity;
import com.msi.openchat.core.ai.usage.AIUsageManager;
import com.msi.openchat.core.privacy.LocalCryptoManager;
import com.msi.openchat.core.theme.ResolvedTheme;

import java.text.DateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;

/**
 * Handles binding and user interactions for Model Discovery (4), Model Selection (5),
 * AI Capabilities Matrix (8), and AI Usage & Diagnostics (12), highlighting the active
 * model with a clear green indicator across cards and banners.
 */
final class AISettingsDiscoveryHelper {

    interface Host {
        @NonNull String getUserId();
        @NonNull OpenChatAIEngine getEngine();
        @NonNull ResolvedTheme getResolvedTheme();
        @NonNull ExecutorService getExecutor();
        void refreshAllSections();
        void openSection(@NonNull OpenChatAISettingsSection section);
    }

    private final OpenChatAISettingsActivity activity;
    private final ActivityOpenchatAiSettingsBinding rootBinding;
    private final Host host;
    private List<AIModelInfo> lastLoadedModels = Collections.emptyList();
    @Nullable private String currentActiveModelId = null;
    private boolean autoFreeBindingUi = false;

    AISettingsDiscoveryHelper(
            @NonNull OpenChatAISettingsActivity activity,
            @NonNull ActivityOpenchatAiSettingsBinding rootBinding,
            @NonNull Host host
    ) {
        this.activity = activity;
        this.rootBinding = rootBinding;
        this.host = host;
    }

    void wireEvents() {
        IncludeAiSecDiscoveryBinding d = rootBinding.secDiscovery;
        d.btnDiscoveryRefresh.setOnClickListener(v -> triggerLiveDiscovery());
        d.etDiscoverySearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { renderFilteredDiscovery(); }
        });
        d.chipGroupPricingFilter.setOnCheckedStateChangeListener((group, checkedIds) -> renderFilteredDiscovery());
        d.chipFilterVision.setOnCheckedChangeListener((b, c) -> renderFilteredDiscovery());
        d.chipFilterAudio.setOnCheckedChangeListener((b, c) -> renderFilteredDiscovery());
        d.chipFilterTools.setOnCheckedChangeListener((b, c) -> renderFilteredDiscovery());

        IncludeAiSecModelSelectBinding ms = rootBinding.secModelSelect;
        ms.switchModelAutoFree.setOnCheckedChangeListener((btn, isChecked) -> {
            if (autoFreeBindingUi) return;
            host.getExecutor().execute(() -> {
                AIProviderType active = host.getEngine().getProviderManager().getActiveProviderType(host.getUserId());
                String current = ms.etSelectedModelId.getText() != null
                        ? ms.etSelectedModelId.getText().toString().trim()
                        : null;
                host.getEngine().getProviderManager().saveSelectedModel(host.getUserId(), active, current, isChecked);
                activity.runOnUiThread(() -> {
                    if (!activity.isDestroyed()) host.refreshAllSections();
                });
            });
        });

        ms.btnModelTestBeforeActivate.setOnClickListener(v -> testCandidateModel(false));
        ms.btnModelActivate.setOnClickListener(v -> testCandidateModel(true));

        IncludeAiSecDiagnosticsBinding diag = rootBinding.secDiagnostics;
        diag.btnDiagClearLogs.setOnClickListener(v -> host.getExecutor().execute(() -> {
            host.getEngine().getUsageManager().clearUsage(host.getUserId());
            host.getEngine().getAuditLogger().clearLogs(host.getUserId());
            activity.runOnUiThread(() -> {
                if (!activity.isDestroyed()) {
                    Toast.makeText(activity, "Usage & audit logs cleared", Toast.LENGTH_SHORT).show();
                    renderDiagnostics();
                }
            });
        }));
    }

    void renderAll() {
        renderDiscoveryFromCache();
        renderModelSelection();
        renderCapabilitiesMatrix();
        renderDiagnostics();
    }

    private void triggerLiveDiscovery() {
        IncludeAiSecDiscoveryBinding d = rootBinding.secDiscovery;
        d.progressDiscovery.setVisibility(View.VISIBLE);
        d.textDiscoveryStatus.setVisibility(View.GONE);
        host.getExecutor().execute(() -> {
            String uid = host.getUserId();
            AIProviderType active = host.getEngine().getProviderManager().getActiveProviderType(uid);
            AIPersonalSettingsEntity ps = host.getEngine().getPersonalSettings(uid);
            AIExecutionMode mode = AIExecutionMode.fromKey(ps.executionMode);
            AIProvider.DiscoveryResult res = host.getEngine().getProviderManager().discoverAndCacheModels(uid, active);
            List<AIModelInfo> cached = host.getEngine().getModelManager().getCachedModels(uid, active);
            String resolved = host.getEngine().getProviderManager().resolveModelId(uid, active, null, mode, false, false);
            int freeCount = host.getEngine().getModelManager().getVerifiedFreeModels(uid, active).size();
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                d.progressDiscovery.setVisibility(View.GONE);
                lastLoadedModels = cached;
                currentActiveModelId = resolved;
                if (!res.success && res.error != null) {
                    d.textDiscoveryStatus.setText(res.error.userMessage);
                    d.textDiscoveryStatus.setVisibility(View.VISIBLE);
                } else if (res.success) {
                    Toast.makeText(
                            activity,
                            String.format(Locale.US, "Discovered %d models (%d verified free)", cached.size(), freeCount),
                            Toast.LENGTH_SHORT
                    ).show();
                }
                renderFilteredDiscovery();
                renderModelSelection();
                renderCapabilitiesMatrix();
            });
        });
    }

    void renderDiscoveryFromCache() {
        host.getExecutor().execute(() -> {
            String uid = host.getUserId();
            AIProviderType active = host.getEngine().getProviderManager().getActiveProviderType(uid);
            AIPersonalSettingsEntity ps = host.getEngine().getPersonalSettings(uid);
            AIExecutionMode mode = AIExecutionMode.fromKey(ps.executionMode);
            List<AIModelInfo> cached = host.getEngine().getModelManager().getCachedModels(uid, active);
            String resolved = host.getEngine().getProviderManager().resolveModelId(uid, active, null, mode, false, false);
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                rootBinding.secDiscovery.textDiscoveryProviderLabel.setText(
                        "Provider: " + active.displayName + (resolved != null ? " • Active: " + resolved : "")
                );
                lastLoadedModels = cached;
                currentActiveModelId = resolved;
                renderFilteredDiscovery();
            });
        });
    }

    private void renderFilteredDiscovery() {
        IncludeAiSecDiscoveryBinding d = rootBinding.secDiscovery;
        AIModelManager.PricingFilter pf = AIModelManager.PricingFilter.ALL;
        if (d.chipFilterFree.isChecked()) pf = AIModelManager.PricingFilter.VERIFIED_FREE_ONLY;
        else if (d.chipFilterPaid.isChecked()) pf = AIModelManager.PricingFilter.PAID_ONLY;
        else if (d.chipFilterUnknown.isChecked()) pf = AIModelManager.PricingFilter.UNKNOWN_PRICING_ONLY;

        String q = d.etDiscoverySearch.getText() != null ? d.etDiscoverySearch.getText().toString() : "";
        List<AIModelInfo> filtered = host.getEngine().getModelManager().filterModels(
                lastLoadedModels,
                pf,
                d.chipFilterVision.isChecked(),
                d.chipFilterAudio.isChecked(),
                d.chipFilterTools.isChecked(),
                q
        );

        d.containerDiscoveryModels.removeAllViews();
        if (filtered.isEmpty()) {
            d.textDiscoveryStatus.setVisibility(View.VISIBLE);
            if (lastLoadedModels.isEmpty()) {
                d.textDiscoveryStatus.setText(R.string.ai_discover_empty);
            } else {
                d.textDiscoveryStatus.setText("No cached models match the selected filters.");
            }
            return;
        }
        d.textDiscoveryStatus.setVisibility(View.GONE);
        LayoutInflater inflater = LayoutInflater.from(activity);
        int maxShow = Math.min(40, filtered.size());
        for (int i = 0; i < maxShow; i++) {
            AIModelInfo info = filtered.get(i);
            ItemAiModelCardBinding item = ItemAiModelCardBinding.inflate(inflater, d.containerDiscoveryModels, false);
            bindModelCard(item, info, true, currentActiveModelId);
            d.containerDiscoveryModels.addView(item.getRoot());
        }
    }

    void renderModelSelection() {
        host.getExecutor().execute(() -> {
            String uid = host.getUserId();
            AIProviderType active = host.getEngine().getProviderManager().getActiveProviderType(uid);
            AIProviderConfigEntity cfg = host.getEngine().getProviderManager().getOrCreateProviderConfig(uid, active);
            AIPersonalSettingsEntity ps = host.getEngine().getPersonalSettings(uid);
            AIExecutionMode mode = AIExecutionMode.fromKey(ps.executionMode);
            String resolved = host.getEngine().getProviderManager().resolveModelId(uid, active, null, mode, false, false);
            List<AIModelInfo> rawList = active == AIProviderType.OPENROUTER && cfg.autoSelectFree
                    ? host.getEngine().getModelManager().getVerifiedFreeModels(uid, active)
                    : host.getEngine().getModelManager().getCachedModels(uid, active);
            List<AIModelInfo> list = AIModelManager.sortByScore(rawList, mode, false, false);
            ModelCapabilities caps = resolved != null
                    ? host.getEngine().getProviderManager().getCapabilities(uid, active, resolved)
                    : null;
            AIModelManager.CapabilityCheck check = host.getEngine().getModelManager().checkCapabilities(
                    caps, false, false, true, false
            );

            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                IncludeAiSecModelSelectBinding ms = rootBinding.secModelSelect;
                ResolvedTheme theme = host.getResolvedTheme();
                OpenChatAIThemeApplier.styleTree(ms.getRoot(), theme);

                currentActiveModelId = resolved;
                autoFreeBindingUi = true;
                ms.cardModelAutoFree.setVisibility(active == AIProviderType.OPENROUTER ? View.VISIBLE : View.GONE);
                ms.switchModelAutoFree.setChecked(cfg.autoSelectFree);
                autoFreeBindingUi = false;

                String shown = resolved != null && !resolved.isEmpty()
                        ? resolved
                        : (cfg.selectedModelId != null ? cfg.selectedModelId : "");
                ms.textModelActiveBanner.setText(
                        activity.getString(R.string.ai_provider_active_model_prefix) + " "
                                + active.displayName + " • " + (shown.isEmpty() ? "Auto" : shown)
                );
                OpenChatAIThemeApplier.applyActiveCardHighlight(ms.cardModelActiveBanner, theme, !shown.isEmpty());
                OpenChatAIThemeApplier.styleActivePillContainer(
                        ms.badgeModelActiveBanner,
                        ms.dotModelActiveBanner,
                        ms.badgeModelActiveBanner,
                        theme
                );

                if (ms.etSelectedModelId.getText() == null || ms.etSelectedModelId.getText().toString().trim().isEmpty()) {
                    ms.etSelectedModelId.setText(shown);
                }

                if (!check.compatible) {
                    ms.textModelCompatWarning.setText("Capability warning: " + check.reason);
                    ms.textModelCompatWarning.setVisibility(View.VISIBLE);
                    ms.textModelCompatWarning.setTextColor(theme.getGlobal().getError());
                } else {
                    ms.textModelCompatWarning.setVisibility(View.GONE);
                }

                ms.containerSelectableModels.removeAllViews();
                LayoutInflater inflater = LayoutInflater.from(activity);
                int max = Math.min(25, list.size());
                for (int i = 0; i < max; i++) {
                    ItemAiModelCardBinding item = ItemAiModelCardBinding.inflate(inflater, ms.containerSelectableModels, false);
                    bindModelCard(item, list.get(i), false, resolved);
                    ms.containerSelectableModels.addView(item.getRoot());
                }
            });
        });
    }

    private void testCandidateModel(boolean activateOnPass) {
        IncludeAiSecModelSelectBinding ms = rootBinding.secModelSelect;
        String modelId = ms.etSelectedModelId.getText() != null
                ? ms.etSelectedModelId.getText().toString().trim()
                : "";
        if (modelId.isEmpty()) {
            Toast.makeText(activity, "Enter or select a model ID first.", Toast.LENGTH_SHORT).show();
            return;
        }
        ms.textModelTestStatus.setText("Testing model " + modelId + "...");
        host.getExecutor().execute(() -> {
            AIProviderType active = host.getEngine().getProviderManager().getActiveProviderType(host.getUserId());
            AIProvider.ConnectionTestResult res = activateOnPass
                    ? host.getEngine().getProviderManager().verifyAndActivateModel(host.getUserId(), active, modelId)
                    : host.getEngine().getProviderManager().testConnection(host.getUserId(), active, modelId);
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                ms.textModelTestStatus.setText((res.reachable && res.authenticated ? "OK: " : "Failed: ") + res.message);
                host.refreshAllSections();
            });
        });
    }

    private void bindModelCard(
            @NonNull ItemAiModelCardBinding item,
            @NonNull AIModelInfo info,
            boolean fromDiscovery,
            @Nullable String activeModelId
    ) {
        ResolvedTheme theme = host.getResolvedTheme();
        boolean isActive = activeModelId != null && info.modelId.equals(activeModelId.trim());

        item.textModelItemName.setText(info.displayName);
        item.textModelItemId.setText(info.modelId);
        item.textModelItemPricing.setText(info.capabilities.pricing.status.name());
        item.textModelItemCaps.setText(String.format(
                Locale.US,
                "Ctx: %d | Stream: %s | Tools: %s | Vision: %s | Audio: %s",
                info.capabilities.contextLength,
                info.capabilities.streamingSupported ? "Yes" : "No",
                info.capabilities.functionCallingSupported ? "Yes" : "No",
                info.capabilities.imageUnderstanding ? "Yes" : "No",
                info.capabilities.audioCapabilities ? "Yes" : "No"
        ));

        OpenChatAIThemeApplier.styleTree(item.getRoot(), theme);

        item.layoutModelItemActiveBadge.setVisibility(isActive ? View.VISIBLE : View.GONE);
        OpenChatAIThemeApplier.applyActiveCardHighlight(item.cardAiModelItem, theme, isActive);
        if (isActive) {
            View dotView = item.layoutModelItemActiveBadge.getChildAt(0);
            View labelView = item.layoutModelItemActiveBadge.getChildAt(1);
            OpenChatAIThemeApplier.styleActivePillContainer(
                    item.layoutModelItemActiveBadge,
                    dotView,
                    labelView instanceof android.widget.TextView ? (android.widget.TextView) labelView : null,
                    theme
            );
        }
        item.btnModelItemSelect.setText(isActive ? R.string.ai_model_active_pill : R.string.ai_model_select_action);
        OpenChatAIThemeApplier.styleActiveSelectionButton(item.btnModelItemSelect, theme, isActive);

        item.btnModelItemSelect.setOnClickListener(v -> {
            rootBinding.secModelSelect.etSelectedModelId.setText(info.modelId);
            host.getExecutor().execute(() -> {
                host.getEngine().getProviderManager().saveSelectedModel(
                        host.getUserId(), info.providerType, info.modelId, false
                );
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    Toast.makeText(activity, "Selected " + info.displayName, Toast.LENGTH_SHORT).show();
                    host.refreshAllSections();
                    if (fromDiscovery) {
                        host.openSection(OpenChatAISettingsSection.MODEL_SELECTION);
                    }
                });
            });
        });
    }

    void renderCapabilitiesMatrix() {
        host.getExecutor().execute(() -> {
            String uid = host.getUserId();
            AIProviderType active = host.getEngine().getProviderManager().getActiveProviderType(uid);
            AIPersonalSettingsEntity ps = host.getEngine().getPersonalSettings(uid);
            AIExecutionMode mode = AIExecutionMode.fromKey(ps.executionMode);
            String modelId = host.getEngine().getProviderManager().resolveModelId(uid, active, null, mode, false, false);
            ModelCapabilities caps = modelId != null
                    ? host.getEngine().getProviderManager().getCapabilities(uid, active, modelId)
                    : null;

            StringBuilder sb = new StringBuilder();
            sb.append("Active Provider: ").append(active.displayName).append("\n");
            sb.append("Active Model: ").append(modelId != null ? modelId : "(Auto / Uncached)").append("\n");
            sb.append("Execution Mode: ").append(mode.label).append(" (max ").append(mode.maxOutputTokens).append(" out tokens)\n\n");
            if (caps == null) {
                sb.append("Run Model Discovery to inspect live capabilities for this provider/model.\n");
            } else {
                sb.append("• Text Input / Output: ").append(caps.textInput).append(" / ").append(caps.textOutput).append("\n");
                sb.append("• Image Understanding (Vision): ").append(caps.imageUnderstanding ? "Supported" : "Not supported").append("\n");
                sb.append("• Audio Capabilities: ").append(caps.audioCapabilities ? "Supported" : "Not supported").append("\n");
                sb.append("• Context Window: ").append(caps.contextLength).append(" tokens\n");
                sb.append("• Max Output Tokens: ").append(caps.maxOutputTokens).append(" tokens\n");
                sb.append("• Streaming (SSE): ").append(caps.streamingSupported ? "Supported (Runtime enabled: " + ps.streamingEnabled + ")" : "Degrades cleanly to unary").append("\n");
                sb.append("• Function / Tool Calling: ").append(caps.functionCallingSupported ? "Supported" : "Not supported — tools stripped safely").append("\n");
                sb.append("• Structured JSON Output: ").append(caps.structuredOutputSupported ? "Supported" : "Fallback prompt JSON").append("\n");
                sb.append("• Pricing Classification: ").append(caps.pricing.status.name())
                        .append(" (").append(caps.pricing.verificationSource).append(")\n");
                sb.append("• Availability Status: ").append(caps.availabilityStatus.name()).append("\n\n");
                sb.append("Runtime Gating: Features unsupported by the active model degrade cleanly or trigger fallback when enabled.");
            }

            activity.runOnUiThread(() -> {
                if (!activity.isDestroyed()) {
                    rootBinding.secCapabilities.textCapsMatrixBody.setText(sb.toString());
                }
            });
        });
    }

    void renderDiagnostics() {
        host.getExecutor().execute(() -> {
            String uid = host.getUserId();
            AIUsageManager.UsageSummary summary = host.getEngine().getUsageManager().getSummary(uid);
            NativeCredentialManager.NativeBridgeStatus bridgeStatus = NativeCredentialManager.getBridgeStatus();
            AICredentialManager.CredentialInspection geminiCred = host.getEngine().getCredentialManager().inspectCredential(uid, AIProviderType.GEMINI);
            List<AIAuditLogEntity> logs = host.getEngine().getAuditLogger().getRecentLogs(uid, 20);

            int ratePct = summary.totalRequests > 0
                    ? Math.round((summary.successfulRequests * 100f) / summary.totalRequests)
                    : 100;
            String metricsText = String.format(
                    Locale.US,
                    "Total Requests: %d\nSuccess Rate: %d%% (%d succeeded)\nEstimated Tokens Used: %d\nAverage Latency: %d ms",
                    summary.totalRequests,
                    ratePct,
                    summary.successfulRequests,
                    summary.totalTokens,
                    summary.avgLatencyMs
            );
            boolean keystoreAvailable = LocalCryptoManager.inspectCapabilities(activity).keystoreAvailable;
            String nativeText = "Native Bridge: " + bridgeStatus.name()
                    + "\nGemini Credential Source: " + geminiCred.source.name()
                    + "\nAndroid Keystore Available: " + keystoreAvailable;

            StringBuilder logSb = new StringBuilder();
            DateFormat fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
            for (AIAuditLogEntity log : logs) {
                logSb.append("[").append(fmt.format(new Date(log.timestampMs))).append("] ")
                        .append(log.eventType).append(" (").append(log.outcome).append("): ")
                        .append(log.summary).append("\n");
            }
            if (logSb.length() == 0) {
                logSb.append("No recent audit events recorded.");
            }

            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                IncludeAiSecDiagnosticsBinding diag = rootBinding.secDiagnostics;
                diag.textDiagMetricsSummary.setText(metricsText);
                diag.textDiagNativeStatus.setText(nativeText);
                diag.textDiagAuditLogs.setText(logSb.toString().trim());
            });
        });
    }
}
