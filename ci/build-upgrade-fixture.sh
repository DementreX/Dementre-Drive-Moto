#!/usr/bin/env bash
set -euo pipefail
# Use the same CI signing identity for both packages, but a strictly newer test-only version.
gradle -PdriveVersionName=99.0.0 -PdriveVersionCode=2000000000 :assembleDebug
mkdir -p build/upgrade-fixtures
cp build/outputs/apk/debug/DementreDrive-debug.apk build/upgrade-fixtures/upgrade.apk
gradle :assembleDebug :assembleDebugAndroidTest
