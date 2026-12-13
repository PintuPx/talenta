# Contributing

Thanks for helping. Keep changes small and focused.

Please follow our [Code of Conduct](CODE_OF_CONDUCT.md) in all project spaces.

## Before you push
Install the guardrail hooks once per clone: `git config core.hooksPath scripts/git-hooks`. They block commits and pushes that contain secrets, keystores, private notes, personal emails or phone numbers, commits without a GitHub noreply email, and code that fails the unit tests. They also block personal or machine data: real names, home-folder paths with a user name, computer names, IP and MAC addresses, and photos with metadata (`scripts/pii-check.sh`). CI runs the same check on every push and pull request. None of these checks can be switched off; do not bypass them with `--no-verify`.

## Release plan and what to work on
The plan lives in [docs/FEATURES.md → Release plan](docs/FEATURES.md#release-plan). Version numbers, upgrade guarantees and deprecation follow [docs/VERSIONING.md](docs/VERSIONING.md). Every planned item has a **priority** (P0 blocking, P1 must, P2 should, P3 could, P4 nice to have) and a **target release**. **P0 (owner, 2026-12-02 and 2026-12-06)** is for a critical security issue, a critical bug that blocks the user, a money-integrity defect (wrong balances, totals or reports, an amount counted twice, a transfer counted as income or expense, corrupted or lost records, an unsafe migration), a feature a new release removed or replaced, or a workflow the user can't do because a feature is missing. When a P0 is raised, the release in progress is wrapped up and shipped first, then the P0 is built; if that release can't ship, the P0 is released from `main` as a hotfix and the release branch is rebased onto it. Version numbers follow the content: a P0 fix is the next patch after the last shipped version, a P0 feature the next minor. A P0 is never moved to a later release, is built first, and is never replaced by a workaround.

| Release | Focus |
|---|---|
| **0.2.1** | Hardening (fixes only), no database change: Android 9-10 Private mode, pre-push hook, real-phone check, CI |
| **0.3.0** | Faster entry: calculations in amount fields, category panel with icons and typing, rearrange categories, default account, repeat every 2 months, in-app bug report with share; no database change |
| **0.3.1** | Fixes: category panel steps, Save under the required fields, search boxes keep every letter, day totals in Transactions, family members made active or inactive, month close asks first; no database change |
| **0.4.0** | Add items to a new expense: one expense with item lines (a blocking item); quantity and price per unit; Missed item check; expense screen layout with a bottom action bar; receipt number on bills; Keep for warranty (lock); expenses from a scanned bill changed only through the bill; Duplicate confirmation; one database change; module step 1 |
| **0.4.1** | Fixes, with a database update for member order and people on repeating entries; module steps 2 and 3 |
| **0.4.2** | Fixes only, no database change; module step 4 |
| **0.5.0** | Empty (the release after the one in progress stays empty) |
| **0.6.0** | Everyday entry and editing bills: drafts and planned entries with Review later, repeating "Ask me first", bill discount and extra charges, kept bills' photos in the backup, move between private and shared; one database change |
| **0.7.0** | Settings in History, fixed Add button, group by shop, month close review, link an expense to a tag, stock items with Track stock, quantities read from bill photos and price per base quantity; one database change |
| **0.8.0** | Money planning: prepaid card with reloads you confirm, expense and income forecast, mode badge, shop page, What's new, encrypted backup, choose Home cards, accessibility and code style checks in tests; no database change |
| **0.9.0** | Family sharing: encrypted local Wi-Fi sync, roles, Admin approval with swipe and an approval limit; "No income recorded" instead of a loss |
| **0.10.0** | Optional encrypted Google Drive sync, inventory requests, buying list, purchase suggestions, delete bill photo after approval, app lock |
| **0.11.0** | Money tools: fuel mileage, money lent and borrowed, account types (built-in, fixed deposit, loan and your own), card statement and due day, calculations and calculator, balance correction, bill tax and totals check, reminders |
| **0.12.0** | Payments and item names: share a payment, payee-to-shop mapping, duplicate check, pay a bill in parts, item names |
| **0.13.0** | Organise and tidy (offline): archive old years, place, price checks, feature suggestions, number and date format, category list export |
| **0.14.0** | People on entries: default All with recent chips, people on transfers, unequal split, @name in notes, default per category, who paid and settling up, people on bill and expense lines; category icon with an emoji or your own picture; one database change |
| **0.15.0** | Performance: test data and benchmarks, baseline profile, totals and lists read only what they show, smoother lists; no database change |
| **0.16.0** | Fast search with a full-text index; bill pages and photos on entries; one database change |
| **0.17.0** | Budget periods, warning levels, carry forward and comparison; savings goals; one database change |

How work is ordered:
- **P0 first, then features (owner, 2026-12-06).** A feature release (0.x.0) carries features and improvements, plus the bugs in the code they change. Other bugs go in patches (0.x.y): P1 and P2 first, P3 and P4 when there is room. Security issues are handled privately, fixed in the earliest release, and never appear in the plan, issues, pull requests, commit messages or release notes. Bugs are marked `Bug:` in the plan, with whether the cause is confirmed, suspected or unknown.
- **Fixing a bug while you're in the code (owner, 2026-12-06).** If your change touches code where an open bug can be fixed without major rework (no database change, no new screen, no redesign) and a focused test proves it, fix it in the same commit, add one line to the commit body, `Also fixes: <issue> - <fix>`, and mark the bug's plan row as fixed with your item.
- Within a type, P1 before P2 before P3 before P4. A release is not cut while a P1 targeted at it is unfinished.
- Pick an item from the **next** release when you can. Changing an item's priority or target needs the maintainer's OK, so ask in an issue first.
- Found a security problem? Don't open a public issue, and don't describe it in a pull request or commit message; report it privately as described in [SECURITY.md](SECURITY.md).

## Branches
- `main` is protected: no direct pushes, changes arrive only by pull request.
- Work happens on the release branch `release/<version>` (for example `release/0.2.1`), created from `main`. Open your pull request **against the release branch** for the release your change targets, not against `main`.
- When a release ships, its branch is merged into `main` with **Rebase and merge** (never squash) and tagged, so `main` keeps the history of each change.
- **One commit per item.** Each bug fix is one commit, and each feature or improvement is one commit, with its code, tests and its own FEATURES row and CHANGELOG line. Planning docs from a discussion go in their own commit, with a subject starting `Feature discussion:` or `Bug discussion:`. Keep them apart: bug planning only in a bug discussion commit, feature planning only in a feature discussion commit. Process changes (scripts, CI, hooks, rules) can go together in one commit, with a subject starting `Process work:`. Don't bundle a whole release into one commit. The one exception to one commit per item is a bug fixed in code the change already touches (see "Fixing a bug while you're in the code").

## Ground rules
- **Privacy first.** No analytics, ads or crash-reporting SDKs. Never log amounts, payees, notes or bill text. The app has no network access today. From 0.9.0, the only planned network use is the household's own encrypted family sync (local Wi-Fi, or Google Drive if the user turns it on) and Google sign-in; nothing else.
- **Money is `Long` minor units.** No floating point in money math. All totals go through `FinanceRules` ([docs/ACCOUNTING_RULES.md](docs/ACCOUNTING_RULES.md)).
- **Three transaction types (owner, 2026-12-06).** Income, Expense and Transfer are the only top-level transaction types. A new money feature is a kind of one of them (as a refund is a kind of expense), never a fourth type; changing how a type counts needs an ACCOUNTING_RULES update.
- **Database changes** need a version bump, an exported schema (`app/schemas`), an explicit `Migration` and a `MigrationTest`. Destructive migrations are not accepted.
- **Proper fixes only.** Fix and build things the proper way, not with workarounds. Don't overload an existing field, store one kind of record as another, or hide a symptom to avoid a schema change, a backup format bump or the release size limit. If the proper design costs more, say so in the plan or pull request.
- **A patch may restore behaviour a release changed.** If a release changed how something works and the old way is wanted back, restoring it counts as a fix and can go in a patch. Mark it `Bug:` and name the release that changed it. Patch limits still apply: no new permission or dependency, and a database or backup format change only when the fix needs it (see below).
- **A patch may change the database only to fix a bug (owner, 2026-12-02).** When a bug's proper fix needs a schema or backup format change, the patch may carry it: an explicit `Migration` with a `MigrationTest` and the exported schema, a backup format bump that keeps older backups restorable, and no table or field for a new feature. The patch heading names the new schema and backup versions, and later releases renumber.
- **Patch order and the empty patch (owner, 2026-12-02).** The first patch after a minor (0.x.1) ships with few changes: only fixes already built, plus P1 and security fixes. Its other fixes go in 0.x.2. 0.x.3 stays empty and is planned only after 0.x.2 ships, when 0.x.4's fixes move into it and 0.x.4 becomes the empty one. A new bug that is not P1 or security goes in the first patch after the empty one; P1 and security fixes always go in the earliest patch.
- **Patches stay small.** A patch is planned around its P1 and P2 bugs; P3 and P4 bugs join when there is room, or on their own when no P1 or P2 is open. A patch holds at most 25 fixes (process work such as CI doesn't count) and no large fix (about a week of work or a new screen; that goes in the next minor). P1 fixes go first; what doesn't fit moves to the next patch (0.3.1, then 0.3.2), lowest priority first. Bugs that one change fixes (same cause, or the same fix in the same code) are planned as one fix, one commit, and counted once; bugs that only share a screen stay separate. When you report a bug, first check the open bugs in every release: if one change fixes it together with an open bug, add it to that bug; if an open bug changes the same code in another release, say so, so both can be planned in one release; and plan the fix the way any later planned rule needs, so it isn't redone. A patch holds at most one P4 (nice to have) fix; others move to the next patch.
- **UI approval before code.** Any change to what a screen looks like (new feature, improvement, or a bug fix that changes a layout) starts with a mockup that uses made-up data, approved by the owner before implementation. Then, during coding, whenever the real screen can be built before its logic (always for large items: a new screen or subsystem, a schema change, or about a week of work), it is built first with made-up data and approved from screenshots before storage and logic are built. Mockups and sample-data screens are never committed to the app.
- **Every planned item is a small spec (owner, 2026-12-03).** A plan row for a feature, an improvement or a bug fix that changes behaviour says: why; what changes (the flow, and the loading, empty, error and, where it applies, offline states); rules and validation; storage (schema and backup versions, or "no schema change"); privacy and permissions; accessibility (TalkBack labels, never colour alone, largest font); edge cases; **Acceptance:** numbered checks; **Tests:** the tests it needs; and its size. A small bug row needs only the fix, storage and tests.
- **Plan rows point to their tests (owner, 2026-12-03).** When an item is built, its commit replaces the planned **Tests:** text in its row with the real test classes, so every shipped row names the tests that prove it. Rows shipped before 2026-12-03 get their test classes when they are next changed.
- **Forms survive rotation and process death (owner, 2026-12-03).** A screen where you type or pick values keeps them when the phone rotates or Android stops the app in the background, with a test that recreates the screen (`StateRestorationTester`) or its ViewModel (`SavedStateHandle`).
- **Check outside facts (owner, 2026-12-03).** Library versions, API behaviour and Android or Google Play rules are checked in the official documentation or release notes before relying on them; name the source in the plan row or pull request.
- **Review findings (owner, 2026-12-03).** Every finding from a review, by a person or a coding assistant, names the code or behaviour it affects, the reasoning, and a severity on the same scale as plan priorities: **P0** confirmed or highly likely money data corruption, irreversible data loss, serious security exposure or a release-blocking failure; **P1** wrong money calculation, broken core workflow, unsafe migration or material security weakness; **P2** limited-impact defect, important missing test, accessibility or privacy problem; **P3** minor defect; **P4** nice to have. P0 and P1 are fixed before the change is accepted; P2 is fixed, or assessed with a written reason, before release; P3 and P4 may wait with a reason. Confirmed defects, possible risks and style preferences are reported apart. Never downgrade a finding, or weaken, skip or delete a test, to get a green build; a finding that can't be reproduced is recorded with what was tried, not marked fixed. Security findings are reported privately (SECURITY.md).
- **Where new code goes (owner, 2026-12-03).** The app is moving to core and feature modules step by step ([docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) "Module plan"). Put new code in the package that becomes its module: a screen area in its own `ui/<area>` package, anything two areas share in `ui/common`, money rules in `domain/`. Never import another screen area's package; `GuardrailTest` checks it.
- **Recorded design choices.** [docs/DECISIONS.md](docs/DECISIONS.md) lists the choices that shape the app (owner, 2026-12-03). Changing one needs the maintainer's OK and a new entry that replaces the old one.
- **New dependencies:** check the license first and add it to [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
- **Locked and verified dependencies (owner, 2026-12-03).** Every dependency version is locked (`*.lockfile`) and every downloaded file's SHA-256 is checked against `gradle/verification-metadata.xml`, so the build fails if a library changes. After adding or upgrading a dependency (including a Dependabot proposal), refresh both with `./gradlew --write-locks --write-verification-metadata sha256 :app:dependencies buildEnvironment :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest :app:lintDebug :app:assembleDebugAndroidTest`, and check in the diff that only the expected libraries changed. Run the refresh with an empty Gradle cache (a separate `GRADLE_USER_HOME`), or metadata files already in your cache are left out. `aapt2` ships one jar per operating system and the refresh records only your own, so after an Android Gradle Plugin upgrade add the `linux`, `osx` and `windows` jar checksums from Google's Maven repository (CI runs on Linux). Never turn verification off or use lenient mode to get a build through.
- **No secrets** in commits (keystores, passwords, API keys).

These rules are also enforced by `GuardrailTest`. If it fails, read its message: it says what to update.

## Before opening a pull request
```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```
**Done rule (same for people and every coding assistant):** work is done only after `gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` has passed on the final code, and the report gives the real numbers (tests run and failed, lint issues). If it could not be run, report "not done: build and tests not run". There is no no-test mode.
- Add tests for new logic: pure JVM for `domain/`, Robolectric for repositories, Compose UI tests for screens.
- Update [docs/FEATURES.md](docs/FEATURES.md) if behaviour changes.
- Describe what you changed and how you tested it.
- Releases follow [docs/RELEASE_CHECKLIST.md](docs/RELEASE_CHECKLIST.md).

## Reporting bugs
Open an issue with steps to reproduce, expected vs actual behaviour, and the Android version. **Don't include real financial data or bill photos.** For security issues, see [SECURITY.md](SECURITY.md).

## License of contributions

By submitting a contribution you agree that it is licensed under the [Apache License 2.0](LICENSE), as described in section 5 of that license.
