#!/usr/bin/env bash
# Compila QuickJS (licencia MIT) para Android. YouTube pide resolver una cuenta en JavaScript, y yt-dlp se la da a este programa.
# Uso: ANDROID_NDK_HOME=… bash quickjs.sh [arm64-v8a|x86_64]
#
# Se llama libqjs.so aunque sea un programa: Android solo deja ejecutar lo que se instaló con la app, y solo instala lo que se llame lib*.so.
set -euo pipefail
PROCESADOR="${1:-arm64-v8a}"
COMMIT=d7215b0ad3fc2c562e8317fd9bca058fd4863804 # v0.18.0
AQUI=$(cd "$(dirname "$0")" && pwd)
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT

git init -q "$T/qjs"
git -C "$T/qjs" fetch -q --depth 1 https://github.com/quickjs-ng/quickjs.git $COMMIT
git -C "$T/qjs" checkout -q FETCH_HEAD
cmake -S "$T/qjs" -B "$T/b" -DCMAKE_BUILD_TYPE=Release -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI="$PROCESADOR" -DANDROID_PLATFORM=29 -DCMAKE_EXE_LINKER_FLAGS="-Wl,-z,max-page-size=16384"
cmake --build "$T/b" --target qjs_exe -j "$(nproc)"

DESTINO="$AQUI/app/src/main/jniLibs/$PROCESADOR"
mkdir -p "$DESTINO"
cp "$T/b/qjs" "$DESTINO/libqjs.so"
"$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/bin/llvm-strip "$DESTINO/libqjs.so"
ls -l "$DESTINO"
