#!/usr/bin/env python3
"""Tests of scripts/test-feature.py. They never start Gradle.

Usage (from the repository root): python scripts/test-feature-test.py
"""
import contextlib
import importlib.util
import io
import json
import os
import re
import sys
import tempfile
import time
import unittest
from pathlib import Path

sys.dont_write_bytecode = True
SCRIPTS = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("test_feature", SCRIPTS / "test-feature.py")
tf = importlib.util.module_from_spec(spec)
spec.loader.exec_module(tf)

REPO = SCRIPTS.parent
MAP = SCRIPTS / "test-map.json"
P = "com.homebudget.app."
MAIN = "src/main/java/com/homebudget/app/"
ALPHA_SCREEN = "app/" + MAIN + "ui/alpha/AlphaScreen.kt"
ALPHA_RULES = "core/domain/" + MAIN + "domain/alpha/Rules.kt"
SCHEMA = "core/data/" + MAIN + "data/db/Database.kt"


def fake_map():
    return {
        "maxSelectedTests": 1200,
        "maxCommandLength": 7000,
        "always": {"app": ["guardrails.GuardrailTest"]},
        "features": {
            "alpha": {"source": ["ui/alpha/*", "domain/alpha/**"],
                      "tests": {"domain": ["domain.alpha.*"], "app": ["ui.alpha.*", "ui.alpha.AlphaTest"]},
                      "alsoRun": ["beta"]},
            "beta": {"source": ["ui/beta/*"],
                     "tests": {"data": ["data.BetaTest"], "app": ["ui.beta.*"]},
                     "pending": {"app": ["ui.later.*"]}},
            # Unrelated classes, so a selection never happens to be a whole module.
            "other": {"tests": {"domain": ["zz.OtherTest"], "data": ["zz.OtherTest"], "app": ["zz.OtherTest"]}},
        },
        "shared": {
            "database": {"source": ["data/db/**"], "why": "storage schema", "level": 3,
                         "refuse": True, "device": True},
        },
        "noOwnTests": [],
    }


class Tree(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name).resolve()
        for path in (ALPHA_SCREEN, ALPHA_RULES, "app/" + MAIN + "ui/beta/BetaScreen.kt", SCHEMA):
            self.write(path, "package x\n")
        self.add_test("app", "guardrails.GuardrailTest")
        self.add_test("app", "ui.alpha.AlphaTest", 2)
        self.add_test("app", "ui.beta.BetaScreenTest")
        self.add_test("domain", "domain.alpha.RulesTest", 3)
        self.add_test("data", "data.BetaTest")
        for module in ("domain", "data", "app"):
            self.add_test(module, "zz.OtherTest")
        self.map = fake_map()
        self.commands = []

    def write(self, path, text):
        target = self.root / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text, encoding="utf-8")

    def add_test(self, module, name, tests=1):
        package, stem = (P + name).rsplit(".", 1)
        body = "".join(f"    @Test fun t{i}() {{}}\n" for i in range(tests))
        folder = tf.MODULES[module][1]
        self.write(f"{folder}/java/{(P + name).replace('.', '/')}.kt",
                   f"package {package}\n\nclass {stem} {{\n{body}}}\n")

    def call(self, *args, runner=None):
        self.write("scripts/test-map.json", json.dumps(self.map))
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = tf.main(list(args), root=self.root, runner=runner or self.no_gradle)
        return code, out.getvalue()

    def no_gradle(self, root, words):
        self.fail("print mode must not start Gradle")

    def gradle(self, skip=(), status=(), code=0, fail="", cached=(), written=None):
        """A stand-in for Gradle that writes a result file for each class a command selects."""
        def run(root, words):
            self.commands.append(words)
            wanted, task = {}, None
            for i, word in enumerate(words):
                if word.startswith(":") and words[i - 1] != "-x":
                    task = word
                    wanted[task] = []
                elif word == "--tests":
                    wanted[task].append(words[i + 1])
            project = tf.Project(root, root / "scripts/test-map.json")
            failed = code or (1 if fail and fail in words else 0)
            if ":app:lintDebug" in words:
                return failed, []
            for module, (name, _, results) in tf.MODULES.items():
                # An unfiltered app task also runs the core tasks.
                if name not in wanted and not (wanted.get(":app:testDebugUnitTest") == [] and "-x" not in words):
                    continue
                filters = wanted.get(name, [])
                for test, amount in project.tests[module].items():
                    chosen = not filters or any(test == f or f.endswith(".*") and test.startswith(f[:-1]) for f in filters)
                    if chosen and tf.short_name(test) not in skip and name not in status:
                        text = (written or {}).get(tf.short_name(test),
                                                  f'<testsuite name="{test}" tests="{amount}" skipped="0"/>')
                        self.write(f"{results}/TEST-{test}.xml", text)
            return failed, ([f"> Task {name} UP-TO-DATE" for name in status]
                            + [f"> Task {name} FROM-CACHE" for name in cached])
        return run


