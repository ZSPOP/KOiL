#!/usr/bin/env bash
# Gradle build wrapper with bounded retries for dependency-resolution/network flakes.
#
# Background: CI runners occasionally see connection flakes or temporary rate limiting from Maven Central and
# plugin portals. A stable dependency can fail once and pass on a rerun, so this script automates that rerun while
# holding two boundaries:
#   1. real failures of compile/test/lint are not retried -- the result is bound to be the same and retrying burns
#      CI time while diluting what red means;
#   2. retries are bounded and use backoff -- repeated failures are no longer a short-lived flake, and immediately
#      hammering a throttled repository can prolong the throttle.
#
# Classification uses only the current attempt's log. Accumulating logs across retries would let an earlier network
# signature justify retrying a later genuine compile failure.
#
# Detection signatures:
#   - "Could not find" only counts in dependency-coordinate form (group:artifact:), not a bare Gradle method error;
#   - plugin resolution failures count because plugin markers are downloaded like ordinary dependencies;
#   - network-layer errors must co-occur with "Could not resolve/GET" so test stack traces containing timeouts do not
#     trigger retries.
set -uo pipefail

GENERIC_MAX_ATTEMPTS=3
SERVER_MAX_ATTEMPTS=4
GENERIC_FIRST_DELAY=5
GENERIC_SECOND_DELAY=15
SERVER_FIRST_DELAY=30
SERVER_SECOND_DELAY=60
SERVER_LATER_DELAY=120
SERVER_STATUS_PATTERN='(HTTP response code|HTTP status code|response code|status code|response)[[:space:]:]+(429|5[0-9]{2})'

ATTEMPT_LOG=$(mktemp)
trap 'rm -f "$ATTEMPT_LOG"' EXIT

run_attempt() {
  : > "$ATTEMPT_LOG"
  "$@" 2>&1 | tee "$ATTEMPT_LOG"
  return "${PIPESTATUS[0]}"
}

has_dependency_failure() {
  local log=$1

  if grep -qiE \
    'Could not resolve all (files|dependencies)|Could not (GET|HEAD|download)|Could not find [^[:space:]]+:[^[:space:]]+:|could not resolve plugin artifact|was not found in any of the following sources' \
    "$log"; then
    return 0
  fi

  # Network-layer text alone can come from a test assertion. Require an actual dependency resolution action too.
  if grep -qE 'Could not (resolve|GET)' "$log" \
    && grep -qE "Read timed out|Connection reset|connection (timed out|was reset)|UnknownHost|Software caused connection abort|Premature EOF|$SERVER_STATUS_PATTERN" \
       "$log"; then
    return 0
  fi

  return 1
}

has_retryable_server_response() {
  grep -qE "$SERVER_STATUS_PATTERN" "$1"
}

resolve_sleep_seconds() {
  local requested=$1
  local fallback=$2

  if [[ "$requested" =~ ^[0-9]+$ ]]; then
    printf '%s' "$requested"
  else
    echo "::warning::ignoring non-numeric KOIL_GRADLE_RETRY_SLEEP='${requested}'; using ${fallback}s" >&2
    printf '%s' "$fallback"
  fi
}

classify_failure() {
  local log=$1

  if ! has_dependency_failure "$log"; then
    echo "none"
  elif has_retryable_server_response "$log"; then
    echo "server"
  else
    echo "resolution"
  fi
}

max_attempts_for() {
  local reason=$1
  if [ "$reason" = "server" ]; then
    echo "$SERVER_MAX_ATTEMPTS"
  else
    echo "$GENERIC_MAX_ATTEMPTS"
  fi
}

retry_delay_for() {
  local reason=$1
  local attempt=$2

  if [ "$reason" != "server" ]; then
    case "$attempt" in
      1) echo "$GENERIC_FIRST_DELAY" ;;
      *) echo "$GENERIC_SECOND_DELAY" ;;
    esac
    return
  fi

  case "$attempt" in
    1) echo "$SERVER_FIRST_DELAY" ;;
    2) echo "$SERVER_SECOND_DELAY" ;;
    *) echo "$SERVER_LATER_DELAY" ;;
  esac
}

attempt=1
while true; do
  if run_attempt "$@"; then
    if [ "$attempt" -gt 1 ]; then
      echo "::notice::retry passed on attempt ${attempt}; the earlier failure was a transient dependency/network error"
    fi
    exit 0
  fi

  reason=$(classify_failure "$ATTEMPT_LOG")
  if [ "$reason" = "none" ]; then
    echo "::error::Gradle build failed without a retryable dependency/network signature on attempt ${attempt}; not retrying"
    exit 1
  fi

  max_attempts=$(max_attempts_for "$reason")
  if [ "$attempt" -ge "$max_attempts" ]; then
    echo "::error::Gradle build failed after ${attempt} attempts; latest failure classification: ${reason}"
    exit 1
  fi

  delay=$(retry_delay_for "$reason" "$attempt")
  # The rehearsal sets this to 0 so backoff branches are exercised without real waits. Production keeps the delay.
  sleep_seconds=$(resolve_sleep_seconds "${KOIL_GRADLE_RETRY_SLEEP:-$delay}" "$delay")

  echo "::warning::${reason} dependency failure on attempt ${attempt}/${max_attempts}; retrying in ${delay}s..."
  sleep "$sleep_seconds"
  attempt=$((attempt + 1))
done
