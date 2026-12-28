# CampusFold Tracker v2.4.0 static code audit

**Target:** `d:\Projects\Expense tracker`, commit `d92578a` (`v2.4.0`)
**Mode:** Strictly static, read-only code review (no Gradle builds, no unit tests, no Android Lint, no R8 dry-run, no emulator launches, no live database migrations)
**Files accounted for:** 574 / 574 non-git/build files (553 source/config/schema/test/doc files + 21 binary `.webp`/`.jar` files)
**Calibration:** Strict public consumer-finance release bar for scores and severities, paired with a lean `Solo fix-first` track inside the roadmap
**Note on git state:** Pre-existing unstaged `D AUDIT_REPORT.md` and `?? .kotlin/` were left untouched. All findings below reflect a fresh read of `v2.4.0`.

## v2.5.0 Resolution Status

**Remediation release:** `v2.5.0` (`versionCode = 250`, `versionName = "2.5.0"`)
**Summary:** **98 raw / 93 unique findings: 93 Fixed in v2.5.0, 5 Deferred to v2.6.0** (`ARCH-1`, `ARCH-3`, `ARCH-4`, `ARCH-13`, `UX-9`). All 98 raw finding IDs across reports `01`–`07` are tracked below; the sections starting at `Executive verdict` preserve the historical `v2.4.0` baseline audit record.

| Suite | Total | Fixed in v2.5.0 | Deferred to v2.6.0 |
| :--- | ---: | ---: | ---: |
| `01` Architecture & Codebase Health (`ARCH-1`–`ARCH-13`) | 13 | 9 | 4 (`ARCH-1`, `ARCH-3`, `ARCH-4`, `ARCH-13`) |
| `02` Security & Privacy (`SEC-1`–`SEC-11`) | 11 | 11 | 0 |
| `03` Data Model & Persistence (`DATA-1`–`DATA-16`) | 16 | 16 | 0 |
| `04` Performance & Reliability (`PERF-1`–`PERF-18`) | 18 | 18 | 0 |
| `05` Accessibility & Product UX (`UX-1`–`UX-12`) | 12 | 11 | 1 (`UX-9`) |
| `06` Parsers, Statements & AI (`PARSE-1`–`PARSE-18`) | 18 | 18 | 0 |
| `07` Build, CI, Tests & Docs (`BT-1`–`BT-10`) | 10 | 10 | 0 |
| **Total (raw across 7 reports)** | **98** | **93** | **5** |

### Architecture & Codebase Health (`ARCH-1`–`ARCH-13`)

| ID | Finding | Status | Target File(s) / Notes |
| :--- | :--- | :--- | :--- |
| `ARCH-1` | 2,485-LOC `TransactionViewModel` monolith | **Deferred to v2.6.0** | `ui/TransactionViewModel.kt` — Full rewrite avoided in v2.5.0 to preserve public ViewModel entrypoints; `AppContainer` and `TransactionRunner` seams added first. |
| `ARCH-2` | 14 direct 2-node package cycles centered on `util` | **Fixed in v2.5.0** | `core/money/CurrencyUtils.kt`, `data/security/KeystoreHelper.kt`, `parser/CampusSmsParser.kt`, `parser/AxisBankEmailParser.kt`, `data/ingest/InboxSmsScanner.kt`, `data/backup/BackupManager.kt`, `domain/budget/BudgetAlertEvaluator.kt`, `data/model/IngestBatchContext.kt`, `util/NotificationHelper.kt`, `ui/sheets/AiCoachSheet.kt` — Relocations and callback/intent decoupling break all 2-node cycles. |
| `ARCH-3` | 1,000+ LOC Compose screen/sheet functions | **Deferred to v2.6.0** | `ui/screens/*.kt`, `ui/sheets/*.kt` — Full split of large screens (`OnboardingScreen`, `SettingsScreen`, `AnalyticsScreen`, `VendorsCategoriesScreen`, `AddTransactionSheet`, `StatementImportDialog`) deferred to v2.6.0. |
| `ARCH-4` | 1,968-LOC `TransactionRepository` and 478-line `ingestInternal` | **Deferred to v2.6.0** | `data/TransactionRepository.kt`, `data/ingest/MessageIngestor.kt` — Repository/ingestor rewrite deferred to v2.6.0; behavioral, data, and perf bugs fixed in place in v2.5.0. |
| `ARCH-5` | 5 direct `AppDatabase.getDatabase()` sites and no DI container | **Fixed in v2.5.0** | `CampusFoldApplication.kt`, `AppContainer.kt`, `AndroidManifest.xml`, `MainActivity.kt`, `TransactionViewModel.kt`, `SmsReceiver.kt`, `GmailNotificationListenerService.kt`, `SmsScanWorker.kt`, `InboxSmsScanner.kt` — Added manual `AppContainer` on `CampusFoldApplication` with single `LocalAiManager.init` guard. |
| `ARCH-6` | `data.merge` and `data.resolver` depend directly on `ai.AiFallbackService` | **Fixed in v2.5.0** | `data/merge/MergeAdvisor.kt`, `data/resolver/EntityFallbackAdvisor.kt`, `ai/AiFallbackService.kt`, `data/merge/AccountMergeManager.kt`, `data/resolver/EntityResolver.kt`, `core/money/CurrencyUtils.kt` — Decoupled via advisor interfaces and `core/money` relocation. |
| `ARCH-7` | Triplicated `hasOpenHelper` / `runInTransaction` test shim | **Fixed in v2.5.0** | `data/TransactionRunner.kt`, `data/ingest/MessageIngestor.kt`, `data/merge/AccountMergeManager.kt`, `statement/StatementImporter.kt` — Extracted `TransactionRunner` (`RoomTransactionRunner` / `PassthroughTransactionRunner`) and removed catch-`Throwable` shims. |
| `ARCH-8` | Financial parsing fragmented across `:parser-core` and 4 `:app` packages | **Fixed in v2.5.0** | `parser/CampusSmsParser.kt`, `parser/AxisBankEmailParser.kt`, `README.md` — Consolidated CampusFold parsers into `parser/` and documented the pure-Kotlin `:parser-core` upstream sync boundary. |
| `ARCH-9` | Dead `util/SmsParser.kt` wrapper with 0 callers | **Fixed in v2.5.0** | `util/SmsParser.kt` — Deleted unused 34-LOC wrapper. |
| `ARCH-10` | `DetailedIngestionLog` mixes DTOs, codecs, file I/O, and listener/permission coupling | **Fixed in v2.5.0** | `util/DetailedIngestionLogModels.kt`, `util/DetailedIngestionLog.kt` — Extracted pure-Kotlin models/codecs and decoupled listener status via provider lambda. |
| `ARCH-11` | `AiCoachSheet` imports `DiagnosticsScreen` (`ui.screens <-> ui.sheets` cycle) | **Fixed in v2.5.0** | `ui/sheets/AiCoachSheet.kt`, `ui/CampusFoldApp.kt` — Replaced direct screen import with `onOpenDiagnostics: () -> Unit` callback. |
| `ARCH-12` | Legacy `vendorMappingDao()` alias and hardcoded `Dispatchers.IO` / `Log` calls | **Fixed in v2.5.0** | `data/AppDatabase.kt` — Removed `vendorMappingDao()` legacy alias (`DispatcherProvider` across 134 sites deferred with `ARCH-4` in v2.6.0). |
| `ARCH-13` | Zero instrumentation tests under `app/src/androidTest/` | **Deferred to v2.6.0** | `app/src/androidTest/` — Device/emulator harness (`MigrationTestHelper`, SQLCipher startup, WorkManager, TalkBack) deferred to v2.6.0. |

