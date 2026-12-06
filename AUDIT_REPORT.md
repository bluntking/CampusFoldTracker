# Zero-Trust Security & Engineering Audit Report

**Repository:** `d:\Projects\Expense tracker` (CampusFold Tracker / `com.campusfold.tracker` + `:parser-core`)  
**Total Findings:** 65 (**1 Critical**, **25 High**, **29 Medium**, **10 Low**)  
**Files Accounted For:** 537 / 537 non-git files (514 source/config/doc/test files inspected or scanned; 22 binary `.webp`/`.jar`/`.jks` files & 1 `.gitkeep` accounted for)

---

## 1. Executive Verdict

**Verdict: NOT SAFE TO SHIP.**

This codebase cannot be shipped as-is. Its **biggest structural risk** is **broken trust & persistence boundaries compounded by an exposed release signing key and unencrypted financial storage**:
- The release signing keystore (`app/keystore/campusfold.jks`) and its passwords (`campusfold123`) are committed directly to the repository, CI ships unminified debug APKs (`assembleDebug`) under `permissions: write-all`, and `isMinifyEnabled = false` leaves all release code unobfuscated.
- On-device, all bank SMS messages, account balances, and PII are stored in an unencrypted Room SQLite database (`campus_fold_tracker.db`), while DataStore preferences are excluded from Android backups using the wrong `<exclude domain="sharedpref">` domain, and `KeystoreHelper.encrypt()` silently falls back to `"PLAIN:"` on failure.
- Core ingestion and merge paths (`MessageIngestor`, `AccountMergeManager`) catch transaction failures and **re-run without a transaction**, while `OnConflictStrategy.REPLACE` on parent tables triggers cascading deletes of user splits and aliases.

### Top 5 Things That Will Break First
1. **Committed Release Keystore & Passwords (`BT-1`)** — `app/build.gradle.kts:25-46` & `app/keystore/campusfold.jks`: Anyone with repo access can sign trojanized APKs with the release key and overwrite user installs in-place with full access to local financial DBs.
2. **Non-Transactional Ingestion & Merge Fallbacks + `REPLACE` Cascade Deletes (`DATA-2`, `DATA-5`, `DATA-7`)** — `MessageIngestor.kt:47-55,72-78`, `AccountMergeManager.kt:44-52,481-505`, `TransactionDao.kt:74-75`: Rolled-back batches retry outside transactions with stale `IngestBatchContext` IDs; `undoMerge` corrupts surviving balances; `OnConflictStrategy.REPLACE` fires `ON DELETE CASCADE` on splits/aliases.
3. **Unencrypted Financial DB + Broken DataStore Backup Exclusion + Plaintext Crypto Fallback (`DATA-1`, `UI-1`, `APP-1`)** — `AppDatabase.kt:578-586`, `backup_rules.xml:6`, `KeystoreHelper.kt:70-73`: Full SMS history and OAuth/PKCE metadata are stored in plaintext and leak into cloud backups/device transfers.
4. **Silent Transaction Loss & Corrupted Account Anchors (`DATA-6`, `UI-2`)** — `TransactionRepository.kt:1263-1271`, `MessageIngestor.kt:403,430`, `AccountsScreen.kt:309-316,358-365`: Excess split repayments copy unique `upiRef`/`reference` and silently drop (`-1L`); "Use bank balance" writes `balancePaise` into both `balancePaise` and `owedPaise`.
5. **Untested/Broken Parser Gate & Incorrect Credit/Balance Classification (`BT-4`, `BT-5`, `PARSE-1`, `PARSE-2`, `PARSE-4`)** — `.github/workflows/build-apk.yml:91-103`, `CBEBankParser.kt:39-52`, `NavyFederalParser.kt:78-89`, `ICICIBankParser.kt:625-643`: CI skips `:parser-core:test` (which fails on 2 upstream doc-sync tests), 8/24 `:app` tests are verification theater testing local lambdas, `CBEBankParser` records the full account balance as an expense, and multiple parsers classify deposits/refunds as credit card spend or admit OTPs.

---

## 2. Audit Coverage and Commands Run

### Commands Executed
| Command | Scope / Environment | Exit Code | Result |
| :--- | :--- | :---: | :--- |
| `.\gradlew.bat test --console=plain` | Full unit test suite (no `JAVA_HOME`) | 1 | Failed immediately (`JAVA_HOME is not set`) |
| `.\gradlew.bat test --console=plain` | Full unit test suite (JDK 21.0.13) | 1 | `:app:testDebugUnitTest` UP-TO-DATE; `:parser-core:test`: **1941 run, 1939 passed, 2 failed, 0 skipped** (`BankSamplesDocTest`, `SupportedBanksDocTest`) |
| `.\gradlew.bat :app:testDebugUnitTest --rerun-tasks --console=plain` | App module unit tests (JDK 21.0.13) | 0 | **162 run (22 XML suites), 162 passed, 0 failed, 0 errors, 0 skipped** |
| `.\gradlew.bat :app:lintDebug --console=plain` | Android Lint on `:app` (JDK 21.0.13) | 1 | **1 error** (`PropertyEscape` in `local.properties:1`), **46 warnings** |
| `git ls-files` | Repo file inventory | 1 | Failed (`fatal: detected dubious ownership in repository at 'D:/Projects/Expense tracker'`) |

### Directories & Modules Audited (537 / 537 Non-Git Files)
| Area / Path | File Count | Auditor | Status |
| :--- | :---: | :--- | :--- |
| `parser-core/src/main/kotlin/` (core, base/factory, 168 bank parsers) | 185 | `parser-auditor` | 185/185 inspected in full |
| `parser-core/src/test/` (156 `.kt` + 1 `.xml`) | 157 | `build-tester` | 157/157 scanned; 1941 tests executed |
| `app/src/main/java/com/campusfold/tracker/data/` | 50 | `data-auditor` | 50/50 inspected in full |
| `app/src/main/java/com/campusfold/tracker/ui/` | 38 | `ui-auditor` | 38/38 inspected in full |
| `app/src/main/java/com/campusfold/tracker/{ai,parser,receiver,rules,service,util,worker,MainActivity.kt}` | 33 | `app-runtime-auditor` | 33/33 inspected in full |
| `app/src/main/AndroidManifest.xml` | 1 | `app-runtime-auditor`, `build-tester` | 1/1 inspected in full |
| `app/src/main/res/` (8 XML + 20 `.webp` mipmap icons) | 28 | `ui-auditor`, `build-tester` | 8/8 XML inspected in full; 20 `.webp` binaries unparsed |
| `app/src/test/java/` | 24 | `build-tester` | 24/24 scanned & key suites read; 162 tests executed |
| `app/schemas/` (`.gitkeep`, `4.json`, `5.json`, `6.json`) | 4 | `build-tester` | Listed / accounted for |
| `app/keystore/campusfold.jks` | 1 | `build-tester` | Presence & signing config audited (binary not parsed) |
| Root / Gradle / CI / Docs (`.github/`, `gradle/`, `*.kts`, `*.properties`, `gradlew*`, `*.md`, `.gitignore`, `proguard-rules.pro`) | 16 | `build-tester` | 15/15 text files inspected in full; `gradle-wrapper.jar` binary unparsed |

### Unverified / Blocked Items
- **No on-device / instrumented execution (`androidTest`)**: No emulator/device attached; Room runtime migrations (`1->2..5->6`), `AiService` isolated `:ai` process IPC, LiteRT-LM native inference, `SmsReceiver` broadcast delivery, and `GmailNotificationListenerService` were audited statically only.
- **54/121 `:app` source files and 9 Indian bank parsers have zero unit tests** (`BT-6`), and 8/24 `:app` test files do not invoke production code (`BT-5`).
- **`git ls-files` / `git status` blocked** by Windows `safe.directory` ownership mismatch (file inventory performed via PowerShell `Get-ChildItem`).
- **Binary artifacts not parsed**: `app/keystore/campusfold.jks`, `gradle/wrapper/gradle-wrapper.jar`, and 20 `ic_launcher*.webp` files.

---

## 3. Summary Findings Table

