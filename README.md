<img src="assets/ferret-logo.svg" width="56" alt="Ferret logo" align="left" />

# Ferret

**Private, on-device personal expense tracker, multi-account ledger, and bill-splitting app for Android.**

<br clear="left" />

[![Direct APK Download](https://img.shields.io/badge/Direct%20APK-Download%20(No%20ZIP)-F59E0B.svg?logo=android)](https://github.com/bluntking/Ferret/releases)
[![Build Android APK](https://github.com/bluntking/Ferret/actions/workflows/build-apk.yml/badge.svg)](https://github.com/bluntking/Ferret/actions/workflows/build-apk.yml)
[![Platform](https://img.shields.io/badge/Platform-Android%208.0%2B%20(API%2026%2B)-black.svg?style=flat&logo=android)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.3.21-7F52FF.svg?style=flat&logo=kotlin)](https://kotlinlang.org)
[![Compose](https://img.shields.io/badge/Jetpack%20Compose-BOM%202024.06.00-4285F4.svg?style=flat&logo=jetpackcompose)](https://developer.android.com/jetpack/compose)
[![Room](https://img.shields.io/badge/Room%20DB-2.8.4-orange.svg?style=flat)](https://developer.android.com/training/data-storage/room)
[![LiteRT-LM](https://img.shields.io/badge/LiteRT--LM-0.16.1-00C49F.svg?style=flat&logo=google)](https://ai.google.dev)

> ### Breaking Change (`v3.0.0`)
> - **Clean-Slate Rebrand to Ferret:** `v3.0.0` introduces the **Ferret** identity for general-purpose personal finance tracking.
> - **Separate App Install (`com.ferret.tracker`):** Ferret uses the `com.ferret.tracker` application ID, so `v3.0.0` installs as a fresh app alongside any prior `v2.x` install rather than overwriting it. Future `Ferret` `v3.x` updates install in-place.
> - **Fresh Encrypted Storage & Ferret-Only Backups (`ferret-enc-v1`):** Ferret stores records in a new SQLCipher database (`ferret_tracker.db` with `FerretMasterKey` and `ferret_prefs` DataStore) and exports/imports only Ferret backups (`ferret-enc-v1` encrypted envelopes or Ferret v4 JSON). Previous `v2.x` backup formats are intentionally not supported.

> ### [Download Latest APK from GitHub Releases](https://github.com/bluntking/Ferret/releases)
> Direct Android `.apk` downloads (`Ferret-3.0.0.apk`, no `.zip` extraction required).

---

Ferret tracks bank SMS alerts, local Gmail bank notifications, and imported bank statements on your phone with no cloud account, no bank login credentials, and no telemetry. Built natively in Kotlin and Jetpack Compose, it uses Material You (Material 3) tonal theming with borderless tonal cards, **System / Dark / Light** modes (defaulting to **System**), an optional pure-black **AMOLED** dark mode, Android 12+ wallpaper dynamic colors, and 8 WCAG 2.1 AA seed swatches (Emerald `#10B981` default, Teal, Ocean, Amber, Coral, Olive, Rose, and Slate).

---

## Core Features

### 1. Automatic Discovery from SMS & Local Gmail Notifications
- **Automatic Account & Transaction Detection:** Discovers accounts, debit/credit transactions, merchant vendors, and categories from incoming financial SMS alerts and local Gmail notifications.
- **Local Gmail Notification Listener (Android 13–15):** `GmailNotificationListenerService` captures incoming bank email notifications locally via Android Notification Access (**no IMAP, no OAuth, and no App Password required**). It parses single and grouped notifications (`EXTRA_BIG_TEXT`, `EXTRA_TEXT_LINES` / `InboxStyle`, `MessagingStyle`, and group summaries) without dropping subjects, skips group summaries when individual child notifications exist in the same group, deduplicates truncated alerts arriving within ±15 minutes of a full alert (preventing spurious `"unassigned"` account rows in either arrival order), strips Axis Bank legal disclaimer footers before extracting vendor names, recognizes bank display names, detects Android 15 sensitive-content redaction, rebinds stale connections automatically, and posts redacted lockscreen-safe confirmation notifications (`VISIBILITY_PRIVATE`). Settings > Sync & Data shows live binding status, a **Scan Active** catch-up button, and a redacted 15-entry recent activity log.
- **Exact Paise Integer Arithmetic:** All monetary amounts, balances, and shared splits are calculated and stored internally as exact 64-bit integer paise (`amountPaise`, `balancePaise`, `myActualSharePaise`), avoiding floating-point rounding errors and balance drift.
- **Credit Card Bill Transfer Recognition:** Payments toward credit card accounts are classified as internal transfers (`CC_BILL_TRANSFER`), keeping income and expense totals accurate.

### 2. Multi-Bank Parsing Engine (`:parser-core`) & Sync Boundary
- **Upstream `:parser-core` Sync Boundary:** `:parser-core` remains a pure Kotlin/JVM module with zero `android.*` or `androidx.*` imports, retaining upstream [PennyWise AI](https://github.com/pennywise-ai) parser compatibility across 178 bank parsers. Ferret-specific parsers and adapters (`MessageExtractor`, `GeneralSmsParser`, `AxisBankEmailParser`) live inside `:app`'s `parser/` package.
- **Financial Safety & Accuracy Guards:** Applies global declined/failed transaction filtering (`FinancialMessageSafety.hasExplicitFailure`), evaluates credit-card refund and reversal signals before card spend fallbacks, uses word-bounded investment and promotional keyword matching, and routes ambiguous directional alerts to the **Review Queue** or **Unparsed Messages** screen for manual inspection, AI analysis, or 1-tap rule creation.

### 3. On-Device AI Fallback (Isolated Process `:ai`)
- **Isolated Process Architecture:** Google LiteRT-LM (`0.16.1`) runs inside a separate Android process (`:ai`). If heavy model inference runs out of memory or hits an unmanaged native fault, only the background worker restarts; the main user interface stays responsive.
- **Isolated Task vs. Coach Conversations:** Stateless extraction and classification prompts run in fresh single-turn `Conversation` instances (`temperature = 0.1`, token-capped and `< 256 KB` Binder-guarded), keeping untrusted SMS, email, and PDF text separate from the interactive AI Coach chat conversation.
- **Validated Outputs:** AI fallback parsing enforces valid transaction and account enums, checks extracted amounts against source text tokens, and restricts suggested categories to existing categories.
- **Graceful Fallback:** Without an AI model installed or enabled, Ferret operates normally using deterministic parsers and database analytics.

### 4. Rules Engine & Learned Associations
- **Custom Transaction Rules:** Create declarative rules with conditions (`CONTAINS`, `EQUALS`, `STARTS_WITH`, `REGEX`, and numeric comparisons) across transaction fields (`RAW_MERCHANT`, `SMS_BODY`, `ACCOUNT`, `AMOUNT`) with standard `AND`-before-`OR` precedence to reassign categories, rewrite vendor names, or block noise transactions.
- **Learned Rules:** Learns category associations as you manually categorize transactions, applying them automatically to future transactions from the same vendor.
- **Automatic Rule Deduplication:** Updating or learning a rule with the same condition and action field (case-insensitive) updates the latest entry in place and removes older duplicates. Existing duplicates are also cleaned up on startup and after backup restore.

### 5. Duplicate Account Auto-Merge & Manual Merging
- **Confidence Scoring:** Identifies duplicate financial accounts (for example, matching normalized lowercase `bankKey` and last 4 digits). High-confidence matches merge automatically, while ambiguous pairs appear as suggested merges.
- **Full Undo Support:** Every merge records account snapshots, moved transaction IDs, surviving aliases, and `not_same_pairs` snapshots in Room DB (`merge_log`). You can review merge history and reverse any merge with 1 tap without losing opening balance anchors or pre-existing aliases.
- **User Edit Protection:** Accounts with user-customized display names, types, or last-4 digits are protected against automated merges.
- **Manual Account Merge:** Merge any two accounts on demand with custom selections for surviving name, balance, and account type.

### 6. Manual Control & Sticky Edits
- **Batch Transaction Actions:** Bulk delete, recategorize, or move transactions to another account.
- **Sticky Edits (`editedFields`):** Tracks manual overrides for categories, vendors, accounts, or descriptions so automated ingestion passes never overwrite your choices.
- **Undo Delete Stash & Unlinking:** Deleting transactions shows an immediate undo snackbar to restore records, and deleting one leg of a linked reimbursement unlinks the partner row cleanly.
- **Transaction Merging:** Merge duplicate charges (such as SMS and email alerts for the same purchase) into one record.

### 7. Home Dashboard & Net Available Balance Engine
- **7-Section Dashboard:** `LazyColumn` layout with Header (sync status and AI Coach launcher), slim Needs-Attention strip, Net Available Balance Card, Total Spends tile (Month/Week toggle, True Spend gauge, Gross/Split breakdown), Recent Transactions (with "See All >"), My Accounts tile, and 14-week Activity Heatmap (with TalkBack summary).
- **Anchor-Based Balance Engine:** Accounts use immutable anchor timestamps (`openingBalancePaise`, `openingOwedPaise`, `openingAsOf`). Derived balances calculate dynamically from anchors (`anchor + credits - debits` for savings, `anchorOwed + debits - credits` for cards).
- **True Net Available Balance:** Headline shows strictly `savings balances - credit card owed`. Credit card bill transfers (`CC_BILL_TRANSFER`) and internal transfers between own accounts leave net available balance unchanged, and available credit is never folded into the net balance headline.
- **Discrepancy Alerts:** Flags differences between derived balances and bank-reported message balances (including `₹0.00` balances), with a 1-tap "Use bank balance" anchor update or an optional "Auto-use bank-reported balances" setting.

### 8. Bidirectional Splits, Friend-Paid Expenses & Repayments
- **Bidirectional Debt Summary:** Summary card displays both "You owe ₹X" and "Owed to you ₹Y" alongside the net balance per friend.
- **Friend-Paid Expenses:** Record an expense a friend paid on your behalf directly from the Add Transaction sheet. Debits zero accounts, counts your share toward True Spend, and records an `OWED_BY_ME` debt in Room DB without inflating gross spending.
- **FIFO Settlement Engine:** "They paid me" settles incoming friend debts oldest first (clamped atomically at `amountOwedPaise`). "I paid them" debits your selected bank account, settles `OWED_BY_ME` debts FIFO, and records any excess overpayment as a normal expense on that account.
- **Smart Repayment Suggestions:** Outgoing bank payments matching a friend's SMS/UPI alias trigger 1-tap settlement suggestions on the Splits screen.

### 9. Bottom Navigation, Accessibility & Theme Hardening
- **5-Slot Floating Bar:** `FloatingPillBottomBar` keeps a pill-shaped 5-slot layout (Home, Analytics, Center Add (+), Splits, and Settings) with expanding labels, spring press animations, scroll auto-hide, `>= 48dp` touch targets, and TalkBack `Role.Tab` / `Role.Button` semantics.
- **WCAG 2.1 AA & Reduced Motion:** Computed tonal text and light `primary` colors meet `>= 4.5:1` contrast across all 8 seed presets in light and dark modes, `isAmoledMode` switches dark surfaces to true black, `rememberReducedMotion()` respects OS `ANIMATOR_DURATION_SCALE == 0`, and interactive lists and expandable cards carry `semantics` headings, `stateDescription`, and font-scale-safe `.heightIn` layouts.
- **Edge-to-Edge & Cold-Start Matching:** Native `enableEdgeToEdge()` and separate light/night `themes.xml` (`Theme.Ferret`) window backgrounds match the active **System / Dark / Light** mode with no cold-start flash.

### 10. Settings Hub, Sync & Privacy-Hardened Diagnostics
- **Sub-Screen Navigation:** Modular settings hub with pushed screens for Sync & Data, Backup & Restore, Organize (Categories & Vendors, Review Queue, Rules), Accounts, AI Diagnostics, Appearance & Profile, and a guarded Danger Zone.
- **Sync & Data Engine:** Keyset cursor pagination for SMS avoids Android SQLite limit rejection. Manual **Sync Now** and **Sync SMS from date** run directly in-process via `InboxSmsScanner.scanInboxFromDate(...)`, while onboarding and background fallbacks use WorkManager `2.12.0`. The **Sync SMS from date** dialog defaults to Last 30 Days (`1st of Month`, `Last 7 Days`, `Last 30 Days`, `Last 90 Days`), caps future dates, offers a safe **Re-check previously scanned SMS** toggle that enriches rather than duplicates edited or unparsed rows, reports live progress and status, and checks `READ_SMS` permission. Local Gmail notification capture watches incoming Gmail alerts using editable custom bank senders without any network login.
- **Detailed Ingestion Debug Log (`DetailedIngestionLog`):** **OFF by default** and configurable with a **24-hour auto-expiry diagnostic mode**. Raw SMS, notification extra, and PDF snippet payloads are redacted and hashed (`[sha256:...]`) before writing to `filesDir/debug_logs/ingestion_log.jsonl` (capped at 500 entries / 5 MB, excluded from Android backups, with only a small preview ring buffer kept in RAM). Uncaught errors append to a separate lock-free `crash_log.jsonl`. Exported `.jsonl` files and shared reports strip raw payloads and scrub PII (UPI IDs, account tails, phone/ref numbers, email addresses, and currency amounts).
- **Guarded Danger Zone:** Separates "Clear Transactions Only" (reverts accounts to opening anchors while preserving metadata) and "Reset Everything" (factory defaults), both requiring typed "DELETE" confirmation.

### 11. Budgets & Insights
- **Monthly Targets:** Set overall and per-category monthly spending limits with color-coded progress indicators.
- **Burn Rate Warnings:** Flags categories where spending pace outpaces elapsed days in the billing cycle.
- **High-Frequency Leaks:** Highlights recurring micro-transactions across the week.
- **Week-over-Week Spikes:** Alerts when spending in a category jumps significantly compared to the prior week.

### 12. Local Backup & Restore (`ferret-enc-v1`)
- **Encrypted or Plaintext Ferret JSON Backup:** Export transactions, accounts, categories, rules, and friends via Android Storage Access Framework (SAF) (`Ferret_Backup_<timestamp>.json`). Backups support optional **AES-256-GCM + PBKDF2WithHmacSHA256** (210,000 iterations) passphrase encryption (`ferret-enc-v1` envelope with `"app": "Ferret"`) and set `includeRawSms` to `false` by default. Unencrypted Ferret JSON backups (`"app": "Ferret"`, version 4) remain selectable with an explicit warning. Legacy `v2.x` backup formats are not supported.
- **Bounded Memory-Safe Parsing:** Backup imports enforce a 50 MB read cap and use buffered streaming export to avoid memory spikes on large databases.

### 13. On-Device Bank Statement Importer
- **Supported Formats:** Imports bank and card spreadsheets (**CSV, TSV, and XLSX**) via `StatementTableParser` (OpenCSV + pure-Kotlin `XlsxReader` with fail-closed XML external-entity protection) with saved per-bank column mappings, plus **6 PDF parsers** (**Axis Bank Savings/Current**, **GPay**, **PhonePe**, **Paytm**, **Slice**, and **ICICI Bank**, including password-protected PDFs) under **Settings > Sync & Data > Bank Statement Import**. Legacy binary `.xls` files are not supported (save as `.xlsx` or `.csv`).
- **Bounded Streaming & Preview Controls:** Statement and PDF reads are capped at 25 MB and stream PDFs to a temporary file (`MemoryUsageSetting.setupTempFileOnly()`). Interactive import dialogs provide target account selection, start date chips, balance update toggle, column mapping, and a **Review transactions** view with All/New/Duplicates filters.
- **Duplicate Matching & Enrichment:** `StatementDuplicateMatcher` uses O(1) hash maps and chunked DB preloads to match against existing SMS, email, manual, and statement rows (direction- and amount-checked ref match first, then same calendar day + account + amount + direction, then row fingerprint, plus optional ±1 day fuzzy duplicate warnings). Duplicate rows start unchecked; keeping one checked enriches the existing transaction instead of inserting a copy.
- **Offline Privacy & Diagnostics:** All statement parsing runs on-device using `pdfbox-android` for PDFs. PDF passwords stay strictly in memory for the current unlock attempt and are never written to DataStore, Room, or logs.

---

## Setup Guide

### Step 1: Install the APK
1. Download `Ferret-3.0.0.apk` from [GitHub Releases](https://github.com/bluntking/Ferret/releases).
2. Open the downloaded APK on your Android device to install. Because Ferret `v3.0.0` uses `com.ferret.tracker`, it installs cleanly as a new app alongside any earlier `v2.x` release; future `v3.x` updates install in-place.

### Step 2: Permissions
During onboarding, Ferret requests:
- **`READ_SMS` & `RECEIVE_SMS`:** Imports past financial messages and captures new transaction SMS alerts locally.
- **`POST_NOTIFICATIONS`:** (Android 13+, requested separately from SMS permissions) Delivers optional budget limit warnings and transaction confirmations via `ferret_transactions` and `ferret_budget_alerts`.
- **`BIND_NOTIFICATION_LISTENER_SERVICE` (Optional):** Used by `GmailNotificationListenerService` for local, on-device capture of incoming Gmail bank alert notifications (no IMAP, no OAuth, no App Password required). On Android 13–15, if the toggle is blocked after sideloading, open **App Info > ⋮ > Allow restricted settings** before granting Notification Access.
- **`INTERNET`:** Used only for optional HuggingFace on-device AI model downloads (HTTPS + pinned SHA-256 checksums).
- **`WAKE_LOCK`:** Ensures the background SMS receiver (`Ferret:SmsReceiverWakeLock`) finishes database ingestion without being interrupted by device sleep.

### Step 3: Enable Local Gmail Notification Capture (Optional)
1. During onboarding or in **Settings > Sync & Data**, tap **Grant Access** under **Gmail Notification Listener**.
2. Enable Notification Access for **Ferret**.
3. If Android 13–15 restricts Notification Access for sideloaded APKs, open **App Info > ⋮ > Allow restricted settings** first, then return and enable access.
4. No Google sign-in, OAuth token, IMAP setup, or App Password is needed; `GmailNotificationListenerService` reads incoming alert notifications locally on your device.

### Step 4: Configure On-Device AI (Optional)
1. In the AI Coach or Onboarding screen, download the recommended on-device model (Qwen 2.5 0.5B, ~547 MB; Wi-Fi recommended).
2. Download a verified model directly within the app, or import an existing `.litertlm` / `.task` file using Android Storage Access Framework (file extension and SHA-256 are checked against `AiModelCatalog`).
3. You can skip this step at any time; core parsing, rules, budgets, and splitting features work without an AI model.

### Step 5: Run Your First Scan
1. In settings or onboarding, choose your scan window (1, 3, 6 months, or All).
2. Tap **Scan SMS Inbox** (or **Scan Active** in **Settings > Sync & Data** for visible Gmail notifications) to discover accounts, vendors, categories, and historical transactions.

---

## Privacy & Data Policy

- **On-Device Storage:** Financial records, transactions, account numbers, balances, split items, and custom rules are stored exclusively on your device in a **SQLCipher-encrypted** SQLite Room v8 database (`ferret_tracker.db` via `net.zetetic:sqlcipher-android`) with a hardware-backed Android Keystore key (`FerretMasterKey`). Sensitive DataStore preferences (`ferret_prefs`) are encrypted at rest via `KeystoreHelper`. Android cloud backup and device transfer rules exclude `ferret_db_key_prefs`, `ferret_diagnostics_prefs`, and `ferret_ai_prefs`.
- **Diagnostics & Lockscreen Privacy:** Transaction, custom, and budget notifications use `NotificationCompat.VISIBILITY_PRIVATE` with redacted public lockscreen summaries. The Gmail listener activity log records only redacted metadata (timestamp, outcome tag, and short bank/reason label), capped at 15 entries. `DetailedIngestionLog` is **OFF by default**, auto-expires after 24 hours when enabled, hashes and redacts raw SMS, notification, and PDF snippets on disk (`filesDir/debug_logs/ingestion_log.jsonl`, capped at 500 entries / 5 MB, excluded from backups), logs uncaught errors to a separate lock-free `crash_log.jsonl`, and scrubs PII from every exported or shared report.
- **Optional Encrypted Backups:** Local JSON backups support optional **AES-256-GCM + PBKDF2WithHmacSHA256** (210,000 iterations) passphrase encryption (`ferret-enc-v1`) and exclude `rawSms` by default (`includeRawSms = false`). Plaintext Ferret JSON backups remain selectable with an explicit warning.
- **Verified AI Model Downloads:** All downloadable on-device models (such as Qwen 2.5 0.5B) enforce HTTPS, HuggingFace host allowlisting (`huggingface.co` / `hf.co`) across redirects, `Content-Range` verification on resumed downloads, and mandatory SHA-256 checksum pinning.
- **No Analytics or Remote Tracking:** There are no telemetry SDKs, analytics trackers, advertising IDs, or external reporting servers in the application.
- **Network Boundaries:** Network access (`INTERNET`) is restricted to one explicit user-initiated operation: downloading optional quantized AI model weights from HuggingFace when you choose to install an on-device model. Financial data is never transmitted to any third-party cloud service or external API.

---

## Supported Banks

Ferret covers 178+ bank and card alert parsers through the integrated `:parser-core` engine (including Axis Bank, HDFC Bank, ICICI Bank, State Bank of India, Punjab National Bank, Bank of Baroda, Kotak Mahindra, Federal Bank, Canara Bank, Union Bank, Jupiter, Slice, Cred, and international formats).

If an incoming SMS or email alert is not recognized by existing patterns, it is saved to the **Review Queue** or **Unparsed Messages** list so you can inspect it, parse it via Local AI, or define a rule with 1 tap.

---

## Tech Stack, Architecture & Local Build

- **Language & SDK:** Kotlin 2.3.21 | Android Gradle Plugin 9.2.1 | KSP 2.3.9 | Target/Compile SDK 35 | Min SDK 26 (Android 8.0+)
- **Application ID & Namespace:** `com.ferret.tracker` (`versionCode = 300`, `versionName = "3.0.0"`)
- **UI Framework:** Jetpack Compose (BOM `2024.06.00`), Material 3 (`FerretTheme`), Material Icons Extended
- **Architecture & Lifecycle:** Manual `AppContainer` DI on `FerretApplication`, `TransactionRunner` atomic transaction seam, interface-decoupled `MergeAdvisor`/`EntityFallbackAdvisor`, cycle-free package layering (`core/money`, `data/security`, `data/backup`, `domain/budget`, `data/model`), AndroidX Lifecycle 2.8.4
- **Database & Storage:** AndroidX Room 2.8.4 (schema v8, `ferret_tracker.db`) with SQLCipher 4.6.1, KSP schema exports, DataStore Preferences 1.1.1 (`ferret_prefs`) with Android Keystore AES-GCM encryption (`FerretMasterKey`), and `ferret-enc-v1` PBKDF2 + AES-256-GCM backup envelopes
- **Concurrency & Background Tasks:** Kotlinx Coroutines 1.11.0, AndroidX WorkManager 2.12.0 (`SmsScanWorker`), `SmsReceiver`, `InboxSmsScanner`, and local `GmailNotificationListenerService`
- **Local AI Engine:** Google LiteRT-LM Android 0.16.1 (`litertlm-android`) in isolated `:ai` process
- **PDF & Spreadsheet Parsing:** `com.tom-roush:pdfbox-android:2.0.27.0` (Apache 2.0), `com.opencsv:opencsv:5.12.0`, and pure-Kotlin `XlsxReader`
- **Local Verification & Signing:**
  ```powershell
  # Run all :app and :parser-core unit tests
  .\gradlew.bat test --console=plain

  # Run Android Lint
  .\gradlew.bat :app:lintDebug --console=plain

  # Build Debug and unsigned R8 Release APKs
  .\gradlew.bat :app:assembleDebug :app:assembleRelease -PallowUnsignedRelease=true --console=plain
  ```
  Signed release builds (`./gradlew assembleRelease`) require `KEYSTORE_PATH`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD` environment variables (configured in GitHub Actions via `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD` secrets) and are verified in CI with `apksigner verify`.

---

## Credits

- **PennyWise AI:** Thanks to [PennyWise AI](https://github.com/pennywise-ai) (licensed under AGPL-3.0) for the multi-bank parsing architecture in `:parser-core`, statement parsers, and declarative transaction rules design.