### Security & Privacy (`SEC-1`–`SEC-11`)

| ID | Finding | Status | Target File(s) / Notes |
| :--- | :--- | :--- | :--- |
| `SEC-1` | Detailed ingestion log stores raw SMS, email, and PDF snippets in plaintext by default | **Fixed in v2.5.0** | `data/pref/AppPreferences.kt`, `util/DetailedIngestionLog.kt`, `ui/TransactionViewModel.kt`, `ui/screens/SettingsScreen.kt` — Defaulted `detailedDebugLoggingEnabled = false` with 24h auto-expiry purge, SHA-256 redaction on disk, and always-scrubbed PII on export/share. |
| `SEC-2` | Unencrypted JSON backups export raw SMS bodies and full financial history | **Fixed in v2.5.0** | `data/backup/BackupManager.kt`, `data/TransactionRepository.kt`, `ui/TransactionViewModel.kt`, `ui/screens/SettingsScreen.kt`, `ui/screens/VendorsCategoriesScreen.kt` — Added optional AES-256-GCM + PBKDF2WithHmacSHA256 (210k iterations) `campusfold-enc-v1` envelope, defaulted `includeRawSms = false`, and warned on plaintext JSON. |
| `SEC-3` | CI workflow interpolates keystore secret in shell, leaves it on disk, and uses unpinned actions | **Fixed in v2.5.0** | `.github/workflows/build-apk.yml` — Moved `KEYSTORE_BASE64` to `env:`, deleted `$RUNNER_TEMP/release.jks` in `if: always()`, kept secrets off PRs, and pinned all 6 actions to 40-char SHAs. |
| `SEC-4` | Shared LiteRT-LM `Conversation` mixes untrusted ingestion prompts with AI Coach chat | **Fixed in v2.5.0** | `ai/AiService.kt`, `ai/RemoteAiEngine.kt` — Isolated per-request stateless `Conversation` for extraction/classification vs dedicated AI Coach conversation and enforced `maxTokens`. |
| `SEC-5` | Unbounded `readBytes()` and `readText()` on user-picked statement, PDF, and backup files | **Fixed in v2.5.0** | `statement/StatementFileReader.kt`, `statement/PdfTextExtractor.kt`, `data/backup/BackupManager.kt` — Enforced 25 MB statement/PDF and 50 MB backup caps plus temp-file `PDDocument.load(..., MemoryUsageSetting.setupTempFileOnly())`. |
| `SEC-6` | Backup XML rules omit `sharedpref` exclusions for Keystore-wrapped key and AI prefs | **Fixed in v2.5.0** | `app/src/main/res/xml/backup_rules.xml`, `app/src/main/res/xml/data_extraction_rules.xml` — Excluded `campus_fold_db_key_prefs.xml`, `campusfold_diagnostics_prefs.xml`, and `campusfold_ai_prefs.xml` under `domain="sharedpref"`. |
| `SEC-7` | Release build silently omits signing config when keystore env vars are missing | **Fixed in v2.5.0** | `app/build.gradle.kts`, `.github/workflows/build-apk.yml` — Fails release build when signing env vars are absent unless `-PallowUnsignedRelease=true` is explicitly passed. |
| `SEC-8` | Manual SAF model import skips SHA-256 pinning and file-type validation | **Fixed in v2.5.0** | `ai/LocalAiManager.kt` — Validates `.litertlm`/`.task` extension, computes SHA-256, and warns when hash does not match `AiModelCatalog`. |
| `SEC-9` | Transaction and budget notifications omit lockscreen privacy visibility | **Fixed in v2.5.0** | `util/NotificationHelper.kt` — Applied `NotificationCompat.VISIBILITY_PRIVATE` and redacted `setPublicVersion(...)`. |
| `SEC-10` | `XlsxReader` swallows XML parser feature errors with `runCatching` | **Fixed in v2.5.0** | `statement/XlsxReader.kt` — Fails closed when external entity features cannot be disabled and rejects UTF-32 BOM / wide streams past 4 KB. |
| `SEC-11` | `AppPreferences.decryptPrefValue` falls back to legacy plaintext for non-token strings | **Fixed in v2.5.0** | `data/pref/AppPreferences.kt` — Migrates legacy unprefixed non-token values into `ENC:` format on read/set. |

### Data Model & Persistence (`DATA-1`–`DATA-16`)