| ID | Severity | Confidence | Category | Location (file:line) | One-line impact |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **BT-1** | Critical | Confirmed | Build / Signing Security | `app/build.gradle.kts:25-46`, `.gitignore:1-20` | Committed release keystore and hardcoded passwords let anyone sign trojanized in-place updates. |
| **BT-2** | High | Confirmed | CI / Security | `.github/workflows/build-apk.yml:14,56-65,174-187` | `permissions: write-all` on PRs and force-pushing logs to `ci-debug-log` widen supply-chain & leak risk. |
| **BT-3** | High | Confirmed | Build / Release Hardening | `app/build.gradle.kts:35-44`, `.github/workflows/build-apk.yml:41,72-73,164`, `app/proguard-rules.pro:1-6` | Release builds disable R8 minification (`isMinifyEnabled = false`) and CI ships `assembleDebug` APKs. |
| **BT-4** | High | Confirmed | CI / Test Gate | `.github/workflows/build-apk.yml:91-103` | CI skips `:parser-core:test` (1941 tests, 2 currently failing), allowing parser regressions to ship. |
| **BT-5** | High | Confirmed | Tests / Verification Theater | `ResetDataTest.kt:70-125`, `Migration3To4Test.kt:20-111`, `Migration4To5Test.kt:27-37` (+5 test files) | 8 of 24 `:app` test files assert on local copies/lambdas instead of calling production code. |
| **DATA-1** | High | Confirmed | Security / Storage | `AppDatabase.kt:578-586`, `AppPreferences.kt:15,178,242,330-346,374-377` | Room DB and DataStore store raw bank SMS, balances, and OAuth/PKCE metadata in unencrypted plaintext. |
| **DATA-2** | High | Confirmed | Data & State Integrity | `MessageIngestor.kt:47-55,72-78`, `IngestBatchContext.kt:14-21`, `EntityResolver.kt:141,165,187,302,386` | Failed DB transactions fall back to non-transactional retries with stale `batchContext`, committing partial writes. |
| **DATA-3** | High | Confirmed | Data & State Integrity | `AppDatabase.kt:83,224-231,452,495-564,584` | `fallbackToDestructiveMigrationOnDowngrade()` wipes data; `MIGRATION_5_6` leaks cursor; `MIGRATION_3_4` crashes on dup vendors. |
| **DATA-4** | High | Confirmed | Data & State Integrity | `AppDatabase.kt:137`, `AccountEntity.kt:55`, `AccountNormalizer.kt:24-49`, `AccountDao.kt:26-27`, `AccountAliasDao.kt:16-17` | Uppercase `bankKey` in migration/secondary ctor mismatches lowercase `AccountNormalizer` and case-sensitive DAO queries. |
| **DATA-5** | High | Confirmed | Data & State Integrity | `AccountMergeManager.kt:44-52,426-445,481-505`, `AccountAliasDao.kt:34-35` | `undoMerge` corrupts surviving account/aliases, alias reassignment crashes on PK conflict, and >999 txs crash `IN`. |
| **DATA-6** | High | Confirmed | Data & State Integrity | `TransactionEntity.kt:36-37,55,59`, `TransactionDao.kt:68-72`, `MessageIngestor.kt:180,403,430`, `TransactionRepository.kt:1263-1271` | Copying `upiRef`/`reference` on excess split tx or ignoring `-1L` insert conflict silently drops transactions. |
| **DATA-7** | High | Confirmed | Data & State Integrity | `TransactionDao.kt:74-75`, `AccountDao.kt:32-33`, `PersonDao.kt:53-57`, `VendorDao.kt:22-23`, `CategoryDao.kt:24-25` | `OnConflictStrategy.REPLACE` on parent tables triggers SQLite `DELETE` + `ON DELETE CASCADE` on splits and aliases. |
| **APP-1** | High | Confirmed | Security / Crypto | `KeystoreHelper.kt:70-73,82-84,90-92` | `encrypt()` falls back to `"PLAIN:"` on any exception; `decrypt()` accepts `"PLAIN:"` and `ivLength <= 0` raw payloads. |
| **APP-2** | High | Confirmed | Security / Network | `ModelDownloader.kt:72-97`, `AiModelCatalog.kt:62,87` | Redirects allow HTTP downgrade / arbitrary hosts while `QWEN_0_5B` and `GEMMA3_1B` have blank `pinnedSha256`. |
| **APP-3** | High | Confirmed | Security / AI Prompt Injection | `AiFallbackService.kt:81-95,339`, `LocalAiManager.kt:391,476-487,556-561` | Untrusted SMS/email text is interpolated into LLM prompts and parsed with greedy `{...}` extraction. |
| **APP-4** | High | Confirmed | Concurrency / Crash-Loop Guard | `CrashLoopGuard.kt:135,139,142,164-166,210-212` | `runBlocking` inside suspend functions and async `.apply()` risk losing crash-loop flags before native crash. |
| **APP-5** | High | Confirmed | Concurrency / Lifecycle | `RemoteAiEngine.kt:52,108-126,152-156,219-224,273-274` | Unsynchronized `loadModelContinuation` races across threads with no timeout; `complete()` swallows `CancellationException`. |
| **APP-6** | High | Confirmed | Concurrency / Native Lifecycle | `AiService.kt:205,215,291-299` | `handleComplete` reads `conversation`/`engine` without `lifecycleMutex`; `onDestroy()` closes asynchronously without cancelling scope. |
| **UI-1** | High | Confirmed | Security / Privacy | `backup_rules.xml:6`, `data_extraction_rules.xml:7,13` | DataStore exclusion uses `domain="sharedpref"` instead of `domain="file"`, exposing preferences in backups/transfers. |
| **UI-2** | High | Confirmed | Correctness / State | `AccountsScreen.kt:309-316,358-365`, `TransactionViewModel.kt:1717` | "Use bank balance" passes `balancePaise` as both `balancePaise` and `owedPaise` and forces `BalanceSource.MANUAL`. |
| **UI-3** | High | Confirmed | UI / Navigation | `CampusFoldApp.kt:247-258`, `AiCoachSheet.kt:111-118` | `CampusFoldApp` wraps `AiCoachSheet` in a second `ModalBottomSheet`, causing double scrims and broken dismissal. |
| **UI-4** | High | Confirmed | Correctness / State | `TransactionDetailBottomSheet.kt:130-145` | Form `remember` states lack `transaction.id` key, leaking stale fields from previously viewed transactions. |
| **PARSE-1** | High | Confirmed | Correctness | `NavyFederalParser.kt:78-89`, `JuspayParser.kt:98-110`, `AMEXBankParser.kt:42-44`, `OneCardParser.kt:44-46`, `UtkarshBankParser.kt:52-55` | Deposits, payments received, and refunds are misclassified as `TransactionType.CREDIT` (credit card spend). |
| **PARSE-2** | High | Confirmed | Correctness | `ICICIBankParser.kt:625-643`, `PNBBankParser.kt:407-415`, `CBEBankParser.kt:225-240` (+8 parsers) | `isTransactionMessage` returns `true` early on generic words (`"inr"`, `"dear"`, `"sent"`), admitting OTPs and promos. |
| **PARSE-3** | High | Confirmed | Correctness | `AlinmaBankParser.kt:203-223`, `AlRajhiBankParser.kt:309-343`, `EmiratesNBDParser.kt:22-32` (+40 parsers) | Missing `SaudiTransactionMessageGuards` / `isNonTransactionMessage` guards let OTPs, failures, and promos parse. |
| **PARSE-4** | High | Confirmed | Correctness | `CBEBankParser.kt:39-52` | When `?id=` is present, `debitedWithBalancePattern` captures the full account balance as the transaction amount. |
| **BT-6** | Medium | Confirmed | Test Coverage Gaps | `app/src/test/`, `parser-core/src/test/`, `ParserTestUtils.kt:104-107` | 54/121 `:app` files and 9 Indian bank parsers have zero unit tests; `ParserTestUtils` skips assertions when `expected == null`. |
| **BT-7** | Medium | Confirmed | Build / Dependencies | `app/build.gradle.kts:14,79-122` | `targetSdk = 34`, no `libs.versions.toml`, and outdated dependencies (`litertlm-android`, `compose-bom`, `room`, `work-runtime`). |
| **BT-8** | Medium | Confirmed | Manifest / Licensing & Docs | `AndroidManifest.xml:37-46`, `app/build.gradle.kts:65-69`, `README.md:136,150`, `THIRD_PARTY_NOTICES.md:10-21` | Deprecated `GmailNotificationListenerService` remains exported; `README.md` lists absent `JavaMail`; `LICENSE*`/`NOTICE*` stripped. |
| **DATA-8** | Medium | Confirmed | Correctness / Resource Safety | `TransactionDao.kt:111,120,123,126`, `TransactionRepository.kt:173-214` | Unbounded `IN (:ids)` in bulk delete/recategorize/move throws `SQLiteException` above 999 items. |
| **DATA-9** | Medium | Confirmed | Data & State Integrity | `MessageIngestor.kt:149,301-336,409-413,474` | Substring `editedFields.contains("type")` risks false positives; nullable `repository` silently skips auto-settlements. |
| **DATA-10** | Medium | Confirmed | Money Math & Timezone | `TransactionRepository.kt:1380-1396,1634-1707`, `AppPreferences.kt:21,408-427` | Insights/budgets use `Double` math and capture month bounds once at Flow creation, going stale across month-end. |
| **DATA-11** | Medium | Confirmed | Data & State Integrity | `TransactionRepository.kt:327-336,1599-1605` | `setCategoryBudget` skips `BudgetAlertEvaluator` while `updateCategoryBudget` skips `editedFields`. |
| **DATA-12** | Medium | Confirmed | Data & State Integrity | `EntityResolver.kt:296-302,363-388`, `CategoryEntity.kt:8` | Missing `UNIQUE` index on `categories(name)` allows duplicates; `Math.abs(Int.MIN_VALUE)` causes `IndexOutOfBoundsException`. |
| **DATA-13** | Medium | Confirmed | Data & State Integrity | `TransactionRepository.kt:468-484,773-778,827-832` | Split amounts lack non-negative/total bounds; `computeDerivedAccountBalance` infers sign via fragile vendor substring checks. |
| **DATA-14** | Medium | Confirmed | Error Handling | `TransactionRepository.kt:345-348,714-722`, `EntityResolver.kt:410-420`, `MessageIngestor.kt:425-427` | Empty `catch (_: Exception) {}` blocks silently swallow review queue, categorization, and budget alert failures. |
| **APP-7** | Medium | Confirmed | Security / Privacy | `SmsReceiver.kt:56`, `AiDiagnostics.kt:109-113,182-231` | `SmsReceiver` logs raw `sender` in release; `AiDiagnostics` stores unencrypted traces in prefs and shares via `ACTION_SEND`. |
| **APP-8** | Medium | Confirmed | Concurrency / Background Race | `SmsReceiver.kt:63,68-70` | Untracked `CoroutineScope` per SMS races in `MessageIngestor` and cancels 12-20s AI fallback at 10s `withTimeout`. |
| **APP-9** | Medium | Confirmed | Correctness / Pagination | `InboxSmsScanner.kt:109,130-148`, `SmsScanWorker.kt:109-143` | `LIMIT/OFFSET` in `sortOrder` fails on strict Android 11+ providers; `SmsScanWorker` does O(N^2/pageSize) cursor reads. |
| **APP-10** | Medium | Confirmed | Correctness / Dedup & State | `GmailNotificationListenerService.kt:70-77,127-146,175-180` | `recentKeys.clear()` drops all 200 keys at once; `emailsFetched = 1` overwrites stats; `openSettings()` can crash. |
| **APP-11** | Medium | Confirmed | Correctness / Notifications | `NotificationHelper.kt:47,80,91,107` | Truncating 64-bit timestamps to `Int` causes notification/PendingIntent collisions; `showCustomNotification` calls `currentTimeMillis` twice. |
| **APP-12** | Medium | Confirmed | Correctness / Parser Logic | `MessageExtractor.kt:209,417-424,540-571`, `AxisBankEmailParser.kt:302-305` | Step 4 re-runs `AxisBankEmailParser` without checking `isConflict`; `Double` conversion and `Locale.getDefault()` risk drift. |
| **UI-5** | Medium | Confirmed | Money Math | `AccountsScreen.kt:1027`, `SplitsScreen.kt:459`, `VendorsCategoriesScreen.kt:2131`, `OnboardingScreen.kt:1042` | `(amount * 100).toLong()` truncates floats (e.g. `19.99` -> `1998L`); `balancePaise / 100` uses integer division. |
| **UI-6** | Medium | Confirmed | Correctness / Idempotency | `AddTransactionSheet.kt:655-697`, `SplitExpenseSheet.kt:435-454` | No double-tap submit lock on Save; allows null/identical transfer accounts and `friendsTotalOwed > totalAmount`. |
| **UI-7** | Medium | Confirmed | Correctness / Lifecycle | `OnboardingScreen.kt:109,124-152,785`, `GmailSyncDialog.kt:31,133` | Notification listener permission is not refreshed on `ON_RESUME`; stale `SUCCEEDED` `WorkInfo` triggers prematurely. |
| **UI-8** | Medium | Confirmed | Correctness / Calendar | `HomeSpendingTile.kt:84-92` | Setting `firstDayOfWeek` after `add(WEEK_OF_YEAR)` jumps to next Monday on Sundays in US locale, showing ₹0. |
| **UI-9** | Medium | Confirmed | Correctness / State | `HomeSpendingTile.kt:125,310,322`, `AnalyticsScreen.kt:812,859-873,959`, `HomeScreen.kt:227-228` | Period cards mix all-time/monthly totals; `categoryToEditBudget` lacks `remember` key; `HomeScreen` omits `undoneAt == null`. |
| **UI-10** | Medium | Confirmed | Correctness / ViewModel | `TransactionViewModel.kt:522-525,674-692,1195,1658,1674-1706`, `AddTransactionSheet.kt:63-65` | `editTransaction` falls back to blank entity if `allTransactions.value` is empty, wiping `accountId`/`rawSms`/timestamp. |
| **UI-11** | Medium | Confirmed | Correctness / UX | `AiCoachSheet.kt:352-356`, `RulesScreen.kt:953,1252`, `DiagnosticsScreen.kt:120-133` | `AiCoachSheet` fires browser + file picker simultaneously; `AddRuleDialog` accepts blank `actionValue`; `DiagnosticsScreen` clips trace. |
| **PARSE-5** | Medium | Confirmed | Correctness | `CharlesSchwabParser.kt:19-34` | `symbolToCurrencyMap` matches `"$"` before `"C$"`, `"A$"`, `"S$"`, misclassifying CAD/AUD/SGD as USD. |
| **PARSE-6** | Medium | Confirmed | Correctness | `BPCEParser.kt:29-35` | `replace(",", ".")` turns `"1,234.56 EUR"` into `"1.234.56"`, causing `NumberFormatException` -> `null`. |
| **PARSE-7** | Medium | Confirmed | Correctness / Locale | `BankParser.kt:134,146,262,290,553,628`, `IPPBParser.kt:14,71,134,145` (+100 parsers) | `.lowercase()` / `.uppercase()` without `Locale.ROOT` breaks ASCII keyword matching in Turkish locale. |
| **PARSE-8** | Medium | Confirmed | Correctness / Routing | `EverestBankParser.kt:19` | `^\d{7,10}$` sender regex greedily shadows any bank with a 7–10 digit numeric sender registered after it. |
| **PARSE-9** | Medium | Confirmed | Correctness | `BankParser.kt:60-63` | `BankParser.parse` only checks `amount == null`, allowing `<= 0` amounts to emit transactions. |
| **PARSE-10** | Medium | Confirmed | Performance / ReDoS | `DiscoverCardParser.kt:60` | Nested quantifier `(?:\s+[^\s]*)*?` in merchant regex creates catastrophic backtracking risk. |
| **BT-9** | Low | Confirmed | Build / Lint | `local.properties:1` | Unescaped `:` in Windows `sdk.dir` triggers Lint `[PropertyEscape]` error (exit code 1). |
| **BT-10** | Low | Confirmed | Code Hygiene / Lint | `FoldTransactionFeedCard.kt:37`, `AppDatabase.kt:584`, `colors.xml:3-11`, `strings.xml:2`, `HDFCBankParser.kt:643,714` | 46 Lint warnings (`StaticFieldLeak`, `ConstantLocale`, `UnusedResources`, etc.) and Kotlin deprecation warnings. |
| **DATA-15** | Low | Confirmed | Performance / Dead Code | `TransactionRepository.kt:575,583-584,995,1010,1336,1550,1804` | Backfills load entire `transactions` table into memory; duplicate `findMatchingVendor` call; wrong review query. |
| **DATA-16** | Low | Confirmed | Correctness | `AccountNormalizer.kt:23-45` | Substring checks `"yes"` and `"bob"` match unrelated names (`"Hayes"`, `"Bob"`); `"sc "` misses `"SC"`. |
| **APP-13** | Low | Confirmed | Privacy / Hardcoded Data | `CampusSmsParser.kt:428-430` | Hardcoded personal account last-4 digits (`"8598"`, `"5557"`, `"5476"`, `"2548"`) misclassify other users' SMS. |
| **APP-14** | Low | Confirmed | Performance / ReDoS | `RuleEngine.kt:219,232,235,255` | `Regex(targetValue)` compiled on every rule eval; `amountPaise / 100.0` float math; eager `Calendar` allocs. |
| **APP-15** | Low | Confirmed | Dead Code & Theme | `SmsReader.kt`, `MainActivity.kt:42,58-62`, `LocalAiManager.kt:469-512` | Unused `SmsReader`/`lastGmailSyncTime`/duplicate `parseUnstructuredMessage`; `"SYSTEM"` theme ignores `isSystemInDarkTheme()`. |
| **UI-12** | Low | Confirmed | Performance & Dead Code | `AnalyticsScreen.kt:85-87,1460-1466`, `FoldComponents.kt:120`, `Theme.kt:85-107` (+4 files) | Unused flows/components, `O(days * N)` chart filtering in composition, unremembered formatters, `Theme.kt` dark-mode mismatch. |
| **UI-13** | Low | Confirmed | Security / Robustness | `TransactionViewModel.kt:619,631,1063`, `SettingsScreen.kt:1150`, `HomeActivityHeatmap.kt:247` | Raw `e.message` shown in UI; `coerceIn(0, weeks.lastIndex)` crashes if `weeks` is empty. |
| **PARSE-11** | Low | Confirmed | Dead Code | `BankParserRegistry.kt:3-6`, `JKBankParser.kt:113-139`, `SouthIndianBankParser.kt:69-70,344-379` | Unused `BankParserRegistry`, `extractJKBankReference`, and `SouthIndianBankParser.extractDateTime`. |

