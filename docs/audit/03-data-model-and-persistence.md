# Stream 3: Data model and persistence audit

Scope: CampusFold Tracker v2.4.0 (`d:\Projects\Expense tracker`, commit `d92578a`).
Mode: Strictly static analysis. No Gradle builds, tests, lint checks, or emulator runs were executed. No migration was executed against a live SQLite/SQLCipher database.

## Executive summary

- **Data model and integrity posture score: 6.5 / 10**
- **Findings: 0 Critical, 8 Major, 8 Minor (16 total)**
- **Blocking findings: 7 (`DATA-1` to `DATA-7`)**
- **Files inspected: 50 Kotlin files under `app/src/main/java/com/campusfold/tracker/data/` plus 4 Room schema JSON files (`4.json`, `5.json`, `6.json`, `7.json`)**

The core v7 Room schema has strong fundamentals: integer paise storage across all monetary columns, dynamic person balances derived from `split_items` rather than a drift-prone column, foreign keys on child relations, zero `OnConflictStrategy.REPLACE` usage on parent tables, consistent 500-item chunking on all `IN (...)` queries, proper `cursor.use {}` closing in `AppDatabase.kt`, SQLCipher encryption backed by Android Keystore, and no `fallbackToDestructiveMigration()`.

The score is held at 6.5 / 10 because of concrete integrity gaps across migrations, account merging, unique-conflict handling, and split/link invariants: `MIGRATION_3_4` writes uppercase raw bank names into `bankKey` (`AppDatabase.kt:144`), `MIGRATION_5_6` permanently deletes transactions based on raw SMS text (`AppDatabase.kt:574`), several repository inserts ignore `-1L` conflict returns (`TransactionRepository.kt:820`), `AccountMergeManager` drops opening-balance anchors and cascades `not_same_pairs` (`AccountMergeManager.kt:466`, `AccountMergeManager.kt:515`), `AccountAliasDao.reassignAliases` can crash with a PK violation (`TransactionRepository.kt:143`), `runInTransaction` keeps a non-transactional fallback in production code (`MessageIngestor.kt:100`, `AccountMergeManager.kt:40`), and `SplitItemDao.recordPayment` lacks bounds checks (`SplitItemDao.kt:104`).

## Schema evolution and normalization (v4 -> v5 -> v6 -> v7)

All 4 exported schemas contain the same 16 tables: `categories`, `vendors`, `transactions`, `persons`, `split_items`, `pending_settlement_suggestions`, `accounts`, `account_aliases`, `merge_log`, `not_same_pairs`, `rules`, `review_items`, `unparsed_messages`, `processed_messages`, `ai_cache`, `scan_history`.

### v4 -> v5
- `identityHash`: unchanged (`b7e28a4914c62f39229ad5ce3b44b67f` in both `4.json` and `5.json`; see `DATA-8`).
- Added columns on `accounts`: `openingBalancePaise` (`INTEGER NOT NULL DEFAULT 0`), `openingOwedPaise` (`INTEGER NOT NULL DEFAULT 0`), `openingAsOf` (`INTEGER NOT NULL DEFAULT 0`), `anchorSet` (`INTEGER NOT NULL DEFAULT 0`).
- Added columns: `split_items.direction` (`TEXT NOT NULL DEFAULT 'OWED_TO_ME'`), `pending_settlement_suggestions.direction` (`TEXT NOT NULL DEFAULT 'OWED_TO_ME'`).
- Added column, index, and FK on `transactions`: `paidByPersonId` (`INTEGER`), `index_transactions_paidByPersonId`, FK `paidByPersonId -> persons(id) ON DELETE SET NULL ON UPDATE CASCADE`.

### v5 -> v6
- `identityHash`: changed to `01a5d72bbd0286c0abe73be603ef9aff`.
- Added columns on `transactions`: `linkedExpenseId`, `linkedIncomeId`, `reimbursedOffsetPaise`, `previousSharePaise` (all nullable `INTEGER`).
- Format normalization across the JSON file: Room removed explicit `defaultValue` metadata on the 6 v5 columns (because the Kotlin entities do not specify `@ColumnInfo(defaultValue = ...)`), omitted `notNull: false`, and switched FK action formatting from `SET_NULL` to `SET NULL`.

### v6 -> v7
- `identityHash`: changed to `369a61f695b03e1389444a471bc89f44`.
- Added unique index `categories.index_categories_name` on `name` (case-sensitive collation).
- Added columns on `merge_log`: `survivingAccountSnapshot` (`TEXT`), `mergedAliasesJson` (`TEXT`).
- Added column on `transactions`: `isIncoming` (`INTEGER`, nullable boolean).

