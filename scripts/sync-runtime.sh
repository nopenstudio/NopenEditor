#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
revision="$(<"$root/scripts/nopenscript-revision")"
checkout="$root/.nopenscript"
destination="$root/shared/src/main/cpp/upstream"
os_revision="$(<"$root/scripts/nopenos-revision")"
os_destination="$root/shared/src/main/cpp/nopenos"
if [[ -f "$destination/.nopen-revision" && "$(<"$destination/.nopen-revision")" == "$revision" &&
      -f "$destination/src/nopen_embed.c" && -f "$checkout/Compiler/Nopen.Compiler.csproj" &&
      "$(git -C "$checkout" rev-parse HEAD)" == "$revision" &&
      -f "$os_destination/.nopen-revision" && "$(<"$os_destination/.nopen-revision")" == "$os_revision" &&
      -f "$os_destination/sdk/api35.editor.json" ]]; then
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
git "${config[@]}" -C "$work/source" fetch -q --depth=1 https://github.com/nopenstudio/NopenScript.git "$revision"
git -C "$work/source" checkout -q --detach FETCH_HEAD
test "$(git -C "$work/source" rev-parse HEAD)" = "$revision"
mkdir "$work/runtime"
cp -R "$work/source/Runtime/include" "$work/source/Runtime/src" "$work/runtime/"
cp "$work/source/Runtime/CMakeLists.txt" "$work/runtime/"
printf '%s\n' "$revision" > "$work/runtime/.nopen-revision"
git init -q "$work/os-source"
git "${config[@]}" -C "$work/os-source" fetch -q --depth=1 https://github.com/nopenstudio/nopenos.git "$os_revision"
test "$(git -C "$work/os-source" rev-parse FETCH_HEAD)" = "$os_revision"
mkdir "$work/os"
git -C "$work/os-source" archive FETCH_HEAD api/v1 api/v2 api/v35 | tar -x -C "$work/os"
python3 "$work/os/api/v1/sdk/generate.py" "$work/os/sdk"
python3 "$work/os/api/v2/sdk/generate.py" "$work/os/sdk"
python3 "$work/os/api/v35/sdk/generate.py" "$work/os/sdk"
printf '%s\n' "$os_revision" > "$work/os/.nopen-revision"

if [[ -e "$checkout" && ( ! -f "$destination/.nopen-revision" ||
       "$(git -C "$checkout" rev-parse HEAD)" != "$(<"$destination/.nopen-revision")" ||
       -n "$(git -C "$checkout" status --porcelain)" ) ]]; then
    printf 'Local NopenScript changes require a separate checkout: %s\n' "$checkout" >&2
    exit 1
fi
for generated in "$destination" "$os_destination"; do
    if [[ -e "$generated" && ! -f "$generated/.nopen-revision" ]]; then
        printf 'Unmanaged source directory: %s\n' "$generated" >&2
        exit 1
    fi
done
if [[ -e "$checkout" ]]; then mv "$checkout" "$work/old-source"; fi
if [[ -e "$destination" ]]; then mv "$destination" "$work/old-runtime"; fi
if [[ -e "$os_destination" ]]; then mv "$os_destination" "$work/old-os"; fi
mv "$work/source" "$checkout"
mv "$work/runtime" "$destination"
mv "$work/os" "$os_destination"
