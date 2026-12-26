"use strict";

process.env.FUNCTIONS_SKIP_INIT = "1";

const test = require("node:test");
const assert = require("node:assert/strict");
const {
  resolvePriority,
  resolveTtlMs,
  buildFcmDataPayload,
  isUnregisteredTokenError,
} = require("./index.js");

test("resolvePriority assigns high for calls/cancels and normal for ordinary events", () => {
  assert.equal(resolvePriority("incoming_audio_call"), "high");
  assert.equal(resolvePriority("incoming_video_call"), "high");
  assert.equal(resolvePriority("incoming_call"), "high");
  assert.equal(resolvePriority("call_cancelled"), "high");
  assert.equal(resolvePriority("new_message"), "normal");
  assert.equal(resolvePriority("group_message"), "normal");
  assert.equal(resolvePriority("friend_request"), "normal");
  assert.equal(resolvePriority(""), "normal");
});

test("resolveTtlMs uses short TTL for calls and 24h TTL for ordinary messages", () => {
  assert.equal(resolveTtlMs("incoming_audio_call"), 60_000);
  assert.equal(resolveTtlMs("incoming_video_call"), 60_000);
  assert.equal(resolveTtlMs("new_message"), 86_400_000);
});

test("buildFcmDataPayload stringifies fields and enforces recipient_id, event_id, and priority", () => {
  const payload = buildFcmDataPayload(
    {
      type: "incoming_video_call",
      caller_id: "bob",
      call_id: "video_call_77",
      timestamp: 1700000000000,
      data: { caller_name: "Bob" },
    },
    "alice",
    "notif_77"
  );

  assert.equal(payload.type, "incoming_video_call");
  assert.equal(payload.priority, "high");
  assert.equal(payload.recipient_id, "alice");
  assert.equal(payload.event_id, "notif_77");
  assert.equal(payload.caller_id, "bob");
  assert.equal(payload.caller_name, "Bob");
  assert.equal(payload.timestamp, "1700000000000");
  assert.equal(typeof payload.timestamp, "string");
});

test("isUnregisteredTokenError identifies stale FCM registration tokens", () => {
  assert.equal(
    isUnregisteredTokenError({ code: "messaging/registration-token-not-registered" }),
    true
  );
  assert.equal(
    isUnregisteredTokenError({ code: "messaging/invalid-registration-token" }),
    true
  );
  assert.equal(
    isUnregisteredTokenError({ code: "messaging/internal-error" }),
    false
  );
});