### Normalization posture
- Good: Money is stored in integer paise (`amountPaise`, `myActualSharePaise`, `balancePaise`, `creditLimitPaise`, `budgetPaise`, `amountOwedPaise`, `amountPaidSoFarPaise`).
- Good: Person owed balances are computed dynamically in SQL (`PersonDao.kt:25-50`) instead of stored on `persons`.
- Weak spot: `editedFields`, `conditionsJson`, `actionsJson`, `payloadJson`, `mergedAccountSnapshot`, `survivingAccountSnapshot`, `mergedAliasesJson`, `movedTransactionIds`, and `exactSmsAliases` (comma-separated) store structured data as text blobs. This is acceptable for an offline single-user app except where relational integrity matters (such as `not_same_pairs` and `linkedExpenseId` / `linkedIncomeId`).

## Index audit against real DAO queries

### Redundant indexes
| Table | Index | Reason |
| :--- | :--- | :--- |
| `account_aliases` | `index_account_aliases_accountId` (`accountId`) | Leftmost prefix of composite PK `(accountId, bankKey, last4)`. |
| `not_same_pairs` | `index_not_same_pairs_accountIdA` (`accountIdA`) | Leftmost prefix of composite PK `(accountIdA, accountIdB)`. |

### Missing or ineffective indexes
| Table | Column(s) | Exact DAO query | Issue |
| :--- | :--- | :--- | :--- |
| `accounts` | `bankKey` | `AccountDao.kt:26` `WHERE LOWER(bankKey) = LOWER(:bankKey) AND last4 = :last4` | `LOWER(bankKey)` defeats `index_accounts_bankKey`. |
| `account_aliases` | `bankKey, last4` | `AccountAliasDao.kt:17` `WHERE LOWER(bankKey) = LOWER(:bankKey) AND last4 = :last4` | `LOWER(bankKey)` defeats `index_account_aliases_bankKey_last4`; non-unique index allows duplicate alias ownership. |
| `categories` | `name` | `CategoryDao.kt:21` `WHERE LOWER(name) = LOWER(:name)` | `LOWER(name)` defeats unique `index_categories_name`. |
| `vendors` | `normalizedKey` | `VendorDao.kt:19` `WHERE LOWER(normalizedKey) = LOWER(:key)` | `LOWER(normalizedKey)` defeats unique `index_vendors_normalizedKey`. |
| `transactions` | `rawMessageHash` | `TransactionDao.kt:45` `WHERE rawMessageHash = :hash LIMIT 1` | No index; full table scan on every ingested message (`MessageIngestor.kt:589`). |
| `transactions` | `friendlyVendorName` | `TransactionDao.kt:147-154` `WHERE friendlyVendorName = :oldName` | No index; full table scan on vendor rename/merge/count. |
| `transactions` | `(linkedExpenseId)`, `(linkedIncomeId)` | `TransactionEntity.kt:65-66` | No FK and no index for cross-linked income/expense pairs. |
| `split_items` | `(personId, isSettled, direction, createdAt)` | `SplitItemDao.kt:17-24` FIFO settlement queries | Only single-column indexes exist (`personId`, `isSettled`). |
| `review_items` | `(status, createdAt)` | `ReviewItemDao.kt:11,38` `WHERE status = 'PENDING' ORDER BY createdAt DESC` | Only separate single-column indexes exist. |
| `rules` | `(enabled, priority)` | `RuleDao.kt:13` `WHERE enabled = 1 ORDER BY priority DESC, id ASC` | Only separate single-column indexes exist. |
| `merge_log` | `(undoneAt, mode, createdAt)` | `MergeLogDao.kt:25-39` active/auto merge log queries | Only `survivingAccountId` is indexed. |

## Migration safety audit

| Migration | Status (static) | Notes |
| :--- | :--- | :--- |
| `MIGRATION_1_2` | Clean | Creates `accounts` with `IF NOT EXISTS`. No `1.json`/`2.json` schema present to cross-check. |
| `MIGRATION_2_3` | Clean | Adds nullable `transactions.description`. No `2.json`/`3.json` schema present to cross-check. |
| `MIGRATION_3_4` | Issues (`DATA-1`, `DATA-13`) | Disables/re-enables `PRAGMA foreign_keys`. Sets `bankKey = UPPER(TRIM(bankName))` (mismatch with `AccountNormalizer`). Uses `INSERT OR IGNORE` on `vendors` (silent drop on case collision). Backfills `accountId` via unordered `LIKE '%' || a.last4 || '%' LIMIT 1`. Creates unique index on `transactions.upiRef` without pre-deduplication. |
| `MIGRATION_4_5` | Mostly clean | Adds anchor columns, `direction` columns, and nullable `paidByPersonId` with valid SQLite `REFERENCES`. Schema defaults differ from v6/v7 JSON metadata, though Room accepts extra DB defaults when entity metadata leaves `defaultValue` undefined. |
| `MIGRATION_5_6` | Issue (`DATA-2`) | Uses `cursor.use {}` properly (no leak). Executes irreversible `DELETE FROM transactions` for raw SMS containing `will be debited` or `upcoming mandate`. |
| `MIGRATION_6_7` | Issue (`DATA-13`) | Deduplicates `categories` case-sensitively (`GROUP BY name`) and adds case-sensitive unique index `index_categories_name`. Adds nullable columns to `merge_log` and `transactions`. |

