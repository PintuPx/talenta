#!/usr/bin/env python3
"""Chooses and runs the unit tests of features or changed files (map: scripts/test-map.json).

It only prints the commands and the reasons, unless --run is given.
Exit codes: 0 passed or printed; 1 a test failed or a selected class has no result;
2 the map (or the call) is wrong.
Usage (from the repository root):
  python scripts/test-feature.py --feature <id> [--feature <id> ...]
  python scripts/test-feature.py --files <path> [<path> ...]
  python scripts/test-feature.py --files-from <list.txt>
  --level feature|dependency|full|release (default dependency)   --run   --list   --check
Only the given files are considered. List every changed file, deleted and new ones too:
  git diff --name-only --no-renames <base>            (changed and deleted)
  git ls-files --others --exclude-standard            (untracked)
"""
import argparse
import functools
import json
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path
from functools import lru_cache

PACKAGE = "com.homebudget.app."
# module: (Gradle task, test source folder, result folder)
MODULES = {
    "domain": (":core:domain:test", "core/domain/src/test", "core/domain/build/test-results/test"),
    "data": (":core:data:testDebugUnitTest", "core/data/src/test", "core/data/build/test-results/testDebugUnitTest"),
    "ui": (":core:ui:testDebugUnitTest", "core/ui/src/test", "core/ui/build/test-results/testDebugUnitTest"),
    "app": (":app:testDebugUnitTest", "app/src/test", "app/build/test-results/testDebugUnitTest"),
}
DEVICE_DIR = "core/data/src/androidTest"
SHARED_TEST_DIR = "core/data/src/sharedTest"   # compiled into the data and the app tests
FLAG = "-Pksp.incremental=false"
MIGRATION = ("./gradlew :core:data:connectedDebugAndroidTest "
             "-Pandroid.testInstrumentationRunnerArguments.class=" + PACKAGE + "MigrationTest")
MAIN_ROOT = re.compile(r"/src/main/(?:java|kotlin)/com/homebudget/app/")
SKIP_DIRS = {"build", ".gradle", ".kotlin"}
# Screens that import every screen area; they don't make one area depend on another.
APP_WIRING = ("ui/navigation/AppNavigation.kt", "MainActivity.kt")
# A top-level declaration: modifiers, keyword, the rest of the line.
DECLARATION = re.compile(r"(?m)^(?:@[\w.]+(?:\([^)\n]*\))?[ \t]+)*((?:\w+[ \t]+)*)"
                         r"(fun|val|var|object|interface|class|typealias)\b[ \t]*([^\n]*)")
REFERENCE = re.compile(r"\bcom\.homebudget\.app(?:\.\w+)+(\.\*)?")


@lru_cache(maxsize=None)
def pattern_regex(pattern, sep):
    s = re.escape(sep)
    out = re.escape(pattern)
    out = out.replace(r"\*\*" + s, "(?:.*%s)?" % s).replace(r"\*\*/", "(?:.*/)?")
    out = out.replace(r"\*\*", "\0").replace(r"\*", "[^%s]*" % s).replace("\0", ".*")
    return re.compile(out + r"\Z")


@lru_cache(maxsize=None)
def test_regex(pattern):
    """A final .* takes the package with its subpackages."""
    if not pattern.endswith(".*"):
        return pattern_regex(pattern, ".")
    base = pattern[:-2]
    if base == "**":
        return re.compile(r".+\Z")
    if base.endswith(".**"):
        base = base[:-3]
    return re.compile(pattern_regex(base, ".").pattern[:-2] + r"\..+\Z")


def short_name(fqn):
    return fqn[len(PACKAGE):] if fqn.startswith(PACKAGE) else fqn


def short_path(path):
    found = MAIN_ROOT.search(path)
    return path[found.end():] if found else None


def source_match(patterns, path):
    names = [path, short_path(path)]
    return any(pattern_regex(p, "/").match(n) for p in patterns for n in names if n)


