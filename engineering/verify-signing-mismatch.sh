#!/usr/bin/env bash
# Negative APK signature test. This is not a migration procedure or a production signing workflow.
set -Eeuo pipefail
trap 'printf "Signing QA stopped at line %s\n" "$LINENO" >&2' ERR
umask 077
[[ $# == 2 && $1 == *.apk && $2 == *.apk && -r $1 && -r $2 ]] || {
  echo "Usage: ANDROID_SERIAL=emulator-PORT bash engineering/verify-signing-mismatch.sh DEBUG_APK QA_TEST_APK" >&2
  exit 2
}
[[ ${ANDROID_SERIAL:-} =~ ^emulator-[0-9]+$ ]] || { echo "A disposable emulator is required" >&2; exit 2; }
sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:?Android SDK is required}}
bt="$sdk/build-tools/35.0.0"
aapt="$bt/aapt"
apksigner="$bt/apksigner"
keytool="${JAVA_HOME:?Java 17 is required}/bin/keytool"
adb() { "$sdk/platform-tools/adb" -s "$ANDROID_SERIAL" "$@"; }
package=com.hader.attendance
runner="$package.test/androidx.test.runner.AndroidJUnitRunner"
app="$1"
test_apk="$2"
[[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
[[ "$(adb shell getprop sys.boot_completed | tr -d '\r')" == 1 ]]
api="$(adb shell getprop ro.build.version.sdk | tr -d '\r')"
[[ "$api" == 26 || "$api" == 35 ]]
installed="$(adb shell pm list packages "$package" | tr -d '\r')"
[[ -z "$installed" ]] || { echo "The emulator already has a HADER package; no packages were changed" >&2; exit 2; }

verify_package() {
  local expected="$1" report
  report="$("$aapt" dump badging "$2")"
  grep -Fq "package: name='$expected' " <<< "$report"
  grep -qx 'application-debuggable' <<< "$report"
}
single_certificate() {
  local report
  report="$("$apksigner" verify --verbose --print-certs "$1")"
  grep -qx 'Number of signers: 1' <<< "$report"
  awk '/^Signer #1 certificate SHA-256 digest: /{print $NF}' <<< "$report"
}
verify_package "$package" "$app"
# Test metadata must target the existing debug app. Never install an unknown test APK.
test_badging="$("$aapt" dump badging "$test_apk")"
grep -Fq "package: name='$package.test' " <<< "$test_badging"
test_manifest="$("$aapt" dump xmltree "$test_apk" AndroidManifest.xml)"
grep -Eq 'android:targetPackage\(0x[[:xdigit:]]+\)="com\.hader\.attendance"' <<< "$test_manifest"
original_cert="$(single_certificate "$app")"
test_cert="$(single_certificate "$test_apk")"
[[ "$original_cert" =~ ^[0-9a-f]{64}$ && "$test_cert" == "$original_cert" ]]

tmp="$(mktemp -d)"
trap 'rm -rf -- "$tmp"' EXIT
export HADER_QA_KEY_PASS
HADER_QA_KEY_PASS="$(python3 -c 'import secrets; print(secrets.token_hex(24))')"
"$keytool" -genkeypair -storetype PKCS12 -keystore "$tmp/unrelated-qa.p12" -alias disposable \
  -storepass:env HADER_QA_KEY_PASS -keypass:env HADER_QA_KEY_PASS \
  -dname 'CN=Disposable HADER negative signing QA' -keyalg RSA -keysize 2048 -validity 2 >/dev/null 2>&1
"$apksigner" sign --ks "$tmp/unrelated-qa.p12" --ks-key-alias disposable \
  --ks-pass env:HADER_QA_KEY_PASS --key-pass env:HADER_QA_KEY_PASS --v4-signing-enabled false \
  --out "$tmp/unrelated.apk" "$app"
unset HADER_QA_KEY_PASS
verify_package "$package" "$tmp/unrelated.apk"
unrelated_cert="$(single_certificate "$tmp/unrelated.apk")"
[[ "$unrelated_cert" =~ ^[0-9a-f]{64}$ && "$unrelated_cert" != "$original_cert" ]]

run_fixture() {
  local log="$tmp/$1.log"
  adb shell am instrument -w -r -e class "com.hader.attendance.StableUpdateQaTest#$1" "$runner" | tee "$log"
  grep -Fxq 'OK (1 test)' "$log"
  [[ "$(grep -c '^INSTRUMENTATION_STATUS_CODE: 0' "$log")" == 1 ]]
  ! grep -Eq 'FAILURES!!!|INSTRUMENTATION_FAILED|INSTRUMENTATION_RESULT: shortMsg=' "$log"
}

adb install --no-streaming "$app"
adb install --no-streaming "$test_apk"
run_fixture seedMismatchFixture
if adb install --no-streaming -r "$tmp/unrelated.apk" > "$tmp/rejection.log" 2>&1; then
  cat "$tmp/rejection.log"
  echo "Expected unrelated certificate to be rejected" >&2
  exit 1
fi
cat "$tmp/rejection.log"
grep -Fq 'INSTALL_FAILED_UPDATE_INCOMPATIBLE' "$tmp/rejection.log"
run_fixture verifyMismatchFixture
printf 'PASS API%s: unrelated signer rejected; SQLite, owner, roster and Keystore retained.\n' "$api"
