# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [3.0.0] - 2026-12-29

### Breaking Changes
- **Clean-Slate Rebrand (`CampusFold` / `CampusFoldTracker` -> `Ferret`)**: Updated `rootProject.name` to `"Ferret"`, `applicationId` and `namespace` to `com.ferret.tracker`, `versionCode` to `300`, and `versionName` to `"3.0.0"`. Because the Android application ID changed, `v3.0.0` installs as a fresh app alongside prior `v2.x` installs; future `Ferret` `v3.x` releases install in-place.
- **New Encrypted Storage & Preferences Identifiers**: Moved local persistence to `ferret_tracker.db`, Android Keystore alias `FerretMasterKey`, DataStore `ferret_prefs`, SharedPreferences `ferret_db_key_prefs`, `ferret_ai_prefs`, and `ferret_diagnostics_prefs`, and notification channels `ferret_transactions` and `ferret_budget_alerts` (plus updated `backup_rules.xml` and `data_extraction_rules.xml` exclusions).
- **Ferret-Only Backup Format (`ferret-enc-v1`)**: `BackupManager` now exports `"app": "Ferret"` (version `4`) and encrypts with `ferret-enc-v1`. Legacy v1–v3 fields and prior CampusFold backup formats are intentionally rejected on import with explicit user-facing errors.

### Added
- **Ferret Visual Identity & Adaptive Icons**: Added the flat geometric ferret head silhouette (`#F59E0B` primary, `#D97706` accent, `#111318` background) in `assets/ferret-logo.svg`, `ic_ferret_mark.xml`, `ic_launcher_foreground.xml`, pure `#FFFFFFFF` `ic_launcher_monochrome.xml` (adaptive icon & status-bar monochrome), updated `colors.xml` and `mipmap-anydpi-v26` XMLs, and 20 regenerated mipmap WebP assets across `mdpi` through `xxxhdpi`.
- **Header & Notification Mark Integration**: Added the `20.dp` `ic_ferret_mark` emblem beside `"FERRET"` in `HomeScreen` and `OnboardingScreen`, and wired all 4 `.setSmallIcon(...)` calls in `NotificationHelper` to `R.drawable.ic_launcher_monochrome`.

### Changed
- **Package & Symbol Migration**: Moved Kotlin source, tests, and Room schemas (`4.json`–`8.json`) from `com.campusfold.tracker` to `com.ferret.tracker` via `git mv`, renaming `CampusFoldApplication` -> `FerretApplication`, `CampusFoldApp` -> `FerretApp`, `CampusSmsParser` -> `GeneralSmsParser`, and `CampusFoldTrackerTheme` / `CampusFoldColors` -> `FerretTheme` / `FerretColors` while keeping Emerald (`#10B981`) as the default seed swatch and preserving `:parser-core` untouched.
- **General-Purpose Personal Finance Copy Sweep**: Replaced campus-specific wording across onboarding, dashboard/analytics/settings/splits/rules screens, AI Coach prompts (`AiService`, `LocalAiManager`, `AiModelCatalog`), parsers, ingestion logs, and test fixtures with general-purpose personal expense tracking terminology.
- **CI, Documentation & Repository Rename (`bluntking/Ferret`)**: Updated `.github/workflows/build-apk.yml` (preserving SHA-pinned actions and release signing checks) to build and publish `Ferret-3.0.0.apk`, rewrote `README.md` for Ferret with the `assets/ferret-logo.svg` header and `v3.0.0` breaking-change notice, and updated repository links for `bluntking/Ferret`.

### Removed
- **Gemma 3 1B from AI Coach (`Qwen`-Only On-Device Lineup)**: Removed Gemma 3 1B (`GEMMA3_1B`) from `AiModelCatalog` and the `AiCoachSheet` model selector (clearing any previously saved Gemma model preference in `LocalAiManager`) so the app consistently offers Qwen 2.5 models only (`QWEN_1_5B` and `QWEN_0_5B`), matching onboarding.

## [2.5.0] - 2026-12-28

### Added
- **Incremental Architecture Seams (`AppContainer`, `TransactionRunner`, Advisor Interfaces)**: Added `CampusFoldApplication` + manual `AppContainer` dependency container, `TransactionRunner` (`RoomTransactionRunner` / `PassthroughTransactionRunner`) replacing 3 duplicated `hasOpenHelper` shims, and `MergeAdvisor` / `EntityFallbackAdvisor` interfaces decoupling `data.merge` and `data.resolver` from `ai.AiFallbackService`.
- **Room Database v8 (`MIGRATION_7_8` & `8.json`)**: Added `MIGRATION_7_8` normalizing legacy `accounts.bankKey` and `account_aliases.bankKey` values to lowercase canonical keys, deduplicating `categories` case-insensitively without dropping the table, adding `deletedNotSamePairsJson` and `survivingAliasesJson` snapshots to `merge_log`, adding 8 query/link indexes (`transactions.rawMessageHash`, `friendlyVendorName`, `linkedExpenseId`, `linkedIncomeId`, plus composite indexes on `split_items`, `review_items`, `rules`, and `merge_log`), dropping 2 redundant leftmost-prefix indexes, and committing Room-generated `8.json`.
- **Optional Passphrase-Encrypted Backups (`campusfold-enc-v1`)**: Added optional AES-256-GCM + PBKDF2WithHmacSHA256 (210,000 iterations) backup encryption in `BackupManager` and backup UI (`SettingsScreen` / `VendorsCategoriesScreen`), defaulting `includeRawSms` to `false` while allowing plaintext JSON with an explicit warning and preserving backwards compatibility for legacy plaintext restores.
- **Accessibility Semantics & Reduced Motion**: Added `rememberReducedMotion()` in `MotionPrimitives.kt` honoring OS `ANIMATOR_DURATION_SCALE == 0`, `HomeActivityHeatmap` accessible `Canvas` description and active-days summary, `heading()`, `Role.Button` / `Role.Tab` / `Role.RadioButton` / `selected` / `stateDescription` semantics across navigation, swatches, and expandable split rows, and new privacy/permission/accessibility strings in `strings.xml`.
- **Expanded Regression & Parser Test Suites**: Added unit tests for `BackupManager`, `PhonePePdfParser`, `XlsxReader`, `StatementTableParser`, `StatementDuplicateMatcher`, `RuleEngine`, `AiFallbackService`, `TransactionRepository` conflict/split invariants, and 12 previously untested `:parser-core` bank parsers (`AirtelPaymentsBankParser`, `CityUnionBankParser`, `DBSBankParser`, `IDBIBankParser`, `IndianOverseasBankParser`, `JioPaymentsBankParser`, `JKBankParser`, `LazyPayParser`, `OneCardParser`, `UnionBankParser`, `UtkarshBankParser`, `AMEXBankParser`).
- **Audit Resolution Tracking & Third-Party Notices**: Added the `## v2.5.0 Resolution Status` matrix in `docs/audit/README.md` covering all 98 raw / 93 unique findings (`93 Fixed in v2.5.0`, `5 Deferred to v2.6.0`) and added license notices for `sqlcipher-android`, `pdfbox-android` (FontBox/Bouncy Castle), `opencsv`, `litertlm-android`, `kotlinx-datetime`, and `kotlinx-coroutines` in `THIRD_PARTY_NOTICES.md`.

