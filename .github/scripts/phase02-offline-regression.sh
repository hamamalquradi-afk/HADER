#!/usr/bin/env bash
# One fresh hosted runner per API.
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
if [[ "$api" = 35 ]]; then
  # The Google APIs image recovered a default network after svc data disable.
  # Keep cellular radios off for the whole run and disable any remembered Wi-Fi.
  radio_step timeout 30s adb shell cmd connectivity airplane-mode enable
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

sample_offline() {
  local stage="$1" wifi network default_network airplane
  wifi="$(timeout 15s adb shell settings get global wifi_on | tr -d '\r')" || return 1
  network="$(timeout 15s adb shell dumpsys connectivity | tr -d '\r')" || return 1
  default_network="$(printf '%s\n' "$network" | sed -n '/Active default network:/s/^[[:space:]]*//p')"
  airplane="$(timeout 15s adb shell settings get global airplane_mode_on | tr -d '\r')" || return 1
  printf '%s wifi=%s airplane=%s %s\n' "$(date -u +%FT%TZ)" "$wifi" "$airplane" "$default_network"
  if [[ "$stage" != during ]]; then
    printf '%s\n' "$wifi" > "draft-qa/offline-wifi-$stage.txt"
    printf '%s\n' "$default_network" > "draft-qa/offline-default-network-$stage.txt"
    timeout 15s adb shell settings get global mobile_data | tr -d '\r' > "draft-qa/offline-mobile-$stage.txt" || return 1
  fi
  # Exact comparison rejects missing and duplicate framework status lines.
  if [[ "$wifi" != 0 || "$default_network" != 'Active default network: none' ||
        ( "$api" = 35 && "$airplane" != 1 ) ]]; then
    printf '%s\n' "$network" > "draft-qa/offline-connectivity-$stage.txt"
    return 1
  fi
}

for attempt in $(seq 1 30); do
  if sample_offline before; then break; fi
  if [[ "$attempt" = 30 ]]; then
    echo "::error::Emulator did not reach the required offline state before instrumentation"
    exit 1
  fi
  sleep 1
done

stop_monitor=draft-qa/offline-monitor-stop
rm -f "$stop_monitor"
(
  while [[ ! -e "$stop_monitor" ]]; do
    sample_offline during || exit 1
    sleep 2
  done
) > draft-qa/offline-during.txt 2>&1 &
monitor_pid=$!
trap 'touch "$stop_monitor"; wait "$monitor_pid" || true' EXIT
test_rc=0
bash .github/scripts/gradle-retry-429.sh --no-daemon --console=plain :app:connectedDebugAndroidTest || test_rc="$?"
after_rc=0
sample_offline after || after_rc="$?"
touch "$stop_monitor"
monitor_rc=0
wait "$monitor_pid" || monitor_rc="$?"
trap - EXIT
cat draft-qa/offline-during.txt
adb logcat -d -s 'HADER-QA-PICKER:I' '*:S' | tee draft-qa/picker-transitions.txt
if [[ "$after_rc" != 0 || "$monitor_rc" != 0 || ! -s draft-qa/offline-during.txt ]]; then
  echo "::error::Emulator offline verification failed during or immediately after instrumentation"
  exit 1
fi
test "$test_rc" -eq 0
bash .github/scripts/check-t004-e-pdf-saf.sh
bash .github/scripts/check-t004-e-performance.sh
adb logcat -d -s HADER-QA-DISK:I '*:S' | tee draft-qa/roster-disk-timing.txt
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -W -n com.hader.attendance/.MainActivity
sleep 3
adb exec-out screencap -p > "app/build/ui-evidence/api$api.png"
