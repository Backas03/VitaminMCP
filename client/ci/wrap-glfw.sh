#!/usr/bin/env bash
set -euo pipefail

out="$1"
here="$(cd "$(dirname "$0")" && pwd)"
natives=natives-macos
if [ "$(uname -m)" = arm64 ]; then natives=natives-macos-arm64; fi

jars=$(find "$HOME/.gradle/caches/modules-2/files-2.1/org.lwjgl/lwjgl-glfw" -name "lwjgl-glfw-*-${natives}.jar")
if [ "$(echo "$jars" | grep -c .)" -ne 1 ]; then
  echo "expected one GLFW for ${natives}, found: ${jars}" >&2
  exit 1
fi
echo "wrapping $(basename "$jars")"

mkdir -p "$out"
unzip -q -o -j "$jars" 'macos/*/org/lwjgl/glfw/libglfw.dylib' -d "$out"
mv "$out/libglfw.dylib" "$out/libglfw-stock.dylib"
install_name_tool -id @rpath/libglfw-stock.dylib "$out/libglfw-stock.dylib"
codesign --force --sign - "$out/libglfw-stock.dylib"

clang -Wall -Werror -Wno-deprecated-declarations -dynamiclib "$here/glfw-shim.m" -o "$out/libglfw.dylib" \
  -framework Cocoa -Wl,-reexport_library,"$out/libglfw-stock.dylib" -Wl,-rpath,"$out"
clang -Wall -Werror "$here/set-display.c" -o "$out/set-display" -framework ApplicationServices
clang -Wall -Werror -Wno-deprecated-declarations "$here/glfw-probe.c" -o "$out/probe" -framework OpenGL

"$out/set-display" 1920 1080
"$out/probe" "$out/libglfw.dylib"
