# Performance and reliability audit (Stream 4)

Scope: static-only audit of `:app` at commit `d92578a` (CampusFold Tracker v2.4.0). No Gradle builds, tests, lint, or emulator runs were executed.

## Score

**Performance and reliability: 6.5 / 10**

The app avoids the most common Android performance mistakes: there is no `GlobalScope`, no `Dispatchers.Main` blocking I/O, no nested-quantifier regex backtracking in `:app`, and Compose screens consistently wrap heavy filtering and grouping in `remember(...)`. Batch SMS ingestion uses `IngestBatchContext` to cache accounts, vendors, categories, and rules. `SmsReceiver` uses `goAsync()` with an 8.5 s timeout and WorkManager fallback. `GmailNotificationListenerService` uses a bounded 200-entry LRU cache and a `Mutex`.

The score drops to 6.5 because of four recurring issues: remaining N+1 Room query loops in statement dedup, vendor backfill, and settlement matching; unbounded `readBytes()` buffering on PDF/CSV/XLSX imports; reliability gaps in `AiService` IPC and `ModelDownloader` retry/cleanup; and unmanaged `CoroutineScope(Dispatchers.IO)` launches in `SmsScanWorker` and `InboxSmsScanner`.

## Finding summary

| Severity | Count | IDs |
| --- | --- | --- |
| Critical | 0 | None |
| Major | 9 | PERF-1 to PERF-9 |
| Minor | 9 | PERF-10 to PERF-18 |

## Detailed findings

### PERF-1: N+1 database queries in `StatementDuplicateMatcher.matchForAccount`

- **ID:** PERF-1
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Database performance
- **Evidence:** `app/src/main/java/com/campusfold/tracker/statement/StatementDuplicateMatcher.kt:123-132`. Inside `for (row in statement.rows)`, the function runs `transactionDao.findByReference(ref)`, `transactionDao.findByUpiRef(ref)`, and `transactionDao.findByRawMessageHash(row.rowFingerprint)`. On a 500-row bank statement, this executes up to 1,500 sequential SQLite queries.
- **Impact:** Statement preview loading stalls linearly with row count (hundreds of milliseconds to several seconds on encrypted SQLCipher databases).
- **Minimal first fix:** Add chunked `IN (:refs)` and `IN (:hashes)` DAO queries (500 items per chunk, matching `TransactionRepository.bulkDeleteTransactions`) and pre-fetch all candidate matches in 1 to 3 queries before calling `matchRows`.
- **Track:** Consumer release
- **Verification note:** Static (benchmark with 500+ row statement requires runtime test).

### PERF-2: Unbounded `readBytes()` buffering and double PDF extraction in statement import

- **ID:** PERF-2
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Memory and allocation
- **Evidence:** `app/src/main/java/com/campusfold/tracker/statement/StatementFileReader.kt:48` calls `context.contentResolver.openInputStream(uri)?.use { it.readBytes() }` with no byte limit. `app/src/main/java/com/campusfold/tracker/statement/PdfTextExtractor.kt:52` does the same in `extractText`. Although `PdfTextExtractor.extractTextFromBytes` passes `MemoryUsageSetting.setupTempFileOnly()` to PDFBox (`PdfTextExtractor.kt:67`), the entire PDF is already buffered in Java heap memory. When `sortByPosition = false` yields zero transactions, `StatementFileReader.parsePdfBytes` (`StatementFileReader.kt:239-256`) parses the entire PDF a second time with `sortByPosition = true`.
- **Impact:** A large scanned PDF or malformed file can trigger `OutOfMemoryError` on low-RAM devices, and unparseable PDFs pay double CPU and temp-file I/O cost.
- **Minimal first fix:** Enforce a size cap (for example, 25 MB) before reading bytes into memory, and copy the SAF stream to a temp file for PDFBox instead of calling `readBytes()`.
- **Track:** Consumer release
- **Verification note:** Static (large PDF peak RSS requires runtime test).

### PERF-3: `ModelDownloader` lacks retries/backoff, `Content-Range` checks, and `.tmp` cleanup

