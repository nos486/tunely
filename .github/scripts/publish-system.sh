#!/usr/bin/env bash
# Publishes the files of one system, as soon as they are ready: publish-system.sh 0.44.0 mac out
# The system is android, windows, linux or mac, and the last one is the folder with its files. They go to
#  - the release of the version, which the first system makes. What it has already is left as it is.
#  - the "debug" release, whose links never change and where the apps look for updates. Only the files of
#    this system are replaced, so the others keep their last version until their new one is ready.
# With ALONE=true the other systems are not being built, and the release says that instead of "still to come".
# Needs GITHUB_REPOSITORY, GITHUB_SHA and gh.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
version="${1#v}" system="$2" dir="$3"
tag="v$version"
tmp=$(mktemp -d)

# The file in the release, the one with a fixed name, and the one that tells the apps about it.
files_of() {
  case "$1" in
    android) echo "tunely-$tag.apk tunely-debug.apk version.json" ;;
    windows) echo "tunely-$tag-windows-x64.msi tunely-windows-x64.msi windows.json" ;;
    linux) echo "tunely-$tag-linux-x64.deb tunely-linux-x64.deb linux-deb.json"
      echo "tunely-$tag-linux-x64.tar.gz tunely-linux-x64.tar.gz linux.json" ;;
    mac) echo "tunely-$tag-mac.dmg tunely-mac.dmg mac.json" ;;
    *) echo "Which system is $1?" >&2; exit 1 ;;
  esac
}
name_of() { case "$1" in android) echo Android ;; windows) echo Windows ;; linux) echo Linux ;; mac) echo macOS ;; esac; }
assets() { gh release view "$1" --json assets --jq '.assets[].name'; }

list=$(files_of "$system")
while read -r file _ _; do
  # Its build or its tests failed: that is said there, and the others don't wait for it.
  [ -f "$dir/$file" ] || { echo "::warning title=Not published::$file is not there"; exit 0; }
done <<< "$list"

if ! gh release view "$tag" > /dev/null 2>&1; then
  "$here/release-notes.sh" "$version" > "$tmp/notes.md"
  gh release create "$tag" --target "$GITHUB_SHA" --title "Tunely $tag" --notes-file "$tmp/notes.md" --latest
fi
have=$(assets "$tag")
mkdir "$tmp/new"
while read -r file _ about; do
  if grep -Fxq "$about" <<< "$have"; then
    # From an earlier run of this version. Installed apps may be downloading it now.
    echo "$tag has $file already"
    gh release download "$tag" --pattern "$file" --pattern "$about" --dir "$tmp/new"
    continue
  fi
  cp "$dir/$file" "$tmp/new/"
  if [ "$system" = android ]; then
    cp "$dir/$about" "$tmp/new/"
  else
    # The installed app reads this to know whether a newer version is out, and checks its download with it.
    printf '{"version":"%s","sha256":"%s","size":%s}\n' \
      "$version" "$(sha256sum "$dir/$file" | cut -d ' ' -f 1)" "$(stat -c %s "$dir/$file")" > "$tmp/new/$about"
  fi
  # What tells about a file comes after it, here and below.
  gh release upload "$tag" "$tmp/new/$file" --clobber
  gh release upload "$tag" "$tmp/new/$about"
done <<< "$list"

# Says which systems are still to come, for as long as there are any.
have=$(assets "$tag")
missing=""
for s in android windows linux mac; do
  while read -r _ _ about; do
    grep -Fxq "$about" <<< "$have" || { missing+="${missing:+, }$(name_of "$s")"; break; }
  done <<< "$(files_of "$s")"
done
gh release view "$tag" --json body --jq .body | tr -d '\r' | awk '/^> \*\*(Still to come|Not in this version):\*\*/ { skip = 1; next } skip && /^$/ { skip = 0; next } { skip = 0; print }' > "$tmp/body.md"
if ! grep -q '#readme)$' "$tmp/body.md"; then
  printf '\n---\nWhich file is for you, and how to install it: [README](https://github.com/%s#readme)\n' "$GITHUB_REPOSITORY" >> "$tmp/body.md"
fi
{
  if [ -n "$missing" ] && [ "${ALONE:-}" = true ]; then
    printf '> **Not in this version:** %s. The [README](https://github.com/%s#readme) has the newest one for each.\n\n' "$missing" "$GITHUB_REPOSITORY"
  elif [ -n "$missing" ]; then
    printf '> **Still to come:** %s. Each is added here as soon as it is built and tested.\n\n' "$missing"
  fi
  cat "$tmp/body.md"
} > "$tmp/full.md"
gh release edit "$tag" --notes-file "$tmp/full.md"

# The fixed links.
if ! gh release view debug > /dev/null 2>&1; then
  gh release create debug --target "$GITHUB_SHA" --prerelease --latest=false --title "Latest build" --notes "Latest build"
fi
mkdir "$tmp/debug"
gh release download debug --pattern '*.json' --dir "$tmp/debug" || true
version_in() { [ -f "$1" ] && jq -r '.version // .versionName' "$1" || echo 0; }
while read -r file fixed about; do
  now=$(version_in "$tmp/debug/$about")
  if [ "$now" != "$version" ] && [ "$(printf '%s\n' "$now" "$version" | sort -V | tail -1)" = "$now" ]; then
    echo "::notice::$fixed is $now already, which is newer, so it stays"
    continue
  fi
  cp "$tmp/new/$file" "$tmp/new/$fixed"
  gh release upload debug "$tmp/new/$fixed" --clobber
  gh release upload debug "$tmp/new/$about" --clobber
done <<< "$list"

rm -r "$tmp/debug" && mkdir "$tmp/debug"
gh release download debug --pattern '*.json' --dir "$tmp/debug"
newest=$(for f in "$tmp"/debug/*.json; do version_in "$f"; done | sort -V | tail -1)
{
  echo "These links always point to the newest version of each system. What changed: [v$newest](https://github.com/$GITHUB_REPOSITORY/releases/tag/v$newest)."
  echo
  echo "Now: Android $(version_in "$tmp/debug/version.json"), Windows $(version_in "$tmp/debug/windows.json"), Linux $(version_in "$tmp/debug/linux.json"), macOS $(version_in "$tmp/debug/mac.json")."
  cat <<'NOTES'

**Android:** download **tunely-debug.apk** below and open it on your phone (allow installing from unknown sources).

**Mac with Apple silicon, macOS 13 or newer:** download **tunely-mac.dmg**, drag Tunely to Applications, and run this once in Terminal: `xattr -cr /Applications/Tunely.app`

**Windows 10 or 11, 64-bit (x64):** download **tunely-windows-x64.msi** and open it. Windows may warn that it doesn't know the publisher: choose **More info**, then **Run anyway**.

**Linux, 64-bit (x64):** on Debian, Ubuntu and Mint, download **tunely-linux-x64.deb** and install it with `sudo apt install ./tunely-linux-x64.deb`. On others, unpack **tunely-linux-x64.tar.gz** and open `tunely/bin/tunely`.

Installed copies update themselves from Settings > Updates.
NOTES
} > "$tmp/debug.md"
gh release edit debug --title "Latest build (v$newest)" --notes-file "$tmp/debug.md"