def read(path):
    return path.read_text(encoding="utf-8", errors="replace")


def package_of(text):
    found = re.search(r"(?m)^package\s+([\w.]+)", text)
    return found.group(1) if found else ""


def declarations(text):
    """Names of the top-level declarations other files can use (extensions by their own name)."""
    names = set()
    for found in DECLARATION.finditer(text):
        if "private" in found.group(1).split():
            continue
        rest, before = found.group(3), None
        while rest != before:
            before, rest = rest, re.sub(r"<[^<>]*>", "", rest)
        head = re.match(r"\s*([\w.?`]*)", rest).group(1)
        name = head.rstrip(".?").split(".")[-1].strip("`?")
        if name:
            names.add(name)
    return names


class TestFile:
    """What one test or test helper file declares and uses."""

    def __init__(self, path, text):
        self.path = path
        self.package = package_of(text)
        self.declared = declarations(text)
        self.words = set(re.findall(r"\w+", text))
        self.references, self.wildcards = set(), set()
        for found in REFERENCE.finditer(text):
            name = found.group(0)
            if found.group(1):
                name = name[:-2]
                self.wildcards.add(name)
            parts = name.split(".")
            self.references.update(".".join(parts[:i]) for i in range(1, len(parts) + 1))

    def uses(self, package, names):
        if any(f"{package}.{n}" in self.references for n in names):
            return True
        return (package == self.package or package in self.wildcards) and not self.words.isdisjoint(names)

    def sees(self, other):
        """Whether this file can be compiled against the declarations of the other test file."""
        if other.path.startswith(SHARED_TEST_DIR):
            return self.path.startswith(("app/", "core/data/"))
        return self.path.split("/src/")[0] == other.path.split("/src/")[0]