---

## 4. Detailed Findings (Grouped by Severity)

### Critical

#### BT-1: Release Keystore and Signing Credentials Committed to Repository
- **Location:** `app/build.gradle.kts:25-46`, `app/keystore/campusfold.jks`, `.gitignore:1-20`
- **Category & Confidence:** Build / Signing Security — Confirmed
- **What is wrong:** `app/keystore/campusfold.jks` is tracked in the repo, `app/build.gradle.kts:26-31` hardcodes `storePassword = "campusfold123"`, `keyPassword = "campusfold123"`, and `keyAlias = "campusfold"` for both `release` and `debug` builds, and `.gitignore` has no `*.jks` or `*.keystore` exclusion.
- **How it fails / exploit path:** Anyone with repository access can sign a malicious APK with the production release key and distribute an in-place update that preserves and reads the victim's existing local financial database.
- **Recommended fix:** Remove `app/keystore/campusfold.jks` from git history, rotate the signing key, add `*.jks` / `*.keystore` to `.gitignore`, and load `storeFile`, `storePassword`, `keyAlias`, and `keyPassword` from environment variables or CI secrets.

---

### High

#### BT-2: Over-Privileged CI Workflow and Force-Pushed Debug Logs
- **Location:** `.github/workflows/build-apk.yml:14,56-65,174-187`
- **Category & Confidence:** CI / Security — Confirmed
- **What is wrong:** The workflow sets `permissions: write-all`, triggers on `pull_request` for `["**"]`, and force-pushes `build.log`, `test.log`, and XML test results to `ci-debug-log` on `if: always()`.
- **How it fails / exploit path:** Broad token permissions on PR workflows widen supply-chain blast radius, and force-pushing raw logs exposes environment/path diagnostics publicly.
- **Recommended fix:** Restrict `permissions` to `contents: read` for PRs (granting `contents: write` only to the `main` release job) and upload logs via `actions/upload-artifact@v4` instead of force-pushing a branch.

#### BT-3: Release Builds Unminified and CI Ships Debug APKs
- **Location:** `app/build.gradle.kts:35-44`, `.github/workflows/build-apk.yml:41,72-73,164`, `app/proguard-rules.pro:1-6`
- **Category & Confidence:** Build / Release Hardening — Confirmed
- **What is wrong:** `release` sets `isMinifyEnabled = false`, `proguard-rules.pro` only contains `litertlm` rules, and CI builds and publishes `assembleDebug` (`app/build/outputs/apk/debug/*.apk`) to GitHub Releases.
- **How it fails / exploit path:** Users receive debuggable, unminified APKs with full symbol tables and debug tooling enabled.
- **Recommended fix:** Set `isMinifyEnabled = true` and `isShrinkResources = true` in `release`, add keep rules for Room/coroutines/parsers, and build `assembleRelease` in CI.

#### BT-4: CI Skips `:parser-core:test` (Which Currently Fails 2 Tests)
- **Location:** `.github/workflows/build-apk.yml:91-103`
- **Category & Confidence:** CI / Test Gate — Confirmed
- **What is wrong:** CI runs `./gradlew testDebugUnitTest` (only `:app`), skipping `:parser-core:test` (1,941 tests). Running `./gradlew test` locally fails on `BankSamplesDocTest` and `SupportedBanksDocTest` because upstream PennyWise doc files (`docs/supported-banks.json`, `pennywise-web/...`, `fastlane/...`) do not exist in this repo.
- **How it fails / exploit path:** Regressions across all 168 bank parsers never block CI builds or GitHub Releases.
- **Recommended fix:** Run `./gradlew test` in CI and remove or adapt the broken upstream PennyWise doc-sync tests.

#### BT-5: Verification Theater in 8 of 24 `:app` Test Files
- **Location:** `ResetDataTest.kt:70-125`, `Migration3To4Test.kt:20-111`, `Migration4To5Test.kt:27-37`, `NetBalanceEngineTest.kt:16-96`, `FriendPaidAndSplitsTest.kt:15-65`, `SettlementIntegerMathTest.kt:14-56`, `IncomeExpenseMappingTest.kt:35-48`, `BudgetAlertEvaluatorTest.kt:88-100`
- **Category & Confidence:** Tests / Verification Theater — Confirmed
- **What is wrong:** These 8 test files assert on local variables, inline lambdas, or historical pre-v2.0.2 logic instead of invoking production classes (`TransactionRepository`, `AppDatabase.MIGRATION_3_4`, `MIGRATION_4_5`, `BudgetAlertEvaluator`).
- **How it fails / exploit path:** Production regressions in database migrations, reset flows, or net-balance math go completely undetected while `:app:testDebugUnitTest` reports 162/162 passing.
- **Recommended fix:** Refactor each suite to execute real production classes and run Room `MigrationTestHelper` / in-memory SQLite against `MIGRATION_3_4`, `MIGRATION_4_5`, and `MIGRATION_5_6`.

#### DATA-1: Unencrypted Room Database, DataStore, and Plaintext Fallback Acceptance
- **Location:** `app/src/main/java/com/campusfold/tracker/data/AppDatabase.kt:578-586`, `app/src/main/java/com/campusfold/tracker/data/pref/AppPreferences.kt:15,178,242,330-346,374-377`
- **Category & Confidence:** Security / Storage — Confirmed
- **What is wrong:** `campus_fold_tracker.db` is plaintext SQLite storing full `rawSms`, balances, and PII. `AppPreferences` uses unencrypted DataStore, stores `GMAIL_PKCE_VERIFIER`, `GMAIL_PKCE_STATE`, `GMAIL_SYNC_EMAIL`, and `USER_NAME` in plaintext, and persists `"PLAIN:"` fallback values from `KeystoreHelper.encrypt()`.
- **How it fails / exploit path:** Rooted device access, ADB/cloud backup extraction, or forensic inspection exposes complete financial history and Gmail OAuth/PKCE secrets.
- **Recommended fix:** Encrypt `AppDatabase` with SQLCipher (`SupportOpenHelperFactory`) using a Keystore-backed key, fail closed in `KeystoreHelper.encrypt`, and encrypt sensitive DataStore preferences.

#### DATA-2: Non-Transactional Fallbacks and Stale `IngestBatchContext` Mutation
- **Location:** `app/src/main/java/com/campusfold/tracker/data/ingest/MessageIngestor.kt:47-55,72-78`, `IngestBatchContext.kt:14-21`, `EntityResolver.kt:141,165,187,302,386`
- **Category & Confidence:** Data & State Integrity — Confirmed
- **What is wrong:** `ingest()` and `ingestBatch()` catch any exception from `db.withTransaction { ... }` and re-run `ingestInternal()` **without** a transaction. `ingestInternal` also mutates `batchContext` lists (`accounts`, `vendors`, `categories`, `recentTransactions`) in-place before commit.
- **How it fails / exploit path:** When a 50-message chunk rolls back, `batchContext` retains rolled-back entity IDs; the non-transactional retry commits partial writes (`TransactionEntity` without `ProcessedMessageEntity`) or fails FK constraints with stale IDs.
- **Recommended fix:** Remove the non-transactional fallback, inject a transaction runner for unit tests, and discard/snapshot `IngestBatchContext` on rollback before retrying per-item inside individual transactions.

