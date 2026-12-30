#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."

sync_checkout() {
    local repository="$1" revision="$2" destination="$3"
    if [[ ! -d "$destination/.git" ]]; then
        git init -q "$destination"
    fi
    if [[ "$(git -C "$destination" rev-parse --verify HEAD 2>/dev/null || true)" == "$revision" ]]; then
        return
    fi
    if [[ -n "$(git -C "$destination" status --porcelain)" ]]; then
        printf 'Local changes in %s require a separate checkout.\n' "$destination" >&2
        return 1
    fi
    git -C "$destination" fetch --quiet --depth=1 "https://github.com/$repository.git" "$revision"
    git -C "$destination" checkout --quiet --detach FETCH_HEAD
    test "$(git -C "$destination" rev-parse HEAD)" = "$revision"
}

sync_checkout nopenstudio/NopenEngine "$(<scripts/nopenengine-revision)" .android-ui/engine
sync_checkout freetype/freetype 42608f77f20749dd6ddc9e0536788eaad70ea4b5 .android-ui/freetype
