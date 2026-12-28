# Stream 6 audit: parsers, statements, rules, and AI

Repository: `d:\Projects\Expense tracker` (CampusFold Tracker v2.4.0, commit `d92578a`)
Mode: strictly static (no Gradle builds, no tests, no lint, no emulator).
Scope: all 184 files in `parser-core/src/main/kotlin/` (6 core files plus 178 files in `bank/`), all 16 files in `app/.../statement/`, all 9 files in `app/.../ai/`, and 19 files across `parser/` (7), `rules/` (2), `service/` (2), and `util/` (8). Total files accounted for: 228.

## Score

**Parsing and financial accuracy: 5.5 / 10**

Reasons anchored in inspected code:

- Strengths: exact `BigDecimal` paise conversion in `StatementTableParser.kt` and `ParsedTransactionAdapter.kt`, zip-bomb and DTD/XXE guards in `XlsxReader.kt`, conflict detection in `AxisBankEmailParser.kt`, balanced JSON extraction and prompt delimiter escaping in `AiFallbackService.kt`, and process isolation for native LiteRT-LM in `AiService.kt`.
- Main deductions: missing global declined/failed transaction filtering (`BankParser.kt:150`, `MessageExtractor.kt:276`), a broken character class in `PhonePePdfParser.kt:26`, credit-card refund inversions in `AxisBankParser.kt:303`, `KotakBankParser.kt:235`, and `SBIBankParser.kt:88`, unanchored investment keyword substrings in `BankParser.kt:335-389` and `IndusIndBankParser.kt:51`, `TRANSFER`-to-`EXPENSE`/`INCOME` coercion in `MessageExtractor.kt:514`, and shared `Conversation` history plus missing amount sanity guards in `AiService.kt:174-212` and `AiFallbackService.kt:423-451`.

## Findings summary

| Severity | Blocking | Hardening | Total |
| --- | --- | --- | --- |
| Critical | 0 | 0 | 0 |
| Major | 4 | 6 | 10 |
| Minor | 0 | 8 | 8 |
| **Total** | **4** | **14** | **18** |

Top 3 findings: `PARSE-1`, `PARSE-2`, `PARSE-3`.

## Deterministic static scan across 178 bank parser files

Scanned all 178 `.kt` files under `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/` (176 parser/helper files plus `BankParser.kt` and `BankParserFactory.kt`):

| Check | Count | Notes |
| --- | --- | --- |
| Duplicate `getBankName()` values | 0 | None found. |
| Duplicate parser instantiations in `BankParserFactory.kt` | 0 | Two names (`NMBBankParser`, `TigoPesaParser`) appear twice only because they are mentioned in comments on lines 92 and 108. |
| Concrete parsers unregistered in `BankParserFactory.kt` | 0 | Four script hits were `FABParser.kt` (regex false match `is`), `FinancialMessageFields.kt`, `FinancialMessageSafety.kt`, and `SaudiTransactionMessageGuards.kt` (helper/object files). |
| `isTransactionMessage` override without calling `super` or `isNonTransactionMessage` | 49 | Notable Indian/wallet hits: `CredParser.kt`, `LazyPayParser.kt`, `IDFCFirstBankParser.kt`, `DOPBankParser.kt`, `HDFCMutualFundParser.kt`. |
| `extractTransactionType` returning default `TransactionType.EXPENSE` | 19 | Includes `AlinmaBankParser.kt`, `ArabBankParser.kt`, `BluBankParser.kt`, `DiamondTrustBankParser.kt`, `JioPayParser.kt`, `MPESAParser.kt`, and 13 Nepal/regional parsers. |
| Force-unwrap (`!!`) outside comments | 6 lines / 3 files | `HDFCBankParser.kt:644,715`, `SBIBankParser.kt:683` (local `var amount` checked non-null before use), `JordanIslamicBankParser.kt:60,62,64` (named regex groups). |
| Unguarded `.toInt()` | 5 lines / 1 file | `IndusIndBankParser.kt:130-134` (wrapped in `runCatching`). |
| Unguarded `.first()` | 3 lines / 3 files | `AlecuBankParser.kt:67`, `IslamicInternationalArabBankParser.kt:40`, `LaxmiBankParser.kt:78` (`split`/`lineSequence` non-empty in normal cases, but unguarded if input is empty). |
| Catastrophic nested regex quantifiers | 0 | None matched the nested-quantifier heuristic. |
| `BigDecimal(...)` without `toBigDecimalOrNull()` | 301 occurrences | Almost all wrapped in `try { BigDecimal(...) } catch (NumberFormatException) { null }`. |
| Swallowed `catch` returning `null` or empty | 298 occurrences | Matches the `NumberFormatException -> null` idiom above; not counted as bugs individually. |
| Non-INR parser referencing rupee symbol | 1 | `CharlesSchwabParser.kt` intentionally maps currency symbols including `₹` to ISO codes. |
| Hardcoded `currency = "INR"` field | 1 | `FederalBankParser.kt:104` (Indian bank, balance inquiry path). |

## Detailed findings

### PARSE-1: Missing global declined and failed transaction filter

- **ID:** PARSE-1
- **Severity:** Major (Blocking)
- **Confidence:** Confirmed
- **Primary Dimension:** Financial accuracy / message filtering
- **Evidence:** `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BankParser.kt:150-260` (`isNonTransactionMessage`) checks OTP, promos, payment requests, ASBA, e-vouchers, SmartEMI invites, and bill-due reminders, but never checks `declined`, `failed`, `unsuccessful`, `insufficient`, `rejected`, or `cancelled`. Only a subset of bank parsers (such as `SBIBankParser.kt`, `BankOfBarodaParser.kt`, `FederalBankParser.kt`, `YesBankParser.kt`, `OneCardParser.kt`, `HDFCMutualFundParser.kt`, `DOPBankParser.kt`) call `FinancialMessageSafety.hasExplicitFailure`. Major parsers including `HDFCBankParser.kt`, `ICICIBankParser.kt`, `AxisBankParser.kt`, `KotakBankParser.kt`, `IDFCFirstBankParser.kt`, `PNBBankParser.kt`, and `IndusIndBankParser.kt` do not. `app/src/main/java/com/campusfold/tracker/parser/MessageExtractor.kt:276-346` (`classifyIgnored`) also omits declined/failed transaction checks.
- **Impact:** Declined card attempts or failed UPI/auto-debit SMS that contain verbs like `debited`, `spent`, or `paid` can be imported as real completed expenses, inflating spend totals and corrupting running balances.
- **Minimal first fix:** Call `FinancialMessageSafety.hasExplicitFailure(message)` inside `BankParser.isNonTransactionMessage` (allowing a narrow exception only if a parser handles reversal credits explicitly) and add an explicit failure/decline check in `MessageExtractor.classifyIgnored`.
- **Track:** Solo fix-first
- **Verification note:** Static (requires unit tests with declined/failed SMS fixtures from HDFC, ICICI, Axis, Kotak, and SBI).

