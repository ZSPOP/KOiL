#!/usr/bin/env bash
# Offline rehearsal for gradle-with-retry.sh using a fake build command.
# It pins the retry boundary without depending on a real Maven outage.
set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
RETRY="$SCRIPT_DIR/gradle-with-retry.sh"
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT

PASSED=0
FAILED=0
ok() { echo "  PASS $1"; PASSED=$((PASSED + 1)); }
bad() { echo "  FAIL $1"; FAILED=$((FAILED + 1)); }

STUB="$WORK/fake-gradle"
cat > "$STUB" <<'EOF'
#!/usr/bin/env bash
set -uo pipefail

count=0
if [ -f "$STUB_COUNT" ]; then
  count=$(cat "$STUB_COUNT")
fi
count=$((count + 1))
echo "$count" > "$STUB_COUNT"

case "$GRADLE_STUB_MODE" in
  success-always)
    echo "BUILD SUCCESSFUL"
    exit 0
    ;;

  rate-limit-then-success)
    if [ "$count" -eq 1 ]; then
      echo "Could not GET https://repo.example.com/example.jar"
      echo "response 429 Too Many Requests"
      exit 1
    fi
    echo "BUILD SUCCESSFUL"
    exit 0
    ;;

  server-always)
    echo "Could not resolve all files for configuration ':app:debugRuntimeClasspath'."
    echo "Could not GET 'https://repo.example.com/example.jar'."
    echo "response 503 Service Unavailable"
    exit 1
    ;;

  rate-limit-always)
    echo "Could not resolve all dependencies."
    echo "Could not GET 'https://repo.example.com/example.jar'."
    echo "response 429 Too Many Requests"
    exit 1
    ;;

  http-response-code-then-success)
    if [ "$count" -eq 1 ]; then
      echo "Could not GET https://repo.example.com/example.jar"
      echo "HTTP response code: 429"
      exit 1
    fi
    echo "BUILD SUCCESSFUL"
    exit 0
    ;;

  compile-always)
    echo "e: Example.kt:1:1 Compilation error"
    exit 1
    ;;

  rate-limit-then-compile-error)
    if [ "$count" -eq 1 ]; then
      echo "Could not GET https://repo.example.com/example.jar"
      echo "response 429 Too Many Requests"
      exit 1
    fi
    echo "e: Example.kt:2:2 Compilation error"
    exit 1
    ;;

  network-timeout-then-success)
    if [ "$count" -eq 1 ]; then
      echo "Could not resolve com.example:artifact:1.0.0."
      echo "Read timed out"
      exit 1
    fi
    echo "BUILD SUCCESSFUL"
    exit 0
    ;;

  network-timeout-always)
    echo "Could not resolve com.example:artifact:1.0.0."
    echo "Read timed out"
    exit 1
    ;;

  test-failure-with-status-text)
    echo "com.example.FailingTest > assertion FAILED"
    echo "java.lang.AssertionError: expected status 200 but was 429"
    exit 1
    ;;

  test-failure-with-generic-status-assertion)
    echo "com.example.FailingTest > dependency fixture assertion FAILED"
    echo "Could not resolve expected response body in the test fixture"
    echo "expected status 500 but was 200"
    exit 1
    ;;

  hang-then-success)
    if [ "$count" -eq 1 ]; then
      echo "> Task :app:lintDebug"
      exec sleep 30
    fi
    echo "BUILD SUCCESSFUL"
    exit 0
    ;;

  hang-always)
    echo "> Task :app:lintDebug"
    exec sleep 30
    ;;

  *)
    echo "unknown stub mode: $GRADLE_STUB_MODE" >&2
    exit 2
    ;;
esac
EOF
chmod +x "$STUB"

run_case() {
  local mode=$1
  local count_file=$2
  local output_file=$3
  local timeout=${4:-60}

  rm -f "$count_file"
  GRADLE_STUB_MODE="$mode" \
  STUB_COUNT="$count_file" \
  KOIL_GRADLE_RETRY_SLEEP=0 \
  KOIL_GRADLE_TIMEOUT="$timeout" \
    bash "$RETRY" "$STUB" > "$output_file" 2>&1
}

attempt_count() {
  local count_file=$1
  if [ -f "$count_file" ]; then
    cat "$count_file"
  else
    echo 0
  fi
}

expect_count() {
  local name=$1
  local expected=$2
  local count_file=$3
  local actual
  actual=$(attempt_count "$count_file")

  if [ "$actual" -eq "$expected" ]; then
    ok "$name: ${actual} attempt(s)"
  else
    bad "$name: expected ${expected} attempts, got ${actual}"
  fi
}

expect_contains() {
  local name=$1
  local pattern=$2
  local output_file=$3

  if grep -qE "$pattern" "$output_file"; then
    ok "$name"
  else
    bad "$name: missing pattern: $pattern"
    sed 's/^/       /' "$output_file"
  fi
}

expect_not_contains() {
  local name=$1
  local pattern=$2
  local output_file=$3

  if grep -qE "$pattern" "$output_file"; then
    bad "$name: unexpected pattern: $pattern"
    sed 's/^/       /' "$output_file"
  else
    ok "$name"
  fi
}