- **Destructive fallback**: `AppDatabase.kt:760` does not call `fallbackToDestructiveMigration()` or `fallbackToDestructiveMigrationOnDowngrade()`. Good for preventing silent wipes on upgrade.
- **Cursor leaks**: All `query`/`rawQuery` calls in `AppDatabase.kt` use `.use { ... }`.
- **Downgrade and rollback**: No downgrade migration and no pre-migration DB snapshot exist.

## Integrity rules check

- **`OnConflictStrategy.REPLACE` cascades**: None of the parent tables (`accounts`, `categories`, `persons`, `transactions`) use `OnConflictStrategy.REPLACE`. All `REPLACE` annotations sit on leaf tables (`account_aliases`, `ai_cache`, `merge_log`, `pending_settlement_suggestions`, `review_items`, `rules`, `scan_history`, `split_items`, `unparsed_messages`). `TransactionDao.restoreTransactions` uses `@Upsert`, which updates in place rather than deleting and re-inserting.
- **`IN`-clause >999 SQLite limit**: All 4 `IN (...)` DAO methods (`TransactionDao.kt:126,135,138,141`) are called exclusively by `TransactionRepository.kt` and `AccountMergeManager.kt` with `.chunked(500)`. Verified safe.
- **Unique conflicts / silent `-1L` drops**: `MessageIngestor.kt:677` checks `insertedTxId <= 0L`. `DefaultEntityResolver.kt:381` catches and handles category insert conflicts. `TransactionRepository.kt:820`, `:731`, and `:1392` do not.
- **SQLCipher key handling**: Passphrase is 32 random bytes, URL-safe Base64 encoded, encrypted via Android Keystore, and refuses `PLAIN:` fallback (`AppDatabase.kt:621-639`). `migratePlaintextDbIfNeeded` runs `ATTACH DATABASE ... KEY '$passphrase'` without escaping, which is safe only while the passphrase remains URL-safe Base64.

## Findings

### DATA-1
- **ID**: DATA-1
- **Severity**: Major (Blocking)
- **Confidence**: Confirmed
- **Primary Dimension**: Data integrity / key normalization
- **Evidence**: `AppDatabase.kt:144` sets `bankKey` to `UPPER(TRIM(bankName))` during `MIGRATION_3_4` (for example `"HDFC BANK"`). `AccountNormalizer.kt:28-58` emits lowercase canonical keys (for example `"hdfc"`, `"axis"`, `"sbi"`). `DefaultEntityResolver.kt:175,179` also hardcodes uppercase `"UNASSIGNED"` for the fallback account.
- **Impact**: Accounts migrated from v3 never match newly ingested transactions resolved through `AccountNormalizer`, creating duplicate bank accounts and splitting transaction history across two records.
- **Minimal first fix**: Normalize `bankKey` values in a one-time repair migration (or in-app migration helper) using the same mapping rules as `AccountNormalizer.normalizeBank()`, and standardize `"unassigned"` casing across `DefaultEntityResolver` and `MessageIngestor`.
- **Track**: Solo fix-first
- **Verification note**: Static

### DATA-2
- **ID**: DATA-2
- **Severity**: Major (Blocking)
- **Confidence**: Confirmed
- **Primary Dimension**: Migration safety / data loss
- **Evidence**: `AppDatabase.kt:574-579` runs `DELETE FROM transactions WHERE (rawSms LIKE '%will be debited%' OR rawSms LIKE '%upcoming mandate%') AND rawSms NOT LIKE '%was debited%' AND rawSms NOT LIKE '%has been debited%'` inside `MIGRATION_5_6`.
- **Impact**: Real transactions whose SMS body mentions a future mandate alongside a completed debit phrased differently (for example `"debited with Rs 500"`) are permanently deleted during migration, along with cascading `split_items` and `pending_settlement_suggestions`.
- **Minimal first fix**: Remove destructive row deletion from schema migrations. For future cleanups, move suspect rows to `review_items` or flag them for user confirmation.
- **Track**: Consumer release
- **Verification note**: Static (no migration executed live)