#### DATA-3: Destructive Downgrade Migration, Leaked Cursor, and Unsafe Vendor Migration
- **Location:** `app/src/main/java/com/campusfold/tracker/data/AppDatabase.kt:83,224-231,452,495-564,584`
- **Category & Confidence:** Data & State Integrity — Confirmed
- **What is wrong:** (1) `fallbackToDestructiveMigrationOnDowngrade()` (`:584`) wipes all user financial data on downgrade. (2) `MIGRATION_5_6` (`:495-564`) opens `db.query(...)` without `.use {}` / `try-finally`. (3) `MIGRATION_3_4` (`:227-231`) inserts `LOWER(TRIM(rawSmsKeyword))` into `vendors` (which has a `UNIQUE` index on `normalizedKey` at `:224`) without `OR IGNORE`. (4) `PRAGMA foreign_keys=OFF/ON` (`:83,452`) is a no-op inside Room's migration transaction.
- **How it fails / exploit path:** App downgrade deletes the database; duplicate legacy vendor keywords crash v3->v4 upgrades; an exception in v5->v6 leaks the SQLite cursor.
- **Recommended fix:** Remove `fallbackToDestructiveMigrationOnDowngrade()`, wrap `MIGRATION_5_6` cursor in `.use {}`, and use `INSERT OR IGNORE` in `MIGRATION_3_4`.

#### DATA-4: Case Mismatch in `bankKey` Between Migrations/Entities and `AccountNormalizer`
- **Location:** `AppDatabase.kt:137`, `AccountEntity.kt:55`, `AccountNormalizer.kt:24-49`, `AccountDao.kt:26-27`, `AccountAliasDao.kt:16-17`
- **Category & Confidence:** Data & State Integrity — Confirmed
- **What is wrong:** `MIGRATION_3_4` (`:137`) and `AccountEntity`'s secondary constructor (`:55`) set `bankKey` to UPPERCASE raw bank names, whereas `AccountNormalizer.normalizeBank` produces lowercase short keys (`"hdfc"`). `AccountDao.findByBankKeyAndLast4` and `AccountAliasDao.findAccountIdByAlias` compare `bankKey = :bankKey` case-sensitively.
- **How it fails / exploit path:** `DefaultEntityResolver` fails to match migrated or manually created accounts/aliases when `batchContext` is null, spawning duplicate accounts.
- **Recommended fix:** Normalize `bankKey` via `AccountNormalizer.normalizeBank` in `AccountEntity` and use `LOWER(bankKey) = LOWER(:bankKey)` in `AccountDao` and `AccountAliasDao`.

#### DATA-5: `AccountMergeManager` Non-Transactional Fallback, Incomplete `undoMerge`, and Alias PK Crash
- **Location:** `AccountMergeManager.kt:44-52,426-445,481-505`, `AccountAliasDao.kt:34-35`
- **Category & Confidence:** Data & State Integrity — Confirmed
- **What is wrong:** (1) `runInTransaction` (`:44-52`) falls back to non-transactional `block()` on `NPE`/`IllegalStateException`. (2) `undoMerge` (`:481-505`) restores the merged account but never restores the surviving account's overwritten fields (`balancePaise`, `displayName`, `type`, `last4`, `creditLimitPaise`) or the merged account's prior aliases. (3) `AccountAliasDao.reassignAliases` (`:34-35`) runs `UPDATE` on PK `(accountId, bankKey, last4)`, throwing `UNIQUE constraint failed` on overlapping aliases. (4) `undoMerge` (`:493`) passes unbounded `movedTxIds` into `IN (:transactionIds)`.
- **How it fails / exploit path:** Undoing a merge corrupts surviving account balances/metadata; merging accounts with overlapping aliases crashes; >999 moved transactions crash `undoMerge`.
- **Recommended fix:** Snapshot surviving account state and merged aliases in `MergeLogEntity`, use `INSERT OR IGNORE` + `DELETE` for alias reassignment, chunk `IN` lists, and remove the non-transactional fallback.

#### DATA-6: Silent Financial Transaction Loss on Unique Ref Collisions
- **Location:** `TransactionEntity.kt:36-37,55,59`, `TransactionDao.kt:68-72`, `MessageIngestor.kt:180,403,430`, `TransactionRepository.kt:1263-1271`
- **Category & Confidence:** Data & State Integrity — Confirmed
- **What is wrong:** `transactions` has `UNIQUE` indices on `upiRef` and `reference`, and `insertTransaction` uses `OnConflictStrategy.IGNORE` (returning `-1L`). `TransactionRepository.confirmAndSaveAlias` (`:1263-1271`) copies `tx` (`excessTx = tx.copy(id = 0, ...)`) preserving `upiRef` and `reference` verbatim, while `MessageIngestor` (`:403,430`) marks a message `"IMPORTED"` in `processed_messages` even when `insertTransaction` returns `-1L`.
- **How it fails / exploit path:** Excess split repayments and duplicate/empty `reference`/`upiRef` transactions are silently dropped (`-1L`) while being marked as imported.
- **Recommended fix:** Clear `upiRef = null, reference = null` on `excessTx`, normalize blank refs to `null`, and verify `insertedTxId > 0` before marking `IMPORTED`.

#### DATA-7: `OnConflictStrategy.REPLACE` Triggers `ON DELETE CASCADE` on Parent Tables
- **Location:** `TransactionDao.kt:74-75`, `AccountDao.kt:32-33`, `PersonDao.kt:53-57`, `VendorDao.kt:22-23`, `CategoryDao.kt:24-25`
- **Category & Confidence:** Data & State Integrity — Confirmed
- **What is wrong:** `insertAccount`, `insertPerson`, `insertCategory`, `insertVendor`, and `restoreTransactions` use `OnConflictStrategy.REPLACE`.
- **How it fails / exploit path:** In SQLite, `REPLACE` executes `DELETE` + `INSERT`, firing `ON DELETE CASCADE` on child tables (`account_aliases`, `not_same_pairs`, `split_items`, `pending_settlement_suggestions`) and `SET NULL` on `transactions`, silently destroying user splits/aliases and `VendorEntity.editedFields`.
- **Recommended fix:** Replace `OnConflictStrategy.REPLACE` with `OnConflictStrategy.ABORT`/`IGNORE` + `@Update` (or `@Upsert`) on all FK parent tables.

#### APP-1: `KeystoreHelper` Silently Falls Back to Plaintext and Accepts Unencrypted Payloads
- **Location:** `app/src/main/java/com/campusfold/tracker/util/KeystoreHelper.kt:70-73,82-84,90-92`
- **Category & Confidence:** Security / Crypto — Confirmed
- **What is wrong:** `encrypt()` catches any `Exception` and returns `"PLAIN:$plainText"`. `decrypt()` accepts `"PLAIN:"` and returns raw `encryptedPayload` when `ivLength != GCM_IV_LENGTH_BYTES && ivLength <= 0`. (Currently dead code with no callers.)
- **How it fails / exploit path:** Keystore errors or locked-device state cause secrets to be persisted in plaintext, and forged/malformed payloads with `ivLength <= 0` bypass decryption.
- **Recommended fix:** Fail closed in `encrypt()` (return `Result`/throw), remove `"PLAIN:"` and raw-payload fallbacks in `decrypt()`, and enforce `ivLength == GCM_IV_LENGTH_BYTES`.

#### APP-2: `ModelDownloader` Allows HTTP Redirect Downgrade Without SHA-256 Pinning
- **Location:** `app/src/main/java/com/campusfold/tracker/ai/ModelDownloader.kt:72-97`, `AiModelCatalog.kt:62,87`
- **Category & Confidence:** Security / Network — Confirmed
- **What is wrong:** `downloadModel` follows up to 7 HTTP redirects to any `Location` URL without checking `https://` or an allowed host list, while `AiModelCatalog.QWEN_0_5B` and `GEMMA3_1B` have `pinnedSha256 = ""`.
- **How it fails / exploit path:** A compromised endpoint or MITM on a redirect can downgrade to `http://` or redirect to an arbitrary host and serve a tampered model file whenever `pinnedSha256` is blank.
- **Recommended fix:** Require `urlObj.protocol.equals("https", ignoreCase = true)` and allowlisted hosts (`huggingface.co`/`*.hf.co`) on every hop, and require non-blank `pinnedSha256` for all downloadable models.

#### APP-3: Prompt Injection and Greedy JSON Extraction in AI Fallback
- **Location:** `app/src/main/java/com/campusfold/tracker/ai/AiFallbackService.kt:81-95,137-141,175-184,218-223,257-260,298-303,339`, `LocalAiManager.kt:391,476-487,556-561`
- **Category & Confidence:** Security / AI Prompt Injection — Confirmed
- **What is wrong:** Untrusted SMS/email/merchant strings are interpolated directly inside quoted LLM prompt templates, and JSON extraction uses greedy `substringAfter("{").substringBeforeLast("}")` (`AiFallbackService.kt:339`).
- **How it fails / exploit path:** Crafted SMS/email bodies can break out of quotes to hijack extracted `amount`, `type`, `merchant`, or `category`, which `AiFallbackService` caches in `AiCacheDao`.
- **Recommended fix:** Strip/escape control characters, wrap untrusted text in explicit delimiter tags (`<untrusted_input>...</untrusted_input>`), and parse strictly the first balanced JSON object.

#### APP-4: `runBlocking` Inside Suspend Functions and Async `.apply()` in `CrashLoopGuard`
- **Location:** `app/src/main/java/com/campusfold/tracker/ai/CrashLoopGuard.kt:135,139,142,164-166,210-212`
- **Category & Confidence:** Concurrency / Crash-Loop Guard — Confirmed
- **What is wrong:** `performOneTimeCleanupIfNeeded` and `markLoadSuccess` are `suspend` functions that invoke `kotlinx.coroutines.runBlocking` inside callbacks to write DataStore; `markLoadStarted` uses async `SharedPreferences.edit().apply()`.
- **How it fails / exploit path:** `runBlocking` blocks caller/IO threads inside coroutines, and async `.apply()` may not flush `KEY_LOAD_IN_PROGRESS` before a native crash in `:ai`, defeating the crash-loop guard.
- **Recommended fix:** Make `performOneTimeCleanup` and `markLoadSuccess` `suspend` directly (removing `runBlocking`), and use `.commit()` in `markLoadStarted`.

#### APP-5: `RemoteAiEngine` Continuation Race, Missing Timeout, and Swallowed Cancellation
- **Location:** `app/src/main/java/com/campusfold/tracker/ai/RemoteAiEngine.kt:52,108-126,152-156,219-224,273-274`
- **Category & Confidence:** Concurrency / Lifecycle — Confirmed
- **What is wrong:** `loadModelContinuation` is an unsynchronized mutable field accessed from `Dispatchers.IO` and `Main` (`ClientHandler` / `ServiceConnection`), `loadModel()` has no timeout, and `complete()` catches `Throwable` (`:219`), swallowing external `CancellationException`.
- **How it fails / exploit path:** Concurrent `loadModel` calls or `onServiceDisconnected` racing with `MSG_STATUS_UPDATE` can double-resume (`IllegalStateException`) or leak the continuation indefinitely; `complete()` breaks structured cancellation.
- **Recommended fix:** Store `loadModelContinuation` in an `AtomicReference` with `getAndSet(null)`, wrap `loadModel()` in `withTimeout`, and rethrow `CancellationException` when `e !is TimeoutCancellationException`.

