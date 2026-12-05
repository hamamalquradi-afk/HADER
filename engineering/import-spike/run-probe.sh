#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p reports
# API26 can reject clearing its log buffer. Never let logging block the tests.
adb wait-for-device
adb logcat -c > reports/logcat-clear.txt 2>&1 || true
adb shell svc wifi disable
adb shell svc data disable
adb shell settings get global wifi_on > reports/wifi-state.txt
adb shell settings get global mobile_data > reports/mobile-state.txt
# Device settings and manifest checks are separate; don't claim airplanemode
# or all interfaces disconnected solely from these commands.
set +e
gradle --no-daemon :probe:connectedDebugAndroidTest
status=$?
adb logcat -d -s HaderSpike:I > reports/engine-metrics.txt 2>reports/logcat-read-error.txt
log_status=$?
set -e
cat reports/engine-metrics.txt
if [[ "$log_status" != 0 ]]; then echo "Metric log capture failed; inspect XML"; exit 1; fi
exit "$status"