class Project:
    """The test classes and files of the tree, and the map."""

    def __init__(self, root, map_file):
        self.root = root
        self.map = json.loads(read(map_file))
        self.errors, self.reminders, self.warnings = [], [], []
        self.texts = {}
        self.tests = {}       # module -> {full class name: number of tests}
        self.file_tests = {}  # path -> [full class names]
        self.shares = set()   # test files that also declare things other tests can use
        for module, (_, folder, _) in MODULES.items():
            self.tests[module] = self.scan(folder)
        self.tests["device"] = self.scan(DEVICE_DIR)
        self.files = self.walk()
        self.features = self.map["features"]
        self.shared = self.map["shared"]

    def scan(self, folder):
        found = {}
        for path in sorted((self.root / folder).rglob("*")):
            if path.suffix not in (".kt", ".java"):
                continue
            text = re.sub(r"(?m)^\s*(//|\*|/\*).*$", "", read(path))
            if not re.search(r"@Test\b", text):
                continue
            relative = path.relative_to(self.root).as_posix()
            package = re.search(r"(?m)^package\s+([\w.]+)", text)
            prefix = package.group(1) + "." if package else ""
            heads = list(re.finditer(r"(?m)^((?:\w+[ \t]+)*)class[ \t]+(\w+)", text))
            names = {}
            for i, head in enumerate(heads):
                end = heads[i + 1].start() if i + 1 < len(heads) else len(text)
                count = len(re.findall(r"@Test\b", text[head.start():end]))
                if count:
                    if {"abstract", "open"} & set(head.group(1).split()):
                        self.errors.append(f"tests in a base class are not supported: {relative}")
                    names[prefix + head.group(2)] = count
            if not names:
                names[prefix + path.stem] = len(re.findall(r"@Test\b", text))
            found.update(names)
            self.file_tests[relative] = list(names)
            if declarations(text) - {n.split(".")[-1] for n in names}:
                self.shares.add(relative)
        return found

    def walk(self):
        files = [p.name for p in self.root.iterdir() if p.is_file()]
        for top in ("app", "core", "build-logic", "gradle"):
            for folder, dirs, names in os.walk(self.root / top):
                dirs[:] = [d for d in dirs if d not in SKIP_DIRS]
                relative = Path(folder).relative_to(self.root).as_posix()
                files += [f"{relative}/{n}" for n in names]
        return sorted(files)

    def main_files(self):
        return [f for f in self.files if f.startswith(("app/src/main/", "core/")) and "/src/main/" in f]

    @functools.cached_property
    def test_files(self):
        folders = [folder for _, folder, _ in MODULES.values()] + [SHARED_TEST_DIR]
        found = {}
        for folder in folders:
            for path in sorted((self.root / folder).rglob("*.kt")):
                relative = path.relative_to(self.root).as_posix()
                found[relative] = TestFile(relative, read(path))
        return found

    def text(self, relative):
        if relative not in self.texts:
            self.texts[relative] = read(self.root / relative)
        return self.texts[relative]

    def tests_using(self, path):
        """module -> test classes that use a declaration of this main file, also through test helpers."""
        text = self.text(path)
        package, names = package_of(text), declarations(text)
        queue = [f for f in self.test_files.values() if f.uses(package, names)]
        seen, result = {f.path for f in queue}, {}
        while queue:
            user = queue.pop()
            classes = self.file_tests.get(user.path, [])
            for module, (_, folder, _) in MODULES.items():
                if classes and user.path.startswith(folder + "/"):
                    result.setdefault(module, set()).update(classes)
            if classes and user.path not in self.shares:
                continue
            shared = user.declared - {c.split(".")[-1] for c in classes}
            for other in self.test_files.values():
                if other.path not in seen and other.sees(user) and other.uses(user.package, shared):
                    seen.add(other.path)
                    queue.append(other)
        return result

    def matching(self, module, patterns):
        regexes = [test_regex(p) for p in patterns]
        return {n for n in self.tests[module] if any(r.match(short_name(n)) for r in regexes)}

    def entry_tests(self, entry):
        """module -> classes an entry selects."""
        result = {}
        for key in ("tests", "runs", "pending"):
            for module, patterns in entry.get(key, {}).items():
                result.setdefault(module, set()).update(self.matching(module, patterns))
        return result

    def in_part(self, part, path):
        return source_match(part.get("source", []), path) and not source_match(part.get("exclude", []), path)

    def check(self):
        mapped = {m: self.matching(m, self.map.get("always", {}).get(m, [])) for m in self.tests}
        entries = [("feature " + k, v) for k, v in self.features.items()]
        entries += [("shared " + k, v) for k, v in self.shared.items()]
        entries.append(("always", {"tests": self.map.get("always", {})}))
        for label, entry in entries:
            for key in ("tests", "runs", "pending"):
                for module, patterns in entry.get(key, {}).items():
                    if module not in self.tests:
                        self.errors.append(f"{label}: unknown module {module}")
                        continue
                    for pattern in patterns:
                        found = self.matching(module, [pattern])
                        if key == "pending" and found:
                            self.reminders.append(f"{label}: pending {module} {pattern} now matches; move it to tests")
                        elif key != "pending" and not found:
                            self.errors.append(f"{label}: no {module} test class matches {pattern}")
                        if key != "runs":
                            mapped[module] |= found
            for pattern in entry.get("source", []) + entry.get("exclude", []):
                if not any(source_match([pattern], f) for f in self.files):
                    self.errors.append(f"{label}: no file matches {pattern}")
            for other in entry.get("alsoRun", []) + entry.get("features", []):
                if other not in self.features:
                    self.errors.append(f"{label}: unknown feature {other}")
        for pattern in self.map.get("noOwnTests", []):
            if not any(source_match([pattern], f) for f in self.files):
                self.errors.append(f"noOwnTests: no file matches {pattern}")
        for module, classes in self.tests.items():
            for name in sorted(set(classes) - mapped.get(module, set())):
                self.errors.append(f"test class not in the map: {module} {name}")
        for path in self.main_files():
            if not (any(source_match(f.get("source", []), path) for f in self.features.values())
                    or any(self.in_part(p, path) for p in self.shared.values())
                    or source_match(self.map.get("noOwnTests", []), path)):
                self.warnings.append(f"source file not in the map (a change there runs all unit tests): {path}")

    def importers(self, path):
        """Main files of other screen folders that import from this screen's folder."""
        folder = path.rsplit("/", 1)[0]
        package = PACKAGE + short_path(path).rsplit("/", 1)[0].replace("/", ".")
        regex = re.compile(r"(?m)^import " + re.escape(package) + r"\.(\w+|\*)")
        found = []
        for other in self.main_files():
            if not other.endswith(".kt") or other.rsplit("/", 1)[0] == folder or short_path(other) in APP_WIRING:
                continue
            if any(not (self.root / folder / m).is_dir() for m in regex.findall(self.text(other))):
                found.append(other)
        return found