### PARSE-2: Broken amount regex character class in PhonePePdfParser

- **ID:** PARSE-2
- **Severity:** Major (Blocking)
- **Confidence:** Confirmed
- **Primary Dimension:** Statement parsing accuracy
- **Evidence:** `app/src/main/java/com/campusfold/tracker/statement/PhonePePdfParser.kt:26` defines `AMOUNT_PATTERN = Regex("""[₹Rs.]+\s*([\d,]+(?:\.\d{1,2})?)""")`, used at line 96 (`AMOUNT_PATTERN.find(block)`).
- **Impact:** `[₹Rs.]+` is a character class that matches any sequence of `₹`, `R`, `s`, or `.`. Any number preceded by a dot, `s`, `r`, or `R` appearing earlier in a transaction block than the actual amount (for example a year or reference fragment after `s`/`R`/`.`) is captured as the transaction amount, silently recording the wrong figure.
- **Minimal first fix:** Replace `[₹Rs.]+` with `(?:₹|Rs\.?|INR)` and prefer anchored line matches or the last amount token tied to `DEBIT`/`CREDIT`.
- **Track:** Solo fix-first
- **Verification note:** Static (requires runtime test against sample PhonePe PDF blocks containing digits after `.`, `s`, or `R`).

### PARSE-3: Credit-card refunds and reversals inverted to card spend

- **ID:** PARSE-3
- **Severity:** Major (Blocking)
- **Confidence:** Confirmed
- **Primary Dimension:** Financial accuracy / debit-credit direction
- **Evidence:**
  - `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/AxisBankParser.kt:303` returns `TransactionType.CREDIT` (card spend in parser-core) whenever `lowerMessage.contains("avl limit") || lowerMessage.contains("avl lmt")`, after only checking a narrow list of `"credited"` phrases. A refund/reversal mentioning `"Avl Limit"` is inverted to spend.
  - `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/KotakBankParser.kt:235` returns `TransactionType.CREDIT` unconditionally whenever `"avl limit"` or `"avl lmt"` appears, even before checking `"refund"`. Kotak explicitly added `"refund"` support in `isTransactionMessage`, so refund SMS containing `"Avl limit"` are classified as spend.
  - `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/SBIBankParser.kt:88` inside `parse()` overrides every credit-card message to `TransactionType.CREDIT` unless it contains both `"payment of"` and `"credited to your SBI Credit Card"`. Any SBI credit-card refund or reversal SMS falls into `else -> TransactionType.CREDIT`.
- **Impact:** Refunds and reversals on Axis, Kotak, and SBI credit cards are double-counted as expenses instead of reducing spend.
- **Minimal first fix:** Check explicit refund/reversal/credit-to-card signals (`refund`, `refunded`, `reversed`, `reversal`, `credited to`) before the `avl limit` / `else -> TransactionType.CREDIT` branches in all three parsers.
- **Track:** Solo fix-first
- **Verification note:** Static (requires unit tests with Axis, Kotak, and SBI credit-card refund SMS fixtures).

### PARSE-4: Unanchored investment keyword substrings misclassify everyday transactions

- **ID:** PARSE-4
- **Severity:** Major (Blocking)
- **Confidence:** Confirmed
- **Primary Dimension:** Financial accuracy / transaction classification
- **Evidence:**
  - `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BankParser.kt:335-389` (`isInvestmentTransaction`) runs before debit/credit detection in `extractTransactionType` (line 283) and uses plain `.contains()` for short tokens including `"ach"` (matches `"each"`, `"reach"`, `"cache"`, `"machine"`, `"approach"`), `"sip"` (matches `"gossip"`, `"sips"`), and `"nse"` (matches `"expense"`, `"response"`, `"license"`, `"nonsense"`).
  - `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/IndusIndBankParser.kt:51` maps `lower.contains("deposit") -> TransactionType.INVESTMENT`, `lower.contains("fd") -> TransactionType.INVESTMENT`, and `lower.contains("ach") -> TransactionType.INVESTMENT`.
- **Impact:** Regular expenses containing words like `"expense"`, `"response"`, or `"each"` can be classified as `INVESTMENT` instead of `EXPENSE`, and IndusInd cash/salary `"deposited"` SMS are classified as `INVESTMENT` instead of `INCOME`.
- **Minimal first fix:** Replace short-token `.contains()` checks with word-boundary regexes (`\b(?:nse|bse|sip|ach|ecs|ipo|fd)\b`), and in `IndusIndBankParser.kt` match explicit fixed-deposit phrases (`"fixed deposit"`, `"fd opened"`, `"fd no"`) instead of bare `"deposit"`.
- **Track:** Solo fix-first
- **Verification note:** Static (requires unit tests with SMS containing `"expense"`, `"deposited"`, `"each"`, and `"ACH"`).

### PARSE-5: PennyWise TRANSFER coerced to EXPENSE or INCOME in MessageExtractor

- **ID:** PARSE-5
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Financial accuracy / transfer classification
- **Evidence:** `app/src/main/java/com/campusfold/tracker/parser/MessageExtractor.kt:514` maps `com.pennywiseai.parser.core.TransactionType.TRANSFER` to `Direction.DEBIT to TransactionType.EXPENSE` (if the body contains `debited`, `sent`, or `paid`) or `Direction.CREDIT to TransactionType.INCOME` otherwise.
- **Impact:** Credit-card bill payments from `CredParser.kt` and dual-account IMPS/NEFT transfers from `ICICIBankParser.kt` are intentionally emitted as `TRANSFER` by `parser-core`, but `MessageExtractor` turns them into `EXPENSE` or `INCOME`. This inflates monthly spend and income totals unless caught later by the 10-minute own-transfer heuristic.
- **Minimal first fix:** Map `CoreTransactionType.TRANSFER` to `TransactionType.CC_BILL_TRANSFER` when credit-card bill payment phrasing is present, and `TransactionType.OWN_TRANSFER` otherwise.
- **Track:** Consumer release
- **Verification note:** Static (requires integration test feeding `CredParser` and `ICICIBankParser` dual-account SMS through `MessageExtractor.extract`).

