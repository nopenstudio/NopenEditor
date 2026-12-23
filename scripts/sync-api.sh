#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
revision="$(<"$root/scripts/nopenos-revision")"
destination="$root/shared/src/main/cpp/nopenos"
if [[ -f "$destination/.nopen-revision" && "$(<"$destination/.nopen-revision")" == "$revision" ]]; then exit 0; fi
work="$(mktemp -d "$root/shared/src/main/cpp/.api-sync.XXXXXXXX")"
trap 'rm -r -- "$work"' EXIT
if [[ -n "${NOPEN_API_TOKEN:-${NOPEN_RUNTIME_TOKEN:-}}" ]]; then
    export NOPEN_API_READ_TOKEN="${NOPEN_API_TOKEN:-$NOPEN_RUNTIME_TOKEN}"
    cat > "$work/askpass" <<'ASKPASS'
#!/usr/bin/env bash
case "$1" in
    *Username*) printf '%s\n' x-access-token ;;
    *Password*) printf '%s\n' "$NOPEN_API_READ_TOKEN" ;;
esac
ASKPASS
    chmod 700 "$work/askpass"
    config=(-c credential.helper=)
    export GIT_ASKPASS="$work/askpass" GIT_TERMINAL_PROMPT=0
else
    config=()
fi
git init -q "$work/source"
git "${config[@]}" -C "$work/source" fetch -q --depth=1 "${NOPEN_OS_DIR:-https://github.com/nopenstudio/nopenos.git}" "$revision"
git -C "$work/source" checkout -q --detach FETCH_HEAD
test "$(git -C "$work/source" rev-parse HEAD)" = "$revision"
mkdir "$work/api"
cp -R "$work/source/api" "$work/api/"
printf '%s\n' "$revision" > "$work/api/.nopen-revision"
if [[ -e "$destination" ]]; then printf 'Move prior API sources aside before syncing.\n' >&2; exit 1; fi
mv "$work/api" "$destination"
