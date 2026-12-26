#!/usr/bin/env bash
# Verify both the offline and the GitHub-hosted signing paths before any release is published.
set -euo pipefail
input=$1
output=$2
tag=$3
tools="$ANDROID_HOME/build-tools/34.0.0"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
expected_signer=bf21ed824dcbc9f54fbcc6d699a63fb4e5cb6a31367fb5c7966b635eafed4663

signer() {
  "$tools/apksigner" verify --print-certs "$1" |
    sed -n 's/^Signer #[0-9]* certificate SHA-256 digest: //p'
}

metadata() {
  "$tools/aapt" dump badging "$1" |
    sed -n "s/^package: name='\([^']*\)' versionCode='\([^']*\)' versionName='\([^']*\)'.*/\1 \2 \3/p"
}

if [[ "$(signer "$output")" != "$expected_signer" ]]; then
  echo 'Unexpected APK signing certificate' >&2
  exit 1
fi
"$tools/zipalign" -c 4 "$output"
read -r package code version < <(metadata "$output")
test "v$version" = "$tag"
test "$package" = drive.dementre

# APK Signature Schemes v2 and v3 sign the archive without adding files to it.
python3 - "$input" "$output" <<'PY'
import sys
import zipfile

with zipfile.ZipFile(sys.argv[1]) as built, zipfile.ZipFile(sys.argv[2]) as signed:
    if built.namelist() != signed.namelist():
        raise SystemExit("Signed APK entries do not match the tested artifact")
    for source, target in zip(built.infolist(), signed.infolist()):
        if (source.file_size != target.file_size or source.compress_type != target.compress_type
                or built.read(source) != signed.read(target)):
            raise SystemExit("Signed APK contents differ from the tested artifact")
PY

# RC1 and RC2 predate the persistent release key.
gh api --paginate "repos/$GH_REPO/releases?per_page=100" --jq '.[] | select(.draft == false) | .tag_name' > "$work/tags"
while IFS= read -r previous; do
  [[ "$previous" =~ ^v[0-9]+\.[0-9]+\.[0-9]+(-rc\.[0-9]+)?$ ]] || continue
  case "$previous" in v1.0.0-rc.1|v1.0.0-rc.2) continue ;; esac
  asset=DementreDrive.apk
  [[ "$previous" != *-rc.* ]] || asset=DementreDrive-test.apk
  gh release download "$previous" --repo "$GH_REPO" --pattern "$asset" --dir "$work"
  test "$expected_signer" = "$(signer "$work/$asset")" || { echo "Signing identity differs from $previous" >&2; exit 1; }
  read -r _ previous_code _ < <(metadata "$work/$asset")
  test "$code" -gt "$previous_code" || { echo "Increase versionCode above $previous" >&2; exit 1; }
  break
done < "$work/tags"
sha256sum "$output"
