#!/usr/bin/env bash
set -euo pipefail

expected_text=$1
adb shell am start -W -n drive.dementre/.Dashboard
for attempt in {1..5}; do
    if adb shell uiautomator dump /sdcard/dementre-window.xml >/dev/null &&
        adb exec-out cat /sdcard/dementre-window.xml > "$RUNNER_TEMP/dementre-window.xml" &&
        grep -Fq "text=\"$expected_text\"" "$RUNNER_TEMP/dementre-window.xml"; then
        exit 0
    fi
    sleep 2
done
echo "Dashboard did not display: $expected_text" >&2
adb shell dumpsys activity activities | grep mResumedActivity >&2 || true
exit 1
