package com.msi.openchat.core.web;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;

/**
 * Coordinates real-time AI web intelligence execution stages and source citation previews.
 * Every stage transition must be triggered by an actual async execution event — never fabricated.
 */
public final class AIWebIntegration {

    public enum AIActivityStage {
        IDLE("", false),
        THINKING("Thinking…", true),
        SEARCHING("Searching the web…", true),
        FETCHING("Fetching sources…", true),
        READING("Reading results…", true),
        ANALYZING("Analyzing sources…", true),
        PREPARING_RESPONSE("Preparing response…", true);

        @NonNull public final String defaultLabel;
        public final boolean isActive;

        AIActivityStage(@NonNull String defaultLabel, boolean isActive) {
            this.defaultLabel = defaultLabel;
            this.isActive = isActive;
        }
    }

    public interface ActivityListener {
        void onStageChanged(
                @NonNull AIActivityStage stage,
                @Nullable String detail,
                @NonNull List<WebSearchManager.SearchSourceItem> previewSources
        );
    }

    private AIWebIntegration() {}

    @NonNull
    public static String formatStageLabel(@NonNull AIActivityStage stage, @Nullable String detail) {
        if (detail != null && !detail.trim().isEmpty()) {
            return detail.trim();
        }
        return stage.defaultLabel;
    }

    @NonNull
    public static String buildCitationSummary(@NonNull List<WebSearchManager.SearchSourceItem> sources) {
        if (sources.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        int limit = Math.min(sources.size(), 6);
        for (int i = 0; i < limit; i++) {
            WebSearchManager.SearchSourceItem s = sources.get(i);
            if (i > 0) sb.append('\n');
            sb.append("- [").append(s.title).append("](").append(s.url).append(")");
        }
        return sb.toString();
    }
}
