# Architecture and codebase health audit

**Target:** CampusFold Tracker v2.4.0 (`d:\Projects\Expense tracker`, commit `d92578a`)
**Mode:** Static-only inspection (no Gradle builds, tests, lint, or emulator runs)
**Scope:** `:app` and `:parser-core` structure, module boundaries, dependency direction, god files, abstractions, duplication, dead code, and refactoring targets
**Evaluation bar:** Strict consumer-finance release bar for severity and scores, paired with a `Solo fix-first` incremental track

## Codebase metrics snapshot

Line counts below measure raw file lines for `.kt` and `.java` sources, excluding `build/`, `.gradle/`, and `.git/`.

| Module and source set | Files | LOC |
| --- | ---: | ---: |
| `app/src/main/` | 139 | 47,781 |
| `app/src/test/` | 38 | 7,904 |
| `app/src/androidTest/` | 0 | 0 |
| `parser-core/src/main/` | 184 | 30,746 |
| `parser-core/src/test/` | 158 | 22,440 |

### `:app` package breakdown (`src/main`)

| Package (`com.campusfold.tracker.*`) | Files | LOC |
| --- | ---: | ---: |
| `ui.screens` | 9 | 11,932 |
| `ui.sheets` | 7 | 6,345 |
| `util` | 11 | 3,837 |
| `statement` | 16 | 3,600 |
| `ui.components` | 12 | 3,226 |
| `ui` | 2 | 2,747 |
| `data` | 2 | 2,743 |
| `ai` | 9 | 2,630 |
| `ui.screens.onboarding` | 2 | 1,441 |
| `service` | 2 | 1,357 |
| `data.ingest` | 2 | 1,103 |
| `data.dao` | 16 | 973 |
| `ui.theme` | 7 | 919 |
| `parser` | 1 | 848 |
| `data.entity` | 24 | 719 |
| `data.pref` | 1 | 689 |
| `data.merge` | 1 | 598 |
| `data.resolver` | 3 | 595 |
| `rules` | 2 | 430 |
| `data.model` | 1 | 394 |
| `worker` | 1 | 228 |
| `receiver` | 1 | 199 |
| `(root)` (`MainActivity.kt`) | 1 | 125 |
| `parser.model` | 6 | 103 |

### `:parser-core` package breakdown (`src/main`)

| Package | Files | LOC |
| --- | ---: | ---: |
| `com.pennywiseai.parser.core.bank` | 178 | 30,386 |
| `com.pennywiseai.parser.core` | 6 | 360 |

`:parser-core` has 0 `android.*` or `androidx.*` imports. It depends only on `kotlinx-datetime:0.7.1` in `parser-core/build.gradle.kts:10`.

### Largest inspected god files and functions

| File | LOC | Notable large function(s) |
| --- | ---: | --- |
| `ui/TransactionViewModel.kt` | 2,485 | Monolithic state holder with 200+ line `init` and dozens of unrelated flows |
| `ui/screens/VendorsCategoriesScreen.kt` | 2,474 | `DataSyncSheetContent` (779 LOC, L926-1704), `VendorsCategoriesScreen` (493 LOC, L50-542), `CreateTransactionFromUnparsedDialog` (240 LOC, L1924-2163) |
| `ui/screens/AnalyticsScreen.kt` | 2,354 | `AnalyticsScreen` (935 LOC, L80-1014), `ExpenseComparisonAreaChartCard` (571 LOC, L1454-2024) |
| `ui/screens/SettingsScreen.kt` | 2,002 | `SyncAndDataSubScreen` (947 LOC, L858-1804), `MainSettingsContent` (732 LOC, L120-851) |
| `data/TransactionRepository.kt` | 1,968 | Single repository combining accounts, merges, transactions, splits, persons, vendors, categories, rules, reviews, analytics |
| `ui/sheets/TransactionDetailBottomSheet.kt` | 1,909 | `LinkIncomeExpenseDialog` (297 LOC, L1379-1675), `MergeDuplicateTransactionDialog` (219 LOC, L1691-1909) |
| `ui/sheets/StatementImportDialog.kt` | 1,855 | `ColumnMappingContent` (502 LOC, L1077-1578), `ReadyPreviewContent` (487 LOC, L310-796) |
| `ui/screens/onboarding/OnboardingScreen.kt` | 1,319 | `OnboardingScreen` (1,073 LOC, L59-1131) |
| `ui/screens/RulesScreen.kt` | 1,277 | `AddRuleDialog` (336 LOC, L942-1277), `RuleCard` (228 LOC, L378-605), `RulesScreen` (196 LOC, L52-247) |
| `ui/screens/AccountsScreen.kt` | 1,138 | Combined account list, dialogs, balance anchors, and merge affordances |
| `data/ingest/MessageIngestor.kt` | 1,082 | `ingestInternal` (478 LOC, L258-735) |
| `ui/screens/SplitsScreen.kt` | 1,056 | `FriendBalanceCard` (220 LOC, L539-758) |
| `util/DetailedIngestionLog.kt` | 941 | Combined log DTOs, JSON codec, file I/O, `StateFlow`, permissions, and service coupling |
| `parser/MessageExtractor.kt` | 848 | Combined classifier, `:parser-core` adapter, specialized parser router, and generic regex fallback |
| `ui/sheets/AddTransactionSheet.kt` | 796 | `AddTransactionSheet` (743 LOC, L54-796) |

