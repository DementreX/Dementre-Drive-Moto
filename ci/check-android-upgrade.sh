#!/usr/bin/env bash
# The emulator is disposable. Installation can terminate the instrumented process, so verify
# both the installed version and application data from outside the application afterwards.
set -euo pipefail
adb install -r build/outputs/apk/debug/DementreDrive-debug.apk
adb install -r build/outputs/apk/androidTest/debug/DementreDrive-debug-androidTest.apk
adb shell run-as drive.dementre mkdir -p files
adb shell run-as drive.dementre touch files/update-marker
adb shell appops set drive.dementre REQUEST_INSTALL_PACKAGES allow
adb shell am instrument -w -e exerciseInstall true \
  -e class 'drive.dementre.UpdateIntegrationTest#verifiesCachesAndSharesARealSignedUpgrade' \
  drive.dementre.test/androidx.test.runner.AndroidJUnitRunner || true
for attempt in {1..20}; do
    adb shell dumpsys package drive.dementre > "$RUNNER_TEMP/updated-package.txt"
    if grep -q 'versionCode=2000000000' "$RUNNER_TEMP/updated-package.txt"; then
        adb shell run-as drive.dementre test -f files/update-marker
        exit 0
    fi
    sleep 1
done
echo "Android did not install the staged test update" >&2
exit 1