### Changed
- **Package Cycle Elimination**: Relocated `CurrencyUtils` to `core/money/`, `KeystoreHelper` to `data/security/`, `CampusSmsParser` and `AxisBankEmailParser` to `parser/` (documenting the `:parser-core` upstream sync boundary), `InboxSmsScanner` to `data/ingest/`, `BackupManager` to `data/backup/`, `BudgetAlertEvaluator` to `domain/budget/`, `IngestBatchContext` to `data/model/`, and pure log models/codecs to `DetailedIngestionLogModels.kt`; decoupled `NotificationHelper` from `MainActivity` and `AiCoachSheet` from `DiagnosticsScreen`.
- **WCAG 2.1 AA Contrast & AMOLED Wiring**: Updated `MaterialYouPalette.kt` and `Color.kt` so `textMuted`, light `primary` across elevated surfaces, and `credit_light`/`warning_light` achieve `>= 4.5:1` contrast across all 8 seed presets in light and dark modes; wired `isAmoledMode && darkTheme` in `Theme.kt`; enforced `>= 48.dp` touch targets on `IconButton`s, sender chips, and `FloatingPillBottomBar`; replaced fixed `.height(...)` with `.heightIn(min = ...)` and raised `9.sp`/`10.sp` labels to `>= 11.sp`.
- **Onboarding & Privacy Copy Alignment**: Split `POST_NOTIFICATIONS` from SMS permission requests, added Wi-Fi size guidance on AI model downloads, updated onboarding/settings copy to remove stale Gmail IMAP / OAuth / App Password claims, and corrected `README.md` to document local `NotificationListenerService` Gmail capture and `INTERNET` usage strictly for optional HuggingFace model downloads.
- **CI, Signing & Gradle Hardening**: Aligned `.github/workflows/build-apk.yml` to JDK 17, pinned all GitHub Actions to 40-character commit SHAs, added `timeout-minutes: 30`, per-ref `concurrency`, `set -o pipefail`, dynamic `versionName` extraction, `apksigner verify`, and `app/build.gradle.kts` fail-fast signing enforcement (`-PallowUnsignedRelease=true` required for unsigned builds).

### Security
- **`DetailedIngestionLog` Privacy & Crash-Log Hardening**: Switched `detailedDebugLoggingEnabled` to `false` by default with 24-hour auto-expiry (`detailedDebugLoggingExpiresAt`) and automatic log purge on expiry; redacted/hashed raw SMS, notification, and PDF snippets before disk writes; stripped raw payloads and scrubbed PII on all export/share paths (including legacy v2.4.0 lines); removed the 5 MB `cachedLines` in-memory cache; and isolated `recordErrorBlocking` to a lock-free `crash_log.jsonl`.
- **Isolated LiteRT-LM Conversations & SAF Model Validation**: Separated stateless extraction/classification `Conversation` instances (`temperature = 0.1`, enforced `maxTokens` and `< 256 KB` Binder payload guards) from the AI Coach conversation in `AiService`/`RemoteAiEngine`, and added `.litertlm`/`.task` extension + SHA-256 verification on manual SAF model imports in `LocalAiManager`.
- **Bounded File Readers, XML Hardening & Lockscreen Privacy**: Capped statement/PDF reads at 25 MB and backup reads at 50 MB, streamed PDFs via temp files (`MemoryUsageSetting.setupTempFileOnly()`), made `XlsxReader` fail closed on external XML entity features and wide UTF-32 streams, added `sharedpref` exclusions in `backup_rules.xml` and `data_extraction_rules.xml`, migrated legacy unprefixed `AppPreferences` strings to `ENC:` on access, set `VISIBILITY_PRIVATE` + redacted `setPublicVersion` on notifications, and removed shell secret interpolation / `$RUNNER_TEMP/release.jks` retention in CI.

### Fixed
- **Data Integrity, Migrations & Merge Undo**: Removed the destructive `DELETE FROM transactions` statement from `MIGRATION_5_6`; made `repairEncryptedUserVersionIfNeeded` fail fast instead of guessing `6`; guarded `insertedId <= 0L` in `TransactionRepository` (`addTransaction`, `autoCategorizeOrResolve`, `acceptReviewItem`); preserved opening anchors and `not_same_pairs` / `survivingAliasesJson` during `AccountMergeManager` merge and undo; replaced PK-colliding `reassignAliases` in `deleteAccountWithReassign`; clamped `SplitItemDao.recordPayment` and enforced `> 0L` / not-already-linked invariants on settlements and reimbursement unlinking; normalized DAO lookups to avoid `LOWER(...)` index defeat; fixed `hasDiscrepancy` for `₹0.00` balances; and batched `TransactionRepository` bulk updates.
- **Performance & Worker/Service Reliability**: Preloaded `StatementDuplicateMatcher.matchForAccount` with chunked DAO queries and O(1) `HashMap` lookups; eliminated N+1 pending balance queries in `MessageIngestor` (`getAllNetPendingBalancesSync`); removed detached `CoroutineScope` launches in `SmsScanWorker` / `InboxSmsScanner` and redundant second PDF extraction passes; added `Content-Range` checks, retries, and `.tmp` cleanup in `ModelDownloader`; added `AtomicBoolean` single-init guard in `LocalAiManager`; hoisted inline `Regex` constants; added `LazyColumn`/`LazyRow` `key =` lambdas; checked `detailedLoggingEnabled` before launching listener coroutines; moved logging outside `SmsReceiver` `ingestMutex`; fixed `CrashLoopGuard` `.commit()`; and reused `derivedAccountBalances` for `netBalanceOverview`.
- **Parsers, Statements, `RuleEngine` & AI Extraction**: Added global declined/failed filtering (`FinancialMessageSafety.hasExplicitFailure` across `BankParser`, `LazyPayParser`, `HDFCBankParser`, and `MessageExtractor`), fixed `PhonePePdfParser` `AMOUNT_PATTERN` and merchant filter, evaluated Axis/Kotak/SBI refund/reversal signals before card spend fallbacks, anchored investment and promo keywords, mapped `TRANSFER` cleanly and stopped forcing ambiguous dual-verb alerts to `CREDIT`, removed `StatementTableParser` whole-row direction scan and fixed UTF-16/Windows-1252/Cr-sign/footnote-number edge cases, stopped falling back to `System.currentTimeMillis()` in PDF parsers when timestamp extraction fails, tightened `CampusSmsParser` bank tokens and `AxisBankEmailParser` date timezone/account matching, added cross-account direction/amount guard and ±1 day fuzzy warnings in `StatementDuplicateMatcher`, fixed `RuleEngine` `AND`-before-`OR` precedence and numeric comparison, and enforced AI enum/amount/category validation (`TASK_SPECIAL_CASE`).
- **Build, Tests & Hygiene**: Restored genuine doc-sync assertions in `BankSamplesDocTest` and `SupportedBanksDocTest`, replaced verification-theater assertions in `BalanceRulesAndOnboardingTest` and `BudgetAlertEvaluatorTest` against production logic, removed `|| true` CI exit-code masking, removed duplicate `.gitignore` entries, and removed stale `AUDIT_REPORT.md` references.

