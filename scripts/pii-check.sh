#!/bin/sh
# Talenta personal-data check: nothing that identifies a person or the machine the code was written on
# may enter the repository, a commit, a tag or a release. Used by the commit hooks, the pre-push hook,
# CI and the release gate, so all of them apply the same rules. There is no switch to turn it off.
#
#   sh scripts/pii-check.sh staged             staged changes and file names (pre-commit)
#   sh scripts/pii-check.sh message FILE       a commit message (commit-msg)
#   sh scripts/pii-check.sh commits SHA...     added lines, file names, messages, names, images
#   sh scripts/pii-check.sh tree               every tracked file (CI and the release gate)
#   sh scripts/pii-check.sh artifact FILE      a built APK/AAB (release gate)
#
# Checked: commit times not in UTC, home-folder paths with a user name, IPv4/IPv6 addresses, MAC addresses, Windows computer
# names, photos with metadata (EXIF, GPS, XMP), and, on a developer machine, this machine's own user
# name, computer name, IP and MAC addresses. Private values (names, places, devices) go in the
# git-ignored list .wip/pii-denylist.txt (one per line) or, in CI, in the TALENTA_PII_DENYLIST secret.
# In CI only the file, line and kind are printed, never the matched text, because CI logs are public.

mode=$1
[ -n "$mode" ] && shift
root=$(git rev-parse --show-toplevel) || exit 2
cd "$root" || exit 2
self=scripts/pii-check.sh
tmp=$(mktemp -d "${TMPDIR:-/tmp}/talenta-pii.XXXXXX") || exit 2
trap 'rm -rf "$tmp"' EXIT INT TERM

hits="$tmp/hits"
: > "$hits"
# Added or tracked lines of this script. The generic patterns would match themselves, so it gets the
# origin rules only: home folders and this machine's or owner's exact values.
: > "$tmp/self"
block() { # $1 = where, $2 = kind, $3 = matched text. Runs in pipelines (subshells), so hits go to a file.
    echo x >> "$hits"
    if [ -n "$CI" ]; then
        printf 'BLOCKED: %s: %s\n' "$1" "$2"
    else
        printf 'BLOCKED: %s: %s: %s\n' "$1" "$2" "$(printf '%s' "$3" | cut -c1-80)"
    fi
}

