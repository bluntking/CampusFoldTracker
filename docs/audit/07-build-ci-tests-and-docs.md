# Stream 7 audit: Build, CI, tests, and documentation

Repository: `d:\Projects\Expense tracker` (CampusFold Tracker v2.4.0, commit `d92578a`)
Mode: Strictly static audit. No Gradle builds, tests, lint, or emulator runs were executed.

## Summary

- Findings: 10 total (0 Critical, 5 Major, 5 Minor; 0 Blocking, 10 Hardening).
- Top 3 finding IDs: **BT-1**, **BT-2**, **BT-3**.
- Static inventory: 139 `.kt` files in `app/src/main/java`, 41 files in `app/src/test` (38 `.kt` + 3 resources), 0 files in `app/src/androidTest`, 178 `.kt` files in `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank`, 159 files in `parser-core/src/test` (158 `.kt` + 1 XML resource).

## Dimension scores

| Dimension | Score | Basis |
| --- | --- | --- |
| Testing & test health | 6/10 | Good unit coverage in `:parser-core` (141 direct, 16 indirect) and real repository/ingestor tests in `:app`, reduced by zero instrumentation tests, 56 unreferenced `:app` source files, gutted doc-sync tests, 12 untested registered bank parsers, and 2 test files with local-logic assertions. |
| Build, CI & release engineering | 6/10 | Pinned Gradle wrapper SHA-256, R8 minification enabled, env-var signing, and least-privilege CI permissions, reduced by `|| true` exit-code masking, swallowed release publish errors, silent unsigned release risk, hardcoded version strings, missing timeouts/concurrency, and unpinned action tags. |
| Documentation & license alignment | 7/10 | Version `2.4.0` matches across `app/build.gradle.kts`, `README.md`, `CHANGELOG.md`, and `build-apk.yml`, and PennyWise AI AGPL-3.0 attribution is present, reduced by missing license notices for other bundled dependencies and stale doc-sync test comments. |

## Findings

### BT-1: Gutted doc-sync tests provide false coverage

- **ID:** BT-1
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary dimension:** Testing & test health
- **Evidence:** `parser-core/src/test/kotlin/com/pennywiseai/parser/core/BankSamplesDocTest.kt:1-309` and `parser-core/src/test/kotlin/com/pennywiseai/parser/core/SupportedBanksDocTest.kt:1-219`. Both classes document CI sync checks against `docs/supported-banks.json`, `bank-samples.json`, `scripts/update-supported-banks.sh`, and `README.md` marker blocks (`<!-- SUPPORTED_BANKS:START -->`, `<!-- BANKS_SUMMARY -->`), but their `@Test` methods only assert `samples.isNotEmpty()`, `json.contains("\"samples\"")`, `groups.isNotEmpty()`, `block.isNotBlank()`, and `summary.isNotBlank()`. None of the referenced JSON files, script, or README markers exist in the repository.
- **Impact:** Parser additions, removals, or currency metadata drift will not fail CI doc-sync tests, and contributors reading the KDoc will assume documentation is automatically verified.
- **Minimal first fix:** Either restore the committed `docs/supported-banks.json` check and add the missing markers, or delete the unused rendering/marker helpers and update the KDoc to state that the tests only validate parser harvesting and country grouping.
- **Track:** Solo fix-first
- **Verification note:** Static (no test suite executed).

### BT-2: CI masks Gradle exit codes and swallows release publish failures