### Removed
- **Dead Code & Stale Artifacts**: Removed unused `util/SmsParser.kt` wrapper, legacy `AppDatabase.vendorMappingDao()` alias, stale Gmail IMAP / OAuth / App Password claims from `README.md` and UI copy, and obsolete `AUDIT_REPORT.md`.

## [2.4.1] - 2026-12-27

### Fixed
- **Duplicate vendor rules:** Setting a learned or manual rule for the same condition and action field (case-insensitive) now updates the latest entry in place and removes older duplicates. Added automatic cleanup for existing duplicate rules on startup and after backup restore.
- **Cut-off action buttons in Statement Import:** Bounded the modal to screen height with system-bar and IME padding and split the dialog into a compact summary view (target account, start date filter on a single scrollable chip row, **Review transactions** entry, balance update toggle, and pinned Cancel/Import footer) plus a dedicated **Review transactions** sub-menu with All/New/Duplicates filter chips, Select all new/Clear all, and a flexible scrollable list with pinned Back/Done buttons.
- **Column mapping dialog height:** Applied the same dynamic screen-height bound to `ColumnMappingContent` so column mapping footer buttons stay visible on smaller screens.

## [2.4.0] - 2026-12-26

### Added
- **PennyWise AI Statement Parser Stack**: Ported `XlsxReader` (pure-Kotlin `.xlsx` reader with 32 MB zip-bomb cap, 20k row cap, and `date1904` detection), `StatementTableParser` (generic CSV/TSV/XLSX parsing via `com.opencsv:opencsv:5.12.0` with header/column auto-detection, interactive column-mapping UI in `StatementImportDialog`, and saved per-bank mappings in `AppPreferences`), `PdfTextExtractor`, `PdfParserFactory`, and 5 PDF parsers (`GPayPdfParser`, `PhonePePdfParser`, `PaytmPdfParser`, `SlicePdfParser`, `IciciBankPdfParser`) under AGPL-3.0 attribution. Legacy `.xls` files return a clear message prompting conversion to `.xlsx` or `.csv`.
- **Fresh `AxisBankPdfParser`**: Built a clean Axis Bank Savings/Current PDF parser that tolerates security footers mentioning `"Credit Card"`, handles optional leading `S.No.` columns, `dd-MMM-yy` and numeric date formats, trailing branch names / `SOL` codes, running-balance DR/CR inference, and dual `sortByPosition` extraction fallback.
- **Statement Parse Diagnostics & Error Export**: Logged every parse attempt (`SUCCESS`, `TABLE_DETECTED`, `PASSWORD_REQUIRED`, `UNSUPPORTED_FORMAT`, `ERROR`) to `DetailedIngestionLog` (file metadata, row counts, matched parser, header/snippet preview — never PDF passwords) and added a 1-tap **Export debug log** button in `StatementImportDialog` errors.

### Fixed
- **SMS Sync 49ms `runAttemptCount == 0` Failure (Samsung Android 17 / `sdkInt: 37`)**: Upgraded `androidx.work:work-runtime-ktx` from `2.9.1` to `2.12.0`, added WorkManager R8 keep rules (`ListenableWorker`, `CoroutineWorker`, `Worker`, `WorkerFactory`, and `com.campusfold.tracker.worker.**`) plus `WORKER_INIT` / `WORKER_STOPPED` lifecycle logging, consolidated hardened scanning logic into `InboxSmsScanner.scanInboxFromDate(...)`, and switched manual **Sync Now** / **Sync SMS from date** in `TransactionViewModel` to run directly in-process.

### Removed
- **Old Custom Statement Parsers**: Removed `AxisSavingsStatementParser`, `AxisCreditCardStatementParser`, `StatementNarrationHelper`, `CsvTokenizer`, `StatementParserRegistry`, `BankStatementParser`, and their legacy unit tests in favor of the PennyWise AI statement stack and fresh `AxisBankPdfParser`.

## [2.3.1] - 2026-12-25

### Fixed
- **Masked `"SMS scan failed: Unknown error"` Bug (`SmsScanWorker` & `TransactionViewModel`)**: `SmsScanWorker` previously wrote exception details under `"error"` without `PROGRESS_STATUS`, so `TransactionViewModel` discarded them and showed `"Unknown error"`. Added `KEY_ERROR_TYPE`, `KEY_ERROR_STEP`, and `KEY_ERROR_MESSAGE` alongside `PROGRESS_STATUS = "ERROR"`, and surfaced formatted errors via `SmsScanWorker.formatScanFailureMessage(...)` (`SMS scan failed [step]: ExceptionType — message`).
- **`SmsScanWorker` Resilience**: Wrapped the entire `doWork()` body (from DB/prefs/resolver setup and `insertScanHistory` onward) in a step-tracked `try/catch` covering `Throwable` (rethrowing `CancellationException`). Added `sortOrder = null` as a final query fallback after `date ASC, _id ASC` and `date ASC` for strict OEM SMS providers, isolated per-row cursor read errors so one malformed SMS is skipped instead of aborting the scan, and made `setProgress`, `updateScanHistory`, and `runAutoMergePass` non-fatal.

### Added
- **Holistic Lifecycle, Error & Stack-Trace Logging (`DetailedIngestionLog`)**: Extended `IngestionLogEntry` backwards-compatibly with `metadata` and bounded `stackTrace` (`MAX_STACK_TRACE_CHARS = 16_000`), added `SOURCE_WORKER`, `SOURCE_APP_ERROR`, `recordLifecycle`, `recordError`, and `recordErrorBlocking`, and included live runtime permission and notification listener states in the exported `.jsonl` header. Mirrored uncaught crashes from `AiDiagnostics`, logged WorkManager/statement/backup/export failures, added stack-trace capture in `GmailNotificationListenerService`, `SmsReceiver`, and `StatementImporter`, logged `SMS_SCAN_ENQUEUED` in `InboxSmsScanner`, and added an inline **Export debug log** button when an SMS scan fails in **Settings > Sync & Data**.
- **Unit Tests**: Added `SmsScanErrorFormatterTest` and extended `DetailedIngestionLogTest` for `stackTrace`/`metadata` round-tripping, backwards-compatible parsing of older JSONL lines, stack-trace truncation, and enriched export headers.

## [2.3.0] - 2026-12-25

