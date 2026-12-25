#!/usr/bin/env python3
"""Short summary of the last Gradle unit-test run.

Prints the totals and, for each failing test, its name and the first line of the failure.
Exits 1 when a test failed or no results were found, so scripts can stop on it.
Usage (from the repository root): python scripts/test-summary.py [results-dir]
Without a directory it reads the app's results and those of the library modules.
"""
import glob
import os
import sys
import xml.etree.ElementTree as ET

dirs = sys.argv[1:2] or ["app/build/test-results/testDebugUnitTest", *glob.glob("core/*/build/test-results/test"), *glob.glob("core/*/build/test-results/testDebugUnitTest")]
results_dir = ", ".join(dirs)
files = [f for d in dirs for f in glob.glob(os.path.join(d, "*.xml"))]
if not files:
    print(f"No test results in {results_dir}")
    sys.exit(1)

tests = failed = skipped = 0
failures = []
for path in sorted(files):
    suite = ET.parse(path).getroot()
    tests += int(suite.get("tests", 0))
    skipped += int(suite.get("skipped", 0))
    for case in suite.iter("testcase"):
        for tag in ("failure", "error"):
            problem = case.find(tag)
            if problem is not None:
                failed += 1
                first_line = (problem.get("message") or problem.text or "").strip().splitlines()
                failures.append(f"{case.get('classname')}.{case.get('name')}: {first_line[0][:200] if first_line else tag}")

print(f"tests {tests}, failed {failed}, skipped {skipped} ({len(files)} classes)")
for line in failures:
    print("FAIL", line)
sys.exit(1 if failed else 0)