### DATA-3
- **ID**: DATA-3
- **Severity**: Major (Blocking)
- **Confidence**: Confirmed
- **Primary Dimension**: Error handling / unique conflicts
- **Evidence**: `TransactionDao.kt:75` uses `OnConflictStrategy.IGNORE`, which returns `-1L` on unique-index conflict (`upiRef` or `reference`). `TransactionRepository.kt:820` (`addTransaction`) passes `insertedId` directly into `splitDao.insertSplitItems` without checking `<= 0L`. `CategoryDao.kt:24` uses `@Upsert` on `categories` (which now has unique index `index_categories_name`), yet `TransactionRepository.kt:731` (`autoCategorizeOrResolve`) and `TransactionRepository.kt:1392` (`acceptReviewItem`) do not guard against `-1L` or re-query by name.
- **Impact**: Inserting a transaction with a duplicate `upiRef` or `reference` silently drops the transaction or crashes child split insertion with a foreign-key violation (`transactionId = -1`). Category insert conflicts on differing case or concurrent calls can pass `-1L` as `vendor.categoryId` and fail the FK check.
- **Minimal first fix**: Check `if (insertedId <= 0L)` after `insertTransaction` in `TransactionRepository.addTransaction` and throw or return a typed duplicate error before inserting splits. Wrap category creation in a single helper that handles conflict returns by re-querying `getCategoryByName`.
- **Track**: Solo fix-first
- **Verification note**: Static