echo "gradle-with-retry rehearsal"

COUNT="$WORK/count"
OUT="$WORK/output.log"

run_case success-always "$COUNT" "$OUT"
RC=$?
[ "$RC" -eq 0 ] && ok "first success exits 0" || bad "first success exited $RC"
expect_count "first success" 1 "$COUNT"
expect_not_contains "first success emits no retry warning" "retrying" "$OUT"

run_case rate-limit-then-success "$COUNT" "$OUT"
RC=$?
[ "$RC" -eq 0 ] && ok "429 then success exits 0" || bad "429 then success exited $RC"
expect_count "429 then success" 2 "$COUNT"
expect_contains "429 uses server backoff" "server dependency failure on attempt 1/4; retrying in 30s" "$OUT"
expect_contains "successful retry is announced" "retry passed on attempt 2" "$OUT"

run_case rate-limit-always "$COUNT" "$OUT"
RC=$?
[ "$RC" -ne 0 ] && ok "persistent 429 exits non-zero" || bad "persistent 429 unexpectedly exited 0"
expect_count "persistent 429 is bounded to four attempts" 4 "$COUNT"
expect_contains "first backoff is pinned" "attempt 1/4; retrying in 30s" "$OUT"
expect_contains "second backoff is pinned" "attempt 2/4; retrying in 60s" "$OUT"
expect_contains "later backoff is pinned" "attempt 3/4; retrying in 120s" "$OUT"
expect_contains "exhaustion names latest classification" "failed after 4 attempts; latest failure classification: server" "$OUT"

run_case http-response-code-then-success "$COUNT" "$OUT"
RC=$?
[ "$RC" -eq 0 ] && ok "HTTP response code variant then success exits 0" || bad "HTTP response code variant then success exited $RC"
expect_count "HTTP response code variant recovers" 2 "$COUNT"
expect_contains "HTTP response code variant uses server backoff" "server dependency failure on attempt 1/4; retrying in 30s" "$OUT"

FAKE_BIN="$WORK/fake-bin"
SLEEP_LOG="$WORK/sleep-calls"
mkdir -p "$FAKE_BIN"
cat > "$FAKE_BIN/sleep" <<'EOF'
#!/usr/bin/env bash
printf '%s\n' "$*" >> "$FAKE_SLEEP_LOG"
EOF
chmod +x "$FAKE_BIN/sleep"
rm -f "$COUNT" "$SLEEP_LOG"
PATH="$FAKE_BIN:$PATH" \
FAKE_SLEEP_LOG="$SLEEP_LOG" \
GRADLE_STUB_MODE="rate-limit-then-success" \
STUB_COUNT="$COUNT" \
KOIL_GRADLE_RETRY_SLEEP="not-a-number" \
  bash "$RETRY" "$STUB" > "$OUT" 2>&1
RC=$?
[ "$RC" -eq 0 ] && ok "invalid sleep override still retries successfully" || bad "invalid sleep override exited $RC"
expect_count "invalid sleep override does not change attempts" 2 "$COUNT"
expect_contains "invalid sleep override is named" "ignoring non-numeric KOIL_GRADLE_RETRY_SLEEP='not-a-number'; using 30s" "$OUT"
# The watchdog polls with `sleep 1` and drains its log pipe with short sleeps, so the fake sleep log holds more than
# the backoff call; what matters is that the invalid override still reached the production delay value.
if [ -f "$SLEEP_LOG" ] && grep -qx '30' "$SLEEP_LOG"; then
  ok "invalid sleep override falls back to the production delay"
else
  bad "invalid sleep override did not fall back to 30s: $(cat "$SLEEP_LOG" 2>/dev/null || echo missing)"
fi

run_case server-always "$COUNT" "$OUT"
RC=$?
[ "$RC" -ne 0 ] && ok "persistent 503 exits non-zero" || bad "persistent 503 unexpectedly exited 0"
expect_count "5xx uses the same bounded server policy" 4 "$COUNT"

run_case network-timeout-then-success "$COUNT" "$OUT"
RC=$?
[ "$RC" -eq 0 ] && ok "network timeout then success exits 0" || bad "network timeout then success exited $RC"
expect_count "generic network failure can recover on first retry" 2 "$COUNT"
expect_contains "first generic delay is pinned" "resolution dependency failure on attempt 1/3; retrying in 5s" "$OUT"

run_case network-timeout-always "$COUNT" "$OUT"
RC=$?
[ "$RC" -ne 0 ] && ok "persistent network timeout exits non-zero" || bad "persistent network timeout unexpectedly exited 0"
expect_count "persistent generic failure is bounded to three attempts" 3 "$COUNT"
expect_contains "first generic backoff is pinned" "attempt 1/3; retrying in 5s" "$OUT"
expect_contains "second generic backoff is pinned" "attempt 2/3; retrying in 15s" "$OUT"
expect_contains "generic exhaustion names classification" "failed after 3 attempts; latest failure classification: resolution" "$OUT"

