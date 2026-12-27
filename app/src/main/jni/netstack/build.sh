#!/bin/bash
# Builds the netstack as a library for the apps for the Mac, Linux and Windows: build.sh <file>
# For Windows it takes MinGW-w64's gcc, there (in Git's bash) or on Linux with TUNELY_WINDOWS=1.
# Android's build has it in ../Android.mk. TUNELY_KQUEUE=1 tries the Mac's event loop on Linux.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
lwip="$here/../hev-socks5-tunnel/third-part/lwip/src"
out="$1"
flags=(-O2 -fPIC -fvisibility=hidden -pthread)
more=()

case "$(uname -s)" in MINGW* | MSYS*) TUNELY_WINDOWS=1 ;; esac
if [ -n "${TUNELY_WINDOWS:-}" ]; then
    # Its jni_md.h is next to jni.h's folder; on Linux the one of Linux does, once its export is Windows' own.
    java="$JAVA_HOME/include/win32"
    if [ ! -d "$java" ]; then java="$JAVA_HOME/include/linux"; fi
    CC="${CC:-$(command -v x86_64-w64-mingw32-gcc || echo gcc)}"
    # Nothing of MinGW's has to come along.
    flags=(-O2 -shared -static -D_WIN32_WINNT=0x0A00 -DWIN32_LEAN_AND_MEAN -Wno-pragma-pack)
    more=("$here/wepoll/wepoll.c")
    after=(-lws2_32 -lbcrypt -lpthread)
elif [ "$(uname -s)" = Darwin ]; then
    # Without this, cc opens a window that offers to install it.
    xcode-select -p > /dev/null 2>&1 || { echo "Apple's compiler is missing: xcode-select --install"; exit 1; }
    java="$JAVA_HOME/include/darwin"
    flags+=(-dynamiclib -arch arm64 -mmacosx-version-min=13.0 -DTUNELY_KQUEUE)
    after=()
else
    java="$JAVA_HOME/include/linux"
    flags+=(-shared)
    after=()
    if [ -n "${TUNELY_KQUEUE:-}" ]; then flags+=(-DTUNELY_KQUEUE -I/usr/include/kqueue) after=(-lkqueue); fi
fi

mkdir -p "$(dirname "$out")"
"${CC:-cc}" "${flags[@]}" -DFD_SET_DEFINED -DSOCKLEN_T_DEFINED \
    -I"$here/include" -I"$lwip/include" -I"$lwip/ports/include" -I"$JAVA_HOME/include" -I"$java" \
    "$here"/tunely-netstack.c "$here"/tunely-netstack-jni.c \
    "$lwip"/core/*.c "$lwip"/core/ipv4/*.c "$lwip"/core/ipv6/*.c ${more[@]+"${more[@]}"} \
    -o "$out" ${after[@]+"${after[@]}"}