class SelectionTest(Tree):
    def stage1(self, output):
        return output[output.index("stage 1"):output.index("reason")]

    def test_screen_file_gives_only_its_feature(self):
        code, out = self.call("--files", ALPHA_SCREEN)
        self.assertEqual(0, code, out)
        self.assertIn("ui.alpha.AlphaTest", out)
        self.assertNotIn("Beta", self.stage1(out))
        self.assertIn("screen only", out)

    def test_importing_screen_area_is_added(self):
        self.write("app/" + MAIN + "ui/beta/BetaScreen.kt", "package x\nimport " + P + "ui.alpha.Thing\n")
        out = self.call("--files", ALPHA_SCREEN)[1]
        self.assertIn("data.BetaTest", out)
        self.assertIn("also importing: beta", out)

    def test_rules_file_adds_dependent_features_at_every_level(self):
        for level in ("dependency", "feature"):
            out = self.call("--files", ALPHA_RULES, "--level", level)[1]
            self.assertIn("data.BetaTest", out)

    def test_feature_name_alone(self):
        out = self.call("--feature", "alpha", "--level", "feature")[1]
        self.assertNotIn("BetaTest", out)
        self.assertIn("shared parts not checked", out)

    def test_app_only_selection_excludes_three_core_tasks(self):
        out = self.stage1(self.call("--files", ALPHA_SCREEN, "--feature", "alpha", "--level", "feature")[1])
        self.assertEqual(2, out.count("-x "), out)  # domain is selected by the feature name
        self.map["features"]["alpha"]["tests"].pop("domain")
        self.add_test("domain", "domain.OtherTest")
        self.map["features"]["beta"]["tests"]["domain"] = ["domain.**.*"]
        out = self.stage1(self.call("--files", ALPHA_SCREEN)[1])
        self.assertEqual(3, out.count("-x "), out)

    def test_mixed_selection_excludes_only_unselected_core_tasks(self):
        out = self.stage1(self.call("--files", ALPHA_RULES)[1])
        self.assertEqual(1, out.count("-x "), out)
        self.assertIn("-x :core:ui:testDebugUnitTest", out)

    def test_guardrail_once_and_class_matched_twice_once(self):
        self.add_test("app", "ui.alpha.SecondTest")
        self.add_test("app", "ui.other.OtherTest")
        self.map["features"]["other"]["tests"]["app"].append("ui.other.*")
        out = self.call("--files", ALPHA_SCREEN, ALPHA_SCREEN)[1]
        self.assertEqual(1, out.count("GuardrailTest\""), out)
        self.assertEqual(1, out.count(P + "ui.alpha.*"), out)
        self.assertIn("selected 4 of 10 test classes, 7 of 13 tests", out)

    def test_schema_file_refuses_a_targeted_selection(self):
        out = self.call("--files", SCHEMA, "--level", "feature")[1]
        self.assertIn("REFUSED", out)
        self.assertIn("8 of 8 test classes", out)
        self.assertIn("MigrationTest", out)
        self.assertIn("connectedDebugAndroidTest", out)

    def test_unknown_file_gives_all_tests_and_its_name(self):
        out = self.call("--files", "somewhere/Mystery.kt")[1]
        self.assertIn("unknown file: somewhere/Mystery.kt", out)
        self.assertIn("8 of 8 test classes", out)

    def test_document_gives_only_the_guardrail(self):
        out = self.call("--files", "docs/A.md")[1]
        self.assertIn("1 of 8 test classes", out)
        self.assertNotIn("stage 1", out)

    def test_changed_test_and_test_helper(self):
        out = self.call("--files", "app/src/test/java/com/homebudget/app/ui/beta/BetaScreenTest.kt")[1]
        self.assertIn("2 of 8 test classes", out)
        self.write("app/src/test/java/com/homebudget/app/Helper.kt", "package x\nfun help() = 1\n")
        out = self.call("--files", "app/src/test/java/com/homebudget/app/Helper.kt")[1]
        self.assertIn("all app tests", out)

    def test_backslashes_and_slashes_give_the_same_result(self):
        self.assertEqual(self.call("--files", ALPHA_RULES),
                         self.call("--files", ".\\" + ALPHA_RULES.replace("/", "\\")))

    def test_over_the_limit_gives_the_full_suite(self):
        self.add_test("domain", "domain.alpha.BigTest", 1300)
        out = self.call("--files", ALPHA_RULES)[1]
        self.assertIn("more than 1200", out)
        self.assertIn("9 of 9 test classes", out)

    def test_long_command_takes_the_whole_module(self):
        self.map["maxCommandLength"] = len(str(self.root)) + 200
        for i in range(5):
            self.add_test("app", f"ui.alpha.Extra{i}Test")
            self.add_test("app", f"ui.other.Other{i}Test")
        self.map["features"]["alpha"]["tests"]["app"] = ["ui.alpha.*", "ui.other.Other1Test",
                                                         "ui.other.Other2Test", "ui.other.Other3Test"]
        self.map["features"]["other"]["tests"]["app"].append("ui.other.*")
        out = self.stage1(self.call("--feature", "alpha", "--level", "feature")[1])
        self.assertNotIn("Other1Test", out)
        self.assertIn(":app:testDebugUnitTest", out)


