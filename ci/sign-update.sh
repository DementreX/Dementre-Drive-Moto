#!/usr/bin/env bash
# Sign only the already-built, unsigned release binary. The same key serves both update channels.
set -euo pipefail
input=$1
output=$2
tag=$3
: "${STORE:?Configure RELEASE_KEYSTORE_BASE64 for the release environment}"
: "${STORE_PASSWORD:?Configure RELEASE_STORE_PASSWORD}"
: "${KEY_ALIAS:?Configure RELEASE_KEY_ALIAS}"
: "${KEY_PASSWORD:?Configure RELEASE_KEY_PASSWORD}"
tools="$ANDROID_HOME/build-tools/34.0.0"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
umask 077
printf '%s' "$STORE" | base64 -d > "$work/store"
"$tools/apksigner" sign --ks "$work/store" --ks-key-alias "$KEY_ALIAS" --ks-pass env:STORE_PASSWORD \
  --key-pass env:KEY_PASSWORD --out "$output" "$input"
"$tools/apksigner" verify --verbose "$output"
# aapt ships alongside apksigner in the selected Android Build Tools.
metadata() {
  "$tools/aapt" dump badging "$1" | sed -n "s/^package: name='\([^']*\)' versionCode='\([^']*\)' versionName='\([^']*\)'.*/\1 \2 \3/p"
}
read -r package code version < <(metadata "$output")
test "v$version" = "$tag"
test "$package" = drive.dementre
# RC1 and RC2 predate the persistent release key. After bootstrap, refuse a changed signer or rollback.
gh api --paginate "repos/$GH_REPO/releases?per_page=100" --jq '.[] | select(.draft == false) | .tag_name' > "$work/tags"
while IFS= read -r previous; do
  [[ "$previous" =~ ^v[0-9]+\.[0-9]+\.[0-9]+(-rc\.[0-9]+)?$ ]] || continue
  case "$previous" in v1.0.0-rc.1|v1.0.0-rc.2) continue ;; esac
  asset=DementreDrive.apk
  [[ "$previous" != *-rc.* ]] || asset=DementreDrive-test.apk
  gh release download "$previous" --repo "$GH_REPO" --pattern "$asset" --dir "$work"
  signer() { "$tools/apksigner" verify --print-certs "$1" | sed -n 's/^Signer #[0-9]* certificate SHA-256 digest: //p' | sort; }
  previous_signer=$(signer "$work/$asset")
  test -n "$previous_signer"
  test "$previous_signer" = "$(signer "$output")" || { echo "Signing identity differs from $previous" >&2; exit 1; }
  read -r _ previous_code _ < <(metadata "$work/$asset")
  test "$code" -gt "$previous_code" || { echo "Increase versionCode above $previous" >&2; exit 1; }
  break
done < "$work/tags"
