# OpenChat — Security, Privacy & Reliability Checklist

Audit date: 2026-11-30  
Scope: `:app` module — `AndroidManifest.xml`, `res/xml/*`, all 112 Kotlin/Java sources, Gradle/version catalog, ProGuard, Firebase rules, repo hygiene.  
Method: static review of source + rules (no device/emulator testing, no Firebase Console access).

Legend: **C** = Critical (exploitable, ship-blocking) · **H** = High · **M** = Medium · **L** = Low / hygiene  
Status boxes are for tracking progress: `- [ ]` open · `- [x]` done.

> **Important:** `database.rules.json` and `storage.rules` exist in the repo but only protect the app **if they are deployed** (`firebase deploy --only database,storage`). They must be verified in the Firebase Console — an old permissive ruleset can still be live.

---

## 0. Executive summary — fix these first

| # | Finding | Where |
|---|---|---|
| 1 | Firebase Storage is world-readable/writable (`if true`) — anyone can read/overwrite/delete every voice note, photo and attachment | `storage.rules:5` |
| 2 | RTDB messages: any authenticated user can read/write **every** conversation | `database.rules.json:115-120` |
| 3 | RTDB conversations/friends/friend_requests/notifications/media: client-controlled writes with no ownership validation → chat injection, friend-list forgery, fake notifications | `database.rules.json:94-153` |
| 4 | Full user directory (email, phone, FCM token) readable by any authenticated user; username/phone indexes readable **unauthenticated** | `database.rules.json:56,73-92` |
| 5 | `MainActivity` is exported and trusts intent extras/deep links → any app or web page can force call accept/decline, start a call, or open an arbitrary chat | `AndroidManifest.xml:54-83`, `MainActivity.kt:767-945` |
| 6 | Account password is cached on device and accepted offline; vault silently falls back to **Base64** if Keystore fails | `AuthRepository.kt:198-258`, `SecureStorageManager.kt:95-150` |
| 7 | Firebase project credentials hardcoded in source (app id, API key, DB URL, bucket) | `OpenChatApplication.kt:27-34`, `FirebaseManager.java:76-84` |
| 8 | `allowBackup=true` with empty backup rules → chat history, prefs and credential blobs go to cloud backup / device transfer | `AndroidManifest.xml:44`, `backup_rules.xml`, `data_extraction_rules.xml` |
| 9 | Chat messages, media and call history stored **unencrypted** in `filesDir` | `OpenChatDatabase.kt:52-58`, `OpenChatJsonStore.kt` |
| 10 | No `FLAG_SECURE` anywhere → chats visible in recents thumbnails and screenshots | global (grep: 0 matches) |

---

## 1. Backend authorization (Firebase RTDB) — **C**

- [ ] **C** Replace collection-wide reads on `messages`: require membership, e.g. `auth.uid in root.child('conversations').child(...)` or a `participants` map on each conversation. `database.rules.json:115-120`
- [ ] **C** Restrict `messages` writes to the sender identity: `newData.child('sender_id').val() == auth.uid` plus membership of the conversation. Currently any auth user can write any message with any `sender_id`. `database.rules.json:118`
- [ ] **C** Restrict `conversations/$userId` writes: only `auth.uid == $userId` for own mirror node, or restructure to one shared conversation node with a `participants` map. Today any user can create/rename/delete anyone's conversation. `database.rules.json:108-113`
- [ ] **C** Restrict `friends/$userId` writes to the owner, and require the friendship to be accepted by both sides. `database.rules.json:94-99`
- [ ] **C** Restrict `friend_requests/$userId` writes to the sender/target and validate sender id inside the payload. `database.rules.json:101-106`
- [ ] **C** Restrict `notifications/$userId` writes to server/Cloud Functions (client write allows fake system notifications). `database.rules.json:131-136`
- [ ] **C** Restrict `calls` / `call_signaling`: full read+write for any auth user means WebRTC SDP/ICE can be read and injected → call hijack/eavesdrop. `database.rules.json:41-53`
- [ ] **H** `audioCalls` / `videoCalls` collection read is `auth != null` → every user can enumerate all calls, caller/receiver IDs and metadata. `database.rules.json:3-9,22-28`
- [ ] **H** `media_metadata` and `conversation_media` are read/write for any auth user; scope per conversation/owner. `database.rules.json:138-146`
- [ ] **H** Remove `emails` node or restrict to own email; it is readable by any authenticated user (email enumeration). `database.rules.json:87-92`
- [ ] **H** `users` is readable by every authenticated user → full PII dump (`email`, `phone_number`, `fcm_token`, online status). Expose a narrow public profile projection instead. `database.rules.json:55-59`
- [ ] **H** `usernames` and `phone_numbers` have `.read: true` (no auth at all) → unauthenticated user/phone enumeration. `database.rules.json:73-85`
- [ ] **M** `typing/$conversationId` parent read is `auth != null`; restrict to participants. `database.rules.json:122-129`
- [ ] **M** Add `.indexOn` for all queried fields (`messages/*/server_timestamp`, `conversations/*/last_message_at`, etc.) — currently queries trigger full-node scans (cost + perf + timeouts). `database.rules.json` (absent)
- [ ] **M** Add `.validate` size/shape limits on messages (content length, type whitelist `text|image|video|audio|file`, allowed field names). Nothing prevents multi-MB or malformed payloads today.
- [ ] **M** Add abuse throttling (rules-side timestamps / App Check + Functions) — no rate limit on messages, friend requests or call signaling.
- [ ] **M** Verify the rules are actually deployed and add them to CI (`firebase emulators:exec` / rules unit tests).