class MapCheckTest(Tree):
    def test_new_unmapped_test_class(self):
        self.add_test("app", "ui.gamma.GammaTest")
        code, out = self.call("--files", ALPHA_SCREEN)
        self.assertEqual(2, code)
        self.assertIn("ui.gamma.GammaTest", out)
        self.assertIn("Full suite instead", out)

    def test_broad_run_pattern_does_not_map_a_class(self):
        self.map["shared"]["database"]["runs"] = {"app": ["**.*"]}
        self.add_test("app", "ui.gamma.GammaTest")
        self.assertEqual(2, self.call("--check")[0])

    def test_second_class_in_a_file_is_seen(self):
        self.write("app/src/test/java/com/homebudget/app/ui/beta/TwoTest.kt",
                   f"package {P}ui.beta\nclass TwoTest {{\n @Test fun a() {{}}\n}}\nclass GammaTest {{\n @Test fun b() {{}}\n}}\n")
        self.map["features"]["beta"]["tests"]["app"] = ["ui.beta.BetaScreenTest", "ui.beta.TwoTest"]
        code, out = self.call("--check")
        self.assertEqual(2, code)
        self.assertIn("ui.beta.GammaTest", out)

    def test_pattern_without_match(self):
        self.map["features"]["alpha"]["tests"]["app"].append("ui.nothing.*")
        code, out = self.call("--check")
        self.assertEqual(2, code)
        self.assertIn("ui.nothing.*", out)

    def test_source_pattern_without_match(self):
        self.map["features"]["alpha"]["source"].append("ui/nothing/*")
        self.assertEqual(2, self.call("--check")[0])

    def test_pending_pattern_may_match_nothing_and_reminds_when_it_does(self):
        self.assertEqual(0, self.call("--check")[0])
        self.add_test("app", "ui.later.LaterTest")
        code, out = self.call("--check")
        self.assertEqual(0, code, out)
        self.assertIn("now matches", out)

    def test_broken_json(self):
        self.write("scripts/test-map.json", "{")
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(2, tf.main(["--check"], root=self.root, runner=self.no_gradle))