### PARSE-6: Generic regex fallbacks invert debit to credit when both verbs appear

- **ID:** PARSE-6
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Financial accuracy / debit-credit direction
- **Evidence:** `app/src/main/java/com/campusfold/tracker/parser/MessageExtractor.kt:636` computes `hasDebit` and `hasCredit` and then sets `val direction = if (hasCredit) Direction.CREDIT else Direction.DEBIT`. The same precedence bug exists in `app/src/main/java/com/campusfold/tracker/util/CampusSmsParser.kt:307` (`isCredit = !ipo && Regex("credited|received|cashback|refund|reversal")`).
- **Impact:** Any debit message that also mentions a credit verb (for example `"Rs. 500 paid to merchant; payment received by payee"` or `"Rs. 1,200 spent; cashback received"`) is inverted from expense to income.
- **Minimal first fix:** Treat conflicting debit and credit signals as ambiguous (route to `Unparsed`/review or use explicit directional phrases like `"credited to your a/c"` vs `"debited from your a/c"`), rather than unconditionally favoring `hasCredit`.
- **Track:** Consumer release
- **Verification note:** Static (requires unit tests with dual-verb SMS fixtures).

### PARSE-7: StatementTableParser scans full row for direction and defaults unsigned amounts to INCOME

- **ID:** PARSE-7
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Statement parsing accuracy
- **Evidence:** `app/src/main/java/com/campusfold/tracker/statement/StatementTableParser.kt:443-446`. When `typeColumn` is set but empty/unrecognized and the amount cell has no sign (`cell.negative == null`), `amountAndType` calls `row.firstNotNullOfOrNull { c -> directionWord(c).takeIf { c.trim().length > 1 } }` across every column in the row. If nothing matches, `val debit = typed ?: (cell.negative == true)` evaluates to `false`, which maps to `TransactionType.INCOME`.
- **Impact:** Any unrelated cell equal to `"DR"`, `"CR"`, `"Debit"`, `"Credit"`, `"Deposit"`, or `"Withdrawal"` can flip the row direction. If no cell matches, every unsigned debit in a single-amount CSV/XLSX with a blank or unrecognized type column is silently imported as `INCOME`.
- **Minimal first fix:** Remove the whole-row fallback scan and require an explicit sign or recognized `typeColumn` value; otherwise return `null` (skip/warn row) or default to requiring user mapping confirmation.
- **Track:** Consumer release
- **Verification note:** Static (requires unit tests with single-amount CSV rows missing signs/direction tokens).

### PARSE-8: LazyPayParser bypasses OTP and non-transaction guards

- **ID:** PARSE-8
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Financial accuracy / message filtering
- **Evidence:** `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/LazyPayParser.kt:98` overrides `isTransactionMessage` without calling `super.isTransactionMessage` or `isNonTransactionMessage`, and does not check OTP/verification-code keywords. It returns `true` for any message containing `"payment of"`. `extractTransactionType` (line 95) unconditionally returns `TransactionType.CREDIT`.
- **Impact:** A LazyPay OTP or payment-reminder SMS such as `"123456 is your OTP for payment of Rs. 500 on LazyPay"` is accepted and recorded as a credit transaction.
- **Minimal first fix:** Call `if (isNonTransactionMessage(message) || FinancialMessageSafety.hasExplicitFailure(message)) return false` at the top of `LazyPayParser.isTransactionMessage`.
- **Track:** Consumer release
- **Verification note:** Static (requires unit test with LazyPay OTP SMS fixture).

### PARSE-9: AiService reuses one Conversation across all prompts, ignores maxTokens, and uses temperature 0.7

- **ID:** PARSE-9
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** AI output correctness and reliability
- **Evidence:** `app/src/main/java/com/campusfold/tracker/ai/AiService.kt:174` configures `temperature = 0.7` on a single `conversation` created once in `handleLoadModel` (line 177). `handleComplete` (lines 203-212) logs `maxTokens` but never passes it to `conv.sendMessageAsync(prompt)`, and never resets or creates a per-request conversation.
- **Impact:** Every unrelated SMS, vendor categorization, and AI Coach prompt accumulates inside one shared context window. Previous transaction text leaks into later prompts (causing cross-message hallucination of amounts, merchants, or account numbers) and eventually fills the context window. High temperature (`0.7`) increases variance for strict JSON extraction.
- **Minimal first fix:** Create a fresh `Conversation` (or reset context) for stateless extraction tasks in `AiFallbackService`, keep a separate conversation for AI Coach chat, lower extraction temperature to `0.0-0.1`, and pass/enforce `maxTokens` if supported by LiteRT-LM or truncate output cleanly.
- **Track:** Consumer release
- **Verification note:** Requires runtime test on device with a loaded LiteRT-LM model.

### PARSE-10: AI extraction lacks amount sanity checks, silently coerces invalid enums, and accepts ungrounded categories

