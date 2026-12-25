# Project status (2026-12-25)

Current release: **0.6.0, GitHub pre-release** (2026-12-25, build 12). Not on Google Play.

## Next
Plan: [FEATURES.md → Release plan](FEATURES.md#release-plan). Work order: P0 items first, then features; other bugs go in patches or with the feature that changes their code (owner, 2026-12-06).
- **0.2.1 released 2026-11-30** (GitHub pre-release, tag `v0.2.1`): bug fixes and hardening; see [CHANGELOG](../CHANGELOG.md).
- **Release size limit (owner, 2026-11-30):** each minor release holds at most 8 improvements and features and at most 2 large ones; bugs and security fixes don't count. 0.3.0 was split and later releases moved up.
- **0.3.0 released 2026-11-30** (GitHub pre-release, tag `v0.3.0`), faster entry and bug report: repeat every 2 months (P1), calculations in amount fields (P1), category panel with icons and typing, Recent and Default order (P1), default account (P2), rearrange categories (P2), in-app bug report with share (P1). No schema change.
- **0.3.1 released 2026-12-06** (GitHub pre-release, tag `v0.3.1`; fixes only, no schema change: schema v5, backup v8; owner 2026-12-05): 9 bug fixes counted, only fixes already built (owner, 2026-12-05: the unbuilt fixes moved to 0.4.1 with the v7 and backup v10 schema bump, modules step 1 moved to 0.4.0): category panel Default steps (restoring 0.3.0's change), Save under the required fields, Transactions search cursor, Reports item search, non-English lines in item prices, day totals, family members shown and made active or inactive, month close confirmation with Undo; process: CI runs once per pull request, CI actions updated.
- **0.4.0 P0 release (owner, 2026-12-02; scope set 2026-12-07; Duplicate confirmation added 2026-12-08):** 8 items, 2 large: Add items on New expense (P0, large): one expense with item lines (item, group, amount, optional quantity) in a new expense lines table, edited on the expense, not a bill (owner, 2026-12-07); quantity on lines (5 × ₹30, typed, with price per unit; small); the bill card with Edit bill, only for expenses from scanned bills (moved from 0.8.0); the Expense screen layout with a bottom action bar showing Save (and Delete) until drafts ship (large, pulled in from 0.8.0); receipt number on bills (pulled in from 0.8.0); the Missed item check on Save and Approve (new, P1); Keep for warranty, a lock against deleting a bill (P3, pulled in from 0.18.0, owner 2026-12-07). One schema bump (v6, backup v9): expense lines, quantity and unit on lines, receipt numbers, the scanned flag and the keep-until date on bills, the system-added line flag. Bills from Bills → Enter manually get no bill card (owner, 2026-12-07). Re-approving a bill updates its expenses in place and keeps a typed note (bug, owner 2026-12-07). The items planned for 0.4.0 earlier moved to 0.8.0 and later releases moved up one. Module step 1 (moved from 0.3.1, owner 2026-12-05); step 2 moved to 0.4.1 (owner, 2026-12-06). Absorbs bug fixes in the code it changes (owner, 2026-12-06): no bill paid from an investment account, ask before leaving add/edit, screen state kept on rotation and when Android closes the app, bill re-approve keeps "For" people (from 0.4.1); bill lines kept on save, share rows of deleted entries, Undo after changing past entries, no inactive group there (from 0.4.2); closed-month check when changing past entries (from 0.11.0). With the layout (owner, 2026-12-07, from 0.4.1): the refund switch, member counts on tag chips and removing the split preview, and the operator row of the amount field in normal mode (its landscape part stays in 0.4.1 as a P2 bug).
- **0.5.0 repeating entries, calendar and credit cards (2026-12-20; owner, 2026-12-13):** 9 items, 4 large (owner exception): the Accounts screen redesign, the credit card setup screen, Record Credit Card Payment, repeating entries with history and confirmation, the repeating calendar screen, move an entry between private and shared, a full-width Add line, Core Help (short explanations on easy-to-misread fields; owner, 2026-12-16), Settings regrouped with Household and money first and App second (owner, 2026-12-16 and 2026-12-17); plus the open bugs that are not a heavy lift or rework (the former 0.4.1, 0.4.2 and 0.4.4 patches are dropped). One schema bump (v7, backup v10). No empty release this round.
- **0.7.0** Financial Overview (owner, 2026-12-25; planned, not built): Home rebuilt to show expenses compared with the same days of last month, money held, investments, card debt, budget, upcoming payments and the top five categories, and "No income recorded" instead of a loss (from 0.11.0); 2 improvements, 1 large, and 2 bugs so far (stock links lost while Household stock is off; the reported missing calendar header icon); no schema or backup change for the improvements; the layout is approved before coding. It also collects plan changes that come up while 0.6.0 is finished (owner, 2026-12-24); the scope of 0.6.0 is frozen except for small changes and changes that would mean rework later (owner, 2026-12-24), and all later releases moved up one number.
- **0.8.0 everyday entry and editing bills** (split by the owner 2026-11-30; Edit expense and bill package joined 2026-12-07, then trimmed the same day): drafts and planned entries and Review later, adding Save draft and Review later to the 0.4.0 action bar (P2), bill discount and extra charges split proportionally across groups (P3), photos of kept bills in the backup, built on the compressed backup format from 0.6.0 (P3, from 0.18.0, owner 2026-12-07); 4 items, 2 large. The Expense screen layout and receipt number moved to 0.4.0, and attach a bill photo from an expense was removed (owner, 2026-12-07: too confusing; photos on expenses stay an option in 0.18.0, to be discussed later). Quantity moved to 0.4.0; group by shop, month close review, link an expense to a tag and stock items moved to 0.9.0 (owner, 2026-12-07). One schema bump (v9, backup v12). Emoji category icons moved to 0.12.0 (then to 0.16.0, owner 2026-12-02) and Settings in History to 0.9.0 (owner, 2026-12-01).
- **0.9.0** settings in History (P2, placed by the owner 2026-12-01) and the fixed Add button on Home (P2, moved from 0.8.0, owner 2026-12-02); group transactions by shop, month close review screen, link an expense to a tag (also on repeating entries), and item prices per base quantity with quantities read from bill photos (moved from 0.8.0, owner 2026-12-07; the stock items themselves moved to 0.6.0, owner 2026-12-22); 6 items, 2 large; one schema bump (v10, backup v13).
- **0.10.0 money planning:** planned and regular reloads you confirm for reloadable cards (P2), expense and income forecast (P2), mode badge and version label (P2), move entries to another category and delete or merge categories (P2), shop page (P3), what's new after an update (P3, from 0.8.0), encrypted backup (P1, from 0.15.0), choose and order Home cards (P3, owner 2026-12-02; the upcoming bills card moved to 0.7.0, owner 2026-12-25); process: automated accessibility checks in tests (P2) and static analysis (P3), owner 2026-12-03. No schema change; backup v14.
- **0.11.0 family sharing over Wi-Fi** (owner decision 2026-11-26): network guard with the Connections screen, family setup, roles, Admin approval, local Wi-Fi sync (6 items, owner 2026-12-02; "No income recorded" moved to 0.7.0, owner 2026-12-25; swipe to approve or reject and an approval limit added 2026-12-02). Local Wi-Fi sync is not built yet. **0.12.0** household requests and opt-in encrypted Drive sync, member requests on the 0.6.0 shopping list, delete bill photo after approval (P2), app lock (P2, off by default; both owner 2026-12-02); one schema bump (v11) for the request and proposal tables (stock items are in 0.6.0, owner 2026-12-22), no backup format change (emoji icons moved to 0.16.0, owner 2026-12-02).
- **0.13.0** money tools (fuel mileage, money lent and borrowed, account types including your own, calculations: keep the typed sum, calculator with Insert result, open the phone's calculator, fixed deposit and loan types, balance correction with a reason, tax on bills with a totals check before saving and tax paid in Reports (owner 2026-12-02); one schema bump (v12, backup v15)), **0.14.0** payments and item names (share a payment with payee-to-shop mapping and duplicate check, pay a bill in parts, item names and varieties), **0.15.0** organise and tidy (archive old years, place, price checks, feature suggestions, number and date format, category list export (P4); owner 2026-12-02); one schema bump (v14, backup v17). **0.16.0** people on entries (owner, 2026-11-30: last release): faster "For" (All selected and recent people chips), people and tags on transfers, split by amount or percent, @name in the note, default "For" per category, who paid and settling up, people on bill and expense lines, category icon with an emoji or your own picture (moved from 0.12.0 and 0.17.0, owner 2026-12-02); one schema bump (v15, backup v18). **0.17.0** performance (owner, 2026-12-02): performance test data, benchmarks and a baseline profile, totals and lists read only what they show, smoother lists; no schema change. **0.18.0** fast search with a full-text index, and bills with several pages, a clearer-photo prompt and photos on any entry (owner, 2026-12-02; Keep for warranty moved to 0.4.0 and 0.8.0, owner 2026-12-07); one schema bump (v16, backup v19). **0.19.0** budgets and goals (owner, 2026-12-02): budget periods, warning levels, carry forward and month comparison, savings goals; one schema bump (v17, backup v20).

## 0.6.0 (2026-12-25, GitHub pre-release)
Version in `gradle.properties`: 0.6.0, version code 12. Schema v8 and backup format v11 (a compressed `.zip` file); older backups restore. Changes: [CHANGELOG](../CHANGELOG.md).

Contains:
- Shopping list with Create expense, household stock and forecasting, and the Household tab (Accounts moved to Settings, Financial setup).
- Reminders for repeating entries with snooze, and the repeating calendar's count badges and status key. Two new permissions: notifications, start after restart.
- Payment methods and expense purposes, with two reports.
- Credit card statement balance and left to pay, "Was due", cycle spending, payment type, the repeated-payment question and repeating card payment suggestions.
- Gift cards, reloadable cards, vouchers and reward points on Accounts.
- Help search and step-by-step articles.
- The fixes planned for 0.5.1 and other bug fixes; module steps 2 to 4.

| Check | Result |
|---|---|
| Unit tests (final code) | 3,898 run, 0 failed (`:core:domain` 784, `:core:data` 1,100, `:core:ui` 117, `:app` 1,897) |
| Lint | 0 errors, 17 warnings, 3 hints |
| Device tests (emulator) | 22 run, 0 failed on the last test build (`MigrationTest` 18, `AppSmokeTest` 3, `OnDeviceOcrTest` 1); GitHub runs them again on the release commit |
| Upgrade test | 0.5.0 to the last test build with made-up data: schema 7 to 8, every row of the 22 existing tables unchanged; repeated on the release APK before publishing |
| Cold start | Measured on the release APK before publishing |
| APK size | 47.4 MB for the last test build (0.5.0: 46.6 MB) |

- **Not checked on a device:** TalkBack, largest font and dark theme on every new screen; Android 8 to 10; long lists; appearance against the layouts.
- **Known issues:** see [FEATURES → Known issues](FEATURES.md#known-issues).

## 0.5.0 (2026-12-20, GitHub pre-release)
Version in `gradle.properties`: 0.5.0, version code 10 (rc1 was code 9). Schema v7 and backup format v10; older backups restore. Changes: [CHANGELOG](../CHANGELOG.md).

| Check | Result |
|---|---|
| Unit tests (final code, 2026-12-20) | 1857 run, 0 failed, 0 errors, 0 skipped; lint 0 errors, 7 warnings, 3 hints. An earlier run on the same code had 3 failures in unrelated tests (a test-isolation error, "Dispatchers.Main is used concurrently") and passed on rerun; this flakiness is not fixed |
| Device tests (emulator, 2026-12-18) | 13 run, 0 failed: 11 migration tests (6 to 7, three of them), smoke, OCR. Not rerun on the final code: schema, migrations and backup are unchanged since that run; only the Help screens, texts and docs changed after it |
| Signed release APK and AAB (code 10) | Built; version 0.5.0 (code 10); same signing certificate as the rc1 build, which matched 0.4.0; permissions: biometric only, no `INTERNET`; APK 46.63 MB (about +0.4% against 0.4.0) |
| Real phone | Owner's local test of rc1 passed (2026-12-18); the final code 10 build and the new Help screens were not phone-tested |
| Performance (emulator, made-up data) | Cold start median about 1.76 s against 1.42 s for 0.3.1 (about +24%, over the 20% limit; measured on rc1 on a different day, no 0.4.0 timing exists); the owner accepted this and moved on (2026-12-21). Numbers in the private baseline note |
| Not run | New-feature walkthrough of the code 10 release APK on an emulator or phone (the owner's rc1 phone test covers the rest); Android 8 to 10 not checked |

- **Tests of the money rules (A1)** live in `FinanceRulesAccountsTest`, not in `FinanceRulesTest`.
- **Owner decisions 2026-12-18:** the card statement shows "Was due <date>" when a card is owed and its previous due date has passed (not built in 0.5.0; moved to 0.6.0, see FEATURES); an Auto repeating entry on an archived account silently stops adding entries (intended).
- **Known issues, not fixed in 0.5.0:** an interrupted restore can switch the currency before the restore finishes; some family-sharing paths (not reachable in this release); Move entry drops unsaved edits; Settings rows lack chevrons; the backup size estimate encodes twice; performance items (`factsFlow`, `cyclesUpTo` loops, `monthEntryCounts`).

## 0.4.0 (2026-12-13, GitHub pre-release)
Version in `gradle.properties`: 0.4.0, version code 8. Schema v6 and backup format v9; older backups restore. Changes: [CHANGELOG](../CHANGELOG.md).

| Check | Result |
|---|---|
| Unit tests, lint, debug build (final code) | 1221 run, 0 failed, 0 skipped; lint 0 errors, 7 warnings, 1 hint |
| Device tests (API 36 emulator) | 10 run, 0 failed. One earlier run had one smoke-test failure (a tap did not register) and passed on rerun |
| Dependency locks and checksums | Refreshed from an empty cache with no change; Linux and macOS `aapt2` 9.5.3 checksums added |
| Signed release APK and AAB | Built; same signing certificate as 0.3.1; no `INTERNET` permission; APK 46.42 MB (+0.3%) |
| Upgrade 0.3.1 → 0.4.0 (published 0.3.1 APK, then the 0.4.0 release APK) | Income, expense, repeating rule, totals, balances and History kept |
| Release APK smoke test | Add items, Missed item, group filter, item search, Item prices, Scan bill and bill card, Keep for warranty, backup and restore, rotation; no crash |
| Screen check | Done by the owner |
| Release reviews | Bug hunt, security (changes; roles and integrity) and performance run 2026-12-13; sync review skipped (no change since v0.3.1). Fixes made after them were not reviewed again, and the final readiness check was skipped (owner) |
| Open code-scanning and Dependabot alerts | **Not checked** for this release |
| Not checked | Camera capture, real phone for the final build, Android 8-10, cold-start time, TalkBack |

## 0.3.1 (2026-12-06, GitHub pre-release)
Version in `gradle.properties`: 0.3.1, version code 7. Schema v5 and backup format v8 unchanged. Only fixes already built ship (owner, 2026-12-05); the rest moved to 0.4.1, 0.4.2 and 0.4.4.

| Check | Result |
|---|---|
| Unit tests, lint, debug build (2026-12-06, final code) | 702 run, 0 failed, 0 skipped; lint 0 errors, 5 warnings, 2 hints; debug APK builds |
| Device tests (API 36 emulator `upgrade36`, 2026-12-06) | 9 run, 0 failed: AppSmokeTest 1, MigrationTest 7, OnDeviceOcrTest 1 |
| Release review agents (changes, sync and network, roles and integrity), bug hunt, performance code check, public-repo check | Run 2026-12-06; findings checked in the code and planned in later releases with the owner's OK; none blocks this release |
| Signed release APK and AAB (2026-12-06) | Built; same signing certificate as 0.3.0; version 0.3.1 (code 7); permissions: biometric only, no `INTERNET`; APK 46.27 MB (+0.04%) |
| Upgrade 0.3.0 → 0.3.1 (published 0.3.0 APK, then the 0.3.1 release APK, `upgrade36`) | Income, expense and a monthly repeating rent added in 0.3.0 kept their entries, balance and rule |
| Release APK smoke test (`upgrade36`) | Add entries, category panel Default steps, Save position, day totals, search, members Make inactive/active, month close with Undo, Scan bill → choose photo → review, backup then restore; largest font and dark mode on the changed screens; no crash |
| Cold start (release APK, `upgrade36`, median of 5) | 1421 ms (first recorded baseline) |
| Not checked on a device | Reports item prices with non-English bill lines and the item search (unit tests only); Android 8-10; real phone |
| CI runs once per commit | To check on the 0.3.1 pull request |

## 0.3.0 (2026-11-30, GitHub pre-release)
Version in `gradle.properties`: 0.3.0, version code 6. Schema v5 and backup format v8 unchanged.

| Check | Result |
|---|---|
| Unit tests, lint, debug build (2026-11-30, final code) | 631 run, 0 failed, 0 skipped; lint 0 issues; debug APK builds |
| Device tests (API 36 emulator `upgrade36`, 2026-11-30) | 9 run, 0 failed: AppSmokeTest 1, MigrationTest 7, OnDeviceOcrTest 1 |
| Release review agents (changes, sync and network, roles and integrity) and public-repo check | Run 2026-11-30; every finding checked in the code and fixed before release |
| Signed release APK and AAB (2026-11-30) | Built; same signing certificate as 0.2.1; version 0.3.0 (code 6); permissions: biometric only, no `INTERNET` |
| Upgrade 0.2.1 → 0.3.0 (release APKs, `upgrade36`) | A monthly repeating expense added in 0.2.1 kept its entry, balance and rule after installing 0.3.0 over it |
| Release APK smoke test (`upgrade36`) | Sum in amount with key row and preview, category panel (Recent, Default, search), Set as default, drag to rearrange, bug report saved and kept after restart; no crash |
| CI runs once per commit | Push run: one run. Pull request run: check on the first 0.3.0 pull request |

## 0.2.1 (released 2026-11-30, GitHub pre-release)
Version in `gradle.properties`: 0.2.1, version code 5. Schema v5 and backup format v8 unchanged.

| Check | Result |
|---|---|
| Unit tests, lint, debug build (2026-11-30, final working tree) | 453 run, 0 failed, 0 skipped; lint 0 issues; debug APK builds |
| Device tests (API 36 emulator `upgrade36`, 2026-11-30) | 9 run, 0 failed: AppSmokeTest 1, MigrationTest 7, OnDeviceOcrTest 1 |
| Release review agents (changes, sync and network, roles and integrity) | Run 2026-11-29, and again on the later fixes 2026-11-30; every finding checked in the code and fixed or recorded |
| Signed release APK and AAB (2026-11-30) | Built; same signing certificate as 0.2.0; version 0.2.1 (code 5); permissions: biometric only, no `INTERNET` |
| Upgrade 0.2.0 → 0.2.1 (release APKs, `upgrade36`, empty data) | Installed over 0.2.0 and started without a crash; new-expense "For" hint and Add members link checked |
| Pre-push hook on a real push | Not run yet |

## 0.2.0

### Verified today (2026-11-25, working tree)
| Check | Result |
|---|---|
| Unit tests (`gradlew testDebugUnitTest`) | 369 run, 0 failed, 0 skipped |
| Lint (`lintDebug`) | 0 issues |
| Builds | debug APK and androidTest APK build |

Device tests (API 36 emulator): 9 run, 0 failed, 0 skipped (AppSmokeTest, 7 MigrationTest incl. v3→v4 and v3→v5 with a repeating rule, OnDeviceOcrTest)


### Data formats
- Database schema **v5**: migrations 1→2→3→4→5, schema JSON 1–5 exported.
- Backup format **v8**. Older formats restore (`BackupFormatRestoreTest` covers v3–v8).

### Fixed today
- Code did not compile (151 errors).
- Schema 4 JSON was missing.
- v3→v4 migration crashed for users with repeating transactions.
- Family shares were not updated after changing past bill groups (backup then failed restore).
- History snapshot crashed when a share's transaction row was missing.
- Repeating transactions stuck after a month close.
- `restore()` did not check the backup format version.
- Investment gain/loss moved into `FinanceRules`.
- History field labels are now sentence case.

### Not verified yet
- Done at release (2026-11-26): release APK signed with the same key as 0.1.2, release smoke test, emulator upgrade 0.1.2 → 0.2.0 keeps data and History is readable.
- Physical device: camera capture, airplane mode, dark mode, large font, TalkBack, real SAF picker for backup (no runtime check of these yet).
- CI workflow on GitHub: ran after release (4 runs, all passed; checked 2026-11-29).

### Known limitations
- Private mode with "Ask for device lock" cannot be turned on on Android 9–10 (fixed for 0.2.1, not yet released or tested on those versions).
- Hidden behind `FeatureFlags`: family sharing, sync, archive, buying list, price checks, changing-amount bills, place, encrypted backup, connections (most are prototype screens with sample data; see FEATURES). Update check was dropped (owner, 2026-12-01). The sync code is present but switched off.
- Backups and CSV files are not encrypted. The database is not encrypted by the app.
- Single currency for the whole app; three-decimal currencies are not supported.
- Restore replaces all data. Bill photos are not in backups.

Feature list: [FEATURES.md](FEATURES.md). Release notes: [CHANGELOG](../CHANGELOG.md).

## Version 0.1.2: verified on the emulator and a real phone
- Unit tests 238 pass (at that release). Lint 0 errors. Release APK built and signed.
- Emulator (release build, API 36): app opens from the launcher; Scan bill → Choose a photo → review (9 lines, merchant and total read); Home shows "Set this month's budget".
- Fixed in 0.1.1: Scan bill crashed in release builds only (code shrinking removed ML Kit parts).
- Real phone: the owner tested 0.1.2 and reported it works, including the Scan bill fix.
- In the code but not used by the app then: roles, inventory, proposals, sync format (`domain/household`, `domain/inventory`, `domain/proposal`, `domain/sync`). Backup format v8 retains reserved fields for inventory and requests.

## Phase 3 (planning and insights)
- **Budgets:** monthly overall and category/group limits; warning at 80%, over at 100% (icon and text); amount per day left; copy from an earlier month; spending without a budget.
- **Reports:** month or year; income, expenses, savings, savings rate, change from previous period; income-vs-expense chart; category drill-down.
- **Item price history:** line chart per item from approved bill lines.
- **CSV export:** text cells that start with = + - @ are shown as text, not formulas; UTF-8 BOM.
- **Repeating transactions:** daily to yearly; added when the app opens; pause/resume; edit or delete.
- Charts use Compose Canvas (no chart library), with TalkBack descriptions and numbers as text.
- `GuardrailTest` fails the build on: network or dangerous permissions, tracking/ads SDKs, Logcat logging, Android imports in `domain/`, floating point in money code, a schema version without exported file/migration/migration test, a new table missing from backup or clear-all, secrets files not git-ignored, a dependency without a license entry.
- Limitations: repeating transactions run only when the app opens; paused rules skip missed dates on resume; no end date for a rule; item prices are line totals, not unit prices.
- Results at that phase: 207 JVM tests passed; 5 emulator tests passed; lint no errors; manual emulator run without crashes.

## Phase 2 (bills)
- Bills: photo from camera app or photo picker (no camera or storage permission); re-saved upright, max 2400 px, JPEG without metadata, in private storage.
- On-device text reading with ML Kit's bundled Latin-script model; nothing is downloaded or uploaded.
- Review page: one card per line (Item, Amount, Group, Main group); edit, exclude, remove, add; "Fill blanks".
- Suggested groups come from learned rules, then a built-in keyword list. Nothing is saved until Approve.
- Split a bill: one expense per group; re-approve replaces them; deleting the bill deletes them.
- Two-level categories (10 default groups under Groceries).
- Bill photos are not in backups. "Clear all data" deletes bills and photos.
- ML Kit's `INTERNET`, `ACCESS_NETWORK_STATE` and usage-statistics uploader are removed from the manifest.
- Limitations: Latin script only; heuristic parsing (handwriting, faded paper, multi-line items need manual fixes); discount/tax rows are not turned into lines automatically; APK grows about 4 MB per CPU architecture for the OCR model.

## Phase 1
Room schema; money as `Long` minor units with INR grouping; `FinanceRules`; transactions (add, edit, delete with Undo, duplicate); search, filters, sorting; accounts; categories; dashboard; settings; SAF backup and restore; privacy page. See [ARCHITECTURE.md](ARCHITECTURE.md).

## Planned
- Family sharing between phones and sync (code present, switched off).
- Buying list and price checks.
- Bill reading for Indian scripts, quantity and unit price, multi-page bills.
- Localization (strings are inline English).
- Final branding (see `BRANDING.md`).
- Release signing, store listing, privacy policy URL, Play Console forms. Google Play beta only after all planned features.
