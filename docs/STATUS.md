# Project status (2026-12-06)

Current: **0.3.1, GitHub pre-release** (tag `v0.3.1`, 2026-12-06). Not on Google Play.

## Next
Plan: [FEATURES.md → Release plan](FEATURES.md#release-plan). Work order: P0 items first, then features; other bugs go in patches or with the feature that changes their code (owner, 2026-12-06).
- **0.2.1 released 2026-11-30** (GitHub pre-release, tag `v0.2.1`): bug fixes and hardening; see [CHANGELOG](../CHANGELOG.md).
- **Release size limit (owner, 2026-11-30):** each minor release holds at most 8 improvements and features and at most 2 large ones; bugs and security fixes don't count. 0.3.0 was split and later releases moved up.
- **0.3.0 released 2026-11-30** (GitHub pre-release, tag `v0.3.0`), faster entry and bug report: repeat every 2 months (P1), calculations in amount fields (P1), category panel with icons and typing, Recent and Default order (P1), default account (P2), rearrange categories (P2), in-app bug report with share (P1). No schema change.
- **0.3.1 released 2026-12-06** (GitHub pre-release, tag `v0.3.1`; fixes only, no schema change: schema v5, backup v8; owner 2026-12-05): 9 bug fixes counted, only fixes already built (owner, 2026-12-05: the unbuilt fixes moved to 0.4.1 with the v6 and backup v9 schema bump, modules step 1 moved to 0.4.0): category panel Default steps (restoring 0.3.0's change), Save under the required fields, Transactions search cursor, Reports item search, non-English lines in item prices, day totals, family members shown and made active or inactive, month close confirmation with Undo; process: CI runs once per pull request, CI actions updated.
- **0.4.0 P0 release (owner, 2026-12-02):** Add items on New expense only (P0): an expense with a bill of many line items, from New expense, reusing bill review; released right after 0.3.1. No schema change. The items planned for 0.4.0 moved to 0.5.0 and later releases moved up one. Module step 1 (moved from 0.3.1, owner 2026-12-05); step 2 moved to 0.4.1 (owner, 2026-12-06). Absorbs nine bug fixes in the code it changes (owner, 2026-12-06): no bill paid from an investment account, ask before leaving add/edit, screen state kept on rotation and when Android closes the app, bill re-approve keeps "For" people (from 0.4.1); bill lines kept on save, share rows of deleted entries, Undo after changing past entries, no inactive group there (from 0.4.2); closed-month check when changing past entries (from 0.8.0).
- **0.4.1 patch (planned, fixes only; one schema bump, v6 and backup v9, for member order and people on repeating entries, moved from 0.3.1, owner 2026-12-05):** the remaining 0.3.x fixes after 0.3.1 under the P0 release flow, 19 bug fixes plus removing the dropped update-check prototype (process work): from 0.3.1 (owner, 2026-12-05): tags in the For section (P1), the Expense members and tags screen (P1), people on repeating entries (P1), long category names shown in full (P1), the amount field's operator row (P1), editing a repeating entry keeps what the editor doesn't show (P1); account type change (no investment type while repeating entries use the account, credit card opening balance kept; grouped, P1), no income/expense switch for a used category (P1), refund switch stays visible and moves to the bottom (with its Save label, TalkBack and bill-expense problems), Scan bill turns a sideways bill photo upright, backup export (size check, cloud-folder errors, no empty file on rotation; one fix), investment value with later transfers, closed month stays closed ("Add to due month"), screens move on after midnight, budget replace warning, version shown as "Version 0.3.0 · build 6" (P4), and smaller fixes (five P3 fixes moved to 0.4.2, owner 2026-12-05 and 2026-12-06). Owner, 2026-12-06: the investment-account bill fix, ask before leaving add/edit, screen state and bill re-approve moved into 0.4.0 (absorbed by Add items); module step 2 moved here from 0.4.0.
- **0.4.2 patch (planned, fixes only, no schema change; owner 2026-12-02):** 13 bug fixes (three from the 0.3.1 release gates, owner 2026-12-06: Home month query, short item names in some scripts, averages through FinanceRules; six from the 0.3.1 release bug hunt, owner 2026-12-06: backup work off the main thread, Budgets unbudgeted totals, opening balance decimals, widget after Back, private repeating catch-up, backup jobs while busy); History (private changes, compact filters, icons; P4, moved from 0.4.1 under the one-P4-per-patch rule); History's empty versions after a deleted repeating rule, the Manage icon, Reports "Invested" and the family filter, backup validation of repeating rules (P3, moved from 0.4.1, owner 2026-12-05 and 2026-12-06). 0.4.3 stays empty.
- **0.4.4 patch (planned, fixes only, no schema change; owner 2026-12-06):** 3 small fixes from the 0.3.1 release bug hunt: empty bug reports, budgets on inactive categories, percent values with extreme amounts (P4).
- **0.5.0 everyday entry** (split by the owner 2026-11-30): bugs first (compressed backup file); move an entry between private and shared (P1), quantity in the amount box with quantities read from bill photos and price per unit (P1, owner 2026-12-01; opening the bill from item prices joined it from 0.7.0, owner 2026-12-02), drafts and planned entries with repeating "Ask me first" (P2), group transactions by shop (P2), month close review screen (P2), link an expense to a tag, also on repeating entries (P2), stock items with item settings, Track stock, unverified items, aliases and price per base quantity (P2, pulled in from 0.9.0 and 0.11.0, owner 2026-12-02; fixed Add button moved to 0.6.0). One schema bump (v7, backup v10). Emoji category icons moved to 0.9.0 (then to 0.13.0, owner 2026-12-02) and Settings in History to 0.6.0 (owner, 2026-12-01).
- **0.6.0** settings in History (P2, placed by the owner 2026-12-01 as an exception to the empty-release rule) and the fixed Add button on Home (P2, moved from 0.5.0, owner 2026-12-02); one schema bump (v8, backup v11). The rest is planned after 0.5.0 ships.
- **0.7.0 money planning:** prepaid card account with reloads you confirm (P2), expense and income forecast (P2), mode badge and version label (P2), move entries to another category and delete or merge categories (P2), shop page (P3), what's new after an update (P3, from 0.5.0), encrypted backup (P1, from 0.12.0), choose and order Home cards with an upcoming bills card (P3, owner 2026-12-02); process: automated accessibility checks in tests (P2) and static analysis (P3), owner 2026-12-03. No schema change; backup v12.
- **0.8.0 family sharing over Wi-Fi** (owner decision 2026-11-26): network guard with the Connections screen, family setup, roles, Admin approval, local Wi-Fi sync, "No income recorded" instead of a loss (7 items, owner 2026-12-02 and 2026-12-06; swipe to approve or reject and an approval limit added 2026-12-02). Local Wi-Fi sync is not built yet. **0.9.0** household requests and opt-in encrypted Drive sync, buying list, purchase suggestions, delete bill photo after approval (P2), app lock (P2, off by default; both owner 2026-12-02); one schema bump (v9) for the request and proposal tables (stock items moved to 0.5.0, owner 2026-12-02), no backup format change (emoji icons moved to 0.13.0, owner 2026-12-02).
- **0.10.0** money tools (fuel mileage, money lent and borrowed, account types including your own, credit card statement and due day, calculations: keep the typed sum, calculator with Insert result, open the phone's calculator, fixed deposit and loan types, balance correction with a reason, tax on bills with a totals check before saving and tax paid in Reports, reminders before bills are due (owner 2026-12-02); one schema bump (v10, backup v13)), **0.11.0** payments and item names (share a payment with payee-to-shop mapping and duplicate check, pay a bill in parts, payment method, item names and varieties), **0.12.0** organise and tidy (archive old years, place, price checks, feature suggestions, number and date format, category list export (P4); owner 2026-12-02); one schema bump (v12, backup v15). **0.13.0** people on entries (owner, 2026-11-30: last release): faster "For" (All selected and recent people chips), people and tags on transfers, split by amount or percent, @name in the note, default "For" per category, who paid and settling up, people on bill lines, category icon with an emoji or your own picture (moved from 0.9.0 and 0.14.0, owner 2026-12-02); one schema bump (v13, backup v16). **0.14.0** performance (owner, 2026-12-02): performance test data, benchmarks and a baseline profile, totals and lists read only what they show, smoother lists; no schema change. **0.15.0** fast search with a full-text index, and bills with several pages, kept for warranty, a clearer-photo prompt and photos on any entry (owner, 2026-12-02); one schema bump (v14, backup v17). **0.16.0** budgets and goals (owner, 2026-12-02): budget periods, warning levels, carry forward and month comparison, savings goals; one schema bump (v15, backup v18).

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
| Real phone | Passed (owner, 2026-11-30): every 0.3.0 item. Android 8-10 not checked |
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
| Real phone | Passed (owner, 2026-11-30, release APK). Android 9-10 not checked |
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
- **CSV export:** formula injection guarded; UTF-8 BOM.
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