- **ID:** PARSE-10
- **Severity:** Major (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** AI output correctness / hallucination guards
- **Evidence:**
  - `app/src/main/java/com/campusfold/tracker/ai/AiFallbackService.kt:423-451` (`validateAndParseTransactionJson`) only rejects `amount <= 0.0 || amount.isNaN() || amount.isInfinite()`. It performs no upper-bound check and does not verify that the returned amount actually appears in `rawText`.
  - Line 432 coerces any unrecognized `type` string to `TransactionType.EXPENSE`, contradicting the doc comment at line 117 (`"Discards invalid output (e.g. amount <= 0 or invalid enum)"`).
  - Line 479 similarly defaults unrecognized `accountType` strings to `AccountType.SAVINGS`.
  - `categorizeVendor` (lines 182-206) and `LocalAiManager.predictCategoryForMerchant` (line 517) do not verify that the LLM-returned category exists in `existingCategories`.
- **Impact:** Hallucinated amounts or invalid enum strings from small on-device models (1B-1.5B) are accepted and cached as valid transactions or categories.
- **Minimal first fix:** Reject `type` and `accountType` when `enumValues` lookup fails instead of defaulting, verify `amount` matches a numeric token extracted from `rawText` (or falls below a sane ceiling), and match returned categories case-insensitively against `existingCategories` (returning `null` / `"Other"` otherwise).
- **Track:** Consumer release
- **Verification note:** Static (requires unit tests with malformed/hallucinated LLM JSON outputs).

### PARSE-11: HDFCBankParser checks "payment alert" before non-transaction guards

- **ID:** PARSE-11
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Message filtering
- **Evidence:** `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/HDFCBankParser.kt:509` returns `true` when `lowerMessage.contains("payment alert")` and `!lowerMessage.contains("will be")`, before calling `isNonTransactionMessage(message)` at line 541.
- **Impact:** Any OTP, promo, declined payment, or reminder containing `"payment alert"` bypasses the shared non-transaction skip-list.
- **Minimal first fix:** Move the `isNonTransactionMessage(message)` check above the `"payment alert"` branch.
- **Track:** Consumer release
- **Verification note:** Static.

### PARSE-12: Unicode normalization strips rupee symbol in SBIBankParser and DOPBankParser

- **ID:** PARSE-12
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Parsing completeness
- **Evidence:** `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/SBIBankParser.kt:112` and `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/DOPBankParser.kt:29` replace `Regex("[^\p{ASCII}]")`, stripping `₹` (unlike `PNBBankParser.kt`, which explicitly keeps `₹` via `[^\p{ASCII}₹]`).
- **Impact:** Any SBI Card or Department of Post message formatted with `₹` instead of `Rs.`/`INR` loses its currency token and fails amount extraction (`null` drop).
- **Minimal first fix:** Change the regex to `[^\p{ASCII}₹]` as done in `PNBBankParser.kt`.
- **Track:** Consumer release
- **Verification note:** Static.

### PARSE-13: Three PDF parsers fall back to current time when timestamp parsing fails

- **ID:** PARSE-13
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Statement parsing accuracy
- **Evidence:** `app/src/main/java/com/campusfold/tracker/statement/GPayPdfParser.kt:156`, `PhonePePdfParser.kt:79`, and `PaytmPdfParser.kt:149` all use `timestamp ?: System.currentTimeMillis()` when date/time extraction returns `null`.
- **Impact:** Historical statement rows whose date line failed to parse are silently stamped as today, breaking monthly spend reports, balance anchors, and duplicate matching.
- **Minimal first fix:** Skip rows with unparseable timestamps and surface a warning count in `ParsedStatement.warnings`, or keep a sentinel/warning flag in the preview UI.
- **Track:** Consumer release
- **Verification note:** Static.

### PARSE-14: CampusSmsParser.detectBankName uses overly broad sender substrings

- **ID:** PARSE-14
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Parser dispatch accuracy
- **Evidence:** `app/src/main/java/com/campusfold/tracker/util/CampusSmsParser.kt:461,465,468` matches `lowerSender.contains("fed")` -> Federal Bank, `lowerSender.contains("can")` -> Canara Bank, and `lowerSender.contains("yes")` -> Yes Bank (plus `"bob"` -> Bank of Baroda).
- **Impact:** Unrelated senders such as `FEDEX`, `SCAN`, `CANTEEN`, `BYTES`, or `AMERICAN` are misclassified as bank senders, which also affects `MessageExtractor.tryPennyWiseParser`'s bank-name fallback lookup and `GmailNotificationExtractor.classify`.
- **Minimal first fix:** Match exact DLT sender tokens (`fedbnk`, `canbnk`, `yesbnk`, `bobsms`) or word-bounded brand names instead of 3-letter substrings.
- **Track:** Consumer release
- **Verification note:** Static.

### PARSE-15: CSV encoding and amount edge cases in StatementTableParser

- **ID:** PARSE-15
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Statement import robustness
- **Evidence:**
  - `app/src/main/java/com/campusfold/tracker/statement/StatementTableParser.kt:106` decodes CSV strictly with `Charsets.UTF_8` (removing only UTF-8 BOM). Windows-1252 or UTF-16 bank CSV exports corrupt non-ASCII characters (including `₹` and accented merchant names).
  - Line 292 (`LEADING_MINUS.containsMatchIn(s) || s.endsWith("-")`) unconditionally sets `negative = true`, overriding an earlier `Cr` suffix (`"-500.00 Cr"`).
  - Line 294 (`dropWhile { !it.isDigit() }.dropLastWhile { !it.isDigit() }.filter { ... }`) merges footnote digits inside strings like `"Rs. 500.00 (2)"` into `"500.002"`.
- **Impact:** Non-UTF-8 CSV exports show replacement characters or fail header detection; rare malformed amount cells can change magnitude or sign.
- **Minimal first fix:** Check UTF-16 BOM and fall back to ISO-8859-1/Windows-1252 on invalid UTF-8 sequences; take the first numeric match in `parseAmount`; only apply leading minus when no explicit `Cr` suffix was parsed.
- **Track:** Consumer release
- **Verification note:** Static (requires test CSV files with Windows-1252 encoding and footnote suffixes).

### PARSE-16: StatementDuplicateMatcher misses T+1 settlements and matches refs across accounts

- **ID:** PARSE-16
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Deduplication accuracy
- **Evidence:**
  - `app/src/main/java/com/campusfold/tracker/statement/StatementDuplicateMatcher.kt:53` matches `cand.normRef == rowRef || cand.normUpi == rowRef` without checking `accountId`, `amountPaise`, or direction.
  - Line 64 requires exact same local calendar day (`cand.dateKey == rowDateKey`).
- **Impact:** Priority 1 can suppress the second leg of a two-sided transfer or a partial refund that shares a parent UTR/reference. Priority 2 misses duplicates when an SMS arrives late on day T and the bank statement posts on day T+1 (common for card/UPI settlements).
- **Minimal first fix:** For Priority 1, only treat cross-account ref matches as duplicates if direction and amount also match (or keep distinct collision warnings for DB unique-index protection). For Priority 2, offer a ±1 day fuzzy warning when no exact-day match exists.
- **Track:** Accept & document
- **Verification note:** Static (needs product decision on false-positive vs false-negative preference for T+1 rows).

### PARSE-17: Merchant truncation and email account/date edge cases

- **ID:** PARSE-17
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Parsing completeness / metadata accuracy
- **Evidence:**
  - `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/AxisBankParser.kt:153` strips trailing ` Pay` (`"Amazon Pay"` -> `"Amazon"`, `"Google Pay"` -> `"Google"`), ` Limi`, and ` SUPE` unconditionally.
  - `app/src/main/java/com/campusfold/tracker/util/AxisBankEmailParser.kt:218` matches accounts by `accountTail.endsWith(it.last4)` without checking bank name, so two banks sharing the same last 4 digits can collide.
  - `app/src/main/java/com/campusfold/tracker/util/AxisBankEmailParser.kt:333` creates `SimpleDateFormat` instances without `TimeZone.getTimeZone("Asia/Kolkata")` or `isLenient = false`.
- **Impact:** Minor merchant name distortion for Axis card spends, potential wrong-account attribution if a user owns two accounts with identical `last4`, and timezone drift on non-IST devices.
- **Minimal first fix:** Remove the `" Pay"` strip (keep clean merchant display), prefer bank-key + `last4` matching before `last4`-only fallback, and set `IST` timezone and `isLenient = false` on `SimpleDateFormat`.
- **Track:** Consumer release
- **Verification note:** Static.

### PARSE-18: Additional minor defects in AI gating, RuleEngine, heuristics, and defaults

- **ID:** PARSE-18
- **Severity:** Minor (Hardening)
- **Confidence:** Confirmed
- **Primary Dimension:** Rule engine, heuristics, and parser defaults
- **Evidence:**
  - `app/src/main/java/com/campusfold/tracker/ai/AiFallbackService.kt:273-132`: `resolveSpecialCase` checks `TASK_PARSE_UNSTRUCTURED` instead of `TASK_SPECIAL_CASE`.
  - `app/src/main/java/com/campusfold/tracker/rules/RuleEngine.kt:201` folds `OR` and `AND` left-to-right with equal precedence (`A OR B AND C` evaluates as `(A OR B) AND C`). Line 291 (`compareNumeric`) falls back to lexicographical string comparison when either operand fails `BigDecimal` parsing (`"100" < "20"`).
  - `app/src/main/java/com/campusfold/tracker/ai/LocalAiManager.kt:569` uses unanchored substrings in `classifyMerchantHeuristically` (`"pen"` matches `"OpenAI"`/`"Dispensary"`, `"auto"` matches `"Autodesk"`, `"bar"` matches `"Barber"`, `"pub"` matches `"Republic"`, `"vi "` matches `"Ravi "`).
  - `app/src/main/java/com/campusfold/tracker/statement/SlicePdfParser.kt:35` silently drops any transaction above `MAX_AMOUNT = BigDecimal(10_000_000)` (₹1 crore).
  - `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BankParser.kt:167` (`lowerMessage.contains("win ")`, `"offer"`, `"discount"`) can drop real transactions from merchants whose names contain those substrings (for example `"Edwin "`, `"Darwin "`, `"Best Offer Mart"`).
  - 19 bank parsers in `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/` default unknown transaction types to `TransactionType.EXPENSE` instead of returning `null`.
- **Impact:** Edge-case misclassifications, silently dropped rare transactions, and surprising rule behavior when combining `AND`/`OR` conditions.
- **Minimal first fix:** Check `TASK_SPECIAL_CASE` in `resolveSpecialCase`, document or group `AND` before `OR` in `RuleEngine`, tighten `classifyMerchantHeuristically` short tokens with word boundaries, raise or log `SlicePdfParser.MAX_AMOUNT`, and switch `BankParser.isNonTransactionMessage` promo checks to phrase/word-boundary matches.
- **Track:** Accept & document
- **Verification note:** Static.

## Clean and verified-sound areas

- `XlsxReader.kt`: solid pure-JDK `ZipInputStream` + `SAXParser` implementation with 32 MB shared uncompressed zip-bomb budget, 20k row cap, `date1904` rejection, DTD/XXE/UTF-16 guards, and no Apache POI bloat.
- `StatementTableParser.kt` & `ParsedTransactionAdapter.kt`: exact `BigDecimal` paise math (`movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()`), Indian/international comma grouping support, RFC 4180 CSV parsing via OpenCSV, and SHA-256 row fingerprinting with occurrence indexing for identical same-day rows.
- `StatementDuplicateMatcher.kt`: 1-to-1 `consumedIndices` prevents one existing transaction from hiding two legitimate identical coffee purchases on the same day.
- `StatementImporter.kt`: wraps imports in `db.withTransaction`, respects `editedFields`, checks unique ref/upiRef indices before enrichment, and flushes debug logs outside the write transaction.
- `AxisBankEmailParser.kt`: well-structured primary-signal conflict detection between labelled fields, subject, and footer-stripped body, plus MIME/Quoted-Printable decoding and garbage-merchant filtering.
- `AxisBankPdfParser.kt`: handles optional serial numbers, Value Date, trailing branch names, lakh/crore grouping, and running-balance delta inference in both chronological and reverse-chronological order.
- `SliceParser.kt`: cleanly checks OTP, AutoPay mandate lifecycle notices, failure keywords, and `isNonTransactionMessage` before accepting transactions.
- `BankParserFactory.kt`: zero duplicate bank names, zero duplicate instantiations, and deliberate ordering comments where senders overlap (for example `HDFCMutualFundParser` before `HDFCBankParser`, `NepalSBIBankParser` before `SBIBankParser`, `MixxByYasParser` before `TigoPesaParser`).
- `RuleEngine.kt`: ReDoS guard (length cap 256 plus nested-quantifier rejection), bounded LRU regex cache (64), and strict preservation of `editedFields`.
- `AiFallbackService.kt`: balanced JSON brace extractor respecting string literals/escapes, `<untrusted_input>` delimiter escaping (`<`/`>` replaced with entities), SHA-256 task cache, and isolated `:ai` process crash-loop guard (`CrashLoopGuard.kt`).
- `ModelDownloader.kt`: HTTPS-only Hugging Face allowlist, redirect validation, disk-space check, resumable Range download, and mandatory pinned SHA-256 verification.
- `CurrencyUtils.kt`: clean `BigDecimal` conversion and Indian digit grouping (`5,21,537.08`).
- `GmailNotificationExtractor.kt`: pure-Kotlin `NotificationExtrasSnapshot` design handling `MessagingStyle`, `InboxStyle`, `BigText`, group summaries, and Android 15 redaction detection.

## Static-only / unverified items

- No runtime execution was performed (no unit tests, no Gradle build, no emulator, no on-device LiteRT-LM inference).
- The 146 bank parser files not manually read in full were audited via deterministic Python pattern scans over regexes, overrides, currency, `BigDecimal`/`toInt`/`first`/`!!`, `catch` blocks, and factory registration. Subtle bank-specific wording bugs inside non-flagged regional parsers may remain.
- `LocalAiManager.loadModelFromUri` intentionally accepts user-picked local `.litertlm` files without SHA-256 verification; runtime handling of corrupted/incompatible user files was not tested.
- PDFBox text layout behavior (`sortByPosition = false` vs `true`) on real encrypted/scanned/multi-column bank PDFs requires runtime testing.
- Interaction between `StatementImporter` closing balance updates and credit-card credit balances (overpaid/negative owed amount) requires runtime verification against the balance calculator (cross-ref Stream 2/DATA findings if any).
- `SmsParser.kt` is a thin wrapper over `MessageExtractor`; end-to-end persistence/dedup invariants live in `MessageIngestor`/Room (out of scope for Stream 6, cross-ref DATA-* findings).

## Files inspected

### `parser-core/src/main/kotlin/` (184 files)

| File | Lines | Inspection mode | Static scan flags |
| --- | --- | --- | --- |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/CompiledPatterns.kt` | 160 | Read in full + scanned | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/Constants.kt` | 11 | Read in full + scanned | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/Hashing.kt` | 87 | Read in full + scanned | toInt() |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/MandateInfo.kt` | 46 | Read in full + scanned | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/ParsedTransaction.kt` | 44 | Read in full + scanned | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/TransactionType.kt` | 12 | Read in full + scanned | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/ADCBParser.kt` | 530 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/AMEXBankParser.kt` | 138 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/AUBankParser.kt` | 296 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/AccessBankParser.kt` | 88 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/AdelFiParser.kt` | 63 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/AirtelPaymentsBankParser.kt` | 158 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/AlRajhiBankParser.kt` | 392 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/AlecuBankParser.kt` | 82 | Deterministic static scan | override-no-super, first() |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/AlinmaBankParser.kt` | 242 | Deterministic static scan | defaults-expense |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/AltanaFCUParser.kt` | 101 | Deterministic static scan | expense-only |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/ApolloParser.kt` | 107 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/ArabBankParser.kt` | 336 | Deterministic static scan | override-no-super, defaults-expense |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/AwashBankParser.kt` | 169 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/AxisBankParser.kt` | 343 | Read in full + scanned | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BAACBankParser.kt` | 17 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BPCEParser.kt` | 104 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BRACBankParser.kt` | 76 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BSFBankParser.kt` | 160 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BancoAgricolaParser.kt` | 29 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BancoCuscatlanParser.kt` | 27 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BancoPromericaParser.kt` | 21 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BancolombiaParser.kt` | 92 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BandhanBankParser.kt` | 107 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BangkokBankParser.kt` | 18 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BankAlEtihadParser.kt` | 75 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BankMuscatParser.kt` | 135 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BankOfAbyssiniaParser.kt` | 103 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BankOfBarodaParser.kt` | 375 | Read in full + scanned | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BankOfIndiaParser.kt` | 409 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BankParser.kt` | 637 | Read in full + scanned | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BankParserFactory.kt` | 226 | Read in full + scanned | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BankinoBankParser.kt` | 98 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BaseElSalvadorBankParser.kt` | 90 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BaseIndianBankParser.kt` | 211 | Read in full + scanned | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BaseIranianBankParser.kt` | 157 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BaseThailandBankParser.kt` | 208 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BkashParser.kt` | 86 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/BluBankParser.kt` | 102 | Read in full + scanned | override-no-super, defaults-expense |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/CBEBankParser.kt` | 227 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/CIBEgyptParser.kt` | 225 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/CIMBThaiParser.kt` | 18 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/CanaraBankParser.kt` | 210 | Read in full + scanned | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/CashfreeParser.kt` | 125 | Deterministic static scan | expense-only |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/CentralBankOfIndiaParser.kt` | 260 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/CharlesSchwabParser.kt` | 268 | Read in full + scanned | expense-only, rupee-in-USD |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/ChaseBankParser.kt` | 128 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/ChaseUKParser.kt` | 48 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/CitiBankParser.kt` | 132 | Deterministic static scan | expense-only |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/CitizensBankParser.kt` | 70 | Deterministic static scan | defaults-expense |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/CityUnionBankParser.kt` | 226 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/CrdbBankParser.kt` | 309 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/CredParser.kt` | 78 | Read in full + scanned | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/D360BankParser.kt` | 111 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/DBSBankParser.kt` | 103 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/DOPBankParser.kt` | 114 | Read in full + scanned | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/DashenBankParser.kt` | 156 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/DhanlaxmiBankParser.kt` | 205 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/DiamondTrustBankParser.kt` | 197 | Deterministic static scan | override-no-super, defaults-expense |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/DiscoverCardParser.kt` | 116 | Deterministic static scan | expense-only |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/EMolaParser.kt` | 130 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/EmiratesIslamicParser.kt` | 150 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/EmiratesNBDParser.kt` | 152 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/EnparaBankParser.kt` | 213 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/EquitasBankParser.kt` | 180 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/EquityBankKenyaParser.kt` | 60 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/EverestBankParser.kt` | 219 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/FABParser.kt` | 500 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/FaysalBankParser.kt` | 149 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/FederalBankParser.kt` | 817 | Read in full + scanned | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/FinancialMessageFields.kt` | 57 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/FinancialMessageSafety.kt` | 36 | Read in full + scanned | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/GSBBankParser.kt` | 18 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/GTBankParser.kt` | 91 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/GreaterBankParser.kt` | 108 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/HDFCBankParser.kt` | 735 | Read in full + scanned | force-unwrap |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/HDFCMutualFundParser.kt` | 71 | Read in full + scanned | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/HSBCBankParser.kt` | 395 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/HuntingtonBankParser.kt` | 159 | Deterministic static scan | expense-only |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/ICICIBankParser.kt` | 674 | Read in full + scanned | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/IDBIBankParser.kt` | 197 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/IDFCFirstBankParser.kt` | 366 | Read in full + scanned | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/IPPBParser.kt` | 161 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/IndianBankParser.kt` | 345 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/IndianOverseasBankParser.kt` | 192 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/IndusIndBankParser.kt` | 346 | Read in full + scanned | expense-only, toInt() |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/IslamicInternationalArabBankParser.kt` | 82 | Deterministic static scan | first() |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/JKBankParser.kt` | 547 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/JaizBankParser.kt` | 85 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/JanaSmallFinanceBankParser.kt` | 48 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/JioPayParser.kt` | 154 | Read in full + scanned | expense-only, defaults-expense |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/JioPaymentsBankParser.kt` | 177 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/JordanIslamicBankParser.kt` | 87 | Deterministic static scan | force-unwrap |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/JupiterBankParser.kt` | 133 | Read in full + scanned | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/JuspayParser.kt` | 152 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/KTCCreditCardParser.kt` | 32 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/KarnatakaBankParser.kt` | 180 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/KasikornBankParser.kt` | 18 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/KeralaBankParser.kt` | 97 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/KeralaGraminBankParser.kt` | 153 | Deterministic static scan | defaults-expense |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/KeystoneBankParser.kt` | 87 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/KotakBankParser.kt` | 364 | Read in full + scanned | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/KrungThaiBankParser.kt` | 18 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/KrungsriBankParser.kt` | 18 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/LaxmiBankParser.kt` | 141 | Deterministic static scan | first() |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/LazyPayParser.kt` | 134 | Read in full + scanned | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/LivBankParser.kt` | 219 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/LumbiniBikashBankParser.kt` | 56 | Deterministic static scan | defaults-expense |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/MBankCZParser.kt` | 121 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/MPESAParser.kt` | 270 | Deterministic static scan | override-no-super, defaults-expense |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/MPesaMozambiqueParser.kt` | 203 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/MPesaTanzaniaParser.kt` | 337 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/MachchhapuchreBankParser.kt` | 67 | Deterministic static scan | defaults-expense |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/ManjushreeFinanceParser.kt` | 49 | Deterministic static scan | defaults-expense |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/MashreqBankParser.kt` | 355 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/MellatBankParser.kt` | 101 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/MelliBankParser.kt` | 27 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/MillenniumBimParser.kt` | 88 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/MixxByYasParser.kt` | 232 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/MoniepointParser.kt` | 92 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/NDBBankParser.kt` | 107 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/NMBBankParser.kt` | 212 | Deterministic static scan | defaults-expense |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/NMBTanzaniaParser.kt` | 209 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/NSDLPaymentsBankParser.kt` | 116 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/NabilBankParser.kt` | 52 | Deterministic static scan | defaults-expense |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/NationalBankOfEgyptParser.kt` | 89 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/NationalSavingsBankParser.kt` | 97 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/NationsTrustBankParser.kt` | 87 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/NaviMutualFundParser.kt` | 87 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/NavyFederalParser.kt` | 147 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/NepalBankParser.kt` | 55 | Deterministic static scan | defaults-expense |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/NepalSBIBankParser.kt` | 60 | Deterministic static scan | defaults-expense |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/OldHickoryParser.kt` | 139 | Deterministic static scan | expense-only |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/OneCardParser.kt` | 205 | Read in full + scanned | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/OpayBankParser.kt` | 66 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/PNBBankParser.kt` | 425 | Read in full + scanned | expense-only |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/ParsianBankParser.kt` | 26 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/PasargadBankParser.kt` | 95 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/PluxeeBankParser.kt` | 63 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/PrimeCommercialBankParser.kt` | 56 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/PriorbankParser.kt` | 159 | Deterministic static scan | defaults-expense |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/PunjabSindBankParser.kt` | 128 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/SBIBankParser.kt` | 705 | Read in full + scanned | force-unwrap |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/SNBAlAhliBankParser.kt` | 160 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/STCBankParser.kt` | 197 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/SVCBankParser.kt` | 45 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/SabbBankParser.kt` | 214 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/SafwaIslamicBankParser.kt` | 53 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/SampathBankParser.kt` | 185 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/SaraswatBankParser.kt` | 211 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/SaudiTransactionMessageGuards.kt` | 83 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/SelcomPesaParser.kt` | 236 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/SiamCommercialBankParser.kt` | 18 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/SiddharthaBankParser.kt` | 173 | Deterministic static scan | override-no-super, defaults-expense |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/SiketBankParser.kt` | 126 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/SliceParser.kt` | 261 | Read in full + scanned | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/SouthIndianBankParser.kt` | 369 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/SparkasseRheinMaasParser.kt` | 172 | Deterministic static scan | override-no-super, defaults-expense |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/StandardBankMozambiqueParser.kt` | 166 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/StandardCharteredBankParser.kt` | 383 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/StandardCharteredNepalParser.kt` | 56 | Deterministic static scan | defaults-expense |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/StandardCharteredNigeriaParser.kt` | 89 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/SuryodayBankParser.kt` | 59 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/TBankParser.kt` | 167 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/TTBBankParser.kt` | 20 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/TamilnadMercantileBankParser.kt` | 67 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/TelebirrParser.kt` | 327 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/TigoPesaParser.kt` | 307 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/Trading212Parser.kt` | 48 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/UAEBankParser.kt` | 156 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/UCOBankParser.kt` | 164 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/UOBThailandParser.kt` | 18 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/UnionBankParser.kt` | 240 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/UtkarshBankParser.kt` | 78 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/VFDBankParser.kt` | 92 | Deterministic static scan | override-no-super |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/YesBankParser.kt` | 223 | Read in full + scanned | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/ZamZamBankParser.kt` | 101 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/ZemenBankParser.kt` | 270 | Deterministic static scan | none |
| `parser-core/src/main/kotlin/com/pennywiseai/parser/core/bank/ZenithBankParser.kt` | 88 | Deterministic static scan | override-no-super |

### `app/src/main/java/com/campusfold/tracker/statement/` (16 files)

| File | Lines | Inspection mode | Notes |
| --- | --- | --- | --- |
| `app/src/main/java/com/campusfold/tracker/statement/AxisBankPdfParser.kt` | 507 | Read in full | Statement/PDF audit |
| `app/src/main/java/com/campusfold/tracker/statement/GPayPdfParser.kt` | 235 | Read in full | Statement/PDF audit |
| `app/src/main/java/com/campusfold/tracker/statement/IciciBankPdfParser.kt` | 145 | Read in full | Statement/PDF audit |
| `app/src/main/java/com/campusfold/tracker/statement/ParsedTransactionAdapter.kt` | 232 | Read in full | Statement/PDF audit |
| `app/src/main/java/com/campusfold/tracker/statement/PaytmPdfParser.kt` | 249 | Read in full | Statement/PDF audit |
| `app/src/main/java/com/campusfold/tracker/statement/PdfParserFactory.kt` | 23 | Read in full | Statement/PDF audit |
| `app/src/main/java/com/campusfold/tracker/statement/PdfStatementParser.kt` | 12 | Read in full | Statement/PDF audit |
| `app/src/main/java/com/campusfold/tracker/statement/PdfTextExtractor.kt` | 81 | Read in full | Statement/PDF audit |
| `app/src/main/java/com/campusfold/tracker/statement/PhonePePdfParser.kt` | 145 | Read in full | Statement/PDF audit |
| `app/src/main/java/com/campusfold/tracker/statement/SlicePdfParser.kt` | 174 | Read in full | Statement/PDF audit |
| `app/src/main/java/com/campusfold/tracker/statement/StatementDuplicateMatcher.kt` | 167 | Read in full | Statement/PDF audit |
| `app/src/main/java/com/campusfold/tracker/statement/StatementFileReader.kt` | 348 | Read in full | Statement/PDF audit |
| `app/src/main/java/com/campusfold/tracker/statement/StatementImporter.kt` | 513 | Read in full | Statement/PDF audit |
| `app/src/main/java/com/campusfold/tracker/statement/StatementModels.kt` | 68 | Read in full | Statement/PDF audit |
| `app/src/main/java/com/campusfold/tracker/statement/StatementTableParser.kt` | 457 | Read in full | Statement/PDF audit |
| `app/src/main/java/com/campusfold/tracker/statement/XlsxReader.kt` | 244 | Read in full | Statement/PDF audit |

### `app/src/main/java/com/campusfold/tracker/ai/` (9 files)

| File | Lines | Inspection mode | Notes |
| --- | --- | --- | --- |
| `app/src/main/java/com/campusfold/tracker/ai/AiDiagnostics.kt` | 263 | Read in full | AI pipeline audit |
| `app/src/main/java/com/campusfold/tracker/ai/AiFallbackService.kt` | 515 | Read in full | AI pipeline audit |
| `app/src/main/java/com/campusfold/tracker/ai/AiModelCatalog.kt` | 159 | Read in full | AI pipeline audit |
| `app/src/main/java/com/campusfold/tracker/ai/AiService.kt` | 304 | Read in full | AI pipeline audit |
| `app/src/main/java/com/campusfold/tracker/ai/CrashLoopGuard.kt` | 230 | Read in full | AI pipeline audit |
| `app/src/main/java/com/campusfold/tracker/ai/LocalAiEngine.kt` | 24 | Read in full | AI pipeline audit |
| `app/src/main/java/com/campusfold/tracker/ai/LocalAiManager.kt` | 583 | Read in full | AI pipeline audit |
| `app/src/main/java/com/campusfold/tracker/ai/ModelDownloader.kt` | 243 | Read in full | AI pipeline audit |
| `app/src/main/java/com/campusfold/tracker/ai/RemoteAiEngine.kt` | 309 | Read in full | AI pipeline audit |

### Other in-scope files: `parser/`, `rules/`, `service/`, `util/` (19 files)

| File | Lines | Inspection mode | Notes |
| --- | --- | --- | --- |
| `app/src/main/java/com/campusfold/tracker/parser/MessageExtractor.kt` | 848 | Read in full | Extractor/rules/service/util audit |
| `app/src/main/java/com/campusfold/tracker/parser/model/BalanceUpdate.kt` | 12 | Read in full | Extractor/rules/service/util audit |
| `app/src/main/java/com/campusfold/tracker/parser/model/Direction.kt` | 6 | Read in full | Extractor/rules/service/util audit |
| `app/src/main/java/com/campusfold/tracker/parser/model/ExtractedTransaction.kt` | 61 | Read in full | Extractor/rules/service/util audit |
| `app/src/main/java/com/campusfold/tracker/parser/model/ExtractionResult.kt` | 8 | Read in full | Extractor/rules/service/util audit |
| `app/src/main/java/com/campusfold/tracker/parser/model/MessageSource.kt` | 6 | Read in full | Extractor/rules/service/util audit |
| `app/src/main/java/com/campusfold/tracker/parser/model/RawMessage.kt` | 10 | Read in full | Extractor/rules/service/util audit |
| `app/src/main/java/com/campusfold/tracker/rules/RuleEngine.kt` | 312 | Read in full | Extractor/rules/service/util audit |
| `app/src/main/java/com/campusfold/tracker/rules/RuleModels.kt` | 118 | Read in full | Extractor/rules/service/util audit |
| `app/src/main/java/com/campusfold/tracker/service/GmailNotificationExtractor.kt` | 603 | Read in full | Extractor/rules/service/util audit |
| `app/src/main/java/com/campusfold/tracker/service/GmailNotificationListenerService.kt` | 754 | Read in full | Extractor/rules/service/util audit |
| `app/src/main/java/com/campusfold/tracker/util/AxisBankEmailParser.kt` | 442 | Read in full | Extractor/rules/service/util audit |
| `app/src/main/java/com/campusfold/tracker/util/CampusSmsParser.kt` | 492 | Read in full | Extractor/rules/service/util audit |
| `app/src/main/java/com/campusfold/tracker/util/SmsParser.kt` | 34 | Read in full | Extractor/rules/service/util audit |
| `app/src/main/java/com/campusfold/tracker/util/InboxSmsScanner.kt` | 631 | Read in full | Extractor/rules/service/util audit |
| `app/src/main/java/com/campusfold/tracker/util/BudgetAlertEvaluator.kt` | 136 | Read in full | Extractor/rules/service/util audit |
| `app/src/main/java/com/campusfold/tracker/util/CurrencyUtils.kt` | 89 | Read in full | Extractor/rules/service/util audit |
| `app/src/main/java/com/campusfold/tracker/util/BankEmailSyncConfig.kt` | 116 | Read in full | Extractor/rules/service/util audit |
| `app/src/main/java/com/campusfold/tracker/util/NotificationHelper.kt` | 159 | Read in full | Extractor/rules/service/util audit |
