# Architecture

The app is offline-first, built with Kotlin, Jetpack Compose (Material 3), MVVM, Hilt, Room, DataStore and
Navigation Compose.

The code is split into Gradle modules: `:app`, `:core:model`, `:core:domain`, `:core:data` and `:core:ui`
(see the module plan below). Package names are the same in every module:

| Module | Packages in the tree below |
|---|---|
| `:core:model` | `domain/model` |
| `:core:domain` | the rest of `domain/` |
| `:core:data` | `data/`, the two qualifiers in `di/` |
| `:core:ui` | `ui/theme`, `ui/common`, the routes in `ui/navigation` |
| `:app` | everything else: `crash/`, the Hilt modules in `di/`, the screens and the NavHost |

```
com.homebudget.app    (also: MainActivity, HomeBudgetApp, FeatureFlags)
├── crash/             CrashReporter (private crash file), BugReport (GitHub issue link text)
├── domain/            Pure Kotlin. No Android imports. Fully unit-testable.
│   ├── model/         Account, Category, Transaction, BudgetLimit, enums
│   ├── money/         Money (minor units), AmountParser, AmountExpression (sum parser for amount fields), MoneyFormatter
│   ├── finance/       FinanceRules: the ONLY place financial numbers are calculated
│   ├── validation/    TransactionValidator (form-level rules)
│   ├── bill/          ReceiptParser, CategorySuggester, BillSplit, BillTextSelection, SensitiveInfo, BillTextRecognizer interface
│   ├── category/      CategorySearch (typed search in the category panel)
│   ├── bugreport/     BugReportDraft, DeviceInfo, BugReportFormatter (text that Share sends)
│   ├── budget/ report/ recurring/ export/ investment/   Budget rules and suggestion, reports and price history, recurrence, CSV, investments
│   ├── payment/ purpose/   PaymentMethodRules (account list, start choice, method and account pair), PurposeRules (names, search)
│   ├── family/ history/ monthclose/   Expense members and tags, versioned history, month lock
│   ├── backup/        Backup file format, codec, validator, BackupStorage interface
│   ├── inventory/ shopping/   Stock and shopping list rules (used by the stock and shopping screens)
│   └── household/ proposal/ review/ sync/   Family sharing and sync rules (code present, no screen reaches them)
├── data/
│   ├── db/            Room entities, DAOs, AppDatabase, migrations, seed data, entity<->domain mappers
│   ├── repository/    Account/Category/Transaction/Planning/Investment/Month-lock/History/PaymentMethod/Purpose repositories, VersionedWriter (versioned writes), data maintenance
│   ├── settings/      SettingsRepository (Preferences DataStore; also the DefaultAccountStore: default account per space), SpaceProvider (shared or private space), CurrencyProvider
│   ├── bill/          BillRepository, BillImageStore (private photo files), MlKitBillTextRecognizer
│   ├── bugreport/     BugReportStore (saved reports as files in app-private storage)
│   ├── backup/        BackupRepository, SafBackupStorage (Storage Access Framework)
│   ├── net/           NetworkGuard (the one gate for network use)
│   └── sync/          Google Drive and local sync storage (code present, not reachable while family sharing is off)
├── di/                Hilt modules (database, DataStore, Clock, BackupStorage and recognizer bindings)
└── ui/
    ├── theme/         AppTheme, BrandTokens (placeholder brand values), FinanceColors
    ├── common/        Shared components, icons, AmountField (sums and key row), CategoryPanel, TransactionRow, UserMessages (snackbar bus)
    ├── navigation/    Type-safe routes, bottom navigation, NavHost
    ├── bugreport/     Report list and edit screens, ViewModels, providers
    ├── wallet/        Wallet widget, launcher icon switcher
    └── dashboard/ transactions/ edit/ accounts/ categories/ bills/ budgets/ reports/ recurring/ settings/ history/ monthclose/ investments/ familymembers/ purposes/ household/ shopping/ stock/ privateMode/   (Screen + ViewModel each)
```

Packages `ui/family`, `ui/adminreview`, `ui/connections`, `ui/archive`, `ui/place`, `ui/pricechecks`, `ui/encryptedbackup` and `ui/locksettings` hold screens that are not reachable today. `ui/family` and `ui/adminreview` are routed only when `FeatureFlags.FAMILY_SHARING` is `true` (it is `false`); the rest have no route at all. The update-check prototype (`ui/updatecheck`) was removed in 0.5.0 (the app has no update check; see DECISIONS D2).

## Dependency direction

