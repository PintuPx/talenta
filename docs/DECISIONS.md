# Design decisions

Choices that shape the app, why they were made and what they cost, so no one later changes them back without knowing. Changing a recorded decision needs the maintainer's OK; add a new entry that replaces the old one instead of editing it away. How the code is laid out is in [ARCHITECTURE.md](ARCHITECTURE.md); money rules in [ACCOUNTING_RULES.md](ACCOUNTING_RULES.md); sync in [SYNC.md](SYNC.md).

Each entry: **Decision** (owner and date when recorded), **Why**, **Not chosen**, **Consequences**.

## Product
**D1. Offline first, no server, no app accounts**. Why: household finances stay on the household's phones. Not chosen: a cloud backend with user accounts. Consequences: the phone's database is the source of truth; no web access to the data; family sharing (0.11.0) exchanges encrypted files between phones, never through a server of ours.

**D2. Network only for the household's own encrypted sync** (owner, 2026-11-26 and 2026-12-01). Why: privacy. Not chosen: analytics, ads, crash reporters, telemetry or update checks. Consequences: the shipped app has no `INTERNET` permission until family sync ships; then every connection goes through one guard (`NetworkGuard`) and only while family sync is on. The dropped update check stays dropped.

**D3. Local Wi-Fi sync by default, Google Drive sync opt-in** (owner, 2026-11-26). Why: Wi-Fi keeps data inside the home; Drive helps when phones are apart. Not chosen: Drive only. Consequences: two transports behind one `RemoteFolder` interface and one file format; Drive needs Google's restricted-permission review before a Play release with sync.

**D4. The Admin's phone decides** (0.11.0 design). Why: Drive has no locking, and a family has one person who keeps the books. Not chosen: every phone editing shared data and merging. Consequences: one writer per file; Reviewers propose and the Admin approves; roles Admin, Reviewer and Read-only are checked on each phone.

**D5. System pickers instead of permissions**. Why: least privilege. Not chosen: camera and storage permissions. Consequences: camera through `ACTION_IMAGE_CAPTURE`, gallery through the photo picker, files through the system file picker; no dangerous permission in the app.

**D6. Closed months are locked for everyone** (owner, 2026-12-01). Why: a closed month must keep matching what was reviewed. Not chosen: an Admin override. Consequences: only the Admin closes and reopens a month; no write path changes a closed month; Members' changes there wait for approval.

**D7. Bottom tabs Dashboard, Transactions, Reports, Household, Settings** (0.6.0; before that Home and Accounts instead of Dashboard and Household). Why: the everyday tasks, one tap away. Consequences: other screens open from these tabs; Accounts opens from Settings, Financial setup, and from the Dashboard.

## Money
**D8. Money as `Long` hundredths**. Why: exact arithmetic with simple storage and fast sums. Not chosen: `Double` (rounding errors); `BigDecimal` in storage (slower, awkward in Room, no gain at a fixed scale). Consequences: the scale is fixed at 100; input is parsed with `BigDecimal` and more decimals than the currency allows are rejected; the largest amount keeps sums far from overflow.

**D9. One currency per app** (owner, 2026-12-03). Why: a household keeps its books in one currency; one currency makes mixed totals impossible. Not chosen: a currency on each account and entry. Consequences: changing the currency only changes how amounts are shown, never converts them; supporting several currencies later needs a schema change, a backup format bump and a rule for totals across currencies.

**D10. All totals in `FinanceRules`**. Why: one rule set for every screen, unit-testable. Not chosen: totals written separately in each screen or in SQL. Consequences: Home, Reports, budgets and the widget always agree; when data grows, SQL sums may feed `FinanceRules` (planned in 0.17.0), but the rules stay in one place.

**D11. A transfer is one row with both accounts**. Why: both sides are one operation and can't get out of step. Not chosen: two linked rows. Consequences: transfers are never income or expense.

**D12. Floating local date-time**. Why: entries never jump between months when the time zone changes. Not chosen: UTC instants. Consequences: an entry keeps the day and time it was typed with.

**D13. Accounts and categories with history are archived, not deleted**. Why: history must keep its links. Not chosen: cascading deletes. Consequences: foreign keys use `RESTRICT`.

## Code
**D14. One Gradle module with strict package layers** (replaced by D20, owner 2026-12-03). Why: simpler for a small team; `domain/` has no Android imports (checked by `GuardrailTest`). Not chosen: a multi-module build. Consequences: can be split later if build times grow.

**D20. Gradual move to core and feature modules** (owner, 2026-12-03; replaces D14). Why: boundaries the compiler enforces (money rules can't import Android or screens, features can't reach into each other), faster builds and tests as the app grows, smaller and safer changes. Not chosen: staying one module; a big-bang split. Consequences: modules arrive with a step in every release (0.4.0 package rule and check, build setup, core model and core domain; 0.5.1 core ui and core data; from 0.6.0 feature modules), each leaving the app exactly as it was; package names never change, so Room, backups and R8 rules stay the same. Details in [ARCHITECTURE.md](ARCHITECTURE.md) "Module plan".

**D15. Kotlin, Compose with Material 3, MVVM, Hilt, Room, DataStore, Navigation Compose**. Why: the standard Android stack, well supported and testable. Not chosen: Views and XML layouts, hand-written dependency wiring. Consequences: settings live in DataStore (not in backups unless a row says so), records in Room with explicit migrations.

**D16. Bill text read on the phone with ML Kit's bundled model**. Why: no upload and no model download. Not chosen: cloud OCR. Consequences: Latin script only for now; ML Kit's network permissions and usage uploader are removed from the manifest.

**D17. Amount sums parsed by our own small parser** (0.3.0). Why: no script engine or library for `12+30`. Not chosen: a JavaScript or expression library. Consequences: the ViewModel and repository validate the result again.

**D18. Database not encrypted by the app** (owner, 2026-12-03: not now; to review with the app lock in 0.12.0). Why: Android's app sandbox and file-based encryption protect it while the phone is locked; encrypting it adds a native library, app size and slower queries. Not chosen: an encrypted database. Consequences: the app never claims the database is encrypted; exports say when they are not encrypted (an encrypted backup is planned in 0.10.0).

**D19. Screens hidden from screenshots and recents only in Private mode** (owner, 2026-12-03). Why: shared-space screens are often shown or shared within the family and in bug reports; Private mode is where hidden spending lives. Not chosen: always hiding every screen; a separate setting. Consequences: while Private mode is on, the app sets Android's secure-window flag, so screenshots, screen recording and the recents thumbnail show nothing; in the shared space they work normally.
