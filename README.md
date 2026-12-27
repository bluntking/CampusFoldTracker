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

**CampusFoldTracker** (launcher display: **CampusFold**) is a privacy-first, on-device Android expense tracker, multi-account financial ledger, bill-splitting manager, and on-device AI financial coach built natively with Kotlin and Jetpack Compose. It uses Material You (Material 3) tonal theming with borderless tonal cards, **System / Dark / Light** theme modes (defaulting to **System**), wallpaper dynamic colors enabled by default on Android 12+, and 8 preset seed swatches (Emerald `#10B981` default, Teal, Ocean, Amber, Coral, Olive, Rose, and Slate) when dynamic colors are off or on Android 8–11.

---

## 🚀 Core Features

### 1. 📭 Automatic Discovery from SMS, Gmail IMAP & Notifications
- **Automatic Account & Transaction Detection:** Discovers accounts, debit/credit transactions, merchant vendors, and categories from incoming financial SMS alerts, Gmail IMAP synchronizations, and real-time Gmail notifications.
- **Reliable Gmail Notification Listener (Android 13–15):** Parses single and grouped notifications (`EXTRA_BIG_TEXT`, `EXTRA_TEXT_LINES` / `InboxStyle`, `MessagingStyle`, and group summaries) without dropping subjects, skips group summaries when individual child notifications exist in the same group, deduplicates truncated alerts arriving within ±15 min of a full alert (preventing spurious `"Unassigned Account"` rows in either arrival order), strips Axis Bank legal disclaimer footers before extracting vendor names, recognizes bank display names, detects Android 15 sensitive-content redaction, rebinds stale connections automatically, and posts confirmation notifications for imported alerts. Settings > Sync & Data shows live binding status, a **Scan Active** catch-up button, and a redacted 15-entry recent activity log.
- **Exact Paise Integer Arithmetic:** All monetary amounts, balances, and shared splits are calculated and stored internally as exact 64-bit integer paise (`amountPaise`, `balancePaise`, `myActualSharePaise`), eliminating floating-point rounding errors and balance drift.
- **Credit Card Bill Transfer Recognition:** Payments towards credit card accounts are classified as internal transfers (`CC_BILL_TRANSFER`), avoiding artificial inflation of income or expense totals.

### 2. 🏦 Multi-Bank Parsing Engine (`:parser-core`)
- **Extensive Bank Coverage:** Integrates a modular `:parser-core` engine with regex and heuristics inspired by PennyWise AI alongside custom parsers.
- **Review Queue & Unparsed Messages:** Any transaction SMS or email that fails exact pattern matching is routed to the **Review Queue** or **Unparsed Messages** screen for manual inspection, AI analysis, or 1-tap rule creation.

### 3. 🤖 On-Device AI Fallback (Isolated Process `:ai`)
- **Isolated Process Architecture:** Google LiteRT-LM (`0.16.1`) executes inside a separate Android process (`:ai`). If heavy model inference runs out of memory or hits an unmanaged native fault, only the background worker restarts; the main user interface remains responsive and crash-free.
- **Unstructured Message Parsing:** Extracts structured `{amount, type, merchant, bank, accountLast4}` entities from irregular or non-templated financial notifications.
- **Context-Aware AI Coach:** An interactive chat assistant powered by on-device models (e.g. Qwen 2.5 0.5B) injected with live on-device context (monthly true spend, top categories, friend debt totals, and account balances).
- **Graceful Fallback:** If an AI model is not installed or enabled, the app continues normal operation using standard deterministic parsers and database analytics.

### 4. ⚙️ Rules Engine & Learned Associations
- **Custom Transaction Rules:** Create declarative rules with flexible conditions (`CONTAINS`, `EQUALS`, `STARTS_WITH`, `REGEX`) across transaction fields (`RAW_MERCHANT`, `SMS_BODY`, `ACCOUNT`, `AMOUNT`) to automatically reassign categories, rewrite vendor names, or block noise transactions.
- **Learned Rules:** System learns category associations as you manually categorize transactions, automatically applying them to future transactions from the same vendor.
- **Automatic Rule Deduplication:** Updating or learning a rule with the same condition and action field (case-insensitive) updates the latest entry in place and removes older duplicates. Existing duplicates are also cleaned up on app startup and after backup restore.

### 5. 🔀 Duplicate Account Auto-Merge & Manual Merging
- **Confidence Scoring:** Automatically identifies duplicate financial accounts (e.g., matching bank identifier and last 4 digits). High-confidence matches are eligible for automatic merging, while ambiguous pairs are surfaced as suggested merges.
- **Full Undo Support:** Every merge operation records snapshots and moved transaction IDs in Room DB. You can review merge history and reverse any merge with 1 tap.
- **User Edit Protection:** Accounts with user-customized display names or account types are protected against automated merges.
- **Manual Account Merge:** Merge any two accounts on demand with custom field selections (surviving name, balance, and account type).

