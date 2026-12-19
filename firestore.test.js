const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validCreatePayload(userId, overrides = {}) {
  const now = new Date(Date.now() - 1000);
  return {
    userId,
    masterAiEnabled: true,
    activeProvider: "openrouter",
    executionMode: "BALANCED",
    personality: "HELPFUL",
    responseLength: "BALANCED",
    responseLanguage: "Auto",
    globalAiEnabled: true,
    externalSearchEnabled: true,
    webReaderEnabled: true,
    externalCommandEnabled: true,
    autoCloudSyncEnabled: true,
    prefs: {
      memoryEnabled: true,
      userProfileMemoryEnabled: true,
      conversationMemoryEnabled: true,
      taskMemoryEnabled: true,
      smartSuggestionsEnabled: true,
      messageAssistanceEnabled: true,
      friendSearchEnabled: true,
      themeAssistanceEnabled: true,
      automationEnabled: true,
      streamingEnabled: true,
      allowFallback: true,
      syncPreferencesWithAccount: true,
    },
    updatedAtMs: Date.now() - 1000,
    createdAt: now,
    updatedAt: now,
    providers: {
      gemini: {
        providerType: "gemini",
        displayName: "Google Gemini",
        endpointUrl: "https://generativelanguage.googleapis.com",
        selectedModelId: "gemini-2.5-flash",
        autoSelectFree: false,
        enabled: true,
        updatedAtMs: Date.now() - 1000,
      },
      openrouter: {
        providerType: "openrouter",
        displayName: "OpenRouter",
        endpointUrl: "https://openrouter.ai/api",
        autoSelectFree: true,
        enabled: true,
        apiKey: "sk-or-v1-test-key-alice",
        updatedAtMs: Date.now() - 1000,
      },
      openai: {
        providerType: "openai",
        displayName: "OpenAI",
        endpointUrl: "https://api.openai.com/v1",
        selectedModelId: "gpt-4o-mini",
        autoSelectFree: false,
        enabled: true,
        updatedAtMs: Date.now() - 1000,
      },
      deepseek: {
        providerType: "deepseek",
        displayName: "DeepSeek",
        endpointUrl: "https://api.deepseek.com/v1",
        selectedModelId: "deepseek-chat",
        autoSelectFree: false,
        enabled: true,
        updatedAtMs: Date.now() - 1000,
      },
      claude: {
        providerType: "claude",
        displayName: "Anthropic Claude",
        endpointUrl: "https://api.anthropic.com/v1",
        selectedModelId: "claude-3-5-sonnet-latest",
        autoSelectFree: false,
        enabled: true,
        updatedAtMs: Date.now() - 1000,
      },
      groq: {
        providerType: "groq",
        displayName: "Groq",
        endpointUrl: "https://api.groq.com/openai/v1",
        autoSelectFree: true,
        enabled: true,
        updatedAtMs: Date.now() - 1000,
      },
      mistral: {
        providerType: "mistral",
        displayName: "Mistral AI",
        endpointUrl: "https://api.mistral.ai/v1",
        autoSelectFree: false,
        enabled: true,
        updatedAtMs: Date.now() - 1000,
      },
      xai: {
        providerType: "xai",
        displayName: "xAI (Grok)",
        endpointUrl: "https://api.x.ai/v1",
        autoSelectFree: false,
        enabled: true,
        updatedAtMs: Date.now() - 1000,
      },
      cohere: {
        providerType: "cohere",
        displayName: "Cohere",
        endpointUrl: "https://api.cohere.ai/compatibility/v1",
        autoSelectFree: false,
        enabled: true,
        updatedAtMs: Date.now() - 1000,
      },
      custom_openai: {
        providerType: "custom_openai",
        displayName: "My Gateway",
        endpointUrl: "https://api.example.com/v1",
        chatCompletionPath: "/chat/completions",
        modelsPath: "/models",
        selectedModelId: "llama-3.3-70b",
        autoSelectFree: false,
        enabled: true,
        apiKey: "sk-custom-alice-key",
        updatedAtMs: Date.now() - 1000,
      },
    },
    ...overrides,
  };
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated user: cannot read, list, or write ai_sync config", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("ai_sync").doc("config").get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("ai_sync").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("ai_sync")
      .doc("config")
      .set(validCreatePayload(ALICE_UID))
  );
});