- **ID:** PERF-3
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Network reliability and storage
- **Evidence:** `app/src/main/java/com/campusfold/tracker/ai/ModelDownloader.kt:101-175`. Downloads use a single `HttpURLConnection` attempt with `connectTimeout = 30000` and `readTimeout = 60000`, with no retry or exponential backoff for transient drops during a 1.6 GB download. When the server returns `HTTP_PARTIAL` (206), the code appends to `tempFile` without verifying that the `Content-Range` header starts at `existingBytes` (`ModelDownloader.kt:136-148`). On size mismatch or SHA-256 failure (`ModelDownloader.kt:171-186`), the code keeps the `.tmp` file indefinitely.
- **Impact:** Any single network blip fails the download. A misbehaving server or corrupted partial file can append misaligned bytes, fail SHA-256 repeatedly, and leave up to 1.6 GB of stale `.tmp` data on disk.
- **Minimal first fix:** Validate the `Content-Range` start offset before appending on 206 responses, add bounded retries with exponential backoff (for example, 3 attempts) for transient I/O errors, and provide automatic cleanup or eviction for `.tmp` files that fail SHA-256 verification.
- **Track:** Consumer release
- **Verification note:** Static (resumption and corruption recovery require runtime test).

### PERF-4: `AiService` IPC ignores `maxTokens`, lacks Binder size guards, and blocks behind `lifecycleMutex`

- **ID:** PERF-4
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** IPC reliability
- **Evidence:**
  - `app/src/main/java/com/campusfold/tracker/ai/AiService.kt:206-210`: `handleComplete` logs `maxTokens` but never passes it to LiteRT-LM `ConversationConfig` or `sendMessageAsync`.
  - `app/src/main/java/com/campusfold/tracker/ai/AiService.kt:238-241` and `ai/RemoteAiEngine.kt:211-244`: `MSG_CANCEL` cancels the Kotlin `Job`, but if native `sendMessageAsync` does not exit promptly, `lifecycleMutex` stays locked and blocks subsequent `MSG_LOAD_MODEL`, `MSG_COMPLETE`, and `MSG_RESET` requests. Similarly, if `RemoteAiEngine.loadModel` hits its 60 s timeout (`RemoteAiEngine.kt:169`), `AiService` keeps loading the model in the background while holding `lifecycleMutex`.
  - `app/src/main/java/com/campusfold/tracker/ai/AiService.kt:218-221` and `ai/RemoteAiEngine.kt:218-225`: `KEY_PROMPT` and `KEY_RESULT_TEXT` are sent over raw `Bundle` / `Messenger` IPC with no size check against Android's ~1 MB Binder transaction buffer.
- **Impact:** Unbounded model generation can burn CPU/battery and trigger `TransactionTooLargeException` on large responses. A hung native call or timed-out model load freezes the `:ai` service queue until the process is killed.
- **Minimal first fix:** Pass `maxTokens` through to LiteRT-LM if supported by the SDK version (or cap streamed output length inside `handleComplete`), truncate or guard `KEY_PROMPT`/`KEY_RESULT_TEXT` below 256 KB, and send `MSG_RESET` or unbind/kill `:ai` if a load or cancel fails to clear within a grace window.
- **Track:** Consumer release
- **Verification note:** Static (native LiteRT cancellation behavior requires runtime test).

### PERF-5: Per-row `updateTransaction` loops in `TransactionRepository`

- **ID:** PERF-5
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Database performance
- **Evidence:**
  - `app/src/main/java/com/campusfold/tracker/data/TransactionRepository.kt:555-605`: `backfillTransactionsForVendor` loads the entire table via `transactionDao.getAllTransactionsSync()` and calls `transactionDao.updateTransaction(...)` one row at a time inside a loop whenever a vendor is added, renamed, or recategorized.
  - `app/src/main/java/com/campusfold/tracker/data/TransactionRepository.kt:194-226`: `bulkRecategorizeTransactions` and `bulkMoveTransactionsToAccount` run a bulk SQL `UPDATE` and then fetch every affected row to call `transactionDao.updateTransaction(...)` one by one just to append to `editedFields`.