#### APP-6: Unsynchronized Native Inference and Async `onDestroy()` in `AiService`
- **Location:** `app/src/main/java/com/campusfold/tracker/ai/AiService.kt:205,215,291-299`
- **Category & Confidence:** Concurrency / Native Lifecycle — Confirmed
- **What is wrong:** `handleComplete` reads `conversation` and `engine` without `lifecycleMutex` while `handleLoadModel`/`handleReset` can close and null them concurrently; `maxTokens` from `MSG_COMPLETE` is ignored; `onDestroy()` launches an async coroutine to close resources and never cancels `serviceScope`.
- **How it fails / exploit path:** Concurrent reset/load during inference causes NPE or native use-after-close crashes in LiteRT-LM; `onDestroy()` can return before native `Engine`/`Conversation` are closed.
- **Recommended fix:** Guard inference with `lifecycleMutex` (or a dedicated single-thread executor), apply `maxTokens`, and synchronously close resources + cancel `serviceScope` in `onDestroy()`.

#### UI-1: DataStore Backup Exclusion Uses Wrong Domain (`sharedpref` vs `file`)
- **Location:** `app/src/main/res/xml/backup_rules.xml:6`, `app/src/main/res/xml/data_extraction_rules.xml:7,13`
- **Category & Confidence:** Security / Privacy — Confirmed
- **What is wrong:** Both backup configs specify `<exclude domain="sharedpref" path="campus_fold_prefs.preferences_pb" />`, which targets `shared_prefs/` instead of `files/datastore/`.
- **How it fails / exploit path:** DataStore preferences (including Gmail sync metadata and custom senders) are included in Android cloud backups and device-to-device transfers.
- **Recommended fix:** Change both rules to `<exclude domain="file" path="datastore/campus_fold_prefs.preferences_pb" />`.

#### UI-2: "Use Bank Balance" Corrupts Account Anchor Fields
- **Location:** `app/src/main/java/com/campusfold/tracker/ui/screens/AccountsScreen.kt:309-316,358-365`, `TransactionViewModel.kt:1717`
- **Category & Confidence:** Correctness / State — Confirmed
- **What is wrong:** `onUseBankBalance` calls `viewModel.updateAccountAnchor(account.id, account.balancePaise, account.balancePaise, account.balanceAsOf)`, passing `balancePaise` as both `balancePaise` and `owedPaise`, while `TransactionViewModel.kt:1717` hardcodes `BalanceSource.MANUAL`.
- **How it fails / exploit path:** Using the detected bank balance sets `openingOwedPaise` on bank accounts (or `openingBalancePaise` on credit cards) to a bogus non-zero value and marks an auto-detected anchor as manual.
- **Recommended fix:** Pass `0L` for `owedPaise` on bank accounts, `0L` for `balancePaise` on credit cards, and `BalanceSource.AUTO`.

#### UI-3: Nested `ModalBottomSheet` in AI Coach
- **Location:** `app/src/main/java/com/campusfold/tracker/ui/CampusFoldApp.kt:247-258`, `app/src/main/java/com/campusfold/tracker/ui/sheets/AiCoachSheet.kt:111-118`
- **Category & Confidence:** UI / Navigation — Confirmed
- **What is wrong:** `CampusFoldApp` wraps `AiCoachSheet` inside a `ModalBottomSheet`, and `AiCoachSheet` renders its own `ModalBottomSheet`.
- **How it fails / exploit path:** Opening AI Coach renders double scrims and double drag handles, and dismissing the inner sheet leaves the outer sheet open.
- **Recommended fix:** Remove the outer `ModalBottomSheet` wrapper in `CampusFoldApp.kt:248-257`.

#### UI-4: Missing `remember` Keys in `TransactionDetailBottomSheet`
- **Location:** `app/src/main/java/com/campusfold/tracker/ui/sheets/TransactionDetailBottomSheet.kt:130-145`
- **Category & Confidence:** Correctness / State — Confirmed
- **What is wrong:** Form states (`amountText`, `friendlyVendor`, `descriptionText`, `selectedCategoryId`, `selectedAccountId`, `selectedType`, `paymentMode`, `splitList`) use `remember { ... }` without a `transaction.id` key.
- **How it fails / exploit path:** Recomposition with a different `transaction` retains stale amounts, vendors, or splits from the previously viewed transaction.
- **Recommended fix:** Key every `remember` block on `transaction.id` (e.g., `remember(transaction.id) { ... }`).

#### PARSE-1: Deposits, Payments Received, and Refunds Misclassified as `TransactionType.CREDIT`
- **Location:** `NavyFederalParser.kt:78-89`, `JuspayParser.kt:98-110`, `AMEXBankParser.kt:42-44`, `OneCardParser.kt:44-46`, `UtkarshBankParser.kt:52-55`
- **Category & Confidence:** Correctness — Confirmed
- **What is wrong:** `TransactionType.CREDIT` denotes credit card spend, yet `NavyFederalParser` returns `CREDIT` for `"payment received"`/`"deposit"`, `JuspayParser` returns `CREDIT` for `"credited"`/`"refunded"`/`"received"`, and `AMEXBankParser`/`OneCardParser`/`UtkarshBankParser` unconditionally return `CREDIT` even on refunds/reversals.
- **How it fails / exploit path:** Income, deposits, and card refunds are recorded as credit card expenses, inflating spend and corrupting balances.
- **Recommended fix:** Return `TransactionType.INCOME` for deposits, payments received, refunds, and credits; reserve `CREDIT` for non-refund credit card spend.

#### PARSE-2: `isTransactionMessage` Admits OTPs and Promos Before `super.isTransactionMessage`
- **Location:** `ICICIBankParser.kt:625-643`, `PNBBankParser.kt:407-415`, `SliceParser.kt:69-71`, `CBEBankParser.kt:225-240`, `EverestBankParser.kt:194-210`, `LaxmiBankParser.kt:123-136`, `ZemenBankParser.kt:240-257`, `TelebirrParser.kt:307-322`, `IPPBParser.kt:144-156`, `JuspayParser.kt:134-148`, `NMBBankParser.kt:183-208`
- **Category & Confidence:** Correctness — Confirmed
- **What is wrong:** Subclasses return `true` early on generic words (`"inr"`, `"register for e-statement"`, `"sent"`, `"dear"`, `"your account"`, `"never share password"`, `"updated balance is"`, `"withdrawn"`), bypassing base OTP/promo/failure filters.
- **How it fails / exploit path:** OTPs, promotional messages, and balance reminders are ingested as real financial transactions.
- **Recommended fix:** Call `if (isNonTransactionMessage(message)) return false` at the top of `isTransactionMessage` and remove non-transactional tokens (`"dear"`, `"never share password"`, `"register for e-statement"`, bare `"inr"`/`"sent"`).

#### PARSE-3: Missing `SaudiTransactionMessageGuards` / `isNonTransactionMessage` Across 43 Parsers
- **Location:** `AlinmaBankParser.kt:203-223`, `BSFBankParser.kt:138-152`, `SabbBankParser.kt:189-206`, `AlRajhiBankParser.kt:309-343,387-398`; plus `AUBankParser`, `AwashBankParser`, `BankOfBarodaParser`, `BankOfIndiaParser`, `BancolombiaParser`, `BPCEParser`, `CentralBankOfIndiaParser`, `ChaseBankParser`, `CIBEgyptParser`, `CitiBankParser`, `CityUnionBankParser`, `CrdbBankParser`, `DOPBankParser`, `EmiratesNBDParser`, `EquitasBankParser`, `FaysalBankParser`, `FederalBankParser`, `GreaterBankParser`, `HDFCMutualFundParser`, `HSBCBankParser`, `IndianOverseasBankParser`, `JioPaymentsBankParser`, `JKBankParser`, `KeralaGraminBankParser`, `LivBankParser`, `MashreqBankParser`, `MixxByYasParser`, `NSDLPaymentsBankParser`, `OldHickoryParser`, `OneCardParser`, `PriorbankParser`, `SampathBankParser`, `SaraswatBankParser`, `SBIBankParser`, `SouthIndianBankParser`, `StandardBankMozambiqueParser`, `StandardCharteredBankParser`, `UnionBankParser`, `YesBankParser`
- **Category & Confidence:** Correctness — Confirmed
- **What is wrong:** These parsers omit `SaudiTransactionMessageGuards` / `isNonTransactionMessage` (e.g., `EmiratesNBDParser` and `FaysalBankParser` have zero OTP/failure/promo checks) or short-circuit before `super`.
- **How it fails / exploit path:** Declined/failed transactions, OTPs, and marketing SMS pass `isTransactionMessage` and create phantom expenses.
- **Recommended fix:** Enforce `SaudiTransactionMessageGuards` for Saudi parsers and `if (isNonTransactionMessage(message)) return false` at the start of all `isTransactionMessage` overrides.

#### PARSE-4: `CBEBankParser` Captures Account Balance as Transaction Amount
- **Location:** `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/CBEBankParser.kt:39-52`
- **Category & Confidence:** Correctness — Confirmed
- **What is wrong:** When `?id=` appears in the SMS, `debitedWithBalancePattern` captures `Your Current Balance is ETB ([0-9,]+(?:\.[0-9]{2})?)` as the transaction `amount`.
- **How it fails / exploit path:** The user's entire remaining bank balance is recorded as an expense.
- **Recommended fix:** Capture the debited/transferred amount from the debit clause instead of the current-balance clause.

---

### Medium

#### BT-6: 54/121 App Files and 9 Bank Parsers Have Zero Unit Tests
- **Location:** `app/src/test/`, `parser-core/src/test/`, `ParserTestUtils.kt:104-107`
- **Category & Confidence:** Test Coverage Gaps — Confirmed
- **What is wrong:** 54/121 files under `app/src/main/` (including `KeystoreHelper`, `BackupManager`, `TransactionViewModel`, `InboxSmsScanner`, `SmsReceiver`, `SmsScanWorker`, `GmailNotificationListenerService`, `AppPreferences`, `LocalAiEngine`, `RemoteAiEngine`, `ModelDownloader`, `MIGRATION_5_6`) and 9 Indian bank parsers (`DBSBankParser`, `IDBIBankParser`, `IndianOverseasBankParser`, `IPPBParser`, `JioPaymentsBankParser`, `JKBankParser`, `LazyPayParser`, `OneCardParser`, `UtkarshBankParser`) have no tests. `ParserTestUtils.kt:104-107` also passes without checking fields when `expected == null`.
- **How it fails / exploit path:** Crypto fallbacks, backup/restore, v5->v6 migration, and 9 bank parsers can regress silently.
- **Recommended fix:** Add unit tests for critical app components, `MIGRATION_5_6`, and the 9 untested parsers; enforce assertions in `ParserTestUtils`.

#### BT-7: Outdated `targetSdk = 34`, Missing Version Catalog, and Stale Dependencies
- **Location:** `app/build.gradle.kts:14,79-122`
- **Category & Confidence:** Build / Dependencies — Confirmed
- **What is wrong:** `targetSdk = 34` (Lint `OldTargetApi`), no `gradle/libs.versions.toml`, and outdated dependencies (`litertlm-android` 0.16.1, `compose-bom` 2024.06.00, `work-runtime-ktx` 2.9.1, `room` 2.8.4, `datastore` 1.1.1).
- **How it fails / exploit path:** Play Store target-API compliance risk and missed upstream security/bug fixes.
- **Recommended fix:** Bump `targetSdk = 35`, centralize dependencies in `gradle/libs.versions.toml`, and upgrade outdated libraries.

