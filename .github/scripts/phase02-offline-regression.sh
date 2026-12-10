#!/usr/bin/env bash
# One fresh hosted runner per API; no app or signing changes.
set -euo pipefail
api="${1:?API required}"
case "$api" in 26|35) ;; *) exit 2 ;; esac
mkdir -p draft-qa app/build/ui-evidence
test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = "$api"
adb shell getprop ro.build.fingerprint | tr -d '\r' | tee draft-qa/emulator.txt
test "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1
# Allow older guest services to finish initialization after boot_completed.
for attempt in $(seq 1 30); do
  if adb shell service check wifi | tr -d '\r' | grep -Fxq 'Service wifi: found' && adb shell service check connectivity | tr -d '\r' | grep -Fxq 'Service connectivity: found'; then break; fi
  sleep 1
done
adb shell service check wifi | tr -d '\r' | grep -Fx 'Service wifi: found'
adb shell service check connectivity | tr -d '\r' | grep -Fx 'Service connectivity: found'
sleep 5
# Diagnose the exact guest command, not just the wrapper's exit code.
radio_log=draft-qa/radio-command.txt
radio_step() {
  local rc=0
  printf 'BEGIN %s\n' "$*" | tee -a "$radio_log"
  "$@" 2>&1 | tee -a "$radio_log" || rc="$?"
  printf 'END rc=%s %s\n' "$rc" "$*" | tee -a "$radio_log"
  return "$rc"
}
radio_failure() {
  local rc="$?"
  trap - ERR
  set +e
  printf 'Radio/setup failure rc=%s\n' "$rc" | tee -a "$radio_log"
  timeout 10s adb shell id | tee draft-qa/guest-uid-failure.txt
  timeout 10s adb shell cat /proc/meminfo | tee draft-qa/guest-memory-failure.txt
  timeout 10s adb logcat -d -b all -s 'lowmemorykiller:*' 'lmkd:*' 'AndroidRuntime:E' 'auditd:W' '*:S' | tail -n 120 > draft-qa/radio-failure-log.txt
  free -m | tee draft-qa/host-memory-radio-failure.txt
  exit "$rc"
}
trap radio_failure ERR
adb shell id | tee draft-qa/guest-uid-before.txt
adb shell cat /proc/meminfo > draft-qa/guest-memory-before.txt
# Stock API26 userdebug uses the legacy svc app_process path. Configure
# radios using temporary emulator-only root, then restore the normal shell
# before running ANY application or permission test. Never change SELinux.
if [[ "$api" = 26 ]]; then
  test "$(adb shell getprop ro.debuggable | tr -d '\r')" = 1
  radio_step timeout 30s adb root
  radio_step timeout 45s adb wait-for-device
  test "$(adb shell id -u | tr -d '\r')" = 0
  test "$(adb shell getenforce | tr -d '\r')" = Enforcing
fi
radio_step timeout 30s adb shell svc wifi disable
radio_step timeout 30s adb shell svc data disable
if [[ "$api" = 26 ]]; then
  radio_step timeout 30s adb unroot
  radio_step timeout 45s adb wait-for-device
fi
test "$(adb shell id -u | tr -d '\r')" = 2000
test "$(adb shell getenforce | tr -d '\r')" = Enforcing
adb shell id | tee draft-qa/guest-uid-tests.txt
adb shell getenforce | tee draft-qa/guest-selinux-tests.txt
trap - ERR

assert_offline() {
  local stage="$1" wifi network i
  for i in $(seq 1 30); do
    wifi="$(timeout 15s adb shell settings get global wifi_on | tr -d '\r')"
    network="$(timeout 15s adb shell dumpsys connectivity | tr -d '\r')"
    printf '%s\n' "$wifi" > "draft-qa/offline-wifi-$stage.txt"
    # Do not treat a missing or malformed framework status as offline.
    printf '%s\n' "$network" | grep -F 'Active default network:' > "draft-qa/offline-default-network-$stage.txt"
    if [[ "$wifi" = 0 ]] && grep -Eq '^[[:space:]]*Active default network: none[[:space:]]*$' "draft-qa/offline-default-network-$stage.txt"; then break; fi
    sleep 1
  done
  adb shell settings get global mobile_data | tr -d '\r' | tee "draft-qa/offline-mobile-$stage.txt"
  grep -Fx 0 "draft-qa/offline-wifi-$stage.txt"
  test "$(wc -l < "draft-qa/offline-default-network-$stage.txt")" -eq 1
  grep -E '^[[:space:]]*Active default network: none[[:space:]]*$' "draft-qa/offline-default-network-$stage.txt"
}

assert_offline before
test_rc=0
bash .github/scripts/gradle-retry-429.sh --no-daemon --console=plain :app:connectedDebugAndroidTest || test_rc="$?"
adb logcat -d -s 'HADER-QA-PICKER:I' '*:S' | tee draft-qa/picker-transitions.txt
assert_offline after
test "$test_rc" -eq 0
bash .github/scripts/check-t004-e-pdf-saf.sh
bash .github/scripts/check-t004-e-performance.sh
adb logcat -d -s HADER-QA-DISK:I '*:S' | tee draft-qa/roster-disk-timing.txt
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -W -n com.hader.attendance/.MainActivity
sleep 3
adb exec-out screencap -p > "app/build/ui-evidence/api$api.png"
