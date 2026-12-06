#!/usr/bin/env bash
# Prints the visible texts and content descriptions on an Android device or emulator screen,
# each with the centre point to tap, e.g.:  'Save expense' @540,2194
# A cheaper and more exact way than screenshots to drive smoke and upgrade tests with
# `adb shell input tap X Y`. Development only; reads the screen, changes nothing.
# Usage: scripts/ui-dump.sh [serial]   (adb from PATH, or $ANDROID_HOME/platform-tools)
set -euo pipefail
export MSYS_NO_PATHCONV=1
ADB=$(command -v adb || echo "${ANDROID_HOME:-}/platform-tools/adb")
SERIAL=${1:-${ANDROID_SERIAL:-}}
args=(); [ -n "$SERIAL" ] && args=(-s "$SERIAL")
PY=$(command -v python3 || command -v python)
"$ADB" "${args[@]}" shell uiautomator dump /sdcard/ui-dump.xml >/dev/null
"$ADB" "${args[@]}" shell cat /sdcard/ui-dump.xml | "$PY" -I -c '
import re, sys, html
for node in re.findall(r"<node [^>]*>", sys.stdin.read()):
    text = re.search(r" text=\"([^\"]*)\"", node)
    desc = re.search(r" content-desc=\"([^\"]*)\"", node)
    box = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", node)
    label = (text and text.group(1)) or (desc and desc.group(1))
    if label and box:
        x1, y1, x2, y2 = map(int, box.groups())
        print(f"{html.unescape(label)[:60]!r} @{(x1 + x2) // 2},{(y1 + y2) // 2}")
'
"$ADB" "${args[@]}" shell rm -f /sdcard/ui-dump.xml