#### BT-8: Deprecated Exported Service in Manifest, Docs Drift, and Stripped License Notices
- **Location:** `AndroidManifest.xml:37-46`, `app/build.gradle.kts:65-69`, `README.md:136,150`, `THIRD_PARTY_NOTICES.md:10-21`
- **Category & Confidence:** Manifest / Licensing & Docs — Confirmed
- **What is wrong:** `README.md` & `CHANGELOG.md` claim `GmailNotificationListenerService` was removed, yet `AndroidManifest.xml:37-46` still declares it (`exported="true"`). `README.md:150` lists nonexistent `Jakarta / JavaMail`, and `packaging.resources.excludes` strips `META-INF/LICENSE*` and `META-INF/NOTICE*` despite AGPL-3.0 notices in `THIRD_PARTY_NOTICES.md`.
- **How it fails / exploit path:** Dead exported service surface, misleading docs, and AGPL-3.0 notice stripping in packaged APKs.
- **Recommended fix:** Remove `GmailNotificationListenerService` from manifest if deprecated (or update docs), remove nonexistent JavaMail references, and preserve license/notice files.

#### DATA-8: Unbounded `IN (:ids)` Queries Crash Above 999 Transactions
- **Location:** `TransactionDao.kt:111,120,123,126`, `TransactionRepository.kt:173-214`
- **Category & Confidence:** Correctness / Resource Safety — Confirmed
- **What is wrong:** `bulkDeleteTransactions`, `bulkRecategorizeTransactions`, and `bulkMoveTransactionsToAccount` pass unbounded `ids` lists to `WHERE id IN (:ids)`.
- **How it fails / exploit path:** Selecting >999 transactions exceeds `SQLITE_MAX_VARIABLE_NUMBER` and throws `SQLiteException: too many SQL variables`.
- **Recommended fix:** Chunk `ids` into batches of 500 inside `db.withTransaction`.

#### DATA-9: Fragile `editedFields` Substring Checks and Nullable `repository` Skipping Settlements
- **Location:** `MessageIngestor.kt:149,301-336,409-413,474`
- **Category & Confidence:** Data & State Integrity — Confirmed
- **What is wrong:** `MessageIngestor:301-336` checks `editedFields.contains("type")` via raw substring instead of JSON parsing; `:149` bypasses `batchContext?.autoAcceptAi`; `:409-413` silently skips `handleIncomeSettlement` / `handleOutgoingRepaymentSuggestion` when `repository == null`.
- **How it fails / exploit path:** Missed auto-settlements when `repository` is null and false-positive sticky-edit skips during enrichment.
- **Recommended fix:** Use `TransactionRepository.parseEditedFields(...)`, read `batchContext?.autoAcceptAi`, and inject DAOs directly instead of nullable `repository`.

#### DATA-10: Floating-Point Insight Math and Stale Flow Time Bounds
- **Location:** `TransactionRepository.kt:1380-1396,1634-1707`, `AppPreferences.kt:21,408-427`
- **Category & Confidence:** Money Math & Timezone/Currency — Confirmed
- **What is wrong:** `getBurnRateWarnings` and `calculateWeekOverWeekSpike` compute differences in `Double`; `acceptReviewItem` reads `amount` as `Double`; `OVERALL_MONTHLY_BUDGET` is stored as `Double`; `getCurrentMonthCategorySpending()`, `getBurnRateWarnings()`, and `highFrequencyLeaks` capture `getMonthTimeBounds()` / `System.currentTimeMillis()` once at Flow creation.
- **How it fails / exploit path:** Floating-point rounding drift and stale date ranges in long-lived sessions across midnight/month-end.
- **Recommended fix:** Compute insights and store budgets in `Long` paise, support `amountPaise` in `acceptReviewItem`, and compute time bounds dynamically per collection.

#### DATA-11: Divergent Category Budget Update Methods
- **Location:** `TransactionRepository.kt:327-336,1599-1605`
- **Category & Confidence:** Data & State Integrity — Confirmed
- **What is wrong:** `setCategoryBudget(categoryId, budgetPaise)` updates `editedFields` but skips `BudgetAlertEvaluator`, whereas `updateCategoryBudget(categoryId, budget)` takes `Double`, runs alerts, and skips `editedFields`.
- **How it fails / exploit path:** Budget alerts or sticky-edit flags are skipped depending on which method the UI invokes.
- **Recommended fix:** Unify into a single `Long` paise method that updates `editedFields` and triggers `BudgetAlertEvaluator`.

#### DATA-12: Duplicate Categories Race and `Int.MIN_VALUE` Hash Crash
- **Location:** `EntityResolver.kt:296-302,363-388`, `CategoryEntity.kt:8`
- **Category & Confidence:** Data & State Integrity — Confirmed
- **What is wrong:** `categories` has no `UNIQUE` index on `name`; `EntityResolver.kt:376` computes `Math.abs(categoryName.hashCode()) % categoryColors.size` (negative on `Int.MIN_VALUE`); `:301` uses `OnConflictStrategy.REPLACE` on `insertVendor`.
- **How it fails / exploit path:** Concurrent SMS/Gmail sync inserts duplicate categories; `Int.MIN_VALUE` hash throws `IndexOutOfBoundsException`.
- **Recommended fix:** Add a `UNIQUE` index on `categories(name)`, mask with `and 0x7fffffff`, and use `OnConflictStrategy.IGNORE` for new vendor inserts.

#### DATA-13: Missing Split Bounds Validation and Fragile Balance Direction Heuristics
- **Location:** `TransactionRepository.kt:468-484,773-778,827-832`
- **Category & Confidence:** Data & State Integrity — Confirmed
- **What is wrong:** `addTransaction` and `editTransactionWithSplits` do not validate `split.amountOwedPaise >= 0` or `totalSplitOwedPaise <= amountPaise`. `computeDerivedAccountBalance` (`:468-484`) infers credit vs debit for `SPLIT_SETTLEMENT` and `OWN_TRANSFER` via substring checks (`contains("from", ignoreCase = true)`).
- **How it fails / exploit path:** Negative splits inflate `myActualSharePaise`; renaming a vendor to contain `"from"` flips a debit into a credit in derived account balances.
- **Recommended fix:** Enforce split bounds and store explicit direction/sign metadata on `TransactionEntity`.

#### DATA-14: Empty `catch` Blocks Swallow Ingestion and Review Failures
- **Location:** `TransactionRepository.kt:345-348,714-722`, `EntityResolver.kt:410-420`, `MessageIngestor.kt:425-427`
- **Category & Confidence:** Correctness & Error Handling — Confirmed
- **What is wrong:** Silent `catch (_: Exception) {}` blocks swallow failures in `acceptAllHighConfidenceReviewItems`, `autoCategorizeOrResolve`, `queueReviewItem`, and budget alert evaluation.
- **How it fails / exploit path:** Review items, vendor mappings, and budget alerts fail silently without logs or telemetry.
- **Recommended fix:** Log exceptions (`Log.w`/`Log.e`) and propagate or surface non-recoverable errors.

#### APP-7: Unconditional Sender Logging and Unencrypted Diagnostic Sharing
- **Location:** `SmsReceiver.kt:56`, `AiDiagnostics.kt:109-113,182-231`
- **Category & Confidence:** Security / Privacy — Confirmed
- **What is wrong:** `SmsReceiver` logs `sender` unconditionally via `Log.d`; `AiDiagnostics` persists uncaught traces/details in unencrypted `SharedPreferences` and exports them via `ACTION_SEND`.
- **How it fails / exploit path:** SMS senders leak to logcat in release builds; exception messages containing SMS/account snippets are persisted in plaintext and shareable externally.
- **Recommended fix:** Gate debug logs with `BuildConfig.DEBUG` / redact sender, and scrub PII before storing or exporting diagnostics.

#### APP-8: Untracked `SmsReceiver` Coroutines Race and Time Out Before AI Fallback
- **Location:** `SmsReceiver.kt:63,68-70`
- **Category & Confidence:** Concurrency / Background Race — Confirmed
- **What is wrong:** `SmsReceiver` spawns an untracked `CoroutineScope(SupervisorJob() + Dispatchers.IO)` per broadcast with `withTimeout(10_000L)` while `MessageIngestor` can invoke `AiFallbackService` (12–20s timeouts).
- **How it fails / exploit path:** Concurrent SMS broadcasts race in `MessageIngestor`/`DefaultEntityResolver`, and slow AI fallback cancels ingestion mid-flight at 10s.
- **Recommended fix:** Enqueue a `WorkManager` job (or singleton serialized queue) and defer AI fallback out of the 10s `goAsync()` window.

#### APP-9: Broken `LIMIT/OFFSET` Pagination in `InboxSmsScanner` and O(N^2) Reads in `SmsScanWorker`
- **Location:** `InboxSmsScanner.kt:109,130-148`, `SmsScanWorker.kt:109-143`
- **Category & Confidence:** Correctness / Pagination — Confirmed
- **What is wrong:** `InboxSmsScanner` embeds `LIMIT $pageSize OFFSET $offset` in `sortOrder` (rejected on strict Android 11+ `ContentResolver`s) and increments `offset += rawBatch.size` (non-blank only). `SmsScanWorker` re-queries all remaining rows on every page without `LIMIT`.
- **How it fails / exploit path:** `InboxSmsScanner` fails on Android 11+ or skips/repeats SMS when blank bodies exist; `SmsScanWorker` performs O(N^2/pageSize) cursor reads.
- **Recommended fix:** Use keyset pagination (`_ID` + `DATE`) in `InboxSmsScanner` and `ContentResolver.QUERY_ARG_LIMIT` (or a single batched cursor) in `SmsScanWorker`.

#### APP-10: `GmailNotificationListenerService` Dedup Clear, Stat Overwrite, and Crashy Fallback
- **Location:** `GmailNotificationListenerService.kt:70-77,127-146,175-180`
- **Category & Confidence:** Correctness / Dedup & State — Confirmed
- **What is wrong:** `recentKeys.clear()` wipes all 200 keys at once; `setGmailSyncStats` overwrites cumulative stats with `emailsFetched = 1`; `openSettings()` fallback `startActivity` has no `try/catch`.
- **How it fails / exploit path:** Clearing all 200 keys triggers immediate duplicate processing; cumulative sync stats are lost; missing settings activity crashes `openSettings()`.
- **Recommended fix:** Evict only the oldest entry (LRU `LinkedHashMap`), increment notification stats separately, and wrap fallback `startActivity` in `runCatching`.

#### APP-11: Notification / `PendingIntent` ID Collisions
- **Location:** `NotificationHelper.kt:47,80,91,107`
- **Category & Confidence:** Correctness / Notifications — Confirmed
- **What is wrong:** `showTransactionNotification` truncates 64-bit `transaction.timestamp.toInt()` for both `requestCode` and notification ID; `showCustomNotification` calls `System.currentTimeMillis().toInt()` twice.
- **How it fails / exploit path:** Collisions overwrite notifications or reuse stale `PendingIntent`s; `showCustomNotification` can pass mismatched IDs.
- **Recommended fix:** Use `transaction.id.toInt()` (or stable unique IDs) and capture `System.currentTimeMillis().toInt()` once.

#### APP-12: `MessageExtractor` Double-Runs `AxisBankEmailParser` Without `isConflict` Check
- **Location:** `MessageExtractor.kt:209,417-424,540-571`, `AxisBankEmailParser.kt:302-305`
- **Category & Confidence:** Correctness / Parser Logic — Confirmed
- **What is wrong:** If `AxisBankEmailParser.parse` returns `null` in Step 2, Step 4 (`:540`) calls it again and omits `if (emailParsed.isConflict)` (`:547`). Also `MessageExtractor:417-424` converts `BigDecimal` to `Double`, and `AxisBankEmailParser:302-305` uses `Locale.getDefault()`.
- **How it fails / exploit path:** Conflicting debit/credit emails can emit a `0`-paise transaction in Step 4; non-US locales can misparse dates.
- **Recommended fix:** Skip re-running `AxisBankEmailParser` in Step 4, check `isConflict`, convert `BigDecimal` directly via `movePointRight(2)`, and use `Locale.US`.

