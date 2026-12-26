#!/usr/bin/env bash
# Called only after the release job has checked the signed APK and published the same digest.
# Keep the raw fallback on a separate branch, leaving main and all source tags untouched.
set -euo pipefail
tag=$1
apk=$2
[[ "$tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+-rc\.[1-9][0-9]*$ ]]
size=$(stat -c %s "$apk")
(( size > 0 && size < 100 * 1024 * 1024 ))
digest=sha256:$(sha256sum "$apk" | cut -d' ' -f1)
name=DementreDrive-test.apk
index=$(jq -cn --arg tag "$tag" --arg name "$name" --arg digest "$digest" --argjson size "$size" \
    '[{tag_name:$tag,draft:false,prerelease:true,assets:[{name:$name,state:"uploaded",size:$size,digest:$digest}]}]')
parent=()
remote=$(git ls-remote origin refs/heads/updates)
if [[ -n "$remote" ]]; then
    git fetch --no-tags --depth=1 --filter=blob:limit=4096 origin refs/heads/updates
    old=$(git rev-parse FETCH_HEAD)
    previous=$(git show "$old:releases.json" | jq -er '.[0].tag_name')
    [[ "$previous" =~ ^v[0-9]+\.[0-9]+\.[0-9]+-rc\.[1-9][0-9]*$ ]]
    if [[ "$previous" == "$tag" ]]; then
        test "$(git show "$old:releases.json")" = "$index"
        exit 0
    fi
    test "$(printf '%s\n%s\n' "$previous" "$tag" | sort -V | tail -1)" = "$tag"
    parent=(-p "$old")
fi
json=$(printf '%s\n' "$index" | git hash-object -w --stdin)
binary=$(git hash-object -w -- "$apk")
tree=$(printf '100644 blob %s\treleases.json\n100644 blob %s\t%s-%s\n' "$json" "$binary" "$tag" "$name" | git mktree)
commit=$(git -c user.name='github-actions[bot]' -c user.email='41898282+github-actions[bot]@users.noreply.github.com' \
    commit-tree "$tree" "${parent[@]}" -m "Publish verified $tag update fallback [skip ci]")
git push origin "$commit:refs/heads/updates"