class RunTest(Tree):
    def test_passing_run(self):
        code, out = self.call("--files", ALPHA_SCREEN, "--run", runner=self.gradle())
        self.assertEqual(0, code, out)
        self.assertIn("selected 6, run 6, passed 6, failed 0", out)
        self.assertEqual(2, len(self.commands))
        self.assertTrue((self.root / "build/test-feature/last-run.json").is_file())

    def test_selected_class_without_result(self):
        code, out = self.call("--files", ALPHA_SCREEN, "--run", runner=self.gradle(skip=["ui.alpha.AlphaTest"]))
        self.assertEqual(1, code)
        self.assertIn("no result file", out)

    def test_old_results_are_not_counted(self):
        old = self.root / tf.MODULES["app"][2] / f"TEST-{P}ui.alpha.AlphaTest.xml"
        self.write(old.relative_to(self.root).as_posix(), '<testsuite tests="2" skipped="0"/>')
        os.utime(old, (time.time() - 3600,) * 2)
        code, out = self.call("--files", ALPHA_SCREEN, "--run", runner=self.gradle(skip=["ui.alpha.AlphaTest"]))
        self.assertEqual(1, code)
        self.assertIn("run 4,", out)
        self.assertIn("not run 2", out)

    def test_up_to_date_is_not_reported_as_run(self):
        self.call("--files", ALPHA_RULES, "--run", runner=self.gradle())
        out = self.call("--files", ALPHA_RULES, "--run", runner=self.gradle(status=[":core:domain:test"]))[1]
        self.assertIn("up to date (not run again) 3", out)

    def test_failed_first_stage_stops_the_run(self):
        code, out = self.call("--files", ALPHA_SCREEN, "--run", runner=self.gradle(code=1))
        self.assertEqual(1, code)
        self.assertEqual(1, len(self.commands))
        self.assertIn("earlier stage failed", out)

    def test_full_suite_counts_every_module(self):
        code, out = self.call("--level", "full", "--run", runner=self.gradle())
        self.assertEqual(0, code, out)
        self.assertIn("selected 11, run 11", out)


def expand(project, stage):
    """module -> the classes the --tests filters of a stage pick, as Gradle would."""
    tasks = {task: module for module, (task, _, _) in tf.MODULES.items()}
    picked = {}
    for group in stage["groups"][:-1]:
        module = tasks[group[0]]
        values = [group[i + 1] for i, word in enumerate(group) if word == "--tests"]
        picked[module] = {c for c in project.tests[module]
                          if not values or any(c == v or v.endswith(".*") and c.startswith(v[:-1]) for v in values)}
    return picked