class Selection:
    def __init__(self, project):
        self.project = project
        self.classes = {m: set() for m in MODULES}
        self.reasons, self.full, self.refused = [], [], []
        self.lint = self.migration = False

    def add(self, tests):
        for module, classes in tests.items():
            if module in self.classes:
                self.classes[module] |= classes

    def feature(self, name):
        self.add(self.project.entry_tests(self.project.features[name]))

    def module_all(self, *modules):
        self.add({m: set(self.project.tests[m]) for m in modules})

    def file(self, path):
        project = self.project
        present = (project.root / path).is_file()
        if not present:
            self.reasons.append(f"{path} -> NOT IN THE TREE (deleted, renamed or mistyped?)")
        if "/src/androidTest/" in path:
            self.reasons.append(f"{path} -> device test code: device tests are NOT run by this script")
        if path.startswith(("docs/", ".wip/")) or path.endswith(".md"):
            self.reasons.append(f"{path} -> documents: GuardrailTest only")
            return
        test = re.match(r"(app|core/(domain|data|ui))/src/(test|sharedTest)/", path)
        if test:
            module = test.group(2) or "app"
            if test.group(3) == "sharedTest":
                self.module_all("data", "app")
                self.reasons.append(f"{path} -> shared test helper: all data and app tests")
            elif path in project.file_tests and path not in project.shares:
                self.add({module: set(project.file_tests[path])})
                self.reasons.append(f"{path} -> its own test class")
            else:
                self.module_all(module)
                self.reasons.append(f"{path} -> test helper or removed test: all {module} tests")
            return
        if not present:
            self.full.append(f"{path} is not in the tree, so what used it is unknown")

        features = [n for n, f in project.features.items() if source_match(f.get("source", []), path)]
        parts = [(n, p) for n, p in project.shared.items() if project.in_part(p, path)]
        no_tests = source_match(project.map.get("noOwnTests", []), path)
        if not (features or parts or no_tests):
            self.full.append(f"unknown file: {path}")
            self.reasons.append(f"{path} -> not in the map: all unit tests")
            return

        screen = path.startswith("app/src/main/") and (short_path(path) or "").startswith("ui/")
        others = set()
        for name in features:
            self.feature(name)
            if not screen:
                others.update(project.features[name].get("alsoRun", []))
        if screen:
            for importer in project.importers(path):
                owners = [n for n, f in project.features.items() if source_match(f.get("source", []), importer)]
                others.update(owners)
                known = owners or source_match(project.map.get("noOwnTests", []), importer) \
                    or any(project.in_part(p, importer) for p in project.shared.values())
                if not known:
                    self.full.append(f"{importer} imports {path} and is not in the map")
        others -= set(features)
        for name in sorted(others):
            self.feature(name)
        if present and "/src/main/" in path and path.endswith(".kt"):
            using = project.tests_using(path)
            self.add(using)
            found = sorted(c.split(".")[-1] for classes in using.values() for c in classes)
            if found:
                self.reasons.append(f"{path} -> tests that use this file: {len(found)} classes "
                                    f"({', '.join(found[:4])}{', ...' if len(found) > 4 else ''})")

        text = f"{path} -> {', '.join(features + [n for n, _ in parts]) or 'no test class of its own'}"
        if screen:
            text += f" (screen; also importing: {', '.join(sorted(others))})" if others else " (screen only: no dependent features)"
        elif others:
            text += f" (also: {', '.join(sorted(others))})"
        self.reasons.append(text)

        if no_tests:
            self.full.append(f"{path}: its folder has no test class of its own")
        for name, part in parts:
            self.add(project.entry_tests(part))
            for feature in part.get("features", []):
                self.feature(feature)
            if part["level"] >= 3:
                self.full.append(f"{path}: {part['why']}")
            if part.get("refuse"):
                self.refused.append(f"{path}: {part['why']}")
                self.migration = True
            self.migration = self.migration or part.get("device", False)
            self.lint = self.lint or part.get("lint", False)


