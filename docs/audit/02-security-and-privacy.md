# Security and privacy audit (CampusFold Tracker v2.4.0)

Commit: `d92578a`
Mode: Static-only review (no Gradle builds, tests, lint, or emulator execution)
Scope: `:app` Android attack surfaces, local storage and encryption, AI/LLM trust boundaries, untrusted file parsing, and `.github/workflows/build-apk.yml`.

## Posture score

**Score: 6.0 / 10**

CampusFold builds a strong baseline for a solo finance app: Room runs on SQLCipher 4.6.1 with a random 256-bit passphrase wrapped by `AndroidKeyStore` AES-256-GCM (`AppDatabase.kt:620-635`, `KeystoreHelper.kt:34-43`), manifest components enforce system permissions and isolate LiteRT-LM in `:ai` (`AndroidManifest.xml:38-62`), `ModelDownloader.kt` enforces HTTPS, a Hugging Face host allowlist, manual redirect checks, and mandatory pinned SHA-256 hashes (`ModelDownloader.kt:17-31, 44-49, 98-121, 182-190`), and `AiDiagnostics.kt` scrubs PII and encrypts stored diagnostics (`AiDiagnostics.kt:39-51, 180-187`).

The score drops because two data paths bypass encryption at rest: `DetailedIngestionLog` writes raw SMS bodies, Gmail notifications, and PDF text snippets to plaintext JSONL with logging enabled by default (`AppPreferences.kt:654-660`, `DetailedIngestionLog.kt:465-531`), and `BackupManager` exports unencrypted JSON containing `rawSms` and full financial records (`BackupManager.kt:146-172, 228-233`). Additional deductions cover the shared LiteRT-LM `Conversation` context (`AiService.kt:77, 179, 211-215`), unbounded in-memory file reads (`StatementFileReader.kt:48`, `PdfTextExtractor.kt:52`, `BackupManager.kt:259-263`), and CI workflow hardening (`.github/workflows/build-apk.yml:22-126`).

## Summary of findings

| ID | Title | Severity | Gate | Confidence | Track |
| --- | --- | --- | --- | --- | --- |
| SEC-1 | Detailed ingestion log stores raw SMS, email, and PDF snippets in plaintext by default | Critical | Blocking | Confirmed | Consumer release |
| SEC-2 | Unencrypted JSON backups export raw SMS bodies and full financial history | Major | Blocking | Confirmed | Consumer release |
| SEC-3 | CI workflow interpolates keystore secret in shell, leaves it on disk, and uses unpinned actions | Major | Blocking | Confirmed | Consumer release |
| SEC-4 | Shared LiteRT-LM `Conversation` mixes untrusted ingestion prompts with AI Coach chat | Major | Hardening | Confirmed | Consumer release |
| SEC-5 | Unbounded `readBytes()` and `readText()` on user-picked statement, PDF, and backup files | Major | Hardening | Confirmed | Solo fix-first |
| SEC-6 | Backup XML rules omit `sharedpref` exclusions for Keystore-wrapped key and AI prefs | Minor | Hardening | Confirmed | Consumer release |
| SEC-7 | Release build silently omits signing config when keystore env vars are missing | Minor | Hardening | Confirmed | Consumer release |
| SEC-8 | Manual SAF model import skips SHA-256 pinning and file-type validation | Minor | Hardening | Confirmed | Accept & document |
| SEC-9 | Transaction and budget notifications omit lockscreen privacy visibility | Minor | Hardening | Confirmed | Consumer release |
| SEC-10 | `XlsxReader` swallows XML parser feature errors with `runCatching` | Minor | Hardening | Needs confirmation | Accept & document |
| SEC-11 | `AppPreferences.decryptPrefValue` falls back to legacy plaintext for non-token strings | Minor | Hardening | Confirmed | Accept & document |

## Blocking consumer-release issues

### SEC-1: Detailed ingestion log stores raw SMS, email, and PDF snippets in plaintext by default