- **ID:** BT-2
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary dimension:** Build, CI & release engineering
- **Evidence:** `.github/workflows/build-apk.yml:40-50` runs `./gradlew test --stacktrace > test.log 2>&1 || true` and checks `grep -q "BUILD SUCCESSFUL" test.log`. Lines `62-75` repeat the same pattern for `assembleRelease` and `build.log`. Lines `187-189` run `gh release create "$TAG" "$APK_FILE" ... || gh release upload "$TAG" "$APK_FILE" --clobber || true`.
- **Impact:** Relying on an English log string instead of Gradle's exit code is brittle (e.g., if logging is truncated or changed). Appending `|| true` to both `gh release create` and `gh release upload` lets a failed GitHub Release publish finish as a green workflow.
- **Minimal first fix:** Capture Gradle exit codes with `set -o pipefail` and `tee` (removing `|| true` and the `BUILD SUCCESSFUL` grep), and remove the trailing `|| true` on the `gh release` command so publish failures fail the job.
- **Track:** Solo fix-first
- **Verification note:** Static.

### BT-3: Missing signing secrets allow unsigned release APKs to be published

- **ID:** BT-3
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary dimension:** Build, CI & release engineering
- **Evidence:** `app/build.gradle.kts:34-56` leaves `signingConfig` unset on the `release` build type whenever any of `KEYSTORE_PATH`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, or `KEY_PASSWORD` is missing. `.github/workflows/build-apk.yml:52-75` decodes the keystore only if `KEYSTORE_BASE64` is non-empty, and lines `113-189` publish whatever APK exists under `app/build/outputs/apk/release/*.apk` to GitHub Releases on pushes to `main`.
- **Impact:** If a repository secret is rotated, renamed, or missing, CI silently builds and publishes an unsigned APK that Android rejects on installation and that cannot update existing installations in-place.
- **Minimal first fix:** Fail the `release` job (or the `build` job when `github.ref == 'refs/heads/main'`) if `KEYSTORE_BASE64` or any signing credential is missing, or verify APK signature with `apksigner verify` before uploading a release.
- **Track:** Consumer release
- **Verification note:** Static.

### BT-4: Third-party notices omit bundled runtime libraries

- **ID:** BT-4
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary dimension:** Documentation & license alignment
- **Evidence:** `THIRD_PARTY_NOTICES.md:1-22` documents only PennyWise AI (AGPL-3.0). `app/build.gradle.kts:90-143` and `parser-core/build.gradle.kts:9-14` declare additional third-party dependencies not listed in `THIRD_PARTY_NOTICES.md`: `com.tom-roush:pdfbox-android:2.0.27.0` (Apache 2.0, also bundles FontBox/BouncyCastle), `com.opencsv:opencsv:5.12.0` (Apache 2.0), `net.zetetic:sqlcipher-android:4.6.1` (Zetetic BSD-style license), `com.google.ai.edge.litertlm:litertlm-android:0.16.1` (Apache 2.0), `org.jetbrains.kotlinx:kotlinx-datetime:0.7.1` (Apache 2.0), and `kotlinx-coroutines-*` (Apache 2.0). `README.md:159` cites Apache 2.0 for `pdfbox-android` only.
- **Impact:** License compliance notices for redistributed APKs are incomplete for several major dependencies, including BSD-style and Apache 2.0 packages.
- **Minimal first fix:** Add license sections for `sqlcipher-android`, `pdfbox-android`, `opencsv`, `litertlm-android`, `kotlinx-datetime`, and `kotlinx-coroutines` to `THIRD_PARTY_NOTICES.md` with their respective license URLs/texts.
- **Track:** Consumer release
- **Verification note:** Static.

### BT-5: Zero instrumentation tests and 56 unreferenced `:app` source files