def count(project, classes):
    return sum(project.tests[m][n] for m in classes for n in classes[m])


def filters(selected, all_classes):
    """--tests values: a package.* where every class of the package is selected, else class names."""
    values = []
    for name in sorted(selected):
        if any(v.endswith(".*") and name.startswith(v[:-1]) for v in values):
            continue
        parts = name.split(".")
        value = name
        for length in range(len(PACKAGE.split(".")), len(parts)):
            prefix = ".".join(parts[:length]) + "."
            inside = [c for c in all_classes if c.startswith(prefix)]
            if len(inside) > 1 and all(c in selected for c in inside):
                value = prefix + "*"
                break
        values.append(value)
    return values


def task_words(task, values):
    words = [task]
    for value in values:
        words += ["--tests", value]
    return words


def guard_classes(project):
    return project.matching("app", project.map["always"]["app"])


def guard_stage(project):
    words = task_words(MODULES["app"][0], sorted(guard_classes(project)))
    words.insert(1, "--rerun")
    skip = [w for m in ("domain", "data", "ui") for w in ("-x", MODULES[m][0])]
    return {"label": "stage 0", "groups": [words, skip + [FLAG]], "classes": {"app": guard_classes(project)}}


def full_stage(project):
    return {"label": "stage 1", "groups": [[MODULES["app"][0]], [FLAG]],
            "classes": {m: set(project.tests[m]) for m in MODULES}}


def selected_stage(project, classes):
    """The stage after GuardrailTest; None when nothing else is selected."""
    wanted = {m: set(classes[m]) for m in MODULES}
    wanted["app"] -= guard_classes(project)
    whole = set()
    while True:
        groups = []
        for module, (task, _, _) in MODULES.items():
            if wanted[module]:
                every = set(wanted[module]) == set(project.tests[module]) or module in whole
                groups.append(task_words(task, [] if every else filters(wanted[module], project.tests[module])))
        if not groups:
            return None, []
        left_out = []
        if wanted["app"]:
            left_out = [m for m in ("domain", "data", "ui") if not wanted[m]]
        tail = [w for m in left_out for w in ("-x", MODULES[m][0])] + [FLAG]
        groups.append(tail)
        length = len(str(project.root)) + len(" ".join(w for g in groups for w in g))
        narrow = [m for m in MODULES if wanted[m] and m not in whole]
        if length <= project.map["maxCommandLength"] or not narrow:
            break
        largest = max(narrow, key=lambda m: len(" ".join(filters(wanted[m], project.tests[m]))))
        whole.add(largest)
        wanted[largest] = set(project.tests[largest]) - (guard_classes(project) if largest == "app" else set())
    if "app" in whole:
        wanted["app"] = set(project.tests["app"])  # without a filter GuardrailTest runs again
    return {"label": "stage 1", "groups": groups, "classes": {m: c for m, c in wanted.items() if c}}, left_out


