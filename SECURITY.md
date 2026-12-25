# Security policy

## Reporting a vulnerability
Please **don't open a public issue** for security problems. Use GitHub's private vulnerability reporting ("Report a vulnerability" on the Security tab) for this repository. Include steps to reproduce and the affected version. You can expect an answer within 14 days.

## Scope and design
- All data is stored locally in the app's private storage. The app has no internet permission.
- The database relies on Android's app sandbox and device encryption. The app does **not** add its own database encryption.
- Backup (compressed .zip) and export (CSV) files are not encrypted; users are warned before exporting.
- Release signing keys are never stored in this repository.
- Screenshots, screen recording and the recents thumbnail are blocked only while Private mode is on.

## Supported versions
Before 1.0 only the latest release gets fixes, security fixes included; they ship in the next patch or minor release. Older releases get no fixes: install the latest over them (the skip-upgrade guarantee in [docs/VERSIONING.md](docs/VERSIONING.md) keeps your data). The policy from 1.0 will be set before 1.0.

## How reports are handled
1. Acknowledged within 14 days.
2. Reproduced and assessed (severity, affected versions).
3. Fixed privately with a regression test.
4. Shipped in a release with neutral release notes.
5. Details are not published (no public advisory or write-up); the reporter is told when the fixed release is out.
6. Affected versions and status are recorded privately.

This is a small volunteer project, so there is no promised fix time beyond the acknowledgement. Dependency and toolchain advisories are watched through GitHub's dependency alerts.
