package com.msi.openchat.core.ai.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.math.BigDecimal;

/**
 * Captures verified model pricing metadata. Models with missing, unparseable, or unknown
 * pricing are classified as {@link PricingStatus#UNKNOWN_PRICING} and NEVER treated as verified free.
 */
public final class PricingInfo {

    public enum PricingStatus {
        VERIFIED_FREE,
        PAID,
        UNKNOWN_PRICING
    }

    @NonNull public final PricingStatus status;
    @Nullable public final Double promptCostPerMillion;
    @Nullable public final Double completionCostPerMillion;
    @Nullable public final String rateLimitNote;
    @NonNull public final String verificationSource;

    public PricingInfo(
            @NonNull PricingStatus status,
            @Nullable Double promptCostPerMillion,
            @Nullable Double completionCostPerMillion,
            @Nullable String rateLimitNote,
            @NonNull String verificationSource
    ) {
        this.status = status;
        this.promptCostPerMillion = promptCostPerMillion;
        this.completionCostPerMillion = completionCostPerMillion;
        this.rateLimitNote = rateLimitNote;
        this.verificationSource = verificationSource;
    }

    public boolean isVerifiedFree() {
        return status == PricingStatus.VERIFIED_FREE;
    }

    @NonNull
    public static PricingInfo unknown(@NonNull String source, @Nullable String note) {
        return new PricingInfo(PricingStatus.UNKNOWN_PRICING, null, null, note, source);
    }

    @NonNull
    public static PricingInfo verifiedFree(@NonNull String source, @Nullable String note) {
        return new PricingInfo(PricingStatus.VERIFIED_FREE, 0.0, 0.0, note, source);
    }

    @NonNull
    public static PricingInfo paid(
            double promptPerMillion,
            double completionPerMillion,
            @NonNull String source,
            @Nullable String note
    ) {
        return new PricingInfo(
                PricingStatus.PAID,
                Math.max(0.0, promptPerMillion),
                Math.max(0.0, completionPerMillion),
                note,
                source
        );
    }

    /**
     * Evaluates raw per-token pricing fields strictly: both prompt and completion prices must be
     * explicitly present, numeric, non-negative, and equal to 0, without hidden request/image charges.
     */
    @NonNull
    public static PricingInfo fromOpenRouterPricing(
            @Nullable JSONObject pricingObj,
            @NonNull String modelId,
            @Nullable String description
    ) {
        if (pricingObj == null) {
            return unknown("openrouter_missing_pricing", "Pricing metadata omitted");
        }
        String promptRaw = pricingObj.optString("prompt", "").trim();
        String completionRaw = pricingObj.optString("completion", "").trim();
        if (promptRaw.isEmpty() || completionRaw.isEmpty()) {
            return unknown("openrouter_incomplete_pricing", "Prompt or completion price omitted");
        }
        try {
            BigDecimal prompt = new BigDecimal(promptRaw);
            BigDecimal completion = new BigDecimal(completionRaw);
            if (prompt.compareTo(BigDecimal.ZERO) < 0 || completion.compareTo(BigDecimal.ZERO) < 0) {
                return unknown("openrouter_negative_sentinel", "Provider uses dynamic/negative pricing");
            }
            BigDecimal image = parseOptionalZeroOrPositive(pricingObj.optString("image", "0"));
            BigDecimal request = parseOptionalZeroOrPositive(pricingObj.optString("request", "0"));
            boolean extraCharge = (image != null && image.compareTo(BigDecimal.ZERO) > 0)
                    || (request != null && request.compareTo(BigDecimal.ZERO) > 0);
            if (prompt.compareTo(BigDecimal.ZERO) == 0
                    && completion.compareTo(BigDecimal.ZERO) == 0
                    && !extraCharge) {
                String lowerId = modelId.toLowerCase(java.util.Locale.ROOT);
                String lowerDesc = description != null ? description.toLowerCase(java.util.Locale.ROOT) : "";
                boolean explicitFreeTier = lowerId.endsWith(":free")
                        || lowerId.contains(":free")
                        || lowerDesc.contains("free tier")
                        || lowerDesc.contains("rate-limited");
                String note = explicitFreeTier
                        ? "Free tier (subject to upstream rate/daily quota limits)"
                        : "Zero token price reported by provider (rate limits may apply)";
                return verifiedFree(
                        explicitFreeTier ? "openrouter_free_tier" : "openrouter_zero_pricing",
                        note
                );
            }
            return paid(
                    prompt.multiply(BigDecimal.valueOf(1_000_000L)).doubleValue(),
                    completion.multiply(BigDecimal.valueOf(1_000_000L)).doubleValue(),
                    "openrouter_pricing",
                    null
            );
        } catch (NumberFormatException e) {
            return unknown("openrouter_unparseable_pricing", "Unparseable pricing fields");
        }
    }

    @Nullable
    private static BigDecimal parseOptionalZeroOrPositive(@Nullable String raw) {
        if (raw == null || raw.trim().isEmpty()) return BigDecimal.ZERO;
        try {
            return new BigDecimal(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @NonNull
    public JSONObject toJson() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("status", status.name());
            if (promptCostPerMillion != null) obj.put("prompt_per_million", promptCostPerMillion);
            if (completionCostPerMillion != null) obj.put("completion_per_million", completionCostPerMillion);
            if (rateLimitNote != null) obj.put("rate_limit_note", rateLimitNote);
            obj.put("verification_source", verificationSource);
        } catch (Exception ignored) {}
        return obj;
    }

    @NonNull
    public static PricingInfo fromJson(@Nullable JSONObject obj) {
        if (obj == null) return unknown("cache", null);
        PricingStatus status;
        try {
            status = PricingStatus.valueOf(obj.optString("status", PricingStatus.UNKNOWN_PRICING.name()));
        } catch (Exception e) {
            status = PricingStatus.UNKNOWN_PRICING;
        }
        Double prompt = obj.has("prompt_per_million") ? obj.optDouble("prompt_per_million") : null;
        Double completion = obj.has("completion_per_million") ? obj.optDouble("completion_per_million") : null;
        String note = obj.has("rate_limit_note") ? obj.optString("rate_limit_note", null) : null;
        String source = obj.optString("verification_source", "cache");
        return new PricingInfo(status, prompt, completion, note, source);
    }
}