- **ID:** SEC-1
- **Severity:** Critical (Blocking)
- **Confidence:** Confirmed
- **Primary dimension:** Data privacy and encryption at rest
- **Evidence:**
  - `app/src/main/java/com/campusfold/tracker/data/pref/AppPreferences.kt:654-660`: `detailedDebugLoggingEnabled` defaults to `true`.
  - `app/src/main/java/com/campusfold/tracker/util/DetailedIngestionLog.kt:465-531`: writes rolling JSONL (up to 500 entries / 5 MB) in plaintext to `filesDir/debug_logs/ingestion_log.jsonl`.
  - `app/src/main/java/com/campusfold/tracker/receiver/SmsReceiver.kt:116-123, 156-163`: records full `sender` and `body` (`rawMessage`) on realtime SMS ingest and errors.
  - `app/src/main/java/com/campusfold/tracker/service/GmailNotificationListenerService.kt:129, 250-285, 299-307`: records full notification extras (`title`, `text`, `bigText`, `textLines`, `messages`) and extracted email `sender`, `subject`, and `body`.
  - `app/src/main/java/com/campusfold/tracker/statement/StatementFileReader.kt:29, 267`: records up to 2,000 characters of extracted bank statement PDF text (`pdfTextSnippet`).
  - `app/src/main/java/com/campusfold/tracker/ui/screens/DiagnosticsScreen.kt:305-315` and `app/src/main/java/com/campusfold/tracker/ui/TransactionViewModel.kt:1400-1410`: share the raw log via `Intent.ACTION_SEND` without calling a PII scrubber (unlike `AiDiagnostics.scrubPii`).
- **Impact:** Although `debug_logs/` is excluded from Android backups (`backup_rules.xml:7`, `data_extraction_rules.xml:8, 15`), every ingested SMS, Gmail alert, and statement snippet sits unencrypted on disk by default, bypassing SQLCipher protection. Sharing logs from Diagnostics sends raw financial data to any target app.
- **Minimal first fix:** Default `detailedDebugLoggingEnabled` to `false` in `AppPreferences.kt:655-659`, scrub PII (or omit `rawMessage`, `rawExtras`, and `pdfTextSnippet`) in `buildShareableReport` and `exportToUri`, and show an explicit privacy warning before enabling capture or sharing.
- **Track:** Consumer release
- **Verification note:** Static (confirm UI default and exported log contents at runtime after fix)

### SEC-2: Unencrypted JSON backups export raw SMS bodies and full financial history

- **ID:** SEC-2
- **Severity:** Major (Blocking)
- **Confidence:** Confirmed
- **Primary dimension:** Data privacy and backup security
- **Evidence:**
  - `app/src/main/java/com/campusfold/tracker/util/BackupManager.kt:146-172`: serializes transactions including `rawSms`, `upiRef`, `reference`, `rawMerchant`, `friendlyVendorName`, and `amountPaise` alongside accounts, aliases, persons, splits, and rules.
  - `app/src/main/java/com/campusfold/tracker/util/BackupManager.kt:228-233`: writes `rootJson.toString(2)` in plaintext UTF-8 to the user-selected SAF `Uri`.
- **Impact:** Backups saved to Downloads, cloud storage, or messaging apps expose complete financial history and original bank SMS text to any app or actor with access to that file, negating SQLCipher encryption at rest.
- **Minimal first fix:** Require a user-supplied passphrase to encrypt backup exports with AES-256-GCM (key derived via PBKDF2WithHmacSHA256 or Argon2id with a random salt), and drop `rawSms` unless the user opts in. Keep legacy plaintext import readable behind an explicit warning if backward compatibility is needed.
- **Track:** Consumer release
- **Verification note:** Static

### SEC-3: CI workflow interpolates keystore secret in shell, leaves it on disk, and uses unpinned actions

- **ID:** SEC-3
- **Severity:** Major (Blocking)
- **Confidence:** Confirmed
- **Primary dimension:** CI/CD supply chain and secret handling
- **Evidence:**
  - `.github/workflows/build-apk.yml:52-60`: writes `secrets.KEYSTORE_BASE64` using direct shell expression interpolation (`echo "${{ secrets.KEYSTORE_BASE64 }}" | base64 --decode > "$RUNNER_TEMP/release.jks"`) instead of reading from an `env:` variable, and has no `if: always()` step to remove `$RUNNER_TEMP/release.jks`.
  - `.github/workflows/build-apk.yml:22, 27, 32, 37, 94, 102, 121, 126`: third-party actions (`actions/checkout@v4`, `actions/setup-java@v4`, `android-actions/setup-android@v3`, `gradle/actions/setup-gradle@v4`, `actions/upload-artifact@v4`, `actions/download-artifact@v4`) use mutable major version tags instead of commit SHAs.
  - `.github/workflows/build-apk.yml:62-79`: runs `./gradlew assembleRelease --stacktrace > build.log 2>&1 || true`, checks success via `grep -q "BUILD SUCCESSFUL" build.log`, and appends the last 250 lines of `build.log` to `$GITHUB_STEP_SUMMARY`.
  - `.github/workflows/build-apk.yml:101-110`: uploads `build.log`, `test.log`, and full test reports as `ci-diagnostics` for 7 days on failure.
  - `.github/workflows/build-apk.yml:3-7`: triggers on every push and pull request (`branches: [ "**" ]`). GitHub omits repository secrets for fork PRs, but same-repo PRs still receive signing secrets.