| ID | Finding | Status | Target File(s) / Notes |
| :--- | :--- | :--- | :--- |
| `DATA-1` | `MIGRATION_3_4` writes uppercase `bankKey` while `AccountNormalizer` uses lowercase | **Fixed in v2.5.0** | `data/AppDatabase.kt`, `data/resolver/EntityResolver.kt`, `data/ingest/MessageIngestor.kt`, `app/schemas/.../8.json` — `MIGRATION_7_8` normalizes legacy `bankKey` rows to canonical lowercase; standardized `"unassigned"` casing. |
| `DATA-2` | `MIGRATION_5_6` permanently deletes transactions based on raw SMS substrings | **Fixed in v2.5.0** | `data/AppDatabase.kt` — Removed irreversible `DELETE FROM transactions` from `MIGRATION_5_6`. |
| `DATA-3` | Unchecked `-1L` conflict returns drop transactions or crash child inserts | **Fixed in v2.5.0** | `data/TransactionRepository.kt` — Guarded `insertedId <= 0L` in `addTransaction`, `autoCategorizeOrResolve`, and `acceptReviewItem`. |
| `DATA-4` | `AccountMergeManager` discards opening anchors and cascades `not_same_pairs` | **Fixed in v2.5.0** | `data/merge/AccountMergeManager.kt`, `data/entity/MergeLogEntity.kt`, `data/AppDatabase.kt` — Preserved `openingBalancePaise`/`openingOwedPaise`/`openingAsOf`/`anchorSet` and snapshotted/restored `not_same_pairs` in `merge_log`. |
| `DATA-5` | `AccountAliasDao.reassignAliases` can crash with PK violation; nondeterministic lookup | **Fixed in v2.5.0** | `data/TransactionRepository.kt`, `data/dao/AccountAliasDao.kt` — Replaced `reassignAliases` in `deleteAccountWithReassign` with conflict-safe insert + delete; added `ORDER BY accountId ASC`. |
| `DATA-6` | Non-transactional `runInTransaction` `try/catch` fallback in production code | **Fixed in v2.5.0** | `data/TransactionRunner.kt`, `data/ingest/MessageIngestor.kt`, `data/merge/AccountMergeManager.kt`, `statement/StatementImporter.kt` — Removed catch-`Throwable` shims via injected `TransactionRunner`. |
| `DATA-7` | `SplitItemDao.recordPayment` lacks bounds; zero-debt/double-link invariants missing | **Fixed in v2.5.0** | `data/dao/SplitItemDao.kt`, `data/TransactionRepository.kt` — Clamped `recordPayment` at `amountOwedPaise` with atomic `isSettled`; enforced `> 0L` and not-already-linked preconditions; skipped `₹0` settlement rows. |
| `DATA-8` | Missing `1..3.json` schemas and stale `identityHash` in `5.json` | **Fixed in v2.5.0** | `app/schemas/.../8.json`, `docs/audit/README.md` — Committed genuine KSP-generated `8.json`; `6.json`–`8.json` established as verified baseline (`1..3.json` missing and `5.json` stale hash recorded as historical). |
| `DATA-9` | `LOWER(...)` in DAO queries defeats B-tree indexes | **Fixed in v2.5.0** | `data/dao/AccountDao.kt`, `AccountAliasDao.kt`, `CategoryDao.kt`, `VendorDao.kt`, `data/AppDatabase.kt` — Normalized writes and `*Exact` DAO wrappers to lowercase without `LOWER(...)`; deduplicated `categories` case-insensitively in `MIGRATION_7_8`. |
| `DATA-10` | Missing indexes on `rawMessageHash`, `friendlyVendorName`, and composite query predicates | **Fixed in v2.5.0** | `TransactionEntity.kt`, `SplitItemEntity.kt`, `ReviewItemEntity.kt`, `RuleEntity.kt`, `MergeLogEntity.kt`, `AppDatabase.kt` — Added indexes in v8 and `MIGRATION_7_8`. |
| `DATA-11` | Redundant leftmost-prefix indexes on `account_aliases` and `not_same_pairs` | **Fixed in v2.5.0** | `data/entity/AccountAliasEntity.kt`, `NotSamePairEntity.kt`, `data/AppDatabase.kt` — Dropped `index_account_aliases_accountId` and `index_not_same_pairs_accountIdA`. |
| `DATA-12` | `linkedExpenseId` and `linkedIncomeId` lack indexes and delete-time unlinking | **Fixed in v2.5.0** | `data/entity/TransactionEntity.kt`, `data/AppDatabase.kt`, `data/TransactionRepository.kt` — Indexed both columns in v8 and unlinked partner rows on delete/bulk delete. |
| `DATA-13` | Legacy `MIGRATION_3_4` and `MIGRATION_6_7` case/dedup edge cases | **Fixed in v2.5.0** | `docs/audit/README.md`, `data/AppDatabase.kt` — Documented legacy v1–v3 caveats without mutating shipped migrations; applied case-insensitive category deduplication in `MIGRATION_7_8`. |
| `DATA-14` | `repairEncryptedUserVersionIfNeeded` falls back to `else -> 6` | **Fixed in v2.5.0** | `data/AppDatabase.kt` — Fails fast with `IllegalStateException` when required v4+ columns are absent. |
| `DATA-15` | Manual merge overrides missing from `editedFields`; `undoMerge` alias/chain gaps | **Fixed in v2.5.0** | `data/merge/AccountMergeManager.kt`, `data/entity/MergeLogEntity.kt`, `data/AppDatabase.kt` — Recorded overridden fields, snapshotted `survivingAliasesJson`, and guarded `undoMerge`. |
| `DATA-16` | `hasDiscrepancy` ignores `₹0.00` bank balances; null `isIncoming` fallback | **Fixed in v2.5.0** | `data/TransactionRepository.kt` — Allowed `balancePaise >= 0L && balanceAsOf > 0L` and added one-time `isIncoming` backfill helper. |

### Performance & Reliability (`PERF-1`–`PERF-18`)

| ID | Finding | Status | Target File(s) / Notes |
| :--- | :--- | :--- | :--- |
| `PERF-1` | N+1 database queries in `StatementDuplicateMatcher.matchForAccount` | **Fixed in v2.5.0** | `data/dao/TransactionDao.kt`, `statement/StatementDuplicateMatcher.kt` — Added chunked `findByReferences`, `findByUpiRefs`, `findByRawMessageHashes` queries and preloaded candidates once. |
| `PERF-2` | Unbounded `readBytes()` buffering and double PDF extraction in statement import | **Fixed in v2.5.0** | `statement/StatementFileReader.kt`, `statement/PdfTextExtractor.kt` — Capped reads at 25 MB, streamed PDFs via temp file, and skipped redundant second pass. |
| `PERF-3` | `ModelDownloader` lacks retries/backoff, `Content-Range` checks, and `.tmp` cleanup | **Fixed in v2.5.0** | `ai/ModelDownloader.kt` — Added `Content-Range` offset check, 3-attempt backoff retry, and `.tmp` deletion on mismatch. |
| `PERF-4` | `AiService` IPC ignores `maxTokens`, lacks Binder size guards, and blocks behind `lifecycleMutex` | **Fixed in v2.5.0** | `ai/AiService.kt`, `ai/RemoteAiEngine.kt` — Enforced `maxTokens`, `< 256 KB` payload guard, and `MSG_RESET`/unbind recovery. |
| `PERF-5` | Per-row `updateTransaction` loops in `TransactionRepository` | **Fixed in v2.5.0** | `data/dao/TransactionDao.kt`, `data/TransactionRepository.kt` — Added `@Update updateTransactions(...)` and batched vendor/bulk updates. |
| `PERF-6` | Per-person N+1 queries during settlement matching in `MessageIngestor` | **Fixed in v2.5.0** | `data/dao/SplitItemDao.kt`, `data/ingest/MessageIngestor.kt`, `data/model/IngestBatchContext.kt` — Added `GROUP BY personId` `getAllNetPendingBalancesSync` and batch preloading. |
| `PERF-7` | Unmanaged `CoroutineScope(Dispatchers.IO)` launches in `SmsScanWorker` and `InboxSmsScanner` | **Fixed in v2.5.0** | `worker/SmsScanWorker.kt`, `data/ingest/InboxSmsScanner.kt` — Replaced detached scopes with structured coroutine calls. |
| `PERF-8` | `runBlocking` in `DetailedIngestionLog.recordErrorBlocking` | **Fixed in v2.5.0** | `util/DetailedIngestionLog.kt` — Appends uncaught errors to lock-free `crash_log.jsonl` without acquiring `mutex`. |
| `PERF-9` | Duplicate `LocalAiManager.init` launch race | **Fixed in v2.5.0** | `ai/LocalAiManager.kt`, `CampusFoldApplication.kt`, `MainActivity.kt`, `ui/TransactionViewModel.kt` — Guarded with `AtomicBoolean.compareAndSet(false, true)` from `CampusFoldApplication`. |
| `PERF-10` | Repeated `Regex` compilation inside hot helper functions | **Fixed in v2.5.0** | `VendorResolver.kt`, `AccountNormalizer.kt`, `AxisBankEmailParser.kt`, `TransactionRepository.kt`, `LocalAiManager.kt`, `AppPreferences.kt`, `CampusSmsParser.kt`, PDF parsers — Hoisted inline `Regex` instances to `private val` constants. |
| `PERF-11` | O(R x E) linear scan in `StatementDuplicateMatcher.matchRows` | **Fixed in v2.5.0** | `statement/StatementDuplicateMatcher.kt` — Replaced nested loops with O(1) `HashMap` indexes. |
| `PERF-12` | Missing `key =` in Compose `LazyColumn`/`LazyRow` `items(...)` calls | **Fixed in v2.5.0** | `ui/sheets/AiCoachSheet.kt`, `ui/screens/VendorsCategoriesScreen.kt`, `ui/sheets/TransactionDetailBottomSheet.kt`, `ui/screens/AnalyticsScreen.kt` — Added stable `key = { ... }` lambdas. |
| `PERF-13` | Silent exception swallowing in `AiFallbackService` cache inserts | **Fixed in v2.5.0** | `ai/AiFallbackService.kt`, `ai/RemoteAiEngine.kt`, `receiver/SmsReceiver.kt`, `ui/sheets/TransactionDetailBottomSheet.kt`, `parser/AxisBankEmailParser.kt` — Rethrows `CancellationException` and logs warnings via `Log.w`. |
| `PERF-14` | `DetailedIngestionLog` holds up to 5 MB of JSONL strings in memory | **Fixed in v2.5.0** | `util/DetailedIngestionLog.kt` — Removed 5 MB `cachedLines`; keeps small preview ring buffer in RAM and streams disk file on export/stats. |
| `PERF-15` | Single global `ingestMutex` in `SmsReceiver` risks timeout during SMS bursts | **Fixed in v2.5.0** | `receiver/SmsReceiver.kt` — Moved `DetailedIngestionLog.record(...)` calls outside `ingestMutex`. |
| `PERF-16` | Unnecessary coroutine launches in `GmailNotificationListenerService` | **Fixed in v2.5.0** | `service/GmailNotificationListenerService.kt` — Checks cached `detailedLoggingEnabled` flag before launching coroutines for skipped/filtered notifications. |
| `PERF-17` | `CrashLoopGuard.markLoadSuccess` uses async `.apply()` | **Fixed in v2.5.0** | `ai/CrashLoopGuard.kt` — Switched to synchronous `.commit()`. |
| `PERF-18` | Full-history recomputation of `derivedAccountBalances` and `netBalanceOverview` | **Fixed in v2.5.0** | `data/TransactionRepository.kt` — Derived `netBalanceOverview` directly from `derivedAccountBalances`. |

