#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
./scripts/sync-runtime.sh
./scripts/sync-android-ui.sh
dotnet_bin="${DOTNET_BIN:-dotnet}"
work="$PWD/app/build/canonical"
upstream="$PWD/.nopenscript/Compiler"
mkdir -p "$work"
export DOTNET_CLI_TELEMETRY_OPTOUT=1 DOTNET_NOLOGO=1
version="$("$dotnet_bin" --list-runtimes | awk '$1=="Microsoft.NETCore.App" && $2 ~ /^10[.]0[.]/ { v=$2 } END {print v}')"
if [[ -z "$version" ]]; then
    printf 'The .NET 10 SDK is required to build the canonical Android compiler.\n' >&2
    exit 1
fi
cp compiler-bridge/{Nopen.Android.Compiler.csproj,AndroidCompiler.cs} "$work/"
python3 - "$upstream/ProjectCli.cs" "$work/ProjectCli.cs" "$upstream/Emission/AppIr.cs" "$work/AppIr.cs" "$upstream/Syntax/Unicode15.cs" "$work/Unicode15.cs" <<'PY'
import sys
from pathlib import Path
text = Path(sys.argv[1]).read_text()
for original, android in (
    ("internal static class ProjectCli", "internal static partial class ProjectCli"),
    ("JsonSerializer.Deserialize<ProjectManifest>(json, CompactJson)",
     "JsonSerializer.Deserialize(json, AndroidManifestJson.Default.ProjectManifest)"),
    ("var libOutputs = new List<string>();", "var sdk = ReadAndroidSdk(projectDir);\n        var libOutputs = new List<string>();"),
    ("CompilationProviders.Resolve(modName, libOutputs, [], entryImports, sourceLibraries: inputs)",
     "CompilationProviders.Resolve(modName, libOutputs, sdk.Manifests, entryImports.Concat(sdk.Imports).ToArray(), hostRefSelections: sdk.HostRefs, sourceLibraries: inputs)"),
    ("var nativeManifests = new List<string>();", "var nativeManifests = new List<string>(sdk.Manifests);"),
    ("var hostRefs = new List<HostRefSelection>();", "var hostRefs = new List<HostRefSelection>(sdk.HostRefs);"),
    ("CompilationProviders.Resolve(appModule, libOutputs, nativeManifests, entryImports,",
     "CompilationProviders.Resolve(appModule, libOutputs, nativeManifests, entryImports.Concat(sdk.EntryImports).ToArray(),"),
    ("AppEmitter.Write(stream, compiledLib.Program!, libSrc, modName)",
     "AppEmitter.Write(stream, CompactSdkReferences(compiledLib.Program!), libSrc, modName)"),
    ("AppEmitter.Write(stream, compiled.Program!, entrySrc, appModule)",
     "AppEmitter.Write(stream, CompactSdkReferences(compiled.Program!), entrySrc, appModule)"),
    ("var libFiles = Directory.EnumerateFiles(realLibsDir, \"*.ns\", SearchOption.TopDirectoryOnly)",
     "RegisterPrecompiledLibraries(realLibsDir, projectDir, libOutputs, entryImports);\n            var libFiles = Directory.EnumerateFiles(realLibsDir, \"*.ns\", SearchOption.TopDirectoryOnly)"),
):
    if text.count(original) != 1:
        raise SystemExit(f"Canonical compiler integration contract changed: {original}")
    text = text.replace(original, android)
# Android calls only BuildInternal, leaving desktop console commands out of the AOT assembly.
begin = text.index("    internal static int New(")
end = text.index("    private static (bool Ok, BuiltProject? Built, int ExitCode) BuildInternal")
Path(sys.argv[2]).write_text(text[:begin] + text[end:])
ir = Path(sys.argv[3]).read_text()
original = """System.Text.Json.JsonSerializer.Serialize(new
    {
        Convention, Receiver, Destination, Explicit
    })"""
replacement = """System.Text.Json.JsonSerializer.Serialize(
        new AndroidSignature(Convention, Receiver, Destination, Explicit), AndroidIrJson.Default.AndroidSignature)"""
if ir.count(original) != 1:
    raise SystemExit("Canonical signature serialization contract changed")
Path(sys.argv[4]).write_text(ir.replace(original, replacement))
unicode = Path(sys.argv[5]).read_text()
replacements = {
    '"I\\u0307".Normalize(NormalizationForm.FormC)': 'AndroidNormalization.Normalize("I\\u0307")',
    '"x\\u0301\\U00010EFD".Normalize(NormalizationForm.FormC)': 'AndroidNormalization.Normalize("x\\u0301\\U00010EFD")',
    'text.Normalize(NormalizationForm.FormC)': 'AndroidNormalization.Normalize(text)',
    'canonical.ToString().Normalize(NormalizationForm.FormC)': 'AndroidNormalization.Normalize(canonical.ToString())',
}
for original, replacement in replacements.items():
    if unicode.count(original) != 1:
        raise SystemExit(f"Canonical normalization contract changed: {original}")
    unicode = unicode.replace(original, replacement)
