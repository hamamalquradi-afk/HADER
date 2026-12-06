#!/usr/bin/env bash
# Only retry a confirmed Maven rate limit. Never re-run a failed test on this basis.
set -eu
set -o pipefail
log=$(mktemp)
trap 'rm -f "$log"' EXIT
for attempt in 1 2 3; do
  if gradle --no-daemon :app:connectedDebugAndroidTest \
      -Pandroid.testInstrumentationRunnerArguments.class=com.hader.attendance.LegacyScheduleV4AndroidTest 2>&1 | tee "$log"; then
    exit 0
  fi
  if (( attempt == 3 )) || ! grep -Fq 'Received status code 429 from server: Too Many Requests' "$log" ||
      grep -Eq '^> Task .*AndroidTest(Kotlin)? FAILED|^e: file:|Tests on .* failed' "$log"; then
    exit 1
  fi
  sleep "$((attempt * 20))"
done
exit 1
