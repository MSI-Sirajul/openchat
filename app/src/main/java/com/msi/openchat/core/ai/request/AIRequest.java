package com.msi.openchat.core.ai.request;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.msi.openchat.core.ai.provider.AIProviderType;
import com.msi.openchat.core.ai.tools.AIToolDefinition;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Normalized provider-agnostic inference request consumed by {@link com.msi.openchat.core.ai.provider.AIProvider}.
 */
public final class AIRequest {

    public static final class Message {
        @NonNull public final String role; // system, user, assistant, tool
        @NonNull public final String content;
        @Nullable public final String toolCallId;
        @Nullable public final String toolName;

        public Message(@NonNull String role, @NonNull String content) {
            this(role, content, null, null);
        }

        public Message(
                @NonNull String role,
                @NonNull String content,
                @Nullable String toolCallId,
                @Nullable String toolName
        ) {
            this.role = role;
            this.content = content;
            this.toolCallId = toolCallId;
            this.toolName = toolName;
        }
    }

    @NonNull public final String requestId;
    @NonNull public final String userId;
    @Nullable public final AIProviderType overrideProvider;
    @Nullable public final String overrideModelId;
    @NonNull public final AIExecutionMode executionMode;
    @Nullable public final String systemPrompt;
    @NonNull public final List<Message> messages;
    @NonNull public final List<AIToolDefinition> tools;
    public final boolean stream;
    public final boolean requireJsonOutput;
    public final int maxOutputTokens;
    public final float temperature;
    @NonNull public final String requestType;
    public final long timeoutMs;
    @Nullable public final String deduplicationKey;

    private AIRequest(Builder b) {
        this.requestId = b.requestId != null ? b.requestId : UUID.randomUUID().toString();
        this.userId = b.userId;
        this.overrideProvider = b.overrideProvider;
        this.overrideModelId = b.overrideModelId;
        this.executionMode = b.executionMode;
        this.systemPrompt = b.systemPrompt;
        this.messages = Collections.unmodifiableList(new ArrayList<>(b.messages));
        this.tools = Collections.unmodifiableList(new ArrayList<>(b.tools));
        this.stream = b.stream;
        this.requireJsonOutput = b.requireJsonOutput;
        this.maxOutputTokens = b.maxOutputTokens > 0 ? b.maxOutputTokens : b.executionMode.maxOutputTokens;
        this.temperature = b.temperature >= 0f ? b.temperature : b.executionMode.temperature;
        this.requestType = b.requestType;
        this.timeoutMs = b.timeoutMs > 0L ? b.timeoutMs : 60_000L;
        this.deduplicationKey = b.deduplicationKey;
    }

    public static final class Builder {
        @Nullable private String requestId;
        @NonNull private String userId = "guest";
        @Nullable private AIProviderType overrideProvider;
        @Nullable private String overrideModelId;
        @NonNull private AIExecutionMode executionMode = AIExecutionMode.BALANCED;
        @Nullable private String systemPrompt;
        private final List<Message> messages = new ArrayList<>();
        private final List<AIToolDefinition> tools = new ArrayList<>();
        private boolean stream = true;
        private boolean requireJsonOutput = false;
        private int maxOutputTokens = -1;
        private float temperature = -1f;
        @NonNull private String requestType = "CHAT";
        private long timeoutMs = 60_000L;
        @Nullable private String deduplicationKey;

        public Builder requestId(@Nullable String v) { this.requestId = v; return this; }
        public Builder userId(@NonNull String v) { this.userId = v; return this; }
        public Builder overrideProvider(@Nullable AIProviderType v) { this.overrideProvider = v; return this; }
        public Builder overrideModelId(@Nullable String v) { this.overrideModelId = v; return this; }
        public Builder executionMode(@NonNull AIExecutionMode v) { this.executionMode = v; return this; }
        public Builder systemPrompt(@Nullable String v) { this.systemPrompt = v; return this; }
        public Builder addMessage(@NonNull String role, @NonNull String content) {
            this.messages.add(new Message(role, content));
            return this;
        }
        public Builder messages(@NonNull List<Message> list) {
            this.messages.clear();
            this.messages.addAll(list);
            return this;
        }
        public Builder tools(@NonNull List<AIToolDefinition> list) {
            this.tools.clear();
            this.tools.addAll(list);
            return this;
        }
        public Builder stream(boolean v) { this.stream = v; return this; }
        public Builder requireJsonOutput(boolean v) { this.requireJsonOutput = v; return this; }
        public Builder maxOutputTokens(int v) { this.maxOutputTokens = v; return this; }
        public Builder temperature(float v) { this.temperature = v; return this; }
        public Builder requestType(@NonNull String v) { this.requestType = v; return this; }
        public Builder timeoutMs(long v) { this.timeoutMs = v; return this; }
        public Builder deduplicationKey(@Nullable String v) { this.deduplicationKey = v; return this; }

        @NonNull
        public AIRequest build() {
            return new AIRequest(this);
        }
    }
}
