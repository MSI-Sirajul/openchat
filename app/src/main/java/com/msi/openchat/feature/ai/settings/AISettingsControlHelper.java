package com.msi.openchat.feature.ai.settings;

import android.graphics.Color;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.TooltipCompat;

import com.example.R;
import com.example.databinding.ActivityOpenchatAiSettingsBinding;
import com.example.databinding.IncludeAiSecCustomEndpointBinding;
import com.example.databinding.IncludeAiSecGlobalBinding;
import com.example.databinding.IncludeAiSecMemoryBinding;
import com.example.databinding.IncludeAiSecPersonalBinding;
import com.example.databinding.IncludeAiSecProvidersBinding;
import com.example.databinding.IncludeAiSecThemeBinding;
import com.example.databinding.ItemAiAutomationRuleBinding;
import com.example.databinding.ItemAiMemoryCardBinding;
import com.example.databinding.ItemAiPermissionCardBinding;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.msi.openchat.core.ai.OpenChatAIEngine;
import com.msi.openchat.core.ai.automation.AIAutomationEngine;
import com.msi.openchat.core.ai.context.AIMemoryManager;
import com.msi.openchat.core.ai.provider.AIProvider;
import com.msi.openchat.core.ai.provider.AIProviderType;
import com.msi.openchat.core.ai.provider.CustomOpenAICompatibleProvider;
import com.msi.openchat.core.ai.request.AIExecutionMode;
import com.msi.openchat.core.ai.security.AICredentialManager;
import com.msi.openchat.core.ai.security.AIPermissionCategory;
import com.msi.openchat.core.ai.storage.AIAutomationRuleEntity;
import com.msi.openchat.core.ai.storage.AIMemoryEntity;
import com.msi.openchat.core.ai.storage.AIPermissionEntity;
import com.msi.openchat.core.ai.storage.AIPersonalSettingsEntity;
import com.msi.openchat.core.ai.storage.AIProviderConfigEntity;
import com.msi.openchat.core.ai.sync.AICloudSyncManager;
import com.msi.openchat.core.ai.theme.AIThemeAssistant;
import com.msi.openchat.core.theme.GlassEffectStyler;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.ThemeConfig;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;
import java.util.concurrent.ExecutorService;

/**
 * Handles Providers (2), Custom Endpoint (3), Personal AI (6), Memory & Context (7),
 * Permissions (9), Theme Control (10), and Automation (11) sections cleanly.
 */
final class AISettingsControlHelper {

    private final OpenChatAISettingsActivity activity;
    private final ActivityOpenchatAiSettingsBinding rootBinding;
    private final AISettingsDiscoveryHelper.Host host;
    private boolean bindingUi = false;
    private AIThemeAssistant.ThemeValidationResult lastThemePreview;

    AISettingsControlHelper(
            @NonNull OpenChatAISettingsActivity activity,
            @NonNull ActivityOpenchatAiSettingsBinding rootBinding,
            @NonNull AISettingsDiscoveryHelper.Host host
    ) {
        this.activity = activity;
        this.rootBinding = rootBinding;
        this.host = host;
    }

    void wireEvents() {
        wireProviders();
        wireCustomEndpoint();
        wirePersonalSettings();
        wireMemory();
        wirePermissions();
        wireThemeControl();
        wireAutomation();
        wireGlobalAi();
        attachIconTooltips();
    }

    private void attachIconTooltips() {
        IncludeAiSecProvidersBinding p = rootBinding.secProviders;
        TooltipCompat.setTooltipText(p.btnTestGemini, activity.getString(R.string.ai_provider_test_btn));
        TooltipCompat.setTooltipText(p.btnKeyGemini, activity.getString(R.string.ai_provider_set_key_btn));
        TooltipCompat.setTooltipText(p.btnTestOpenrouter, activity.getString(R.string.ai_provider_test_btn));
        TooltipCompat.setTooltipText(p.btnKeyOpenrouter, activity.getString(R.string.ai_provider_set_key_btn));

        TooltipCompat.setTooltipText(rootBinding.secCustomEndpoint.btnCustomClearKey, activity.getString(R.string.ai_provider_clear_key_btn));

        IncludeAiSecPersonalBinding ps = rootBinding.secPersonal;
        TooltipCompat.setTooltipText(ps.btnPersonalCancel, activity.getString(R.string.ai_btn_cancel));
        TooltipCompat.setTooltipText(ps.btnPersonalReset, activity.getString(R.string.ai_btn_reset_defaults));

        TooltipCompat.setTooltipText(rootBinding.secMemory.btnMemClearAll, activity.getString(R.string.ai_mem_clear_all_btn));
        TooltipCompat.setTooltipText(rootBinding.secTheme.btnAiThemeRestore, activity.getString(R.string.ai_theme_restore_btn));
    }

    void renderAll() {
        renderProviders();
        renderCustomEndpoint();
        renderPersonalSettings();
        renderMemory();
        renderPermissions();
        renderThemeState();
        renderAutomation();
        renderGlobalAi();
    }