- **Impact:** Renaming a common vendor or bulk-editing hundreds of transactions performs O(N) individual SQLite updates inside an exclusive write transaction, blocking concurrent reads and ingestion writes.
- **Minimal first fix:** Batch modified `TransactionEntity` objects and pass them to a single `@Update` method accepting `List<TransactionEntity>`, and filter `backfillTransactionsForVendor` in SQL when matching by `oldDisplayName` or `oldNormalizedKey`.
- **Track:** Solo fix-first
- **Verification note:** Static (write-lock duration requires runtime test).

### PERF-6: Per-person N+1 queries during settlement matching in `MessageIngestor`

- **ID:** PERF-6
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Database performance
- **Evidence:**
  - `app/src/main/java/com/campusfold/tracker/data/ingest/MessageIngestor.kt:960-1015`: `handleIncomeSettlement` calls `db.personDao().getAllPersonsList()` and loops over every person calling `db.splitItemDao().getNetPendingBalanceForPersonSync(person.id)`. If no exact alias matches, it runs a second loop repeating the exact same per-person query.
  - `app/src/main/java/com/campusfold/tracker/data/ingest/MessageIngestor.kt:1035-1065`: `handleOutgoingRepaymentSuggestion` loops over every person calling `db.splitItemDao().getUnsettledSplitsForPersonAndDirectionSync(person.id, SplitDirection.OWED_BY_ME)`.
- **Impact:** During a bulk SMS scan on an account with 20+ friends, every imported income or expense triggers 20 to 40 extra queries inside the chunk's Room write transaction.
- **Minimal first fix:** Pre-fetch unsettled splits and pending balances once per `IngestBatchContext` (or add a single `GROUP BY personId` DAO query) and match against the in-memory list.
- **Track:** Solo fix-first
- **Verification note:** Static.

### PERF-7: Unmanaged `CoroutineScope(Dispatchers.IO)` launches in `SmsScanWorker` and `InboxSmsScanner`

- **ID:** PERF-7
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Concurrency and lifecycle
- **Evidence:**
  - `app/src/main/java/com/campusfold/tracker/worker/SmsScanWorker.kt:29` and `51`: `init` and `logWorkerStopped` both spawn a fresh detached `CoroutineScope(Dispatchers.IO).launch { ... }` to write lifecycle logs.
  - `app/src/main/java/com/campusfold/tracker/util/InboxSmsScanner.kt:87`: `enqueueSmsScanWorker` spawns a fresh detached `CoroutineScope(Dispatchers.IO).launch { ... }`.
- **Impact:** Fire-and-forget scopes bypass structured concurrency. Under process death or worker cancellation, these writes can be silently dropped or execute out of order after `doWork()` has already returned.
- **Minimal first fix:** Record worker start/stop logs inside `suspend fun doWork()` (which already runs on `Dispatchers.IO`) and pass a caller-owned `CoroutineScope` (or enqueue the log via the worker itself) instead of instantiating throwaway scopes.
- **Track:** Solo fix-first
- **Verification note:** Static.

### PERF-8: `runBlocking` in `DetailedIngestionLog.recordErrorBlocking`

- **ID:** PERF-8
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Reliability and ANR risk
- **Evidence:** `app/src/main/java/com/campusfold/tracker/util/DetailedIngestionLog.kt:615` uses `runBlocking { withTimeoutOrNull(1_500L) { recordError(...) } }`. It is called from the global `UncaughtExceptionHandler` in `app/src/main/java/com/campusfold/tracker/ai/AiDiagnostics.kt:138`.
- **Impact:** Although bounded to 1.5 s and only used during crash teardown, `recordError` acquires `DetailedIngestionLog.mutex` and may read and parse the entire JSONL log file from disk before appending. If a crash happens while `mutex` is already held or storage is slow, crash reporting blocks for the full 1.5 s.
- **Minimal first fix:** Write uncaught exception details via a direct, lock-free append to a separate small crash file (or skip `ensureLoadedLocked` during teardown) so crash handling never waits on `mutex`.
- **Track:** Consumer release
- **Verification note:** Static (requires runtime crash test).

### PERF-9: Duplicate `LocalAiManager.init` launch race

