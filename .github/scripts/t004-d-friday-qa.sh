#!/usr/bin/env bash
set -euo pipefail
api=$1
test "$api" = 26 || test "$api" = 35
test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = "$api"
pkg=com.hader.attendance
test -z "$(adb shell pm list packages "$pkg" | tr -d '\r')"
mkdir -p friday-qa
adb shell getprop ro.build.fingerprint | tr -d '\r' > friday-qa/emulator.txt
adb install app/build/outputs/apk/debug/app-debug.apk | tee friday-qa/install-app.txt
adb install app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk | tee friday-qa/install-test.txt
run_case() {
    local state=$1 file="friday-qa/$1.txt"
    timeout 120 adb shell am instrument -w -e fridayPermission "$state" -e class "$pkg.FridayReminderQaTest#ownerReminderRespectsPermissionAndClockChanges" "$pkg.test/androidx.test.runner.AndroidJUnitRunner" | tr -d '\r' | tee "$file"
    test "$(grep -Fxc 'OK (1 test)' "$file")" = 1
    if grep -Eq 'FAILURES|INSTRUMENTATION_FAILED|INSTRUMENTATION_STATUS_CODE: -[12]|Process crashed|shortMsg=' "$file"; then
        exit 1
    fi
}
if [ "$api" = 35 ]; then
    adb shell pm revoke "$pkg" android.permission.POST_NOTIFICATIONS
    run_case denied
    adb shell pm grant "$pkg" android.permission.POST_NOTIFICATIONS
fi
run_case granted
printf 'FRIDAY_RECEIVER_QA_PASS API%s\n' "$api" | tee friday-qa/result.txt