```
ui (Compose screens, ViewModels) ──► data (repositories) ──► Room / DataStore / SAF
        │                                  │
        └──────────────► domain ◄──────────┘
```

- `domain` depends on nothing in this app.
- Repositories return domain models as `Flow`, so screens update automatically when the database
  changes.
- ViewModels combine repository flows, call `FinanceRules` to produce numbers, and expose one immutable
  `StateFlow<UiState>` per screen. The UiState includes `loading` and `error` fields.
- Repositories are concrete classes, not interfaces. With a single implementation, an interface would
  add files without making testing easier: tests use a real in-memory Room database through
  Robolectric. The deliberate interfaces are `BackupStorage`, because a second implementation (cloud)
  is planned, and `BillTextRecognizer`, so tests can run without ML Kit.

## Module plan (owner, 2026-12-03; DECISIONS D20)
Target layout, reached step by step without changing what the app does:

| Module | Holds | May depend on |
|---|---|---|
| `:core:model` | `domain/model` (pure Kotlin) | nothing |
| `:core:domain` | the rest of `domain/` (pure Kotlin, money rules) | `:core:model` |
| `:core:data` | Room, repositories, settings, backup, bill OCR and photos, sync, network guard | `:core:domain` |
| `:core:ui` | theme, shared components, navigation routes | `:core:domain` |
| `:feature:<area>` | one screen area each: entry, transactions, bills, reports, budgets, accounts, categories, recurring, settings, family, history, home | `:core:*` only, never another feature |
| `:app` | `MainActivity`, navigation graph, Hilt application, wiring | everything |

Rules:
- **New code goes now in the package that becomes its module** (`ui/<area>` for a screen area, `ui/common` for anything two areas share) and never imports another area's package. `GuardrailTest` checks this from 0.4.0; today's imports between areas are listed there with their planned fix and may only shrink.
- Package names never change when code moves, so Room tables, backup files, R8 rules and Hilt bindings stay the same.
- Each step is its own process commit and must leave the app exactly as it was: the same tests pass (count not lower), schema JSON identical, release smoke test passes, merged manifest identical, APK size and cold start within the gate 8 limits.
- **Step 1 is done in 0.4.0:** the `GuardrailTest` package check (12 allowed imports), the `build-logic/` included build and `:core:model` exist.
- **Steps 2 to 4 are done in 0.6.0:** `:core:domain`, `:core:ui` and `:core:data` exist. The Hilt modules stay in `:app` (`di/AppModule.kt`); the `ApplicationScope` and `IoDispatcher` qualifiers are in `:core:data`.
- A step in every release (owner, 2026-12-03): 0.4.0 package rule and check, shared build setup and `:core:model`, then `:core:domain` (step 1 moved from 0.3.1, owner 2026-12-05); 0.6.0 `:core:ui` and `:core:data`; from 0.8.0 every new screen is a feature module and every release moves at least one existing area, starting with the areas it changes; before 1.0 `:app` is a shell.

## Key decisions

Product, money and code decisions with what was not chosen and their consequences are in [DECISIONS.md](DECISIONS.md); this table lists the implementation choices.