- **ID:** BT-5
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary dimension:** Testing & test health
- **Evidence:** `app/src/androidTest` does not exist (0 files), and `app/build.gradle.kts` has no Robolectric or Room testing dependencies. `Migration3To4Test.kt` and `Migration4To5Test.kt` use `java.lang.reflect.Proxy` to record SQL strings passed to `execSQL`, rather than executing migrations against real SQLite. Across 139 `.kt` files in `app/src/main/java`, 56 files are not referenced by any file in `app/src/test`:
  - Statement stack: `PhonePePdfParser`, `XlsxReader`, `StatementImporter`, `StatementFileReader`, `PdfTextExtractor`, `PdfStatementParser`, `StatementModels` (7/16 unreferenced).
  - Background, storage, and security: `BackupManager`, `InboxSmsScanner`, `NotificationHelper`, `SmsParser`, `SmsReceiver`, `GmailNotificationListenerService`, `AiService`, `LocalAiEngine`, `RemoteAiEngine`, `RuleEngine` (plus `MainActivity`).
  - UI layer: 0/12 `ui/components`, 0/9 `ui/screens`, 0/2 `ui/screens/onboarding`, 0/7 `ui/sheets`, 0/2 `ui` root files referenced (only 3/7 `ui/theme` files referenced, plus top-level chart helpers tested in `ExpenseComparisonChartTest.kt` and `BalanceRulesAndOnboardingTest.kt`).
- **Impact:** Newly ported statement components (`PhonePePdfParser`, `XlsxReader`), backup/restore (`BackupManager`), and Room SQLite migrations are not exercised end-to-end by automated tests. SQL syntax errors or schema mismatches in migrations can escape unit tests.
- **Minimal first fix:** Add unit tests for `XlsxReader`, `PhonePePdfParser`, and `BackupManager` first (pure JVM / temp-file testable), then plan Room migration tests against real SQLite via `MigrationTestHelper` or Robolectric.
- **Track:** Solo fix-first
- **Verification note:** Static (no test suite executed).

### BT-6: Local-logic assertions (verification theater) in two `:app` test files

- **ID:** BT-6
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary dimension:** Testing & test health
- **Evidence:**
  - `app/src/test/java/com/campusfold/tracker/BalanceRulesAndOnboardingTest.kt:21-75` (`test total savings balance excludes credit cards strictly`) constructs `AccountEntity` instances and runs local `.filter { it.type != AccountType.CREDIT_CARD }.sumOf { it.balancePaise }` inside the test instead of calling `TransactionRepository`. Lines `141-161` (`test balance is never computed by summing transactions without starting balance`) sums a local `List<Double>` and asserts `-sumOfDebits != 0.0`.
  - `app/src/test/java/com/campusfold/tracker/BudgetAlertEvaluatorTest.kt:34-65` (`testNoSpamSameThreshold` and `testAlertEscalationOnHigherThreshold`) declares a local `var lastAlerted` and asserts `threshold2 > lastAlerted` instead of calling a production alert-dispatch or cooldown function.
- **Impact:** These tests always pass even if production balance aggregation or alert suppression regresses.
- **Minimal first fix:** Remove or rewrite those tests to call `TransactionRepository.computeDerivedAccountBalance` / `netBalanceOverview` (already covered in `NetBalanceEngineTest.kt`) and any real alert-suppression helper.
- **Track:** Solo fix-first
- **Verification note:** Static.

### BT-7: Twelve registered `parser-core` bank parsers lack unit tests

- **ID:** BT-7
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary dimension:** Testing & test health
- **Evidence:** Of 178 `.kt` files in `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank`, 3 are infra files (`BankParser`, `BankParserFactory`, `SaudiTransactionMessageGuards`), 5 are abstract/helper files not referenced in tests (`BaseElSalvadorBankParser`, `BaseIranianBankParser`, `BaseThailandBankParser`, `FinancialMessageFields`, `FinancialMessageSafety`, plus `UAEBankParser` which is an abstract base class), 141 match dedicated test files, and 16 are referenced indirectly in multi-bank test files (Thailand/Tanzania/IPPB/BaseIndianBankParser). The remaining 12 parsers are registered in `BankParserFactory.kt` but are not referenced in any `parser-core` test file:
  - Indian / fintech (11): `AirtelPaymentsBankParser`, `CityUnionBankParser`, `DBSBankParser`, `IDBIBankParser`, `IndianOverseasBankParser`, `JioPaymentsBankParser`, `JKBankParser`, `LazyPayParser`, `OneCardParser`, `UnionBankParser`, `UtkarshBankParser`.
  - Multi-region / US (1): `AMEXBankParser`.