## Dimension scores

Scores use a 0-10 strict consumer-finance release bar. Each dimension cites measured evidence only.

| Dimension | Score | Evidence basis |
| --- | ---: | --- |
| Structure & modularity | 3/10 | 15 files exceed 790 LOC; `TransactionViewModel.kt` is 2,485 LOC, `TransactionRepository.kt` is 1,968 LOC, and `OnboardingScreen` alone is 1,073 LOC; 0 `app/src/androidTest` files |
| Coupling & dependency direction | 3/10 | 14 direct 2-node package cycles (9 involving `util`, 1 `data.ingest <-> data.resolver`, 1 `ui.screens <-> ui.sheets`, 4 `ui <-> ui.*`); 5 direct `AppDatabase.getDatabase()` call sites; no DI container |
| Abstractions & separation of concerns | 4/10 | `data.merge` and `data.resolver` import `ai.AiFallbackService`; 5 `data.entity` files import `util.CurrencyUtils`; `DetailedIngestionLog.kt` mixes file I/O, `runBlocking`, permissions, and `GmailNotificationListenerService`; `withContext(Dispatchers.IO)` is hardcoded 134 times |
| Duplication & dead code | 5/10 | Exact `hasOpenHelper` / `runInTransaction` test shim duplicated across 3 files (`MessageIngestor.kt:100-116`, `AccountMergeManager.kt:40-56`, `StatementImporter.kt:500-512`); `util/SmsParser.kt` (34 LOC) has 0 call sites; `AppDatabase.kt:45` keeps alias `vendorMappingDao()` |
| Maintainability & technical debt | 3/10 | 47,781 LOC in `:app` concentrated in monolithic UI/ViewModel/Repository files; parser logic fragmented across 4 packages plus 30,746 LOC in `:parser-core`; 78 direct `android.util.Log` calls |

## Actual package dependency map

Arrows represent actual static `import` edges extracted from `app/src/main/java` and `parser-core/src/main`. Dashed arrows highlight dependency cycles or inverted dependencies.

```mermaid
flowchart LR
    root["(root) MainActivity"] --> service
    root --> ui
    root --> ui_theme["ui.theme"]
    root -.-> util

    ui --> data
    ui --> data_entity["data.entity"]
    ui --> data_model["data.model"]
    ui --> data_pref["data.pref"]
    ui --> data_resolver["data.resolver"]
    ui --> service
    ui --> statement
    ui --> ui_screens["ui.screens"]
    ui --> ui_sheets["ui.sheets"]
    ui --> ui_components["ui.components"]
    ui --> ui_theme
    ui --> util

    ui_screens --> ai
    ui_screens --> rules
    ui_screens --> statement
    ui_screens --> service
    ui_screens --> ui_components
    ui_screens -.-> ui_sheets
    ui_sheets -.-> ui_screens
    ui_sheets --> ai
    ui_sheets --> statement
    ui_components --> data_merge["data.merge"]
    ui_onboarding["ui.screens.onboarding"] --> ai
    ui_onboarding --> ui_components

    service --> data
    service --> data_ingest["data.ingest"]
    service --> data_resolver
    service -.-> util
    receiver --> data
    receiver --> data_ingest
    receiver --> data_resolver
    worker --> data
    worker --> data_pref
    worker -.-> util

    statement --> data
    statement --> data_ingest
    statement --> data_resolver
    statement --> parser_core[":parser-core (pure JVM)"]
    parser --> parser_core
    parser --> parser_model["parser.model"]
    parser -.-> util
    parser_model --> data_entity

    data --> data_dao["data.dao"]
    data --> data_entity
    data --> data_model
    data --> data_pref
    data -.-> util
    data_entity -.-> util
    data_pref -.-> util
    data_merge --> ai
    data_merge --> data
    data_resolver --> ai
    data_resolver -.-> data_ingest
    data_resolver --> rules
    data_ingest -.-> data_resolver
    data_ingest --> parser
    data_ingest -.-> util

    ai --> data_dao
    ai --> data_entity
    ai --> data_pref
    ai --> util

    util -.-> root
    util -.-> data
    util -.-> data_entity
    util -.-> data_ingest
    util -.-> data_pref
    util -.-> data_resolver
    util -.-> parser
    util -.-> service
    util -.-> worker
```