    private void wireProviders() {
        IncludeAiSecProvidersBinding p = rootBinding.secProviders;
        p.btnSelectGemini.setOnClickListener(v -> switchProvider(AIProviderType.GEMINI));
        p.btnSelectOpenrouter.setOnClickListener(v -> switchProvider(AIProviderType.OPENROUTER));
        p.btnSelectCustom.setOnClickListener(v -> switchProvider(AIProviderType.CUSTOM_OPENAI));

        p.btnTestGemini.setOnClickListener(v -> testProvider(AIProviderType.GEMINI));
        p.btnTestOpenrouter.setOnClickListener(v -> testProvider(AIProviderType.OPENROUTER));
        p.btnConfigureCustom.setOnClickListener(v -> host.openSection(OpenChatAISettingsSection.CUSTOM_ENDPOINT));

        p.btnKeyGemini.setOnClickListener(v -> showKeyInputDialog(AIProviderType.GEMINI));
        p.btnKeyOpenrouter.setOnClickListener(v -> showKeyInputDialog(AIProviderType.OPENROUTER));

        p.switchProviderFallback.setOnCheckedChangeListener((btn, checked) -> {
            if (bindingUi) return;
            host.getExecutor().execute(() -> {
                AIPersonalSettingsEntity s = host.getEngine().getPersonalSettings(host.getUserId());
                s.allowFallback = checked;
                host.getEngine().savePersonalSettings(s);
            });
        });

        p.btnProvidersCloudSync.setOnClickListener(v -> triggerCloudSyncNow());
    }

    private void switchProvider(@NonNull AIProviderType type) {
        host.getExecutor().execute(() -> {
            host.getEngine().getProviderManager().setActiveProvider(host.getUserId(), type);
            activity.runOnUiThread(() -> {
                if (!activity.isDestroyed()) {
                    Toast.makeText(activity, "Active provider: " + type.displayName, Toast.LENGTH_SHORT).show();
                    host.refreshAllSections();
                }
            });
        });
    }