- **Impact:** A compromised action tag or accidental secret print in `--stacktrace` output risks leaking the release signing key or build environment details. Leaving the decoded `.jks` file in `$RUNNER_TEMP` widens exposure to subsequent steps on the runner.
- **Minimal first fix:** Read `KEYSTORE_BASE64` from `env:` (no `${{ secrets.* }}` inside `run:`), add an `if: always()` cleanup step to delete `"$RUNNER_TEMP/release.jks"`, restrict secret-bearing release builds to `main` pushes (or a separate release job), pin all third-party actions to full 40-character commit SHAs, and drop `|| true` in favor of `set -o pipefail`.
- **Track:** Consumer release
- **Verification note:** Static

## Hardening suggestions

### SEC-4: Shared LiteRT-LM `Conversation` mixes untrusted ingestion prompts with AI Coach chat

- **ID:** SEC-4
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary dimension:** AI/LLM prompt injection and context isolation
- **Evidence:**
  - `app/src/main/java/com/campusfold/tracker/ai/AiService.kt:77, 179, 211-215`: creates one `Conversation` in `handleLoadModel` and reuses it across every `MSG_COMPLETE` request via `conv.sendMessageAsync(prompt)`.
  - `app/src/main/java/com/campusfold/tracker/ai/AiFallbackService.kt:132-151, 200-209, 234-246, 278-288, 319-328, 368-378`: feeds untrusted SMS, email, merchant, and account strings wrapped in `<untrusted_input>` tags to `LocalAiManager.completePrompt`.
  - `app/src/main/java/com/campusfold/tracker/ai/LocalAiManager.kt:349-396`: feeds live financial snapshot metrics (monthly spend, credit limit, category/vendor totals, friend balances) and user chat messages to the same engine and `Conversation`.
  - `app/src/main/java/com/campusfold/tracker/ai/AiService.kt:109, 211-215`: `maxTokens` is extracted and logged but never passed into `ConversationConfig` or `sendMessageAsync`.
- **Impact:** Although `AiFallbackService.sanitizePromptInput` escapes `<` and `>` and strips control characters, LLMs can still follow adversarial instructions placed inside SMS or email text. Sharing one `Conversation` allows an injection in one message to persist into later classification calls and user AI Coach turns, and exposes financial snapshot details inside the same context window used for untrusted parsing. Note that all inference is on-device with no network tool calls, so impact is limited to corrupted local parse outputs (capped at `MODEL_CONFIDENCE_CAP = 0.70f`) and manipulated Coach replies.
- **Minimal first fix:** Create a fresh `Conversation` per stateless extraction task in `AiService.kt` (closing it after each call) and keep a separate `Conversation` exclusively for AI Coach chat. Enforce or remove the unused `maxTokens` parameter.
- **Track:** Consumer release
- **Verification note:** Static (requires runtime verification against LiteRT-LM conversation creation latency)

### SEC-5: Unbounded `readBytes()` and `readText()` on user-picked statement, PDF, and backup files

- **ID:** SEC-5
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary dimension:** Resource exhaustion (memory DoS)
- **Evidence:**
  - `app/src/main/java/com/campusfold/tracker/statement/StatementFileReader.kt:48`: `openInputStream(uri)?.use { it.readBytes() }` reads the entire file into heap memory with no byte limit.
  - `app/src/main/java/com/campusfold/tracker/statement/PdfTextExtractor.kt:52`: `stream.readBytes()` buffers the entire PDF before passing it to `PDDocument.load(..., MemoryUsageSetting.setupTempFileOnly())` at lines 64-68, defeating temp-file memory bounds for the input buffer.
  - `app/src/main/java/com/campusfold/tracker/util/BackupManager.kt:259-263`: `reader.readText()` loads the entire backup JSON string into memory before `JSONObject(content)` parses it.
- **Impact:** Picking a very large or malformed file (or a crafted PDF/CSV) can throw `OutOfMemoryError` and crash the main app process.
- **Minimal first fix:** Add a capped stream reader helper (for example, 25 MB for statements/PDFs and 50 MB for JSON backups) that fails cleanly with a user-facing message before allocating the full buffer. For `PdfTextExtractor.extractText`, pass the input stream directly to `PDDocument.load` when possible.
- **Track:** Solo fix-first
- **Verification note:** Static