### Added
- **Pure-Kotlin Material You Tonal Palette (`MaterialYouPalette.kt`)**: Added an HSL tonal palette generator (`buildTonalColorScheme`, `buildSemanticColors`, `parseHexColor`, `contrastRatio`) and `LocalCampusFoldColors` / `CampusFoldColors` semantic tokens for light and dark surfaces, text, outlines, income, expense, warning, transfer, and credit card bill roles. Safe hex parsing falls back to Emerald `#10B981` on malformed input.
- **Preset Seed Swatches & Appearance Controls**: Added 8 preset seed swatches in **Settings > Appearance** (Emerald `#10B981`, Teal `#06B6D4`, Ocean `#2563EB`, Amber `#D97706`, Coral `#E05A47`, Olive `#658354`, Rose `#C84B6B`, Slate `#4E6B8A`) backed by `SEED_COLOR_HEX` in `AppPreferences` and `TransactionRepository`, with `>= 48.dp` touch targets and Android <12 helper copy.
- **Cold-Start Light & Night Themes**: Added `res/values-night/themes.xml` (`#0E1311`) alongside light `res/values/themes.xml` (`#F7FAF8`) so cold start matches System Light/Dark with no black flash.
- **WCAG Contrast Tests (`MaterialYouPaletteTest.kt`)**: Added JVM unit tests checking `>= 4.5:1` WCAG contrast ratios across all 8 presets in both Dark and Light modes, malformed hex fallback, distinct hues, and Dark vs Light divergence.

### Changed
- **Material You (M3) Tonal Theming Across All 31 UI Files**: Migrated screens, components, sheets, and dialogs from hardcoded OLED dark colors to `MaterialTheme.colorScheme` and `CampusFoldColors`, using borderless tonal cards (`24–28.dp` hero/main tiles, `18–20.dp` rows and account cards, updated M3 `Shape.kt` radii). Kept existing charts, `SpendingGauge`, `AnimatedCurrencyText`, `HomeActivityHeatmap`, bank avatar brand colors, and motion primitives intact.
- **Dynamic Colors Default ON**: Enabled `DYNAMIC_COLOR` by default on Android 12+ (`dynamicDarkColorScheme` / `dynamicLightColorScheme`), removed the `Theme.kt` dark-surface override that clobbered wallpaper dynamic colors, and fell back to the active seed palette when dynamic colors are turned off or on Android 8–11.
- **`FloatingPillBottomBar` Palette Adaptation**: Preserved the existing 5-slot pill layout, geometry, expanding label, center `+` button, spring press, and scroll auto-hide, adapting only its colors to `surfaceContainerHigh`, `outlineVariant`, `primary`/`onPrimary`, `secondaryContainer`/`onSecondaryContainer`, and `onSurfaceVariant`.

### Fixed
- **Theme Mode Selector & Casing Mismatch**: Normalized `THEME_MODE` to uppercase (`"SYSTEM"`, `"DARK"`, `"LIGHT"`) across `AppPreferences`, `TransactionRepository`, `TransactionViewModel`, and `SettingsScreen`, replacing the broken lowercase `"dark"`/`"light"` checks and separate AMOLED chip with **System / Dark / Light** chips defaulting to **System**.

## [2.2.1] - 2026-12-25

### Added
- **Detailed Ingestion & Notification Debug Log (`DetailedIngestionLog`)**: Added a rolling local JSONL log (`filesDir/debug_logs/ingestion_log.jsonl`, capped at 500 entries / 5 MB, ON by default, excluded from `backup_rules.xml` and `data_extraction_rules.xml`). Captures verbatim raw notification extras (`title`, `titleBig`, `subText`, `text`, `bigText`, `summaryText`, `textLines`, `messages`, and metadata), parser outputs, entity resolution, dedup candidate checks, and final outcomes across Gmail notifications, realtime SMS, SMS scans (up to 50 ignored/skipped per run), and bank statement imports. Added a pause toggle (`DETAILED_DEBUG_LOGGING_ENABLED` in `AppPreferences`), live entry/size stats, one-tap **Export (.jsonl)**, **Share**, **Clear**, and expandable JSON preview in **Settings > Sync & Data** and **Diagnostics**.
- **Regression Tests**: Added unit tests covering Axis Bank disclaimer/counterparty parsing, cross-`Unassigned` bidirectional dedup, `forceRescan` SMS ingestion, and `DetailedIngestionLog` JSONL round-tripping, rolling trims, and export headers.

### Fixed
- **Duplicate Gmail Notifications & Spurious `"Unassigned Account"` Creation**: Skipped `FLAG_GROUP_SUMMARY` notifications in `GmailNotificationListenerService` when non-summary child notifications exist in the same `groupKey` (still logging raw extras as `SKIPPED_GROUP_SUMMARY`). Added `TransactionDao.findTransactionsByAmountInRange` and a widened ±15 minute cross-`Unassigned` check in `MessageIngestor` before entity resolution, handling both arrival orders (keeping the complete record when it arrives first, or upgrading the truncated row when it arrives first) while preserving distinct RRNs and distinct known accounts.
- **Axis Bank Legal Disclaimer Extracted as Vendor Name (`AxisBankEmailParser`)**: Scoped `UPI_INFO_PATTERN`, `UPI_REF_ONLY_PATTERN`, `TX_INFO_LINE_PATTERN`, `PAID_TO_PATTERN`, `RECEIVED_FROM_PATTERN`, and `DATE_TIME_PATTERN` strictly to `primaryBody` (excluding email footers). Tightened `PAID_TO_PATTERN`/`RECEIVED_FROM_PATTERN` to require colons on `Merchant:`, `To:`, `Sender(?: Name)?:`, and `From:`, expanded `removeBoilerplateAndFooter` cutoffs (including `CHAT WEB Support`, `Internet communications cannot be guaranteed`, `The sender does not accept liability`, `We maintain strict security standards`, `Do not click on Links from unknown`, `Copyright Axis Bank`, and `This email is confidential`), and added `isGarbageMerchant` to fall back to `"$detectedBank Debit"` / `"$detectedBank Credit"`.
- **Sync SMS from Date (`SyncFromDateDialog`, `SmsScanWorker`, `MessageIngestor`, `TransactionViewModel`)**: Removed the hardcoded `20 Oct 2026` default/chip, defaulted to Last 30 Days with a `Last 90 Days` shortcut chip, capped `DatePickerDialog` at today, and added a safe **"Re-check previously scanned SMS"** toggle (`forceRescan`, default ON) that bypasses `processed_messages` while deduplicating/enriching existing rows via `rawMessageHash` and avoiding duplicate `unparsed_messages`/`review_items`. Wired live WorkManager scan progress/status (without replaying stale completed scans on reopen), added `READ_SMS` permission checks in Settings, and hardened `ContentResolver.query` sort fallback and `CURSOR_NULL` handling without advancing `lastSmsSyncTimestamp`.

## [2.2.0] - 2026-12-23