#### UI-5: Floating-Point Truncation to Paise Across UI Screens
- **Location:** `AccountsScreen.kt:1027`, `SplitsScreen.kt:459`, `VendorsCategoriesScreen.kt:2131`, `OnboardingScreen.kt:1042`
- **Category & Confidence:** Money Math — Confirmed
- **What is wrong:** `(amount * 100).toLong()` truncates IEEE-754 floats (e.g., `19.99 * 100` -> `1998L`), and `OnboardingScreen.kt:1042` uses `balancePaise / 100` integer division.
- **How it fails / exploit path:** Edited balances, splits, and budgets silently lose 1 paisa or truncate fractional rupees.
- **Recommended fix:** Use `CurrencyUtils.rupeesToPaise(amount)` and `CurrencyUtils.paiseToRupees`.

#### UI-6: Double-Submit and Missing Validation in `AddTransactionSheet` and `SplitExpenseSheet`
- **Location:** `AddTransactionSheet.kt:655-697`, `SplitExpenseSheet.kt:435-454`
- **Category & Confidence:** Correctness / Idempotency — Confirmed
- **What is wrong:** `AddTransactionSheet` has no submit lock on "Save Transaction", allows `TRANSFER`/`CC_BILL` with null or identical source/target accounts, and enables Save for `0.001` (`> 0.0`) while `amountPaise <= 0L` silently returns. `SplitExpenseSheet` allows saving when `friendsTotalOwed > totalAmount`.
- **How it fails / exploit path:** Rapid double-tap creates duplicate transactions; self-transfers or over-allocated splits corrupt balances.
- **Recommended fix:** Add an `isSubmitting` guard, validate `rupeesToPaise > 0L` and distinct non-null accounts for transfers, and disable Save in `SplitExpenseSheet` when `friendsTotalOwed > totalAmount`.

#### UI-7: Stale Gmail Permission Status and Premature WorkManager Completion in Onboarding
- **Location:** `OnboardingScreen.kt:109,124-152,785`, `GmailSyncDialog.kt:31,133`
- **Category & Confidence:** Correctness / Lifecycle — Confirmed
- **What is wrong:** Returning from Notification Listener settings never calls `viewModel.refreshGmailNotificationStatus()`. `OnboardingScreen:124-152` immediately acts on a stale `SUCCEEDED` `WorkInfo` from an earlier scan when `isScanningInbox` becomes `true`.
- **How it fails / exploit path:** UI remains stuck on "Permission Needed", and re-running inbox scan immediately treats the previous scan as complete.
- **Recommended fix:** Refresh status on `ON_RESUME` via `DisposableEffect` and track the newly enqueued work ID.

#### UI-8: Sunday Week-Boundary Bug in `HomeSpendingTile`
- **Location:** `app/src/main/java/com/campusfold/tracker/ui/components/HomeSpendingTile.kt:84-92`
- **Category & Confidence:** Correctness / Calendar — Confirmed
- **What is wrong:** `cal.add(Calendar.WEEK_OF_YEAR, weekOffset)` runs before `cal.firstDayOfWeek = Calendar.MONDAY; cal.set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)`.
- **How it fails / exploit path:** On Sundays in US locale (`firstDayOfWeek == SUNDAY`), setting `DAY_OF_WEEK = MONDAY` jumps forward to next Monday (future), displaying ₹0 for "This Week".
- **Recommended fix:** Use `LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))` or set `firstDayOfWeek` before computing bounds.

#### UI-9: Period-Mismatched Totals and Stale Dialog/Card State
- **Location:** `HomeSpendingTile.kt:125,310,322`, `AnalyticsScreen.kt:812,859-873,959`, `HomeScreen.kt:227-228`
- **Category & Confidence:** Correctness / State — Confirmed
- **What is wrong:** `HomeSpendingTile` displays all-time `netOverview` split totals inside the period card; `AnalyticsScreen` feeds weekly/past-month spend into monthly budget cards while `BurnRateWarningCard` stays current-month, and `categoryToEditBudget` `remember` lacks a `cat.categoryId` key; `HomeScreen:228` omits `log.undoneAt == null`.
- **How it fails / exploit path:** Users see mismatched period numbers, edit the wrong category budget, or see undone merge banners.
- **Recommended fix:** Align labels/data to the selected period, key `remember(cat.categoryId)`, and check `log.undoneAt == null`.

#### UI-10: `TransactionViewModel.editTransaction` Data-Loss Fallback & Non-Reactive State
- **Location:** `TransactionViewModel.kt:522-525,674-692,1195,1658,1674-1706`, `AddTransactionSheet.kt:63-65`
- **Category & Confidence:** Correctness / ViewModel — Confirmed
- **What is wrong:** `editTransaction` reads `allTransactions.value` (empty if `WhileSubscribed(5000)` stopped), falling back to a new `TransactionEntity` that wipes `accountId`/`rawMerchant`/`rawSms`/timestamp. `totalCreditCardAvailable` is a non-StateFlow getter, 7 methods instantiate `AppPreferences` repeatedly, and `AddTransactionSheet` uses `collectAsState()`.
- **How it fails / exploit path:** Editing a transaction when `allTransactions` is unsubscribed overwrites its account, SMS, and timestamp.
- **Recommended fix:** Load the transaction from `repository` by ID, expose `StateFlow` for `totalCreditCardAvailable`, reuse `prefs`, and use `collectAsStateWithLifecycle()`.

#### UI-11: Competing Intents, Invalid Rule Defaults, and Clipped Crash Trace
- **Location:** `AiCoachSheet.kt:352-356`, `RulesScreen.kt:953,1252`, `DiagnosticsScreen.kt:120-133`
- **Category & Confidence:** Correctness / UX — Confirmed
- **What is wrong:** `AiCoachSheet` launches browser `ACTION_VIEW` and `modelPickerLauncher` in the same click; `AddRuleDialog` pre-fills `actionValue` with the first category for `MERCHANT`/`BLOCK` and allows blank `actionValue` for `SET`/`APPEND`; `DiagnosticsScreen` clips `crashTrace` inside `heightIn(max = 140.dp)` without `verticalScroll`.
- **How it fails / exploit path:** Users get conflicting intents, malformed rules, and truncated crash diagnostics.
- **Recommended fix:** Separate browser and file-picker buttons, validate `actionValue`, and add `verticalScroll`.

#### PARSE-5: `CharlesSchwabParser` Matches `"$"` Before Multi-Char Currency Prefixes
- **Location:** `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/CharlesSchwabParser.kt:19-34`
- **Category & Confidence:** Correctness — Confirmed
- **What is wrong:** `symbolToCurrencyMap` checks `"$"` before `"C$"`, `"A$"`, and `"S$"`.
- **How it fails / exploit path:** `"C$100"`, `"A$100"`, and `"S$100"` all match `"$"` and return `"USD"` instead of `CAD`/`AUD`/`SGD`.
- **Recommended fix:** Order multi-character prefixes (`"C$"`, `"A$"`, `"S$"`) before `"$"`.

#### PARSE-6: `BPCEParser` Fails on Thousands Separators
- **Location:** `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BPCEParser.kt:29-35`
- **Category & Confidence:** Correctness — Confirmed
- **What is wrong:** `Regex("""de\s+([0-9,]+(?:\.\d{2})?)\s+EUR""")` + `replace(",", ".")` turns `"1,234.56 EUR"` into `"1.234.56"` and fails to match `"1.234,56 EUR"`.
- **How it fails / exploit path:** `BigDecimal("1.234.56")` throws `NumberFormatException` and returns `null`, dropping transactions >= 1,000 EUR.
- **Recommended fix:** Normalize European and English thousands/decimal separators explicitly before `BigDecimal(...)`.

#### PARSE-7: Locale-Dependent `.lowercase()` / `.uppercase()` Without `Locale.ROOT`
- **Location:** `BankParser.kt:134,146,262,290,553,628`, `IPPBParser.kt:14,71,134,145`, and 100+ bank parsers
- **Category & Confidence:** Correctness / Locale — Confirmed
- **What is wrong:** Calling `.lowercase()` / `.uppercase()` without `Locale.ROOT` uses the device's default locale.
- **How it fails / exploit path:** Under Turkish locale (`tr_TR`), `"I".lowercase()` -> `"ı"` and `"i".uppercase()` -> `"İ"`, breaking ASCII keyword/sender checks (`"INR"`, `"CREDITED"`, `"ICICI"`).
- **Recommended fix:** Pass `Locale.ROOT` to all `.lowercase(Locale.ROOT)` / `.uppercase(Locale.ROOT)` calls.

#### PARSE-8: `EverestBankParser` Greedily Claims All 7–10 Digit Numeric Senders
- **Location:** `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/EverestBankParser.kt:19`
- **Category & Confidence:** Correctness / Routing — Confirmed
- **What is wrong:** `sender.matches(Regex("""^\d{7,10}$"""))` matches any 7–10 digit numeric sender.
- **How it fails / exploit path:** Any bank with a 7–10 digit numeric sender registered after `EverestBankParser` in `BankParserFactory` is shadowed.
- **Recommended fix:** Restrict `EverestBankParser.canHandle` to Everest-specific senders or require Everest content markers.

#### PARSE-9: `BankParser.parse` Does Not Reject Zero or Negative Amounts
- **Location:** `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BankParser.kt:60-63`
- **Category & Confidence:** Correctness — Confirmed
- **What is wrong:** `parse` only checks `amount == null`, allowing `0` or negative `BigDecimal` values.
- **How it fails / exploit path:** Any subclass regex matching `0.00` or a negative number emits a bogus `ParsedTransaction`.
- **Recommended fix:** Reject `amount <= BigDecimal.ZERO` in `BankParser.parse` (with an explicit opt-in only for `BALANCE_UPDATE` where needed).

#### PARSE-10: Nested Quantifier ReDoS in `DiscoverCardParser`
- **Location:** `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/DiscoverCardParser.kt:60`
- **Category & Confidence:** Performance / ReDoS — Confirmed
- **What is wrong:** `Regex("""at\s+([^\s]+(?:\s+[^\s]*)*?)(?:\s+on|\s+Text|$)""", RegexOption.IGNORE_CASE)` nests `(?:\s+[^\s]*)*?` where `[^\s]*` can match empty.
- **How it fails / exploit path:** Pathological input can trigger catastrophic backtracking.
- **Recommended fix:** Replace with `Regex("""at\s+(.+?)(?=\s+(?:on|Text)\b|$)""", RegexOption.IGNORE_CASE)`.

---

### Low