> Migration caution: the client currently writes `/messages/{id}` **and both** `/conversations/{sender}` and `/conversations/{recipient}` in one `updateChildren` (`BackendManager.kt:598-624`). Tightening `conversations` to owner-only will break sending until the data model is changed to a single shared conversation node (or a Cloud Function fan-out). Plan the client change with the rules change.

## 2. Firebase Storage — **C**

- [ ] **C** Replace `allow read, write: if true` with auth + per-conversation path checks. `storage.rules:5`
- [ ] **C** Restrict uploads to authenticated users, enforce `contentType` whitelist and `request.resource.size` caps.
- [ ] **H** Reconcile bucket naming: client uses `avatars`, `images`, `videos`, `audio`, `attachments`, `voice-chat` (`Constants.kt:5-12`) while `FirebaseManager` declares `chat_images`, `chat_audio`, `chat_videos`, `chat_attachments` (`FirebaseManager.java:139-143`) — only the former are uploaded to. Rules must match the real paths; delete the dead refs.
- [ ] **H** Store media under a conversation/user-scoped path (e.g. `conversations/{cid}/{uid}/…`) so rules can authorize reads.

## 3. Secrets & configuration — **H**

- [ ] **H** Remove hardcoded Firebase options; rely on `google-services.json` (the plugin already exists) or `BuildConfig` from `.env` via the Secrets plugin. `OpenChatApplication.kt:27-34`, `FirebaseManager.java:18-19,76-84`
- [ ] **H** Rotate the exposed API key and restrict it in Google Cloud Console (Android app restriction + API list). Note: a Firebase API key is not a server secret, but the combination with open Storage/DB rules makes it directly usable for abuse.
- [ ] **H** Remove `firebase-appcheck-debug` from the **release** dependency set (currently `implementation` for all variants). `app/build.gradle.kts:109`
- [ ] **H** Initialize App Check in `Application.onCreate`, not only `MainActivity`, so DB/Storage traffic before first Activity is attested. `MainActivity.kt:72-73`, `OpenChatApplication.kt`
- [ ] **M** Enforce App Check for Realtime Database and Storage in the Firebase Console (code alone does not enforce).
- [ ] **M** Release signing enables deprecated v1 (JAR) signing; disable `enableV1Signing`. `app/build.gradle.kts:38`
- [ ] **M** Move `recaptcha_site_key` out of `res/values` only if you consider it sensitive — public site keys are normally fine; keep, but document it. `firebase_applet_config.xml:3`
- [ ] **L** Ensure `.env` (ignored) never contains the upload keystore password in CI logs.

## 4. Authentication & session — **H**