# ---- Values that identify this machine or its owner (exact matches, any case) ----
values="$tmp/values"
: > "$values"
add_value() { v=$(printf '%s' "$1" | tr -d '\r' | sed 's/^[[:space:]]*//;s/[[:space:]]*$//'); [ ${#v} -ge 4 ] && printf '%s\n' "$v" >> "$values"; }
if [ -z "$CI" ]; then
    u=$(whoami 2>/dev/null); add_value "${u##*\\}"
    add_value "$USERNAME"; add_value "$USER"
    add_value "$(hostname 2>/dev/null)"; add_value "$COMPUTERNAME"
    if command -v ipconfig >/dev/null 2>&1; then
        # Strip only the label before the first ": " (an IPv6 address has colons of its own).
        ipconfig 2>/dev/null | grep -iE 'IPv[46]' | sed 's/^[^:]*:[[:space:]]*//;s/%.*//' | while read -r v; do add_value "$v"; done
    fi
    if command -v getmac >/dev/null 2>&1; then
        getmac 2>/dev/null | grep -oE '([0-9A-Fa-f]{2}-){5}[0-9A-Fa-f]{2}' | while read -r v; do add_value "$v"; add_value "$(echo "$v" | tr - :)"; done
    fi
    if command -v ip >/dev/null 2>&1; then
        ip -o addr 2>/dev/null | awk '{print $4}' | sed 's#/.*##' | while read -r v; do add_value "$v"; done
        ip -o link 2>/dev/null | grep -oE 'link/ether ([0-9a-f]{2}:){5}[0-9a-f]{2}' | awk '{print $2}' | while read -r v; do add_value "$v"; done
    elif command -v ifconfig >/dev/null 2>&1; then
        ifconfig 2>/dev/null | grep -oE '(inet6?|ether) [0-9A-Fa-f:.]+' | awk '{print $2}' | while read -r v; do add_value "$v"; done
    fi
fi
if [ -f .wip/pii-denylist.txt ]; then
    grep -vE '^[[:space:]]*(#|$)' .wip/pii-denylist.txt | while IFS= read -r v; do add_value "$v"; done
fi
if [ -n "$TALENTA_PII_DENYLIST" ]; then
    printf '%s\n' "$TALENTA_PII_DENYLIST" | grep -vE '^[[:space:]]*(#|$)' | while IFS= read -r v; do add_value "$v"; done
fi
# Loopback and placeholder values are not personal.
grep -vixE '127\.0\.0\.1|::1|0\.0\.0\.0|00:00:00:00:00:00|00-00-00-00-00-00|localhost|runner|root' "$values" | sort -u > "$values.u"

# ---- Scan text: a file of "where<TAB>text" lines. Each rule greps the whole file once; only
# matching lines are looked at again to name the exact match. ----
rule() { # $1 = kind, $2 = line regex (ERE), $3 = match regex, $4 = allowed matches regex (optional), $5 = grep flag
    grep -E $5 -- "$2" "$scanfile" | while IFS= read -r line; do
        where=${line%%	*}
        text=${line#*	}
        printf '%s\n' "$text" | grep -oE $5 -- "$3" | { if [ -n "$4" ]; then grep -vE $5 -- "$4"; else cat; fi; } |
            while IFS= read -r m; do block "$where" "$1" "$m"; done
    done
}
# Origin rules: home folders and this machine's or owner's exact values. Applied to every text,
# including strings pulled out of compiled files.
scan_origin() {
    # Home folders with a user name; variables ($USERNAME, %USERNAME%) and placeholders are fine.
    rule "home folder with a user name" '(Users|home)[\/]' \
        '([A-Za-z]:[\/]+|/[A-Za-z]/|/)(Users|home)[\/]+[A-Za-z0-9._$%<>-]+' \
        '[\/]((you|your|user|username|name|me|runner|public|default|example|shared)|[$%<][^\/]*)$' -i
    scan_values
}
# Generic address patterns. Applied to text only: compiled bytes are full of number runs that look
# like addresses, while this machine's real addresses are still caught there by scan_values.
scan_generic() {
    # IPv4 except loopback, unspecified, the emulator's host alias and the documentation ranges.
    # Library versions with four parts (e.g. 3.41.2.2) look like addresses, so only the version part
    # of a library entry is left out (owner, 2026-12-03): the "group:artifact:version=" prefix of a
    # Gradle *.lockfile line, and version="..." and artifact file names in verification-metadata.xml.
    # Widened (owner, 2026-12-09) to version declarations in Gradle build files: a pinned
    # "group:artifact" to "version" entry or a quoted "group:artifact:version" in *.gradle.kts, and a
    # version entry (key = "version") in libs.versions.toml.
    # Everything else in those files, and every other file, is checked as before.
    ipscan="$tmp/ipscan"
    awk 'BEGIN { FS = OFS = "\t" } {
            tab = index($0, "\t"); w = substr($0, 1, tab - 1); t = substr($0, tab + 1)
            if (w ~ /(^|[\/!])[^\/!:]*\.lockfile:[0-9]+$/) sub(/^[^:= \t]+:[^:= \t]+:[^:= \t]+=/, "", t)
            else if (w ~ /(^|[\/!])[^\/!:]*\.gradle\.kts:[0-9]+$/) {
                gsub(/"[a-z][A-Za-z0-9._-]*:[A-Za-z0-9._-]+" to "[^"]*"/, "", t)
                gsub(/"[a-z][A-Za-z0-9._-]*:[A-Za-z0-9._-]+:[0-9][^"]*"/, "", t)
            }
            else if (w ~ /(^|[\/!])libs\.versions\.toml:[0-9]+$/) sub(/^[A-Za-z][A-Za-z0-9_-]* *= *"[0-9][^"]*"/, "", t)
            else if (w ~ /(^|[\/!])verification-metadata\.xml:[0-9]+$/) {
                gsub(/version="[^"]*"/, "", t); gsub(/name="[^"]*\.(jar|aar|pom|module|klib)"/, "", t)
            }
            print w, t
        }' "$scanfile" > "$ipscan"
    all_scan=$scanfile; scanfile=$ipscan
    rule "IP address" '(^|[^0-9.])([0-9]{1,3}\.){3}[0-9]{1,3}([^0-9.]|$)' \
        '([0-9]{1,3}\.){3}[0-9]{1,3}' \
        '^(127\.|0\.0\.0\.0$|10\.0\.2\.|192\.0\.2\.|198\.51\.100\.|203\.0\.113\.|255\.)'
    scanfile=$all_scan
    rule "IPv6 address" 'fe80:|([0-9a-f]{1,4}:){7}[0-9a-f]{1,4}' 'fe80:[0-9a-f:]{4,}|([0-9a-f]{1,4}:){7}[0-9a-f]{1,4}' '' -i
    rule "MAC address" '([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}' '([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}' \
        '^(00[:-]){5}00$|^(ff[:-]){5}ff$|^02[:-]00[:-]00[:-]00[:-]00[:-]00$' -i
    rule "computer name" '(DESKTOP|LAPTOP|WIN)-[A-Z0-9]{6,}' '(DESKTOP|LAPTOP|WIN)-[A-Z0-9]{6,}'
}
scan_values() {
    # Exact private values as whole words, any case. Plain awk: some grep builds crash on -iwF -f,
    # and a crash must never look like a pass.
    if [ -s "$values.u" ]; then
        # Fast fixed-string prefilter; if grep fails (exit 2+), every line goes to awk instead.
        # Both sides are lowercased first, because some grep builds crash on -i with -F -f.
        LC_ALL=C tr 'A-Z' 'a-z' < "$values.u" > "$values.l"
        LC_ALL=C tr 'A-Z' 'a-z' < "$scanfile" | LC_ALL=C grep -F -f "$values.l" > "$tmp/pre" 2>/dev/null
        [ $? -gt 1 ] && cp "$scanfile" "$tmp/pre"
        awk 'NR == FNR { if (length($0)) vals[++n] = tolower($0); next }
            {
                tab = index($0, "\t"); where = substr($0, 1, tab - 1); text = tolower(substr($0, tab + 1))
                for (i = 1; i <= n; i++) {
                    s = text
                    while ((p = index(s, vals[i])) > 0) {
                        before = (p == 1) ? "" : substr(s, p - 1, 1)
                        after = substr(s, p + length(vals[i]), 1)
                        if (before !~ /[a-z0-9_]/ && after !~ /[a-z0-9_]/) { print where "\t" vals[i]; break }
                        s = substr(s, p + 1)
                    }
                }
            }' "$values.u" "$tmp/pre" > "$tmp/valhits" || { echo x >> "$hits"; echo "BLOCKED: the private-value scan itself failed"; }
        while IFS= read -r line; do
            block "${line%%	*}" "this machine's or owner's private value" "${line#*	}"
        done < "$tmp/valhits"
    fi
}

# ---- Photos: metadata can hold GPS position, camera serial, owner name ----
scan_image() { # $1 = where, $2 = file holding the bytes
    LC_ALL=C grep -qaE 'Exif|eXIf|GPSInfo|x:xmpmeta|tEXtAuthor' "$2" && block "$1" "photo metadata (strip EXIF/XMP before adding)" ""
}
is_image() { echo "$1" | grep -qiE '\.(jpe?g|png|webp|heic|heif|gif|tiff?)$'; }

# Fixed diff options so a user's git settings (external diff tool, colour, rename or copy detection) never
# change what is scanned.
dopts="--no-ext-diff --no-textconv --no-color --no-renames --src-prefix=a/ --dst-prefix=b/"
case "$mode" in
staged)
    git diff $dopts --cached --name-only --diff-filter=AMR | while read -r f; do printf 'file name\t%s\n' "$f"; done > "$tmp/t"
    git diff $dopts --cached --unified=0 --diff-filter=AMR -- . ":(exclude)$self" |
        awk '/^\+\+\+ b\//{f=substr($0,7)} /^@@/{split($3,a,",");n=substr(a[1],2)-1} /^\+[^+]/{n++; print f":"n"\t"substr($0,2)}' >> "$tmp/t"
    git diff $dopts --cached --unified=0 --diff-filter=AMR -- "$self" |
        awk '/^\+\+\+ b\//{f=substr($0,7)} /^@@/{split($3,a,",");n=substr(a[1],2)-1} /^\+[^+]/{n++; print f":"n"\t"substr($0,2)}' >> "$tmp/self"
    git diff $dopts --cached --no-renames --name-only --diff-filter=AM | while read -r f; do
        is_image "$f" && { git show ":$f" > "$tmp/img"; scan_image "$f" "$tmp/img"; }
    done
    ;;
message)
    [ -f "$1" ] || { echo "No message file."; exit 2; }
    grep -v '^#' "$1" | awk '{print "commit message:"NR"\t"$0}' > "$tmp/t"
    ;;
commits)
    : > "$tmp/t"
    for c in "$@"; do
        s=$(git rev-parse --short "$c")
        git show -s --format='%an%n%cn' "$c" | awk -v s="$s" '{print "commit "s" author/committer name\t"$0}' >> "$tmp/t"
        # Commit times must be UTC: a local offset hints at where the code was written (owner rule).
        for z in $(git show -s --format='%ai%n%ci' "$c" | awk '{print $3}' | sort -u); do
            [ "$z" = "+0000" ] || block "commit $s" "commit time zone is not UTC (commit with TZ=UTC)" "$z"
        done
        git show -s --format=%B "$c" | awk -v s="$s" '{print "commit "s" message:"NR"\t"$0}' >> "$tmp/t"
        # Changes against the first parent (the empty tree for a root commit): a merge commit's own
        # combined diff would skip text added while resolving it.
        if git rev-parse -q --verify "$c^1" >/dev/null 2>&1; then base="$c^1"; else base=$(git hash-object -t tree /dev/null); fi
        git diff $dopts --name-only --diff-filter=AMR "$base" "$c" | awk -v s="$s" '{print "commit "s" file name\t"$0}' >> "$tmp/t"
        git diff $dopts --unified=0 --diff-filter=AMR "$base" "$c" -- . ":(exclude)$self" |
            awk -v s="$s" '/^\+\+\+ b\//{f=substr($0,7)} /^@@/{split($3,a,",");n=substr(a[1],2)-1} /^\+[^+]/{n++; print "commit "s" "f":"n"\t"substr($0,2)}' >> "$tmp/t"
        git diff $dopts --unified=0 --diff-filter=AMR "$base" "$c" -- "$self" |
            awk -v s="$s" '/^\+\+\+ b\//{f=substr($0,7)} /^@@/{split($3,a,",");n=substr(a[1],2)-1} /^\+[^+]/{n++; print "commit "s" "f":"n"\t"substr($0,2)}' >> "$tmp/self"
        git diff $dopts --no-renames --name-only --diff-filter=AM "$base" "$c" | while read -r f; do
            is_image "$f" && { git show "$c:$f" > "$tmp/img"; scan_image "commit $s $f" "$tmp/img"; }
        done
    done
    ;;