### SEC-6: Backup XML rules omit `sharedpref` exclusions for Keystore-wrapped key and AI prefs

- **ID:** SEC-6
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary dimension:** Android backup configuration
- **Evidence:**
  - `app/src/main/res/xml/backup_rules.xml:3-7` and `app/src/main/res/xml/data_extraction_rules.xml:4-16`: exclude `campus_fold_tracker.db` (`-wal`/`-shm`), `datastore/campus_fold_prefs.preferences_pb`, and `debug_logs/`.
  - `app/src/main/java/com/campusfold/tracker/data/AppDatabase.kt:617-632`: stores the Keystore-encrypted SQLCipher passphrase in `sharedpref` file `campus_fold_db_key_prefs.xml`.
  - `app/src/main/java/com/campusfold/tracker/ai/AiDiagnostics.kt:34` and `app/src/main/java/com/campusfold/tracker/ai/CrashLoopGuard.kt:126`: use `campusfold_diagnostics_prefs.xml` and `campusfold_ai_prefs.xml`.
- **Impact:** `android:allowBackup="false"` (`AndroidManifest.xml:18`) disables standard cloud backups, and `campus_fold_db_key_prefs.xml` only holds ciphertext tied to a non-exportable `AndroidKeyStore` key. Still, explicitly excluding those `sharedpref` entries prevents orphaned ciphertext and device-specific model paths from carrying over during Android 12+ device-to-device transfer.
- **Minimal first fix:** Add `<exclude domain="sharedpref" path="campus_fold_db_key_prefs.xml" />`, `campusfold_diagnostics_prefs.xml`, and `campusfold_ai_prefs.xml` to both `backup_rules.xml` and `data_extraction_rules.xml`.
- **Track:** Consumer release
- **Verification note:** Static

### SEC-7: Release build silently omits signing config when keystore env vars are missing

- **ID:** SEC-7
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary dimension:** Build and release integrity
- **Evidence:**
  - `app/build.gradle.kts:25-54`: `hasReleaseSigning` checks the four signing env vars, and `buildTypes.release` only assigns `signingConfig` inside `if (hasReleaseSigning)`.
- **Impact:** A misconfigured CI environment or missing secret silently produces an unsigned APK instead of failing the build.
- **Minimal first fix:** Fail the `release` build in CI when signing secrets are absent (or assert `hasReleaseSigning` when `System.getenv("CI") == "true"`).
- **Track:** Consumer release
- **Verification note:** Static

### SEC-8: Manual SAF model import skips SHA-256 pinning and file-type validation

- **ID:** SEC-8
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary dimension:** Supply chain and native code attack surface
- **Evidence:**
  - `app/src/main/java/com/campusfold/tracker/ai/LocalAiManager.kt:189-231`: copies any user-selected SAF URI into `filesDir/llm_models/` after sanitizing the filename (`cleanName`) and loads it into LiteRT-LM via `loadModelFromPath`.
  - `app/src/main/java/com/campusfold/tracker/ai/AiModelCatalog.kt:79-91`: `GEMMA3_1B` is gated on Hugging Face (`isGated = true`), so manual import is an intentional flow.
- **Impact:** A corrupted or tampered model file is passed straight to LiteRT-LM native code. Because `AiService` runs in an isolated, non-exported `:ai` process (`AndroidManifest.xml:59-62`), a native crash does not kill the main app, though native memory corruption within `:ai` remains possible if a user intentionally imports a malicious file.
- **Minimal first fix:** Validate `.litertlm` / `.task` extensions and compute SHA-256 during import; warn the user when the hash does not match a known entry in `AiModelCatalog`.
- **Track:** Accept & document
- **Verification note:** Static

### SEC-9: Transaction and budget notifications omit lockscreen privacy visibility

- **ID:** SEC-9
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary dimension:** Device privacy
- **Evidence:**
  - `app/src/main/java/com/campusfold/tracker/util/NotificationHelper.kt:69-78, 97-105, 146-154`: builds `IMPORTANCE_HIGH` notifications showing exact transaction amounts, merchant names, and categories without setting `.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)`.
- **Impact:** On devices configured to show notification content while locked, anyone near the phone can read recent spending amounts and merchants.
- **Minimal first fix:** Set `.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)` on all `NotificationCompat.Builder` calls in `NotificationHelper.kt` and optionally provide a redacted public version.
- **Track:** Consumer release
- **Verification note:** Static