- [ ] **H** Stop storing the account password. Persist only the Firebase refresh token; use `FirebaseAuth` persistence for offline session. `AuthRepository.kt:277-285`, `SecureStorageManager.kt:156-171`
- [ ] **H** Remove offline password validation fallback (airplane-mode login with cached password). `AuthRepository.kt:198-216,240-258`
- [ ] **H** Remove the `fb_` Base64 fallback in `SecureStorageManager`; fail closed instead of silently storing recoverable plaintext. `SecureStorageManager.kt:95,108,118,131,135-150`
- [ ] **H** Bind the vault key to user authentication (`setUserAuthenticationRequired(true)`, `setUnlockedDeviceRequired(true)`) or at minimum document/accept the risk. `SecureStorageManager.kt:59-79`
- [ ] **H** Do not treat cached credentials as an authenticated session: `isAuthenticated()` returns true with only cached creds and no valid token. `SessionManager.kt:162-170`
- [ ] **H** Do not store access "tokens" in plain `SharedPreferences` (they are currently UIDs, but the pattern invites real tokens). `SessionManager.kt:48-53,86-96`
- [ ] **M** Enforce email verification before full app access; signup currently proceeds on unverified email.
- [ ] **M** `signIn` resolves usernames to email through a world-readable index — tie to the rules fix and add uniform error messages to avoid account enumeration. `AuthRepository.kt:184-220`
- [ ] **M** Account deletion leaves messages/media/call records in RTDB and Storage (only user nodes are removed). Implement full cascade + Storage cleanup (Play data-deletion policy). `AuthRepository.kt:698-735`
- [ ] **M** Disable `usesCleartextTraffic` is good — keep it; add a `network_security_config` with pinned/limited domains if you later add a custom backend. `AndroidManifest.xml:52`

## 5. App lock / biometrics — **H**

- [ ] **H** 4-digit PIN is compared as plaintext after decryption — hash with a slow KDF (PBKDF2/Argon2) before storage. `AppLockViewModel.kt:87-111`, `SecureStorageManager.kt:245-252`
- [ ] **H** Biometric accepts `BIOMETRIC_WEAK` and is not bound to a `CryptoObject` → spoofable on weak sensors; require `BIOMETRIC_STRONG` + crypto-bound unlock. `BiometricAuthHelper.kt:40-41,113`
- [ ] **H** App-lock grace period is 60 s and only evaluated in `onStart`; add immediate lock on `onStop` for `FLAG_SECURE`-sensitive screens (configurable). `MainActivity.kt:642-655`
- [ ] **H** Deep-link / call intents are handled **before** the auth/app-lock gate — an external intent can open call UI while locked. Move `isWaitingForSync` check before call handling. `MainActivity.kt:775-869`
- [ ] **M** `onAuthenticationError` (cancel/lockout) does not increment the failed-attempt counter; only `onAuthenticationFailed` does. `AppLockViewModel.kt:123-135`
- [ ] **M** Lockout counter is per-device prefs and unbounded in time; add an exponential backoff instead of permanent lockout (or document the reset flow).
- [ ] **L** Add `FLAG_SECURE` to `AppLockFragment`/`MainActivity` and disable recents screenshots for chat and PIN screens.

## 6. Components & IPC (manifest) — **H**

- [ ] **H** `MainActivity` exported + custom scheme + `ACTION_ACCEPT_CALL`/`ACCEPT_VIDEO_CALL` extras without verification → confused-deputy call hijack/mic activation. Validate the caller: use signature permission, an explicit non-exported trampoline, or signed intents. `AndroidManifest.xml:54-83`, `MainActivity.kt:791-847`
- [ ] **H** Deep links launch calls/chats with attacker-supplied `contactId`, `callId`, `conversationId` with no membership/friendship check. `MainActivity.kt:901-945`
- [ ] **H** `android:autoVerify="false"` on the `https://openchat.app` filter → any app can register the same host (link hijack). Enable verification + publish `assetlinks.json`, or drop the web filter. `AndroidManifest.xml:75-82`
- [ ] **H** `OpenChatBootReceiver` is exported; validate `intent.action` (done) but it can be triggered by any app with a spoofed action — restrict with a signature permission or set `exported="false"` (system broadcasts still arrive). `AndroidManifest.xml:235-244`
- [ ] **H** FileProvider exposes `files-path "."` and `cache-path "."` — restrict to media subfolders only; today any app holding a granted URI can request arbitrary app files. `file_paths.xml:3-7`
- [ ] **M** `OpenChatKeepAliveService` (`dataSync`, `stopWithTask=false`) started from `BOOT_COMPLETED` will throw `ForegroundServiceStartNotAllowedException` on Android 15+ (caught and swallowed → silent failure). Use expedited WorkManager or a user-visible persistent service justification. `AndroidManifest.xml:228-232`, `OpenChatBootReceiver.kt:26-30`
- [ ] **M** `MANAGE_OWN_CALLS` + `foregroundServiceType="phoneCall"` require a real self-managed `ConnectionService`; otherwise Play policy risk. `AndroidManifest.xml:36-38`
- [ ] **M** `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` is a Play-policy restricted permission — use `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` only after justification or drop it. `AndroidManifest.xml:40`
- [ ] **M** `READ_MEDIA_IMAGES/VIDEO/AUDIO` are broad; prefer Photo Picker /`ACTION_OPEN_DOCUMENT` (already used by `PersistableUriManager`) and remove unused media permissions. `AndroidManifest.xml:21-23`
- [ ] **M** One `FLAG_MUTABLE` PendingIntent for notification reply (`OpenChatNotificationManager.kt:530`) — verify the target is explicit and the `RemoteInput` result is validated.
- [ ] **L** `android:screenOrientation="portrait"` is ignored on large screens (API 36); remove or add `resizeableActivity` handling. `AndroidManifest.xml:93,103,113,124,134,156`
- [ ] **L** Add `android:enableOnBackInvokedCallback="true"` and test predictive back.

