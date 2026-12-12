package com.msi.openchat.core.ai.theme;

import android.content.Context;
import android.graphics.Color;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import com.msi.openchat.core.ai.security.AIAuditLogger;
import com.msi.openchat.core.ai.tools.OpenChatToolBridge;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.ThemeConfig;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

/**
 * Integrates OpenChat AI with {@link com.msi.openchat.core.theme.ThemeRuntime} to analyze contrast/readability,
 * generate validated theme proposals, preview changes safely, apply ONLY on explicit confirmation,
 * and restore previous themes via an internal snapshot stack.
 */
public final class AIThemeAssistant {

    public static final class ThemeAnalysis {
        public final double textContrastRatio;
        public final double outgoingBubbleContrast;
        public final double incomingBubbleContrast;
        public final boolean contrastPass;
        @NonNull public final List<String> suggestions;
        @NonNull public final String summary;

        public ThemeAnalysis(
                double textContrastRatio,
                double outgoingBubbleContrast,
                double incomingBubbleContrast,
                boolean contrastPass,
                @NonNull List<String> suggestions,
                @NonNull String summary
        ) {
            this.textContrastRatio = textContrastRatio;
            this.outgoingBubbleContrast = outgoingBubbleContrast;
            this.incomingBubbleContrast = incomingBubbleContrast;
            this.contrastPass = contrastPass;
            this.suggestions = suggestions;
            this.summary = summary;
        }
    }

    public static final class ThemeValidationResult {
        public final boolean valid;
        public final double minContrast;
        @NonNull public final String message;
        @NonNull public final ThemeConfig normalizedConfig;
        @NonNull public final ResolvedTheme preview;

        public ThemeValidationResult(
                boolean valid,
                double minContrast,
                @NonNull String message,
                @NonNull ThemeConfig normalizedConfig,
                @NonNull ResolvedTheme preview
        ) {
            this.valid = valid;
            this.minContrast = minContrast;
            this.message = message;
            this.normalizedConfig = normalizedConfig;
            this.preview = preview;
        }
    }

    private final Context appContext;
    private final AIAuditLogger auditLogger;
    private final Deque<ThemeConfig> historyStack = new ArrayDeque<>();
    private ThemeConfig lastGeneratedDraft;

    public AIThemeAssistant(@NonNull Context context, @NonNull AIAuditLogger auditLogger) {
        this.appContext = context.getApplicationContext();
        this.auditLogger = auditLogger;
    }

    @NonNull
    public ResolvedTheme getCurrentResolvedTheme() {
        return OpenChatToolBridge.getActiveResolvedTheme();
    }

    @NonNull
    public ThemeConfig getCurrentThemeConfig() {
        return OpenChatToolBridge.getActiveThemeConfig();
    }

    @Nullable
    public ThemeConfig getLastGeneratedDraft() {
        return lastGeneratedDraft;
    }

    public boolean canRestorePrevious() {
        return !historyStack.isEmpty();
    }

    @NonNull
    public ThemeAnalysis analyzeCurrentTheme() {
        return analyzeResolvedTheme(OpenChatToolBridge.getActiveResolvedTheme());
    }

    @NonNull
    public ThemeAnalysis analyzeResolvedTheme(@NonNull ResolvedTheme resolved) {
        double textContrast = ColorUtils.calculateContrast(resolved.getGlobal().getPrimaryText(), resolved.getGlobal().getBackground());
        double outContrast = ColorUtils.calculateContrast(resolved.getBubbles().getOutgoingText(), resolved.getBubbles().getOutgoingBg());
        double inContrast = ColorUtils.calculateContrast(resolved.getBubbles().getIncomingText(), resolved.getBubbles().getIncomingBg());

        List<String> suggestions = new ArrayList<>();
        if (textContrast < 4.5) {
            suggestions.add(String.format(Locale.US, "Primary text contrast is %.1f:1 (below 4.5:1 WCAG AA).", textContrast));
        }
        if (outContrast < 4.5) {
            suggestions.add(String.format(Locale.US, "Outgoing bubble contrast is %.1f:1; consider higher-contrast text or bubble tint.", outContrast));
        }
        if (inContrast < 4.5) {
            suggestions.add(String.format(Locale.US, "Incoming bubble contrast is %.1f:1; adjust surface or text tone.", inContrast));
        }
        if (suggestions.isEmpty()) {
            suggestions.add("All core surfaces and chat bubbles pass WCAG AA readability thresholds.");
        }
        boolean pass = textContrast >= 4.5 && outContrast >= 4.5 && inContrast >= 4.5;
        String summary = String.format(
                Locale.US,
                "Mode: %s | AMOLED: %s | Text: %.1f:1 | Outgoing: %.1f:1 | Incoming: %.1f:1",
                resolved.getMode().name(),
                resolved.isAmoled(),
                textContrast,
                outContrast,
                inContrast
        );
        return new ThemeAnalysis(textContrast, outContrast, inContrast, pass, suggestions, summary);
    }