### SEC-11: `AppPreferences.decryptPrefValue` falls back to legacy plaintext for non-token strings

- **ID:** SEC-11
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary dimension:** Storage hygiene
- **Evidence:**
  - `app/src/main/java/com/campusfold/tracker/data/pref/AppPreferences.kt:85-92`: returns the raw stored value when it lacks an `ENC:` or `PLAIN:` prefix. Used for `USER_NAME`, `GMAIL_SYNC_EMAIL`, `GMAIL_OAUTH_CLIENT_ID`, `GMAIL_PKCE_VERIFIER`, and `GMAIL_PKCE_STATE`.
  - High-sensitivity credentials (`GMAIL_SYNC_APP_PASSWORD`, `GMAIL_OAUTH_ACCESS_TOKEN`, `GMAIL_OAUTH_REFRESH_TOKEN`) bypass `decryptPrefValue` and fail closed (`AppPreferences.kt:208-212, 315-320, 443-475`).
- **Impact:** Legacy unencrypted values for email, name, or PKCE state remain readable if ever present from an older install before upgrade.
- **Minimal first fix:** On read, migrate any unprefixed legacy value into `ENC:` format once and remove the plaintext fallback after one major version.
- **Track:** Accept & document
- **Verification note:** Static

## Worth checking (needs confirmation)

### SEC-10: `XlsxReader` swallows XML parser feature errors with `runCatching`

- **ID:** SEC-10
- **Severity:** Minor (Hardening)
- **Confidence:** Needs confirmation
- **Primary dimension:** Untrusted XML parsing (XXE)
- **Evidence:**
  - `app/src/main/java/com/campusfold/tracker/statement/XlsxReader.kt:192-216`: rejects inputs containing ASCII `<!doctype` (case-insensitive) or wide/UTF-16 byte markers (`0xFE 0xFF`, `0xFF 0xFE`, or null bytes in the first 4,096 bytes), then wraps `SAXParserFactory.setFeature(...)` calls for `disallow-doctype-decl`, `external-general-entities`, and `external-parameter-entities` inside `runCatching { ... }`.
- **Impact:** If a device's `SAXParserFactory` implementation rejects one of those Apache/SAX feature URIs, `runCatching` silently continues and relies on the manual byte scan (`containsDoctype` / `isWideText`). Non-ASCII encodings outside UTF-16 (such as UTF-32) could theoretically bypass the null-byte check if the file exceeds 4,096 bytes before a null byte appears, though standard XML parsers on Android typically reject external entity resolution by default.
- **Minimal first fix:** Confirm on target Android API levels whether `disallow-doctype-decl` is supported, or fail closed if `external-general-entities` / `external-parameter-entities` cannot be disabled.
- **Track:** Accept & document
- **Verification note:** Requires runtime test on target Android API levels (26 to 35)

## Clean / verified-sound areas

- **SQLCipher key lifecycle (`AppDatabase.kt:617-635`, `KeystoreHelper.kt:34-43`):** Generates a 32-byte `SecureRandom` passphrase, encodes with `Base64.getUrlEncoder().withoutPadding()` (so no single quotes reach `ATTACH DATABASE ... KEY '$passphrase'` at `AppDatabase.kt:667`), encrypts with a 256-bit `AndroidKeyStore` AES-GCM key (`setRandomizedEncryptionRequired(true)`), and fails closed if encryption or decryption fails. Background `SmsReceiver` and `GmailNotificationListenerService` require lockscreen decryption, so omitting `setUserAuthenticationRequired(true)` is an expected design choice.
- **Manifest permissions and exported components (`AndroidManifest.xml:18-62`):** `allowBackup="false"`, `SmsReceiver` requires `android.permission.BROADCAST_SMS`, `GmailNotificationListenerService` requires `android.permission.BIND_NOTIFICATION_LISTENER_SERVICE`, and `AiService` is `exported="false"` in an isolated `android:process=":ai"`.
- **Credential storage (`AppPreferences.kt:208-212, 315-320, 443-475`):** Gmail app passwords and OAuth access/refresh tokens are encrypted via `KeystoreHelper.encrypt`, reject `PLAIN:` prefixes, and return `null` if decryption fails.
- **Model downloads (`ModelDownloader.kt:17-31, 44-49, 98-121, 182-190`):** Enforces HTTPS only, restricts hosts to `huggingface.co` / `.huggingface.co` / `hf.co` / `.hf.co`, sets `instanceFollowRedirects = false`, re-validates every redirect `Location`, rejects blank `pinnedSha256`, and verifies both file size and SHA-256 before moving `.tmp` to the target path.
- **AI diagnostics (`AiDiagnostics.kt:39-51, 72-104, 180-187, 253`):** Applies `scrubPii()` for emails, currency amounts, account/UPI references, and 8+ digit numbers before persisting encrypted diagnostic events and before sharing.
- **XLSX zip-bomb and row caps (`XlsxReader.kt:23-24, 30-43, 152-168, 224-235`):** Enforces a 32 MB shared uncompressed budget across XML entries, `MAX_ROWS = 20_000`, and `MAX_COLUMNS = 200`.
- **PDF password handling (`PdfTextExtractor.kt:37-76`, `StatementFileReader.kt:279-282`):** Holds PDF passwords strictly in memory for `PDDocument.load` and never logs or persists them.
- **Notification PendingIntents (`NotificationHelper.kt:48, 94, 143`):** Uses `PendingIntent.FLAG_IMMUTABLE` on all notifications.
- **Android log hygiene:** No `Log.*` call in `app/src/main/java` logs raw SMS bodies, email contents, app passwords, or OAuth tokens.

