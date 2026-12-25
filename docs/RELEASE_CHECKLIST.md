# Release checklist

Every release, patches included, goes through these steps in order. Stop at the first failure and fix it; never mark a step done unless it was run for this release. Store steps (Play Console forms, listing) are in [RELEASE.md](RELEASE.md); version numbers follow [VERSIONING.md](VERSIONING.md).

No step is skipped. GitHub code-scanning and dependency alerts (gate 4) are reviewed at the start of release preparation, not only before publishing. The final gates, the upgrade test and the performance numbers are taken on the final code and the final signed build; a test run that fails or stops and then passes on a rerun is reported as both runs.

## 0. Bug hunt
- [ ] A read-only review of the areas changed since the last tag (entry, bills, reports and budgets, accounts and lists, backup and settings, family and sync; an area with no change is skipped and listed as such) for crashes, data loss, wrong totals, state lost on rotation or process death, missing validation and screens that slow down as data grows.
- [ ] Each finding is checked in the code and placed in a release by the maintainer. An open P1 bug targeted at this release blocks it.

## 1. Readiness
- [ ] `git status` is clean, or every change is meant for this release.
- [ ] Every Room version has an exported schema, an explicit `Migration` and a passing `MigrationTest`; every backup format bump has a test that restores every older format.
- [ ] No prototype or sample-data screen is reachable; hidden features are confirmed unreachable in the code (routes, Settings rows, `FeatureFlags`), not only in the docs.
- [ ] Every item that changed a screen had an approved mockup before it was built.
- [ ] A fresh install and an upgrade from the last release both keep data.

## 2. Version and notes
- [ ] `gradle.properties`: version code +1 (never reused), version name set.
- [ ] `CHANGELOG.md`: plain language, verified behaviour only; anything not tested on a device is named as such.

## 3. Gates (all must pass)
1. [ ] `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` passes (includes `GuardrailTest`).
2. [ ] `./gradlew :app:connectedDebugAndroidTest` on an emulator or device: the result XML (under `app` and `core/data`) shows tests > 0 and failures = 0.
3. [ ] Privacy and integrity review of every code change since the last tag (only changed code; nothing to review when only docs, tests or CI changed) against the guardrails in [CONTRIBUTING.md](../CONTRIBUTING.md). Findings are handled privately as described in [SECURITY.md](../SECURITY.md). Findings are graded P0 to P4 as in CONTRIBUTING "Review findings".
4. [ ] `THIRD_PARTY_NOTICES.md` covers every dependency added since the last tag; GitHub code-scanning and dependency alerts are reviewed; the lockfiles and `gradle/verification-metadata.xml` changed only for intended dependency changes.
5. [ ] `sh scripts/pii-check.sh` passes on the tree, the commits since the last tag, the signed APK and AAB, the release notes and the tag message; the signing certificate holds no personal data.
6. [ ] Public-repo hygiene: no secrets, personal data, real financial data, AI or scratch files, debug screens or logging in the tree or its history; the release build is minified, not debuggable, `allowBackup` set on purpose, no cleartext traffic.
7. [ ] The maintainer tests a release-candidate build (a signed build that installs as an upgrade over the last release) on a phone and approves every changed screen; any screenshot for the release uses made-up data only.
8. [ ] Performance: no change loads a whole table for an everyday screen; cold start and APK size are measured on an emulator and compared with the last release. A slowdown over 20% or APK growth over 10% blocks unless the maintainer accepts it with a reason.

## 4. Signed build
- [ ] The signing key and its passwords have a copy off the build machine.
- [ ] `./gradlew :app:assembleRelease :app:bundleRelease`; `apksigner verify` passes.
- [ ] The merged release manifest has no `INTERNET` permission, no permission beyond the approved ones (`POST_NOTIFICATIONS` and `RECEIVE_BOOT_COMPLETED` for reminders) and no analytics, ads or crash-reporter components.
- [ ] APK and AAB sizes and SHA-256 recorded; the R8 mapping file kept privately.
- [ ] Smoke test of the release APK on an emulator: start, add an entry, scan a bill, back up and restore, and every feature new in this release.
- [ ] New screens checked at the largest font size, in dark mode and with TalkBack.
- [ ] Upgrade test on a clean emulator: install the previous release, add data, install the new APK over it; every entry and total is kept and both APKs have the same signing certificate.

## 5. Docs
- [ ] `docs/STATUS.md`: a section for this version with the real test counts, lint result, devices used and what is still unverified.
- [ ] `docs/FEATURES.md`: this release's rows moved to the shipped tables with **Released in**, each naming its test classes; **Known issues** lists every open bug that affects this version.
- [ ] Every doc that describes a changed screen, label, setting or rule is checked against the code (`USER_GUIDE.md`, `README.md`, `CONTRIBUTING.md`, `ACCOUNTING_RULES.md`, `ARCHITECTURE.md`, `DECISIONS.md`, `SYNC.md`, `privacy-policy.md`, `RELEASE.md`, `VERSIONING.md`) and the in-app Help texts. A stale doc blocks the release.
- [ ] When the release changes what the app stores: the exported schema (`core/data/schemas`) is compared with the last release's, new and older tables and columns both. The list of stored data on the in-app Privacy page and in `privacy-policy.md` names every kind of record, and the two agree.
- [ ] The release ends with a short review of the time spent, kept with the release records.

## 6. Publish (each step needs the maintainer's OK)
- [ ] Commits and tags use a GitHub noreply email and UTC times.
- [ ] The release branch is pushed and CI passes on that exact commit before the tag and the GitHub release.
- [ ] The GitHub release is created as a draft, the APK uploaded and its digest checked against the local SHA-256, then published as a pre-release with the SHA-256 in the notes.
- [ ] After the release: the release branch is merged into `main` by pull request with **Rebase and merge**.
- [ ] Then export the release's software bill of materials (SPDX) from GitHub's dependency graph (Insights → Dependency graph → Export SBOM), check every library's license against `THIRD_PARTY_NOTICES.md`, and keep it with the release records.

## 7. Verdict
The release ends with one verdict for the exact commit reviewed:
- **GO**: all gates pass, no open P0, P1 or unassessed P2.
- **GO WITH DOCUMENTED ISSUES**: no blocking issue; each accepted issue is listed with the maintainer's OK.
- **NO-GO**: a gate failed, a blocking finding is open, or evidence is missing.

A material change after the verdict needs the affected gates again. Publishing still needs the maintainer's OK.