run_case compile-always "$COUNT" "$OUT"
RC=$?
[ "$RC" -ne 0 ] && ok "compile failure exits non-zero" || bad "compile failure unexpectedly exited 0"
expect_count "compile failure is not retried" 1 "$COUNT"
expect_contains "compile failure is classified non-retryable" "without a retryable dependency/network signature on attempt 1; not retrying" "$OUT"

run_case rate-limit-then-compile-error "$COUNT" "$OUT"
RC=$?
[ "$RC" -ne 0 ] && ok "later compile failure exits non-zero" || bad "later compile failure unexpectedly exited 0"
expect_count "later compile failure stops the retry loop" 2 "$COUNT"
expect_contains "current-attempt classification prevents another retry" "without a retryable dependency/network signature on attempt 2; not retrying" "$OUT"
expect_not_contains "no third backoff after compile failure" "attempt 2/" "$OUT"

run_case test-failure-with-status-text "$COUNT" "$OUT"
RC=$?
[ "$RC" -ne 0 ] && ok "test failure containing 429 text exits non-zero" || bad "test failure unexpectedly exited 0"
expect_count "bare status text in test output is not retried" 1 "$COUNT"
expect_contains "test output is classified non-retryable" "not retrying" "$OUT"

run_case test-failure-with-generic-status-assertion "$COUNT" "$OUT"
RC=$?
[ "$RC" -ne 0 ] && ok "test assertion with generic status text exits non-zero" || bad "generic status assertion unexpectedly exited 0"
expect_count "generic status assertion is not classified as a server response" 1 "$COUNT"
expect_contains "generic status assertion is not retried" "not retrying" "$OUT"

# A hung invocation (all tasks visible, process never exits) is not a code failure: the watchdog stops it at the
# deadline, dumps diagnostics, and retries once with a fresh build.
run_case hang-then-success "$COUNT" "$OUT" 2
RC=$?
[ "$RC" -eq 0 ] && ok "hung invocation then success exits 0" || bad "hung invocation then success exited $RC"
expect_count "hang is retried once on a fresh invocation" 2 "$COUNT"
expect_contains "hang is announced with its own class" "Gradle invocation hung on attempt 1; retrying a fresh build in 10s" "$OUT"
expect_contains "hang diagnostics name the last started task" "last started task: > Task :app:lintDebug" "$OUT"
expect_contains "hang diagnostics are grouped" "Hung Gradle diagnostics" "$OUT"
expect_not_contains "hang is not classified as a dependency failure" "dependency failure" "$OUT"
expect_contains "successful hang retry is announced" "retry passed on attempt 2" "$OUT"

run_case hang-always "$COUNT" "$OUT" 2
RC=$?
[ "$RC" -ne 0 ] && ok "persistent hang exits non-zero" || bad "persistent hang unexpectedly exited 0"
expect_count "persistent hang is bounded to two attempts" 2 "$COUNT"
expect_contains "persistent hang fails with its own error" "Gradle invocation hung after 2 attempts" "$OUT"
expect_not_contains "persistent hang names no dependency classification" "failure classification" "$OUT"

# The watchdog deadline itself must be validated like the sleep override: a bad value falls back to the default.
run_case success-always "$COUNT" "$OUT" "not-a-number"
RC=$?
[ "$RC" -eq 0 ] && ok "invalid timeout override still runs the build" || bad "invalid timeout override exited $RC"
expect_count "invalid timeout override does not change attempts" 1 "$COUNT"
expect_contains "invalid timeout override is named" "ignoring invalid KOIL_GRADLE_TIMEOUT='not-a-number'; using 600s" "$OUT"

# Production timing constants must remain even though KOIL_GRADLE_RETRY_SLEEP=0 makes this rehearsal instant.
expect_contains "production first server delay constant" '^SERVER_FIRST_DELAY=30$' "$RETRY"
expect_contains "production second server delay constant" '^SERVER_SECOND_DELAY=60$' "$RETRY"
expect_contains "production later server delay constant" '^SERVER_LATER_DELAY=120$' "$RETRY"
expect_contains "production server attempt cap" '^SERVER_MAX_ATTEMPTS=4$' "$RETRY"
expect_contains "production generic attempt cap" '^GENERIC_MAX_ATTEMPTS=3$' "$RETRY"
expect_contains "production first generic delay constant" '^GENERIC_FIRST_DELAY=5$' "$RETRY"
expect_contains "production second generic delay constant" '^GENERIC_SECOND_DELAY=15$' "$RETRY"
expect_contains "production hang attempt cap" '^HANG_MAX_ATTEMPTS=2$' "$RETRY"
expect_contains "production hang retry delay constant" '^HANG_RETRY_DELAY=10$' "$RETRY"
expect_contains "production hang timeout constant" '^HANG_TIMEOUT_SECONDS=600$' "$RETRY"
expect_not_contains "thread dump is never truncated" 'jstack.*head -n' "$RETRY"

echo
if [ "$FAILED" -eq 0 ]; then
  echo "gradle-with-retry rehearsal: $PASSED passed"
  exit 0
fi
echo "gradle-with-retry rehearsal: $FAILED failed, $PASSED passed"
exit 1