- **ID:** PERF-9
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Startup concurrency
- **Evidence:** `LocalAiManager.init(this)` is called in both `app/src/main/java/com/campusfold/tracker/MainActivity.kt:44` and `app/src/main/java/com/campusfold/tracker/ui/TransactionViewModel.kt:213`. Inside `ai/LocalAiManager.kt:126-140`, there is no `AtomicBoolean` guard around the `scope.launch` block that runs `CrashLoopGuard.performOneTimeCleanupIfNeeded` and `checkCrashLoopAndQuarantine`.
- **Impact:** Every cold start launches two concurrent coroutines that both read DataStore and `SharedPreferences` and can race on cleanup/quarantine state.
- **Minimal first fix:** Guard `LocalAiManager.init` with an `AtomicBoolean.compareAndSet(false, true)` (matching `AiDiagnostics.init`), or invoke it once from a single `Application.onCreate` entry point.
- **Track:** Solo fix-first
- **Verification note:** Static.

### PERF-10: Repeated `Regex` compilation inside hot helper functions

- **ID:** PERF-10
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** CPU and allocation
- **Evidence:**
  - `app/src/main/java/com/campusfold/tracker/data/resolver/VendorResolver.kt:13-31`: compiles 7 `Regex(...)` objects on every call to `cleanMerchantString()`.
  - `app/src/main/java/com/campusfold/tracker/data/resolver/AccountNormalizer.kt:55-56`: compiles 2 `Regex(...)` objects per call.
  - `app/src/main/java/com/campusfold/tracker/util/AxisBankEmailParser.kt:354-358`: compiles 5 HTML-stripping `Regex(...)` objects per call.
  - `app/src/main/java/com/campusfold/tracker/data/TransactionRepository.kt:1874, 1908`, `ai/LocalAiManager.kt:194, 516`, `data/pref/AppPreferences.kt:289`, `util/CampusSmsParser.kt:489`, and PDF parsers (`AxisBankPdfParser.kt:274, 275, 292, 394`, `GPayPdfParser.kt:45, 200`, `PaytmPdfParser.kt:161, 169, 201`, `PhonePePdfParser.kt:122`, `SlicePdfParser.kt:107`) compile `Regex` instances inline inside functions.
- **Impact:** Unnecessary pattern compilation and GC churn during bulk SMS scans, vendor backfills, and PDF parsing.
- **Minimal first fix:** Hoist these patterns to `private val` constants on their enclosing `object` or `companion object`.
- **Track:** Solo fix-first
- **Verification note:** Static.

### PERF-11: O(R x E) linear scan in `StatementDuplicateMatcher.matchRows`

- **ID:** PERF-11
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Algorithmic complexity
- **Evidence:** `app/src/main/java/com/campusfold/tracker/statement/StatementDuplicateMatcher.kt:44-89`. Inside `rows.map`, the matcher performs up to three `existingWithMeta.firstOrNull { ... }` linear scans per row (by reference, by day/account/amount/direction, and by `rawMessageHash`).
- **Impact:** On 1,000 statement rows against 5,000 existing transactions, worst-case execution performs up to 15 million comparisons.
- **Minimal first fix:** Build `HashMap` indexes over `existingWithMeta` keyed by normalized reference, `(dateKey, accountId, amountPaise, isDebitLike)`, and `rawMessageHash` so each lookup is O(1).
- **Track:** Solo fix-first
- **Verification note:** Static.

### PERF-12: Missing `key =` in Compose `LazyColumn`/`LazyRow` `items(...)` calls

- **ID:** PERF-12
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Compose performance
- **Evidence:**
  - `app/src/main/java/com/campusfold/tracker/ui/sheets/AiCoachSheet.kt:518`: `items(chatMessages)` omits `key = { it.id }` even though `ChatMessage` carries a UUID `id`. Line 473 (`items(quickPrompts)`) also omits a key.
  - `app/src/main/java/com/campusfold/tracker/ui/screens/VendorsCategoriesScreen.kt:808`: `items(categories)` omits `key = { it.id }`.
  - `app/src/main/java/com/campusfold/tracker/ui/sheets/TransactionDetailBottomSheet.kt:576, 613, 869, 905`: `items(allPersons)`, `items(categories)`, and `items(types)` omit keys.
  - `app/src/main/java/com/campusfold/tracker/ui/screens/AnalyticsScreen.kt:2327`: `items(options)` omits a key.
