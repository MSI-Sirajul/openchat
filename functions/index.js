"use strict";

const HIGH_PRIORITY_TYPES = new Set([
  "incoming_audio_call",
  "audio_call",
  "incoming_video_call",
  "video_call",
  "incoming_call",
  "call_cancel",
  "call_cancelled",
  "call_canceled",
  "call_ended",
  "call_declined",
  "missed_call_dismiss",
]);

const CALL_TTL_MS = 60 * 1000;
const DEFAULT_TTL_MS = 24 * 60 * 60 * 1000;

/**
 * Resolves Android FCM delivery priority for an OpenChat notification type.
 * Calls and call cancellations always use high priority; ordinary messages and
 * non-urgent events use normal priority.
 */
function resolvePriority(rawType) {
  const normalized = String(rawType || "").trim().toLowerCase();
  return HIGH_PRIORITY_TYPES.has(normalized) ? "high" : "normal";
}

/**
 * Resolves Android FCM TTL in milliseconds so stale incoming call pushes
 * are dropped by Google Play Services rather than ringing late.
 */
function resolveTtlMs(rawType) {
  const normalized = String(rawType || "").trim().toLowerCase();
  return HIGH_PRIORITY_TYPES.has(normalized) ? CALL_TTL_MS : DEFAULT_TTL_MS;
}

/**
 * Converts a Realtime Database notification object into a strictly string-valued
 * FCM data-only payload so OpenChatFirebaseMessagingService.onMessageReceived()
 * always runs even when the app is backgrounded or killed.
 */
function buildFcmDataPayload(notif, recipientId, notifId) {
  const safeNotif = notif && typeof notif === "object" ? notif : {};
  const nestedData =
    safeNotif.data && typeof safeNotif.data === "object" ? safeNotif.data : {};
  const merged = {};

  for (const [k, v] of Object.entries(nestedData)) {
    if (v !== undefined && v !== null && String(k).trim() !== "") {
      merged[String(k)] = String(v);
    }
  }
  for (const [k, v] of Object.entries(safeNotif)) {
    if (k === "data" || v === undefined || v === null || String(k).trim() === "") {
      continue;
    }
    merged[String(k)] = String(v);
  }

  const rawType = merged.type || "new_message";
  const priority =
    merged.priority === "high" || merged.priority === "normal"
      ? merged.priority
      : resolvePriority(rawType);

  merged.type = rawType;
  merged.priority = priority;
  merged.recipient_id = String(recipientId || merged.recipient_id || "");
  merged.event_id = merged.event_id || String(notifId || "");
  merged.timestamp = merged.timestamp || String(Date.now());
  return merged;
}

function isUnregisteredTokenError(err) {
  const code = err && err.code ? String(err.code) : "";
  return (
    code === "messaging/registration-token-not-registered" ||
    code === "messaging/invalid-registration-token"
  );
}

// Register Firebase Cloud Function only when running inside the Firebase runtime
// (keeps pure helpers directly testable via `node --test` without admin init).
let relayNotificationPush = null;
if (process.env.FUNCTIONS_SKIP_INIT !== "1") {
  try {
    const admin = require("firebase-admin");
    const { onValueCreated } = require("firebase-functions/v2/database");

    if (!admin.apps.length) {
      admin.initializeApp();
    }

    relayNotificationPush = onValueCreated(
      {
        ref: "/notifications/{recipientId}/{notifId}",
        region: "asia-southeast1",
      },
      async (event) => {
        const recipientId = event.params.recipientId;
        const notifId = event.params.notifId;
        const notif = event.data ? event.data.val() : null;
        if (!recipientId || !notif) return null;

        const db = admin.database();
        // Read token strictly from owner-only node using Admin SDK
        const tokenSnap = await db
          .ref(`/user_fcm_tokens/${recipientId}/fcm_token`)
          .get();
        let token = tokenSnap.val();
        if (!token || typeof token !== "string") {
          // One-time fallback for devices not yet migrated from legacy path
          const legacySnap = await db.ref(`/users/${recipientId}/fcm_token`).get();
          token = legacySnap.val();
        }
        if (!token || typeof token !== "string" || token.trim() === "") {
          console.log(`No FCM token for recipient=${recipientId}, notif=${notifId}`);
          return null;
        }

        const dataPayload = buildFcmDataPayload(notif, recipientId, notifId);
        const priority = dataPayload.priority;
        const ttlMs = resolveTtlMs(dataPayload.type);

        const message = {
          token: token.trim(),
          data: dataPayload,
          android: {
            priority,
            ttl: ttlMs,
          },
        };

        try {
          const responseId = await admin.messaging().send(message);
          console.log(
            `FCM sent type=${dataPayload.type} priority=${priority} recipient=${recipientId} msgId=${responseId}`
          );
          return responseId;
        } catch (err) {
          console.warn(
            `FCM send failed recipient=${recipientId} notif=${notifId}: ${err.code || err.message}`
          );
          if (isUnregisteredTokenError(err)) {
            await db.ref(`/user_fcm_tokens/${recipientId}/fcm_token`).remove();
            console.log(`Removed stale FCM token for recipient=${recipientId}`);
          }
          return null;
        }
      }
    );
  } catch (err) {
    // Allow importing helpers cleanly in environments where firebase-admin is not installed
    if (require.main === module) {
      throw err;
    }
  }
}

module.exports = {
  relayNotificationPush,
  resolvePriority,
  resolveTtlMs,
  buildFcmDataPayload,
  isUnregisteredTokenError,
};