def show(stage):
    lines = [" ".join(f'"{w}"' if PACKAGE in w and not w.startswith("-") else w for w in g) for g in stage["groups"]]
    lines[0] = "./gradlew " + lines[0]
    return f"{stage['label']}  " + " \\\n           ".join(lines)


def run_gradle(root, words):
    """Runs Gradle; returns (exit code, output lines)."""
    command = [str(root / "gradlew.bat")] if os.name == "nt" else ["sh", str(root / "gradlew")]
    process = subprocess.Popen(command + words + ["--console=plain"], cwd=root, stdout=subprocess.PIPE,
                               stderr=subprocess.STDOUT, text=True, errors="replace")
    lines = []
    for line in process.stdout:
        print(line, end="", flush=True)
        lines.append(line.rstrip("\n"))
    return process.wait(), lines


def result_of(root, module, name, since):
    """The result file of a class; with `since`, only one written by this run."""
    path = root / MODULES[module][2] / f"TEST-{name}.xml"
    if not path.is_file() or (since is not None and path.stat().st_mtime < since - 1):
        return None
    try:
        suite = ET.parse(path).getroot()
        failed = [f"{c.get('classname')}.{c.get('name')}" for c in suite.iter("testcase")
                  if c.find("failure") is not None or c.find("error") is not None]
        return {"tests": int(suite.get("tests", 0)), "skipped": int(suite.get("skipped", 0)), "failed": failed}
    except (ET.ParseError, ValueError, OSError):
        return {"damaged": True}


def closing(project, stages, full, release, left_out, ran, state):
    """The last lines: what this was, and what is still missing. Never readable as "all passed"."""
    selected = count(project, ran)
    total = sum(sum(project.tests[m].values()) for m in MODULES)
    lint = any(s["label"] == "stage 2" for s in stages)
    missing = ["device tests", "MigrationTest"]
    if not full:
        missing = ["full test run", "MigrationTest", "lint", "app build"]
    elif not lint:
        missing += ["lint", "app build"]
    if release:
        missing.append("every gate of the release-project skill")
    kind = "RELEASE" if release else "FULL UNIT TEST" if full else "TARGETED"
    lines = []
    if left_out:
        lines.append("Modules left out with -x: " + ", ".join(MODULES[m][0] for m in left_out))
    lines.append(f"{kind} {state}: {selected} of {total} tests selected. "
                 f"Still required before a commit: {', '.join(missing)}.")
    return lines


