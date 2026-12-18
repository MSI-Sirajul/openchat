package com.msi.openchat.core.ai.automation;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.msi.openchat.core.ai.security.AIAuditLogger;
import com.msi.openchat.core.ai.security.AIPermissionCategory;
import com.msi.openchat.core.ai.security.AIPermissionManager;
import com.msi.openchat.core.ai.storage.AIAutomationRuleEntity;
import com.msi.openchat.core.ai.storage.AILogDao;
import com.msi.openchat.core.ai.storage.AIPersonalSettingsEntity;
import com.msi.openchat.core.ai.storage.AISettingsDao;
import com.msi.openchat.core.ai.tools.AIToolCall;
import com.msi.openchat.core.ai.tools.AIToolExecutor;
import com.msi.openchat.core.ai.tools.AIToolResult;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Bounded, permission-aware workflow automation engine supporting trigger-action rules,
 * step caps, loop detection, explicit confirmation gates, cancellation, and failure recovery.
 */
public final class AIAutomationEngine {

    public static final int ABSOLUTE_MAX_STEPS = 6;

    public static final class AutomationRunResult {
        public final boolean success;
        public final boolean awaitingConfirmation;
        @NonNull public final String status;
        @NonNull public final String summary;
        @NonNull public final List<AIToolResult> stepResults;

        public AutomationRunResult(
                boolean success,
                boolean awaitingConfirmation,
                @NonNull String status,
                @NonNull String summary,
                @NonNull List<AIToolResult> stepResults
        ) {
            this.success = success;
            this.awaitingConfirmation = awaitingConfirmation;
            this.status = status;
            this.summary = summary;
            this.stepResults = stepResults;
        }
    }

    private final AILogDao logDao;
    private final AISettingsDao settingsDao;
    private final AIPermissionManager permissionManager;
    private final AIToolExecutor toolExecutor;
    private final AIAuditLogger auditLogger;
    private final ConcurrentHashMap<String, AtomicBoolean> activeCancellationFlags = new ConcurrentHashMap<>();

    public AIAutomationEngine(
            @NonNull AILogDao logDao,
            @NonNull AISettingsDao settingsDao,
            @NonNull AIPermissionManager permissionManager,
            @NonNull AIToolExecutor toolExecutor,
            @NonNull AIAuditLogger auditLogger
    ) {
        this.logDao = logDao;
        this.settingsDao = settingsDao;
        this.permissionManager = permissionManager;
        this.toolExecutor = toolExecutor;
        this.auditLogger = auditLogger;
    }

    @NonNull
    public List<AIAutomationRuleEntity> getRules(@NonNull String userId) {
        return logDao.getAutomationRulesForUser(userId);
    }

    @NonNull
    public AIAutomationRuleEntity createOrUpdateRule(
            @NonNull String userId,
            @Nullable String existingId,
            @NonNull String name,
            @NonNull String description,
            @NonNull String triggerType,
            @NonNull JSONObject condition,
            @NonNull JSONArray actionSteps,
            boolean enabled,
            boolean requireConfirmation,
            int maxSteps
    ) {
        AIAutomationRuleEntity rule = existingId != null ? logDao.getAutomationRule(userId, existingId) : null;
        if (rule == null) {
            rule = new AIAutomationRuleEntity();
            rule.id = (existingId != null && !existingId.trim().isEmpty())
                    ? existingId.trim()
                    : UUID.randomUUID().toString();
            rule.userId = userId;
            rule.createdAtMs = System.currentTimeMillis();
        }
        rule.name = name.trim().isEmpty() ? "Custom Automation" : name.trim();
        rule.description = description.trim();
        rule.triggerType = triggerType.trim().isEmpty() ? "MANUAL" : triggerType.trim().toUpperCase(java.util.Locale.ROOT);
        rule.conditionJson = condition.toString();
        rule.actionStepsJson = actionSteps.toString();
        rule.enabled = enabled;
        rule.requireConfirmation = requireConfirmation;
        rule.maxSteps = Math.max(1, Math.min(ABSOLUTE_MAX_STEPS, maxSteps));
        logDao.upsertAutomationRule(rule);
        auditLogger.log(userId, "AUTOMATION_SAVED", "Saved rule: " + rule.name, true);
        return rule;
    }

    public void setRuleEnabled(@NonNull String userId, @NonNull String ruleId, boolean enabled) {
        AIAutomationRuleEntity rule = logDao.getAutomationRule(userId, ruleId);
        if (rule != null) {
            rule.enabled = enabled;
            logDao.upsertAutomationRule(rule);
        }
    }

    public void deleteRule(@NonNull String userId, @NonNull String ruleId) {
        cancelRule(ruleId);
        logDao.deleteAutomationRule(userId, ruleId);
        auditLogger.log(userId, "AUTOMATION_DELETED", "Deleted rule " + ruleId, true);
    }

    public void clearAllRules(@NonNull String userId) {
        logDao.clearAutomationRulesForUser(userId);
        auditLogger.log(userId, "AUTOMATIONS_CLEARED", "Cleared all automation rules", true);
    }

    public void cancelRule(@NonNull String ruleId) {
        AtomicBoolean flag = activeCancellationFlags.get(ruleId);
        if (flag != null) {
            flag.set(true);
        }
    }