### 6. 🛠️ Comprehensive Manual Control & Sticky Edits
- **Batch Transaction Actions:** Bulk delete transactions, bulk recategorize, or bulk move transactions to another account.
- **Sticky Edits (`editedFields`):** Tracks manual overrides for categories, vendors, accounts, or descriptions to ensure automated ingestion passes never overwrite user choices.
- **Undo Delete Stash:** Deleting transactions offers an immediate undo snackbar to restore records without data loss.
- **Transaction Merging:** Merge duplicate charges (e.g., SMS and email alerts for the same purchase) into a single unified record.

### 7. 🏠 Rebuilt Home & Net Available Balance Engine
- **7-Section Dashboard:** Features a clean LazyColumn layout with Header (sync status & AI Coach launcher), slim Needs-Attention strip, Net Available Balance Card, Total Spends tile (Month/Week toggle, True Spend gauge, Gross/Split breakdown), Recent Transactions (with "See All >"), My Accounts tile, and 14-week Activity Heatmap.
- **Anchor-Based Balance Engine:** Accounts use immutable anchor timestamps (`openingBalancePaise`, `openingOwedPaise`, `openingAsOf`). Derived balances dynamically calculate from anchors (`anchor + credits - debits` for savings, `anchorOwed + debits - credits` for cards).
- **True Net Available Balance:** Headline displays strictly `savings balances - credit card owed`. Credit card bill transfers (`CC_BILL_TRANSFER`) and internal transfers between own accounts leave net available balance completely unchanged. Available credit is never inflated into the net balance headline.
- **Discrepancy Alerts:** Highlights discrepancies between derived balance and bank-reported message balance, with a 1-tap "Use bank balance" anchor update or an optional "Auto-use bank-reported balances" setting.

### 8. 👥 Bidirectional Splits, Friend-Paid Expenses & Repayments
- **Bidirectional Debt Summary:** Top summary card displays both "You owe ₹X" and "Owed to you ₹Y" alongside the net balance per friend.
- **Friend-Paid Expenses:** Record an expense a friend paid on your behalf directly from the Add Transaction sheet. Debits zero accounts, counts your share toward True Spend, and records an `OWED_BY_ME` debt in Room DB without inflating gross spending.
- **FIFO Settlement Engine:** "They paid me" settles incoming friend debts oldest first. "I paid them" debits your selected bank account, settles `OWED_BY_ME` debts FIFO, and records any excess overpayment as a normal expense on that account.
- **Smart Repayment Suggestions:** Outgoing bank payments matching a friend's SMS/UPI alias trigger 1-tap settlement suggestions directly on the Splits screen.

### 9. 🧭 Bottom Navigation & Pushed Screens
- **5-Slot Floating Bar:** `FloatingPillBottomBar` keeps its pill-shaped 5-slot layout (Home, Analytics, Center Add (+), Splits, and Settings) with expanding labels, spring press animations, and scroll auto-hide, tinted dynamically to match the active Material You palette.
- **Pushed Screens:** Dedicated `TransactionsScreen` (with search, category/vendor drill-down, date grouping, bulk actions) and full `AccountsScreen` with system-back handling. Pushed screens keep the floating pill bar visible with Home highlighted.
- **True Edge-to-Edge & Cold-Start Matching:** Native `enableEdgeToEdge()` and separate light/night `themes.xml` window backgrounds match the active **System / Dark / Light** mode with no cold-start flash.

### 10. ⚙️ Dedicated Settings Hub & Enhanced Sync
- **Sub-Screen Navigation:** Modular settings hub with pushed screens for Sync & Data, Backup & Restore, Organize (Categories & Vendors, Review Queue, Rules), Accounts, AI Diagnostics, Appearance & Profile, and a guarded Danger Zone.
- **Sync & Data Engine:** Keyset cursor pagination for SMS avoids Android SQLite limit rejection. Manual **Sync Now** and **Sync SMS from date** run directly in-process via `InboxSmsScanner.scanInboxFromDate(...)` (avoiding WorkManager startup failures), while onboarding and background fallbacks use WorkManager `2.12.0`. The **Sync SMS from date** dialog defaults to Last 30 Days (`1st of Month`, `Last 7 Days`, `Last 30 Days`, `Last 90 Days`), caps future dates, offers a safe **Re-check previously scanned SMS** toggle that enriches rather than duplicates edited or unparsed rows, reports live progress/status, and checks `READ_SMS` permission. Gmail sync runs on open with 60s debounce, 100-msg batch ingestion with post-commit UID checkpointing, FetchProfile prefetching, RBI domain filtering (`.bank.in`, `.fin.in`), and editable custom bank senders.
- **Detailed Ingestion Debug Log:** Saves rolling parser, entity-resolution, dedup, worker lifecycle, error, full stack-trace (capped at 16 KB), and raw notification/SMS/email traces locally in `filesDir/debug_logs/ingestion_log.jsonl` (ON by default, capped at 500 entries / 5 MB, excluded from Android backups). Exported `.jsonl` reports include a runtime permission and listener state header snapshot. Both **Settings > Sync & Data** and **Diagnostics** provide a pause toggle, live entry/size stats, an expandable JSON preview, and one-tap **Export (.jsonl)**, **Share**, and **Clear** controls (plus an inline **Export debug log** action when an SMS scan fails).
- **Guarded Danger Zone:** Clear separation between "Clear Transactions Only" (reverts accounts to opening anchors, preserves metadata) and "Reset Everything" (factory defaults), both requiring typed "DELETE" confirmation.

