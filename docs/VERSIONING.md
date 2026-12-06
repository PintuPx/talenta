# Versioning, compatibility and deprecation

How Talenta numbers its releases, what each release promises about your data, and how features are retired.

## Version numbers: MAJOR.MINOR.PATCH, plus a build number
| Part | Goes up when | Example |
|---|---|---|
| MAJOR | A change older versions of the app can't handle, or removing something that was deprecated | 1.x → 2.0 |
| MINOR | New features or improvements; add-only format changes; database migrations | 0.2 → 0.3 |
| PATCH | Fixes only: no new feature; a database or backup format change only when a bug's fix needs it (with a migration and older backups still restorable) | 0.2.0 → 0.2.1 |
| Build number (`APP_VERSION_CODE`) | Every release, by 1. Never reused or lowered | 4 → 5 |

- Before 1.0 (0.x), a MINOR release may still contain a breaking change, but only with a migration and a clear note in the changelog.
- From 1.0 the table above is strict.

## Release labels
Each release in the [changelog](../CHANGELOG.md) and on GitHub carries one label:
- **Good to have:** improvements and minor fixes; update when convenient.
- **Must have:** fixes that matter for everyday use; please update.
- **Critical:** fixes that protect your data; update as soon as possible.

The app does not check for updates (it has no internet access), so the label is shown only in the changelog and the GitHub release title.

## Version history
Every release gets a changelog entry with the version and build number, the date, the label, a short "What's new", and sections for New, Changed, Fixed, Deprecated and Removed. An **Upgrade notes** line states the database schema version and the backup format version.

## Upgrading and compatibility
- **Skip-upgrade guarantee:** you can install the newest release directly over any older released version and keep your data, as long as both APKs are signed with the same key. Each APK carries every database migration, and they run one after another (for example 1→2→3→4→5).
- Database migrations only go forward and never delete data. A migration is never removed from the app.
- **Backups:** a newer app restores every backup an older app made, forever. A file that was edited by hand or damaged can still be refused, with a message saying what is wrong. An older app refuses a backup made by a newer one with a clear message and leaves your data unchanged.
- Android can't install an older APK over a newer one without uninstalling it, and uninstalling deletes the app's data. To go back to an older version, export a backup first, then restore it in the version you install (if that version can read it).
- Each release is tested by upgrading from the previous release, and from the last release of the previous MAJOR version.

## Supported versions
- Before 1.0, only the latest release is supported. Fixes, security fixes included, go into the next patch or minor release. Older releases get no fixes.
- To update, install the latest release over the old one. The skip-upgrade guarantee keeps your data.
- The minimum Android version is 8.0 (API 26). Raising it is announced like a deprecation, with a changelog note at least 2 minor releases ahead.
- The support policy from 1.0 is decided before 1.0.
- For security reports, see [SECURITY.md](../SECURITY.md).

## Deprecation
1. **Announce:** the changelog marks the feature or format "Deprecated", names its replacement and the planned removal version. If you use it in the app, the screen says so.
2. **Keep it working:** for at least 2 MINOR releases and at least 90 days, whichever is longer. Old formats stay readable.
3. **Migrate:** an automatic migration (or clear steps) is provided before removal. No data is lost.
4. **Remove:** only in a MAJOR release (or a Critical release when keeping it would put data at risk), listed under "Removed".
5. Old backups stay restorable after a feature is removed: their data is mapped to the nearest current feature or kept read-only.
