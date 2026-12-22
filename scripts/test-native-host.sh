#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
./scripts/build-canonical-compiler.sh --host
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
NOPEN_HOST_RUNTIME="$build" ./gradlew "$@" :app:testDebugUnitTest --tests '*NativeHostRuntimeTest'
