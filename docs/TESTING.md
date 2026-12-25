# Testing

Which tests exist, when to run them, and how to pick them. The Done rule is in [CONTRIBUTING.md](../CONTRIBUTING.md#before-opening-a-pull-request); nothing here changes it.

You need JDK 17 (set `JAVA_HOME`, for example to `$HOME/android-toolchain/jdk17`). Run commands from the repository root.

## Test layers

| Layer | Tests are in | Command |
|---|---|---|
| Domain rules (plain JVM) | `core/domain/src/test` | `./gradlew :core:domain:test` |
| Data and repositories | `core/data/src/test` | `./gradlew :core:data:testDebugUnitTest` |
| Shared screen parts | `core/ui/src/test` | `./gradlew :core:ui:testDebugUnitTest` |
| App screens and ViewModels, `GuardrailTest` | `app/src/test` | `./gradlew :app:testDebugUnitTest` (also runs the three above) |
| `MigrationTest` (device test) | `core/data/src/androidTest` | `./gradlew :core:data:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.homebudget.app.MigrationTest` |
| All device tests | `androidTest` folders | `./gradlew :app:connectedDebugAndroidTest` (includes `core:data`) |

- Device tests need an emulator or a device.
- `core/data/src/sharedTest` holds test helpers used by both the data and the app tests.
- To run one class, add `--tests "<full class name>"` to the module's command.

## Which run, when

| When | Run |
|---|---|
| While coding | Tests of the feature: `python scripts/test-feature.py --feature <id> --run` |
| Before joining work with other changes | Changed files and dependent features: `python scripts/test-feature.py --files-from <list> --run` |
| Before a commit | The full Done rule: `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` |
| Storage schema change, before the commit | Also `MigrationTest` |
| Before a release | Also `MigrationTest`, the device tests and every step of [RELEASE_CHECKLIST.md](RELEASE_CHECKLIST.md) |

CI (pull requests and pushes to `main`):

| Job | Runs |
|---|---|
| `build` | `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease` |
| `device-tests` | `:app:connectedDebugAndroidTest` on an API 34 emulator; fails if no test ran |
| `personal-data` | The personal-data check and its own tests |

## Choosing tests with `scripts/test-feature.py`

The script needs Python 3. It reads `scripts/test-map.json`. **A targeted run never replaces the full run, `MigrationTest`, lint or the app build.**

It only prints the commands and reasons unless you add `--run`.

| Option | Effect |
|---|---|
| `--list` | Shows the feature ids and shared parts |
| `--feature <id>` | Tests of a feature; repeat for several |
| `--files <path> ...` | Tests for changed files |
| `--files-from <list.txt>` | Same, one path per line |
| `--level feature` | With `--feature`: leaves out dependent features |
| `--level dependency` | Default: includes dependent features |
| `--level full` | All unit tests |
| `--level release` | All unit tests, lint and app build; no device tests |
| `--run` | Runs the printed commands |
| `--check` | Only checks the map |

### From changed files

Only the files you give are considered, so include changed, deleted and untracked ones. `<base>` is the commit or branch your work started from. In Git Bash or another POSIX shell:

```bash
mkdir -p build
git diff --name-only --no-renames <base> >  build/changed.txt   # changed and deleted
git ls-files --others --exclude-standard >> build/changed.txt   # untracked
python scripts/test-feature.py --files-from build/changed.txt
```

`--feature` alone does not check shared files. Use changed files before joining work.

### When it widens

| Case | Result |
|---|---|
| File not in the map, or a deleted non-test file | All unit tests |
| Folder with no test class of its own | All unit tests |
| Widely shared file (for example build files, app wiring, storage) | All unit tests |
| Storage schema, migration or backup format | All unit tests; prints `REFUSED` for a targeted selection and reminds you of `MigrationTest` |
| More than 1,200 tests selected | All unit tests |
| Command too long | Whole module |
| Test helper changed | All tests of its module (`sharedTest`: data and app) |
| Only `docs/` or `.md` files | `GuardrailTest` only |

`GuardrailTest` always runs first (stage 0). If a stage fails, later stages do not run.

### Reading the end of the output

| Line | Meaning |
|---|---|
| `result` (with `--run`) | Selected, run, passed, failed, skipped, up to date, not run, time |
| `FAIL`, `FEWER TESTS THAN WRITTEN`, `not run` | What needs attention |
| `Modules left out with -x` | Core test tasks that had no selected class |
| `TARGETED`, `FULL UNIT TEST` or `RELEASE` | What kind of selection it was |
| `SELECTION (nothing was run)`, `RUN`, `RUN FAILED` | Whether it ran |
| `Still required before a commit:` | What this run did not cover |

The last line can name device tests and `MigrationTest` as well as the Done rule steps.

| Exit code | Meaning |
|---|---|
| 0 | Passed, or printed only (nothing was tested) |
| 1 | A test or Gradle failed, or a selected class has no result or fewer results than tests |
| 2 | The map or the command line is wrong |

### Limits

- It chooses by the map and by the names that tests use. A test that reaches a file only through another class is found only if the map lists it.
- Dependent features are the ones the map and screen imports name.
- It does not run device tests. It adds lint and the app build only for some changes and for `--level release`.

## Keeping the map right

Every run checks the map first.

| You did | Then |
|---|---|
| Added a test class | Add it to a feature, shared part or `always`; otherwise the script stops with exit code 2 |
| Added a source file | Check that a `source` pattern covers it; otherwise a note is printed and changing it runs all unit tests |
| Renamed or removed a file or test | Fix patterns that no longer match (exit code 2) |
| Added tests listed under `pending` | Move the pattern to `tests` when the script reminds you |

- Test patterns are relative to `com.homebudget.app`: `*` stays in one package; a final `.*` includes subpackages.
- Check the map: `python scripts/test-feature.py --check`
- After changing the script or the map: `python scripts/test-feature-test.py` (does not start Gradle)
- CI does not run these two commands; run them yourself.

## `-x` and the core tests

- `:app:testDebugUnitTest` depends on `:core:domain:test`, `:core:data:testDebugUnitTest` and `:core:ui:testDebugUnitTest`, so it runs all core tests too.
- This is also true with `--tests`: the filter applies to the app tests, not to the core tests.
- `-x <task>` leaves a task out. The script uses it in targeted runs for core tasks with no selected class.
- **Never use `-x` for the Done rule, a release gate or CI.** A run with `-x` is a targeted run.
- The script adds `-Pksp.incremental=false` to its Gradle commands.
