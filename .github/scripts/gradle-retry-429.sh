#!/usr/bin/env bash
# Retry only an explicitly observed Maven Central 429 during Gradle classpath
# configuration, never a compilation failure, failed test or post-test gate.
set -euo pipefail
log="$(mktemp)"
trap 'rm -f "$log"' EXIT
delays=(15 45)
for attempt in 1 2 3; do
  set +e
  gradle "$@" 2>&1 | tee "$log"
  statuses=("${PIPESTATUS[@]}")
  set -e
  rc="${statuses[0]}"
  test "${statuses[1]}" -eq 0 || exit 2
  if [[ "$rc" -eq 0 ]]; then exit 0; fi
  if [[ "$attempt" -eq 3 ]] ||
     ! grep -Fq "A problem occurred configuring root project 'HADER'." "$log" ||
     ! grep -Fq "Could not resolve all artifacts for configuration ':classpath'." "$log" ||
     ! grep -Eq "Could not (GET|HEAD).*https://repo\\.maven\\.apache\\.org/maven2/.*(status code 429|429 Too Many Requests)" "$log" ||
     grep -Eq '^> Task |[0-9]+ tests completed|Starting [0-9]+ tests|BUILD SUCCESSFUL' "$log"; then
    exit "$rc"
  fi
  delay="${delays[$((attempt-1))]}"
  printf 'Dependency-only Maven HTTP 429; bounded retry %s/2 after %s seconds.\n' "$attempt" "$delay"
  sleep "$delay"
done