Path(sys.argv[6]).write_text(unicode)
PY
unicode_revision=1cb28a66ca79a0845e99433fd1056257456cef8b
unicode_checkout="$work/utf8proc"
if [[ ! -d "$unicode_checkout/.git" ]]; then
    git init -q "$unicode_checkout"
fi
if [[ "$(git -C "$unicode_checkout" rev-parse --verify HEAD 2>/dev/null || true)" != "$unicode_revision" ]]; then
    git -C "$unicode_checkout" fetch -q --depth=1 https://github.com/JuliaStrings/utf8proc.git "$unicode_revision"
    git -C "$unicode_checkout" checkout -q --detach FETCH_HEAD
fi
test "$(git -C "$unicode_checkout" rev-parse HEAD)" = "$unicode_revision"
mkdir -p "$work/assets"
cp "$unicode_checkout/LICENSE.md" "$work/assets/utf8proc-LICENSE.md"
cp .nopenscript/Runtime/fixtures/std_native.npm2 "$work/assets/"
sdk="$PWD/shared/src/main/cpp/nopenos/sdk"
rm -rf "$work/assets/nopen-sdk"
mkdir -p "$work/assets/nopen-sdk"
cp "$sdk"/api4.editor.json "$sdk"/os.*.npm2 "$work/assets/nopen-sdk/"
engine="$PWD/.android-ui/engine"
make -C "$engine" -j2 "NOPEN_SCRIPT=$PWD/.nopenscript" "DOTNET=$dotnet_bin" arayuz
ui="$work/assets/nopen-sdk"
cp "$engine/build/arayüz.nbl" "$engine/build/nopen.ui.tree.npm2" "$engine/ui/script/arayuz.ns" "$ui/"
NOPEN_COMPILER_DLL="$engine/build/compiler/Nopen.Compiler.dll" DOTNET_BIN="$dotnet_bin" \
    ./scripts/build-android-host-library.sh "$ui"
rm "$ui/android_host_manifest.h"
build_unicode() {
    local rid="$1" compiler="$2" archiver="$3"
    mkdir -p "$work/unicode/$rid"
    local destination="$work/unicode/$rid"
    "$compiler" -O2 -fPIC -fvisibility=hidden -DUTF8PROC_STATIC -I"$unicode_checkout" \
        -c "$unicode_checkout/utf8proc.c" -o "$destination/utf8proc.o"
    "$compiler" -O2 -fPIC -fvisibility=hidden -I"$unicode_checkout" \
        -c compiler-bridge/nopen_unicode.c -o "$destination/nopen_unicode.o"
    "$archiver" rcs "$destination/libnopen_unicode.a" "$destination/nopen_unicode.o" "$destination/utf8proc.o"
}
publish() {
    local rid="$1"
    shift
    "$dotnet_bin" publish "$work/Nopen.Android.Compiler.csproj" -c Release -r "$rid" \
        "-p:UpstreamCompiler=$upstream" "-p:AdaptedProjectCli=$work/ProjectCli.cs" "-p:AdaptedAppIr=$work/AppIr.cs" \
        "-p:AdaptedUnicode=$work/Unicode15.cs" "-p:UnicodeLibrary=$work/unicode/$rid/libnopen_unicode.a" \
        "-p:DocumentCompiler=$engine/tools/document/DocumentCompiler.cs" \
        "-p:RuntimeFrameworkVersion=$version" -o "$work/publish/$rid" "$@"
}
if [[ "${1:-}" == "--host" ]]; then
    build_unicode linux-x64 "${CC:-cc}" ar
    publish linux-x64
    exit
fi
ndk="${ANDROID_NDK_HOME:-${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}/ndk/27.2.12479018}"
llvm="$ndk/toolchains/llvm/prebuilt/linux-x86_64"
test -x "$llvm/bin/clang"
export PATH="$llvm/bin:$PATH"
for pair in 'android-x64 x86_64 x86_64' 'android-arm64 arm64-v8a aarch64'; do
    read -r rid abi triple <<< "$pair"
    build_unicode "$rid" "$llvm/bin/$triple-linux-android26-clang" "$llvm/bin/llvm-ar"
    publish "$rid" "-p:SysRoot=$llvm/sysroot"
    mkdir -p "$work/jniLibs/$abi"
    cp "$work/publish/$rid/libnopen_compiler.so" "$work/jniLibs/$abi/"
done
cp scripts/nopenscript-revision "$work/.compiler-revision"
cp scripts/nopenos-revision "$work/.sdk-revision"
