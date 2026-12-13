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
run_case "pinned library version in a Gradle build file is allowed" OK build.gradle.kts \
    "val pins = mapOf(\"org.example:lib\" to \"$ver\")"
run_case "library coordinate with a version in a Gradle build file is allowed" OK app/build.gradle.kts \
    "implementation(\"org.example:lib:$ver\")"
run_case "version entry in the version catalog is allowed" OK gradle/libs.versions.toml \
    "lib = \"$ver\""
run_case "address in a Gradle build file is still blocked" BLOCKED app/build.gradle.kts \
    "val host = \"$ip\""
run_case "address on another line of the version catalog is still blocked" BLOCKED gradle/libs.versions.toml \
    "# server $ip"

# Home folders: only whole placeholder names pass, never a name that merely starts with one.
run_case "a home folder whose name starts with a placeholder word is blocked" BLOCKED docs/notes.md \
    "$(printf '/%s/%s/%s' home Meperson2 x)"
run_case "a home folder with a placeholder name is allowed" OK docs/notes.md \
    "$(printf '/%s/%s/%s' home runner x) $(printf '%s\\%s\\%s' 'C:' Users '<name>') $(printf '/%s/%s' Users '$USER')"

# The check scans its own script too (home folders and private values, not its own patterns).
# Made-up path and value, built at run time so this file holds neither.
home=$(printf '/%s/%s/%s' Users someperson1 work)
private=$(printf '%s%s' Zzq Placename)
self_text=$(cat "$check")
run_case "the check's own script as it is passes" OK scripts/pii-check.sh "$self_text"
run_case "a home folder added to the check's script is blocked" BLOCKED scripts/pii-check.sh     "$self_text
# $home"
TALENTA_PII_DENYLIST=$private
export TALENTA_PII_DENYLIST
run_case "a private value added to the check's script is blocked" BLOCKED scripts/pii-check.sh     "$self_text
# $private"

# commits mode: text added only while resolving a merge is checked against the first parent.
merge_case() { # $1 = name, $2 = expected, $3 = line added in the merge resolution
    dir=$(mktemp -d) || exit 2
    (
        cd "$dir" || exit 2
        git init -q . && git config user.email test@example.invalid && git config user.name test
        git config core.autocrlf false
        export TZ=UTC
        printf 'base
' > f.txt && git add f.txt && git commit -qm base
        git checkout -qb side && printf 'side
' > f.txt && git commit -qam side
        git checkout -q - && printf 'main
' > f.txt && git commit -qam main
        git merge -q side > /dev/null 2>&1 || true
        printf 'resolved
%s
' "$3" > f.txt && git add f.txt && git commit -qm merge
        # The cases only prove something about merges if HEAD really has two parents.
        git rev-parse -q --verify HEAD^2 > /dev/null || { echo "setup: the merge did not happen" > out.txt; exit 3; }
        CI=true sh "$check" commits HEAD > out.txt 2>&1
    )
    rc=$?
    if [ $rc -eq 3 ]; then echo "FAIL: $1 (test setup: HEAD is not a merge commit)"; fails=$((fails + 1)); rm -rf "$dir"; return; fi
    got=OK; [ $rc -ne 0 ] && got=BLOCKED
    if [ "$got" = "$2" ]; then echo "pass: $1"; else echo "FAIL: $1 (expected $2, got $got)"; cat "$dir/out.txt"; fails=$((fails + 1)); fi
    rm -rf "$dir"
}
merge_case "a clean merge resolution passes" OK "nothing private"
merge_case "a private value added while resolving a merge is blocked" BLOCKED "$private"
merge_case "a home folder added while resolving a merge is blocked" BLOCKED "$home"
unset TALENTA_PII_DENYLIST

# A picture that is renamed and changed in one go is still checked for photo metadata.
rename_case() { # $1 = name, $2 = mode (staged or commits)
    dir=$(mktemp -d) || exit 2
    (
        cd "$dir" || exit 2
        git init -q . && git config user.email test@example.invalid && git config user.name test
        git config core.autocrlf false
        export TZ=UTC
        i=0; while [ $i -lt 40 ]; do echo "filler line $i"; i=$((i + 1)); done > a.png
        git add a.png && git commit -qm base
        git mv a.png b.png && printf 'Exif\n' >> b.png && git add b.png
        if [ "$2" = commits ]; then git commit -qm move && CI=true sh "$check" commits HEAD > out.txt 2>&1
        else CI=true sh "$check" staged > out.txt 2>&1; fi
    )
    rc=$?
    got=OK; [ $rc -ne 0 ] && got=BLOCKED
    if [ "$got" = BLOCKED ]; then echo "pass: $1"; else echo "FAIL: $1 (expected BLOCKED, got OK)"; cat "$dir/out.txt"; fails=$((fails + 1)); fi
    rm -rf "$dir"
}
rename_case "photo metadata in a renamed and changed picture is blocked (commits)" commits
rename_case "photo metadata in a renamed and changed picture is blocked (staged)" staged

# A single root commit, checked in commits or tree mode. $1 = name, $2 = expected, $3 = mode,
# $4 = file path, $5 = file content, $6 = optional extra git config (name=value) for the diff.
commit_case() {
    dir=$(mktemp -d) || exit 2
    (
        cd "$dir" || exit 2
        git init -q . && git config user.email test@example.invalid && git config user.name test
        git config core.autocrlf false
        [ -n "${6:-}" ] && git config "${6%%=*}" "${6#*=}"
        export TZ=UTC
        mkdir -p "$(dirname "$4")" && printf '%s\n' "$5" > "$4" && git add -- "$4" && git commit -qm "add file"
        if [ "$3" = tree ]; then CI=true sh "$check" tree > out.txt 2>&1; else CI=true sh "$check" commits HEAD > out.txt 2>&1; fi
    )
    rc=$?
    got=OK; [ $rc -ne 0 ] && got=BLOCKED
    if [ "$got" = "$2" ]; then echo "pass: $1"; else echo "FAIL: $1 (expected $2, got $got)"; cat "$dir/out.txt"; fails=$((fails + 1)); fi
    rm -rf "$dir"
}
TALENTA_PII_DENYLIST=$private
export TALENTA_PII_DENYLIST
commit_case "a private value in a root commit is blocked" BLOCKED commits docs/notes.md "$private"
commit_case "a home folder added to the check's script is blocked (commits)" BLOCKED commits scripts/pii-check.sh "# $home"
commit_case "a home folder added to the check's script is blocked (tree)" BLOCKED tree scripts/pii-check.sh "# $home"
commit_case "a private value is still found when git is set to colour and external diffs" BLOCKED commits docs/notes.md "$private" color.ui=always
unset TALENTA_PII_DENYLIST
run_case "a home folder name that only starts like a placeholder is blocked" BLOCKED docs/notes.md \
    "$(printf '%s\\%s\\%s' 'C:' Users Runner2)"
run_case "a placeholder home folder in capitals is allowed" OK docs/notes.md \
    "$(printf '/%s/%s/%s' home RUNNER x)"

[ $fails -eq 0 ] && echo "All pii-check tests passed." || echo "$fails pii-check test(s) failed."
[ $fails -eq 0 ]