#### BT-9: Unescaped Colon in `local.properties` Breaks Lint
- **Location:** `local.properties:1`
- **Category & Confidence:** Build / Lint — Confirmed
- **What is wrong:** `sdk.dir=C:\Users\sahil\AppData\Local\Android\Sdk` triggers Lint `[PropertyEscape]` error (exit code 1).
- **How it fails / exploit path:** `./gradlew :app:lintDebug` fails on Windows machines with unescaped `C:\`.
- **Recommended fix:** Escape the colon (`C\:\\Users\\...`) or use forward slashes (`C:/Users/...`).

#### BT-10: 46 Lint Warnings and Kotlin Deprecation Warnings
- **Location:** `FoldTransactionFeedCard.kt:37`, `AppDatabase.kt:584`, `colors.xml:3-11`, `strings.xml:2`, `HDFCBankParser.kt:643,714`
- **Category & Confidence:** Code Hygiene / Lint — Confirmed
- **What is wrong:** 46 Lint warnings (`StaticFieldLeak` on `LocalAiManager.remoteEngine`, `ConstantLocale`, `DefaultLocale`, `ObsoleteSdkInt`, 9 `UnusedResources`, `ApplySharedPref`) and Kotlin deprecation warnings.
- **How it fails / exploit path:** Context leak, stale locale formatting, and APK bloat.
- **Recommended fix:** Fix `StaticFieldLeak`, replace `Locale.getDefault()`/`SimpleDateFormat` warnings, and prune unused resources.

#### DATA-15: Full-Table Loads, Duplicate Vendor Call, and Wrong Review Query
- **Location:** `TransactionRepository.kt:575,583-584,995,1010,1336,1550,1804`
- **Category & Confidence:** Performance / Dead Code — Confirmed
- **What is wrong:** Backfills/unlinks call `getAllTransactionsSync()`; `getPendingReviewItemsList()` fetches all review items instead of `getPendingReviewItemsSync()`; `backfillTransactionsForVendor` calls `findMatchingVendor` twice identically; redundant `accountId?.takeIf`.
- **How it fails / exploit path:** Unnecessary memory/CPU overhead on large histories.
- **Recommended fix:** Use `getPendingReviewItemsSync()`, SQL-filter/paginate backfills, and remove the duplicate call.

#### DATA-16: Over-Broad Substring Matching in `AccountNormalizer`
- **Location:** `AccountNormalizer.kt:23-45`
- **Category & Confidence:** Correctness — Confirmed
- **What is wrong:** `lower.contains("yes")` and `lower.contains("bob")` match unrelated names (`"Hayes"`, `"Bob"`), while `lower.contains("sc ")` misses `"SC"`.
- **How it fails / exploit path:** Misclassifies bank keys/names.
- **Recommended fix:** Use word-boundary regexes (`\byes\b`, `\bbob\b`, `\bsc\b`).

#### APP-13: Hardcoded Personal Account Last-4 Digits in `CampusSmsParser`
- **Location:** `app/src/main/java/com/campusfold/tracker/util/CampusSmsParser.kt:428-430`
- **Category & Confidence:** Privacy / Hardcoded Data — Confirmed
- **What is wrong:** `resolvePaymentMode` hardcodes `"8598"`, `"5557"`, `"5476"`, `"2548"`.
- **How it fails / exploit path:** Other users' SMS containing those 4-digit tails are misclassified.
- **Recommended fix:** Remove hardcoded tails and rely solely on `knownAccounts` + message keywords.

#### APP-14: Per-Evaluation Regex Compilation and Float Math in `RuleEngine`
- **Location:** `app/src/main/java/com/campusfold/tracker/rules/RuleEngine.kt:219,232,235,255`
- **Category & Confidence:** Performance / ReDoS — Confirmed
- **What is wrong:** `REGEX_MATCHES` compiles `Regex(targetValue)` on every evaluation without length/complexity bounds; `TransactionField.AMOUNT` uses `amountPaise / 100.0`; `Calendar`/`SimpleDateFormat` are allocated eagerly.
- **How it fails / exploit path:** Pathological imported rules stall ingestion; float division loses precision; extra per-field allocations.
- **Recommended fix:** Validate/cache compiled regexes with length bounds, use `BigDecimal.valueOf(amountPaise, 2)`, and compute date/time lazily.

#### APP-15: Dead Code and `"SYSTEM"` Theme Mode Bug
- **Location:** `SmsReader.kt`, `MainActivity.kt:42,58-62`, `LocalAiManager.kt:469-512`
- **Category & Confidence:** Dead Code & Theme — Confirmed
- **What is wrong:** `SmsReader`, `MainActivity.lastGmailSyncTime`, and `LocalAiManager.parseUnstructuredMessage` are unused/duplicate; `MainActivity.kt:58-62` defaults `"SYSTEM"` theme to `true` instead of `isSystemInDarkTheme()`.
- **How it fails / exploit path:** `"SYSTEM"` theme ignores device light mode; dead code increases maintenance surface.
- **Recommended fix:** Remove dead code and return `isSystemInDarkTheme()` in `else`.

#### UI-12: Unused Flows/Components, Main-Thread Chart Filtering, and `Theme.kt` Mismatch
- **Location:** `AnalyticsScreen.kt:85-87,1460-1466`, `FoldComponents.kt:120`, `TransactionDetailBottomSheet.kt:162`, `HomeMetricsCarousel.kt`, `OnboardingState.kt`, `CampusFoldApp.kt:44-45,63`, `Theme.kt:85-107`
- **Category & Confidence:** Performance & Dead Code — Confirmed
- **What is wrong:** Unused flows collected in `AnalyticsScreen`; `O(days * N)` chart filtering in composition; unremembered `NumberFormat`/`SimpleDateFormat`; unused `HomeMetricsCarousel` and `OnboardingStateMachine`; `Theme.kt` semantic colors check `isSystemInDarkTheme()` instead of app's `darkTheme`.
- **How it fails / exploit path:** Jank during chart recomposition and mismatched semantic colors when app theme differs from system theme.
- **Recommended fix:** Remove dead code, pre-bucket chart data on `Dispatchers.Default`, `remember` formatters, and pass `darkTheme` to semantic colors.

#### UI-13: Raw Exception Messages in UI and Empty `weeks` Crash in Heatmap
- **Location:** `TransactionViewModel.kt:619,631,1063`, `SettingsScreen.kt:1150`, `HomeActivityHeatmap.kt:247`
- **Category & Confidence:** Security / Robustness — Confirmed
- **What is wrong:** Raw `e.message` is shown in Snackbars/Settings; `HomeActivityHeatmap.kt:247` calls `.coerceIn(0, weeks.lastIndex)` without checking `weeks.isEmpty()`.
- **How it fails / exploit path:** Internal stack/DB details leak to UI; empty `weeks` throws `IllegalArgumentException`.
- **Recommended fix:** Map exceptions to sanitized user messages and guard `if (weeks.isEmpty()) return`.

#### PARSE-11: Dead Parser Code
- **Location:** `BankParserRegistry.kt:3-6`, `JKBankParser.kt:113-139`, `SouthIndianBankParser.kt:69-70,344-379`
- **Category & Confidence:** Dead Code — Confirmed
- **What is wrong:** `BankParserRegistry`, `JKBankParser.extractJKBankReference`, and `SouthIndianBankParser.extractDateTime` are never used.
- **How it fails / exploit path:** Dead maintenance surface.
- **Recommended fix:** Remove unused declarations.

---

## 5. Sequenced Fix Plan

### Stage 1: Stop the Bleeding (Immediate Blockers Before Any Build/Release)
1. **Rotate & purge release keystore (`BT-1`)**: Remove `app/keystore/campusfold.jks`, rotate key, add `*.jks`/`*.keystore` to `.gitignore`, and move signing credentials to CI secrets.
2. **Harden CI & release builds (`BT-2`, `BT-3`, `BT-4`)**: Drop `permissions: write-all` and `ci-debug-log` force-pushes; enable `isMinifyEnabled = true` + `isShrinkResources = true`; build `assembleRelease`; run `./gradlew test` in CI after fixing/removing the 2 broken upstream doc-sync tests.
3. **Fix backup exclusion & crypto fail-open (`UI-1`, `APP-1`)**: Fix `backup_rules.xml` / `data_extraction_rules.xml` to `domain="file" path="datastore/campus_fold_prefs.preferences_pb"`, and remove `"PLAIN:"` / `ivLength <= 0` fallbacks in `KeystoreHelper`.
4. **Harden `ModelDownloader` (`APP-2`)**: Enforce HTTPS + HuggingFace host allowlist on redirects and require non-blank `pinnedSha256`.

### Stage 2: Structural Fixes (Data Integrity, Concurrency, and Core Correctness)
1. **Encrypt local financial storage (`DATA-1`)**: Migrate `AppDatabase` to SQLCipher with a Keystore-backed key and encrypt sensitive DataStore preferences.
2. **Eliminate non-transactional fallbacks & `REPLACE` cascades (`DATA-2`, `DATA-5`, `DATA-6`, `DATA-7`)**: Remove non-transactional fallbacks in `MessageIngestor` and `AccountMergeManager`; snapshot/discard `IngestBatchContext` on rollback; replace `OnConflictStrategy.REPLACE` on FK parent tables with `ABORT`/`IGNORE` + `@Update`/`@Upsert`; clear `upiRef`/`reference` on `excessTx` and check `insertedTxId > 0` before marking `IMPORTED`.
3. **Fix DB migrations & `bankKey` normalization (`DATA-3`, `DATA-4`)**: Remove `fallbackToDestructiveMigrationOnDowngrade()`, close `MIGRATION_5_6` cursor with `.use {}`, add `OR IGNORE` in `MIGRATION_3_4`, and normalize `bankKey` consistently.
4. **Fix AI process & concurrency bugs (`APP-3`, `APP-4`, `APP-5`, `APP-6`)**: Wrap untrusted prompt text in delimiter tags + strict JSON parsing; remove `runBlocking` and use `.commit()` in `CrashLoopGuard`; synchronize `loadModelContinuation` with timeout + proper cancellation in `RemoteAiEngine`; lock `handleComplete` and close synchronously in `AiService.onDestroy()`.
5. **Fix UI state & parser classification bugs (`UI-2`, `UI-3`, `UI-4`, `PARSE-1`, `PARSE-2`, `PARSE-3`, `PARSE-4`)**: Fix `onUseBankBalance`, remove outer `ModalBottomSheet`, key `remember(transaction.id)`, fix `CBEBankParser` amount capture, fix `CREDIT` vs `INCOME` mapping, and enforce `isNonTransactionMessage` / `SaudiTransactionMessageGuards` across all parsers.

### Stage 3: Hardening and Cleanup
1. **Replace verification-theater tests & close coverage gaps (`BT-5`, `BT-6`)**: Rewrite the 8 `:app` test files to invoke production code, add `MigrationTestHelper` tests for `MIGRATION_3_4`/`4_5`/`5_6`, and add unit tests for `KeystoreHelper`, `BackupManager`, `TransactionViewModel`, and the 9 untested bank parsers.
2. **Fix remaining Medium/Low correctness & math issues (`DATA-8..14`, `APP-7..12`, `UI-5..11`, `PARSE-5..10`)**: Chunk `IN` lists, unify paise math (`CurrencyUtils.rupeesToPaise`), fix `HomeSpendingTile` Sunday week bug, fix `CharlesSchwabParser` / `BPCEParser` / `Locale.ROOT` / `DiscoverCardParser` ReDoS, and scrub PII from logs/diagnostics.
3. **Update SDK/dependencies & remove dead code (`BT-7..10`, `DATA-15..16`, `APP-13..15`, `UI-12..13`, `PARSE-11`)**: Bump `targetSdk = 35`, introduce `libs.versions.toml`, resolve Lint warnings, remove dead `GmailNotificationListenerService` manifest entry / `SmsReader` / `BankParserRegistry` / hardcoded account tails.