- **Impact:** List insertions or reorders force unnecessary recomposition and can reset item-level state.
- **Minimal first fix:** Add stable `key = { ... }` lambdas to the remaining `items(...)` calls (especially `AiCoachSheet.kt:518` and `VendorsCategoriesScreen.kt:808`).
- **Track:** Solo fix-first
- **Verification note:** Static.

### PERF-13: Silent exception swallowing in `AiFallbackService` cache inserts

- **ID:** PERF-13
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Observability and error handling
- **Evidence:** `app/src/main/java/com/campusfold/tracker/ai/AiFallbackService.kt:167, 217, 264, 307, 351, 407` all contain empty `} catch (_: Exception) {}` blocks around `aiCacheDao.insertCache(...)`. Three other empty catches appear in `ai/RemoteAiEngine.kt:305` (`unbindService`), `receiver/SmsReceiver.kt:194` (`wakeLock.release`), and `ui/sheets/TransactionDetailBottomSheet.kt:126, 1245`, plus `util/AxisBankEmailParser.kt:346`.
- **Impact:** Persistent Room/SQLite errors in the AI cache go completely unnoticed, causing repeated expensive LLM inference on identical inputs. Empty `catch (_: Exception)` can also accidentally swallow `CancellationException` inside suspend functions.
- **Minimal first fix:** Rethrow `CancellationException` and log a warning with `Log.w(TAG, ...)` on `insertCache` failures.
- **Track:** Solo fix-first
- **Verification note:** Static.

### PERF-14: `DetailedIngestionLog` holds up to 5 MB of JSONL strings in memory

- **ID:** PERF-14
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Memory and allocation
- **Evidence:** `app/src/main/java/com/campusfold/tracker/util/DetailedIngestionLog.kt:434-525`. Once loaded from disk, `cachedLines` keeps up to `MAX_ENTRIES = 500` lines (up to `MAX_BYTES = 5 MB`) in memory for the lifetime of the process. Every `record(...)` call also builds a new `List<IngestionLogEntry>` of up to `MAX_PREVIEW_ENTRIES = 100` entries and pushes it to `_recentEntriesFlow`.
- **Impact:** Under heavy ingestion or large notification dumps, the logger retains several megabytes of heap permanently and allocates new list snapshots on every event.
- **Minimal first fix:** Only load `cachedLines` during export/share/stats operations instead of retaining them permanently, or keep only a smaller in-memory ring buffer for UI preview.
- **Track:** Solo fix-first
- **Verification note:** Static.

### PERF-15: Single global `ingestMutex` in `SmsReceiver` risks timeout during SMS bursts

- **ID:** PERF-15
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Background execution reliability
- **Evidence:** `app/src/main/java/com/campusfold/tracker/receiver/SmsReceiver.kt:39, 77-80`. All incoming SMS broadcasts acquire the same `ingestMutex` inside `withTimeout(8_500L)`. The receiver does properly defer unparsed messages and failures to `enqueueRealtimeFallbackWorker` (`SmsReceiver.kt:139, 179`), which prevents data loss.
- **Impact:** If several SMS arrive together while SQLCipher or `DetailedIngestionLog` is slow, later broadcasts wait on the mutex and may time out before ingesting in real time.
- **Minimal first fix:** Move `DetailedIngestionLog.record(...)` outside `ingestMutex` so the lock only guards database ingestion, and keep the fallback handoff path intact.
- **Track:** Accept and document (or minor hardening)
- **Verification note:** Static.

### PERF-16: Unnecessary coroutine launches in `GmailNotificationListenerService`

- **ID:** PERF-16
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Concurrency overhead
- **Evidence:** `app/src/main/java/com/campusfold/tracker/service/GmailNotificationListenerService.kt:142-177`. Every group-summary or empty Gmail notification launches a new coroutine on `serviceScope` solely to record a `SKIPPED_GROUP_SUMMARY` or `FILTERED` entry in `DetailedIngestionLog`.
- **Impact:** On active Gmail accounts with frequent notification updates, this creates avoidable coroutine and JSON serialization churn (even when detailed logging is later found to be disabled).
- **Minimal first fix:** Check an in-memory cached `detailedLoggingEnabled` flag before launching the coroutine for skipped/filtered notifications.
- **Track:** Accept and document
- **Verification note:** Static.