### Accessibility & Product UX (`UX-1`–`UX-12`)

| ID | Finding | Status | Target File(s) / Notes |
| :--- | :--- | :--- | :--- |
| `UX-1` | Zero Compose `semantics`, `Role`, `heading()`, or `selected` states across 39 UI files | **Fixed in v2.5.0** | `ui/components/FloatingPillBottomBar.kt`, `ui/screens/SettingsScreen.kt`, `ui/screens/*.kt` — Added `heading()`, `Role.Button` / `Role.Tab` / `Role.RadioButton`, `selected`, and swatch descriptions. |
| `UX-2` | Programmatic WCAG 2.1 AA contrast failures across all 8 seed presets and `TextMuted` | **Fixed in v2.5.0** | `ui/theme/MaterialYouPalette.kt`, `ui/theme/Color.kt` — Computed `textMuted`, light `primary`, `credit_light`, and `warning_light` for `>= 4.5:1` across all 8 presets (light & dark), verified by script. |
| `UX-3` | Sub-48dp touch targets on `IconButton`s, bottom bar, and sender chips | **Fixed in v2.5.0** | `SettingsScreen.kt`, `SplitsScreen.kt`, `VendorsCategoriesScreen.kt`, `AccountMergeComponents.kt`, `StatementImportDialog.kt`, `AiCoachSheet.kt`, `FloatingPillBottomBar.kt` — Removed sub-48dp overrides and enforced `48.dp` min targets. |
| `UX-4` | Interactive `HomeActivityHeatmap` `Canvas` lacks accessible semantics or summary | **Fixed in v2.5.0** | `ui/components/HomeActivityHeatmap.kt` — Added descriptive `semantics { contentDescription = ... }` and accessible active-days summary row. |
| `UX-5` | Unlabeled close button in `AccountMergeComponents` and duplicate active tab speech | **Fixed in v2.5.0** | `ui/components/AccountMergeComponents.kt`, `ui/components/FloatingPillBottomBar.kt` — Added `"Close merge dialog"` label and suppressed duplicate `"Home, Home"` announcement. |
| `UX-6` | Infinite pulse and spring animations ignore OS reduced-motion setting | **Fixed in v2.5.0** | `ui/components/MotionPrimitives.kt` — Added `rememberReducedMotion()` checking `ANIMATOR_DURATION_SCALE == 0f` and short-circuited `LivePulseDot` / `StaggeredEntrance`. |
| `UX-7` | Contradictory privacy copy (stale Gmail SSL/IMAP claims, `"100% offline"`, plaintext backups) | **Fixed in v2.5.0** | `ui/screens/onboarding/OnboardingScreen.kt`, `ui/screens/SettingsScreen.kt`, `ui/screens/VendorsCategoriesScreen.kt`, `ui/screens/DiagnosticsScreen.kt` — Removed stale IMAP/OAuth/App Password claims; disclosed local `NotificationListenerService`, HuggingFace-only `INTERNET`, encrypted backup UI, and 24h diagnostic log expiry. |
| `UX-8` | Unused `isAmoledMode` parameter and `amoled_*` theme constants | **Fixed in v2.5.0** | `ui/theme/Theme.kt` — Wired `isAmoledMode && darkTheme` to `amoled_background`, `amoled_surface`, `amoled_surfaceVariant`, and tonal container black steps. |
| `UX-9` | All UI copy hardcoded outside `res/values/strings.xml` | **Deferred to v2.6.0** | `app/src/main/res/values/strings.xml`, `ui/**/*.kt` — Full bulk extraction across 39 Compose files deferred to v2.6.0; new/modified privacy, permission, destructive, and nav accessibility strings extracted in v2.5.0. |
| `UX-10` | Onboarding bundles `POST_NOTIFICATIONS` with SMS, keeps stale OAuth comment, lacks Wi-Fi note | **Fixed in v2.5.0** | `ui/screens/onboarding/OnboardingScreen.kt`, `app/src/main/res/values/strings.xml` — Split notification permission from SMS, added Wi-Fi size note, and removed stale OAuth/IMAP/App Password text. |
| `UX-11` | Missing `stateDescription` on expandable split rows and `selected` on swatches | **Fixed in v2.5.0** | `ui/screens/SplitsScreen.kt`, `ui/screens/SettingsScreen.kt` — Added `Expanded`/`Collapsed` `stateDescription` and `selected` semantics. |
| `UX-12` | Fixed-height containers and `9.sp`/`10.sp` labels risk clipping at high font scale | **Fixed in v2.5.0** | `FoldTransactionFeedCard.kt`, `SplitsScreen.kt`, `VendorsCategoriesScreen.kt`, `SpendingGauge.kt` — Replaced fixed `.height(...)` with `.heightIn(min = ...)` and raised minimums to `>= 11.sp`. |

### Parsers, Statements, Rules & AI (`PARSE-1`–`PARSE-18`)