### Direct 2-node package cycles found (14 total)

- `(root) <-> util` (`NotificationHelper.kt:10` imports `MainActivity`)
- `data <-> util` (`AppDatabase.kt:11`, `TransactionRepository.kt:9-11` vs `BackupManager.kt:6`, `BudgetAlertEvaluator.kt:4`)
- `data.entity <-> util` (5 entities import `CurrencyUtils` vs `AxisBankEmailParser.kt`, `CampusSmsParser.kt`, `NotificationHelper.kt`, `SmsParser.kt`)
- `data.ingest <-> data.resolver` (`MessageIngestor.kt:9` imports `EntityResolver` vs `EntityResolver.kt:6` imports `IngestBatchContext`)
- `data.ingest <-> util` (`MessageIngestor.kt:12-19` vs `InboxSmsScanner.kt`)
- `data.pref <-> util` (`AppPreferences.kt:9` imports `KeystoreHelper` vs `BackupManager.kt:8`, `BudgetAlertEvaluator.kt:5`, `DetailedIngestionLog.kt:9`)
- `parser <-> util` (`MessageExtractor.kt:7-9` vs `SmsParser.kt:4`)
- `service <-> util` (`GmailNotificationExtractor.kt:7-8`, `GmailNotificationListenerService.kt:28-33` vs `DetailedIngestionLog.kt:10`)
- `util <-> worker` (`InboxSmsScanner.kt:23` imports `SmsScanWorker` vs `worker` imports `util`)
- `ui <-> ui.components`, `ui <-> ui.screens`, `ui <-> ui.screens.onboarding`, `ui <-> ui.sheets`
- `ui.screens <-> ui.sheets` (`AiCoachSheet.kt:38` imports `DiagnosticsScreen`)

## Structural smell evaluation (all 11 areas)

1. **Monoliths:** `TransactionViewModel.kt` (2,485 LOC), `TransactionRepository.kt` (1,968 LOC), and 8 screens/sheets over 1,000 LOC dominate `:app`. Single Compose functions reach 1,073 LOC (`OnboardingScreen`).
2. **Subsystem boundaries:** `:parser-core` is cleanly isolated as a pure JVM module with 0 Android imports, and `ui.theme` has 0 internal app imports. Inside `:app`, boundaries between `util`, `data`, `parser`, `service`, and `statement` blur heavily.
3. **Dependency direction and cycles:** The codebase contains 14 direct 2-node cycles, centered on `util`, `data.ingest`/`data.resolver`, and `ui`. Business rules (`rules`) depend cleanly only on `data.entity`, which is positive.
4. **God classes:** `TransactionViewModel`, `TransactionRepository`, `MessageIngestor`, `DetailedIngestionLog`, and `MessageExtractor` each combine several unrelated change reasons in one file.
5. **Poor and leaky abstractions:** `data.merge.AccountMergeManager` and `data.resolver.EntityResolver` depend directly on `ai.AiFallbackService`. `DetailedIngestionLog` mixes logging DTOs, JSON serialization, disk I/O, `runBlocking`, and Android permission checks.
6. **Tight coupling and hidden dependencies:** There is no DI framework or factory graph. `AppDatabase.getDatabase()` is called directly in 5 packages, `TransactionRepository.kt:44-52` constructs `AccountMergeManager` and `AiFallbackService` inline, and `LocalAiManager.init()` is called from both `MainActivity.kt:48` and `TransactionViewModel.kt:232`.
7. **Duplication and fragmentation:** The `hasOpenHelper` / `runInTransaction` test workaround is copy-pasted across 3 classes (`MessageIngestor`, `AccountMergeManager`, `StatementImporter`). `withContext(Dispatchers.IO)` appears 134 times with no injected dispatcher.
8. **Unclear ownership:** Financial parsing lives across 5 locations: `:parser-core` (`com.pennywiseai.parser.core.*`), `parser/MessageExtractor.kt`, `util/CampusSmsParser.kt`, `util/AxisBankEmailParser.kt`, and `statement/*`. Sync helpers (`InboxSmsScanner`, `BackupManager`, `BudgetAlertEvaluator`, `DetailedIngestionLog`) sit inside generic `util/`.
9. **Dead, obsolete, or placeholder code:** `util/SmsParser.kt` (34 LOC) has 0 call sites in `main` or `test`. `AppDatabase.kt:45` retains a pass-through `vendorMappingDao()` alias. Text search for `TODO`/`FIXME`/`HACK`/`XXX` returned only UI `placeholder = { ... }` labels and `isRedactedPlaceholder(...)` checks in `GmailNotificationExtractor.kt`, indicating low comment-debt clutter.
10. **Architectural inconsistency and accidental complexity:** `parser-core` carries 178 global bank parsers (30,386 LOC, including Nepal, Mozambique, Colombia, El Salvador, Thailand, UAE, USA) while CampusFold targets INR (`CurrencyUtils.kt` is strictly INR/paise). `parser.model` depends on `data.entity`, coupling the parser DTO package to Room entities.
11. **Split, merge, and relocate targets:** See the concrete table below after the findings.

