package com.msi.openchat.feature.ai.settings;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.GridLayout;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.R;
import com.example.databinding.ActivityOpenchatAiSettingsBinding;
import com.example.databinding.IncludeAiSecDashboardBinding;
import com.example.databinding.ItemAiNavCardBinding;
import com.google.android.material.chip.Chip;
import com.msi.openchat.core.ai.OpenChatAIEngine;
import com.msi.openchat.core.ai.model.AIModelInfo;
import com.msi.openchat.core.ai.provider.AIProviderType;
import com.msi.openchat.core.ai.request.AIExecutionMode;
import com.msi.openchat.core.ai.security.AICredentialManager;
import com.msi.openchat.core.ai.storage.AIPersonalSettingsEntity;
import com.msi.openchat.core.di.ServiceLocator;
import com.msi.openchat.core.motion.AppMotion;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.ThemeDomain;
import com.msi.openchat.core.theme.ThemedActivity;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Full-screen edge-to-edge OpenChat AI Studio hosting all 12 dedicated XML configuration
 * screens with lazy per-section rendering/theming and responsive multi-column tablet layout.
 */
public final class OpenChatAISettingsActivity extends ThemedActivity
        implements AISettingsDiscoveryHelper.Host {

    public static final String EXTRA_INITIAL_SECTION = "extra_initial_section";
    private static final String KEY_ACTIVE_SECTION = "state_active_section";

    private ActivityOpenchatAiSettingsBinding binding;
    private OpenChatAIEngine engine;
    private ResolvedTheme resolvedTheme;
    private final ExecutorService executor = Executors.newFixedThreadPool(2);

    private AISettingsDiscoveryHelper discoveryHelper;
    private AISettingsControlHelper controlHelper;

    private final Map<OpenChatAISettingsSection, View> sectionViews =
            new EnumMap<>(OpenChatAISettingsSection.class);
    private final Map<OpenChatAISettingsSection, Chip> sectionChips =
            new EnumMap<>(OpenChatAISettingsSection.class);
    private final Set<OpenChatAISettingsSection> dirtySections =
            EnumSet.allOf(OpenChatAISettingsSection.class);
    private final Set<OpenChatAISettingsSection> themedSections =
            EnumSet.noneOf(OpenChatAISettingsSection.class);

    private OpenChatAISettingsSection currentSection = OpenChatAISettingsSection.DASHBOARD;
    private boolean bindingMasterSwitch = false;
    private boolean bindingChipBar = false;
    @Nullable private android.view.MenuItem personalResetMenuItem = null;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);

        engine = ServiceLocator.INSTANCE.getOpenChatAIEngine();
        binding = ActivityOpenchatAiSettingsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        setupInsets();
        mapSections();
        buildSectionTabs();
        buildDashboardNavCards();

        discoveryHelper = new AISettingsDiscoveryHelper(this, binding, this);
        controlHelper = new AISettingsControlHelper(this, binding, this);
        wireDashboard();
        discoveryHelper.wireEvents();
        controlHelper.wireEvents();

        String initialKey = savedInstanceState != null
                ? savedInstanceState.getString(KEY_ACTIVE_SECTION)
                : getIntent().getStringExtra(EXTRA_INITIAL_SECTION);
        OpenChatAISettingsSection initialSection = OpenChatAISettingsSection.fromKey(initialKey);

        resolvedTheme = ServiceLocator.INSTANCE.getThemeRuntime().getResolvedTheme().getValue();
        OpenChatAIThemeApplier.apply(this, binding, resolvedTheme, initialSection, themedSections);

        openSection(initialSection);
        setupBackNavigation();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshAllSections();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(KEY_ACTIVE_SECTION, currentSection.key);
    }

    @Override
    protected void onDestroy() {
        if (controlHelper != null) {
            controlHelper.release();
        }
        executor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onThemeChanged(@NonNull ResolvedTheme resolved, @NonNull Set<? extends ThemeDomain> changedDomains) {
        resolvedTheme = resolved;
        if (binding != null) {
            OpenChatAIThemeApplier.apply(this, binding, resolved, currentSection, themedSections);
        }
    }

    private void setupInsets() {
        final int headerPadL = binding.layoutAiSettingsHeader.getPaddingLeft();
        final int headerPadT = binding.layoutAiSettingsHeader.getPaddingTop();
        final int headerPadR = binding.layoutAiSettingsHeader.getPaddingRight();
        final int headerPadB = binding.layoutAiSettingsHeader.getPaddingBottom();

        final int scrollPadL = binding.scrollAiSettings.getPaddingLeft();
        final int scrollPadT = binding.scrollAiSettings.getPaddingTop();
        final int scrollPadR = binding.scrollAiSettings.getPaddingRight();
        final int scrollPadB = binding.scrollAiSettings.getPaddingBottom();

        ViewCompat.setOnApplyWindowInsetsListener(binding.aiSettingsRoot, (v, insets) -> {
            Insets sys = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            int bottomInset = Math.max(sys.bottom, ime.bottom);

            binding.layoutAiSettingsHeader.setPadding(
                    headerPadL + sys.left,
                    headerPadT + sys.top,
                    headerPadR + sys.right,
                    headerPadB
            );
            binding.scrollAiSettings.setPadding(
                    scrollPadL + sys.left,
                    scrollPadT,
                    scrollPadR + sys.right,
                    scrollPadB + bottomInset
            );
            return insets;
        });
        ViewCompat.requestApplyInsets(binding.aiSettingsRoot);
    }

    private void mapSections() {
        sectionViews.put(OpenChatAISettingsSection.DASHBOARD, binding.secDashboard.getRoot());
        sectionViews.put(OpenChatAISettingsSection.PROVIDERS, binding.secProviders.getRoot());
        sectionViews.put(OpenChatAISettingsSection.CUSTOM_ENDPOINT, binding.secCustomEndpoint.getRoot());
        sectionViews.put(OpenChatAISettingsSection.MODEL_DISCOVERY, binding.secDiscovery.getRoot());
        sectionViews.put(OpenChatAISettingsSection.MODEL_SELECTION, binding.secModelSelect.getRoot());
        sectionViews.put(OpenChatAISettingsSection.PERSONAL_AI, binding.secPersonal.getRoot());
        sectionViews.put(OpenChatAISettingsSection.MEMORY_CONTEXT, binding.secMemory.getRoot());
        sectionViews.put(OpenChatAISettingsSection.CAPABILITIES, binding.secCapabilities.getRoot());
        sectionViews.put(OpenChatAISettingsSection.PERMISSIONS, binding.secPermissions.getRoot());
        sectionViews.put(OpenChatAISettingsSection.THEME_CONTROL, binding.secTheme.getRoot());
        sectionViews.put(OpenChatAISettingsSection.AUTOMATION, binding.secAutomation.getRoot());
        sectionViews.put(OpenChatAISettingsSection.GLOBAL_AI, binding.secGlobal.getRoot());
        sectionViews.put(OpenChatAISettingsSection.USAGE_DIAGNOSTICS, binding.secDiagnostics.getRoot());
    }

    private void buildSectionTabs() {
        binding.chipGroupAiSections.removeAllViews();
        sectionChips.clear();
        float density = getResources().getDisplayMetrics().density;
        float iconSizePx = 16f * density;
        for (OpenChatAISettingsSection section : OpenChatAISettingsSection.values()) {
            Chip chip = new Chip(this);
            chip.setId(View.generateViewId());
            chip.setText(section.titleRes);
            chip.setChipIconResource(section.iconRes);
            chip.setChipIconVisible(true);
            chip.setChipIconSize(iconSizePx);
            chip.setChipCornerRadius(999f * density);
            chip.setCheckable(true);
            chip.setClickable(true);
            chip.setEnsureMinTouchTargetSize(true);
            chip.setOnClickListener(v -> {
                if (!bindingChipBar) {
                    openSection(section);
                }
            });
            binding.chipGroupAiSections.addView(chip);
            sectionChips.put(section, chip);
        }
    }

    private void buildDashboardNavCards() {
        IncludeAiSecDashboardBinding dash = binding.secDashboard;
        dash.containerAiDashNavCards.removeAllViews();
        int cols = Math.max(1, getResources().getInteger(R.integer.oc_ai_dash_columns));
        dash.containerAiDashNavCards.setColumnCount(cols);

        float density = getResources().getDisplayMetrics().density;
        int gapPx = cols > 1 ? Math.round(8f * density) : 0;
        int halfGapPx = gapPx / 2;

        LayoutInflater inflater = LayoutInflater.from(this);
        int idx = 0;
        for (OpenChatAISettingsSection section : OpenChatAISettingsSection.values()) {
            if (section == OpenChatAISettingsSection.DASHBOARD) continue;
            ItemAiNavCardBinding item = ItemAiNavCardBinding.inflate(
                    inflater, dash.containerAiDashNavCards, false
            );
            item.imgAiNavIcon.setImageResource(section.iconRes);
            item.textAiNavTitle.setText(section.titleRes);
            if (section.descRes != 0) {
                item.textAiNavDesc.setText(section.descRes);
            }
            item.cardAiNavItem.setOnClickListener(v -> openSection(section));

            GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                    GridLayout.spec(GridLayout.UNDEFINED),
                    GridLayout.spec(GridLayout.UNDEFINED, 1f)
            );
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            if (cols > 1) {
                lp.width = 0;
                int col = idx % cols;
                lp.setMargins(
                        col == 0 ? 0 : halfGapPx,
                        0,
                        col == cols - 1 ? 0 : halfGapPx,
                        gapPx
                );
            } else {
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                lp.setMargins(0, 0, 0, 0);
            }
            item.getRoot().setLayoutParams(lp);
            dash.containerAiDashNavCards.addView(item.getRoot());
            idx++;
        }
    }

    private void wireDashboard() {
        binding.toolbarAiSettings.setNavigationOnClickListener(v -> handleBackNavigation());
        android.view.Menu menu = binding.toolbarAiSettings.getMenu();
        menu.clear();
        personalResetMenuItem = menu.add(
                android.view.Menu.NONE,
                View.generateViewId(),
                android.view.Menu.NONE,
                R.string.ai_btn_reset_defaults
        );
        personalResetMenuItem.setIcon(R.drawable.baseline_reset_alt_24);
        personalResetMenuItem.setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS);
        personalResetMenuItem.setVisible(currentSection == OpenChatAISettingsSection.PERSONAL_AI);
        binding.toolbarAiSettings.setOnMenuItemClickListener(item -> {
            if (personalResetMenuItem != null && item.getItemId() == personalResetMenuItem.getItemId()) {
                controlHelper.resetPersonalSettingsToDefaults();
                return true;
            }
            return false;
        });

        binding.secDashboard.switchAiDashMaster.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (bindingMasterSwitch) return;
            engine.setMasterAiEnabled(isChecked);
            renderDashboardSummary();
        });
        binding.secDashboard.btnAiDashSync.setOnClickListener(v -> controlHelper.triggerCloudSyncNow());
    }

    private void setupBackNavigation() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                handleBackNavigation();
            }
        });
    }

    private void handleBackNavigation() {
        if (currentSection != OpenChatAISettingsSection.DASHBOARD) {
            openSection(OpenChatAISettingsSection.DASHBOARD);
        } else {
            AppMotion.finishAnimated(this);
        }
    }

    @Override
    public void openSection(@NonNull OpenChatAISettingsSection section) {
        currentSection = section;
        for (Map.Entry<OpenChatAISettingsSection, View> entry : sectionViews.entrySet()) {
            int targetVis = entry.getKey() == section ? View.VISIBLE : View.GONE;
            if (entry.getValue().getVisibility() != targetVis) {
                entry.getValue().setVisibility(targetVis);
            }
        }
        binding.toolbarAiSettings.setTitle(section.titleRes);
        if (personalResetMenuItem != null) {
            personalResetMenuItem.setVisible(section == OpenChatAISettingsSection.PERSONAL_AI);
            if (resolvedTheme != null && personalResetMenuItem.getIcon() != null) {
                android.graphics.drawable.Drawable icon = personalResetMenuItem.getIcon().mutate();
                icon.setTint(resolvedTheme.getGlobal().getPrimaryText());
                personalResetMenuItem.setIcon(icon);
            }
        }

        Chip targetChip = sectionChips.get(section);
        if (targetChip != null) {
            bindingChipBar = true;
            binding.chipGroupAiSections.check(targetChip.getId());
            bindingChipBar = false;
            targetChip.post(() -> {
                if (!isDestroyed()) {
                    int scrollX = Math.max(0, targetChip.getLeft() - 24);
                    binding.scrollAiSectionTabs.smoothScrollTo(scrollX, 0);
                }
            });
        }
        binding.scrollAiSettings.scrollTo(0, 0);

        if (resolvedTheme != null) {
            OpenChatAIThemeApplier.styleSectionIfNeeded(
                    sectionViews.get(section), section, resolvedTheme, themedSections
            );
        }
        renderSectionIfDirty(section);
    }

    @VisibleForTesting
    @NonNull
    public OpenChatAISettingsSection getCurrentSection() {
        return currentSection;
    }

    @Override
    public void refreshAllSections() {
        dirtySections.addAll(EnumSet.allOf(OpenChatAISettingsSection.class));
        renderSectionIfDirty(currentSection);
    }

    private void renderSectionIfDirty(@NonNull OpenChatAISettingsSection section) {
        if (!dirtySections.remove(section)) {
            return;
        }
        switch (section) {
            case DASHBOARD:
                renderDashboardSummary();
                break;
            case PROVIDERS:
                controlHelper.renderProviders();
                break;
            case CUSTOM_ENDPOINT:
                controlHelper.renderCustomEndpoint();
                break;
            case MODEL_DISCOVERY:
                discoveryHelper.renderDiscoveryFromCache();
                break;
            case MODEL_SELECTION:
                discoveryHelper.renderModelSelection();
                break;
            case PERSONAL_AI:
                controlHelper.renderPersonalSettings();
                break;
            case MEMORY_CONTEXT:
                controlHelper.renderMemory();
                break;
            case CAPABILITIES:
                discoveryHelper.renderCapabilitiesMatrix();
                break;
            case PERMISSIONS:
                controlHelper.renderPermissions();
                break;
            case THEME_CONTROL:
                controlHelper.renderThemeState();
                break;
            case AUTOMATION:
                controlHelper.renderAutomation();
                break;
            case GLOBAL_AI:
                controlHelper.renderGlobalAi();
                break;
            case USAGE_DIAGNOSTICS:
                discoveryHelper.renderDiagnostics();
                break;
        }
    }

    private void renderDashboardSummary() {
        final boolean masterEnabled = engine.isMasterAiEnabled();
        executor.execute(() -> {
            String uid = getUserId();
            AIProviderType active = engine.getProviderManager().getActiveProviderType(uid);
            AIPersonalSettingsEntity ps = engine.getPersonalSettings(uid);
            AIExecutionMode mode = AIExecutionMode.fromKey(ps.executionMode);
            String model = engine.getProviderManager().resolveModelId(uid, active, null, mode, false, false);
            AIModelInfo modelInfo = (model != null && !model.trim().isEmpty())
                    ? engine.getModelManager().findModel(uid, active, model)
                    : null;
            boolean isFreeTier = resolveIsFreeTier(active, model, modelInfo);
            AICredentialManager.CredentialInspection cred =
                    engine.getCredentialManager().inspectCredential(uid, active);
            String syncSummary = engine.getCloudSyncManager().getCurrentSyncSummary(uid);

            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                IncludeAiSecDashboardBinding dash = binding.secDashboard;
                bindingMasterSwitch = true;
                dash.switchAiDashMaster.setChecked(masterEnabled);
                bindingMasterSwitch = false;

                String modelLabel = (model != null && !model.isEmpty()) ? model : "Auto";
                dash.textAiDashProviderName.setText(active.displayName);
                dash.textAiDashModelName.setText(modelLabel);
                dash.textAiDashActivePill.setText(isFreeTier ? R.string.ai_tier_free : R.string.ai_tier_paid);
                dash.textAiDashSyncStatus.setText(syncSummary);

                ResolvedTheme theme = getResolvedTheme();
                OpenChatAIThemeApplier.styleSectionIfNeeded(
                        dash.getRoot(), OpenChatAISettingsSection.DASHBOARD, theme, themedSections
                );
                dash.pillAiDashActive.setVisibility(View.VISIBLE);
                int accentColor = isFreeTier
                        ? OpenChatAIThemeApplier.resolveActiveGreen(this, theme)
                        : theme.getGlobal().getPrimary();
                float density = getResources().getDisplayMetrics().density;
                android.graphics.drawable.GradientDrawable cardBg = new android.graphics.drawable.GradientDrawable();
                cardBg.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
                cardBg.setCornerRadius(14f * density);
                cardBg.setColor(android.graphics.Color.TRANSPARENT);
                cardBg.setStroke(
                        Math.max(1, Math.round(1f * density)),
                        masterEnabled && cred.configured
                                ? androidx.core.graphics.ColorUtils.setAlphaComponent(accentColor, theme.isDark() ? 150 : 125)
                                : theme.getGlobal().getDivider()
                );
                dash.cardAiDashStatus.setBackground(cardBg);

                android.graphics.drawable.GradientDrawable masterBg = new android.graphics.drawable.GradientDrawable();
                masterBg.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
                masterBg.setCornerRadius(14f * density);
                masterBg.setColor(android.graphics.Color.TRANSPARENT);
                masterBg.setStroke(Math.max(1, Math.round(1f * density)), theme.getGlobal().getDivider());
                dash.cardAiDashMaster.setBackground(masterBg);

                if (isFreeTier) {
                    OpenChatAIThemeApplier.styleActivePillContainer(
                            dash.pillAiDashActive,
                            dash.dotAiDashActive,
                            dash.textAiDashActivePill,
                            theme
                    );
                } else {
                    int paidBg = androidx.core.graphics.ColorUtils.setAlphaComponent(
                            theme.getGlobal().getPrimary(), theme.isDark() ? 40 : 24);
                    int paidStroke = androidx.core.graphics.ColorUtils.setAlphaComponent(
                            theme.getGlobal().getPrimary(), theme.isDark() ? 140 : 115);
                    android.graphics.drawable.GradientDrawable pillBg = new android.graphics.drawable.GradientDrawable();
                    pillBg.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
                    pillBg.setCornerRadius(999f * density);
                    pillBg.setColor(paidBg);
                    pillBg.setStroke(Math.max(1, Math.round(1f * density)), paidStroke);
                    dash.pillAiDashActive.setBackground(pillBg);
                    dash.dotAiDashActive.setBackgroundTintList(
                            android.content.res.ColorStateList.valueOf(theme.getGlobal().getPrimary()));
                    dash.textAiDashActivePill.setTextColor(theme.getGlobal().getPrimary());
                }
            });
        });
    }

    private static boolean resolveIsFreeTier(
            @NonNull AIProviderType active,
            @Nullable String modelId,
            @Nullable AIModelInfo info
    ) {
        if (info != null && info.capabilities != null && info.capabilities.pricing != null) {
            if (info.capabilities.pricing.isVerifiedFree()) return true;
            if (info.capabilities.pricing.status == com.msi.openchat.core.ai.model.PricingInfo.PricingStatus.PAID) {
                return false;
            }
        }
        String lower = modelId != null ? modelId.toLowerCase(java.util.Locale.US) : "";
        if (lower.contains(":free")) return true;
        return active == AIProviderType.GEMINI
                || active == AIProviderType.GROQ
                || active == AIProviderType.COHERE;
    }

    @NonNull
    @Override
    public String getUserId() {
        try {
            String uid = ServiceLocator.INSTANCE.getSessionManager().getUserId();
            return (uid != null && !uid.trim().isEmpty()) ? uid.trim() : "guest";
        } catch (Throwable t) {
            return "guest";
        }
    }

    @NonNull
    @Override
    public OpenChatAIEngine getEngine() {
        return engine;
    }

    @NonNull
    @Override
    public ResolvedTheme getResolvedTheme() {
        if (resolvedTheme == null) {
            resolvedTheme = ServiceLocator.INSTANCE.getThemeRuntime().getResolvedTheme().getValue();
        }
        return resolvedTheme;
    }

    @NonNull
    @Override
    public ExecutorService getExecutor() {
        return executor;
    }
}