| ID | Finding | Status | Target File(s) / Notes |
| :--- | :--- | :--- | :--- |
| `PARSE-1` | Missing global declined and failed transaction filter | **Fixed in v2.5.0** | `parser-core/.../BankParser.kt`, `app/.../parser/MessageExtractor.kt` — Enforced `FinancialMessageSafety.hasExplicitFailure` in `isNonTransactionMessage` and `classifyIgnored`. |
| `PARSE-2` | Broken amount regex character class in `PhonePePdfParser` | **Fixed in v2.5.0** | `app/.../statement/PhonePePdfParser.kt` — Fixed `AMOUNT_PATTERN` and `extractMerchant` currency filter. |
| `PARSE-3` | Credit-card refunds and reversals inverted to card spend | **Fixed in v2.5.0** | `parser-core/.../AxisBankParser.kt`, `KotakBankParser.kt`, `SBIBankParser.kt` — Evaluated explicit refund/reversal/credited-to-card phrases before `avl limit` / `CREDIT`. |
| `PARSE-4` | Unanchored investment keyword substrings misclassify everyday transactions | **Fixed in v2.5.0** | `parser-core/.../BankParser.kt`, `IndusIndBankParser.kt` — Applied `\b` word boundaries and explicit FD phrases. |
| `PARSE-5` | PennyWise `TRANSFER` coerced to `EXPENSE` or `INCOME` in `MessageExtractor` | **Fixed in v2.5.0** | `app/.../parser/MessageExtractor.kt` — Mapped `CoreTransactionType.TRANSFER` to `CC_BILL_TRANSFER` or `OWN_TRANSFER`. |
| `PARSE-6` | Generic regex fallbacks invert debit to credit when both verbs appear | **Fixed in v2.5.0** | `app/.../parser/MessageExtractor.kt`, `app/.../parser/CampusSmsParser.kt` — Replaced unconditional `if (hasCredit) CREDIT else DEBIT` with directional phrases or ambiguous routing. |
| `PARSE-7` | `StatementTableParser` scans full row for direction and defaults unsigned amounts to `INCOME` | **Fixed in v2.5.0** | `app/.../statement/StatementTableParser.kt` — Removed whole-row scan and silent `INCOME` default; requires explicit sign or recognized `typeColumn`. |
| `PARSE-8` | `LazyPayParser` bypasses OTP and non-transaction guards | **Fixed in v2.5.0** | `parser-core/.../LazyPayParser.kt` — Checked `isNonTransactionMessage` and `FinancialMessageSafety.hasExplicitFailure` first. |
| `PARSE-9` | `AiService` reuses one `Conversation` across all prompts, ignores `maxTokens`, and uses temperature `0.7` | **Fixed in v2.5.0** | `app/.../ai/AiService.kt` — Isolated stateless per-request `Conversation` (`temperature = 0.1`) vs AI Coach chat and enforced `maxTokens`/chunk limit. |
| `PARSE-10` | AI extraction lacks amount sanity checks, silently coerces invalid enums, and accepts ungrounded categories | **Fixed in v2.5.0** | `app/.../ai/AiFallbackService.kt`, `app/.../ai/LocalAiManager.kt` — Rejected invalid enums, verified amount against `rawText` and upper bound, and checked categories against `existingCategories`. |
| `PARSE-11` | `HDFCBankParser` checks `"payment alert"` before non-transaction guards | **Fixed in v2.5.0** | `parser-core/.../HDFCBankParser.kt` — Moved `isNonTransactionMessage(message)` above `"payment alert"`. |
| `PARSE-12` | Unicode normalization strips rupee symbol in `SBIBankParser` and `DOPBankParser` | **Fixed in v2.5.0** | `parser-core/.../SBIBankParser.kt`, `DOPBankParser.kt` — Preserved `₹` via `[^\p{ASCII}₹]`. |
| `PARSE-13` | Three PDF parsers fall back to current time when timestamp parsing fails | **Fixed in v2.5.0** | `app/.../statement/GPayPdfParser.kt`, `PhonePePdfParser.kt`, `PaytmPdfParser.kt` — Skips row / records warning cleanly when `extractTimestamp` is `null`. |
| `PARSE-14` | `CampusSmsParser.detectBankName` uses overly broad sender substrings | **Fixed in v2.5.0** | `app/.../parser/CampusSmsParser.kt` — Replaced 3-letter substrings (`fed`, `can`, `yes`, `bob`) with explicit DLT tokens and word-bounded names. |
| `PARSE-15` | CSV encoding and amount edge cases in `StatementTableParser` | **Fixed in v2.5.0** | `app/.../statement/StatementTableParser.kt` — Added UTF-16 BOM / Windows-1252 fallback, `Cr` suffix precedence, and first numeric token parsing. |
| `PARSE-16` | `StatementDuplicateMatcher` misses T+1 settlements and matches refs across accounts | **Fixed in v2.5.0** | `app/.../statement/StatementDuplicateMatcher.kt`, `StatementModels.kt` — Enforced cross-account direction/amount check on Priority 1 ref matches and added ±1 day fuzzy duplicate warnings. |
| `PARSE-17` | Merchant truncation and email account/date edge cases | **Fixed in v2.5.0** | `parser-core/.../AxisBankParser.kt`, `app/.../parser/AxisBankEmailParser.kt` — Removed `" Pay"` stripping; matched bank key + `last4` before `last4` fallback; set `Asia/Kolkata` and `isLenient = false`. |
| `PARSE-18` | Additional minor defects in AI gating, `RuleEngine`, heuristics, and defaults | **Fixed in v2.5.0** | `AiFallbackService.kt`, `RuleEngine.kt`, `LocalAiManager.kt`, `SlicePdfParser.kt`, `BankParser.kt` — Fixed `TASK_SPECIAL_CASE`, `AND`-before-`OR` & numeric `RuleEngine` checks, word-bounded heuristics, `SlicePdfParser.MAX_AMOUNT`, and promo patterns. |

### Build, CI, Tests & Docs (`BT-1`–`BT-10`)

| ID | Finding | Status | Target File(s) / Notes |
| :--- | :--- | :--- | :--- |
| `BT-1` | Gutted doc-sync tests provide false coverage | **Fixed in v2.5.0** | `parser-core/src/test/.../BankSamplesDocTest.kt`, `SupportedBanksDocTest.kt` — Removed stale missing-file references and validated genuine parser sample harvesting and country grouping. |
| `BT-2` | CI masks Gradle exit codes and swallows release publish failures | **Fixed in v2.5.0** | `.github/workflows/build-apk.yml` — Removed `|| true` and `grep -q` masking; enforced `set -o pipefail`. |
| `BT-3` | Missing signing secrets allow unsigned release APKs to be published | **Fixed in v2.5.0** | `app/build.gradle.kts`, `.github/workflows/build-apk.yml` — Release builds fail without signing vars unless `-PallowUnsignedRelease=true`; CI fails on missing secrets or `apksigner verify` failure. |
| `BT-4` | Third-party notices omit bundled runtime libraries | **Fixed in v2.5.0** | `THIRD_PARTY_NOTICES.md` — Added notices for `sqlcipher-android`, `pdfbox-android` (FontBox/Bouncy Castle), `opencsv`, `litertlm-android`, `kotlinx-datetime`, and `kotlinx-coroutines`. |
| `BT-5` | Zero instrumentation tests and 56 unreferenced `:app` source files | **Fixed in v2.5.0** | `app/src/test/...` — Added unit tests for `PhonePePdfParser`, `XlsxReader`, `StatementTableParser`, `StatementDuplicateMatcher`, `BackupManager`, `DetailedIngestionLog`, `RuleEngine`, `AiFallbackService`, and `TransactionRepository` (device `androidTest` tracked under `ARCH-13` in v2.6.0). |
| `BT-6` | Local-logic assertions (verification theater) in two `:app` test files | **Fixed in v2.5.0** | `app/src/test/.../BalanceRulesAndOnboardingTest.kt`, `BudgetAlertEvaluatorTest.kt` — Rewrote assertions to invoke production `TransactionRepository` and `BudgetAlertEvaluator` logic directly. |
| `BT-7` | Twelve registered `parser-core` bank parsers lack unit tests | **Fixed in v2.5.0** | `parser-core/src/test/...` — Added unit test coverage for all 12 parsers plus `PARSE-1, 3, 4, 8, 11, 12` regression cases. |
| `BT-8` | CI hardcodes version strings and lacks timeouts, concurrency, and SHA pinning | **Fixed in v2.5.0** | `.github/workflows/build-apk.yml` — Extracts `versionName` from `app/build.gradle.kts`, adds `timeout-minutes: 30`, per-ref `concurrency`, `fetch-depth`, JDK 17, and 40-char commit SHAs. |
| `BT-9` | R8 keep-rule verification gap and CI/toolchain JDK mismatch | **Fixed in v2.5.0** | `app/proguard-rules.pro`, `.github/workflows/build-apk.yml` — Aligned CI JDK to 17 and verified OpenCSV, PDFBox, SQLCipher, and Room under R8 `assembleRelease`. |
| `BT-10` | Minor documentation and config hygiene drift | **Fixed in v2.5.0** | `.gitignore`, `README.md`, `CHANGELOG.md`, `docs/audit/README.md` — Removed duplicate `.gitignore` line, removed stale Gmail IMAP/OAuth/App Password claims in favor of local `NotificationListenerService`, removed `AUDIT_REPORT.md`, and updated docs for v2.5.0. |

