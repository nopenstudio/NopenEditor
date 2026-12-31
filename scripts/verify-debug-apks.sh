#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
tools="${ANDROID_HOME:-${ANDROID_SDK_ROOT:?Set ANDROID_HOME or ANDROID_SDK_ROOT}}/build-tools/35.0.0"
pair_certificate=""
for apk in app/build/outputs/apk/debug/app-debug.apk runtime-app/build/outputs/apk/debug/runtime-app-debug.apk; do
    "$tools/zipalign" -c -P 16 4 "$apk"
    certificate="$("$tools/apksigner" verify --print-certs "$apk" | awk -F ': ' '/certificate SHA-256 digest:/ { print $2 }')"
    [[ "$certificate" =~ ^[[:xdigit:]]{64}$ ]]
    if [[ -n "$pair_certificate" && "$pair_certificate" != "$certificate" ]]; then
        printf 'APK signer differs: %s\n' "$apk" >&2
        exit 1
    fi
    pair_certificate="$certificate"
    printf 'APK_CERT_SHA256 %s %s\n' "$apk" "$certificate"
    python3 - "$apk" <<'PY'
import json
import struct
import sys
from zipfile import ZipFile

path = sys.argv[1]
with ZipFile(path, metadata_encoding="utf-8") as apk:
    entries = [name for name in apk.namelist() if name.startswith("lib/") and name.endswith(".so")]
    for abi in ("arm64-v8a", "x86_64"):
        assert f"lib/{abi}/libnopen_runtime.so" in entries, f"missing {abi} runtime"
        assert f"lib/{abi}/libnopen_jni.so" in entries, f"missing {abi} jni"
        if path.startswith("app/"):
            assert f"lib/{abi}/libnopen_compiler.so" in entries, f"missing {abi} compiler"
    if path.startswith("app/"):
        providers = json.loads(apk.read("assets/nopen-sdk/api4.editor.json"))["providers"]
        assert len(providers) == 20 and sum(map(len, providers.values())) == 273
        assert "os.ag" in providers and len(providers["os.ag"]) == 34
        assert "os.dosya.sistem" in providers and len(providers["os.dosya.sistem"]) == 15
        assert "os.surec" in providers and len(providers["os.surec"]) == 15
        assert "os.ucbirim" in providers and len(providers["os.ucbirim"]) == 7
        assert "os.us" in providers and len(providers["os.us"]) == 12
        assert all(f"assets/nopen-sdk/{provider}.npm2" in apk.namelist() for provider in providers)
        for name in ("arayüz.nbl", "bildirim.nbl", "nopen.ui.tree.npm2", "nopen.android.npm2", "arayuz.ns"):
            assert apk.getinfo(f"assets/nopen-sdk/{name}").file_size > 0, name
        print("APK_BUILTIN_LIBRARIES PASS arayüz.nbl bildirim.nbl")
        print("APK_SDK PASS providers=20 verbs=273")
    for name in entries:
        elf = apk.read(name)
        assert elf[:6] == b"\x7fELF\x02\x01", name
        offset = struct.unpack_from("<Q", elf, 32)[0]
        size, count = struct.unpack_from("<HH", elf, 54)
        all_loads = []
        for index in range(count):
            segment = offset + index * size
            if struct.unpack_from("<I", elf, segment)[0] != 1:
                continue
            file_offset, address = struct.unpack_from("<QQ", elf, segment + 8)
            alignment = struct.unpack_from("<Q", elf, segment + 48)[0]
            assert alignment >= 16384 and (address - file_offset) % 16384 == 0, name
            all_loads.append(alignment)
        assert all_loads, name
        print(f"ELF_16K PASS {name} PT_LOAD={len(all_loads)} min_align={min(all_loads)}")
PY
    (
        cd "$(dirname "$apk")"
        artifact="$(basename "$apk")"
        sha256sum "$artifact" | tee "$artifact.sha256"
        sha256sum -c "$artifact.sha256"
    )
    printf 'APK_ZIP_16K_AND_SIGNATURE PASS %s\n' "$apk"
done
printf 'APK_SIGNER_MATCH PASS %s\n' "$pair_certificate"