### 11. 📊 Budgets & Intelligent Insights
- **Monthly Targets:** Set overall and per-category monthly spending limits with color-coded progress indicators.
- **Burn Rate Warnings:** Flags categories where spending pace outpaces elapsed days in the billing cycle.
- **High-Frequency Leaks:** Highlights recurring micro-transactions across the week.
- **Week-over-Week Spikes:** Alerts when spending in a category jumps significantly compared to the prior week.

### 12. 💾 Local Backup & Restore
- **Streaming JSON Export & Import:** Export all transactions, accounts, categories, rules, and friends to an open JSON file via Android Storage Access Framework (SAF).
- **Memory-Efficient Streaming:** Streams data via buffered chunk writing to prevent memory spikes on large databases.

### 13. 📄 On-Device Bank Statement Importer
- **Supported Formats:** Imports bank and card spreadsheets (**CSV, TSV, and XLSX**) via the generic column-auto-detecting `StatementTableParser` (OpenCSV + pure-Kotlin `XlsxReader`) with saved per-bank column mappings, plus **6 PDF parsers** (**Axis Bank Savings/Current**, **GPay**, **PhonePe**, **Paytm**, **Slice**, and **ICICI Bank**, including password-protected PDFs) under **Settings > Sync & Data > Bank Statement Import**. Legacy binary `.xls` files are not supported (save as `.xlsx` or `.csv`).
- **Column Mapping & Preview Controls:** Spreadsheet imports auto-detect header rows, date/amount columns, and formats with an interactive mapper (height-capped to screen size) and sample row preview; mappings can be remembered per bank header signature. Statement import uses a compact summary view (target account override, single-row scrollable start date chips, balance update toggle, and pinned Cancel/Import buttons) paired with a dedicated **Review transactions** sub-menu featuring All/New/Duplicates filter chips, Select all new/Clear all, and a flexible scrollable list with pinned Back/Done buttons.
- **Duplicate Matching & Enrichment:** Flags matches against existing SMS, email, manual, and previously imported statement rows (RRN/UPI ref first, then same calendar day + account + amount + direction, then row fingerprint) using 1-to-1 consumption. Duplicate rows start unchecked; keeping one checked enriches the existing transaction instead of inserting a copy.
- **Offline Privacy & Diagnostics:** All statement parsing runs on-device using `pdfbox-android` for PDFs. PDF passwords stay strictly in memory for the current unlock attempt and are never written to DataStore, Room, or logs. Parse attempts log diagnostic metadata (`SUCCESS`, `TABLE_DETECTED`, `PASSWORD_REQUIRED`, `UNSUPPORTED_FORMAT`, `ERROR`) to the local ingestion log with a 1-tap **Export debug log** button on errors.

---

## 📲 Setup Guide