### PERF-17: `CrashLoopGuard.markLoadSuccess` uses async `.apply()`

- **ID:** PERF-17
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Crash safety
- **Evidence:** `app/src/main/java/com/campusfold/tracker/ai/CrashLoopGuard.kt:103-108` and `132-150`. `markLoadStarted` correctly calls synchronous `putStringSync` (`.commit()`), but `markLoadSuccess` calls `storage.remove(KEY_LOAD_IN_PROGRESS)` which uses asynchronous `.apply()`.
- **Impact:** If the app process is killed immediately after a model finishes loading and before `.apply()` flushes to disk, the next launch will treat the successful load as a crash-loop and quarantine a healthy 1.6 GB model file.
- **Minimal first fix:** Use `.commit()` (via `putStringSync(KEY_LOAD_IN_PROGRESS, null)`) inside `markLoadSuccess` as well as `markLoadStarted`.
- **Track:** Solo fix-first
- **Verification note:** Static.

### PERF-18: Full-history recomputation of `derivedAccountBalances` and `netBalanceOverview`

- **ID:** PERF-18
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Flow / CPU scaling
- **Evidence:** `app/src/main/java/com/campusfold/tracker/data/TransactionRepository.kt:489-534`. Both `derivedAccountBalances` and `netBalanceOverview` combine `allAccounts` and `allTransactions`, and `netBalanceOverview` independently calls `computeDerivedAccountBalance(it, txs)` again for every active account instead of reusing `derivedAccountBalances`.
- **Impact:** Every single transaction insert/update triggers two full in-memory scans of all transactions (one per flow). Cost is negligible at hundreds of rows, noticeable past 10,000+ rows.
- **Minimal first fix:** Derive `netBalanceOverview` from `derivedAccountBalances` instead of recomputing per account inside `netBalanceOverview`.
- **Track:** Accept and document
- **Verification note:** Static.

## Paths swept and found fast or sound

- `app/src/main/java/com/campusfold/tracker/data/ingest/MessageIngestor.kt` (`ingestBatch`): batches 50 messages per Room transaction, uses `IngestBatchContext` to cache accounts/vendors/categories/rules, and cleanly discards dirty context on chunk rollback.
- `app/src/main/java/com/campusfold/tracker/data/merge/AccountMergeManager.kt` (`detectDuplicates`): pre-fetches `notSamePairs`, `accountAliases`, and transaction references into `HashSet`/`HashMap` outside the O(N^2) account comparison loop. `undoMerge` chunks transaction updates at 500 IDs.
- `app/src/main/java/com/campusfold/tracker/statement/XlsxReader.kt`: pure JDK `ZipInputStream` + `SAXParser` with a 32 MB shared uncompressed zip-bomb budget, 20,000-row cap, 200-column cap, and DTD/XXE/UTF-16 guards.
- `app/src/main/java/com/campusfold/tracker/service/GmailNotificationListenerService.kt`: bounded `recentKeys` LRU (`MAX_RECENT_KEYS = 200`), `WeakReference` to active instance, `serviceScope.cancel()` in `onDestroy`, and `processingMutex` serializing candidate processing.
- `app/src/main/java/com/campusfold/tracker/receiver/SmsReceiver.kt`: uses `goAsync()`, `WakeLock` with 10 s timeout, `withTimeout(8_500L)`, and hands off unparsed/failed SMS to `SmsScanWorker`.
- `app/src/main/java/com/campusfold/tracker/ui/screens/TransactionsScreen.kt`, `ui/components/HomeActivityHeatmap.kt`, `ui/components/HomeSpendingTile.kt`, `ui/sheets/StatementImportDialog.kt`: wrap filtering, grouping, and formatting in `remember(...)`, and use stable `key =` lambdas in primary `LazyColumn` feeds.
- Zero occurrences of `GlobalScope` or `Dispatchers.Main` blocking calls across `app/src/main/java`.
- Zero nested-quantifier ReDoS patterns detected in `:app` regex constructors by static scan.

## Static-only / unverified items