### Added
- **On-Device Bank Statement Importer**: Added a **Bank Statement Import** card under **Settings > Sync & Data** backed by an extensible `BankStatementParser` interface and `StatementParserRegistry`, starting with Axis Bank Savings/Current and Credit Card statements in CSV, TSV, and PDF formats (including password-protected PDFs).
- **Offline PDF Parsing Dependency**: Added `com.tom-roush:pdfbox-android:2.0.27.0` (Apache 2.0) with `MemoryUsageSetting.setupTempFileOnly()` and ProGuard/R8 keep rules for fully offline parsing of unencrypted and encrypted PDFs.
- **Interactive Import Preview Dialog (`StatementImportDialog`)**: Includes an in-memory password prompt for encrypted PDFs, account auto-matching by last 4 digits with manual dropdown override, start date filter with quick range chips (`1st of Month`, `Last 30 Days`, `Last 90 Days`, `All Dates`), per-row checkboxes with Select All New / Clear All toggles, duplicate badges, and an unchecked-by-default option to update the account balance anchor from the statement closing balance (or total payment due for credit cards).
- **Statement Parsing, Dedup & Import Pipeline**: Added `CsvTokenizer`, `StatementNarrationHelper`, `AxisSavingsStatementParser`, `AxisCreditCardStatementParser`, `StatementFileReader`, `StatementDuplicateMatcher`, and `StatementImporter`, plus `TransactionSource.STATEMENT` (stored as `TEXT`, no Room schema migration required) and `TransactionDao.getTransactionsForAccountInRangeSync`. Uses `BigDecimal` to exact `Long` paise arithmetic, matches duplicates 1-to-1 (RRN/UPI ref first, then calendar day + account + amount + direction, then row fingerprint), and enriches existing transactions when a user keeps a duplicate row checked.
- **Gmail Listener Diagnostics & Catch-Up Scan**: Added `ListenerDiagnosticEvent` and a redacted 15-entry activity log (`GMAIL_LISTENER_DIAGNOSTICS_JSON` in `AppPreferences`), a 3-state live binding indicator (**Connected (Live)**, **Enabled — Reconnecting**, **Permission Needed** with Android 13–15 Restricted Settings guidance), a **Scan Active** button to process visible Gmail notifications on demand, and a live binding badge in `GmailSyncDialog`.
- **Unit Tests**: Added test coverage in `GmailNotificationExtractorTest`, `CsvTokenizerTest`, `AxisSavingsStatementParserTest`, `AxisCreditCardStatementParserTest`, and `StatementDuplicateMatcherTest`.

### Fixed
- **Gmail Notification Listener on Android 13–15 (`GmailNotificationExtractor` & `GmailNotificationListenerService`)**: Merged `title`, `subText`, `titleBig`, `text`, `bigText`, and `textLines` so subjects are no longer dropped when `EXTRA_BIG_TEXT` is present; handled `FLAG_GROUP_SUMMARY`, `InboxStyle` (`EXTRA_TEXT_LINES`), and `MessagingStyle` (`EXTRA_MESSAGES`) bundles per item; recognized Axis Bank display-name senders even when Gmail hides the full address; stabilized dedup keys and `sourceId` (`gmail_notif_<sha256Prefix>`) across notification updates; added `requestRebindIfEnabled` on `onResume()` to recover stale bindings after APK updates or restarts; and updated `gmailSyncStats` (including `filteredOut`).
- **Gmail Listener Alerts & Error Copy**: Fired `NotificationHelper.showTransactionNotification` for imported/enriched Gmail notification transactions (matching `SmsReceiver`, guarded for `POST_NOTIFICATIONS`), guarded `openSettings()` against `ActivityNotFoundException`, and clarified `LAST SYNC METRICS` error wording for non-network listener issues.
- **Android 15 Redaction Visibility**: Detected redacted notification placeholders (e.g. `"Sensitive notification content hidden"`) and recorded a `REDACTED` diagnostic event instead of silently dropping them.

### Removed
- **Stale App Password Warning Banner**: Removed the outdated `keystoreDecryptionFailed` warning banner from **Settings > Sync & Data**.

### Security
- **In-Memory PDF Passwords & Redacted Logs**: PDF passwords stay strictly in memory inside the import dialog and parse call and are never written to DataStore, Room, or logs. The Gmail listener diagnostic log stores only redacted metadata (timestamp, outcome tag, and short bank/reason tag) with no email bodies, amounts, or merchant names.

## [2.1.1] - 2026-12-07

### Fixed
- **SQLCipher Migration Startup Crash (`AppDatabase`)**: Fixed `migratePlaintextDbIfNeeded` so `sqlcipher_export` preserves `PRAGMA user_version` (and runs `PRAGMA wal_checkpoint(TRUNCATE)` via `rawQuery`), and added `repairEncryptedUserVersionIfNeeded` to self-heal already-encrypted `v2.1.0` databases stuck at `PRAGMA user_version = 0` so `v2.0.3` and `v2.1.0` upgrades complete `MIGRATION_6_7` cleanly without clearing app data.
- **SMS Sync & AI Lifecycle Stability**: Added `enqueueRealtimeFallbackWorker()` (`"sms_realtime_fallback"`, `ExistingWorkPolicy.APPEND_OR_REPLACE`) in `InboxSmsScanner` / `SmsReceiver` so incoming SMS no longer cancels active inbox scan jobs, and guarded `AiDiagnostics.init()` with an `AtomicBoolean` to prevent duplicate `UncaughtExceptionHandler` chaining.
- **Onboarding AI Model Picker (`OnboardingScreen`)**: Simplified onboarding AI model selection to Qwen 2.5 0.5B (`~547 MB`) only, removing Gemma 3 and Qwen 1.5B (`2.5 GB`) options.

## [2.1.0] - 2026-12-07

### Security
- **Encrypted Database & Preferences**: Migrated Room (`AppDatabase`) to SQLCipher (`4.6.1`) with an Android Keystore-backed 32-byte key and automatic in-place `sqlcipher_export` migration from legacy plaintext databases; encrypted sensitive DataStore keys (`USER_NAME`, `GMAIL_SYNC_EMAIL`, OAuth/PKCE state) via `KeystoreHelper`.
- **Fail-Closed Crypto & Model Downloads**: Removed plaintext `"PLAIN:"` and invalid-IV fallbacks in `KeystoreHelper`; enforced `https://` + HuggingFace host allowlist across all redirect hops and mandatory SHA-256 verification in `ModelDownloader`, with verified SHA-256 digests pinned for `QWEN_1_5B`, `QWEN_0_5B`, and `GEMMA3_1B`.
- **AI Prompt & Log Hardening**: Added prompt input sanitization and `<untrusted_input>` delimiters with a balanced JSON extractor in `AiFallbackService` / `LocalAiManager`; gated debug SMS logging and scrubbed PII from `AiDiagnostics`; fixed DataStore backup exclusion (`domain="file"`).
- **Release Signing & CI Hardening**: Removed committed keystore/passwords from the repository and git history, switched release signing to environment variables/GitHub Secrets, enabled R8 minification & resource shrinking (`isMinifyEnabled = true`, `isShrinkResources = true`), scoped GitHub Actions permissions to least privilege, and switched CI releases to signed `assembleRelease`.

