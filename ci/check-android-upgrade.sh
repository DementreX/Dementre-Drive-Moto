#!/usr/bin/env bash
# The emulator is disposable. Exercise Android's update path and check that application data survives.
set -euo pipefail
adb install -r build/outputs/apk/debug/DementreDrive-debug.apk
adb shell run-as drive.dementre mkdir -p files
adb shell run-as drive.dementre touch files/update-marker
adb install -r build/upgrade-fixtures/upgrade.apk
adb shell run-as drive.dementre test -f files/update-marker
adb shell dumpsys package drive.dementre > "$RUNNER_TEMP/updated-package.txt"
grep -q 'versionCode=2000000000' "$RUNNER_TEMP/updated-package.txt"
