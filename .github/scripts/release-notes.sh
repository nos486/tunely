#!/usr/bin/env bash
# Prints what CHANGELOG.md says about a version: release-notes.sh 0.41.0
set -euo pipefail
version="${1#v}"
notes=$(awk -v head="## $version" '
  /^## / { on = ($0 == head); next }
  on
' "$(dirname "$0")/../../CHANGELOG.md")
if [ -z "${notes//[[:space:]]/}" ]; then
  echo "::error title=No release notes::CHANGELOG.md has nothing under \"## $version\". Rename \"## Next\" to it, on the branch the release is made from." >&2
  exit 1
fi
printf '%s\n' "$notes" | sed '/./,$!d'