def execute(project, stages, runner):
    root = project.root
    start = time.time()
    warm = (root / MODULES["app"][2]).exists()
    outcomes, stage_times, executed = {}, [], 0
    bad_exit, verdicts = 0, []
    for stage in stages:
        classes = stage.get("classes", {})
        if bad_exit:
            verdicts.append(f"{stage['label']}: NOT RUN (an earlier stage failed)")
            for module, names in classes.items():
                for name in names:
                    outcomes.setdefault((module, name), ("not run", f"{stages[0]['label']} or an earlier stage failed"))
            continue
        began = time.time()
        code, lines = runner(root, [w for g in stage["groups"] for w in g])
        stage_times.append({"stage": stage["label"], "seconds": round(time.time() - began)})
        verdicts.append(f"{stage['label']}: " + (f"FAILED (exit code {code})" if code else "passed"))
        status = {}
        for line in lines:
            task = re.match(r"> Task (\S+) (UP-TO-DATE|FROM-CACHE)", line)
            if task:
                status[task.group(1)] = task.group(2)
            actionable = re.search(r"actionable tasks?: (\d+) executed", line)
            if actionable:
                executed += int(actionable.group(1))
        for module, names in classes.items():
            reused = status.get(MODULES[module][0])
            for name in names:
                result = result_of(root, module, name, None if reused else began)
                if result is None:
                    why = "no result file" if code == 0 else (
                        f"Gradle ended with {code}; a task doesn't start after a failure it depends on")
                    outcomes[(module, name)] = ("not run", why)
                elif result.get("damaged"):
                    outcomes[(module, name)] = ("not run", "damaged result file")
                elif result["tests"] < project.tests[module][name]:
                    outcomes[(module, name)] = ("short", result)
                elif reused:
                    outcomes[(module, name)] = ("reused", "up to date, not run again")
                else:
                    outcomes[(module, name)] = ("run", result)
        bad_exit = bad_exit or code

    ran = [v[1] for v in outcomes.values() if v[0] in ("run", "short")]
    skipped = sum(r["skipped"] for r in ran)
    run = sum(r["tests"] for r in ran) - skipped
    failures = [f for r in ran for f in r["failed"]]
    selected = sum(project.tests[m][n] for m, n in outcomes)
    not_run, reused, short = {}, 0, []
    for (module, name), (kind, why) in outcomes.items():
        if kind == "short":
            short.append(f"{name}: {why['tests']} of {project.tests[module][name]} tests in the result")
        elif kind == "not run":
            not_run.setdefault(why, []).append(name)
        elif kind == "reused":
            reused += project.tests[module][name]
    seconds = round(time.time() - start)
    print(f"\nresult   selected {selected}, run {run}, passed {run - len(failures)}, failed {len(failures)}, "
          f"skipped {skipped}, up to date (not run again) {reused}, "
          f"not run {sum(project.tests[m][n] for (m, n), v in outcomes.items() if v[0] == 'not run')}; "
          f"time {seconds // 60}m{seconds % 60:02d}s")
    for name in failures:
        print("FAIL", name)
    for line in short:
        print("FEWER TESTS THAN WRITTEN", line)
    for why, names in not_run.items():
        print(f"not run  {len(names)} classes ({why}): {', '.join(sorted(names)[:5])}{' ...' if len(names) > 5 else ''}")

    report = root / "build/test-feature/last-run.json"
    report.parent.mkdir(parents=True, exist_ok=True)
    report.write_text(json.dumps({
        "start": round(start), "end": round(time.time()), "stages": stage_times,
        "copy": "warm" if warm else "cold", "tasksExecuted": executed, "exit": bad_exit,
        "tests": {name: (v[1]["tests"] if v[0] == "run" else v[0]) for (_, name), v in sorted(outcomes.items())},
    }, indent=1), encoding="utf-8")
    for line in verdicts:
        print(line)
    return 1 if bad_exit or failures or not_run or short else 0


def normalise(root, path):
    path = path.strip().replace("\\", "/")
    base = root.resolve().as_posix() + "/"
    if path.lower().startswith(base.lower()):
        path = path[len(base):]
    while path.startswith("./"):
        path = path[2:]
    return path


