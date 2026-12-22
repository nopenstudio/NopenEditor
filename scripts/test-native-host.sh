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
NOPEN_HOST_RUNTIME="$build" NOPEN_HOST_DOTNET="$dotnet_bin" NOPEN_HOST_CLI="$cli" \
    ./gradlew "$@" :app:testDebugUnitTest --tests '*NativeHostRuntimeTest'
