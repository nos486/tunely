#!/bin/bash
# Builds the program that counts what each app uses: build.sh <file>
# For Windows it takes MinGW-w64's gcc, there (in Git's bash) or on Linux with TUNELY_WINDOWS=1.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
mkdir -p "$(dirname "$1")"
case "$(uname -s)" in MINGW* | MSYS*) TUNELY_WINDOWS=1 ;; esac
if [ -n "${TUNELY_WINDOWS:-}" ]; then
    "${CC:-$(command -v x86_64-w64-mingw32-gcc || echo gcc)}" -O2 -Wall -static -D_WIN32_WINNT=0x0A00 "$here/meter-windows.c" -o "$1" -ladvapi32
else
    # Without libraries of its own, so that it runs on every Linux.
    "${CC:-cc}" -O2 -Wall -static "$here/meter-linux.c" -o "$1"
fi