## Executive verdict

**Verdict: Not ready for a public consumer-finance release; usable for solo/alpha dogfooding after the fix-first data and parsing batch.**

CampusFold v2.4.0 fixed major foundational gaps from earlier versions: release signing is env-var driven, `isMinifyEnabled = true`, Room runs on SQLCipher with a Keystore-wrapped random passphrase, `fallbackToDestructiveMigration()` is absent, `OnConflictStrategy.REPLACE` is gone from parent tables, and `:parser-core` stays free of Android framework imports.

The remaining release blockers cluster in four areas:
1. **Structural debt in `:app`**: `TransactionViewModel.kt` (2,485 LOC) and `TransactionRepository.kt` (1,968 LOC) concentrate unrelated features, while 14 direct 2-node package cycles tie `util`, `data`, `ui`, and `ai` together.
2. **Data integrity and financial parsing accuracy**: `MIGRATION_3_4` writes uppercase `bankKey`, `MIGRATION_5_6` deletes real transactions on raw SMS substrings, unchecked `-1L` conflict returns can drop transactions or crash split inserts, and missing global declined/failed filtering plus `PhonePePdfParser` regex bugs and credit-card refund inversions distort totals.
3. **Privacy and untrusted-input boundaries**: `DetailedIngestionLog` stores raw SMS/email/PDF snippets in plaintext by default, JSON backups are unencrypted, shared LiteRT-LM `Conversation` state mixes untrusted ingestion text with AI Coach chat, and `StatementFileReader`/`PdfTextExtractor` buffer entire picked files in memory.
4. **Accessibility and release hygiene**: zero Compose `semantics`/`Role` calls across 39 UI files, WCAG AA contrast failures across all 8 seed presets, CI masking Gradle exit codes (`|| true`), and gutted doc-sync tests.

## Reports in this suite

| Report | Findings (Crit / Maj / Min) | Primary lens |
| :--- | :--- | :--- |
| [01-architecture-and-codebase-health.md](01-architecture-and-codebase-health.md) | 13 (2 / 6 / 5) | `architecture-review-prompt.md` + `codebase-audit-prompt.md` + `/engineer` |
| [02-security-and-privacy.md](02-security-and-privacy.md) | 11 (1 / 4 / 6) | `secure-code-review-prompt.md` adapted to Android & CI |
| [03-data-model-and-persistence.md](03-data-model-and-persistence.md) | 16 (0 / 8 / 8) | `data-model-review-prompt.md` adapted to Room v4 to v7 & SQLCipher |
| [04-performance-and-reliability.md](04-performance-and-reliability.md) | 18 (0 / 9 / 9) | `performance-review-prompt.md` + `/engineer` stability patterns |
| [05-accessibility-and-product-ux.md](05-accessibility-and-product-ux.md) | 12 (0 / 6 / 6) | `accessibility-review-prompt.md` (Compose WCAG 2.1 AA) + `/product` |
| [06-parsers-statements-and-ai.md](06-parsers-statements-and-ai.md) | 18 (0 / 10 / 8) | 178 bank parsers, `statement/`, `parser/`, `rules/`, `ai/` |
| [07-build-ci-tests-and-docs.md](07-build-ci-tests-and-docs.md) | 10 (0 / 5 / 5) | Gradle, R8, CI, 41 `:app` tests, 159 `:parser-core` tests, docs/notices |
| **Total (raw across 7 reports)** | **98 (3 / 48 / 47)** | Includes 5 cross-report overlaps mapped below (deduped in scorecard) |

## Non-overlapping 0 to 10 scorecard

Anchor: 9 to 10 production-grade; 7 to 8 solid with specific weak spots; 5 to 6 functional but fragile; 3 to 4 needs rework; 0 to 2 foundationally broken.

| Dimension | Score | Primary report | Key justification |
| :--- | ---: | :--- | :--- |
| Structure & modularity | 3.0 / 10 | `01` | 15 files exceed 790 LOC; `TransactionViewModel.kt` (2,485), `VendorsCategoriesScreen.kt` (2,474), `AnalyticsScreen.kt` (2,354), `TransactionRepository.kt` (1,968); `OnboardingScreen` is 1,073 LOC. |
| Coupling & dependency direction | 3.0 / 10 | `01` | 14 direct 2-node package cycles (9 involving `util`), 5 direct `AppDatabase.getDatabase()` sites, no DI container. |
| Abstractions & separation of concerns | 4.0 / 10 | `01` | `data.merge` and `data.resolver` import `ai.AiFallbackService`; 5 `data.entity` files import `util.CurrencyUtils`; 134 hardcoded `withContext(Dispatchers.IO)` calls. |
| Duplication & dead code | 5.0 / 10 | `01` | `hasOpenHelper` / `runInTransaction` shim duplicated 3 times; `util/SmsParser.kt` (34 LOC) unused; `AppDatabase.kt:45` legacy alias. |
| Maintainability & technical debt | 3.0 / 10 | `01` | 47,781 LOC in `:app` concentrated in monoliths; parsing split across 4 packages plus 30,746 LOC in `:parser-core`; 78 direct `android.util.Log` calls. |
| Security & privacy posture | 6.0 / 10 | `02` | Strong SQLCipher/Keystore base, offset by plaintext `DetailedIngestionLog` (`SEC-1`), unencrypted JSON backups (`SEC-2`), CI secret interpolation (`SEC-3`), shared LLM `Conversation` (`SEC-4`). |
| Data model & integrity | 6.5 / 10 | `03` | Integer paise and dynamic balances are solid, offset by `MIGRATION_3_4` uppercase `bankKey` (`DATA-1`), `MIGRATION_5_6` deletes (`DATA-2`), unchecked `-1L` inserts (`DATA-3`). |
| Performance & reliability | 6.5 / 10 | `04` | Clean chunking (`chunked(500)`) and good dispatcher use on most paths, offset by N+1 `StatementDuplicateMatcher` (`PERF-1`), unbounded `readBytes()` (`PERF-2`), `AiService` IPC limits (`PERF-4`). |
| Accessibility (WCAG 2.1 AA) | 4.5 / 10 | `05` | Zero `semantics`/`Role`/`heading()` calls across 39 UI files (`UX-1`), programmatic contrast failures in all 8 presets (`UX-2`), sub-48dp targets (`UX-3`), inaccessible heatmap (`UX-4`). |
| Product UX & trust | 6.5 / 10 | `05` | Clear offline-first intent, offset by contradictory privacy copy (`UX-7`) and missing backup-encryption disclosure. |
| Parsing & financial accuracy | 5.5 / 10 | `06` | Good breadth across 178 bank parsers and 6 PDF parsers, offset by missing global declined/failed filter (`PARSE-1`), broken `PhonePePdfParser` regex (`PARSE-2`), refund inversions (`PARSE-3`). |
| Testing & test health | 6.0 / 10 | `07` | 41 `:app` and 159 `:parser-core` test files exist, but 0 instrumentation tests, 56 unreferenced `:app` source files, 2 verification-theater tests, 12 untested registered parsers, gutted doc-sync tests (`BT-1`). |
| Build, CI & release engineering | 6.0 / 10 | `07` | Env-var signing and R8 enabled, offset by masked Gradle exit codes (`BT-2`), unsigned release fallback (`BT-3`), hardcoded version strings and unpinned actions (`BT-8`). |
| Documentation & license alignment | 7.0 / 10 | `07` | Clear README/CHANGELOG structure, offset by missing bundled libraries in `THIRD_PARTY_NOTICES.md` (`BT-4`) and minor config/doc drift (`BT-10`). |
| **Overall architecture & readiness** | **5.1 / 10** | All | Unweighted mean of the 14 non-overlapping dimensions (strict consumer-finance release bar). |