## Findings

### ARCH-1
- **ID:** ARCH-1
- **Severity:** Critical (Blocking)
- **Confidence:** Confirmed
- **Primary Dimension:** Structure & modularity
- **Evidence:** `app/src/main/java/com/campusfold/tracker/ui/TransactionViewModel.kt` (2,485 LOC). Constructor/init lines 208-260 directly instantiate `AppDatabase.getDatabase(application)`, `AppPreferences(application)`, `TransactionRepository(db, prefs, application)`, and call `LocalAiManager.init(application)`. Properties lines 67-206 hold transactions, categories, analytics insights, vendor mappings, persons, splits, pending suggestions, Gmail sync state, listener diagnostics, debug logs, statement import state machine, accounts, derived balances, WorkManager sync flows, duplicate merge state, onboarding/theme preferences, rules, review queue, unparsed messages, AI flags, multi-select state, and manual transaction actions.
- **Impact:** Any change to sync, statement import, AI, splits, or settings touches the same 2,485-line ViewModel. It increases blast radius, prevents isolated unit testing of UI state logic, and causes unnecessary rebuild and recomposition risk as unrelated `StateFlow`s share one lifecycle owner.
- **Minimal first fix:** Extract `StatementImportUiState` and statement import operations (`pendingStatementUri`, `_statementImportState`, parser/import methods) into a dedicated `StatementImportViewModel` or `StatementImportController`.
- **Track:** Solo fix-first (incremental extraction one feature slice at a time), Consumer release (required before feature growth).
- **Verification note:** Static (requires runtime test after refactoring).

### ARCH-2
- **ID:** ARCH-2
- **Severity:** Critical (Blocking)
- **Confidence:** Confirmed
- **Primary Dimension:** Coupling & dependency direction
- **Evidence:** Static import graph across `app/src/main/java` shows 9 direct 2-node cycles involving `com.campusfold.tracker.util`: `(root) <-> util` (`NotificationHelper.kt:10`), `data <-> util` (`AppDatabase.kt:11`, `TransactionRepository.kt:9-11`), `data.entity <-> util` (5 entity files including `TransactionEntity.kt:8`), `data.ingest <-> util` (`MessageIngestor.kt:12-19`), `data.pref <-> util` (`AppPreferences.kt:9`), `parser <-> util` (`MessageExtractor.kt:7-9`), `service <-> util` (`GmailNotificationExtractor.kt:7-8`, `GmailNotificationListenerService.kt:28-33`), `util <-> worker` (`InboxSmsScanner.kt:23`), plus `data.ingest <-> data.resolver` (`MessageIngestor.kt:9` vs `EntityResolver.kt:6`).
- **Impact:** `util` acts as an accidental shared hub that binds presentation, entrypoints, Room entities, data ingestion, services, and workers into one tangled cycle. Changes in a single utility file can ripple into entities, parsers, and background workers at the same time.
- **Minimal first fix:** Split `util` by layer with no behavior change: move `CurrencyUtils.kt` to `core/money`, `KeystoreHelper.kt` to `data/security`, `AxisBankEmailParser.kt` and `CampusSmsParser.kt` to `parser/`, `InboxSmsScanner.kt` to `data/ingest/`, and `BackupManager.kt` / `BudgetAlertEvaluator.kt` to `data/backup/` and `domain/budget/`. Move `IngestBatchContext` out of `data.ingest` into `data.resolver` (or `data.model`) to break `data.ingest <-> data.resolver`.
- **Track:** Solo fix-first / Consumer release.
- **Verification note:** Static.