## 7. Local data at rest — **H**

- [ ] **H** Set `allowBackup="false"` (or add exhaustive `<exclude>` rules for `sharedpref`, `file`, `database`, `no_backup`). `AndroidManifest.xml:44`, `backup_rules.xml:8-13`, `data_extraction_rules.xml:6-18`
- [ ] **H** Encrypt chat JSON store + offline media (SQLCipher-style or per-user AES-GCM with the Keystore key). `OpenChatDatabase.kt:52-58`, `OpenChatJsonStore.kt:66-81`, `OfflineMediaManager.kt`
- [ ] **M** Firebase offline persistence (`setPersistenceEnabled(true)`) writes an unencrypted local cache outside your JSON store; document/limit it. `FirebaseManager.java:96`
- [ ] **M** `OpenChatJsonStore.writeAtomic` falls back to in-place `writeText` if `renameTo` fails → possible truncation/corruption. `OpenChatJsonStore.kt:66-81`
- [ ] **M** Per-user directories are keyed by a sanitized UID — collision-safe in practice, but two UIDs that sanitize identically would share a store; include a hash suffix. `OpenChatDatabase.kt:38-45`
- [ ] **L** `clearUserScopedPrefs` / logout does not purge the JSON store or cached media for the user. Verify logout wipes `filesDir/openchat_json_store/<uid>` and `cacheDir/openchat_cache`.

## 8. Media & network — **H/M**

- [ ] **H** Because `messages` is client-writable, `media_url` and `localFilePath` are attacker-controlled: `resolveLocalFile` accepts arbitrary `file://` paths, and downloads fetch arbitrary `http(s)` URLs → local file disclosure / tracking / DoS. Whitelist origin (your Storage bucket) and reject `file://` from remote data. `MediaDownloadManager.kt:112-120`, `ChatMessageAdapter.kt:394`
- [ ] **H** Enforce upload size/type limits before `putFile` (none today). `ChatRepository.kt:881-927`
- [ ] **M** No TURN server configured — only Google STUN. Calls fail behind symmetric NAT / restrictive carriers. `CallRepository.kt:545-550`, `Constants.kt:15-16`
- [ ] **M** WebRTC signaling payloads are plaintext in RTDB (see rules) — once rules are fixed this is acceptable; add DTLS-SRTP verification expectations to docs.
- [ ] **M** Cache filenames are derived from message IDs and sanitized names; keep the `[^a-zA-Z0-9._-]` filter and add a max filename length. `MediaDownloadManager.kt:70-81`
- [ ] **M** External export to MediaStore uses a sanitized name — confirm `sanitizedName` strips `..` and path separators. `MediaDownloadManager.kt:~300`
- [ ] **L** OkHttp client has no timeouts on call sites other than the media client; unify one configured client.

## 9. Privacy & logging — **H**

- [ ] **H** Remove token/PII logging: `Log.d("Refreshed FCM token: $token")`, `Log.d("FCM token updated successfully: $token")`, full push payload log, identifier in "saved credentials" log. `OpenChatFirebaseMessagingService.kt:18,33`, `BackendManager.kt:260`, `SecureStorageManager.kt:170`
- [ ] **H** Add `FLAG_SECURE` to chat, profile, app-lock and call screens (no screenshots/recents preview).
- [ ] **M** Push payload fields (`title`, `body`, `caller_name`, `sender_name`) are rendered directly in notifications → notification spoofing/phishing if a sender can influence server push. Validate against local data where possible. `OpenChatFirebaseMessagingService.kt:36-152`
- [ ] **M** Presence/read-receipt privacy flags (`showLastSeen`, `showReadReceipts`) exist in the model — verify they are enforced on the receiving side, not only the sender's UI.
- [ ] **M** Profile PII (`email`, `phone_number`) is synced into a world-readable node — remove from public projection (see §1).
- [ ] **L** `Log.i` of local media absolute paths reveals directory layout in logcat. `OfflineMediaManager.kt:83,98,284,423`