class ChangedFileTest(Tree):
    """Test code and results around the changed files."""

    def use(self, path, text):
        self.write(path, text)

    def last_line(self, output):
        return output.strip().splitlines()[-1]

    def test_tests_using_the_file_are_selected_wherever_they_are(self):
        self.write(ALPHA_RULES, f"package {P}domain.alpha\nfun Long.doubled() = this\nconst val LIMIT = 1\nclass Rule\n")
        self.use("app/src/test/java/com/homebudget/app/zz/OtherTest.kt",
                 f"package {P}zz\nimport {P}domain.alpha.doubled\nclass OtherTest {{\n @Test fun a() {{}}\n}}\n")
        self.use("core/data/src/test/java/com/homebudget/app/zz/OtherTest.kt",
                 f"package {P}zz\nimport {P}domain.alpha.*\nclass OtherTest {{\n @Test fun a() {{ LIMIT }}\n}}\n")
        self.use("core/domain/src/test/java/com/homebudget/app/zz/OtherTest.kt",
                 f"package {P}zz\nclass OtherTest {{\n @Test fun a() {{ Helper() }}\n}}\n")
        self.use("core/domain/src/test/java/com/homebudget/app/zz/Helper.kt",
                 f"package {P}zz\nimport {P}domain.alpha.Rule\nclass Helper {{ val r = Rule() }}\n")
        out = self.call("--files", ALPHA_RULES)[1]
        self.assertIn("tests that use this file: 3 classes", out)

    def test_same_package_use_without_import(self):
        self.write(ALPHA_RULES, f"package {P}zz\nobject Shared\n")
        self.use("app/src/test/java/com/homebudget/app/zz/OtherTest.kt",
                 f"package {P}zz\nclass OtherTest {{\n @Test fun a() {{ Shared }}\n}}\n")
        self.assertIn("tests that use this file: 1 classes", self.call("--files", ALPHA_RULES)[1])

    def test_abstract_base_in_a_test_file_is_shared_code(self):
        base = "app/src/test/java/com/homebudget/app/ui/beta/BetaScreenTest.kt"
        self.write(base, f"package {P}ui.beta\nabstract class Base {{}}\nclass BetaScreenTest : Base() {{\n @Test fun a() {{}}\n}}\n")
        self.assertIn("all app tests", self.call("--files", base)[1])

    def test_deleted_source_and_mistyped_path(self):
        gone = "app/" + MAIN + "ui/alpha/Gone.kt"
        out = self.call("--files", gone)[1]
        self.assertIn(f"{gone} -> NOT IN THE TREE (deleted, renamed or mistyped?)", out)
        self.assertIn("8 of 8 test classes", out)
        self.assertIn("only the given files were considered", out)

    def test_removed_test_file(self):
        out = self.call("--files", "app/src/test/java/com/homebudget/app/ui/GoneTest.kt")[1]
        self.assertIn("NOT IN THE TREE", out)
        self.assertIn("all app tests", out)

    def test_device_test_code_is_noted(self):
        out = self.call("--files", "app/src/androidTest/java/X.kt")[1]
        self.assertIn("device tests are NOT run", out)

    def test_targeted_result_says_it_is_not_the_full_run(self):
        out = self.call("--files", ALPHA_SCREEN, "--run", runner=self.gradle())[1]
        self.assertTrue(self.last_line(out).startswith("TARGETED RUN: 6 of 11 tests"), out)
        self.assertIn("Still required before a commit: full test run, MigrationTest, lint, app build.", out)
        self.assertIn("Modules left out with -x: :core:data", out.strip().splitlines()[-2])
        self.assertIn("stage 0: passed", out)
        self.assertIn("stage 1: passed", out)

    def test_full_and_release_say_what_is_missing(self):
        self.assertIn("device tests, MigrationTest, lint, app build.",
                      self.last_line(self.call("--level", "full")[1]))
        self.assertIn("device tests, MigrationTest, every gate",
                      self.last_line(self.call("--level", "release")[1]))

    def test_failed_lint_is_named(self):
        code, out = self.call("--level", "release", "--run", runner=self.gradle(fail=":app:lintDebug"))
        self.assertEqual(1, code)
        self.assertIn("stage 2: FAILED (exit code 1)", out)
        self.assertIn("RELEASE RUN FAILED", self.last_line(out))

    def test_skipped_stage_is_named(self):
        out = self.call("--level", "release", "--run", runner=self.gradle(code=1))[1]
        self.assertIn("stage 0: FAILED (exit code 1)", out)
        self.assertIn("stage 1: NOT RUN", out)
        self.assertIn("stage 2: NOT RUN", out)

    def test_core_failure_reports_app_classes_not_run(self):
        runner = self.gradle(skip=["ui.alpha.AlphaTest"], fail=P + "ui.alpha.AlphaTest")
        code, out = self.call("--files", ALPHA_SCREEN, "--run", runner=runner)
        self.assertEqual(1, code)
        self.assertIn("stage 1: FAILED", out)
        self.assertIn("not run  1 classes (Gradle ended with 1", out)
        self.assertIn(P + "ui.alpha.AlphaTest", out)

    def test_from_cache_is_not_reported_as_run(self):
        out = self.call("--files", ALPHA_SCREEN, "--run", runner=self.gradle(cached=[":core:domain:test"]))[1]
        self.assertIn("run 3, passed 3", out)
        self.assertIn("up to date (not run again) 3", out)

    def test_damaged_result_file(self):
        runner = self.gradle(written={"ui.alpha.AlphaTest": "<testsuite tests="})
        code, out = self.call("--files", ALPHA_SCREEN, "--run", runner=runner)
        self.assertEqual(1, code)
        self.assertIn("not run  1 classes (damaged result file)", out)

    def test_result_with_fewer_tests_than_written(self):
        runner = self.gradle(written={"ui.alpha.AlphaTest": '<testsuite tests="1" skipped="0"/>'})
        code, out = self.call("--files", ALPHA_SCREEN, "--run", runner=runner)
        self.assertEqual(1, code)
        self.assertIn("FEWER TESTS THAN WRITTEN", out)

    def test_filters_pick_exactly_the_selected_classes(self):
        for name in ("ui.alpha.OneTest", "ui.alpha.deep.TwoTest", "ui.more.ThreeTest", "ui.more.FourTest"):
            self.add_test("app", name)
        self.map["features"]["beta"]["tests"]["app"].append("ui.more.ThreeTest")
        self.map["features"]["other"]["tests"]["app"].append("ui.more.*")
        self.write("scripts/test-map.json", json.dumps(self.map))
        project = tf.Project(self.root, self.root / "scripts/test-map.json")
        selection = tf.Selection(project)
        selection.feature("alpha")
        selection.feature("beta")
        stage = tf.selected_stage(project, selection.classes)[0]
        self.assertEqual(stage["classes"], expand(project, stage))