def main(argv=None, root=None, map_file=None, runner=run_gradle):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--feature", action="append", default=[])
    parser.add_argument("--files", nargs="+", action="extend", default=[])
    parser.add_argument("--files-from")
    parser.add_argument("--level", choices=["feature", "dependency", "full", "release"], default="dependency")
    parser.add_argument("--run", action="store_true")
    parser.add_argument("--list", action="store_true")
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args(argv)
    root = Path(root or Path(__file__).resolve().parent.parent)
    try:
        project = Project(root, Path(map_file or root / "scripts/test-map.json"))
        project.check()
        files = list(args.files)
        if args.files_from:
            files += [l for l in read(Path(args.files_from)).splitlines() if l.strip() and not l.startswith("#")]
    except (OSError, ValueError, KeyError, TypeError, AttributeError, re.error) as problem:
        print(f"MAP OR INPUT WRONG: {type(problem).__name__}: {problem}")
        print(f"Full suite instead: ./gradlew {MODULES['app'][0]} {FLAG}")
        return 2

    if args.list:
        for name, entry in project.features.items():
            print(f"feature {name}: {entry.get('title', '')}")
        for name, entry in project.shared.items():
            print(f"shared  {name}: {entry['why']} (level {entry['level']})")
        return 0
    for line in project.errors:
        print("MAP ERROR:", line)
    for line in project.reminders + project.warnings:
        print("note:", line)
    if project.errors:
        print(f"The map is wrong. Full suite instead: ./gradlew {MODULES['app'][0]} {FLAG}")
        return 2
    total_classes = sum(len(project.tests[m]) for m in MODULES)
    total = sum(sum(project.tests[m].values()) for m in MODULES)
    if args.check:
        print(f"map ok: {total_classes} unit test classes ({total} tests), "
              f"{len(project.tests['device'])} device test classes, {len(project.warnings)} source files not in the map")
        return 0

    unknown = [f for f in args.feature if f not in project.features]
    if unknown:
        print(f"unknown feature: {', '.join(unknown)} (see --list)")
        return 2
    if not (args.feature or files or args.level in ("full", "release")):
        print("nothing chosen: give --feature, --files, --files-from or --level full")
        return 2

    selection = Selection(project)
    for name in args.feature:
        selection.feature(name)
        others = [] if args.level == "feature" else project.features[name].get("alsoRun", [])
        for other in others:
            selection.feature(other)
        selection.reasons.append(f"feature {name}" + (f" (also: {', '.join(others)})" if others else ""))
    for path in dict.fromkeys(normalise(root, f) for f in files):
        selection.file(path)
    if files:
        selection.reasons.append("only the given files were considered")
    if args.feature and not files:
        selection.reasons.append("changed files not given: shared parts not checked")
    if args.level == "feature" and files:
        selection.reasons.append("--level feature never removes tests a changed file needs")
    selection.add({"app": guard_classes(project)})

    if args.level in ("full", "release"):
        selection.full.append(f"--level {args.level}")
    size = count(project, selection.classes)
    if not selection.full and size > project.map["maxSelectedTests"]:
        selection.full.append(f"{size} tests selected, more than {project.map['maxSelectedTests']}")
    selection.lint = selection.lint or args.level == "release"

    stages = [guard_stage(project)]
    left_out = []
    if selection.full:
        stages.append(full_stage(project))
    else:
        stage, left_out = selected_stage(project, selection.classes)
        if stage:
            stages.append(stage)
    if selection.lint:
        stages.append({"label": "stage 2", "groups": [[":app:lintDebug", ":app:assembleDebug"], [FLAG]]})

    for stage in stages:
        print(show(stage))
    for line in selection.reasons:
        print("reason  ", line)
    if selection.refused and args.level in ("feature", "dependency"):
        print("REFUSED  no targeted selection for storage schema, migration or backup changes:")
        for line in selection.refused:
            print("         ", line)
    for line in dict.fromkeys(selection.full):
        print("all unit tests:", line)
    if selection.full:
        print("note:    the app task also runs all :core:* tests; GuardrailTest runs again in stage 1")
    if left_out:
        print("left out with -x (no selected class):", ", ".join(MODULES[m][0] for m in left_out))
    ran = {}
    for stage in stages:
        for module, names in stage.get("classes", {}).items():
            ran.setdefault(module, set()).update(names)
    per_module = ", ".join(f"{m} {len(ran.get(m, ()))}" for m in MODULES)
    print(f"selected {sum(map(len, ran.values()))} of {total_classes} test classes, "
          f"{count(project, ran)} of {total} tests ({per_module})")
    if selection.migration or args.level == "release":
        print("MigrationTest is NOT part of this run. Run it on an emulator, from an older version with data,")
        print("before the commit:", MIGRATION)
    if args.level == "release":
        print("Release also needs: device tests and every gate of the release-project skill (not run by this script).")

    code = execute(project, stages, runner) if args.run else 0
    state = ("RUN FAILED" if code else "RUN") if args.run else "SELECTION (nothing was run)"
    for line in closing(project, stages, bool(selection.full), args.level == "release", left_out, ran, state):
        print(line)
    return code


if __name__ == "__main__":
    sys.exit(main())