## 10. Build, dependencies & repo hygiene — **M/L**

- [ ] **M** Stop shipping `mapping.txt` (51 MB) and `app-release.apk` inside the project tree; add to `.gitignore`: `app/release/`, `*.apk`, `*.aab`, `mapping.txt`, `google-services.json`, `*.jks`, `*.keystore`. `app/release/`
- [ ] **M** Add a real `lint { abortOnError = true; warningsAsErrors = ... }` config and run `./gradlew lint` in CI. None configured.
- [ ] **M** No Android CI workflow (`.github` only has Pages). Add build + unit test + lint + `firebase emulators` rules tests.
- [ ] **M** Dependency drift: `androidx.biometric:1.2.0-alpha05` (alpha), `lifecycle 2.8.7`, `okhttp 4.10.0`, `play-services-auth` version hardcoded outside the catalog, `firebase-bom` pinned. Move all to the catalog and update.
- [ ] **M** Dead dependencies bloat the APK and attack surface: `retrofit`, `converter-moshi`, `logging-interceptor`, camera*, `play-services-location`, `accompanist-permissions`, `datastore-preferences`, Room, Compose — declared in the catalog but unused in `app/build.gradle.kts`. Remove.
- [ ] **M** ProGuard keeps are broad: `-keep class androidx.navigation.**`, `-keep class androidx.biometric.**`, `-keep class com.msi.openchat.data.local.**` → defeats shrinking/obfuscation. Narrow to members actually reflected. `proguard-rules.pro:27-30,40,49`
- [ ] **M** Moshi uses reflection (`KotlinJsonAdapterFactory`) instead of codegen, keeping full Kotlin metadata; acceptable, but document the R8 implication and test release builds.
- [ ] **L** `compileSdk { version = release(36) { minorApiLevel = 1 } }` — verify AGP 9.1.1 supports the 36.1 platform; otherwise use `compileSdk = 36`.
- [ ] **L** Kotlin 2.2.10 + AGP 9.1.1: no Kotlin compiler plugin applied for Compose (Compose disabled) — remove the compose plugin from the root build to avoid confusion. `build.gradle.kts:4`
- [ ] **L** Test coverage is thin: unit tests exist (8 files), `androidTest` has only the template; add tests for app lock, intent handling, rules.
- [ ] **L** `namespace = "com.example"` with `applicationId = "com.msi.openchat"` — harmless but confusing; align if you ever publish.

## 11. Play policy / targetSdk 36 readiness — **M**

- [ ] **M** Data safety form must declare: messages, photos/videos, audio, contacts/friends, device IDs (FCM), and that data is transmitted to Firebase.
- [ ] **M** Data deletion: provide in-app + web deletion covering RTDB **and** Storage (see §4).
- [ ] **M** Photo/video permissions declaration if `READ_MEDIA_*` is kept.
- [ ] **M** Full-screen intent + `USE_FULL_SCREEN_INTENT` is allowed for calling apps — document the use case.
- [ ] **M** Foreground service types must match runtime usage (`camera|microphone|phoneCall` during calls; `dataSync` for keep-alive is the weak one).
- [ ] **L** Edge-to-edge is enforced on targetSdk 36 — audit insets on call screens and the bottom nav.

---

## Suggested fix order (phased)

1. **Phase 0 (hours):** Storage rules, RTDB rules for `messages`/`conversations`/`friends`/`friend_requests`/`notifications`, remove PII from `users` public read, set `allowBackup=false`, restrict FileProvider paths, remove token logging.
2. **Phase 1 (1–2 days):** Remove password caching + Base64 fallback, gate intents/deep links behind auth + app lock, remove hardcoded Firebase config, drop `firebase-appcheck-debug` from release, init App Check in `Application`.
3. **Phase 2 (3–5 days):** Encrypt local store, hash PIN, strong biometrics + CryptoObject, `FLAG_SECURE`, account-deletion cascade, upload limits + media origin whitelist.
4. **Phase 3 (ongoing):** RTDB indexes + validation + rate limits, TURN, dependency cleanup, lint/CI, rules unit tests, Play declarations.

## Verification commands

```bash
# Rules (after edits)
firebase deploy --only database,storage --project msi-dev-2705a
firebase emulators:start --only database,storage

# Build checks
./gradlew :app:lintRelease :app:assembleRelease
./gradlew :app:testDebugUnitTest

# Manifest sanity
./gradlew :app:processReleaseManifest
# then inspect app/build/intermediates/merged_manifest/release/AndroidManifest.xml
```