## Static-only / unverified items

- Runtime enforcement of `SAXParserFactory` XXE feature flags across Android API 26 to 35 (`XlsxReader.kt:197-199`).
- Actual LiteRT-LM native behavior when given a crafted `.litertlm` file or very large prompt inside `:ai` (`AiService.kt`).
- Whether `build.gradle.kts` R8/ProGuard release minification alters any runtime security checks.
- Dependency CVE status (`sqlcipher-android:4.6.1`, `pdfbox-android:2.0.27.0`, `opencsv:5.12.0`, `litertlm-android:0.16.1`), not scanned offline.
- Android 12+ device-to-device transfer behavior for excluded vs non-excluded `sharedpref` files.

## Files inspected

- `.github/workflows/build-apk.yml`
- `.gitignore`
- `app/build.gradle.kts`
- `app/proguard-rules.pro`
- `app/src/main/AndroidManifest.xml`
- `app/src/main/res/xml/backup_rules.xml`
- `app/src/main/res/xml/data_extraction_rules.xml`
- `app/src/main/java/com/campusfold/tracker/ai/AiDiagnostics.kt`
- `app/src/main/java/com/campusfold/tracker/ai/AiFallbackService.kt`
- `app/src/main/java/com/campusfold/tracker/ai/AiModelCatalog.kt`
- `app/src/main/java/com/campusfold/tracker/ai/AiService.kt`
- `app/src/main/java/com/campusfold/tracker/ai/CrashLoopGuard.kt`
- `app/src/main/java/com/campusfold/tracker/ai/LocalAiManager.kt`
- `app/src/main/java/com/campusfold/tracker/ai/ModelDownloader.kt`
- `app/src/main/java/com/campusfold/tracker/ai/RemoteAiEngine.kt`
- `app/src/main/java/com/campusfold/tracker/data/AppDatabase.kt`
- `app/src/main/java/com/campusfold/tracker/data/pref/AppPreferences.kt`
- `app/src/main/java/com/campusfold/tracker/receiver/SmsReceiver.kt`
- `app/src/main/java/com/campusfold/tracker/service/GmailNotificationExtractor.kt`
- `app/src/main/java/com/campusfold/tracker/service/GmailNotificationListenerService.kt`
- `app/src/main/java/com/campusfold/tracker/statement/PdfTextExtractor.kt`
- `app/src/main/java/com/campusfold/tracker/statement/StatementFileReader.kt`
- `app/src/main/java/com/campusfold/tracker/statement/StatementTableParser.kt`
- `app/src/main/java/com/campusfold/tracker/statement/XlsxReader.kt`
- `app/src/main/java/com/campusfold/tracker/ui/screens/DiagnosticsScreen.kt` (lines 290-330)
- `app/src/main/java/com/campusfold/tracker/ui/TransactionViewModel.kt` (lines 1390-1415)
- `app/src/main/java/com/campusfold/tracker/util/BackupManager.kt`
- `app/src/main/java/com/campusfold/tracker/util/DetailedIngestionLog.kt`
- `app/src/main/java/com/campusfold/tracker/util/InboxSmsScanner.kt` (lines 390-470)
- `app/src/main/java/com/campusfold/tracker/util/KeystoreHelper.kt`
- `app/src/main/java/com/campusfold/tracker/util/NotificationHelper.kt`
