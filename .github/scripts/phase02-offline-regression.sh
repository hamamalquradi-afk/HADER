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
timeout 30s adb shell svc wifi disable
timeout 30s adb shell svc data disable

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
bash .github/scripts/gradle-retry-429.sh --no-daemon --console=plain :app:connectedDebugAndroidTest
assert_offline after
bash .github/scripts/check-t004-e-pdf-saf.sh
bash .github/scripts/check-t004-e-performance.sh
adb logcat -d -s HADER-QA-DISK:I '*:S' | tee draft-qa/roster-disk-timing.txt
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -W -n com.hader.attendance/.MainActivity
sleep 3
adb exec-out screencap -p > "app/build/ui-evidence/api$api.png"