### Fixed & Enhanced
- **Data & Transaction Integrity (Room v7)**: Added `MIGRATION_6_7` (category deduplication + unique index on `name`, `merge_log` surviving/alias snapshots, `transactions.isIncoming`); removed `fallbackToDestructiveMigrationOnDowngrade()`; replaced `OnConflictStrategy.REPLACE` on parent DAOs with `@Upsert`/`IGNORE`; removed non-transactional ingestion fallbacks and added `IngestBatchContext` rollback snapshotting; chunked bulk `IN` queries (>500 items); switched insights/budgets to `Long` paise arithmetic and dynamic month bounds; fixed `undoMerge`, `excessTx` `upiRef` clearing, and `AccountNormalizer` word boundaries.
- **AI & Runtime Lifecycle**: Removed `runBlocking` from `CrashLoopGuard` and used synchronous `.commit()` for crash-loop markers; synchronized `RemoteAiEngine.loadModel()` with `AtomicReference`, 60s timeout, and `CancellationException` propagation; guarded `AiService` inference/teardown with `lifecycleMutex`; serialized `SmsReceiver` ingestion with `ingestMutex` + 8.5s `goAsync()` timeout; switched `InboxSmsScanner` / `SmsScanWorker` to single-cursor streaming; fixed `GmailNotificationListenerService` LRU dedup & stats, `NotificationHelper` IDs, `RuleEngine` bounded regex cache, and `MainActivity` system dark-theme detection.
- **UI & Compose Reliability**: Fixed "Use bank balance" anchor fields (`AccountsScreen`), removed double-wrapped `ModalBottomSheet` (`CampusFoldApp`), keyed `TransactionDetailBottomSheet` state on `transaction.id`, replaced float `* 100` math with `CurrencyUtils.rupeesToPaise`, added double-tap submit locks & split bounds validation, and fixed Sunday week-offset calculation (`HomeSpendingTile`).
- **Multi-Bank `:parser-core` Engine**: Fixed `INCOME` vs `CREDIT` classification for deposits/refunds, removed early generic token matches, enforced `isNonTransactionMessage` / `SaudiTransactionMessageGuards` across 40+ parsers, fixed `CBEBankParser` debit amount extraction, added `Locale.ROOT` across all 173 parser files, fixed `BPCEParser` thousands separators, `CharlesSchwabParser` currency prefix ordering, `EverestBankParser` sender regex, zero-amount rejection, and `DiscoverCardParser` ReDoS.
- **Build & Test Suite**: Bumped `targetSdk = 35`; ran `:app` and `:parser-core` tests in CI; rewrote verification-theater `:app` tests against real `TransactionRepository` and `AppDatabase` migrations; added tests for `KeystoreHelper`, `ModelDownloader`, `DATA-8/11/13`, 9 previously untested Indian bank parsers, and `PARSE-5..10` regressions.

## [2.0.3] - 2026-10-30

### Fixed & Enhanced
- **Axis Bank Credit Email Ingestion as Income**:
  - **HTML-First Content Extraction (`MimeMessageDecoder`)**: When email HTML contains financial transactional markers (`amount credited`, `account number`, `transaction info`, `upi/`), it is prioritized over minimal or truncated plain-text bodies, preserving complete notification details.
  - **Early Income Classification (`AxisBankParser` & `BankParser`)**: Evaluates credit keywords (`amount credited`, `was credited`, `credited to your`) before debit and card spend keywords, preventing promotional footer text (e.g. "Make UPI spends rewarding with AXIS BANK RUPAY Credit Card") from misclassifying credit emails as credit card expenses.
  - **Merchant & Account Extraction**: Enhanced UPI P2A/P2M path pattern to accurately extract counterparty merchant names (e.g., `PRATOSH R`) and support `Account Number: XXNNNN`.
  - **Defensive Direction & Type Guard (`MessageExtractor` & `MessageIngestor`)**: Explicitly overrides any parser ambiguity to ensure `Direction.CREDIT` messages with credit phrasing are strictly saved as `TransactionType.INCOME`.
  - **Unit Tests**: Added test coverage in `TestAxisBankParser.kt` and `AxisBankEmailParserTest.kt` validating exact parsing of Axis Bank credit email notifications.
- **Responsive Scrolling Bars on Transactions Screen**:
  - **Auto-Hiding Top Bar**: The search, filter, and header bar in `TransactionsScreen` smoothly collapses on downward scroll and expands on upward scroll or when reaching the top of the list.
  - **Auto-Hiding Floating Pill Bottom Bar**: The floating navigation pill bar in `CampusFoldApp` slides down out of view when scrolling down through transactions and slides back in on upward scroll.
  - **Selection Mode Pinning**: Top app bar stays pinned whenever multi-select bulk actions are active.

## [2.0.2] - 2026-10-28

