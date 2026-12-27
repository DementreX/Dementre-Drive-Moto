#!/usr/bin/env bash
# Only for the disposable Android emulators. Drive must come back without a second am start.
set -euo pipefail
app=drive.dementre
pid() { adb shell pidof "$app" | tr -d '\r' || true; }
original=$(pid)
test -n "$original"
echo "Dashboard process before sleep: $original"
adb shell input keyevent KEYCODE_SLEEP
trap 'adb shell input keyevent KEYCODE_WAKEUP; adb shell wm dismiss-keyguard' EXIT
for attempt in {1..40}; do
    sleep 1
    if [[ "$(pid)" != "$original" ]]; then break; fi
done
adb shell dumpsys activity services "$app" > "$RUNNER_TEMP/drive-sleep.txt"
if [[ "$(pid)" == "$original" ]] || grep -E 'ServiceRecord.*(AapService|GpsLocationService|FloatingButtonService)' "$RUNNER_TEMP/drive-sleep.txt"; then
    adb shell dumpsys power | grep -E 'mWakefulness=|mIsPowered=' || true
    adb shell dumpsys activity activities | grep -E 'mResumedActivity|drive.dementre/.Dashboard' | head -10 || true
    echo "The old process or a receiver service survived sleep" >&2
    exit 1
fi
echo "The original process ended and no receiver service remains"
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
trap - EXIT
for attempt in {1..10}; do
    sleep 1
    if adb shell uiautomator dump /sdcard/drive-unlock.xml >/dev/null &&
            adb exec-out cat /sdcard/drive-unlock.xml > "$RUNNER_TEMP/drive-unlock.xml" &&
            grep -q 'package="drive.dementre"' "$RUNNER_TEMP/drive-unlock.xml" &&
            grep -q 'text="CarPlay"' "$RUNNER_TEMP/drive-unlock.xml"; then
        restored=$(pid)
        test -n "$restored" && test "$original" != "$restored"
        echo "Android restored Drive automatically after unlock in process $restored"
        exit 0
    fi
done
adb shell dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity|drive.dementre' |head -12 || true
adb logcat -d -b crash -t 45 || true
echo "Drive did not resume after screen unlock" >&2
exit 1