test("Owner create, update (all 10 providers), list, get, and delete succeed", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const docRef = aliceDb.collection("users").doc(ALICE_UID).collection("ai_sync").doc("config");

  await assertSucceeds(docRef.set(validCreatePayload(ALICE_UID)));
  await assertSucceeds(docRef.get());
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("ai_sync").get());

  // Full partial update preserving createdAt and userId, switching to a newly added provider
  await assertSucceeds(
    docRef.update({
      activeProvider: "deepseek",
      globalAiEnabled: false,
      updatedAtMs: Date.now(),
      updatedAt: new Date(Date.now() - 500),
      providers: {
        gemini: {
          providerType: "gemini",
          displayName: "Google Gemini",
          endpointUrl: "https://generativelanguage.googleapis.com",
          selectedModelId: "gemini-2.5-pro",
          autoSelectFree: false,
          enabled: true,
          updatedAtMs: Date.now(),
        },
        openrouter: {
          providerType: "openrouter",
          displayName: "OpenRouter",
          endpointUrl: "https://openrouter.ai/api",
          autoSelectFree: true,
          enabled: true,
          apiKey: "sk-or-v1-updated",
          updatedAtMs: Date.now(),
        },
        deepseek: {
          providerType: "deepseek",
          displayName: "DeepSeek",
          endpointUrl: "https://api.deepseek.com/v1",
          selectedModelId: "deepseek-reasoner",
          autoSelectFree: false,
          enabled: true,
          apiKey: "sk-deepseek-test-key",
          updatedAtMs: Date.now(),
        },
        custom_openai: {
          providerType: "custom_openai",
          displayName: "My Server",
          endpointUrl: "https://api.example.com",
          chatCompletionPath: "/v1/chat/completions",
          modelsPath: "/v1/models",
          selectedModelId: "gpt-4o-mini",
          autoSelectFree: false,
          enabled: true,
          apiKey: "sk-custom-user-secret",
          updatedAtMs: Date.now(),
        },
      },
    })
  );

  await assertSucceeds(docRef.delete());
});

test("Cross-user isolation: Bob cannot read, list, write, or delete Alice's ai_sync", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx
      .firestore()
      .collection("users")
      .doc(ALICE_UID)
      .collection("ai_sync")
      .doc("config")
      .set(validCreatePayload(ALICE_UID));
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const aliceDoc = bobDb.collection("users").doc(ALICE_UID).collection("ai_sync").doc("config");

  await assertFails(aliceDoc.get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("ai_sync").get());
  await assertFails(aliceDoc.update({ activeProvider: "gemini", updatedAt: new Date(Date.now() - 500) }));
  await assertFails(aliceDoc.delete());
});

test("Schema & Red Team bounds: rejects ghost fields, arbitrary docId, future timestamps, immutable edits, invalid provider", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const col = aliceDb.collection("users").doc(ALICE_UID).collection("ai_sync");

  // Wrong docId
  await assertFails(col.doc("other_doc").set(validCreatePayload(ALICE_UID)));

  // Ghost field injection
  await assertFails(col.doc("config").set(validCreatePayload(ALICE_UID, { isAdmin: true })));

  // Spoofed userId
  await assertFails(col.doc("config").set(validCreatePayload(BOB_UID)));

  // Invalid activeProvider
  await assertFails(
    col.doc("config").set(validCreatePayload(ALICE_UID, { activeProvider: "unknown_llm" }))
  );

  // Future timestamp
  await assertFails(
    col.doc("config").set(validCreatePayload(ALICE_UID, { createdAt: new Date(Date.now() + 60000) }))
  );

  // Valid create followed by immutable createdAt/userId tamper
  await assertSucceeds(col.doc("config").set(validCreatePayload(ALICE_UID)));
  await assertFails(
    col.doc("config").update({
      createdAt: new Date(Date.now() - 100),
      updatedAt: new Date(Date.now() - 100),
    })
  );
  await assertFails(
    col.doc("config").update({
      userId: BOB_UID,
      updatedAt: new Date(Date.now() - 100),
    })
  );
});

test("Legacy schema repair: owner can overwrite legacy/incomplete doc with full valid schema, then immutable fields lock", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx
      .firestore()
      .collection("users")
      .doc(ALICE_UID)
      .collection("ai_sync")
      .doc("config")
      .set({
        activeProvider: "gemini",
        legacyExtraField: "old_value",
        updatedAtMs: 12345,
      });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const aliceDoc = aliceDb.collection("users").doc(ALICE_UID).collection("ai_sync").doc("config");
  const bobDoc = bobDb.collection("users").doc(ALICE_UID).collection("ai_sync").doc("config");

  // Cross-user cannot overwrite even a legacy doc
  await assertFails(bobDoc.set(validCreatePayload(ALICE_UID)));
  // Owner cannot overwrite with ghost fields
  await assertFails(aliceDoc.set(validCreatePayload(ALICE_UID, { ghostField: true })));

  // Owner full schema rewrite succeeds and cleans legacy fields
  await assertSucceeds(aliceDoc.set(validCreatePayload(ALICE_UID)));

  // Subsequent createdAt/userId mutation is strictly blocked
  await assertFails(
    aliceDoc.update({
      createdAt: new Date(Date.now() - 100),
      updatedAt: new Date(Date.now() - 100),
    })
  );
  await assertFails(
    aliceDoc.update({
      userId: BOB_UID,
      updatedAt: new Date(Date.now() - 100),
    })
  );

  // Legacy doc WITH valid userId + createdAt AND an extra legacy key can be repaired via full set preserving createdAt
  const originalCreatedAt = new Date(Date.now() - 50000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx
      .firestore()
      .collection("users")
      .doc(ALICE_UID)
      .collection("ai_sync")
      .doc("config")
      .set(validCreatePayload(ALICE_UID, { createdAt: originalCreatedAt, legacyExtraField: "old" }));
  });
  await assertSucceeds(
    aliceDoc.set(validCreatePayload(ALICE_UID, { createdAt: originalCreatedAt }))
  );
});