tree)
    git ls-files | awk '{print "file name	"$0}' > "$tmp/t"
    # One pass over every tracked text file: "path:line:text" becomes "path:line<TAB>text".
    git grep -n -I -e '' -- . ":(exclude)$self" | sed 's/^\([^:]*:[0-9]*\):/\1	/' >> "$tmp/t"
    git grep -n -I -e '' -- "$self" | sed 's/^\([^:]*:[0-9]*\):/\1	/' >> "$tmp/self"
    git ls-files | while read -r f; do
        is_image "$f" && [ -f "$f" ] && scan_image "$f" "$f"
    done
    git log --format='%an%n%cn' | sort -u | awk '{print "history author/committer name\t"$0}' >> "$tmp/t"
    ;;
artifact)
    # A built APK/AAB (zip): printable strings of every entry, e.g. machine paths left in build output.
    [ -f "$1" ] || { echo "No artifact file."; exit 2; }
    command -v unzip >/dev/null 2>&1 || { echo "BLOCKED: unzip is needed to check $1"; exit 1; }
    # Extract once, then grep in bulk: text entries get every rule, printable strings of all entries
    # get the origin rules (home folders, this machine's and the owner's values).
    mkdir "$tmp/x" && unzip -q -o "$1" -d "$tmp/x" || { echo "BLOCKED: could not unpack $1"; exit 1; }
    name=$(basename "$1")
    unzip -Z1 "$1" | grep -v '/$' | awk -v n="$name" '{print n" entry name\t"$0}' > "$tmp/t"
    (cd "$tmp/x" && LC_ALL=C grep -rnIH -e '' .) | sed "s#^\./\([^:]*:[0-9]*\):#$name!\1\t#" >> "$tmp/t"
    (cd "$tmp/x" && LC_ALL=C grep -raoH '[[:print:]]\{6,\}' .) | sed "s#^\./\([^:]*\):#$name!\1\t#" > "$tmp/tb"
    (cd "$tmp/x" && find . -type f \( -iname '*.jp*g' -o -iname '*.png' -o -iname '*.webp' -o -iname '*.hei[cf]' \
        -o -iname '*.gif' -o -iname '*.tif' -o -iname '*.tiff' \)) | while read -r f; do
        scan_image "$name!${f#./}" "$tmp/x/$f"
    done
    ;;
*)
    sed -n '2,13p' "$0"; exit 2
    ;;
esac

scanfile="$tmp/t"
scan_origin
scan_generic
if [ -s "$tmp/self" ]; then
    scanfile="$tmp/self"
    scan_origin
fi
if [ -f "$tmp/tb" ]; then
    # Strings from compiled entries: only exact machine and owner values. Prebuilt third-party
    # libraries carry their own vendors' build paths, which say nothing about this project.
    scanfile="$tmp/tb"
    scan_values
fi
if [ -s "$hits" ]; then
    echo "Personal-data check failed: remove the items above (this check has no override)."
    exit 1
fi
echo "Personal-data check: OK ($mode)."
exit 0
