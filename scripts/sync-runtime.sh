#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
revision="$(<"$root/scripts/nopenscript-revision")"
checkout="$root/.nopenscript"
destination="$root/shared/src/main/cpp/upstream"
if [[ -f "$destination/.nopen-revision" && "$(<"$destination/.nopen-revision")" == "$revision" &&
      -f "$destination/src/nopen_embed.c" && -f "$checkout/Compiler/Nopen.Compiler.csproj" &&
      "$(git -C "$checkout" rev-parse HEAD)" == "$revision" ]]; then
    exit 0
fi

work="$(mktemp -d "$root/shared/src/main/cpp/.nopen-sync.XXXXXXXX")"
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
    config=(-c credential.helper=)
    export GIT_ASKPASS="$work/askpass" GIT_TERMINAL_PROMPT=0
else
    config=()
fi
git init -q "$work/source"
source_repo="${NOPEN_SCRIPT_DIR:-https://github.com/nopenstudio/NopenScript.git}"
git "${config[@]}" -C "$work/source" fetch -q --depth=1 "$source_repo" "$revision"
git -C "$work/source" checkout -q --detach FETCH_HEAD
test "$(git -C "$work/source" rev-parse HEAD)" = "$revision"
mkdir "$work/runtime"
cp -R "$work/source/Runtime/include" "$work/source/Runtime/src" "$work/runtime/"
cp "$work/source/Runtime/CMakeLists.txt" "$work/runtime/"
printf '%s\n' "$revision" > "$work/runtime/.nopen-revision"
if [[ -e "$checkout" || -e "$destination" ]]; then
    printf 'Move the prior generated sources aside before syncing %s.\n' "$revision" >&2
    exit 1
fi
mv "$work/source" "$checkout"
mv "$work/runtime" "$destination"
