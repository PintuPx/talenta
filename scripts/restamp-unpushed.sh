#!/bin/sh
# Moves the dates of this branch's unpushed commits to one weekend day before a push.
# Commits are made on weekends only; commits made locally on a weekday are given the push day's date.
#
#   sh scripts/restamp-unpushed.sh [YYYY-MM-DD]          show old and new dates (dry run, changes nothing)
#   sh scripts/restamp-unpushed.sh [YYYY-MM-DD] --apply  rewrite the commits
#
# The date defaults to today (UTC) and must be a Saturday or Sunday. Each commit keeps its UTC time of
# day on that date, in UTC (+0000), in the same order (a second is added where needed), and never later
# than now. Author and committer dates both change; files, messages and names stay the same.
# Only commits that are on no remote branch are touched: pushed commits are never rewritten. The old
# tip is kept in a local branch backup/restamp-<date>-<time>. Refuses merge commits, tagged commits
# and a branch with no unpushed commits. Runs the personal-data check on the new commits.

set -eu
export TZ=UTC

day=""
apply=0
for arg in "$@"; do
    case $arg in
        --apply) apply=1 ;;
        [0-9][0-9][0-9][0-9]-[0-9][0-9]-[0-9][0-9]) day=$arg ;;
        *) echo "Usage: sh scripts/restamp-unpushed.sh [YYYY-MM-DD] [--apply]" >&2; exit 2 ;;
    esac
done
[ -n "$day" ] || day=$(date -u +%F)

weekday=$(date -u -d "$day" +%u) || { echo "Not a date: $day" >&2; exit 2; }
if [ "$weekday" -lt 6 ]; then
    echo "$day is a $(date -u -d "$day" +%A). Commits are dated on Saturdays or Sundays only." >&2
    exit 1
fi

branch=$(git symbolic-ref --quiet --short HEAD) || { echo "Not on a branch." >&2; exit 2; }
root=$(git rev-parse --show-toplevel)
git fetch --quiet --all --prune || echo "Warning: fetch failed; using the last known remote branches." >&2

commits=$(git rev-list --reverse --topo-order HEAD --not --remotes)
if [ -z "$commits" ]; then
    echo "No unpushed commits on $branch."
    exit 0
fi
count=$(echo "$commits" | wc -l | tr -d ' ')

for c in $commits; do
    parents=$(git rev-list --parents -n 1 "$c" | wc -w)
    if [ "$parents" -gt 2 ]; then
        echo "Refused: $(git rev-parse --short "$c") is a merge commit." >&2
        exit 1
    fi
    if [ -n "$(git tag --points-at "$c")" ]; then
        echo "Refused: $(git rev-parse --short "$c") has a tag." >&2
        exit 1
    fi
done

first=$(echo "$commits" | head -n 1)
base=$(git rev-parse --verify --quiet "$first^" || true)
prev=0
[ -n "$base" ] && prev=$(git show -s --format=%ct "$base")
now=$(date -u +%s)

# Work out the new dates first, so the dry run and the rewrite use the same ones.
plan=""
i=0
for c in $commits; do
    i=$((i + 1))
    tod=$(git show -s --format=%at "$c" | xargs -I{} date -u -d @{} +%H:%M:%S)
    new=$(date -u -d "$day $tod" +%s)
    latest=$((now - (count - i)))
    [ "$new" -gt "$latest" ] && new=$latest
    [ "$new" -le "$prev" ] && new=$((prev + 1))
    if [ "$new" -gt "$now" ]; then
        echo "Refused: the commits can't all fit on $day before now in order. Choose a later date." >&2
        exit 1
    fi
    plan="$plan$c $new
"
    prev=$new
done

echo "$count unpushed commit(s) on $branch -> $day (UTC):"
echo "$plan" | while read -r c new; do
    [ -n "$c" ] || continue
    printf '  %s  %s  ->  %s  %s\n' "$(git rev-parse --short "$c")" \
        "$(git show -s --format=%ad --date=format-local:'%a %F %T' "$c")" \
        "$(date -u -d @"$new" +'%a %F %T')" "$(git show -s --format=%s "$c")"
done

if [ "$apply" -eq 0 ]; then
    echo "Dry run: nothing changed. Add --apply to rewrite."
    exit 0
fi

sign=""
[ "$(git config --bool commit.gpgsign || true)" = "true" ] && sign="-S"

old_tip=$(git rev-parse HEAD)
backup="backup/restamp-$(date -u +%Y%m%d-%H%M%S)"
git branch "$backup" "$old_tip"

parent=$base
newlist=""
tmp=$(mktemp)
trap 'rm -f "$tmp"' EXIT
printf '%s' "$plan" > "$tmp.plan"
while read -r c new; do
    git cat-file commit "$c" | sed '1,/^$/d' > "$tmp"
    pflag=""
    [ -n "$parent" ] && pflag="-p $parent"
    # shellcheck disable=SC2086
    parent=$(GIT_AUTHOR_NAME=$(git show -s --format=%an "$c") \
        GIT_AUTHOR_EMAIL=$(git show -s --format=%ae "$c") \
        GIT_AUTHOR_DATE="@$new +0000" \
        GIT_COMMITTER_NAME=$(git show -s --format=%cn "$c") \
        GIT_COMMITTER_EMAIL=$(git show -s --format=%ce "$c") \
        GIT_COMMITTER_DATE="@$new +0000" \
        git commit-tree $sign $pflag -F "$tmp" "$(git rev-parse "$c^{tree}")")
    newlist="$newlist $parent"
done < "$tmp.plan"
rm -f "$tmp.plan"

[ "$(git rev-parse "$parent^{tree}")" = "$(git rev-parse "$old_tip^{tree}")" ] || {
    echo "Stopped: the new tip's files differ from the old tip. Nothing changed." >&2
    exit 1
}
git update-ref -m "restamp-unpushed $day" "refs/heads/$branch" "$parent" "$old_tip"

echo "Rewritten. Old tip kept in $backup (delete it after the push: git branch -D $backup)."
# shellcheck disable=SC2086
sh "$root/scripts/pii-check.sh" commits $newlist
