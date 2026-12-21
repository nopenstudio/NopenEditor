#!/usr/bin/env bash
set -euo pipefail

repo='https://github.com/nopenstudio/NopenScript.git'
tag='v1.0.0'
revision='e6debc04ef219151ae88dc354b854883bf48b2a9'
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
destination="$root/app/src/main/cpp/upstream"
if [[ -f "$destination/.nopen-revision" ]] &&
   [[ "$(<"$destination/.nopen-revision")" == "$revision" ]] &&
   [[ -f "$destination/include/nopen_embed.h" && -f "$destination/src/nopen_embed.c" ]]; then
    printf 'Nopen runtime already synchronized at %s\n' "$revision"
    exit 0
fi
if [[ -e "$destination" ]]; then
    printf 'Move the existing runtime directory aside before syncing: %s\n' "$destination" >&2
    exit 1
fi

work="$(mktemp -d "$root/app/src/main/cpp/.nopen-sync.XXXXXXXX")"
trap 'rm -r -- "$work"' EXIT
if [[ -n "${NOPEN_RUNTIME_TOKEN:-}" ]]; then
    cat > "$work/askpass" <<'ASKPASS'
#!/usr/bin/env bash
case "$1" in
    *Username*) printf '%s\n' x-access-token ;;
    *Password*) printf '%s\n' "$NOPEN_RUNTIME_TOKEN" ;;
esac
ASKPASS
    chmod 700 "$work/askpass"
    GIT_ASKPASS="$work/askpass" GIT_TERMINAL_PROMPT=0 git -c credential.helper= \
        clone --depth 1 --branch "$tag" "$repo" "$work/source"
else
    git clone --depth 1 --branch "$tag" "$repo" "$work/source"
fi
actual="$(git -C "$work/source" rev-parse HEAD)"
if [[ "$actual" != "$revision" ]]; then
    printf 'Unexpected %s revision: %s\n' "$tag" "$actual" >&2
    exit 1
fi
mkdir -p "$work/runtime"
cp -R "$work/source/Runtime/include" "$work/source/Runtime/src" "$work/runtime/"
cp "$work/source/Runtime/CMakeLists.txt" "$work/runtime/"
printf '%s\n' "$revision" > "$work/runtime/.nopen-revision"
mv "$work/runtime" "$destination"