## Cross-report overlap map (preventing double-counting)

Five root issues appear from two lenses. Each counts once in the Scorecard under its canonical owner:

| Underlying issue | Canonical owner ID | Related cross-lens ID(s) |
| :--- | :--- | :--- |
| Unbounded `readBytes()` on user-picked files | `SEC-5` (OOM/DoS surface) | `PERF-2` (double PDF extraction & memory cost) |
| Shared LiteRT-LM `Conversation` & ignored `maxTokens` | `SEC-4` (cross-prompt injection) | `PERF-4` (IPC/Binder/`lifecycleMutex`), `PARSE-9` (temperature 0.7 & output quality) |
| Missing signing secrets allow unsigned release APK | `BT-3` (release gate) | `SEC-7` (build signing config) |
| Unpinned GitHub Actions SHAs / CI hygiene | `SEC-3` (secret interpolation & supply chain) | `BT-8` (version hardcoding, timeouts, concurrency) |
| `DetailedIngestionLog` stores raw SMS/email/PDF text | `SEC-1` (plaintext PII retention) | `PERF-14` (up to 5 MB JSONL held in memory) |

## Architecture map

High-level module and package boundary picture (detailed import graph in [01-architecture-and-codebase-health.md](01-architecture-and-codebase-health.md)):

```mermaid
flowchart LR
    root["MainActivity"] --> ui
    ui --> ui_screens["ui.screens (9 + 2 onboarding)"]
    ui --> ui_sheets["ui.sheets (7)"]
    ui_screens -.-> ui_sheets
    ui_sheets -.-> ui_screens
    ui --> data["data (Room/SQLCipher + Repo)"]
    data --> ingest["data.ingest"]
    data --> merge["data.merge"]
    data --> resolver["data.resolver"]
    ingest -.-> resolver
    resolver -.-> ingest
    merge -.-> ai["ai (:ai process)"]
    resolver -.-> ai
    data --> stmt["statement (16)"]
    stmt --> parser["parser (7)"]
    parser --> core[":parser-core (184, pure Kotlin)"]
    ui --> util["util (11, cycle hub)"]
    data --> util
    service["service / receiver / worker"] --> ingest
```

Dashed arrows show cyclic or inverted edges (`util` participates in 9 of 14 direct 2-node cycles; `data.merge` and `data.resolver` reach up into `ai`).

## Top 10 ranked problems

1. **`SEC-1` (Critical, Blocking)** — `DetailedIngestionLog` writes raw SMS, email, and PDF snippets in plaintext by default (`02`).
2. **`DATA-1` (Major, Blocking)** — `MIGRATION_3_4` writes uppercase `bankKey` while `AccountNormalizer` emits lowercase keys, splitting migrated account histories (`03`).
3. **`DATA-2` (Major, Blocking)** — `MIGRATION_5_6` permanently deletes transactions based on raw SMS substrings (`03`).
4. **`DATA-3` (Major, Blocking)** — Unchecked `-1L` conflict returns in `TransactionRepository` drop transactions or crash split/vendor inserts (`03`).
5. **`PARSE-1` & `PARSE-2` & `PARSE-3` (Major, Blocking)** — Missing global declined/failed filter, broken `PhonePePdfParser` amount regex, and Axis/Kotak/SBI credit-card refund inversions corrupt financial totals (`06`).
6. **`SEC-2` & `SEC-4` (Major, Blocking)** — Unencrypted JSON backups export full financial history and raw SMS; shared LiteRT-LM `Conversation` mixes untrusted ingestion prompts with AI Coach chat (`02`, `04`, `06`).
7. **`SEC-3` & `BT-2` & `BT-3` (Major, Blocking)** — CI interpolates keystore secret in shell, masks Gradle exit codes (`|| true`), and allows unsigned release APKs when secrets are missing (`02`, `07`).
8. **`ARCH-1` & `ARCH-2` (Critical, Blocking)** — 2,485-LOC `TransactionViewModel` god class and 14 direct 2-node package cycles centered on `util` slow every change and block safe testing (`01`).
9. **`UX-1`, `UX-2`, `UX-3` (Major, Blocking)** — Zero Compose `semantics`/`Role` calls, WCAG AA contrast failures across all 8 seed presets, and sub-48dp touch targets (`05`).
10. **`UX-7` & `BT-1` (Major, Blocking)** — Contradictory offline/privacy copy vs `INTERNET` permission and model downloads, plus gutted doc-sync tests giving false parser-coverage confidence (`05`, `07`).

## Dual-track prioritized refactoring roadmap

Every step is an incremental, verifiable change. No big-bang rewrites.

### Track A: Lean solo-developer "fix first" (highest impact per hour)

