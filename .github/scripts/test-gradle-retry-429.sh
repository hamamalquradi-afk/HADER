#!/usr/bin/env bash
set -euo pipefail
dir="$(mktemp -d)"
trap 'rm -rf "$dir"' EXIT
export FAKE_GRADLE_COUNT="$dir/count"
cat > "$dir/gradle" <<'SH'
#!/usr/bin/env bash
n=0
if [[ -f "$FAKE_GRADLE_COUNT" ]]; then n="$(cat "$FAKE_GRADLE_COUNT")"; fi
n=$((n+1))
echo "$n" > "$FAKE_GRADLE_COUNT"
case "$FAKE_GRADLE_CASE" in
  recover) if [[ "$n" -ge 2 ]]; then exit 0; fi ;;
  badtest) echo '> Task :app:testDebugUnitTest FAILED';;
  otherhost) echo "A problem occurred configuring root project 'HADER'."
    echo "Could not resolve all artifacts for configuration ':classpath'."
    echo "Could not GET 'https://example.invalid/maven2/example.pom'. Received status code 429 from server"; exit 9;;
  permanent) ;;
  compile) echo '> Task :app:compileDebugKotlin FAILED'; exit 7;;
esac
echo "A problem occurred configuring root project 'HADER'."
echo "Could not resolve all artifacts for configuration ':classpath'."
echo "Could not GET 'https://repo.maven.apache.org/maven2/example.pom'. Received status code 429 from server: Too Many Requests"
exit 9
SH
cat > "$dir/sleep" <<'SH'
#!/usr/bin/env bash
test "$1" = 15 || test "$1" = 45
SH
chmod +x "$dir/gradle" "$dir/sleep"
export PATH="$dir:$PATH"
wrapper=.github/scripts/gradle-retry-429.sh
run_case() {
  export FAKE_GRADLE_CASE="$1"
  rm -f "$FAKE_GRADLE_COUNT"
  local rc=0
  bash "$wrapper" testDebugUnitTest > "$dir/log" 2>&1 || rc=$?
  if [[ "$rc" != "$2" || "$(cat "$FAKE_GRADLE_COUNT")" != "$3" ]]; then cat "$dir/log"; return 1; fi
}
run_case recover 0 2
run_case permanent 9 3
run_case badtest 9 1
run_case otherhost 9 1
run_case compile 7 1
echo "5 retry policy tests PASS (synthetic shell fixtures)"
