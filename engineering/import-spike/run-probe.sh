#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p reports
# Install already-built APKs. Avoid a second Gradle daemon competing for RAM
# with the API26 emulator. Bound every shell call and record its status.
timeout 30 adb wait-for-device
diagnostic() {
  local name="$1"; shift
  local status=0
  timeout 15 "$@" >"reports/$name.txt" 2>&1 || status=$?
  printf '%s exit=%s\n' "$name" "$status" | tee -a reports/device-setup.txt
}
diagnostic logcat-clear adb logcat -c
diagnostic airplane-setting adb shell settings put global airplane_mode_on 1
diagnostic airplane-broadcast adb shell am broadcast -a android.intent.action.AIRPLANE_MODE --ez state true
diagnostic wifi-disable adb shell svc wifi disable
diagnostic data-disable adb shell svc data disable
diagnostic wifi-state adb shell settings get global wifi_on
diagnostic mobile-state adb shell settings get global mobile_data
diagnostic connectivity adb shell dumpsys connectivity
timeout 60 adb install -r probe/build/outputs/apk/debug/probe-debug.apk | tee reports/install-app.txt
timeout 60 adb install -r probe/build/outputs/apk/androidTest/debug/probe-debug-androidTest.apk | tee reports/install-test.txt
grep -Fx Success reports/install-app.txt
grep -Fx Success reports/install-test.txt
set +e
timeout 900 adb shell am instrument -w -r com.hader.spike.test/androidx.test.runner.AndroidJUnitRunner >reports/instrumentation-raw.txt 2>&1
status=$?
set -e
cat reports/instrumentation-raw.txt
diagnostic engine-metrics adb logcat -b main -d -s HaderSpike:I
cat reports/engine-metrics.txt
# Instrumentation shell may return 0 despite assertion failures. Require both
# terminal result and every expected test, no ignored/assumption status.
python3 verify-instrumentation.py "$status"