    private void testProvider(@NonNull AIProviderType type) {
        rootBinding.secProviders.textProviderTestOutput.setVisibility(View.VISIBLE);
        rootBinding.secProviders.textProviderTestOutput.setText("Testing " + type.displayName + "...");
        host.getExecutor().execute(() -> {
            AIProvider.ConnectionTestResult res = host.getEngine().getProviderManager().testConnection(host.getUserId(), type, null);
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                rootBinding.secProviders.textProviderTestOutput.setText(res.message);
                renderProviders();
            });
        });
    }

    private void showKeyInputDialog(@NonNull AIProviderType type) {
        EditText input = new EditText(activity);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setHint("Paste API key (encrypted locally with Keystore)");
        AlertDialog dlg = new MaterialAlertDialogBuilder(activity)
                .setTitle(type.displayName + " Local Key")
                .setView(input)
                .setPositiveButton(R.string.privacy_save, (d, w) -> {
                    String raw = input.getText().toString().trim();
                    if (!raw.isEmpty()) {
                        host.getExecutor().execute(() -> {
                            host.getEngine().getProviderManager().saveProviderApiKey(host.getUserId(), type, raw);
                            activity.runOnUiThread(() -> {
                                if (!activity.isDestroyed()) host.refreshAllSections();
                            });
                        });
                    }
                })
                .setNeutralButton(R.string.ai_provider_clear_key_btn, (d, w) -> host.getExecutor().execute(() -> {
                    host.getEngine().getProviderManager().clearProviderApiKey(host.getUserId(), type);
                    activity.runOnUiThread(() -> {
                        if (!activity.isDestroyed()) host.refreshAllSections();
                    });
                }))
                .setNegativeButton(R.string.common_cancel, null)
                .show();
        GlassEffectStyler.styleDialog(activity, dlg);
    }

    private void wireCustomEndpoint() {
        IncludeAiSecCustomEndpointBinding c = rootBinding.secCustomEndpoint;
        c.btnCustomTestSave.setOnClickListener(v -> {
            String name = textOf(c.etCustomDisplayName);
            String url = textOf(c.etCustomEndpointUrl);
            String key = textOf(c.etCustomApiKey);
            String chatPath = textOf(c.etCustomChatPath);
            String modelsPath = textOf(c.etCustomModelsPath);
            String headers = textOf(c.etCustomHeadersJson);
            c.textCustomEndpointStatus.setText("Validating HTTPS endpoint & testing connectivity...");
            host.getExecutor().execute(() -> {
                CustomOpenAICompatibleProvider.SaveValidationResult res =
                        host.getEngine().getProviderManager().saveAndVerifyCustomEndpoint(
                                host.getUserId(), name, url, key, chatPath, modelsPath, headers
                        );
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    c.etCustomApiKey.setText("");
                    c.textCustomEndpointStatus.setText((res.valid ? "Verified: " : "Error: ") + res.message);
                    host.refreshAllSections();
                });
            });
        });

        c.btnCustomClearKey.setOnClickListener(v -> host.getExecutor().execute(() -> {
            host.getEngine().getProviderManager().clearProviderApiKey(host.getUserId(), AIProviderType.CUSTOM_OPENAI);
            activity.runOnUiThread(() -> {
                if (!activity.isDestroyed()) {
                    c.textCustomEndpointStatus.setText("Local encrypted API key cleared.");
                    host.refreshAllSections();
                }
            });
        }));
    }

    private void wirePersonalSettings() {
        IncludeAiSecPersonalBinding ps = rootBinding.secPersonal;
        ps.btnPersonalSave.setOnClickListener(v -> host.getExecutor().execute(() -> {
            AIPersonalSettingsEntity entity = host.getEngine().getPersonalSettings(host.getUserId());
            if (ps.rbModeFast.isChecked()) entity.executionMode = AIExecutionMode.FAST.name();
            else if (ps.rbModeAdvanced.isChecked()) entity.executionMode = AIExecutionMode.ADVANCED.name();
            else entity.executionMode = AIExecutionMode.BALANCED.name();

            if (ps.chipPersProfessional.isChecked()) entity.personality = "PROFESSIONAL";
            else if (ps.chipPersConcise.isChecked()) entity.personality = "CONCISE";
            else if (ps.chipPersFriendly.isChecked()) entity.personality = "FRIENDLY";
            else if (ps.chipPersCreative.isChecked()) entity.personality = "CREATIVE";
            else entity.personality = "HELPFUL";

            if (ps.chipLenShort.isChecked()) entity.responseLength = "SHORT";
            else if (ps.chipLenDetailed.isChecked()) entity.responseLength = "DETAILED";
            else entity.responseLength = "BALANCED";

            String lang = textOf(ps.etPersonalLanguage);
            entity.responseLanguage = lang.isEmpty() ? "Auto" : lang;
            entity.streamingEnabled = ps.switchFeatStreaming.isChecked();
            entity.smartSuggestionsEnabled = ps.switchFeatSmartReplies.isChecked();
            entity.messageAssistanceEnabled = ps.switchFeatMessageAssist.isChecked();
            entity.friendSearchEnabled = ps.switchFeatFriendSearch.isChecked();
            entity.themeAssistanceEnabled = ps.switchFeatThemeAssist.isChecked();
            entity.automationEnabled = ps.switchFeatAutomation.isChecked();
            host.getEngine().savePersonalSettings(entity);

            activity.runOnUiThread(() -> {
                if (!activity.isDestroyed()) {
                    Toast.makeText(activity, "Personal AI settings saved", Toast.LENGTH_SHORT).show();
                    host.refreshAllSections();
                }
            });
        }));
        ps.btnPersonalCancel.setOnClickListener(v -> renderPersonalSettings());
        ps.btnPersonalReset.setOnClickListener(v -> host.getExecutor().execute(() -> {
            host.getEngine().resetPersonalSettings(host.getUserId());
            activity.runOnUiThread(() -> {
                if (!activity.isDestroyed()) {
                    Toast.makeText(activity, "Personal AI defaults restored", Toast.LENGTH_SHORT).show();
                    host.refreshAllSections();
                }
            });
        }));
    }

    private void wireMemory() {
        IncludeAiSecMemoryBinding m = rootBinding.secMemory;
        m.switchMemMaster.setOnCheckedChangeListener((b, c) -> updateMemFlag(s -> s.memoryEnabled = c));
        m.switchMemProfile.setOnCheckedChangeListener((b, c) -> updateMemFlag(s -> s.userProfileMemoryEnabled = c));
        m.switchMemConv.setOnCheckedChangeListener((b, c) -> updateMemFlag(s -> s.conversationMemoryEnabled = c));
        m.switchMemTask.setOnCheckedChangeListener((b, c) -> updateMemFlag(s -> s.taskMemoryEnabled = c));
        m.switchMemSync.setOnCheckedChangeListener((b, c) -> updateMemFlag(s -> s.syncPreferencesWithAccount = c));

        m.btnMemAdd.setOnClickListener(v -> showAddMemoryDialog());
        m.btnMemClearAll.setOnClickListener(v -> {
            AlertDialog dlg = new MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.ai_mem_clear_all_btn)
                    .setMessage("Delete all saved AI memory items on this device?")
                    .setPositiveButton(R.string.ai_auto_delete_btn, (d, w) -> host.getExecutor().execute(() -> {
                        host.getEngine().getMemoryManager().clearAll(host.getUserId());
                        activity.runOnUiThread(() -> {
                            if (!activity.isDestroyed()) renderMemory();
                        });
                    }))
                    .setNegativeButton(R.string.common_cancel, null)
                    .show();
            GlassEffectStyler.styleDialog(activity, dlg);
        });
    }

    private interface SettingsMutator { void apply(AIPersonalSettingsEntity s); }

    private void updateMemFlag(SettingsMutator mutator) {
        if (bindingUi) return;
        host.getExecutor().execute(() -> {
            AIPersonalSettingsEntity s = host.getEngine().getPersonalSettings(host.getUserId());
            mutator.apply(s);
            host.getEngine().savePersonalSettings(s);
        });
    }

    private void showAddMemoryDialog() {
        LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * activity.getResources().getDisplayMetrics().density);
        container.setPadding(pad, pad / 2, pad, 0);

        EditText etTitle = new EditText(activity);
        etTitle.setHint("Memory title (e.g. Preferred Tone)");
        EditText etContent = new EditText(activity);
        etContent.setHint("Memory note (credentials automatically blocked)");
        container.addView(etTitle);
        container.addView(etContent);

        AlertDialog dlg = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.ai_mem_add_btn)
                .setView(container)
                .setPositiveButton(R.string.privacy_save, (d, w) -> {
                    String title = etTitle.getText().toString().trim();
                    String content = etContent.getText().toString().trim();
                    host.getExecutor().execute(() -> {
                        AIMemoryEntity saved = host.getEngine().getMemoryManager().saveMemory(
                                host.getUserId(),
                                AIMemoryManager.MemoryCategory.USER_PROFILE,
                                title,
                                content,
                                null,
                                3,
                                false
                        );
                        activity.runOnUiThread(() -> {
                            if (!activity.isDestroyed()) {
                                Toast.makeText(activity, saved != null ? "Memory saved" : "Rejected (disabled or credential-like text)", Toast.LENGTH_SHORT).show();
                                renderMemory();
                            }
                        });
                    });
                })
                .setNegativeButton(R.string.common_cancel, null)
                .show();
        GlassEffectStyler.styleDialog(activity, dlg);
    }

    private void wirePermissions() {
        rootBinding.secPermissions.btnPermReset.setOnClickListener(v -> host.getExecutor().execute(() -> {
            host.getEngine().getPermissionManager().resetDefaults(host.getUserId(), true);
            activity.runOnUiThread(() -> {
                if (!activity.isDestroyed()) {
                    Toast.makeText(activity, "AI permissions reset to defaults", Toast.LENGTH_SHORT).show();
                    renderPermissions();
                }
            });
        }));
    }

    private void wireThemeControl() {
        IncludeAiSecThemeBinding t = rootBinding.secTheme;
        t.btnAiThemeAnalyze.setOnClickListener(v -> {
            AIThemeAssistant.ThemeAnalysis analysis = host.getEngine().getThemeAssistant().analyzeCurrentTheme();
            t.textAiThemeAnalysisResult.setText(analysis.summary + "\n" + String.join("\n", analysis.suggestions));
        });
        t.chipPresetOcean.setOnClickListener(v -> t.etAiThemePrompt.setText("Ocean dark midnight"));
        t.chipPresetAmoled.setOnClickListener(v -> t.etAiThemePrompt.setText("AMOLED emerald dark"));
        t.chipPresetMinimalLight.setOnClickListener(v -> t.etAiThemePrompt.setText("Minimal light clean"));
        t.chipPresetRose.setOnClickListener(v -> t.etAiThemePrompt.setText("Rose pink pill dark"));

        t.btnAiThemePreview.setOnClickListener(v -> {
            String prompt = textOf(t.etAiThemePrompt);
            if (prompt.isEmpty()) prompt = "Ocean dark";
            ThemeConfig draft = host.getEngine().getThemeAssistant().generateThemeFromPrompt(prompt);
            lastThemePreview = host.getEngine().getThemeAssistant().validateAndPreview(draft);
            t.layoutAiThemePreviewSwatches.setVisibility(View.VISIBLE);
            t.swatchThemePrimary.setBackgroundColor(lastThemePreview.preview.getGlobal().getPrimary());
            t.swatchThemeBg.setBackgroundColor(lastThemePreview.preview.getGlobal().getBackground());
            t.swatchThemeSurface.setBackgroundColor(lastThemePreview.preview.getGlobal().getSurface());
            t.swatchThemeOutBubble.setBackgroundColor(lastThemePreview.preview.getBubbles().getOutgoingBg());
            t.textAiThemePreviewValidation.setText(lastThemePreview.message);
            t.btnAiThemeApply.setEnabled(true);
        });

        t.btnAiThemeApply.setOnClickListener(v -> {
            if (lastThemePreview == null) return;
            AlertDialog dlg = new MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.openchat_ai_confirm_title)
                    .setMessage("Apply this generated AI theme across OpenChat?")
                    .setPositiveButton(R.string.ai_theme_apply_btn, (d, w) -> {
                        host.getEngine().getThemeAssistant().applyValidatedTheme(
                                host.getUserId(), lastThemePreview.normalizedConfig, true
                        );
                        renderThemeState();
                        Toast.makeText(activity, "AI theme applied", Toast.LENGTH_SHORT).show();
                    })
                    .setNegativeButton(R.string.common_cancel, null)
                    .show();
            GlassEffectStyler.styleDialog(activity, dlg);
        });

        t.btnAiThemeRestore.setOnClickListener(v -> {
            if (host.getEngine().getThemeAssistant().restorePreviousTheme(host.getUserId()) != null) {
                Toast.makeText(activity, "Previous theme restored", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(activity, "No previous AI theme snapshot", Toast.LENGTH_SHORT).show();
            }
            renderThemeState();
        });
    }

    private void wireAutomation() {
        rootBinding.secAutomation.btnAutoCreateRule.setOnClickListener(v -> showCreateAutomationDialog());
    }

    private void showCreateAutomationDialog() {
        EditText etName = new EditText(activity);
        etName.setHint("Rule name (e.g. Daily Contrast Check)");
        AlertDialog dlg = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.ai_auto_create_btn)
                .setView(etName)
                .setPositiveButton(R.string.privacy_save, (d, w) -> {
                    String name = etName.getText().toString().trim();
                    host.getExecutor().execute(() -> {
                        try {
                            JSONArray steps = new JSONArray().put(new JSONObject()
                                    .put("tool", "get_current_theme")
                                    .put("arguments", new JSONObject()));
                            host.getEngine().getAutomationEngine().createOrUpdateRule(
                                    host.getUserId(), null, name, "Inspects theme health & contrast on demand",
                                    "MANUAL", new JSONObject(), steps, true, true, 3
                            );
                        } catch (Exception ignored) {}
                        activity.runOnUiThread(() -> {
                            if (!activity.isDestroyed()) renderAutomation();
                        });
                    });
                })
                .setNegativeButton(R.string.common_cancel, null)
                .show();
        GlassEffectStyler.styleDialog(activity, dlg);
    }

    void renderProviders() {
        host.getExecutor().execute(() -> {
            String uid = host.getUserId();
            AIProviderType active = host.getEngine().getProviderManager().getActiveProviderType(uid);
            AIPersonalSettingsEntity ps = host.getEngine().getPersonalSettings(uid);
            AICredentialManager.CredentialInspection gCred = host.getEngine().getProviderManager().inspectCredentialStatus(uid, AIProviderType.GEMINI);
            AICredentialManager.CredentialInspection oCred = host.getEngine().getProviderManager().inspectCredentialStatus(uid, AIProviderType.OPENROUTER);
            AICredentialManager.CredentialInspection cCred = host.getEngine().getProviderManager().inspectCredentialStatus(uid, AIProviderType.CUSTOM_OPENAI);
            AIProviderConfigEntity cCfg = host.getEngine().getProviderManager().getOrCreateProviderConfig(uid, AIProviderType.CUSTOM_OPENAI);
            String syncSummary = host.getEngine().getCloudSyncManager().getCurrentSyncSummary(uid);

            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                IncludeAiSecProvidersBinding p = rootBinding.secProviders;
                ResolvedTheme theme = host.getResolvedTheme();
                OpenChatAIThemeApplier.styleTree(p.getRoot(), theme);

                boolean isGemini = active == AIProviderType.GEMINI;
                boolean isOpenRouter = active == AIProviderType.OPENROUTER;
                boolean isCustom = active == AIProviderType.CUSTOM_OPENAI;

                p.badgeProviderGeminiPill.setVisibility(isGemini ? View.VISIBLE : View.GONE);
                p.badgeProviderOpenrouterPill.setVisibility(isOpenRouter ? View.VISIBLE : View.GONE);
                p.badgeProviderCustomPill.setVisibility(isCustom ? View.VISIBLE : View.GONE);

                if (isGemini) {
                    OpenChatAIThemeApplier.styleActivePillContainer(
                            p.badgeProviderGeminiPill,
                            p.badgeProviderGeminiPill.getChildAt(0),
                            p.badgeProviderGemini,
                            theme
                    );
                }
                if (isOpenRouter) {
                    OpenChatAIThemeApplier.styleActivePillContainer(
                            p.badgeProviderOpenrouterPill,
                            p.badgeProviderOpenrouterPill.getChildAt(0),
                            p.badgeProviderOpenrouter,
                            theme
                    );
                }
                if (isCustom) {
                    OpenChatAIThemeApplier.styleActivePillContainer(
                            p.badgeProviderCustomPill,
                            p.badgeProviderCustomPill.getChildAt(0),
                            p.badgeProviderCustom,
                            theme
                    );
                }

                OpenChatAIThemeApplier.applyActiveCardHighlight(p.cardProviderGemini, theme, isGemini);
                OpenChatAIThemeApplier.applyActiveCardHighlight(p.cardProviderOpenrouter, theme, isOpenRouter);
                OpenChatAIThemeApplier.applyActiveCardHighlight(p.cardProviderCustom, theme, isCustom);

                p.btnSelectGemini.setText(isGemini ? R.string.ai_model_active_pill : R.string.ai_provider_select_btn);
                p.btnSelectOpenrouter.setText(isOpenRouter ? R.string.ai_model_active_pill : R.string.ai_provider_select_btn);
                p.btnSelectCustom.setText(isCustom ? R.string.ai_model_active_pill : R.string.ai_provider_select_btn);
                OpenChatAIThemeApplier.styleActiveSelectionButton(p.btnSelectGemini, theme, isGemini);
                OpenChatAIThemeApplier.styleActiveSelectionButton(p.btnSelectOpenrouter, theme, isOpenRouter);
                OpenChatAIThemeApplier.styleActiveSelectionButton(p.btnSelectCustom, theme, isCustom);

                p.statusProviderGemini.setText("Credential: " + gCred.source.name() + " • Configured: " + gCred.configured);
                p.statusProviderOpenrouter.setText("Credential: " + oCred.source.name() + " • Configured: " + oCred.configured);
                p.statusProviderCustom.setText("Endpoint: " + (cCfg.endpointUrl.isEmpty() ? "Not set" : cCfg.endpointUrl)
                        + " • Key: " + cCred.source.name());
                p.textProvidersCloudSyncStatus.setText(syncSummary);
                bindingUi = true;
                p.switchProviderFallback.setChecked(ps.allowFallback);
                bindingUi = false;
            });
        });
    }

    void renderCustomEndpoint() {
        host.getExecutor().execute(() -> {
            AIProviderConfigEntity cfg = host.getEngine().getProviderManager().getOrCreateProviderConfig(host.getUserId(), AIProviderType.CUSTOM_OPENAI);
            AICredentialManager.CredentialInspection cred = host.getEngine().getProviderManager().inspectCredentialStatus(host.getUserId(), AIProviderType.CUSTOM_OPENAI);
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                IncludeAiSecCustomEndpointBinding c = rootBinding.secCustomEndpoint;
                if (textOf(c.etCustomDisplayName).isEmpty()) c.etCustomDisplayName.setText(cfg.displayName);
                if (textOf(c.etCustomEndpointUrl).isEmpty()) c.etCustomEndpointUrl.setText(cfg.endpointUrl);
                if (textOf(c.etCustomChatPath).isEmpty()) c.etCustomChatPath.setText(cfg.chatPath);
                if (textOf(c.etCustomModelsPath).isEmpty()) c.etCustomModelsPath.setText(cfg.modelsPath);
                if (textOf(c.etCustomHeadersJson).isEmpty() && cfg.customHeadersJson != null) {
                    c.etCustomHeadersJson.setText(cfg.customHeadersJson);
                }
                c.textCustomEndpointStatus.setText("Status: " + cfg.lastStatus + " | Keystore Encrypted Key: " + cred.configured);
            });
        });
    }

    void renderPersonalSettings() {
        host.getExecutor().execute(() -> {
            AIPersonalSettingsEntity s = host.getEngine().getPersonalSettings(host.getUserId());
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                IncludeAiSecPersonalBinding ps = rootBinding.secPersonal;
                AIExecutionMode mode = AIExecutionMode.fromKey(s.executionMode);
                if (mode == AIExecutionMode.FAST) ps.rbModeFast.setChecked(true);
                else if (mode == AIExecutionMode.ADVANCED) ps.rbModeAdvanced.setChecked(true);
                else ps.rbModeBalanced.setChecked(true);

                if ("PROFESSIONAL".equalsIgnoreCase(s.personality)) ps.chipPersProfessional.setChecked(true);
                else if ("CONCISE".equalsIgnoreCase(s.personality)) ps.chipPersConcise.setChecked(true);
                else if ("FRIENDLY".equalsIgnoreCase(s.personality)) ps.chipPersFriendly.setChecked(true);
                else if ("CREATIVE".equalsIgnoreCase(s.personality)) ps.chipPersCreative.setChecked(true);
                else ps.chipPersHelpful.setChecked(true);

                if ("SHORT".equalsIgnoreCase(s.responseLength)) ps.chipLenShort.setChecked(true);
                else if ("DETAILED".equalsIgnoreCase(s.responseLength)) ps.chipLenDetailed.setChecked(true);
                else ps.chipLenBalanced.setChecked(true);

                ps.etPersonalLanguage.setText(s.responseLanguage);
                ps.switchFeatStreaming.setChecked(s.streamingEnabled);
                ps.switchFeatSmartReplies.setChecked(s.smartSuggestionsEnabled);
                ps.switchFeatMessageAssist.setChecked(s.messageAssistanceEnabled);
                ps.switchFeatFriendSearch.setChecked(s.friendSearchEnabled);
                ps.switchFeatThemeAssist.setChecked(s.themeAssistanceEnabled);
                ps.switchFeatAutomation.setChecked(s.automationEnabled);
            });
        });
    }

    void renderMemory() {
        host.getExecutor().execute(() -> {
            String uid = host.getUserId();
            AIPersonalSettingsEntity s = host.getEngine().getPersonalSettings(uid);
            List<AIMemoryEntity> items = host.getEngine().getMemoryManager().getAllMemories(uid);
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                IncludeAiSecMemoryBinding m = rootBinding.secMemory;
                bindingUi = true;
                m.switchMemMaster.setChecked(s.memoryEnabled);
                m.switchMemProfile.setChecked(s.userProfileMemoryEnabled);
                m.switchMemConv.setChecked(s.conversationMemoryEnabled);
                m.switchMemTask.setChecked(s.taskMemoryEnabled);
                m.switchMemSync.setChecked(s.syncPreferencesWithAccount);
                bindingUi = false;

                m.containerMemoryItems.removeAllViews();
                m.textMemEmpty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                LayoutInflater inflater = LayoutInflater.from(activity);
                for (AIMemoryEntity mem : items) {
                    ItemAiMemoryCardBinding card = ItemAiMemoryCardBinding.inflate(inflater, m.containerMemoryItems, false);
                    card.textMemItemCategory.setText(mem.category);
                    card.textMemItemTitle.setText(mem.title);
                    card.textMemItemContent.setText(mem.content);
                    OpenChatAIThemeApplier.styleTree(card.getRoot(), host.getResolvedTheme());
                    card.btnMemItemDelete.setOnClickListener(v -> host.getExecutor().execute(() -> {
                        host.getEngine().getMemoryManager().deleteMemory(uid, mem.id);
                        activity.runOnUiThread(() -> {
                            if (!activity.isDestroyed()) renderMemory();
                        });
                    }));
                    m.containerMemoryItems.addView(card.getRoot());
                }
            });
        });
    }

    void renderPermissions() {
        host.getExecutor().execute(() -> {
            String uid = host.getUserId();
            List<AIPermissionEntity> perms = host.getEngine().getPermissionManager().getAllPermissions(uid);
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                rootBinding.secPermissions.containerPermissionsList.removeAllViews();
                LayoutInflater inflater = LayoutInflater.from(activity);
                for (AIPermissionEntity entity : perms) {
                    AIPermissionCategory cat = AIPermissionCategory.fromKey(entity.category);
                    if (cat == null) continue;
                    ItemAiPermissionCardBinding card = ItemAiPermissionCardBinding.inflate(
                            inflater, rootBinding.secPermissions.containerPermissionsList, false
                    );
                    card.textPermItemTitle.setText(cat.title);
                    card.textPermItemDesc.setText(cat.description);
                    card.switchPermGrant.setChecked(entity.granted);
                    card.switchPermConfirm.setChecked(entity.requireConfirmation);
                    OpenChatAIThemeApplier.styleTree(card.getRoot(), host.getResolvedTheme());

                    card.switchPermGrant.setOnCheckedChangeListener((b, granted) -> host.getExecutor().execute(() ->
                            host.getEngine().getPermissionManager().setPermission(
                                    uid, cat, granted, card.switchPermConfirm.isChecked(), true
                            )
                    ));
                    card.switchPermConfirm.setOnCheckedChangeListener((b, reqConfirm) -> host.getExecutor().execute(() ->
                            host.getEngine().getPermissionManager().setPermission(
                                    uid, cat, card.switchPermGrant.isChecked(), reqConfirm, true
                            )
                    ));
                    rootBinding.secPermissions.containerPermissionsList.addView(card.getRoot());
                }
            });
        });
    }

    void renderThemeState() {
        rootBinding.secTheme.btnAiThemeRestore.setEnabled(host.getEngine().getThemeAssistant().canRestorePrevious());
    }

    void renderAutomation() {
        host.getExecutor().execute(() -> {
            String uid = host.getUserId();
            host.getEngine().getAutomationEngine().seedDefaultTemplatesIfEmpty(uid);
            List<AIAutomationRuleEntity> rules = host.getEngine().getAutomationEngine().getRules(uid);
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                rootBinding.secAutomation.containerAutomationRules.removeAllViews();
                rootBinding.secAutomation.textAutoEmpty.setVisibility(rules.isEmpty() ? View.VISIBLE : View.GONE);
                LayoutInflater inflater = LayoutInflater.from(activity);
                for (AIAutomationRuleEntity rule : rules) {
                    ItemAiAutomationRuleBinding card = ItemAiAutomationRuleBinding.inflate(
                            inflater, rootBinding.secAutomation.containerAutomationRules, false
                    );
                    card.textAutoItemName.setText(rule.name);
                    card.textAutoItemDesc.setText(rule.description);
                    card.textAutoItemStatus.setText("Status: " + rule.lastStatus + " • Max steps: " + rule.maxSteps);
                    card.switchAutoItemEnabled.setChecked(rule.enabled);
                    OpenChatAIThemeApplier.styleTree(card.getRoot(), host.getResolvedTheme());

                    card.switchAutoItemEnabled.setOnCheckedChangeListener((b, checked) -> host.getExecutor().execute(() ->
                            host.getEngine().getAutomationEngine().setRuleEnabled(uid, rule.id, checked)
                    ));
                    card.btnAutoItemCancel.setOnClickListener(v -> host.getEngine().getAutomationEngine().cancelRule(rule.id));
                    TooltipCompat.setTooltipText(card.btnAutoItemCancel, activity.getString(R.string.ai_auto_cancel_btn));
                    TooltipCompat.setTooltipText(card.btnAutoItemDelete, activity.getString(R.string.ai_auto_delete_btn));
                    card.btnAutoItemDelete.setOnClickListener(v -> host.getExecutor().execute(() -> {
                        host.getEngine().getAutomationEngine().deleteRule(uid, rule.id);
                        activity.runOnUiThread(() -> {
                            if (!activity.isDestroyed()) renderAutomation();
                        });
                    }));
                    card.btnAutoItemRun.setOnClickListener(v -> executeRuleWithConfirm(uid, rule));
                    rootBinding.secAutomation.containerAutomationRules.addView(card.getRoot());
                }
            });
        });
    }

    private void executeRuleWithConfirm(@NonNull String uid, @NonNull AIAutomationRuleEntity rule) {
        host.getExecutor().execute(() -> {
            AIAutomationEngine.AutomationRunResult res = host.getEngine().getAutomationEngine().runRule(uid, rule.id, false);
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (res.awaitingConfirmation) {
                    AlertDialog dlg = new MaterialAlertDialogBuilder(activity)
                            .setTitle(R.string.openchat_ai_confirm_title)
                            .setMessage(res.summary)
                            .setPositiveButton(R.string.openchat_ai_confirm_allow, (d, w) -> host.getExecutor().execute(() -> {
                                AIAutomationEngine.AutomationRunResult confirmed =
                                        host.getEngine().getAutomationEngine().runRule(uid, rule.id, true);
                                activity.runOnUiThread(() -> {
                                    if (!activity.isDestroyed()) {
                                        Toast.makeText(activity, confirmed.summary, Toast.LENGTH_SHORT).show();
                                        renderAutomation();
                                    }
                                });
                            }))
                            .setNegativeButton(R.string.common_cancel, null)
                            .show();
                    GlassEffectStyler.styleDialog(activity, dlg);
                } else {
                    Toast.makeText(activity, res.summary, Toast.LENGTH_SHORT).show();
                    renderAutomation();
                }
            });
        });
    }

    private void wireGlobalAi() {
        IncludeAiSecGlobalBinding g = rootBinding.secGlobal;
        g.switchAiGlobalMaster.setOnCheckedChangeListener((btn, checked) ->
                updateGlobalFlag(s -> s.globalAiEnabled = checked, true));
        g.switchAiGlobalSearch.setOnCheckedChangeListener((btn, checked) ->
                updateGlobalFlag(s -> s.externalSearchEnabled = checked, false));
        g.switchAiGlobalWebReader.setOnCheckedChangeListener((btn, checked) ->
                updateGlobalFlag(s -> s.webReaderEnabled = checked, false));
        g.switchAiGlobalExternalCmd.setOnCheckedChangeListener((btn, checked) ->
                updateGlobalFlag(s -> s.externalCommandEnabled = checked, false));
        g.switchAiGlobalAutoSync.setOnCheckedChangeListener((btn, checked) ->
                updateGlobalFlag(s -> s.autoCloudSyncEnabled = checked, false));
        g.btnAiGlobalSyncNow.setOnClickListener(v -> triggerCloudSyncNow());
    }

    private void updateGlobalFlag(@NonNull SettingsMutator mutator, boolean refreshHeaderPill) {
        if (bindingUi) return;
        host.getExecutor().execute(() -> {
            AIPersonalSettingsEntity s = host.getEngine().getPersonalSettings(host.getUserId());
            mutator.apply(s);
            host.getEngine().savePersonalSettings(s);
            if (refreshHeaderPill) {
                activity.runOnUiThread(() -> {
                    if (!activity.isDestroyed()) {
                        renderGlobalAi();
                    }
                });
            }
        });
    }

    void renderGlobalAi() {
        host.getExecutor().execute(() -> {
            String uid = host.getUserId();
            AIPersonalSettingsEntity s = host.getEngine().getPersonalSettings(uid);
            String syncSummary = host.getEngine().getCloudSyncManager().getCurrentSyncSummary(uid);
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                IncludeAiSecGlobalBinding g = rootBinding.secGlobal;
                ResolvedTheme theme = host.getResolvedTheme();
                OpenChatAIThemeApplier.styleTree(g.getRoot(), theme);

                bindingUi = true;
                g.switchAiGlobalMaster.setChecked(s.globalAiEnabled);
                g.switchAiGlobalSearch.setChecked(s.externalSearchEnabled);
                g.switchAiGlobalWebReader.setChecked(s.webReaderEnabled);
                g.switchAiGlobalExternalCmd.setChecked(s.externalCommandEnabled);
                g.switchAiGlobalAutoSync.setChecked(s.autoCloudSyncEnabled);
                bindingUi = false;

                boolean globalOn = s.globalAiEnabled;
                g.switchAiGlobalSearch.setEnabled(globalOn);
                g.switchAiGlobalWebReader.setEnabled(globalOn);
                g.switchAiGlobalExternalCmd.setEnabled(globalOn);

                g.textAiGlobalModePill.setText(
                        globalOn ? R.string.ai_global_status_global : R.string.ai_global_status_in_app
                );
                OpenChatAIThemeApplier.applyActiveCardHighlight(g.cardAiGlobalScope, theme, globalOn);
                if (globalOn) {
                    OpenChatAIThemeApplier.styleActivePillContainer(
                            g.pillAiGlobalMode, g.dotAiGlobalMode, g.textAiGlobalModePill, theme
                    );
                } else {
                    int neutralText = theme.getGlobal().getSecondaryText();
                    g.pillAiGlobalMode.setBackgroundResource(R.drawable.bg_ai_active_pill);
                    g.dotAiGlobalMode.setBackgroundTintList(
                            android.content.res.ColorStateList.valueOf(neutralText)
                    );
                    g.textAiGlobalModePill.setTextColor(neutralText);
                }

                g.textAiGlobalScopeSummary.setText(globalOn
                        ? "Global AI is ACTIVE. External public web search, webpage reading, and general-world reasoning follow your switches below."
                        : "In-App Only Mode is ACTIVE. AI operates strictly within OpenChat workflows and cannot browse external websites.");
                g.textAiGlobalSyncStatus.setText(syncSummary);
            });
        });
    }

    void triggerCloudSyncNow() {
        String syncingText = activity.getString(R.string.ai_cloud_sync_syncing);
        rootBinding.secDashboard.btnAiDashSync.setEnabled(false);
        rootBinding.secProviders.btnProvidersCloudSync.setEnabled(false);
        rootBinding.secGlobal.btnAiGlobalSyncNow.setEnabled(false);
        rootBinding.secDashboard.textAiDashSyncStatus.setText(syncingText);
        rootBinding.secProviders.textProvidersCloudSyncStatus.setText(syncingText);
        rootBinding.secGlobal.textAiGlobalSyncStatus.setText(syncingText);

        host.getExecutor().execute(() -> {
            AICloudSyncManager.SyncResult res =
                    host.getEngine().getCloudSyncManager().syncNowBlocking(host.getUserId(), false);
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                rootBinding.secDashboard.btnAiDashSync.setEnabled(true);
                rootBinding.secProviders.btnProvidersCloudSync.setEnabled(true);
                rootBinding.secGlobal.btnAiGlobalSyncNow.setEnabled(true);
                Toast.makeText(activity, res.getMessage(), Toast.LENGTH_SHORT).show();
                host.refreshAllSections();
            });
        });
    }

    @NonNull
    private static String textOf(@NonNull android.widget.EditText et) {
        return et.getText() != null ? et.getText().toString().trim() : "";
    }
}
