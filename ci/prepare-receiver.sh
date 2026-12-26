#!/usr/bin/env bash
# Materialize only the upstream runtime sources. Never import upstream signing or build configuration.
set -euo pipefail
cd "$(dirname "$0")/.."
commit=96049381a7450c70efab8110d40a123a143edb40
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
source_dir=${1:-"$work/ohu"}
if [[ $# == 0 ]]; then
    git clone --quiet --branch v.4.2.2 --depth 1 --single-branch https://github.com/andreknieriem/open-headunit.git "$source_dir"
fi
test "$(git -C "$source_dir" rev-parse HEAD)" = "$commit"
mkdir "$work/source"
git -C "$source_dir" archive "$commit" app/src/main app/src/playstore/java contract/src/main/java LICENSE COPYRIGHT_MICHAEL_REID_GPLv3AFFERO.txt CHANGELOG.md | tar -xf - -C "$work/source"
if [[ -s headunit/integration.patch ]]; then
    (cd "$work/source" && git apply --whitespace=error -) < headunit/integration.patch
fi
mv "$work/source/app/src/main/java/com/andrerinas/openheadunit/aap/protocol/proto" "$work/source/protocol"
mkdir -p "$work/source/notices"
mv "$work/source"/{LICENSE,COPYRIGHT_MICHAEL_REID_GPLv3AFFERO.txt,CHANGELOG.md} "$work/source/notices/"
echo "$commit" > "$work/source/revision"
if [[ -d headunit/upstream ]]; then
    mv headunit/upstream "$work/previous"
fi
mv "$work/source" headunit/upstream
