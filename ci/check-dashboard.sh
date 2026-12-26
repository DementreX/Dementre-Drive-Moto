#!/usr/bin/env bash
set -euo pipefail

expected_text=$1
adb shell am start -W -n drive.dementre/.Dashboard
screen=$(adb shell wm size | tr -d '\r' | sed -n 's/.*size: \([0-9]*x[0-9]*\)$/\1/p' | tail -1)
for attempt in {1..6}; do
    if adb shell uiautomator dump /sdcard/dementre-window.xml >/dev/null &&
        adb exec-out cat /sdcard/dementre-window.xml > "$RUNNER_TEMP/dementre-window.xml"; then
        if grep -Fq "text=\"$expected_text\"" "$RUNNER_TEMP/dementre-window.xml"; then
            echo "Dashboard displayed $expected_text on attempt $attempt"
            exit 0
        fi
        # UI Automator only reports visible nodes. The setup button can fall below the fold.
        if [[ $attempt -ge 2 && $screen =~ ^[0-9]+x[0-9]+$ ]] &&
                grep -Fq 'package="drive.dementre"' "$RUNNER_TEMP/dementre-window.xml"; then
            x=$((${screen%x*} / 2))
            height=${screen#*x}
            adb shell input swipe "$x" "$((height * 3 / 4))" "$x" "$((height / 3))" 450
        fi
    fi
    sleep 2
done
echo "Dashboard did not display: $expected_text" >&2
grep -o 'text="[^"]*"' "$RUNNER_TEMP/dementre-window.xml" | head -30 >&2 || true
adb shell dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity' >&2 || true
adb logcat -d -b crash -t 60 >&2 || true
exit 1