### Step 1: Install the APK
1. Download the latest `CampusFold-2.4.1.apk` from [GitHub Releases](https://github.com/bluntking/CampusFoldTracker/releases).
2. Open the downloaded APK on your Android device to install or update in-place.

### Step 2: Permissions
During the onboarding flow, CampusFold requests the following permissions:
- **`READ_SMS` & `RECEIVE_SMS`:** Required to import past financial messages and capture new transaction SMS alerts in real time.
- **`POST_NOTIFICATIONS`:** (Android 13+) Used to deliver optional budget limit warnings and transaction confirmations.
- **`BIND_NOTIFICATION_LISTENER_SERVICE` (Optional):** Used by `GmailNotificationListenerService` for real-time local capture of incoming bank email notifications alongside IMAP sync. On Android 13–15, if the toggle is blocked after installing an APK update, open **App Info > ⋮ > Allow restricted settings** before granting Notification Access.
- **`INTERNET`:** Used exclusively for secure Gmail IMAP synchronization over SSL and optional AI model downloads.
- **`WAKE_LOCK`:** Ensures the background SMS receiver safely finishes database ingestion without being killed by device sleep modes.

### Step 3: Connect Gmail (Optional)
To automatically import transaction receipts and bank credit emails:
1. Enable **2-Step Verification** on your Google Account.
2. Go to **Google Account Settings > Security > App Passwords** and generate a 16-character App Password.
3. In CampusFold, enter your Gmail address and generated App Password.
4. Passwords are encrypted at rest using the hardware-backed **Android Keystore**.

### Step 4: Configure On-Device AI (Optional)
1. In the AI Coach or Onboarding screen, download the recommended on-device model (Qwen 2.5 0.5B).
2. Download an optimized model directly within the app, or import an existing `.bin` / `.task` file using Android Storage Access Framework.
3. You can skip this step at any time; all core parsing, rules, budgets, and splitting features work completely without an AI model.

### Step 5: Run Your First Scan
1. In settings or onboarding, choose your scan window (1, 3, 6 months, or All).
2. Tap **Scan SMS Inbox** or **Sync Gmail** to automatically discover accounts, vendors, categories, and historical transactions.

---

## 🔒 Privacy & Data Policy

- **On-Device Storage:** All financial records, transactions, account numbers, balances, split items, and custom rules are stored exclusively on your device in a **SQLCipher-encrypted** SQLite Room database (`net.zetetic:sqlcipher-android`) with a hardware-backed Android Keystore key, and sensitive DataStore preferences are encrypted at rest via `KeystoreHelper` (fail-closed).
- **Local Statement Parsing & Diagnostics:** Uploaded bank statement files are parsed offline on-device; PDF passwords live only in memory and are never saved or logged. The Gmail listener activity log records only redacted metadata (timestamp, outcome tag, and short bank/reason label), capped at 15 entries. Detailed Ingestion Debug Logging (ON by default, pauseable in Settings) writes raw notification, SMS, email, and dedup traces strictly to app-private `filesDir/debug_logs/ingestion_log.jsonl` (capped at 500 entries / 5 MB) and is excluded from cloud backup and device transfer; it leaves the device only when you explicitly export or share it.
- **Verified AI Model Downloads:** All downloadable on-device models (e.g. Qwen 2.5 0.5B) enforce HTTPS + HuggingFace host allowlisting across redirects and mandatory SHA-256 checksum pinning.
- **No Analytics or Remote Tracking:** There are no telemetry SDKs, analytics trackers, advertising IDs, or external reporting servers embedded in the application.
- **Network Boundaries:** Network access is strictly restricted to two explicit user-initiated operations:
  1. Direct IMAP SSL connection to `imap.gmail.com:993` when you configure and run Gmail synchronization.
  2. Downloading quantized AI model weights when you choose to download an on-device model.
- Financial data is never transmitted to any third-party cloud service or external API.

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
- **Architecture & Lifecycle:** AndroidX Lifecycle 2.8.4 (`lifecycle-runtime-compose`, `lifecycle-viewmodel-compose`)
- **Database:** AndroidX Room 2.8.4 (`room-runtime`, `room-ktx`, `room-compiler`) with SQLCipher 4.6.1 (`net.zetetic:sqlcipher-android`) and KSP schema exports
- **Concurrency:** Kotlinx Coroutines 1.11.0 (`kotlinx-coroutines-core`, `kotlinx-coroutines-android`)
- **Preferences:** AndroidX DataStore Preferences 1.1.1 with Android Keystore AES-GCM encryption
- **Local AI Engine:** Google LiteRT-LM Android 0.16.1 (`litertlm-android`)
- **Background Tasks:** AndroidX WorkManager 2.12.0 (`work-runtime-ktx`)
- **Mail Protocols:** Direct TLS (`SSLSocket`) Gmail IMAP client (`imap.gmail.com:993`) and optional `GmailNotificationListenerService`
- **PDF & Spreadsheet Parsing:** `com.tom-roush:pdfbox-android:2.0.27.0` (Apache 2.0), `com.opencsv:opencsv:5.12.0`, and pure-Kotlin `XlsxReader` for offline bank statement import
- **Build & CI/CD:** R8 minification & resource shrinking on release builds, env-var release signing, and GitHub Actions (`build-apk.yml`) running `:app` + `:parser-core` unit tests and signed `assembleRelease` GitHub Releases

---

## 🙏 Credits

- **PennyWise AI:** Sincere thanks to [PennyWise AI](https://github.com/pennywise-ai) (licensed under AGPL-3.0) for the multi-bank parsing architecture in `:parser-core` and the declarative transaction rules design.