### ARCH-3
- **ID:** ARCH-3
- **Severity:** Major (Blocking)
- **Confidence:** Confirmed
- **Primary Dimension:** Structure & modularity
- **Evidence:** `ui/screens/` totals 11,932 LOC across 9 files and `ui/sheets/` totals 6,345 LOC across 7 files. Largest composables: `OnboardingScreen` (`OnboardingScreen.kt:59-1131`, 1,073 LOC), `SyncAndDataSubScreen` (`SettingsScreen.kt:858-1804`, 947 LOC), `AnalyticsScreen` (`AnalyticsScreen.kt:80-1014`, 935 LOC), `DataSyncSheetContent` (`VendorsCategoriesScreen.kt:926-1704`, 779 LOC), `AddTransactionSheet` (`AddTransactionSheet.kt:54-796`, 743 LOC), `MainSettingsContent` (`SettingsScreen.kt:120-851`, 732 LOC), `ExpenseComparisonAreaChartCard` (`AnalyticsScreen.kt:1454-2024`, 571 LOC), `ColumnMappingContent` (`StatementImportDialog.kt:1077-1578`, 502 LOC), `ReadyPreviewContent` (`StatementImportDialog.kt:310-796`, 487 LOC).
- **Impact:** Large nested composable functions increase cognitive load, slow code review, obscure state boundaries, and make UI changes prone to unintended regressions and recomposition issues.
- **Minimal first fix:** Extract sub-screens and dialogs into separate files per responsibility, starting with `SyncAndDataSubScreen` from `SettingsScreen.kt` and `DataSyncSheetContent` from `VendorsCategoriesScreen.kt`.
- **Track:** Solo fix-first.
- **Verification note:** Static (visual regressions require runtime test).

### ARCH-4
- **ID:** ARCH-4
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Structure & modularity
- **Evidence:** `data/TransactionRepository.kt` is 1,968 LOC and aggregates 16 DAOs directly (`TransactionRepository.kt:28-43`). `data/ingest/MessageIngestor.kt` is 1,082 LOC with a single 478-line `ingestInternal` function (`MessageIngestor.kt:258-735`).
- **Impact:** Both files accumulate unrelated domain invariants (account merges, split repayments, statement imports, dedup enrichment, balance updates, review queue) in single classes, making localized reasoning and focused review difficult.
- **Minimal first fix:** Split `TransactionRepository` into cohesive feature repositories (`AccountRepository`, `SplitRepository`, `RuleAndReviewRepository`, `AnalyticsRepository`) behind a thin facade or direct callers. Extract dedup/enrichment and balance-update steps out of `ingestInternal` into pure internal helpers.
- **Track:** Solo fix-first.
- **Verification note:** Static.

### ARCH-5
- **ID:** ARCH-5
- **Severity:** Major (Blocking)
- **Confidence:** Confirmed
- **Primary Dimension:** Coupling & dependency direction
- **Evidence:** Direct `AppDatabase.getDatabase(...)` calls appear in 5 files: `receiver/SmsReceiver.kt:83`, `service/GmailNotificationListenerService.kt:401`, `ui/TransactionViewModel.kt:209`, `util/InboxSmsScanner.kt:211`, `worker/SmsScanWorker.kt:132`. `TransactionRepository.kt:44-52` constructs `AccountMergeManager` and `AiFallbackService` inline. `LocalAiManager.init(...)` is invoked in both `MainActivity.kt:48` and `TransactionViewModel.kt:232`.
- **Impact:** Components resolve concrete singletons independently, so tests cannot cleanly swap fakes without reflection or `FakeAppDatabase` shims, and startup order becomes implicit across `MainActivity`, `ViewModel`, `Service`, `Receiver`, and `Worker`.
- **Minimal first fix:** Introduce a lightweight manual `AppContainer` (no Hilt migration needed for a solo codebase) held by a custom `Application` subclass, providing `db`, `prefs`, repositories, `MessageIngestor`, and `LocalAiManager` via constructor injection.
- **Track:** Solo fix-first / Consumer release.
- **Verification note:** Static (requires runtime test to verify Application wiring).