| Decision | Reason |
|---|---|
| Money as `Long` hundredths | Exact arithmetic. See [ACCOUNTING_RULES.md](ACCOUNTING_RULES.md). |
| Transfer = one row with `accountId` and `toAccountId` | Both sides are a single logical operation and can't get out of step. |
| Calculations in Kotlin (`FinanceRules`), not SQL aggregates | One rule set, shared by every screen and unit-testable. Household data (thousands to tens of thousands of rows) easily fits in memory. If data grows a lot, add SQL aggregation behind the same API. |
| Floating local date-time | Transactions never jump between months when the time zone changes. |
| Foreign keys with `RESTRICT` | An account or category with history can't be deleted, only archived or deactivated. |
| Preferences in DataStore, not Room | Small key-value settings, needed before any database work. |
| No INTERNET permission, cloud backup disabled | Financial data can't leave the device except through a file export or a plain-text bug report the user shares. The shipped manifest has no `INTERNET` permission (removed with `tools:node="remove"`). Network code for family sync (`data/sync`, `domain/sync`) is present but disabled: it sits behind `NetworkGuard` and `FeatureFlags.FAMILY_SHARING = false`. |
| Reminders with an inexact alarm (`setAndAllowWhileIdle`) | No new library and no exact-alarm permission; a reminder can come later than its time. The app's manifest declares two permissions, `POST_NOTIFICATIONS` (asked when Remind me is first turned on) and `RECEIVE_BOOT_COMPLETED` (to set the alarm again after a restart). |
| Amount sums parsed in `domain/money/AmountExpression` | No script engine or library; `AmountField` in `ui/common` shows the result and the key row, and the ViewModel and repository validate again. |
| Default account kept in DataStore, per space | `SettingsRepository` implements `DefaultAccountStore`; no schema change, not in backups. |
| Bug reports stored as files (`BugReportStore`) | App-private storage, no database change; shared only as plain text through the Android share sheet. |
| Hilt | About 10 injectable classes with a shared database and clock. Hilt removes hand-written factories and ViewModel wiring. |
| App-wide `UserMessages` snackbar bus | Lets a screen that closes (for example, after a delete) show "Deleted · Undo" on the screen below it. |
| `Clock` injected | Repository timestamps are deterministic in tests. |
| Bill OCR with ML Kit's **bundled** Latin model | Runs on the device with no model download. ML Kit merges `INTERNET`, `ACCESS_NETWORK_STATE` and a usage-statistics uploader (`TransportBackendDiscovery`) into the manifest; all three are removed with `tools:node="remove"` in `AndroidManifest.xml`. Verified in the merged release manifest and on an emulator. |
| Camera through `ACTION_IMAGE_CAPTURE`, gallery through the photo picker | No CAMERA or storage permission. The camera writes to a FileProvider URI in the cache; the photo is then re-encoded (upright, ≤ 2400 px, JPEG, no EXIF) into `files/bills/`. |
| Parsing in pure Kotlin (`ReceiptParser`) | OCR output differs per receipt; keeping the heuristics out of Android code makes them unit-testable with synthetic OCR lines. |
| One expense per category per bill | Keeps the transaction list readable while the bill keeps line-level detail. |

## Database schema (Room v8)

Exported schemas: [`core/data/schemas/com.homebudget.app.data.db.AppDatabase/`](../core/data/schemas) (`1.json` to `8.json`). Commit them. Migrations: `MIGRATION_1_2` to `MIGRATION_7_8`, all in `AppDatabase.MIGRATIONS`.

Tables added after v2 (columns: see the exported `8.json`). The table below is the v2 core and is not the full v8 list.

| Version | Tables added |
|---|---|
| v3 | `recurring_rules` |
| v4 | `entity_versions`, `month_locks`, `members`, `sync_state` |
| v5 | `family_people`, `family_tags`, `family_tag_members`, `transaction_members`, `investment_values` |
| v6 | `expense_lines` |
| v7 | `recurring_rule_versions`, `recurring_cycles`, `recurring_pauses`, `recurring_rule_members` |
| v8 | `inventory_items`, `stock_use`, `item_aliases`, `not_stock_names`, `stock_events`, `shopping_items`, `payment_methods`, `payment_method_accounts`, `purposes`, `reminder_occurrences`, `vouchers`, `reward_programs` |

v8 also adds columns, among them `categories.track_stock`, `accounts.expires_on`, and `payment_method_id` and
`purpose_id` on `transactions` and `bills`. The payment method, purpose, voucher and reward program tables have
screens. The stock and shopping list tables are used when an expense or
bill is saved and by the screens in `ui/stock` and `ui/shopping`. The expense form and bill review share the stock part of a
line (`LineStockForm`, `LineStockSheetPart`) and the take-off question (`TakeOffQuestion`) in `ui/common`. `StockRepository` and `ShoppingRepository` are in `:core:domain`, their
Room versions in `:core:data`. `PurchaseStockSteps` links lines and updates the list in the same database
transaction as the save.

| Table | Columns | Constraints and indexes |
|---|---|---|
| `accounts` | id PK, name, type (TEXT enum), opening_balance INT, include_in_total, archived, sort_order, created_at, updated_at | — |
| `categories` | id PK, name, kind (INCOME/EXPENSE), icon_key, color_argb, sort_order, active, created_at, updated_at, parent_id FK nullable (v2: main group of a group) | index (kind, sort_order), index parent_id; parent FK RESTRICT |
| `transactions` | id PK, type, amount INT (>0), account_id FK, to_account_id FK nullable, category_id FK nullable, is_refund, occurred_at INT (floating epoch seconds), note, payee, created_at, updated_at, bill_id FK nullable (v2) | FKs RESTRICT (bill_id: SET NULL); indexes on account_id, to_account_id, category_id, occurred_at, bill_id |
| `bills` (v2) | id PK, merchant, bill_date INT (floating), total INT nullable, account_id FK nullable, image_file (file name in files/bills), ocr_text, status (DRAFT/POSTED), created_at, updated_at | account FK RESTRICT; indexes account_id, bill_date |
| `bill_items` (v2) | id PK, bill_id FK, position, description, amount INT, category_id FK nullable, included | bill FK CASCADE, category FK RESTRICT |
| `item_rules` (v2) | key PK (normalised item name), category_id FK, use_count, updated_at | category FK CASCADE |
| `budgets` | id PK, month INT (yyyyMM), category_id FK nullable (null = overall), limit_amount INT | FK CASCADE; index (month, category_id) |

