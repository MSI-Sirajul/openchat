package com.msi.openchat.core.ai.tools;

import androidx.annotation.NonNull;

import com.msi.openchat.core.ai.security.AIPermissionCategory;

import org.json.JSONObject;

/**
 * Declares an OpenChat app tool with strict JSON Schema parameters and required permission gate.
 */
public final class AIToolDefinition {

    @NonNull public final String name;
    @NonNull public final String description;
    @NonNull public final AIPermissionCategory permissionCategory;
    public final boolean requiresUserConfirmation;
    @NonNull public final JSONObject parametersSchema;

    public AIToolDefinition(
            @NonNull String name,
            @NonNull String description,
            @NonNull AIPermissionCategory permissionCategory,
            boolean requiresUserConfirmation,
            @NonNull JSONObject parametersSchema
    ) {
        this.name = name;
        this.description = description;
        this.permissionCategory = permissionCategory;
        this.requiresUserConfirmation = requiresUserConfirmation;
        this.parametersSchema = parametersSchema;
    }

    @NonNull
    public JSONObject toOpenAiToolJson() {
        JSONObject wrapper = new JSONObject();
        JSONObject fn = new JSONObject();
        try {
            fn.put("name", name);
            fn.put("description", description);
            fn.put("parameters", parametersSchema);
            wrapper.put("type", "function");
            wrapper.put("function", fn);
        } catch (Exception ignored) {}
        return wrapper;
    }

    @NonNull
    public JSONObject toGeminiFunctionDeclarationJson() {
        JSONObject fn = new JSONObject();
        try {
            fn.put("name", name);
            fn.put("description", description);
            fn.put("parameters", parametersSchema);
        } catch (Exception ignored) {}
        return fn;
    }
}