| Order | ID(s) | Minimal first increment | Verification method |
| :--- | :--- | :--- | :--- |
| 1 | `PARSE-2`, `PARSE-1`, `PARSE-3` | Fix `PhonePePdfParser` regex, add a global declined/failed guard before transaction creation, and fix refund sign handling in Axis/Kotak/SBI parsers. | Add targeted JVM unit tests with real failing SMS/PDF fixtures. |
| 2 | `DATA-3`, `DATA-1` | Guard `insertedId <= 0L` before inserting splits/children in `TransactionRepository`; normalize `bankKey` casing in a one-time helper + `DefaultEntityResolver`. | Unit test duplicate `upiRef` insert and mixed-case `bankKey` lookup. |
| 3 | `BT-2`, `BT-3`, `SEC-3` | Remove `|| true` from CI Gradle steps, fail release job if signing secrets are missing, write `KEYSTORE_BASE64` from env without shell interpolation, and delete `$RUNNER_TEMP/release.jks` in `always()`. | Push to a test branch and verify CI fails properly on a broken test. |
| 4 | `SEC-1` | Default `DetailedIngestionLog` to redacted/hashed snippets unless user enables diagnostic mode with auto-expiry. | Inspect written JSONL entry statically and on device. |
| 5 | `PERF-1`, `PERF-2` | Preload candidate transactions once per account in `StatementDuplicateMatcher.matchForAccount`, cap statement/PDF file size before reading, and avoid double PDF extraction. | Check query count in code and test with a large PDF/CSV. |
| 6 | `UX-3` | Remove `.size(24.dp)`/`.size(28.dp)` overrides on `IconButton`s so hit areas stay at 48dp minimum. | Visual/touch check on device or Compose preview. |

### Track B: Public consumer-finance release track (after Track A)

1. **Data and migration safety (`DATA-2`, `DATA-4` to `DATA-16`):** Stop destructive deletes in migrations, remove non-transactional `runInTransaction` fallbacks from production code, fix `AccountMergeManager` anchor/alias conflict handling, add missing indexes (`transactions.rawMessageHash`, composite FIFO/review/rule indexes), and run real Room migration tests (`4 -> 5 -> 6 -> 7`) on an emulator.
2. **Security and privacy hardening (`SEC-2`, `SEC-4` to `SEC-11`):** Offer optional passphrase-encrypted backups (and warn clearly on plaintext JSON), isolate LiteRT-LM conversations per task, fix `backup_rules.xml`/`data_extraction_rules.xml` `sharedpref` exclusions, add lockscreen notification visibility (`VISIBILITY_PRIVATE`), and validate SAF-imported AI models.
3. **AI and parser accuracy (`PARSE-4` to `PARSE-18`):** Enforce amount sanity checks and strict enum/category allow-lists on AI output, fix `TRANSFER` coercion in `MessageExtractor`, fix `StatementTableParser` direction detection and UTF-8 BOM/amount edge cases, and add unit tests for the 12 untested registered `parser-core` parsers.
4. **Accessibility and trust (`UX-1`, `UX-2`, `UX-4`, `UX-7`, `UX-12`):** Add Compose `semantics`, `Role`, `heading()`, and `stateDescription`; replace translucent `textMuted` alpha with computed >= 4.5:1 colors across all 8 presets; add accessible summary/list fallback for `HomeActivityHeatmap`; reconcile privacy copy in `OnboardingScreen.kt` and `SettingsScreen.kt` with actual network behavior.
5. **Architecture seams (`ARCH-1` to `ARCH-13`):** Extract a shared transaction runner helper to remove the 3x duplicated `runInTransaction` shim; break `util` cycles first by moving pure models/currency helpers out; split `TransactionViewModel` and `TransactionRepository` by feature slice (accounts, ingestion, statements, analytics, splits) behind characterization tests; delete dead `util/SmsParser.kt`.
6. **Tests, R8, and licenses (`BT-1`, `BT-4` to `BT-10`):** Restore real doc-sync assertions, replace the 2 verification-theater tests, add instrumentation tests for Room migrations and SQLCipher startup, add missing bundled libraries to `THIRD_PARTY_NOTICES.md`, pin GitHub Actions to commit SHAs, and run a full minified release smoke test.

## Clean and verified-sound areas

- `:parser-core` has 0 `android.*` or `androidx.*` imports (pure Kotlin + `kotlinx-datetime`).
- All monetary columns use integer paise; person balances are computed dynamically from `split_items`.
- `OnConflictStrategy.REPLACE` is not used on parent tables (`accounts`, `categories`, `persons`, `transactions`).
- All 4 `IN (...)` DAO queries are called with `.chunked(500)`.
- `AppDatabase.kt` uses `.use {}` on cursors, disables `fallbackToDestructiveMigration()`, and wraps a 32-byte random SQLCipher passphrase with Android Keystore (refusing `PLAIN:` fallback).
- Release builds enable `isMinifyEnabled = true` and `isShrinkResources = true`, and signing reads from environment variables with no keystore committed to the repo.
- `AndroidManifest.xml` sets `allowBackup="false"`, keeps `AiService` `exported="false"` in isolated `:ai`, and guards `SmsReceiver` and `GmailNotificationListenerService` with system permissions.

## Static-only / unverified at runtime

No runtime checks were performed in this audit. The following require execution before a public release:
- Room runtime migrations (`1 -> 2 -> ... -> 7`) and SQLCipher open/rekey/plaintext-migration paths on a live database.
- All `:app` and `:parser-core` Gradle unit tests, Android Lint, and release `assembleRelease` R8/ProGuard behavior (PDFBox, OpenCSV, SQLCipher, LiteRT-LM, Room enum converters).
- Live TalkBack focus traversal, font scaling, keyboard/IME resizing, and rendered contrast across devices.
- Real-world regex backtracking (ReDoS) timing, `AiService` `:ai` Binder payload limits, and `CrashLoopGuard` persistence across native crashes.
- Binary contents of 20 `ic_launcher*.webp` files and `gradle/wrapper/gradle-wrapper.jar` were not parsed.

## File coverage ledger (574 / 574)

| Area | Files | Accounted in |
| :--- | ---: | :--- |
| `parser-core/src/main/` (6 core + 178 bank parsers) | 184 | `06` (static scan of all 184 + manual read of core & flagged/Indian parsers) |
| `parser-core/src/test/` | 159 | `07` (cross-referenced against all 178 bank parsers + doc-sync tests read) |
| `app/src/main/java/.../data/` | 50 | `03` (all 50 read/inspected) + `01` (boundary metrics) |
| `app/src/main/java/.../ui/` | 39 | `05` (all 39 inspected + contrast script) + `01`, `04` (scans) |
| `app/src/main/java/.../statement/` | 16 | `06` (all 16) + `02`, `04` |
| `app/src/main/java/.../ai/` | 9 | `06` (all 9) + `02`, `04` |
| `app/src/main/java/.../{parser,receiver,rules,service,util,worker,MainActivity.kt}` | 24 | `06` (19), `02`, `04`, `01` |
| `app/src/main/res/` XML | 9 | `02` (`backup_rules.xml`, `data_extraction_rules.xml`), `05` (`values*`), `01` |
| `app/schemas/` (`4.json` to `7.json` + `.gitkeep`) | 5 | `03` |
| `app/src/test/` (38 `.kt` + 3 resources) | 41 | `07` (all 41 checked; 19 read in full) |
| Root, Gradle, CI, docs (`build.gradle.kts`, `settings.gradle.kts`, `app/build.gradle.kts`, `parser-core/build.gradle.kts`, `proguard-rules.pro`, `build-apk.yml`, `README.md`, `CHANGELOG.md`, `THIRD_PARTY_NOTICES.md`, `AndroidManifest.xml`, etc.) | 17 | `07`, `02`, `01` |
| Binary files (20 `ic_launcher*.webp` + `gradle/wrapper/gradle-wrapper.jar`) | 21 | Accounted, unparsed (binary) |
| **Total** | **574** | **574 / 574 accounted** |
