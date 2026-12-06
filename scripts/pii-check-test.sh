#!/bin/sh
# Tests for scripts/pii-check.sh (owner, 2026-12-03). Runs the check in "staged" mode inside a
# throw-away git repository with made-up files and asserts which ones are blocked.
# Usage: sh scripts/pii-check-test.sh   (exit 0 = all cases passed)
# The test address is built at run time so this file holds no dotted number that looks like one.
set -u
check="$(cd "$(dirname "$0")" && pwd)/pii-check.sh"
ip=$(printf '%s.%s.%s.%s' 172 16 5 4)
ver=$(printf '%s.%s.%s.%s' 3 41 2 2)
fails=0

run_case() { # $1 = name, $2 = expected (OK or BLOCKED), $3 = file path, $4 = file content
    dir=$(mktemp -d) || exit 2
    (
        cd "$dir" || exit 2
        git init -q . && git config user.email test@example.invalid && git config user.name test
        mkdir -p "$(dirname "$3")" && printf '%s\n' "$4" > "$3" && git add -- "$3"
        CI=true sh "$check" staged > out.txt 2>&1
    )
    rc=$?
    got=OK; [ $rc -ne 0 ] && got=BLOCKED
    if [ "$got" = "$2" ]; then echo "pass: $1"; else echo "FAIL: $1 (expected $2, got $got)"; cat "$dir/out.txt"; fails=$((fails + 1)); fi
    rm -rf "$dir"
}

run_case "library version in a lockfile is allowed" OK app/gradle.lockfile \
    "org.example:lib:$ver=debugCompileClasspath"
run_case "address in a lockfile's configuration part is blocked" BLOCKED app/gradle.lockfile \
    "org.example:lib:1.0=debug $ip"
run_case "library version in verification metadata is allowed" OK gradle/verification-metadata.xml \
    "<component group=\"org.example\" name=\"lib\" version=\"$ver\"><artifact name=\"lib-$ver.jar\">"
run_case "address elsewhere in verification metadata is blocked" BLOCKED gradle/verification-metadata.xml \
    "<!-- mirror $ip -->"
run_case "same dotted number in any other file is still blocked" BLOCKED docs/notes.md \
    "server $ver"

[ $fails -eq 0 ] && echo "All pii-check tests passed." || echo "$fails pii-check test(s) failed."
[ $fails -eq 0 ]