# changed file -> a test class that must be selected for it
NAMED = [
    ("core/data/src/main/java/com/homebudget/app/data/repository/AdminReviewRepository.kt",
     ["AccountFollowUpsTest", "AccountDeleteInUseTest"]),
    ("core/domain/" + MAIN + "domain/family/EqualSplit.kt", ["BillBatchB1Test"]),
    ("core/domain/" + MAIN + "domain/recurring/CycleSchedule.kt", ["HistoryFieldFormatterTest"]),
    ("core/domain/" + MAIN + "domain/finance/LineQuantity.kt", ["UnitConversionTest"]),
    ("core/domain/" + MAIN + "domain/report/Reports.kt", ["BudgetSuggestionTest"]),
    ("app/" + MAIN + "ui/edit/EditTransactionViewModel.kt", ["DefaultAccountTest"]),
    ("app/" + MAIN + "ui/reports/ReportsViewModel.kt", ["FamilyMembersRearrangeTest"]),
    ("app/src/test/java/com/homebudget/app/ui/ScreenStateRestoreComposeTest.kt", ["EditTransactionBillReturnTest"]),
]
TOP_LEVEL = re.compile(r"^(?:@[\w.]+(?:\([^)\n]*\))?[ \t]+)*(?:(?:public|internal|abstract|open|sealed|data|enum|annotation|value|const|inline|suspend|fun(?=\s+interface))\s+)*"
                       r"(?:class|interface|object|fun|val|var|typealias)\s+(?:<[^>]*>\s*)?(?:[\w<>?, ]+\.)?(\w+)", re.M)


class RealMapTest(unittest.TestCase):
    """The map of this repository against its tree, in print mode only."""

    @classmethod
    def setUpClass(cls):
        cls.project = tf.Project(REPO, MAP)

    def call(self, *args):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = tf.main(list(args), root=REPO, map_file=MAP,
                           runner=lambda *_: self.fail("print mode must not start Gradle"))
        return code, out.getvalue()

    def chosen(self, path):
        """The test classes a changed file selects (all of them when it widens to the full suite)."""
        selection = tf.Selection(self.project)
        selection.file(path)
        classes = self.project.tests if selection.full else selection.classes
        return {name for module in tf.MODULES for name in classes[module]}

    def test_every_importer_of_a_mapped_source_file_is_selected(self):
        importers = {}  # imported name -> test classes
        for path, classes in self.project.file_tests.items():
            if "/androidTest/" in path:
                continue
            for name in re.findall(r"^import (com\.homebudget\.app\.[\w.]+)", tf.read(REPO / path), re.M):
                importers.setdefault(name, set()).update(classes)
        missing, checked = [], 0
        for path in self.project.main_files():
            if not path.endswith(".kt"):
                continue
            text = tf.read(REPO / path)
            package = tf.package_of(text) if hasattr(tf, "package_of") else re.search(r"^package\s+([\w.]+)", text, re.M)[1]
            wanted = set()
            for name in TOP_LEVEL.findall(text):
                wanted |= importers.get(f"{package}.{name}", set())
            if wanted:
                checked += 1
                lost = wanted - self.chosen(path)
                if lost:
                    missing.append(f"{path}: {len(lost)}, e.g. {sorted(lost)[0]}")
        self.assertGreater(checked, 80)  # the check did look at the tree
        self.assertEqual([], missing)

    def test_named_cases(self):
        for path, names in NAMED:
            selected = {c.split(".")[-1] for c in self.chosen(path)}
            for name in names:
                with self.subTest(file=path.split("/")[-1], test=name):
                    self.assertIn(name, selected)

    def test_filters_pick_exactly_the_selected_classes(self):
        for path, _ in NAMED:
            selection = tf.Selection(self.project)
            selection.file(path)
            stage = tf.selected_stage(self.project, selection.classes)[0]
            self.assertEqual(stage["classes"], expand(self.project, stage), path)

    def test_map_is_right_and_wide_changes_are_wide(self):
        code, out = self.call("--check")
        self.assertEqual(0, code, out)
        out = self.call("--files", "core/domain/" + MAIN + "domain/recurring/CycleSchedule.kt")[1]
        stage = out[out.index("stage 1"):out.index("reason")]
        if "all unit tests:" not in out:
            for expected in ("domain.recurring.", "AdminReview", "data.backup.", "StorageV8RepositoryTest"):
                self.assertTrue(re.search(re.escape(expected), stage) or expected.startswith("data.backup")
                                and P + "data.*" in stage, expected)
        out = self.call("--files", "core/data/" + MAIN + "data/db/AppDatabase.kt")[1]
        self.assertIn("all unit tests:", out)
        self.assertIn("MigrationTest", out)


if __name__ == "__main__":
    unittest.main()