### ARCH-6
- **ID:** ARCH-6
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Abstractions & separation of concerns
- **Evidence:** `data/merge/AccountMergeManager.kt:4` imports `com.campusfold.tracker.ai.AiFallbackService` and accepts it in its constructor (`AccountMergeManager.kt:34`). `data/resolver/EntityResolver.kt:3` imports `AiFallbackService` and accepts it in `DefaultEntityResolver` (`EntityResolver.kt:71`). All 5 major entity files including `data/entity/TransactionEntity.kt:8` import `com.campusfold.tracker.util.CurrencyUtils`.
- **Impact:** Core persistence, merge logic, and entity resolution depend directly on the AI fallback package (which carries 38 `android.*` imports across `ai/`). Entity models cannot be separated from utility helpers in the current package layout.
- **Minimal first fix:** Define small interfaces (`MergeAdvisor` / `EntityFallbackAdvisor`) in `data.merge` / `data.resolver` and implement them in `ai/`. Move `CurrencyUtils` into a dependency-free `core/money` package.
- **Track:** Solo fix-first.
- **Verification note:** Static.

### ARCH-7
- **ID:** ARCH-7
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Duplication & dead code
- **Evidence:** Three files duplicate an identical `hasOpenHelper` / `runInTransaction` shim that catches `Throwable` around `db.openHelper`: `data/ingest/MessageIngestor.kt:100-116`, `data/merge/AccountMergeManager.kt:40-56`, and `statement/StatementImporter.kt:500-512`.
- **Impact:** Duplicating a catch-`Throwable` Room open-helper probe in production code hides real initialization failures by silently falling back to non-transactional execution (`block()`) if `db.openHelper` throws in production.
- **Minimal first fix:** Introduce a `fun interface TransactionRunner { suspend fun <T> run(block: suspend () -> T): T }` with a Room implementation in production and a pass-through lambda in tests, then remove all 3 `hasOpenHelper` try/catch blocks.
- **Track:** Consumer release (removes silent non-transactional fallback on unexpected throwables).
- **Verification note:** Static (requires unit tests after change).

### ARCH-8
- **ID:** ARCH-8
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Structure & modularity
- **Evidence:** Financial parsing spans `:parser-core` (184 files, 30,746 LOC, package `com.pennywiseai.parser.core.*`), `parser/MessageExtractor.kt` (848 LOC), `util/CampusSmsParser.kt` (492 LOC), `util/AxisBankEmailParser.kt` (442 LOC), and `statement/` (16 files, 3,600 LOC). `:app` references `com.pennywiseai.parser.core` only for `BankParserFactory`, `ParsedTransaction`, and `TransactionType` (`MessageExtractor.kt:10-11,415-525` and `statement/*`). `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BankParserFactory.kt:10-100` registers 178 parsers across Nepal, UAE, USA, Colombia, El Salvador, Mozambique, Belarus, Saudi Arabia, Tanzania, and Thailand, though `CurrencyUtils.kt` formats strictly INR paise.
- **Impact:** Contributors must search 4 app packages plus an external-namespaced module to trace how a bank message or statement becomes a transaction. Carrying 178 global bank parsers slows builds, inflates regex/class surface, and widens audit/licensing scope unnecessarily for an INR-focused app.
- **Minimal first fix:** Relocate `CampusSmsParser.kt` and `AxisBankEmailParser.kt` into `parser/`. Document the `:parser-core` upstream sync boundary clearly, and optionally gate or prune non-India parsers only if upstream divergence is acceptable.
- **Track:** Accept & document (for upstream `:parser-core` retention) / Solo fix-first (for relocating `CampusSmsParser` and `AxisBankEmailParser`).
- **Verification note:** Static.

### ARCH-9
- **ID:** ARCH-9
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Duplication & dead code
- **Evidence:** `app/src/main/java/com/campusfold/tracker/util/SmsParser.kt` (34 LOC) defines `object SmsParser`. Whole-repo search finds 1 reference in `app/src/main` (its own declaration) and 0 references in `app/src/test`.
- **Impact:** Dead wrapper obscures the real entry point (`MessageExtractor.extract`) and adds another `util <-> parser` cycle edge.
- **Minimal first fix:** Delete `util/SmsParser.kt` after confirming no reflection or external callers exist.
- **Track:** Solo fix-first.
- **Verification note:** Static.

