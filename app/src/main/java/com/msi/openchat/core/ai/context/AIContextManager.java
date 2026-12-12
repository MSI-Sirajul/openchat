package com.msi.openchat.core.ai.context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.msi.openchat.core.ai.model.ModelCapabilities;
import com.msi.openchat.core.ai.request.AIExecutionMode;
import com.msi.openchat.core.ai.request.AIRequest;
import com.msi.openchat.core.ai.storage.AIMemoryEntity;
import com.msi.openchat.core.ai.storage.AIPersonalSettingsEntity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Selects, scopes, and truncates conversation history and enabled memories to match
 * the active {@link AIExecutionMode} and target model context window without scanning unrelated chats.
 */
public final class AIContextManager {

    public static final class PreparedContext {
        @NonNull public final String systemPrompt;
        @NonNull public final List<AIRequest.Message> scopedMessages;
        public final int estimatedPromptTokens;
        public final int truncatedMessageCount;

        public PreparedContext(
                @NonNull String systemPrompt,
                @NonNull List<AIRequest.Message> scopedMessages,
                int estimatedPromptTokens,
                int truncatedMessageCount
        ) {
            this.systemPrompt = systemPrompt;
            this.scopedMessages = scopedMessages;
            this.estimatedPromptTokens = estimatedPromptTokens;
            this.truncatedMessageCount = truncatedMessageCount;
        }
    }

    private final AIMemoryManager memoryManager;

    public AIContextManager(@NonNull AIMemoryManager memoryManager) {
        this.memoryManager = memoryManager;
    }

    public static int estimateTokens(@Nullable String text) {
        if (text == null || text.isEmpty()) return 0;
        return Math.max(1, (text.length() + 3) / 4);
    }

    @NonNull
    public PreparedContext buildContext(
            @NonNull String userId,
            @NonNull AIPersonalSettingsEntity settings,
            @NonNull AIExecutionMode mode,
            @Nullable ModelCapabilities capabilities,
            @NonNull List<AIRequest.Message> conversationHistory,
            @Nullable String activeConversationId,
            @Nullable String taskAddon
    ) {
        int memoryLimit = mode.maxMemoryItems;
        List<AIMemoryEntity> memories = memoryLimit > 0
                ? memoryManager.getEnabledMemoriesForPrompt(userId, activeConversationId, memoryLimit)
                : Collections.emptyList();

        String systemPrompt = AIPromptManager.buildSystemPrompt(settings, mode, memories, taskAddon);

        int contextWindow = capabilities != null ? capabilities.contextLength : 16384;
        int reservedOutput = Math.min(mode.maxOutputTokens, capabilities != null ? capabilities.maxOutputTokens : mode.maxOutputTokens);
        int inputBudgetTokens = Math.max(1024, contextWindow - reservedOutput - 256);

        int maxMsgs = Math.max(2, mode.maxHistoryMessages);
        List<AIRequest.Message> nonBlank = new ArrayList<>();
        for (AIRequest.Message m : conversationHistory) {
            if (m != null && !m.content.trim().isEmpty()) {
                nonBlank.add(m);
            }
        }

        int runningTokens = estimateTokens(systemPrompt);
        List<AIRequest.Message> reversedKept = new ArrayList<>();
        int count = 0;

        for (int i = nonBlank.size() - 1; i >= 0; i--) {
            AIRequest.Message msg = nonBlank.get(i);
            int msgTokens = estimateTokens(msg.content) + 6;
            if (count >= maxMsgs) break;
            if (count > 0 && runningTokens + msgTokens > inputBudgetTokens) break;
            reversedKept.add(msg);
            runningTokens += msgTokens;
            count++;
        }

        Collections.reverse(reversedKept);
        int truncatedCount = Math.max(0, nonBlank.size() - reversedKept.size());
        if (truncatedCount > 0) {
            String summaryBanner = buildCompactTruncationNotice(nonBlank.subList(0, truncatedCount));
            int bannerTokens = estimateTokens(summaryBanner);
            if (runningTokens + bannerTokens <= inputBudgetTokens) {
                systemPrompt = systemPrompt + "\n\n" + summaryBanner;
                runningTokens += bannerTokens;
            }
        }

        return new PreparedContext(systemPrompt, reversedKept, runningTokens, truncatedCount);
    }

    @NonNull
    private static String buildCompactTruncationNotice(@NonNull List<AIRequest.Message> dropped) {
        StringBuilder sb = new StringBuilder();
        sb.append("Earlier context summary (").append(dropped.size()).append(" older turns omitted): ");
        int limit = Math.min(3, dropped.size());
        for (int i = dropped.size() - limit; i < dropped.size(); i++) {
            String snippet = dropped.get(i).content.replace('\n', ' ').trim();
            if (snippet.length() > 90) {
                snippet = snippet.substring(0, 90) + "...";
            }
            sb.append("[").append(dropped.get(i).role).append(": ").append(snippet).append("] ");
        }
        return sb.toString().trim();
    }
}