Default data (14 expense main groups, 10 groups inside Groceries, 6 income categories and a "Cash"
account) is inserted by `SeedDefaultsCallback` when the database is first created. "Clear all data"
restores the same defaults. `MIGRATION_1_2` adds the 10 grocery groups for existing users if they still
have an expense category named "Groceries".

## Schema migrations

1. Change the entities and bump `AppDatabase.VERSION`.
2. Write `MIGRATION_<old>_<new>` with explicit SQL and add it to `AppDatabase.MIGRATIONS`.
3. Build. The Room Gradle plugin exports the new schema JSON to `core/data/schemas/`. Commit it.
4. Extend `MigrationTest` (in androidTest) to create the old version, insert representative rows,
   migrate, and check that the data, and account balances in particular, are unchanged.

Destructive fallback migration is **not** enabled. Losing financial data on an upgrade is never
acceptable, so a missing migration crashes in testing rather than silently wiping data.

The backup file format has its own `formatVersion`, separate from the Room version. Newer backup files
are rejected with a clear message.

## Backup and restore

- **Export**: `BackupRepository.createSnapshot()` reads every table in one database transaction and
  produces a compressed `.zip` file holding the JSON (`BackupCodec`). It's written through `BackupStorage`. The Storage Access Framework
  "Create document" picker means no storage permission is needed.
- **Size limits** (`BackupCodec`): 50 MB for the file and 200 MB for the JSON inside it, on export and import.
  Above 80% of either limit, the export message says how near it is.
- **Import**: read the file, decode it, run `BackupValidator` (ids, enums, amounts,
  references, transfer and refund rules, category kinds, dates, currency), and show a confirmation with
  counts. Only then does `restore()` **replace** all data in a single database transaction. If anything
  fails, the transaction rolls back. Because restore replaces rather than merges, importing the same file
  twice can't create duplicates. The restored currency is a setting, so the same transaction also saves a
  note of it in `sync_state`; the currency is set right after the commit, or at the next start if the app
  closed in between.
- **Current format version is 11** (`BackupFile.CURRENT_FORMAT_VERSION`): 3 recurring rules, 4 staged inventory and proposals, 5 history, 6 expense family attribution, 7 investment values, 8 changing recurring amounts, 9 expense lines and more bill details, 10 card fields and repeating rule versions, cycles, pauses and people, 11 ZIP file with household stock, shopping list, payment methods, purposes, reminder records, gift and reloadable card expiry dates, vouchers, reward programs, each category's stock switch (`trackStock`) and the Household stock switch. Formats 1 to 10 (plain JSON) still restore; a newer file is refused. The default account and saved bug reports are not in backups.
- **Format version 2** adds `parentId` on categories, `billId` on transactions, and `bills`,
  `billItems` and `itemRules`. Version 1 files still restore (the new fields default to empty).
  **Bill photos are not in the backup file.** After a restore, a bill keeps its photo only if that file
  still exists on the device; photos not referenced by any restored bill are deleted.
- **Future cloud backup**: implement `BackupStorage` (for example, a Google Drive provider) and bind it
  in `BindingsModule`, or add a provider selector. Serialization, validation and restore stay unchanged.
  Cloud backup would need the INTERNET permission and an update to the privacy policy and Data safety
  form.

## Testing strategy

| Layer | Test type | Runs on |
|---|---|---|
| `domain` | Plain JUnit (for example `FinanceRulesTest`, `MoneyTest`, `TransactionValidatorTest`, `BackupValidationTest`, `ReceiptParserTest`, `CategorySuggesterTest`, `BillSplitTest`) | JVM |
| `data` | Room in-memory with Robolectric (`RepositoryTest`, `BillRepositoryTest` with a fake recognizer) | JVM |
| `ui` | Compose UI test of the stateless form with Robolectric (`EditTransactionFormTest`) | JVM |
| Migrations, OCR, end-to-end | `MigrationTest` (schema versions 1 to 8), `OnDeviceOcrTest` (real ML Kit on a rendered receipt), `AppSmokeTest` (androidTest) | Device or emulator only |