    public void seedDefaultTemplatesIfEmpty(@NonNull String userId) {
        if (!getRules(userId).isEmpty()) return;
        try {
            JSONArray steps = new JSONArray().put(new JSONObject()
                    .put("tool", "get_current_theme")
                    .put("arguments", new JSONObject()));
            createOrUpdateRule(
                    userId,
                    null,
                    "Theme Contrast Health Check",
                    "Analyzes your active OpenChat theme contrast and readability on demand.",
                    "MANUAL",
                    new JSONObject(),
                    steps,
                    true,
                    false,
                    2
            );
        } catch (Exception ignored) {}
    }

    @NonNull
    public AutomationRunResult runRule(
            @NonNull String userId,
            @NonNull String ruleId,
            boolean userConfirmed
    ) {
        AIPersonalSettingsEntity settings = settingsDao.getPersonalSettings(userId);
        if (settings != null && !settings.automationEnabled) {
            return new AutomationRunResult(false, false, "DISABLED",
                    "AI Automation is disabled in Personal AI Settings.", new ArrayList<>());
        }
        if (!permissionManager.isGranted(userId, AIPermissionCategory.RUN_AUTOMATIONS)) {
            return new AutomationRunResult(false, false, "PERMISSION_DENIED",
                    "Permission 'Run AI Automations' is disabled in AI Permissions.", new ArrayList<>());
        }

        AIAutomationRuleEntity rule = logDao.getAutomationRule(userId, ruleId);
        if (rule == null) {
            return new AutomationRunResult(false, false, "NOT_FOUND", "Automation rule not found.", new ArrayList<>());
        }
        if (!rule.enabled) {
            return new AutomationRunResult(false, false, "RULE_DISABLED", "Rule '" + rule.name + "' is turned off.", new ArrayList<>());
        }
        if ((rule.requireConfirmation || permissionManager.requiresConfirmation(userId, AIPermissionCategory.RUN_AUTOMATIONS))
                && !userConfirmed) {
            return new AutomationRunResult(false, true, "CONFIRMATION_REQUIRED",
                    "Confirm running automation rule '" + rule.name + "'?", new ArrayList<>());
        }

        AtomicBoolean cancelFlag = new AtomicBoolean(false);
        activeCancellationFlags.put(ruleId, cancelFlag);
        List<AIToolResult> stepResults = new ArrayList<>();
        Set<String> seenSignatures = new HashSet<>();

        try {
            JSONArray steps = new JSONArray(rule.actionStepsJson);
            int limit = Math.min(ABSOLUTE_MAX_STEPS, Math.max(1, rule.maxSteps));
            int executed = 0;

            for (int i = 0; i < steps.length(); i++) {
                if (cancelFlag.get()) {
                    return finishRule(userId, rule, false, false, "CANCELLED",
                            "Automation cancelled after " + executed + " step(s).", stepResults);
                }
                if (executed >= limit) {
                    return finishRule(userId, rule, false, false, "MAX_STEPS_REACHED",
                            "Stopped at max step safety limit (" + limit + ").", stepResults);
                }
                JSONObject step = steps.optJSONObject(i);
                if (step == null) continue;
                String tool = step.optString("tool", "").trim();
                JSONObject args = step.optJSONObject("arguments");
                if (args == null) args = new JSONObject();

                String sig = tool + "::" + args.toString();
                if (!seenSignatures.add(sig)) {
                    return finishRule(userId, rule, false, false, "LOOP_DETECTED",
                            "Stopped to prevent infinite loop on repeated step '" + tool + "'.", stepResults);
                }

                AIToolCall call = new AIToolCall(UUID.randomUUID().toString(), tool, args);
                AIToolResult res = toolExecutor.execute(userId, call, userConfirmed);
                stepResults.add(res);
                executed++;

                if (res.status == AIToolResult.Status.CONFIRMATION_REQUIRED) {
                    return finishRule(userId, rule, false, true, "AWAITING_STEP_CONFIRMATION",
                            res.confirmationPrompt != null ? res.confirmationPrompt : res.message, stepResults);
                }
                if (res.status != AIToolResult.Status.SUCCESS) {
                    return finishRule(userId, rule, false, false, "STEP_FAILED",
                            "Step '" + tool + "' failed: " + res.message, stepResults);
                }
            }

            return finishRule(userId, rule, true, false, "COMPLETED",
                    "Completed " + executed + " step(s) for '" + rule.name + "'.", stepResults);
        } catch (Exception e) {
            return finishRule(userId, rule, false, false, "ERROR",
                    "Automation error: " + (e.getMessage() != null ? e.getMessage() : "invalid rule"), stepResults);
        } finally {
            activeCancellationFlags.remove(ruleId);
        }
    }

    @NonNull
    private AutomationRunResult finishRule(
            @NonNull String userId,
            @NonNull AIAutomationRuleEntity rule,
            boolean success,
            boolean awaitingConfirm,
            @NonNull String status,
            @NonNull String summary,
            @NonNull List<AIToolResult> results
    ) {
        rule.lastRunAtMs = System.currentTimeMillis();
        rule.lastStatus = status;
        logDao.upsertAutomationRule(rule);
        auditLogger.log(
                userId,
                "AUTOMATION_RUN",
                rule.name,
                AIPermissionCategory.RUN_AUTOMATIONS.storageKey,
                success ? AIAuditLogger.OUTCOME_ALLOWED : AIAuditLogger.OUTCOME_FAILED,
                status + ": " + summary,
                null
        );
        return new AutomationRunResult(success, awaitingConfirm, status, summary, results);
    }
}
