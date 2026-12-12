package com.msi.openchat.core.ai.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

/**
 * Structured capability descriptor for an AI model. Used to gate streaming, tool calling,
 * vision, audio, structured output, context window budgeting, and fallback decisions.
 */
public final class ModelCapabilities {

    public final boolean textInput;
    public final boolean textOutput;
    public final boolean imageUnderstanding;
    public final boolean audioCapabilities;
    public final int contextLength;
    public final int maxOutputTokens;
    public final boolean streamingSupported;
    public final boolean functionCallingSupported;
    public final boolean structuredOutputSupported;
    @NonNull public final PricingInfo pricing;
    @NonNull public final ModelAvailabilityStatus availabilityStatus;

    private ModelCapabilities(Builder b) {
        this.textInput = b.textInput;
        this.textOutput = b.textOutput;
        this.imageUnderstanding = b.imageUnderstanding;
        this.audioCapabilities = b.audioCapabilities;
        this.contextLength = Math.max(1024, b.contextLength);
        this.maxOutputTokens = Math.max(256, b.maxOutputTokens);
        this.streamingSupported = b.streamingSupported;
        this.functionCallingSupported = b.functionCallingSupported;
        this.structuredOutputSupported = b.structuredOutputSupported;
        this.pricing = b.pricing != null ? b.pricing : PricingInfo.unknown("default", null);
        this.availabilityStatus = b.availabilityStatus != null
                ? b.availabilityStatus
                : ModelAvailabilityStatus.AVAILABLE;
    }

    @NonNull
    public JSONObject toJson() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("text_input", textInput);
            obj.put("text_output", textOutput);
            obj.put("image_understanding", imageUnderstanding);
            obj.put("audio_capabilities", audioCapabilities);
            obj.put("context_length", contextLength);
            obj.put("max_output_tokens", maxOutputTokens);
            obj.put("streaming_supported", streamingSupported);
            obj.put("function_calling_supported", functionCallingSupported);
            obj.put("structured_output_supported", structuredOutputSupported);
            obj.put("pricing", pricing.toJson());
            obj.put("availability_status", availabilityStatus.name());
        } catch (Exception ignored) {}
        return obj;
    }

    @NonNull
    public static ModelCapabilities fromJson(@Nullable JSONObject obj) {
        if (obj == null) return new Builder().build();
        ModelAvailabilityStatus status;
        try {
            status = ModelAvailabilityStatus.valueOf(
                    obj.optString("availability_status", ModelAvailabilityStatus.AVAILABLE.name())
            );
        } catch (Exception e) {
            status = ModelAvailabilityStatus.AVAILABLE;
        }
        return new Builder()
                .textInput(obj.optBoolean("text_input", true))
                .textOutput(obj.optBoolean("text_output", true))
                .imageUnderstanding(obj.optBoolean("image_understanding", false))
                .audioCapabilities(obj.optBoolean("audio_capabilities", false))
                .contextLength(obj.optInt("context_length", 32768))
                .maxOutputTokens(obj.optInt("max_output_tokens", 2048))
                .streamingSupported(obj.optBoolean("streaming_supported", true))
                .functionCallingSupported(obj.optBoolean("function_calling_supported", false))
                .structuredOutputSupported(obj.optBoolean("structured_output_supported", false))
                .pricing(PricingInfo.fromJson(obj.optJSONObject("pricing")))
                .availabilityStatus(status)
                .build();
    }

    public static final class Builder {
        private boolean textInput = true;
        private boolean textOutput = true;
        private boolean imageUnderstanding = false;
        private boolean audioCapabilities = false;
        private int contextLength = 32768;
        private int maxOutputTokens = 2048;
        private boolean streamingSupported = true;
        private boolean functionCallingSupported = false;
        private boolean structuredOutputSupported = false;
        @Nullable private PricingInfo pricing;
        @Nullable private ModelAvailabilityStatus availabilityStatus;

        public Builder textInput(boolean v) { this.textInput = v; return this; }
        public Builder textOutput(boolean v) { this.textOutput = v; return this; }
        public Builder imageUnderstanding(boolean v) { this.imageUnderstanding = v; return this; }
        public Builder audioCapabilities(boolean v) { this.audioCapabilities = v; return this; }
        public Builder contextLength(int v) { this.contextLength = v; return this; }
        public Builder maxOutputTokens(int v) { this.maxOutputTokens = v; return this; }
        public Builder streamingSupported(boolean v) { this.streamingSupported = v; return this; }
        public Builder functionCallingSupported(boolean v) { this.functionCallingSupported = v; return this; }
        public Builder structuredOutputSupported(boolean v) { this.structuredOutputSupported = v; return this; }
        public Builder pricing(@Nullable PricingInfo v) { this.pricing = v; return this; }
        public Builder availabilityStatus(@Nullable ModelAvailabilityStatus v) { this.availabilityStatus = v; return this; }

        @NonNull
        public ModelCapabilities build() {
            return new ModelCapabilities(this);
        }
    }
}