### Fixed & Enhanced
- **Gmail IMAP Sync & UID-Checkpoint Healing (TODO #7)**:
  - **Prevented `[Gmail]/All Mail` Poisoning**: Tracked `activeFolderIsInbox` so fallback UID lookups in `[Gmail]/All Mail` are never saved under `INBOX`'s UID checkpoint (`serverUidValidity`), eliminating silent sync freeze.
  - **Auto-Healing for Poisoned Checkpoints**: Automatically heals existing poisoned checkpoints on first run if `effectiveLastUid >= inboxUidNext`, resetting to start so poisoned folders resume syncing instantly.
  - **"Sync from date" Reliability**: Explicit start date syncs bypass UID checkpoint filtering and update the checkpoint via `maxOf(storedLastUid, chunkHighestUid)` so checkpoints never move backward.
  - **Unified Manual & Background Sync**: Routed manual "Sync Now" / "Sync from date" (`REPLACE`) and app-open auto-sync (`KEEP`) through `GmailScanWorker` with `NetworkType.CONNECTED` constraint and exponential backoff.
  - **Real-Time Step Diagnostics**: Live sync progress (`"Connecting..."`, `"Downloading N of M..."`, `"Saving..."`) streamed directly from WorkManager; recorded both "Last attempt" (with plain-English errors) and "Last successful sync" in Settings.
  - **Cold-Start Auto-Sync Race Fix**: Directly collected credentials and settings from DataStore, eliminating false early-exit. Fixed chip border preset typo in `GmailSyncDialog`.
- **Ignore Future-Debit Mandate & ASBA Notices (TODO #1 & TODO #3)**:
  - **Pre-Check Filter**: Automatically ignored future-debit mandate reminders (`will be debited`, `upcoming mandate set for`) before money movement logic can misclassify them as completed debits.
  - **IPO Application Notices Ignored**: Prevented ASBA / IPO UPI collect requests and fund blocking notices (e.g. NSEIL) from being falsely categorized as incoming `INCOME`.
- **Real DB Columns for Reimbursements & Normal Row Preservation (TODO #9 & TODO #11)**:
  - **Room Database Migration (`v5 -> v6`)**: Added `linkedExpenseId`, `linkedIncomeId`, `reimbursedOffsetPaise`, and `previousSharePaise` to `TransactionEntity`. Converted legacy bracketed tags and restored `SPLIT_SETTLEMENT` rows back to normal `TransactionType.INCOME` with original vendor names preserved.
  - **Uncorrupted Income & Spend**: Reimbursed income rows remain normal `INCOME` rows and are excluded from Total Income in `HomeSpendingTile`; personal share reductions are stored directly in `reimbursedOffsetPaise`.
  - **Split Ledger Accounting**: Filtered unsettled friend splits strictly by `direction = 'OWED_TO_ME'`, fixed net pending balance to signed accounting, preserved prior split item settlement states upon bill edits, and sanitized account references on debt repayments.
  - **Accurate Split Owed Metric**: Spending tile "Split Owed" now uses `netOverview.totalFriendsOweMePaise` directly rather than flawed gross minus true spend arithmetic.
- **`INVESTMENT` Transaction Type (TODO #3)**:
  - Full first-class support for `TransactionType.INVESTMENT` across database, parsers (`parser-core`, `MessageExtractor`, `CampusSmsParser`), and UI (badges, feed card with trending icon and purple styling, type selector chips, filter chips, and notifications). Excluded from budget alerts and monthly personal spend calculations.
- **Account Filtering & Tap-to-Filter (TODO #6)**:
  - Tap any account card on the Dashboard or Accounts screen to open `TransactionsScreen` pre-filtered to that account.
  - Added removable filter chip in `TransactionsScreen` with account display name.
- **Automatic Vendor Rule Backfill (TODO #2)**:
  - Adding, editing, renaming, or re-categorizing vendor mappings now backfills matching past unmapped/default transactions retroactively across the database.
- **Notification Privacy (TODO #12)**:
  - Stripped raw SMS bodies and payment modes from notifications; notifications now show clean, private `"$vendor · $category"` with amount and title.
- **UI & Layout Polish (TODO #8, #4, #10)**:
  - **Home Recent Transactions (TODO #8)**: Displays exactly the latest 5 transactions instead of 8.
  - **Rules & Budgets Screen (TODO #4)**: Added `.statusBarsPadding()`, fixed header title clipping and single-line "Sync & Data" button, lifted FAB above the bottom pill bar with navigation padding, and replaced truncated category chips with a horizontally scrollable picker.
  - **Map Reimbursement Dialog (TODO #10)**: Expanded candidate list container with breathing room and fixed bottom-clipping on the offset currency input field.
  - **Theme Switching & AI Coach**: Fixed case sensitivity in dark/light theme switching, and wired `totalCreditCardAvailable` into AI Coach sheet.
- **Onboarding AI Model Picker & Real Scan Progress (TODO #5)**:
  - Dynamic AI model picker during onboarding with choice of Qwen 2.5 1.5B or ultra-lightweight Qwen 2.5 0.5B (~547 MB), device RAM checks, "Recommended" badge, dynamic download button text, and prominent "Skip for now" option.
  - Replaced simulated fake delays with real-time WorkManager inbox scanning observation and progress reporting.

## [2.0.1] - 2026-10-24

### Fixed & Enhanced
- **Axis Bank Credit Email Direction & Type Synchronization**:
  - **Deterministic Primary Signal Parsing**: Primary direction is now strictly resolved in order of priority: Labelled field (`Amount Credited:` / `Amount Debited:`), then subject sentence (`was credited` / `was debited`), then body sentence. Boilerplate disclaimers and footers (e.g., dispute links with "was debited") are explicitly stripped before sentence evaluation.
  - **Single Source of Truth**: Both `Direction` and `TransactionType` are derived from the single primary signal, guaranteeing they can never disagree.
  - **Genuine Conflict Routing**: If labelled fields and subject sentences genuinely contradict each other, the message is safely routed to the Review Queue (`ExtractionResult.Unparsed`) rather than guessing.
  - **Deduplication Type Correction in MessageIngestor**: Re-syncing (such as "Sync from date" for 21 Oct 2026 on Axis ••2003) now corrects previously misclassified transactions whose direction was inverted, preserving user manual edits while re-aligning vendor names, share values, and triggering income settlements.
  - **Condition C Account Ownership Guard in checkOwnTransfer**: Opposite transactions with the same amount within a 10-minute window are now converted to `OWN_TRANSFER` ONLY if they belong to two distinct accounts owned by the user. A friend reimbursing an expense on the same account is preserved as `INCOME`.
- **Restored "Map to an Expense" (Reimbursement) & Duplicate Merging**:
  - **Callback Wire-Up**: Wired `onLinkIncomeToExpense` and `onMergeWithDuplicate` from `TransactionViewModel` through the outer `TransactionDetailBottomSheet` wrapper.
  - **Type-Safety Constraint**: Marked both callbacks non-nullable in the inner composable signature to prevent them from silently disappearing.
  - **Bidirectional Linking & Editable Offsets**: Supported mapping income to an expense and offsetting an expense with incoming transfers, with an editable offset amount, updating user shares and split balances.
  - **Unlink Option**: Added an "Unlink Reimbursement" action on linked rows that restores original expense shares, split item settlement states, and returns the income leg back to standard `TransactionType.INCOME`.
  - **Account Balance Accuracy**: Reimbursed income credited to bank accounts is accounted for in savings account derived balances, keeping Net Available Balance exact.

## [2.0.0] - 2026-10-24

### Fixed & Enhanced (v2.0.0 Release)
- **Gmail IMAP Sync Restoration**:
  - **OTP False-Positive Drop Resolved**: Emails with completed money movement (`debited`, `credited`, `spent`) are no longer falsely classified as OTPs due to security footer disclaimers ("never share OTP/password").
  - **Subject Field Propagation**: Added `subject` to `RawMessage` model and propagated email subject to `AxisBankEmailParser`.
  - **Axis Bank Alert Support**: Full parser support for Axis Bank debit and credit notifications (`alerts@axis.bank.in`, `UPI/P2M/<RRN>/<Merchant>`, `UPI/P2A/<RRN>/<Merchant>/<Bank>/Sent`), matching existing accounts without duplicates.
  - **Post-Commit UID Checkpoint Safety**: Checkpoint advances only for emails that are safely ingested, updated, or stored in the Review Queue.
  - **60-Second Sync Debounce**: Failed or empty sync runs no longer lock out subsequent sync attempts; auto-sync debounce set to 60 seconds.
  - **Keystore Decryption Failure Detection**: Detects if an Android Keystore key changed after an app update/reinstall and prevents sending raw ciphertext to IMAP, displaying a clear prompt in Settings > Sync & Data to re-enter the App Password.
  - **"Last sync" Panel in Settings**: Added real-time sync metrics panel under Settings > Sync & Data showing sync time, emails fetched, filtered out, parsed, sent to Review Queue, saved, and the last error in plain words.
- **UI Bug Fixes**:
  - **Manage Accounts Header**: Balanced title with flexible weight so "Manage Accounts" never collides with the Merge button; enlarged `+` button with a 20dp icon.
  - **Account Card Subtitles**: Removed duplicate "Axis Bank ••2003" subtitles, replacing them with clean account type labels ("Savings Account", "Credit Card").
  - **Credit Card Balance Squeezing**: Placed credit card balance and owed amounts on their own dedicated row, giving full card width to long names ("Punjab National Bank ••8598") so they are never truncated against "Owed: ₹0".
  - **Source Tag Accuracy**: Corrected "entered manually" tag condition to strictly require `anchorSet && balanceSource == MANUAL`.
  - **Theme Background Consistency**: Set `#0A0A0C` background across `themes.xml`, `Theme.kt`, and all screen containers in OLED dark mode.
  - **Splits Header & Clearer Icons**: Balanced "Friend Balances & Debts" header to prevent touching action buttons; replaced shopping cart icon with receipt icon (`Icons.Default.ReceiptLong`, 18dp) on "+ Friend Paid"; enlarged Add Friend icon (`Icons.Default.PersonAdd`, 20dp).
  - **Readable ₹0.00 Summary Values**: Made ₹0.00 values in Splits summary card readable using high-contrast text color rather than dim muted grey.
  - **Splits Content Layout**: Constrained empty state Box and LazyColumn with `weight(1f)` bounds to eliminate spurious scrollbar thumbs.
  - **Mathematically Centered Bottom Bar**: Flanked the center `+` button between two equal-weighted 50% sub-rows in `FloatingPillBottomBar`, ensuring the `+` button remains dead-centered on every screen regardless of which tab is expanded.

### Added
- **5-Slot Floating Navigation**: Refactored `FloatingPillBottomBar` to exactly five slots: Home, Analytics, Center Add (+), Splits, and Settings.
- **Pushed Screens Architecture**: Added dedicated pushed `TransactionsScreen` (with search, category/vendor drill-down, date grouping, bulk actions) and full `AccountsScreen`; pushed screens keep the bar visible with Home highlighted and respect navigation-bar bottom padding.
- **Full-Height Add Transaction Sheet**: Replaced the legacy dialog with a full-height sheet supporting Expense ("I paid" vs "A friend paid"), Income, CC Bill Payment, and Transfer with real account selections, backdating date/time pickers, and inline friend creation.
- **Friend-Paid Expenses & True Spend**: Expenses paid by a friend now record zero account debit, set `transactions.paidByPersonId`, count toward personal true spend, and create `OWED_BY_ME` debts in Room DB without inflating gross spending.
- **Bidirectional Splits & Repayments**: Top debt summary ("You owe ₹X" and "Owed to you ₹Y"), net balances per friend, expandable bills in both directions, "They paid me" (FIFO settlement), "I paid them" (account debit + FIFO repayment with excess-to-expense protection), and outgoing payment match suggestions.
- **Anchor-Based Net Available Balance Engine**: Derived account balance calculation (`anchor + credits - debits` for savings, `anchorOwed + debits - credits` for cards); Net Available Balance is strictly `savings - credit card owed`; CC bill transfers and internal transfers leave net unchanged; added "Auto-use bank-reported balances" setting and discrepancy hints.
- **Rebuilt Home Screen**: LazyColumn featuring 7 structured sections in order: Header (with non-interactive background sync indicator and AI Coach button), slim Needs-Attention strip, Net Balance Card, Total Spends tile (Month/Week toggle, period picker, True Spend gauge, Gross/Split breakdown), Recent Transactions tile (with "See All >"), My Accounts tile, and 14-week Activity Heatmap.
- **Edge-to-Edge Theme Integration**: Eliminated the white status bar bug via `enableEdgeToEdge()` in `MainActivity.kt` with app-theme aware `SystemBarStyle`, dark NoActionBar window background in `themes.xml`, and clean removal of deprecated window color assignments in `Theme.kt`.
- **Dedicated Settings Hub**: Replaced the overflowing 5-tab strip with clean navigation into pushed sub-screens: Sync & Data, Backup & Restore, Organize (Categories & Vendors, Review Queue with badge, Automation Rules), Accounts, AI Diagnostics, Appearance & Profile (Dark/Light/AMOLED, Dynamic Color, Display Name), and a guarded Danger Zone with typed "DELETE" confirmation for "Clear Transactions Only" vs "Reset Everything".
- **Enhanced Sync Engine**: Replaced rejected `LIMIT`/`OFFSET` SMS pagination with keyset cursor pagination; Gmail auto-sync on open with 60s debounce, 100-msg batch ingestion with post-commit UID checkpointing, FetchProfile prefetching, RBI domain filtering (`.bank.in`, `.fin.in`), and editable custom bank senders.
- **Database Migration 4 -> 5**: Automated migration adding anchor fields to accounts, `direction` to `split_items` and `pending_settlement_suggestions`, and `paidByPersonId` to `transactions`.
- **Vendor Auto-Persistence**: Fixed empty categories/vendors root cause by auto-persisting extracted vendors directly to Room DB on resolution.
- **Automated Unit Tests**: Comprehensive test suite covering Migration 4->5, Net Balance Engine, Friend-Paid & FIFO Repayment logic, Bank Email Filters, and Reset Data operations.

### Important Note Before Updating
- Export a full JSON backup from your settings before installing this update to preserve your financial data.
- Existing database balances and transactions automatically migrate to exact integer paise to permanently eliminate floating-point rounding errors.
- Database schema safely migrates from version 3 to version 4 with automatic data preservation.
- Legacy AI model download paths have been reset and quarantined to ensure safe compatibility with the new isolated engine.

### Added
- Isolated background AI engine running on a dedicated process so neural operations never crash the main application.
- Modern on-device AI options supporting Qwen 2.5 1.5B and Gemma 3 1B models via Google LiteRT-LM.
- Automatic account and vendor discovery during SMS inbox scanning and Gmail sync.
- Multi-bank parsing support covering dozens of Indian and international financial institutions powered by parser-core.
- Flexible transaction rules engine supporting custom conditions, learned vendor mappings, and automatic categorization.
- Smart duplicate-account auto-merge engine with confidence scoring, suggested duplicate resolution, and full one-tap undo.
- Comprehensive manual controls for transactions including bulk deletion, undo restore, recategorization, account reassignment, and transaction merging.
- Sticky user edits ensuring your manual overrides for categories, vendors, and accounts are never overwritten by automated parsers.
- Refreshed Home tab featuring live account balance cards, quick metric filters, and an interactive daily spending gauge.
- Step-by-step onboarding walkthrough to help you set up permissions, connect accounts, and configure initial preferences.
- Direct secure Gmail IMAP synchronization over SSL with folder and date-range selection.

### Changed
- Converted all monetary calculations and database storage from floating-point numbers to exact integer paise.
- Modernized user interface with a custom Fold Money aesthetic, true OLED dark backgrounds, and neon accent colors.
- Replaced traditional bottom navigation with a smooth floating pill bar for quick switching between core sections.
- Upgraded the AI chat coach to inject live account balances, top expense categories, and debt figures into conversational context.

### Removed
- Retained `GmailNotificationListenerService` as an optional real-time notification listener alongside direct, privacy-preserving Gmail IMAP sync.
- Removed hardcoded vendor tables in favor of dynamic in-memory and rule-based vendor matching.
- Removed legacy MediaPipe GenAI implementation to eliminate native memory leaks and cold-start freezes.

### Fixed
- Fixed SQLite database thread deadlocks by migrating all internal database calls to Room coroutine transactions.
- Eliminated quadratic N+1 query bottlenecks during SMS batch ingestion and duplicate account evaluation.
- Resolved Jetpack Compose recomposition lag by migrating all screen state collectors to lifecycle-aware observers.
- Fixed main-thread audio and UI hiccups by moving heavy chart aggregations and date filtering to background worker threads.
- Prevented SMS receiver timeout crashes by acquiring a partial wake lock and enforcing execution timeouts.

### Security
- Gmail app passwords are now securely encrypted at rest using the hardware-backed Android Keystore.
- All SMS and email parsing executes strictly on your physical device with zero remote server data transmission.