- **Impact:** Regressions in those 12 parsers, including `UnionBankParser` which is explicitly listed in `README.md:142`, can ship undetected.
- **Minimal first fix:** Add anonymized SMS fixture tests for the 11 Indian parsers first, starting with `UnionBankParser`, `OneCardParser`, `IDBIBankParser`, and `AirtelPaymentsBankParser`.
- **Track:** Solo fix-first
- **Verification note:** Static.

### BT-8: CI hardcodes version strings and lacks timeouts, concurrency, and SHA pinning

- **ID:** BT-8
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary dimension:** Build, CI & release engineering
- **Evidence:** `.github/workflows/build-apk.yml` hardcodes `2.4.0` / `v2.4.0` on 11 lines (`81`, `84`, `92`, `126`, `134`, `138`, `162`, `174`, `187`, `188`, `193`). Neither job defines `timeout-minutes` or a `concurrency` group. Both jobs use `fetch-depth: 0` even on pull requests (lines `21-23`, `119-121`). Third-party actions are pinned to mutable major tags (`actions/checkout@v4`, `actions/setup-java@v4`, `android-actions/setup-android@v3`, `gradle/actions/setup-gradle@v4`, `actions/upload-artifact@v4`, `actions/download-artifact@v4`).
- **Impact:** Version bumps require editing both `app/build.gradle.kts` and multiple CI lines, rapid pushes to `main` can race on `gh release`, hung Gradle builds consume runner minutes up to the 6-hour default, and mutable action tags widen supply-chain exposure.
- **Minimal first fix:** Extract `VERSION` from `app/build.gradle.kts` via a single step output, add `timeout-minutes: 30` and `concurrency` per ref, switch PR checkouts to `fetch-depth: 1`, and pin action versions to full commit SHAs.
- **Track:** Solo fix-first
- **Verification note:** Static.

### BT-9: R8 keep-rule verification gap and CI/toolchain JDK mismatch

- **ID:** BT-9
- **Severity:** Minor (Hardening)
- **Confidence:** Needs confirmation
- **Primary dimension:** Build, CI & release engineering
- **Evidence:** `app/proguard-rules.pro:1-64` keeps Room, enums, LiteRT-LM, SQLCipher, Coroutines, WorkManager workers, manifest components, `:parser-core`, and PDFBox-Android, but has no keep rule for `com.opencsv`. Static inspection shows `StatementTableParser.kt:10-11, 111` only uses streaming `CSVReaderBuilder` and `RFC4180ParserBuilder` (no bean reflection), so missing rules may be safe, but release behavior depends on R8 shrinking. Separately, `.github/workflows/build-apk.yml:26-29` installs JDK 21 while `parser-core/build.gradle.kts:6` sets `jvmToolchain(17)` and `app/build.gradle.kts:60-61` sets Java 17 compatibility.
- **Impact:** Any transitive reflection inside OpenCSV 5.12.0 would fail only in minified release builds. Toolchain resolution in CI must either locate a preinstalled JDK 17 or download one, adding variability if offline or rate-limited.
- **Minimal first fix:** Confirm CSV/TSV/XLSX statement import works on a minified `assembleRelease` APK, and align CI `setup-java` to install JDK 17 (or add a resolver plugin) explicitly.
- **Track:** Consumer release
- **Verification note:** Requires runtime test (release APK import flow).

### BT-10: Minor documentation and config hygiene drift

- **ID:** BT-10
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary dimension:** Documentation & license alignment
- **Evidence:** `.gitignore` lists `local.properties` twice (line `4` as `/local.properties` and line `17` as `local.properties`). `local.properties` exists in the local workspace (ignored by git, expected for local Android builds; contents not reproduced here for portability/privacy). `README.md:142` lists Union Bank as supported while `UnionBankParser` has no test in `parser-core/src/test`. `CHANGELOG.md` v2.1.0 cites "173 parser files" (historical note; current `bank/` directory has 178 `.kt` files).
- **Impact:** Low impact; duplicate `.gitignore` lines are harmless, and the historical changelog note is accurate for v2.1.0.
- **Minimal first fix:** Remove the duplicate `local.properties` entry in `.gitignore` and add a unit test for `UnionBankParser` (tracked under BT-7).
- **Track:** Accept & document
- **Verification note:** Static.

