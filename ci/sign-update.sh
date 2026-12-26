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
  --key-pass env:KEY_PASSWORD --v1-signing-enabled false --v4-signing-enabled false --out "$output" "$input"
bash ci/verify-update.sh "$input" "$output" "$tag"