    @NonNull
    public ThemeConfig generateThemeFromPrompt(@NonNull String promptText) {
        String lower = promptText.toLowerCase(Locale.US);
        ThemeConfig base = OpenChatToolBridge.getActiveThemeConfig();

        String mode = null;
        Boolean amoled = null;
        String primary = null;
        String accent = null;
        String bg = null;
        String surface = null;
        String inBubble = null;
        String outBubble = null;
        Float radius = null;
        String bubbleStyle = null;
        Boolean glass = true;

        if (lower.contains("light") || lower.contains("day") || lower.contains("minimal")) {
            mode = "light";
            amoled = false;
            bg = "#F7F9FC";
            surface = "#FFFFFF";
        } else if (lower.contains("amoled") || lower.contains("pure black") || lower.contains("oled")) {
            mode = "dark";
            amoled = true;
            bg = "#000000";
            surface = "#0D1117";
        } else if (lower.contains("dark") || lower.contains("night") || lower.contains("midnight")) {
            mode = "dark";
            amoled = false;
            bg = "#0E141B";
            surface = "#161F2A";
        }

        if (lower.contains("ocean") || lower.contains("blue") || lower.contains("teal") || lower.contains("cyan")) {
            primary = "#0EA5E9";
            accent = "#14B8A6";
            outBubble = "#0284C7";
            inBubble = "light".equals(mode) ? "#E0F2FE" : "#162A3A";
        } else if (lower.contains("emerald") || lower.contains("green") || lower.contains("forest")) {
            primary = "#10B981";
            accent = "#34D399";
            outBubble = "#059669";
            inBubble = "light".equals(mode) ? "#DCFCE7" : "#132A21";
        } else if (lower.contains("sunset") || lower.contains("amber") || lower.contains("warm") || lower.contains("orange")) {
            primary = "#F97316";
            accent = "#F59E0B";
            outBubble = "#EA580C";
            inBubble = "light".equals(mode) ? "#FFEDD5" : "#2B1B12";
        } else if (lower.contains("rose") || lower.contains("pink") || lower.contains("berry")) {
            primary = "#EC4899";
            accent = "#F43F5E";
            outBubble = "#DB2777";
            inBubble = "light".equals(mode) ? "#FCE7F3" : "#2D1623";
        } else if (lower.contains("lavender") || lower.contains("purple") || lower.contains("violet")) {
            primary = "#8B5CF6";
            accent = "#A855F7";
            outBubble = "#7C3AED";
            inBubble = "light".equals(mode) ? "#EDE9FE" : "#1E1933";
        } else if (primary == null) {
            primary = "#3B82F6";
            accent = "#6366F1";
            outBubble = "#2563EB";
        }

        if (lower.contains("pill") || lower.contains("round")) {
            radius = 24f;
            bubbleStyle = "pill";
        } else if (lower.contains("sharp") || lower.contains("crisp")) {
            radius = 8f;
            bubbleStyle = "sharp";
        } else if (lower.contains("soft")) {
            radius = 18f;
            bubbleStyle = "rounded_tail";
        }

        ThemeConfig draft = OpenChatToolBridge.buildPresetOrCustomTheme(
                base, mode, amoled, primary, accent, bg, surface, inBubble, outBubble, radius, bubbleStyle, glass
        );
        this.lastGeneratedDraft = draft;
        return draft;
    }

    @NonNull
    public ThemeValidationResult validateAndPreview(@NonNull ThemeConfig candidate) {
        ThemeConfig normalized = candidate.normalized();
        ResolvedTheme preview = OpenChatToolBridge.previewThemeConfig(appContext, normalized);
        ThemeAnalysis analysis = analyzeResolvedTheme(preview);
        double minContrast = Math.min(
                analysis.textContrastRatio,
                Math.min(analysis.outgoingBubbleContrast, analysis.incomingBubbleContrast)
        );
        boolean valid = minContrast >= 3.0;
        String msg = valid
                ? "Theme validated (" + analysis.summary + ")."
                : "Theme contrast warning: " + String.join(" ", analysis.suggestions);
        return new ThemeValidationResult(valid, minContrast, msg, normalized, preview);
    }

    @NonNull
    public ResolvedTheme applyValidatedTheme(
            @NonNull String userId,
            @NonNull ThemeConfig validatedConfig,
            boolean explicitUserConfirmation
    ) {
        if (!explicitUserConfirmation) {
            throw new IllegalStateException("Applying an AI theme requires explicit user confirmation.");
        }
        ThemeConfig previous = OpenChatToolBridge.getActiveThemeConfig();
        historyStack.push(previous);
        while (historyStack.size() > 10) {
            historyStack.removeLast();
        }
        ResolvedTheme applied = OpenChatToolBridge.applyThemeConfig(validatedConfig.normalized());
        auditLogger.log(
                userId,
                "AI_THEME_APPLIED",
                "apply_theme",
                "manage_theme",
                AIAuditLogger.OUTCOME_CONFIRMED,
                "Applied AI theme (mode=" + applied.getMode().name() + ")",
                null
        );
        return applied;
    }

    @Nullable
    public ResolvedTheme restorePreviousTheme(@NonNull String userId) {
        if (historyStack.isEmpty()) {
            return null;
        }
        ThemeConfig prev = historyStack.pop();
        ResolvedTheme restored = OpenChatToolBridge.applyThemeConfig(prev);
        auditLogger.log(
                userId,
                "AI_THEME_RESTORED",
                "restore_previous_theme",
                "manage_theme",
                AIAuditLogger.OUTCOME_ALLOWED,
                "Restored previous OpenChat theme snapshot.",
                null
        );
        return restored;
    }

    @NonNull
    public static String colorToHex(int colorInt) {
        return String.format(Locale.US, "#%06X", (0xFFFFFF & colorInt));
    }
}
