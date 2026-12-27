#!/usr/bin/env bash
# Deletes old releases and their files: clean-releases.sh [how many to keep]
# Tags stay, so an old version can still be built again. With DRY_RUN=1 it only says what it would do.
# Only releases called like v1.2.3 are looked at, so "debug", where the apps look for updates, stays.
set -euo pipefail
keep="${1:-5}"
[[ "$keep" =~ ^[1-9][0-9]*$ ]] || { echo "Keep how many?" >&2; exit 1; }
repo="repos/$GITHUB_REPOSITORY"

all=()
for page in 1 2 3 4 5 6 7 8 9 10; do
  part=$(gh api "$repo/releases?per_page=100&page=$page" --jq '.[] | select(.draft | not) | "\(.tag_name) \(.id)"')
  [ -n "$part" ] || break
  mapfile -t -O "${#all[@]}" all <<< "$part"
done

# The apps for computers download an update from the release of its version, and that can be an older one
# while the newest is still being built. If this can't be read, nothing is deleted.
in_use=" "
files=$(gh api "$repo/releases/tags/debug" --jq '.assets[] | select(.name | endswith(".json")) | .id')
for id in $files; do
  version=$(gh api -H 'Accept: application/octet-stream' "$repo/releases/assets/$id" | jq -r '.version // .versionName')
  in_use+="v$version "
done

printf '%s\n' "${all[@]}" | { grep -E '^v[0-9]+\.[0-9]+\.[0-9]+ ' || true; } | sort -rV | tail -n "+$((keep + 1))" |
  while read -r tag id; do
    if [[ "$in_use" == *" $tag "* ]]; then
      echo "Kept $tag: apps still update to it"
    elif [ -n "${DRY_RUN:-}" ]; then
      echo "Would delete $tag"
    else
      gh api -X DELETE "$repo/releases/$id"
      echo "Deleted $tag"
    fi
  done
