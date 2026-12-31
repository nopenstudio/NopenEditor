#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
: "${NOPEN_COMPILER_DLL:?Set the canonical NopenScript compiler assembly}"
destination="${1:-build/android-host}"
python3 scripts/android-host-manifest.py "$destination"
"${DOTNET_BIN:-dotnet}" "$NOPEN_COMPILER_DLL" compile shared/src/main/nopenscript/bildirim.ns --katı \
    -o "$destination/bildirim.nbl" --module bildirim \
    --native-manifest "$destination/nopen.android.npm2" \
    --native-import "Android.bildirim gönder" nopen.android "bildirim gönder" \
    --native-import "Android.bildirim temizle" nopen.android "bildirim temizle" \
    --native-import "Android.özel oku" nopen.android "özel oku" \
    --native-import "Android.özel yaz" nopen.android "özel yaz" \
    --export gönder --export "bildirim gönder" --export kaldır --export "tümünü temizle" --export "özel oku" --export "özel yaz"
