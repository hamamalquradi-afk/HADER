#!/usr/bin/env bash
set -euo pipefail
mkdir -p draft-qa
test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = 35
adb shell getprop ro.build.fingerprint | tr -d '\r' | tee draft-qa/emulator.txt
bash .github/scripts/gradle-retry-429.sh --no-daemon --console=plain :app:connectedDebugAndroidTest
python3 .github/scripts/verify-t004-e-draft-results.py app/build/outputs/androidTest-results/connected | tee draft-qa/instrumentation-summary.json
apk=app/build/outputs/apk/debug/app-debug.apk
aapt="$ANDROID_HOME/build-tools/35.0.0/aapt"
test -s "$apk"
test "$(stat -c '%s' "$apk")" -le 8000000
"$aapt" dump badging "$apk" > draft-qa/apk-badging.txt
grep -F "package: name='com.hader.attendance'" draft-qa/apk-badging.txt
grep -Fx "sdkVersion:'26'" draft-qa/apk-badging.txt
grep -Fx "targetSdkVersion:'35'" draft-qa/apk-badging.txt
if grep -Fq 'android.permission.INTERNET' draft-qa/apk-badging.txt; then
  echo 'Unexpected runtime INTERNET permission' >&2
  exit 1
fi
sha256sum "$apk" | tee draft-qa/apk-sha256.txt
stat -c '%s' "$apk" | tee draft-qa/apk-size.txt
bash .github/scripts/check-t004-e-pdf-saf.sh

bash .github/scripts/check-t004-e-performance.sh