### ARCH-10
- **ID:** ARCH-10
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Abstractions & separation of concerns
- **Evidence:** `app/src/main/java/com/campusfold/tracker/util/DetailedIngestionLog.kt` (941 LOC) imports `android.Manifest`, `android.content.pm.PackageManager`, `AppPreferences`, `GmailNotificationListenerService`, `runBlocking`, `Mutex`, `JSONObject`, and `FileOutputStream` in one `util` file (`DetailedIngestionLog.kt:3-25`).
- **Impact:** Diagnostics persistence, permission inspection, blocking coroutine access, and live UI state (`StateFlow`) are tightly coupled, and this file drives both `service <-> util` and `data.pref <-> util` edges.
- **Minimal first fix:** Split log data models/JSON codecs into a pure Kotlin file and keep Android file I/O and permission/listener status reads behind an injected diagnostics collector.
- **Track:** Solo fix-first.
- **Verification note:** Static.

### ARCH-11
- **ID:** ARCH-11
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Coupling & dependency direction
- **Evidence:** `app/src/main/java/com/campusfold/tracker/ui/sheets/AiCoachSheet.kt:38` imports `com.campusfold.tracker.ui.screens.DiagnosticsScreen` and hosts a `showDiagnosticsScreen` toggle (`AiCoachSheet.kt:50`).
- **Impact:** Creates the `ui.screens <-> ui.sheets` package cycle and couples modal bottom-sheet UI to full-screen navigation destinations.
- **Minimal first fix:** Pass an `onOpenDiagnostics: () -> Unit` callback into `AiCoachSheet` and handle navigation from the parent screen or root host.
- **Track:** Solo fix-first.
- **Verification note:** Static.

### ARCH-12
- **ID:** ARCH-12
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Abstractions & separation of concerns
- **Evidence:** `withContext(Dispatchers.IO)` appears 134 times across `app/src/main/java`, and `android.util.Log` calls appear 78 times. `data/AppDatabase.kt:45` retains a pass-through compatibility method `fun vendorMappingDao(): VendorDao = vendorDao()`.
- **Impact:** Hardcoded `Dispatchers.IO` complicates deterministic coroutine tests. Direct `android.util.Log` calls cannot be uniformly redacted or suppressed in release builds from a single seam.
- **Minimal first fix:** Remove `vendorMappingDao()` once callers use `vendorDao()`. Introduce a `DispatcherProvider` only when extracting repositories/containers.
- **Track:** Accept & document (or incremental cleanup during ARCH-4/ARCH-5).
- **Verification note:** Static.

### ARCH-13
- **ID:** ARCH-13
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Structure & modularity
- **Evidence:** `app/src/androidTest/` contains 0 files. All 38 `:app` tests (7,904 LOC) are JVM unit tests, and `parser-core/src/test/` holds 158 files (22,440 LOC).
- **Impact:** Room migrations, SQLCipher initialization, `GmailNotificationListenerService`, WorkManager workers, and Compose navigation flows have no automated instrumented verification seam inside the repo.
- **Minimal first fix:** Add minimal smoke `androidTest` coverage for `AppDatabase` migration/SQLCipher open and `SmsScanWorker` wiring after introducing `AppContainer` (ARCH-5).
- **Track:** Consumer release.
- **Verification note:** Static (adding tests requires emulator/device execution).

## Recommended split, merge, and relocate targets

| Action | Current path | Proposed target | Purpose |
| --- | --- | --- | --- |
| Delete | `util/SmsParser.kt` | Remove | Eliminates dead wrapper and `parser <-> util` edge |
| Relocate | `util/CurrencyUtils.kt` | `core/money/CurrencyUtils.kt` | Breaks `data.entity <-> util` cycle |
| Relocate | `util/KeystoreHelper.kt` | `data/security/KeystoreHelper.kt` | Breaks `data <-> util` and `data.pref <-> util` edges |
| Relocate | `util/CampusSmsParser.kt`, `util/AxisBankEmailParser.kt` | `parser/` | Consolidates CampusFold parsers in one package |
| Relocate | `util/InboxSmsScanner.kt` | `data/ingest/InboxSmsScanner.kt` | Co-locates SMS scanning with ingestion |
| Relocate | `util/BackupManager.kt`, `util/BudgetAlertEvaluator.kt` | `data/backup/`, `domain/budget/` | Removes heavy data/domain classes from `util/` |
| Extract | `IngestBatchContext` in `data.ingest` | `data.resolver` or `data.model` | Breaks `data.ingest <-> data.resolver` cycle |
| Extract | `TransactionRunner` | `data/TransactionRunner.kt` | Replaces 3 duplicated `hasOpenHelper` shims |
| Extract | Statement import state from `TransactionViewModel.kt` | `ui/StatementImportViewModel.kt` | First slice toward shrinking 2,485-LOC ViewModel |
| Split | `SyncAndDataSubScreen`, `DataSyncSheetContent` | Dedicated screen/sheet files | Shrinks `SettingsScreen.kt` and `VendorsCategoriesScreen.kt` |
| Split | `TransactionRepository.kt` | Feature repositories (`Account`, `Split`, `Rule`, `Analytics`) | Gives each domain its own cohesive repository |
| Introduce | Inline singleton calls (`AppDatabase.getDatabase`) | `AppContainer` on `Application` | Centralizes dependency graph without Hilt |