### DATA-4
- **ID**: DATA-4
- **Severity**: Major (Blocking)
- **Confidence**: Confirmed
- **Primary Dimension**: Account merge / undo correctness
- **Evidence**: `AccountMergeManager.kt:466-475` copies `balancePaise`, `balanceAsOf`, `balanceSource`, and `creditLimitPaise` onto `updatedSurviving` but ignores `openingBalancePaise`, `openingOwedPaise`, `openingAsOf`, and `anchorSet`. `AccountMergeManager.kt:515` calls `accountDao.deleteAccount(merged)`, which triggers `ON DELETE CASCADE` on `not_same_pairs` (`NotSamePairEntity.kt:14,20`). `MergeLogEntity` does not snapshot deleted `not_same_pairs`.
- **Impact**: Merging an anchored account into an unanchored account silently discards the user's opening balance anchor and distorts derived balances. Deleting the merged account permanently wipes "Not the same" decisions involving that account, and `undoMerge` cannot restore them.
- **Minimal first fix**: Reconcile anchor fields during `mergeAccounts` (prefer `surviving` if `anchorSet`, otherwise copy `merged`'s anchor fields). Snapshot `not_same_pairs` involving `merged.id` into `merge_log` before deleting `merged`, and restore them in `undoMerge`.
- **Track**: Solo fix-first
- **Verification note**: Static

### DATA-5
- **ID**: DATA-5
- **Severity**: Major (Blocking)
- **Confidence**: Confirmed
- **Primary Dimension**: Schema constraints / crash safety
- **Evidence**: `AccountAliasEntity.kt:8-19` defines PK `(accountId, bankKey, last4)` and a non-unique index on `(bankKey, last4)`. `AccountAliasDao.kt:17` queries `SELECT accountId FROM account_aliases WHERE LOWER(bankKey) = LOWER(:bankKey) AND last4 = :last4 LIMIT 1` with no `ORDER BY`. `AccountAliasDao.kt:34` defines `UPDATE account_aliases SET accountId = :newAccountId WHERE accountId = :oldAccountId`, called directly by `TransactionRepository.kt:143` (`deleteAccountWithReassign`).
- **Impact**: Calling `deleteAccountWithReassign` when both accounts already own the same `(bankKey, last4)` alias throws `SQLiteConstraintException` and aborts the transaction. Two accounts can simultaneously claim the same alias, making routing nondeterministic.
- **Minimal first fix**: Replace `reassignAliases` in `deleteAccountWithReassign` with `insertAliases` (on conflict ignore/replace) followed by `deleteAliasesForAccount`, matching `AccountMergeManager.kt:480-481`. Consider making `(bankKey, last4)` unique if an alias should belong to exactly one account.
- **Track**: Solo fix-first
- **Verification note**: Static

### DATA-6
- **ID**: DATA-6
- **Severity**: Major (Blocking)
- **Confidence**: Confirmed
- **Primary Dimension**: Transaction atomicity
- **Evidence**: `MessageIngestor.kt:100-115` and `AccountMergeManager.kt:40-53` define `runInTransaction` helpers that catch any `Throwable` from `db.openHelper` and silently invoke `block()` without a database transaction. The inline comment notes this is for a test-only `FakeAppDatabase`.
- **Impact**: Production code carries a silent escape hatch that executes multi-table ingest, merge, and undo writes non-atomically if `openHelper` throws, risking partial writes and torn state.
- **Minimal first fix**: Remove the `try/catch` fallback from production `runInTransaction`. Always pass an explicit `transactionRunner` lambda from unit tests using `FakeAppDatabase`.
- **Track**: Solo fix-first
- **Verification note**: Static

### DATA-7
- **ID**: DATA-7
- **Severity**: Major (Blocking)
- **Confidence**: Confirmed
- **Primary Dimension**: Domain invariants (splits, repayments, links)
- **Evidence**:
  - `SplitItemDao.kt:104` runs `UPDATE split_items SET amountPaidSoFarPaise = amountPaidSoFarPaise + :paymentAmountPaise WHERE id = :splitId` without capping at `amountOwedPaise` or setting `isSettled`.
  - `TransactionRepository.kt:940` (`settleAmountForPersonPaise`) does not reject `amountToSettlePaise <= 0L`.
  - `TransactionRepository.kt:984-1035` (`repayFriendDebtPaise`) inserts a `SPLIT_SETTLEMENT` row with `amountPaise = 0L` when `totalOwedBeforePaise == 0L`.
  - `TransactionRepository.kt:1771-1832` (`linkIncomeToExpensePaise`) does not reject already-linked transactions or non-positive offsets; calling it twice overwrites `previousSharePaise` with the already-reduced share.
- **Impact**: Partial split payments can exceed `amountOwedPaise` while remaining `isSettled = 0`, producing negative owed balances in `PersonDao.getPersonsWithBalances()`. Negative settlement amounts inflate `remainingOwedPaise`. Zero-debt repayments create empty ₹0 settlement rows. Double-linking corrupts `unlinkTransaction` restoration.
- **Minimal first fix**: Enforce preconditions (`> 0L`, not already linked) in repository methods. Implement `recordSplitPayment` inside `db.withTransaction` with clamping to `amountOwedPaise` and automatic `isSettled` updates. Skip inserting a zero-amount `SPLIT_SETTLEMENT` row when `debtToSettlePaise == 0L`.
- **Track**: Solo fix-first
- **Verification note**: Static

### DATA-8
- **ID**: DATA-8
- **Severity**: Major (Optional)
- **Confidence**: Confirmed
- **Primary Dimension**: Schema history / migration testability
- **Evidence**: `app/schemas/com.campusfold.tracker.data.AppDatabase/4.json` and `5.json` both report `identityHash = b7e28a4914c62f39229ad5ce3b44b67f`, even though `5.json` adds 7 columns, 1 index, and 1 FK relative to `4.json`. Schemas `1.json`, `2.json`, and `3.json` do not exist in the directory.
- **Impact**: `5.json` appears hand-edited rather than generated by Room's schema exporter, so `MigrationTestHelper` cannot reliably validate upgrades through v4/v5 or from v1-v3.
- **Minimal first fix**: Treat `6.json` and `7.json` as the verified Room-exported baseline, document that `1.json`-`3.json` are missing and `5.json` has a stale hash, and ensure all future schema bumps commit the compiler-generated JSON untouched.
- **Track**: Consumer release
- **Verification note**: Static

### DATA-9
- **ID**: DATA-9
- **Severity**: Minor (Optional)
- **Confidence**: Confirmed
- **Primary Dimension**: Query performance / indexing
- **Evidence**: `AccountDao.kt:26`, `AccountAliasDao.kt:17`, `AccountAliasDao.kt:37`, `CategoryDao.kt:21`, and `VendorDao.kt:19` wrap indexed columns (`bankKey`, `name`, `normalizedKey`) in `LOWER(...)`.
- **Impact**: SQLite cannot use a standard binary-collation B-tree index when the column is wrapped in a function, forcing full table scans on every lookup.
- **Minimal first fix**: Guarantee canonical lowercase writes for `bankKey` and `normalizedKey` and query directly without `LOWER(...)`, or declare `COLLATE NOCASE` on `categories.name`.
- **Track**: Consumer release
- **Verification note**: Static

### DATA-10
- **ID**: DATA-10
- **Severity**: Minor (Optional)
- **Confidence**: Confirmed
- **Primary Dimension**: Query performance / indexing
- **Evidence**: `transactions` has no index on `rawMessageHash` (queried per message at `MessageIngestor.kt:589` via `TransactionDao.kt:45`) or `friendlyVendorName` (`TransactionDao.kt:147-154`). Composite predicates on `split_items` (`personId, isSettled, direction, createdAt`), `review_items` (`status, createdAt`), `rules` (`enabled, priority`), and `merge_log` (`undoneAt, mode, createdAt`) rely on single-column or absent indexes.
- **Impact**: Linear table scans during batch SMS/email ingestion, vendor merges, and queue polling as the ledger grows past a few thousand rows.
- **Minimal first fix**: Add `Index(value = ["rawMessageHash"])` to `TransactionEntity` in the next schema version. Consider composite indexes for `split_items` and `review_items` only if profiling shows latency on large histories.
- **Track**: Consumer release
- **Verification note**: Static

### DATA-11
- **ID**: DATA-11
- **Severity**: Minor (Optional)
- **Confidence**: Confirmed
- **Primary Dimension**: Index hygiene
- **Evidence**: `AccountAliasEntity.kt:19` declares `Index(value = ["accountId"])` while the table PK is `(accountId, bankKey, last4)`. `NotSamePairEntity.kt:25` declares `Index(value = ["accountIdA"])` while the table PK is `(accountIdA, accountIdB)`.
- **Impact**: Slight extra write amplification and database size with zero query benefit because the primary key B-tree already indexes those leftmost prefixes.
- **Minimal first fix**: Remove the two redundant index declarations in the next schema migration.
- **Track**: Accept & document
- **Verification note**: Static

### DATA-12
- **ID**: DATA-12
- **Severity**: Minor (Optional)
- **Confidence**: Confirmed
- **Primary Dimension**: Referential integrity
- **Evidence**: `TransactionEntity.kt:65-66` defines `linkedExpenseId: Long?` and `linkedIncomeId: Long?` as plain nullable columns without foreign keys or indexes.
- **Impact**: Deleting either leg of a linked income/expense pair leaves the surviving row with a dangling ID, and `unlinkTransaction` can no longer restore `myActualSharePaise` or revert split settlements.
- **Minimal first fix**: Add self-referencing foreign keys with `ON DELETE SET NULL` (and indexes) or explicitly unlink the partner row inside `deleteTransaction` / `bulkDeleteTransactions`.
- **Track**: Consumer release
- **Verification note**: Static

### DATA-13
- **ID**: DATA-13
- **Severity**: Minor (Optional)
- **Confidence**: Confirmed
- **Primary Dimension**: Migration edge cases
- **Evidence**: `AppDatabase.kt:235` uses `INSERT OR IGNORE INTO vendors` during `MIGRATION_3_4` (drops case-colliding rows silently). `AppDatabase.kt:372-373` backfills `transactions.accountId` via an unordered `LIKE '%' || a.last4 || '%' LIMIT 1` subquery. `AppDatabase.kt:386` creates a unique index on `transactions.upiRef` without pre-deduplication. `AppDatabase.kt:603-605` deduplicates `categories` case-sensitively (`GROUP BY name`) before adding `index_categories_name`.
- **Impact**: Legacy v3 migrations could misassign transactions whose `paymentMode` substring contains another account's `last4`, fail if duplicate `upiRef` values existed in v3, or retain duplicate categories differing only by case.
- **Minimal first fix**: Document these as historical upgrade edge cases (v1-v3 installs). Avoid changing already-shipped migrations unless field reports appear; apply `COLLATE NOCASE` only in a new migration if needed.
- **Track**: Accept & document
- **Verification note**: Static (no migration executed live)

### DATA-14
- **ID**: DATA-14
- **Severity**: Minor (Optional)
- **Confidence**: Confirmed
- **Primary Dimension**: Recovery / downgrade safety
- **Evidence**: `AppDatabase.kt:730-738` repairs `user_version == 0` encrypted DBs by inspecting column names and falls back to `else -> 6`. `AppDatabase.kt:760` configures no downgrade migration and no pre-migration file backup.
- **Impact**: If an older schema (v1 or v2) ever reached `repairEncryptedUserVersionIfNeeded` with `user_version == 0`, it would be stamped as v6 and skip required migrations, failing on missing tables/columns. Downgrading the APK fails immediately with `IllegalStateException`.
- **Minimal first fix**: Refuse to guess `user_version` when required v4+ columns are absent (log and fail fast instead of defaulting to `6`). Add an encrypted copy backup before running migrations if consumer rollout requires rollback protection.
- **Track**: Consumer release
- **Verification note**: Static

### DATA-15
- **ID**: DATA-15
- **Severity**: Minor (Optional)
- **Confidence**: Confirmed
- **Primary Dimension**: Account merge / undo edge cases
- **Evidence**: `AccountMergeManager.kt:466-475` does not record `"displayName"` or `"type"` in `editedFields` when `overrideDisplayName` or `overrideType` is supplied during a manual merge. `AccountMergeManager.kt:558-561` deletes `originalAliases` from `log.survivingAccountId` during `undoMerge` without checking whether the surviving account owned those same aliases before the merge. `AccountMergeManager.kt:524` does not check whether `survivingAccountId` was subsequently merged into a third account.
- **Impact**: A later auto-merge pass could override manual merge choices. Undoing a merge can strip an alias originally belonging to the surviving account, or fail/misroute when chained merges exist.
- **Minimal first fix**: Append overridden field names to `editedFields` in `mergeAccounts`. Snapshot surviving account aliases in `merge_log` or restrict `undoMerge` to the latest active merge touching an account.
- **Track**: Consumer release
- **Verification note**: Static

### DATA-16
- **ID**: DATA-16
- **Severity**: Minor (Optional)
- **Confidence**: Confirmed
- **Primary Dimension**: Balance calculation consistency
- **Evidence**: `TransactionRepository.kt:472-473` and `:509-510` compute `hasDiscrepancy` with `account.balancePaise > 0L && account.balancePaise != derivedBalance`. Lines `487-503` infer transaction direction from English substrings in `friendlyVendorName` and `rawMerchant` when `isIncoming` is null.
- **Impact**: A bank-reported balance of ₹0.00 never flags a discrepancy against a non-zero derived balance. Legacy pre-v7 rows with non-standard vendor names can be classified on the wrong side of the ledger.
- **Minimal first fix**: Track whether a bank balance was ever reported (or allow `balancePaise >= 0L` when `balanceAsOf > 0L`). Backfill `isIncoming` once for legacy rows where it is null.
- **Track**: Consumer release
- **Verification note**: Static

## Clean / verified-sound areas

- **Zero parent-table `OnConflictStrategy.REPLACE` cascades**: Every `REPLACE` annotation is on a leaf table with no child foreign keys.
- **Safe `IN (...)` batching**: All 4 `IN (...)` DAO queries are consistently chunked at 500 items by every caller in the repository.
- **Integer paise storage**: Monetary amounts across entities, projections, and migrations use `Long` paise rather than floating-point doubles.
- **Dynamic split balances**: `PersonEntity` stores no cached balance column; `PersonDao` calculates owed totals directly from unsettled `split_items`.
- **No destructive migration fallback**: `AppDatabase` omits `fallbackToDestructiveMigration()` and `fallbackToDestructiveMigrationOnDowngrade()`.
- **No cursor leaks in `AppDatabase.kt`**: Every `query`/`rawQuery` cursor is closed via `.use { ... }`.
- **SQLCipher + Keystore**: Database passphrase is randomly generated, Keystore-encrypted, and refuses `PLAIN:` fallback (`AppDatabase.kt:621-639`).
- **Chunk rollback isolation**: `MessageIngestor.ingestBatch` discards the dirty `IngestBatchContext` snapshot on chunk failure and retries items individually in isolated transactions (`MessageIngestor.kt:182-220`).

## Static-only / unverified items

- **Live migration execution**: None of `MIGRATION_1_2` through `MIGRATION_6_7` were executed against a live SQLite or SQLCipher database. Runtime schema validation, SQLite syntax behavior on Android API 24-35, and data preservation across upgrades require `MigrationTestHelper` instrumentation tests.
- **Plaintext-to-SQLCipher upgrade**: `migratePlaintextDbIfNeeded` and `repairEncryptedUserVersionIfNeeded` were reviewed statically only; real device file-rename/WAL behavior was not tested.
- **Query plans**: Missing and `LOWER(...)`-defeated indexes were identified by reading SQL and schema JSON; actual `EXPLAIN QUERY PLAN` output on representative data volumes was not run.
- **Schema history**: `1.json`, `2.json`, and `3.json` do not exist in `app/schemas/`, so v1-v3 column/constraint fidelity could not be cross-checked against exported snapshots.
- **Chunk retry logging**: `MessageIngestor.kt:182` catches the chunk exception silently (`catch (_: Exception)`); runtime observability of batch rollbacks was not tested.

## Files inspected

### Root data package (2)
- `app/src/main/java/com/campusfold/tracker/data/AppDatabase.kt`
- `app/src/main/java/com/campusfold/tracker/data/TransactionRepository.kt`

### DAOs (16)
- `app/src/main/java/com/campusfold/tracker/data/dao/AccountAliasDao.kt`
- `app/src/main/java/com/campusfold/tracker/data/dao/AccountDao.kt`
- `app/src/main/java/com/campusfold/tracker/data/dao/AiCacheDao.kt`
- `app/src/main/java/com/campusfold/tracker/data/dao/CategoryDao.kt`
- `app/src/main/java/com/campusfold/tracker/data/dao/MergeLogDao.kt`
- `app/src/main/java/com/campusfold/tracker/data/dao/NotSamePairDao.kt`
- `app/src/main/java/com/campusfold/tracker/data/dao/PendingSettlementSuggestionDao.kt`
- `app/src/main/java/com/campusfold/tracker/data/dao/PersonDao.kt`
- `app/src/main/java/com/campusfold/tracker/data/dao/ProcessedMessageDao.kt`
- `app/src/main/java/com/campusfold/tracker/data/dao/ReviewItemDao.kt`
- `app/src/main/java/com/campusfold/tracker/data/dao/RuleDao.kt`
- `app/src/main/java/com/campusfold/tracker/data/dao/ScanHistoryDao.kt`
- `app/src/main/java/com/campusfold/tracker/data/dao/SplitItemDao.kt`
- `app/src/main/java/com/campusfold/tracker/data/dao/TransactionDao.kt`
- `app/src/main/java/com/campusfold/tracker/data/dao/UnparsedMessageDao.kt`
- `app/src/main/java/com/campusfold/tracker/data/dao/VendorDao.kt`

### Entities and enums (24)
- `app/src/main/java/com/campusfold/tracker/data/entity/AccountAliasEntity.kt`
- `app/src/main/java/com/campusfold/tracker/data/entity/AccountEntity.kt`
- `app/src/main/java/com/campusfold/tracker/data/entity/AccountType.kt`
- `app/src/main/java/com/campusfold/tracker/data/entity/AiCacheEntity.kt`
- `app/src/main/java/com/campusfold/tracker/data/entity/BalanceSource.kt`
- `app/src/main/java/com/campusfold/tracker/data/entity/CategoryEntity.kt`
- `app/src/main/java/com/campusfold/tracker/data/entity/MergeLogEntity.kt`
- `app/src/main/java/com/campusfold/tracker/data/entity/MergeMode.kt`
- `app/src/main/java/com/campusfold/tracker/data/entity/NotSamePairEntity.kt`
- `app/src/main/java/com/campusfold/tracker/data/entity/PendingSettlementSuggestionEntity.kt`
- `app/src/main/java/com/campusfold/tracker/data/entity/PersonEntity.kt`
- `app/src/main/java/com/campusfold/tracker/data/entity/ProcessedMessageEntity.kt`
- `app/src/main/java/com/campusfold/tracker/data/entity/ReviewItemEntity.kt`
- `app/src/main/java/com/campusfold/tracker/data/entity/ReviewOrigin.kt`
- `app/src/main/java/com/campusfold/tracker/data/entity/ReviewStatus.kt`
- `app/src/main/java/com/campusfold/tracker/data/entity/RuleEntity.kt`
- `app/src/main/java/com/campusfold/tracker/data/entity/RuleSource.kt`
- `app/src/main/java/com/campusfold/tracker/data/entity/ScanHistoryEntity.kt`
- `app/src/main/java/com/campusfold/tracker/data/entity/SplitItemEntity.kt`
- `app/src/main/java/com/campusfold/tracker/data/entity/TransactionEntity.kt`
- `app/src/main/java/com/campusfold/tracker/data/entity/TransactionSource.kt`
- `app/src/main/java/com/campusfold/tracker/data/entity/TransactionType.kt`
- `app/src/main/java/com/campusfold/tracker/data/entity/UnparsedMessageEntity.kt`
- `app/src/main/java/com/campusfold/tracker/data/entity/VendorEntity.kt`

### Ingest, merge, model, pref, resolver (8)
- `app/src/main/java/com/campusfold/tracker/data/ingest/IngestBatchContext.kt`
- `app/src/main/java/com/campusfold/tracker/data/ingest/MessageIngestor.kt`
- `app/src/main/java/com/campusfold/tracker/data/merge/AccountMergeManager.kt`
- `app/src/main/java/com/campusfold/tracker/data/model/RoomModels.kt`
- `app/src/main/java/com/campusfold/tracker/data/pref/AppPreferences.kt`
- `app/src/main/java/com/campusfold/tracker/data/resolver/AccountNormalizer.kt`
- `app/src/main/java/com/campusfold/tracker/data/resolver/EntityResolver.kt`
- `app/src/main/java/com/campusfold/tracker/data/resolver/VendorResolver.kt`

### Room schemas (4)
- `app/schemas/com.campusfold.tracker.data.AppDatabase/4.json`
- `app/schemas/com.campusfold.tracker.data.AppDatabase/5.json`
- `app/schemas/com.campusfold.tracker.data.AppDatabase/6.json`
- `app/schemas/com.campusfold.tracker.data.AppDatabase/7.json`