- Real-world SQLCipher throughput for `StatementDuplicateMatcher`, `TransactionRepository.backfillTransactionsForVendor`, and `MessageIngestor.ingestBatch` on low-end devices.
- Peak Java/native heap usage when importing large (10+ MB) bank PDFs or loading LiteRT-LM models on 4 GB RAM devices.
- Whether the pinned `litertlm-android` SDK version honors cancellation of `sendMessageAsync` promptly or exposes a `maxTokens` parameter.
- Actual Compose frame drops / recomposition counts during fast scrolling and AI streaming in `AiCoachSheet`.
- `SmsReceiver` behavior under OEM background restrictions and simultaneous multipart bank SMS bursts.

## Files inspected

- `app/src/main/AndroidManifest.xml`
- `app/src/main/java/com/campusfold/tracker/MainActivity.kt`
- `app/src/main/java/com/campusfold/tracker/ai/AiDiagnostics.kt`
- `app/src/main/java/com/campusfold/tracker/ai/AiFallbackService.kt`
- `app/src/main/java/com/campusfold/tracker/ai/AiModelCatalog.kt`
- `app/src/main/java/com/campusfold/tracker/ai/AiService.kt`
- `app/src/main/java/com/campusfold/tracker/ai/CrashLoopGuard.kt`
- `app/src/main/java/com/campusfold/tracker/ai/LocalAiEngine.kt`
- `app/src/main/java/com/campusfold/tracker/ai/LocalAiManager.kt`
- `app/src/main/java/com/campusfold/tracker/ai/ModelDownloader.kt`
- `app/src/main/java/com/campusfold/tracker/ai/RemoteAiEngine.kt`
- `app/src/main/java/com/campusfold/tracker/data/TransactionRepository.kt` (lines 1-800 + targeted scans)
- `app/src/main/java/com/campusfold/tracker/data/ingest/IngestBatchContext.kt`
- `app/src/main/java/com/campusfold/tracker/data/ingest/MessageIngestor.kt`
- `app/src/main/java/com/campusfold/tracker/data/merge/AccountMergeManager.kt`
- `app/src/main/java/com/campusfold/tracker/receiver/SmsReceiver.kt`
- `app/src/main/java/com/campusfold/tracker/service/GmailNotificationListenerService.kt`
- `app/src/main/java/com/campusfold/tracker/statement/PdfTextExtractor.kt`
- `app/src/main/java/com/campusfold/tracker/statement/StatementDuplicateMatcher.kt`
- `app/src/main/java/com/campusfold/tracker/statement/StatementFileReader.kt`
- `app/src/main/java/com/campusfold/tracker/statement/StatementImporter.kt`
- `app/src/main/java/com/campusfold/tracker/statement/StatementTableParser.kt` (lines 1-120)
- `app/src/main/java/com/campusfold/tracker/statement/XlsxReader.kt`
- `app/src/main/java/com/campusfold/tracker/ui/CampusFoldApp.kt`
- `app/src/main/java/com/campusfold/tracker/ui/TransactionViewModel.kt` (lines 1-450 + targeted scans)
- `app/src/main/java/com/campusfold/tracker/ui/components/HomeActivityHeatmap.kt` (lines 50-170)
- `app/src/main/java/com/campusfold/tracker/ui/components/HomeSpendingTile.kt` (lines 50-160)
- `app/src/main/java/com/campusfold/tracker/ui/screens/TransactionsScreen.kt` (lines 140-230)
- `app/src/main/java/com/campusfold/tracker/ui/sheets/AiCoachSheet.kt` (lines 465-550)
- `app/src/main/java/com/campusfold/tracker/ui/sheets/StatementImportDialog.kt` (lines 675-730)
- `app/src/main/java/com/campusfold/tracker/util/DetailedIngestionLog.kt` (lines 1-800)
- `app/src/main/java/com/campusfold/tracker/util/InboxSmsScanner.kt`
- `app/src/main/java/com/campusfold/tracker/worker/SmsScanWorker.kt`
- Repo-wide static pattern scans across all 142 `.kt` files in `app/src/main/java/` (`runBlocking`, `GlobalScope`, `CoroutineScope(`, `Dispatchers.Main`, `.readBytes(`, `.apply()`, `.commit()`, empty `catch`, `Regex(`, `LazyColumn`, `items(`, `SimpleDateFormat`, `Calendar.getInstance`).