## Clean and verified-sound areas

- `:parser-core` is a pure Kotlin/JVM module with 0 `android.*` or `androidx.*` imports and 158 unit test files (22,440 LOC).
- `ui.theme` has 0 imports from other `com.campusfold.tracker.*` packages.
- `rules` depends only on `data.entity`, keeping rule evaluation free of UI, service, and AI dependencies.
- `app/schemas/` tracks Room schema exports across versions 4, 5, 6, and 7 (`exportSchema = true` in `AppDatabase.kt:38`).
- `TransactionViewModel` and Compose screens contain no direct `AppDatabase` migration or raw SQLite logic in inspected code; UI talks to `TransactionViewModel` and `ui.theme` cleanly.
- Release builds enable `isMinifyEnabled = true` and `isShrinkResources = true` in `app/build.gradle.kts:47-48`, and `KEYSTORE_*` signing is pulled from environment variables with no hardcoded keystore paths or secrets in Gradle scripts.

## Static-only and unverified items

- No Gradle sync, compile, unit test, lint, R8/ProGuard shrink, or emulator runtime checks were run.
- Transitive 3+ node cycles beyond direct 2-node package cycles were not exhaustively enumerated.
- Runtime recomposition frequency, ANR risk from `runBlocking` in `DetailedIngestionLog.kt`, and real `TransactionRepository` startup latency require profiling on device.
- Upstream sync status and AGPL-3.0 licensing obligations for ported `pennywiseai-tracker` code in `statement/`, `rules/`, and `:parser-core` are outside Stream 1's structural scope and should be tracked in the legal/licensing or docs stream.

## Files inspected

- `settings.gradle.kts`
- `build.gradle.kts`
- `app/build.gradle.kts`
- `parser-core/build.gradle.kts`
- `app/src/main/java/com/campusfold/tracker/MainActivity.kt`
- `app/src/main/java/com/campusfold/tracker/ui/TransactionViewModel.kt`
- `app/src/main/java/com/campusfold/tracker/data/AppDatabase.kt`
- `app/src/main/java/com/campusfold/tracker/data/TransactionRepository.kt`
- `app/src/main/java/com/campusfold/tracker/data/entity/TransactionEntity.kt`
- `app/src/main/java/com/campusfold/tracker/data/ingest/MessageIngestor.kt`
- `app/src/main/java/com/campusfold/tracker/data/resolver/EntityResolver.kt`
- `app/src/main/java/com/campusfold/tracker/data/merge/AccountMergeManager.kt`
- `app/src/main/java/com/campusfold/tracker/parser/MessageExtractor.kt`
- `app/src/main/java/com/campusfold/tracker/statement/StatementImporter.kt`
- `app/src/main/java/com/campusfold/tracker/util/CurrencyUtils.kt`
- `app/src/main/java/com/campusfold/tracker/util/DetailedIngestionLog.kt`
- `app/src/main/java/com/campusfold/tracker/util/NotificationHelper.kt`
- `app/src/main/java/com/campusfold/tracker/util/SmsParser.kt`
- `app/src/main/java/com/campusfold/tracker/ui/sheets/AiCoachSheet.kt`
- `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BankParserFactory.kt`
- Plus static line-count, package-edge, cycle, symbol-reference, and function-length scans across all 323 `.kt`/`.java` files in `app/src/main` and `parser-core/src/main` (and file/LOC counts across `app/src/test`, `app/src/androidTest`, and `parser-core/src/test`).