## Clean / verified-sound areas

- **Version consistency:** `2.4.0` matches across `app/build.gradle.kts` (`versionCode = 240`, `versionName = "2.4.0"`), `README.md`, `CHANGELOG.md` (`## [2.4.0] - 2026-12-26`), and `.github/workflows/build-apk.yml`.
- **Gradle wrapper integrity:** `gradle/wrapper/gradle-wrapper.properties` pins `distributionSha256Sum` and sets `validateDistributionUrl=true` for Gradle `9.7.1`.
- **Release hardening in Gradle:** `isMinifyEnabled = true` and `isShrinkResources = true` are enabled for `release`; signing reads from environment variables rather than committed keystores; `*.jks` and `*.keystore` are in `.gitignore`.
- **CI permissions scoping:** Workflow and `build` job use `permissions: contents: read`; only the `release` job requests `contents: write`.
- **Manifest component ProGuard rules:** `MainActivity`, `SmsReceiver`, `AiService`, `GmailNotificationListenerService`, WorkManager workers, Room `@Entity`/`@Dao`/`RoomDatabase`, enums, SQLCipher, LiteRT-LM, `:parser-core`, and PDFBox-Android all have explicit keep rules in `app/proguard-rules.pro`.
- **No Gson usage:** Static search across `app/src/main` found zero Gson/TypeToken usages; JSON serialization uses Android's built-in `org.json.JSONObject` / `JSONArray`.
- **Real production tests in `:app`:** Core financial tests (`NetBalanceEngineTest`, `FriendPaidAndSplitsTest`, `IncomeExpenseMappingTest`, `SettlementIntegerMathTest`, `ResetDataTest`, `TransactionRepositoryStage3Test`, `MessageIngestorTest`, `EntityResolverAndRulesTest`, `AccountMergeTest`, `KeystoreAndModelDownloaderTest`, `DetailedIngestionLogTest`, `SmsScanErrorFormatterTest`, `AxisBankPdfParserTest`, `GPayPdfParserTest`, `PaytmPdfParserTest`, `SlicePdfParserTest`, `IciciBankPdfParserTest`, `StatementTableParserTest`, `StatementDuplicateMatcherTest`, `MaterialYouPaletteTest`) import and exercise real production classes.
- **No stale `hasLitertlmOnMain` claim:** `AiModelCatalogTest.kt` asserting `QWEN_0_5B.hasLitertlmOnMain == false` matches `AiModelCatalog.kt:47-58` (Qwen 2.5 0.5B uses `.task`, not `.litertlm`), consistent with `README.md`.

## Static-only / unverified items

- No test suite (`./gradlew test`), build (`assembleDebug` / `assembleRelease`), lint, or emulator execution was performed.
- R8 shrinking behavior for `opencsv:5.12.0`, `pdfbox-android:2.0.27.0`, `sqlcipher-android:4.6.1`, `litertlm-android:0.16.1`, and `work-runtime-ktx:2.12.0` was not verified at runtime.
- Actual SQLite execution of Room migrations `3->4`, `4->5`, `5->6`, and `6->7` was not verified (only static inspection of `Proxy`-based tests).
- `app/build.gradle.kts:65` sets `testOptions.unitTests.isReturnDefaultValues = true`, which can hide unexpected Android framework calls returning defaults in JVM tests.
- Actual GitHub Actions secret configuration, branch protection rules, and latest CI run status cannot be verified from the repository alone.
- `gradlew` executable bit in git index was not tested (CI runs `chmod +x gradlew`).

## Files inspected

