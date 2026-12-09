#!/usr/bin/env bash
# Disposable API35 DEBUG-only rehearsal; never stable signing or device acceptance.
set -euo pipefail
report=debug-upgrade-report
pkg=com.hader.attendance
runner="$pkg.test/androidx.test.runner.AndroidJUnitRunner"
test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = 35
adb shell getprop ro.build.fingerprint | tr -d '\r' > "$report/emulator.txt"
pm=$(adb shell pm list packages "$pkg" | tr -d '\r')
test -z "$pm"
function qa() {
  local stage=$1
  timeout 180 adb shell am instrument -w -e class "$pkg.StableUpdateQaTest#$stage" "$runner" | tr -d '\r' | tee "$report/$stage.txt"
  test "$(grep -Fxc 'OK (1 test)' "$report/$stage.txt")" = 1
  if grep -Eq 'FAILURES|INSTRUMENTATION_FAILED|INSTRUMENTATION_STATUS_CODE: -[12]|Process crashed|shortMsg=' "$report/$stage.txt"; then
    exit 1
  fi
}
adb install historical-seed/app/build/outputs/apk/debug/app-debug.apk | tee "$report/install-baseline.txt"
adb install historical-seed/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk | tee "$report/install-seed.txt"
qa seed
before=$(adb shell dumpsys package "$pkg" | sed -n '/firstInstallTime=/{s/^[[:space:]]*//;p;}' | tr -d '\r')
test -n "$before"
adb install -r app/build/outputs/apk/debug/app-debug.apk | tee "$report/update-in-place.txt"
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk | tee "$report/install-verify.txt"
after=$(adb shell dumpsys package "$pkg" | sed -n '/firstInstallTime=/{s/^[[:space:]]*//;p;}' | tr -d '\r')
test "$before" = "$after"
printf '%s\n%s\n' "$before" "$after" > "$report/first-install-time.txt"
qa verify
printf 'DEBUG_ONLY_UPGRADE_PASS\n' | tee "$report/result.txt"
