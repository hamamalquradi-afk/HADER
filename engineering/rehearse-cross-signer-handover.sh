#!/usr/bin/env bash
# Disposable two-emulator rehearsal only. No release keys, no uninstall, no real records.
set -euo pipefail
umask 077
[[ $# == 4 && $1 =~ ^emulator-[0-9]+$ && $2 =~ ^emulator-[0-9]+$ && $1 != "$2" ]] || {
 echo "Usage: $0 SENDER_EMULATOR RECIPIENT_EMULATOR DEBUG_APK QA_TEST_APK" >&2; exit 2;
}
a="$1"; b="$2"; app="$3"; test_apk="$4"
sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:?Android SDK is required}}
bt="$sdk/build-tools/35.0.0"; pkg=com.hader.attendance
adb() { "$sdk/platform-tools/adb" "$@"; }
for serial in "$a" "$b"; do
 [[ "$(adb -s "$serial" shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
 [[ "$(adb -s "$serial" shell getprop sys.boot_completed | tr -d '\r')" == 1 ]]
 [[ -z "$(adb -s "$serial" shell pm list packages "$pkg" | tr -d '\r')" ]] || {
  echo "Only fresh HADER installations are allowed" >&2; exit 2;
 }
done
for spec in "$app:$pkg" "$test_apk:$pkg.test"; do
 apk=${spec%:*}; expected=${spec##*:}
 badging="$("$bt/aapt" dump badging "$apk")"
 grep -Fq "package: name='$expected' " <<< "$badging"
 grep -qx 'application-debuggable' <<< "$badging"
done
test_manifest="$("$bt/aapt" dump xmltree "$test_apk" AndroidManifest.xml)"
grep -Eq 'android:targetPackage\(0x[[:xdigit:]]+\)="com\.hader\.attendance"' <<< "$test_manifest"
certificate() {
 local report
 report="$("$bt/apksigner" verify --verbose --print-certs "$1")"
 grep -qx 'Number of signers: 1' <<< "$report"
 awk '/^Signer #1 certificate SHA-256 digest: /{print $NF}' <<< "$report"
}
ca="$(certificate "$app")"; [[ "$ca" =~ ^[0-9a-f]{64}$ && "$(certificate "$test_apk")" == "$ca" ]]
tmp="$(mktemp -d)"
trap 'rm -rf -- "$tmp"' EXIT
export HADER_LAB_SIGNING_PASS
HADER_LAB_SIGNING_PASS="$(python3 -c 'import secrets; print(secrets.token_hex(24))')"
"${JAVA_HOME:?Java 17 is required}/bin/keytool" -genkeypair -storetype PKCS12 -keystore "$tmp/recipient-qa.p12" \
 -alias qa-only -storepass:env HADER_LAB_SIGNING_PASS -keypass:env HADER_LAB_SIGNING_PASS \
 -dname 'CN=Disposable HADER handover fixture' -keyalg RSA -keysize 2048 -validity 2 >/dev/null 2>&1
sign() {
 "$bt/apksigner" sign --ks "$tmp/recipient-qa.p12" --ks-key-alias qa-only \
  --ks-pass env:HADER_LAB_SIGNING_PASS --key-pass env:HADER_LAB_SIGNING_PASS --v4-signing-enabled false \
  --out "$2" "$1"
}
sign "$app" "$tmp/app.apk"; sign "$test_apk" "$tmp/test.apk"
unset HADER_LAB_SIGNING_PASS
cb="$(certificate "$tmp/app.apk")"; [[ "$cb" =~ ^[0-9a-f]{64}$ && "$cb" != "$ca" && "$(certificate "$tmp/test.apk")" == "$cb" ]]
for which in "$a" "$b"; do
 if [[ "$which" == "$a" ]]; then files=("$app" "$test_apk"); else files=("$tmp/app.apk" "$tmp/test.apk"); fi
 for apk in "${files[@]}"; do adb -s "$which" install --no-streaming "$apk"; done
done
run() {
 local serial="$1" method="$2" log="$tmp/$2.log"
 adb -s "$serial" shell am instrument -w -r -e class "com.hader.attendance.CrossSignerHandoverQaTest#$method" \
  "$pkg.test/androidx.test.runner.AndroidJUnitRunner" | tee "$log"
 grep -Fxq 'OK (1 test)' "$log"
 [[ "$(grep -c '^INSTRUMENTATION_STATUS_CODE: 0' "$log")" == 1 ]]
 ! grep -Eq 'FAILURES!!!|INSTRUMENTATION_FAILED|INSTRUMENTATION_RESULT: shortMsg=' "$log"
}
transfer() {
 local from="$1" to="$2" name="$3"
 adb -s "$from" exec-out run-as "$pkg" cat "files/$name" > "$tmp/$name"
 [[ -s "$tmp/$name" ]]
 adb -s "$to" shell -T "run-as $pkg sh -c 'mkdir -p files && cat > files/$name'" < "$tmp/$name"
 adb -s "$to" exec-out run-as "$pkg" cat "files/$name" | cmp "$tmp/$name" -
}
run "$a" createSender
transfer "$a" "$b" qa-request
run "$b" proveRecipient
transfer "$b" "$a" qa-proof
run "$a" issueGrantAndOffer
for file in qa-expected qa-grant qa-offer; do transfer "$a" "$b" "$file"; done
run "$b" acceptGrantAndOffer
transfer "$b" "$a" qa-acceptance
run "$a" prepareSnapshot
transfer "$a" "$b" qa-prepared
run "$b" holdAndSignReceipt
transfer "$b" "$a" qa-receipt
run "$a" finalizeSender
transfer "$a" "$b" qa-finalization
run "$b" stageFinalizationWithoutSelecting
run "$b" reopenRecipientAndVerify
printf 'PASS: two independently signed disposable installations transferred the synthetic group.\n'