### Root, build, CI, and documentation
- `build.gradle.kts`
- `settings.gradle.kts`
- `gradle.properties`
- `gradle/wrapper/gradle-wrapper.properties`
- `app/build.gradle.kts`
- `app/proguard-rules.pro`
- `app/src/main/AndroidManifest.xml`
- `parser-core/build.gradle.kts`
- `.github/workflows/build-apk.yml`
- `.gitignore`
- `README.md`
- `CHANGELOG.md`
- `THIRD_PARTY_NOTICES.md`
- `app/src/main/java/com/campusfold/tracker/ai/AiModelCatalog.kt` (lines 1-60)
- `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/UAEBankParser.kt` (lines 1-40)
- `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BankParserFactory.kt` (parser registration grep)
- `local.properties` (existence noted; contents not read)

### App tests (all 41 files in `app/src/test/`)
All 38 Kotlin files inventoried for imports and `@Test` counts; 19 files read in full (`Migration3To4Test`, `Migration4To5Test`, `AutoCategorizationTest`, `BankEmailFilterTest`, `BudgetAlertEvaluatorTest`, `AiModelCatalogTest`, `NetBalanceEngineTest`, `ResetDataTest`, `CrashLoopGuardTest`, `FriendPaidAndSplitsTest`, `IncomeExpenseMappingTest`, `SettlementIntegerMathTest`, `TransactionRepositoryStage3Test`, `BalanceRulesAndOnboardingTest`, `KeystoreAndModelDownloaderTest`, `ExpenseComparisonChartTest`, `GmailIncomeExtractorTest`, `SmsScanErrorFormatterTest`):
- `AccountMergeTest.kt`, `AiModelCatalogTest.kt`, `AutoCategorizationTest.kt`, `AxisBankEmailParserTest.kt`, `AxisBankPdfParserTest.kt`, `BalanceRulesAndOnboardingTest.kt`, `BankEmailFilterTest.kt`, `BudgetAlertEvaluatorTest.kt`, `CampusSmsParserTest.kt`, `CrashLoopGuardTest.kt`, `CurrencyUtilsTest.kt`, `DetailedIngestionLogTest.kt`, `EntityResolverAndRulesTest.kt`, `ExpenseComparisonChartTest.kt`, `FakeBaseTransactionDao.kt`, `FakeBaseUnparsedMessageDao.kt`, `FriendPaidAndSplitsTest.kt`, `GmailNotificationExtractorTest.kt`, `GPayPdfParserTest.kt`, `IciciBankPdfParserTest.kt`, `IncomeExpenseMappingTest.kt`, `KeystoreAndModelDownloaderTest.kt`, `MaterialYouPaletteTest.kt`, `MessageExtractorTest.kt`, `MessageIngestorTest.kt`, `Migration3To4Test.kt`, `Migration4To5Test.kt`, `NetBalanceEngineTest.kt`, `parser/GmailIncomeExtractorTest.kt`, `PaytmPdfParserTest.kt`, `ResetDataTest.kt`, `SettlementIntegerMathTest.kt`, `SlicePdfParserTest.kt`, `SmsScanErrorFormatterTest.kt`, `StatementDuplicateMatcherTest.kt`, `StatementTableParserTest.kt`, `TestFakeAppDatabase.kt`, `TransactionRepositoryStage3Test.kt`
- Resources (3): `resources/statements/gpay_statement_cells.txt`, `resources/statements/gpay_statement_rows.txt`, `resources/statements/icici_savings_sample.txt`

### Parser-core tests (all 159 files in `parser-core/src/test/`)
- Full inventory of all 158 `.kt` files + 1 XML resource (`fab_sms_test_data_anonymized.xml`) cross-referenced against all 178 `.kt` files in `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/`: 3 infra, 6 abstract/helper, 141 direct test file matches, 16 indirect references, and 12 registered parsers with no test references (listed in BT-7).
- Read in full: `BankSamplesDocTest.kt`, `SupportedBanksDocTest.kt`.
