# CampusFoldTracker 💸

[![Direct APK Download](https://img.shields.io/badge/Direct%20APK-Download%20(No%20ZIP)-00E5FF.svg?logo=android)](https://github.com/bluntking/CampusFoldTracker/releases)
[![Build Android APK](https://github.com/bluntking/CampusFoldTracker/actions/workflows/build-apk.yml/badge.svg)](https://github.com/bluntking/CampusFoldTracker/actions/workflows/build-apk.yml)
[![Platform](https://img.shields.io/badge/Platform-Android%208.0%2B%20(API%2026%2B)-black.svg?style=flat&logo=android)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.3.21-7F52FF.svg?style=flat&logo=kotlin)](https://kotlinlang.org)
[![Compose](https://img.shields.io/badge/Jetpack%20Compose-BOM%202024.06.00-4285F4.svg?style=flat&logo=jetpackcompose)](https://developer.android.com/jetpack/compose)
[![Room](https://img.shields.io/badge/Room%20DB-2.8.4-orange.svg?style=flat)](https://developer.android.com/training/data-storage/room)
[![LiteRT-LM](https://img.shields.io/badge/LiteRT--LM-0.16.1-00C49F.svg?style=flat&logo=google)](https://ai.google.dev)

> ### 📱 [Download Latest APK from GitHub Releases](https://github.com/bluntking/CampusFoldTracker/releases)
> Direct Android `.apk` downloads (no `.zip` extraction required). Each release is published with structured release notes and installs in-place over your existing installation without data loss.

---

**CampusFoldTracker** (launcher display: **CampusFold**) is a privacy-first, on-device Android expense tracker, multi-account financial ledger, bill-splitting manager, and on-device AI financial coach built natively with Kotlin and Jetpack Compose. It uses Material You (Material 3) tonal theming with borderless tonal cards, **System / Dark / Light** theme modes (defaulting to **System**), an optional pure-black **AMOLED** dark mode, wallpaper dynamic colors enabled by default on Android 12+, and 8 WCAG 2.1 AA compliant seed swatches (Emerald `#10B981` default, Teal, Ocean, Amber, Coral, Olive, Rose, and Slate) when dynamic colors are off or on Android 8–11.

---

## 🚀 Core Features

### 1. 📭 Automatic Discovery from SMS & Local Gmail Notifications
- **Automatic Account & Transaction Detection:** Discovers accounts, debit/credit transactions, merchant vendors, and categories from incoming financial SMS alerts and local Gmail notifications.
- **Local Gmail Notification Listener (Android 13–15):** `GmailNotificationListenerService` captures incoming bank email notifications locally via Android Notification Access (**no IMAP, no OAuth, and no App Password required**). It parses single and grouped notifications (`EXTRA_BIG_TEXT`, `EXTRA_TEXT_LINES` / `InboxStyle`, `MessagingStyle`, and group summaries) without dropping subjects, skips group summaries when individual child notifications exist in the same group, deduplicates truncated alerts arriving within ±15 minutes of a full alert (preventing spurious `"unassigned"` account rows in either arrival order), strips Axis Bank legal disclaimer footers before extracting vendor names, recognizes bank display names, detects Android 15 sensitive-content redaction, rebinds stale connections automatically, and posts redacted lockscreen-safe confirmation notifications (`VISIBILITY_PRIVATE`). Settings > Sync & Data shows live binding status, a **Scan Active** catch-up button, and a redacted 15-entry recent activity log.
- **Exact Paise Integer Arithmetic:** All monetary amounts, balances, and shared splits are calculated and stored internally as exact 64-bit integer paise (`amountPaise`, `balancePaise`, `myActualSharePaise`), eliminating floating-point rounding errors and balance drift.
- **Credit Card Bill Transfer Recognition:** Payments towards credit card accounts are classified as internal transfers (`CC_BILL_TRANSFER`), avoiding artificial inflation of income or expense totals.

### 2. 🏦 Multi-Bank Parsing Engine (`:parser-core`) & Sync Boundary
- **Upstream `:parser-core` Sync Boundary:** `:parser-core` remains a pure Kotlin/JVM module with zero `android.*` or `androidx.*` imports, retaining upstream [PennyWise AI](https://github.com/pennywise-ai) parser compatibility across 178 bank parsers. CampusFold-specific parsers and adapters (`MessageExtractor`, `CampusSmsParser`, `AxisBankEmailParser`) live cleanly inside `:app`'s `parser/` package.
- **Financial Safety & Accuracy Guards:** Applies global declined/failed transaction filtering (`FinancialMessageSafety.hasExplicitFailure`), evaluates credit-card refund and reversal signals before card spend fallbacks, uses word-bounded investment and promotional keyword matching, and routes ambiguous directional alerts to the **Review Queue** or **Unparsed Messages** screen for manual inspection, AI analysis, or 1-tap rule creation.

### 3. 🤖 On-Device AI Fallback (Isolated Process `:ai`)
- **Isolated Process Architecture:** Google LiteRT-LM (`0.16.1`) executes inside a separate Android process (`:ai`). If heavy model inference runs out of memory or hits an unmanaged native fault, only the background worker restarts; the main user interface remains responsive and crash-free.
- **Isolated Task vs. Coach Conversations:** Stateless extraction and classification prompts run in fresh single-turn `Conversation` instances (`temperature = 0.1`, token-capped and `< 256 KB` Binder-guarded), keeping untrusted SMS/email/PDF text isolated from the interactive AI Coach chat conversation.
- **Validated Outputs:** AI fallback parsing enforces valid transaction/account enums, verifies extracted amounts against source text tokens, and restricts suggested categories to existing categories.
- **Graceful Fallback:** If an AI model is not installed or enabled, the app continues normal operation using standard deterministic parsers and database analytics.

### 4. ⚙️ Rules Engine & Learned Associations
- **Custom Transaction Rules:** Create declarative rules with flexible conditions (`CONTAINS`, `EQUALS`, `STARTS_WITH`, `REGEX`, plus numeric comparisons) across transaction fields (`RAW_MERCHANT`, `SMS_BODY`, `ACCOUNT`, `AMOUNT`) with standard `AND`-before-`OR` precedence to automatically reassign categories, rewrite vendor names, or block noise transactions.
- **Learned Rules:** The system learns category associations as you manually categorize transactions, automatically applying them to future transactions from the same vendor.
- **Automatic Rule Deduplication:** Updating or learning a rule with the same condition and action field (case-insensitive) updates the latest entry in place and removes older duplicates. Existing duplicates are also cleaned up on app startup and after backup restore.

### 5. 🔀 Duplicate Account Auto-Merge & Manual Merging
- **Confidence Scoring:** Automatically identifies duplicate financial accounts (e.g., matching normalized lowercase `bankKey` and last 4 digits). High-confidence matches are eligible for automatic merging, while ambiguous pairs are surfaced as suggested merges.
- **Full Undo Support:** Every merge operation records account snapshots, moved transaction IDs, surviving aliases, and `not_same_pairs` snapshots in Room DB (`merge_log`). You can review merge history and reverse any merge with 1 tap without losing opening balance anchors or pre-existing aliases.
- **User Edit Protection:** Accounts with user-customized display names, types, or last-4 digits are protected against automated merges.
- **Manual Account Merge:** Merge any two accounts on demand with custom field selections (surviving name, balance, and account type).

### 6. 🛠️ Comprehensive Manual Control & Sticky Edits
- **Batch Transaction Actions:** Bulk delete transactions, bulk recategorize, or bulk move transactions to another account.
- **Sticky Edits (`editedFields`):** Tracks manual overrides for categories, vendors, accounts, or descriptions to ensure automated ingestion passes never overwrite user choices.
- **Undo Delete Stash & Unlinking:** Deleting transactions offers an immediate undo snackbar to restore records without data loss, and deleting one leg of a linked reimbursement unlinks the partner row cleanly.
- **Transaction Merging:** Merge duplicate charges (e.g., SMS and email alerts for the same purchase) into a single unified record.

### 7. 🏠 Rebuilt Home & Net Available Balance Engine
- **7-Section Dashboard:** Features a clean `LazyColumn` layout with Header (sync status & AI Coach launcher), slim Needs-Attention strip, Net Available Balance Card, Total Spends tile (Month/Week toggle, True Spend gauge, Gross/Split breakdown), Recent Transactions (with "See All >"), My Accounts tile, and 14-week Activity Heatmap (with TalkBack summary).
- **Anchor-Based Balance Engine:** Accounts use immutable anchor timestamps (`openingBalancePaise`, `openingOwedPaise`, `openingAsOf`). Derived balances dynamically calculate from anchors (`anchor + credits - debits` for savings, `anchorOwed + debits - credits` for cards).
- **True Net Available Balance:** Headline displays strictly `savings balances - credit card owed`. Credit card bill transfers (`CC_BILL_TRANSFER`) and internal transfers between own accounts leave net available balance completely unchanged. Available credit is never inflated into the net balance headline.
- **Discrepancy Alerts:** Highlights discrepancies between derived balance and bank-reported message balance (including `₹0.00` bank balances), with a 1-tap "Use bank balance" anchor update or an optional "Auto-use bank-reported balances" setting.

### 8. 👥 Bidirectional Splits, Friend-Paid Expenses & Repayments
- **Bidirectional Debt Summary:** Top summary card displays both "You owe ₹X" and "Owed to you ₹Y" alongside the net balance per friend.
- **Friend-Paid Expenses:** Record an expense a friend paid on your behalf directly from the Add Transaction sheet. Debits zero accounts, counts your share toward True Spend, and records an `OWED_BY_ME` debt in Room DB without inflating gross spending.
- **FIFO Settlement Engine:** "They paid me" settles incoming friend debts oldest first (clamped atomically at `amountOwedPaise`). "I paid them" debits your selected bank account, settles `OWED_BY_ME` debts FIFO, and records any excess overpayment as a normal expense on that account.
- **Smart Repayment Suggestions:** Outgoing bank payments matching a friend's SMS/UPI alias trigger 1-tap settlement suggestions directly on the Splits screen.

### 9. 🧭 Bottom Navigation, Accessibility & Theme Hardening
- **5-Slot Floating Bar:** `FloatingPillBottomBar` keeps its pill-shaped 5-slot layout (Home, Analytics, Center Add (+), Splits, and Settings) with expanding labels, spring press animations, scroll auto-hide, `>= 48dp` touch targets, and TalkBack `Role.Tab` / `Role.Button` semantics.
- **WCAG 2.1 AA & Reduced Motion:** Computed tonal text and light `primary` colors meet `>= 4.5:1` contrast across all 8 seed presets in light and dark modes, `isAmoledMode` switches dark surfaces to true black, `rememberReducedMotion()` respects OS `ANIMATOR_DURATION_SCALE == 0`, and interactive lists/expandable cards carry `semantics` headings, `stateDescription`, and font-scale-safe `.heightIn` layouts.
- **True Edge-to-Edge & Cold-Start Matching:** Native `enableEdgeToEdge()` and separate light/night `themes.xml` window backgrounds match the active **System / Dark / Light** mode with no cold-start flash.

### 10. ⚙️ Dedicated Settings Hub, Sync & Privacy-Hardened Diagnostics
- **Sub-Screen Navigation:** Modular settings hub with pushed screens for Sync & Data, Backup & Restore, Organize (Categories & Vendors, Review Queue, Rules), Accounts, AI Diagnostics, Appearance & Profile, and a guarded Danger Zone.
- **Sync & Data Engine:** Keyset cursor pagination for SMS avoids Android SQLite limit rejection. Manual **Sync Now** and **Sync SMS from date** run directly in-process via `InboxSmsScanner.scanInboxFromDate(...)`, while onboarding and background fallbacks use WorkManager `2.12.0`. The **Sync SMS from date** dialog defaults to Last 30 Days (`1st of Month`, `Last 7 Days`, `Last 30 Days`, `Last 90 Days`), caps future dates, offers a safe **Re-check previously scanned SMS** toggle that enriches rather than duplicates edited or unparsed rows, reports live progress/status, and checks `READ_SMS` permission. Local Gmail notification capture watches incoming Gmail alerts using editable custom bank senders without any network login.
- **Detailed Ingestion Debug Log (`DetailedIngestionLog`):** **OFF by default** and configurable with a **24-hour auto-expiry diagnostic mode**. Raw SMS, notification extra, and PDF snippet payloads are redacted/hashed (`[sha256:...]`) before writing to `filesDir/debug_logs/ingestion_log.jsonl` (capped at 500 entries / 5 MB, excluded from Android backups, with only a small preview ring buffer kept in RAM). Uncaught errors append to a separate lock-free `crash_log.jsonl`. Exported `.jsonl` and shared reports always strip raw payloads and scrub PII (UPI IDs, account tails, phone/ref numbers, email addresses, and currency amounts).
- **Guarded Danger Zone:** Clear separation between "Clear Transactions Only" (reverts accounts to opening anchors, preserves metadata) and "Reset Everything" (factory defaults), both requiring typed "DELETE" confirmation.

### 11. 📊 Budgets & Intelligent Insights
- **Monthly Targets:** Set overall and per-category monthly spending limits with color-coded progress indicators.
- **Burn Rate Warnings:** Flags categories where spending pace outpaces elapsed days in the billing cycle.
- **High-Frequency Leaks:** Highlights recurring micro-transactions across the week.
- **Week-over-Week Spikes:** Alerts when spending in a category jumps significantly compared to the prior week.

### 12. 💾 Local Backup & Restore (Optional AES-256-GCM Encryption)
- **Encrypted or Plaintext JSON Backup:** Export transactions, accounts, categories, rules, and friends via Android Storage Access Framework (SAF). Backups support optional **AES-256-GCM + PBKDF2WithHmacSHA256** (210,000 iterations) passphrase encryption (`campusfold-enc-v1` envelope) with `includeRawSms` defaulting to `false`. Plaintext JSON remains selectable with an explicit warning and legacy plaintext backups remain readable on import.
- **Bounded Memory-Safe Parsing:** Backup imports enforce a 50 MB read cap and use buffered streaming export to avoid memory spikes on large databases.

### 13. 📄 On-Device Bank Statement Importer
- **Supported Formats:** Imports bank and card spreadsheets (**CSV, TSV, and XLSX**) via `StatementTableParser` (OpenCSV + pure-Kotlin `XlsxReader` with fail-closed XML external-entity protection) with saved per-bank column mappings, plus **6 PDF parsers** (**Axis Bank Savings/Current**, **GPay**, **PhonePe**, **Paytm**, **Slice**, and **ICICI Bank**, including password-protected PDFs) under **Settings > Sync & Data > Bank Statement Import**. Legacy binary `.xls` files are not supported (save as `.xlsx` or `.csv`).
- **Bounded Streaming & Preview Controls:** Statement and PDF reads are capped at 25 MB and stream PDFs to a temporary file (`MemoryUsageSetting.setupTempFileOnly()`). Interactive import dialogs provide target account selection, start date chips, balance update toggle, column mapping, and a **Review transactions** view with All/New/Duplicates filters.
- **Duplicate Matching & Enrichment:** `StatementDuplicateMatcher` uses O(1) hash maps and chunked DB preloads to match against existing SMS, email, manual, and statement rows (direction- and amount-checked ref match first, then same calendar day + account + amount + direction, then row fingerprint, plus optional ±1 day fuzzy duplicate warnings). Duplicate rows start unchecked; keeping one checked enriches the existing transaction instead of inserting a copy.
- **Offline Privacy & Diagnostics:** All statement parsing runs on-device using `pdfbox-android` for PDFs. PDF passwords stay strictly in memory for the current unlock attempt and are never written to DataStore, Room, or logs.

---

## 📲 Setup Guide

### Step 1: Install the APK
1. Download the latest `CampusFold-2.5.0.apk` from [GitHub Releases](https://github.com/bluntking/CampusFoldTracker/releases).
2. Open the downloaded APK on your Android device to install or update in-place.

### Step 2: Permissions
During the onboarding flow, CampusFold requests the following permissions:
- **`READ_SMS` & `RECEIVE_SMS`:** Required to import past financial messages and capture new transaction SMS alerts in real time.
- **`POST_NOTIFICATIONS`:** (Android 13+, requested separately from SMS permissions) Used to deliver optional budget limit warnings and transaction confirmations.
- **`BIND_NOTIFICATION_LISTENER_SERVICE` (Optional):** Used by `GmailNotificationListenerService` for local, on-device capture of incoming Gmail bank alert notifications (no IMAP, no OAuth, no App Password required). On Android 13–15, if the toggle is blocked after installing an APK update, open **App Info > ⋮ > Allow restricted settings** before granting Notification Access.
- **`INTERNET`:** Used solely for optional HuggingFace on-device AI model downloads (HTTPS + pinned SHA-256 checksums).
- **`WAKE_LOCK`:** Ensures the background SMS receiver safely finishes database ingestion without being killed by device sleep modes.

### Step 3: Enable Local Gmail Notification Capture (Optional)
To automatically import transaction alerts from Gmail notifications without sharing credentials:
1. During onboarding or in **Settings > Sync & Data**, tap **Grant Access** under **Gmail Notification Listener**.
2. Enable Notification Access for **CampusFold**.
3. If Android 13–15 restricts Notification Access for sideloaded APKs, open **App Info > ⋮ > Allow restricted settings** first, then return and enable access.
4. No Google sign-in, OAuth token, IMAP setup, or App Password is needed; `GmailNotificationListenerService` reads incoming alert notifications locally on your device.

### Step 4: Configure On-Device AI (Optional)
1. In the AI Coach or Onboarding screen, download the recommended on-device model (Qwen 2.5 0.5B, ~547 MB; Wi-Fi recommended).
2. Download a verified model directly within the app, or import an existing `.litertlm` / `.task` file using Android Storage Access Framework (file extension and SHA-256 are checked against `AiModelCatalog`).
3. You can skip this step at any time; all core parsing, rules, budgets, and splitting features work completely without an AI model.

### Step 5: Run Your First Scan
1. In settings or onboarding, choose your scan window (1, 3, 6 months, or All).
2. Tap **Scan SMS Inbox** (or **Scan Active** in **Settings > Sync & Data** for visible Gmail notifications) to automatically discover accounts, vendors, categories, and historical transactions.

---

## 🔒 Privacy & Data Policy

- **On-Device Storage:** All financial records, transactions, account numbers, balances, split items, and custom rules are stored exclusively on your device in a **SQLCipher-encrypted** SQLite Room v8 database (`net.zetetic:sqlcipher-android`) with a hardware-backed Android Keystore key, and sensitive DataStore preferences are encrypted at rest via `KeystoreHelper` (fail-closed, migrating legacy unprefixed strings on access). Android cloud backup and device transfer rules exclude the Keystore-wrapped DB key, diagnostics, and AI shared preferences.
- **Diagnostics & Lockscreen Privacy:** Transaction, custom, and budget notifications use `NotificationCompat.VISIBILITY_PRIVATE` with redacted public lockscreen summaries. The Gmail listener activity log records only redacted metadata (timestamp, outcome tag, and short bank/reason label), capped at 15 entries. Detailed Ingestion Debug Logging (`DetailedIngestionLog`) is **OFF by default**, auto-expires after 24 hours when enabled, hashes/redacts raw SMS, notification, and PDF snippets on disk (`filesDir/debug_logs/ingestion_log.jsonl`, capped at 500 entries / 5 MB, excluded from backups), logs uncaught errors to a separate lock-free `crash_log.jsonl`, and scrubs PII from every exported or shared report.
- **Optional Encrypted Backups:** Local JSON backups support optional **AES-256-GCM + PBKDF2WithHmacSHA256** (210,000 iterations) passphrase encryption and exclude `rawSms` by default (`includeRawSms = false`). Unencrypted plaintext JSON backups remain selectable with an explicit warning.
- **Verified AI Model Downloads:** All downloadable on-device models (e.g. Qwen 2.5 0.5B) enforce HTTPS, HuggingFace host allowlisting (`huggingface.co` / `hf.co`) across redirects, `Content-Range` verification on resumed downloads, and mandatory SHA-256 checksum pinning.
- **No Analytics or Remote Tracking:** There are no telemetry SDKs, analytics trackers, advertising IDs, or external reporting servers embedded in the application.
- **Network Boundaries:** Network access (`INTERNET`) is strictly restricted to one explicit user-initiated operation: downloading optional quantized AI model weights from HuggingFace when you choose to install an on-device model. Financial data is never transmitted to any third-party cloud service or external API.

---

## 🏛️ Supported Banks

CampusFold provides broad financial transaction coverage through the integrated `:parser-core` engine (supporting institutions such as Axis Bank, HDFC Bank, ICICI Bank, State Bank of India, Punjab National Bank, Bank of Baroda, Kotak Mahindra, Federal Bank, Canara Bank, Union Bank, Jupiter, Slice, Cred, and many others, along with international bank alert formats).

If an incoming SMS or email alert is not recognized by existing patterns, it is automatically saved to the **Review Queue** or **Unparsed Messages** list, allowing you to review it, parse it via Local AI, or define a rule with 1 tap.

---

## 🏗️ Tech Stack & Dependencies

- **Language:** Kotlin 2.3.21
- **Android Gradle Plugin (AGP):** 9.2.1
- **KSP:** 2.3.9
- **Target SDK:** 35 | **Compile SDK:** 35 | **Min SDK:** 26 (Android 8.0+)
- **UI Framework:** Jetpack Compose (BOM `2024.06.00`), Material 3, Material Icons Extended
- **Architecture & Lifecycle:** Manual `AppContainer` DI on `CampusFoldApplication`, `TransactionRunner` atomic transaction seam, interface-decoupled `MergeAdvisor`/`EntityFallbackAdvisor`, cycle-free package layering (`core/money`, `data/security`, `data/backup`, `domain/budget`, `data/model`), AndroidX Lifecycle 2.8.4 (`lifecycle-runtime-compose`, `lifecycle-viewmodel-compose`)
- **Database:** AndroidX Room 2.8.4 (schema v8, `room-runtime`, `room-ktx`, `room-compiler`) with SQLCipher 4.6.1 (`net.zetetic:sqlcipher-android`) and KSP schema exports
- **Concurrency:** Kotlinx Coroutines 1.11.0 (`kotlinx-coroutines-core`, `kotlinx-coroutines-android`)
- **Preferences & Security:** AndroidX DataStore Preferences 1.1.1 with Android Keystore AES-GCM encryption, PBKDF2 + AES-256-GCM backup envelope
- **Local AI Engine:** Google LiteRT-LM Android 0.16.1 (`litertlm-android`) in isolated `:ai` process
- **Background Tasks:** AndroidX WorkManager 2.12.0 (`work-runtime-ktx`)
- **Email & SMS Capture:** Real-time `SmsReceiver`, `InboxSmsScanner`, and local `GmailNotificationListenerService` (Android `NotificationListenerService`; no IMAP, OAuth, or App Password)
- **PDF & Spreadsheet Parsing:** `com.tom-roush:pdfbox-android:2.0.27.0` (Apache 2.0), `com.opencsv:opencsv:5.12.0`, and pure-Kotlin `XlsxReader` for offline bank statement import
- **Build & CI/CD:** R8 minification & resource shrinking on release builds, fail-fast env-var release signing (`-PallowUnsignedRelease=true` only for unsigned PR checks), `apksigner verify`, SHA-pinned GitHub Actions (`build-apk.yml`) on JDK 17 running `:app` + `:parser-core` unit tests, Android Lint, and signed GitHub Releases

---

## 🙏 Credits

- **PennyWise AI:** Sincere thanks to [PennyWise AI](https://github.com/pennywise-ai) (licensed under AGPL-3.0) for the multi-bank parsing architecture in `:parser-core`, statement parsers, and declarative transaction rules design.
