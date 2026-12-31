#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
./scripts/build-canonical-compiler.sh --host
dotnet_bin="$(command -v "${DOTNET_BIN:-dotnet}")"
cli="$PWD/.nopenscript/Compiler/bin/Release/net10.0/Nopen.Compiler.dll"
"$dotnet_bin" build .nopenscript/Compiler/Nopen.Compiler.csproj -c Release
build="$PWD/shared/build/native-host"
sdk_cmake="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}/cmake/3.22.1/bin"
if [[ -x "$sdk_cmake/cmake" && -x "$sdk_cmake/ninja" ]]; then
    cmake_bin="$sdk_cmake/cmake"
    generator=(-G Ninja "-DCMAKE_MAKE_PROGRAM=$sdk_cmake/ninja")
else
    cmake_bin=cmake
    generator=()
fi
"$cmake_bin" -S shared/src/main/cpp -B "$build" -DCMAKE_BUILD_TYPE=Release "${generator[@]}"
"$cmake_bin" --build "$build" --target nopen_jni --parallel 2
cp app/build/canonical/publish/linux-x64/libnopen_compiler.so "$build/"
engine="$PWD/.android-ui/engine"
make -C "$engine" -j2 "NOPEN_SCRIPT=$PWD/.nopenscript" "DOTNET=$dotnet_bin" \
    "$engine/build/libnopenui_script.a" "$engine/build/libnopenui.a"
python3 scripts/android-host-manifest.py "$build/document-host"
"${CC:-cc}" -std=c11 -Wall -Wextra -Werror -I"$engine/ui/include" \
    -I.nopenscript/Runtime/include -I.nopenscript/Runtime/src -I"$build/document-host" scripts/test-built-in-document.c \
    "$engine/build/libnopenui_script.a" "$engine/build/libnopenui.a" -L"$engine/build/runtime/build" \
    -lnopen_runtime -Wl,-rpath,"$engine/build/runtime/build" -lm -o "$build/test-built-in-document"
python3 scripts/test-built-in-libraries.py
topluyo="$build/topluyo-bot-2.0.0.nbl"
if [[ ! -f "$topluyo" ]]; then
    curl -fsSL --retry 3 -o "$topluyo.download" \
        https://github.com/nopenstudio/topluyo-ns/releases/download/v2.0.0/topluyo-bot.nbl
    mv "$topluyo.download" "$topluyo"
fi
printf '%s  %s\n' '4f93b0235da04b897204f01e5418e8881c4fcc32892c8887318b9fa83eb288dc' "$topluyo" | sha256sum -c
NOPEN_HOST_RUNTIME="$build" NOPEN_HOST_DOTNET="$dotnet_bin" NOPEN_HOST_CLI="$cli" NOPEN_HOST_TOPLUYO="$topluyo" \
    ./gradlew "$@" :app:testDebugUnitTest --tests '*NativeHostRuntimeTest'
printf 'TOPLUYO_DEPENDENCIES_E2E PASS install/migrate/strict-compile/C11-run\n'
printf 'TOPLUYO_BARE_TEMPLATE_E2E PASS 2.0.0 line=13 strict-compile/C11-run-offline\n'
