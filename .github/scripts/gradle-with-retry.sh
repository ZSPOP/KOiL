#!/usr/bin/env bash
# Gradle build wrapper with bounded retries for dependency-resolution/network flakes.
#
# Background: CI runners occasionally see connection flakes or temporary rate limiting from Maven Central and
# plugin portals. A stable dependency can fail once and pass on a rerun, so this script automates that rerun while
# holding two boundaries:
#   1. real failures of compile/test/lint are not retried -- the result is bound to be the same and retrying burns
#      CI time while diluting what red means;
#   2. retries are bounded and use backoff -- repeated failures are no longer a short-lived flake, and immediately
#      hammering a throttled repository can prolong the throttle;
#   3. a hung invocation is its own failure class -- the Gradle client sometimes finishes every task and then never
#      exits (recorded in the workflow comment that added the job timeout, and seen again on PR #18 where lint tasks
#      were done in 6m22s and the step sat silent for 17m until the 25m job timeout killed it). Thread dumps from the
#      PR #18 hangs showed the daemon waiting on a Robolectric test whose main thread was blocked in a DataStore edit
#      against a stale per-test temp directory (see the timeout-minutes comment in android-build.yml). CI runs on
#      setup-gradle's persistent daemon; this watchdog stays as a backstop: a hang is not a red code result, so it gets
#      one fresh retry after a hard per-attempt deadline; the retry is bounded to two hang attempts in total so a
#      reproducible hang still fails inside the job budget instead of being repeated forever.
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
HANG_MAX_ATTEMPTS=2
GENERIC_FIRST_DELAY=5
GENERIC_SECOND_DELAY=15
SERVER_FIRST_DELAY=30
SERVER_SECOND_DELAY=60
SERVER_LATER_DELAY=120
HANG_RETRY_DELAY=10
# Per-attempt wall-clock bound. A healthy full invocation takes 5-7 minutes; 10 minutes leaves room for a slow
# runner while still fitting two hung attempts (plus the pre-Gradle steps) inside the 25-minute job timeout.
HANG_TIMEOUT_SECONDS=600
SERVER_STATUS_PATTERN='(HTTP response code|HTTP status code|response code|status code|response)[[:space:]:]+(429|5[0-9]{2})'

ATTEMPT_LOG=$(mktemp)
trap 'rm -f "$ATTEMPT_LOG"' EXIT

# Set when the watchdog had to stop an attempt; 124 is the conventional timeout status but the flag is what the
# retry loop trusts, so a build that legitimately exits 124 on its own is not mistaken for a hang.
ATTEMPT_TIMED_OUT=0
USE_SETSID=0
if command -v setsid >/dev/null 2>&1; then
  USE_SETSID=1
fi

resolve_timeout_seconds() {
  local requested=$1

  if [[ "$requested" =~ ^[0-9]+$ ]] && [ "$requested" -gt 0 ]; then
    printf '%s' "$requested"
  else
    echo "::warning::ignoring invalid KOIL_GRADLE_TIMEOUT='${requested}'; using ${HANG_TIMEOUT_SECONDS}s" >&2
    printf '%s' "$HANG_TIMEOUT_SECONDS"
  fi
}

dump_threads() {
  local java_pid=$1
  local label=$2

  echo "=== jstack ${java_pid} (${label}) ==="
  # Full dump, never truncated: the stuck worker threads sit well past the first 200 lines of a Gradle daemon dump,
  # and an earlier trimmed capture showed only idle daemon threads while the build was hung elsewhere.
  jstack "$java_pid" 2>&1 || true
}

dump_hung_build() {
  local pid=$1
  local deadline=$2
  local last_task
  last_task=$(grep -E '^> Task ' "$ATTEMPT_LOG" | tail -n 1 || true)

  echo "::group::Hung Gradle diagnostics"
  echo "Gradle did not exit within ${deadline}s; last started task: ${last_task:-none}"
  echo "wrapper pid: ${pid}"
  echo "--- java/gradle processes (pid ppid pgid sid stat etime pcpu rss args) ---"
  ps -eo pid,ppid,pgid,sid,stat,etime,pcpu,rss,args 2>/dev/null | grep -E '[j]ava|[g]radle' || true
  if command -v jstack >/dev/null 2>&1; then
    local dumped=" "
    local any=0
    if command -v jps >/dev/null 2>&1; then
      local jps_list
      jps_list=$(jps -l 2>/dev/null || true)
      echo "--- jps -l ---"
      printf '%s\n' "$jps_list"
      echo "--- end jps -l ---"
      local java_pid label
      while read -r java_pid label; do
        [ -n "${java_pid:-}" ] || continue
        case "$label" in
          *GradleDaemon*|*GradleMain*|*GradleWrapperMain*|*GradleWorkerMain*|*worker.org.gradle*|*KotlinCompileDaemon*|*kotlin-daemon*)
            dumped="${dumped}${java_pid} "
            any=1
            dump_threads "$java_pid" "$label"
            ;;
        esac
      done <<< "$jps_list"
    fi
    # Everything sharing the wrapper's session (the Gradle client and whatever it forked) is dumped even when its jps
    # main-class label does not match the patterns above -- the previous capture missed the actual client this way.
    if command -v ps >/dev/null 2>&1; then
      local session_pid label
      while read -r session_pid; do
        [ -n "${session_pid:-}" ] || continue
        case "$dumped" in
          *" ${session_pid} "*) continue ;;
        esac
        dumped="${dumped}${session_pid} "
        any=1
        dump_threads "$session_pid" "session ${pid} java process"
      done <<< "$(ps -eo pid=,sid=,args= 2>/dev/null | awk -v sid="$pid" '$2 == sid && $0 ~ /[j]ava/ {print $1}' | sort -u)"
    fi
    if [ "$any" -eq 0 ]; then
      echo "no Gradle/Kotlin JVM matched via jps or process session"
    fi
  else
    echo "jstack unavailable; skipped thread dump"
  fi
  echo "::endgroup::"
}

stop_attempt() {
  local pid=$1

  if [ "$USE_SETSID" -eq 1 ]; then
    # The attempt runs in its own session, so the negative pid reaches the wrapper client and every child it forked:
    # killing only the client would leave an orphan that keeps the log pipe open.
    kill -TERM -- "-${pid}" 2>/dev/null || kill -TERM "$pid" 2>/dev/null
    sleep 3
    kill -KILL -- "-${pid}" 2>/dev/null || kill -KILL "$pid" 2>/dev/null
  else
    kill -TERM "$pid" 2>/dev/null
    sleep 3
    kill -KILL "$pid" 2>/dev/null
  fi
  wait "$pid" 2>/dev/null || true

  # CI runs Gradle on the persistent daemon managed by setup-gradle, which is not part of the attempt's session and
  # survives the group kill. Stop it too, or the retry would queue behind the hung build or block on the project lock.
  # The runner is ephemeral, so stopping every Gradle daemon on this machine is safe.
  if command -v pkill >/dev/null 2>&1; then
    pkill -TERM -f 'org.gradle.launcher.daemon.bootstrap.GradleDaemon' 2>/dev/null || true
    sleep 1
    pkill -KILL -f 'org.gradle.launcher.daemon.bootstrap.GradleDaemon' 2>/dev/null || true
  fi
}

run_attempt() {
  : > "$ATTEMPT_LOG"
  ATTEMPT_TIMED_OUT=0
  local deadline
  deadline=$(resolve_timeout_seconds "${KOIL_GRADLE_TIMEOUT:-$HANG_TIMEOUT_SECONDS}")

  if [ "$USE_SETSID" -eq 1 ]; then
    setsid "$@" > >(tee "$ATTEMPT_LOG") 2>&1 &
  else
    "$@" > >(tee "$ATTEMPT_LOG") 2>&1 &
  fi
  local pid=$!
  local started=$SECONDS

  while kill -0 "$pid" 2>/dev/null; do
    if [ $((SECONDS - started)) -ge "$deadline" ]; then
      ATTEMPT_TIMED_OUT=1
      dump_hung_build "$pid" "$deadline"
      stop_attempt "$pid"
      # The process substitution's tee drains asynchronously; let it flush before the caller reads the log.
      sleep 0.3
      return 124
    fi
    sleep 1
  done

  wait "$pid"
  local rc=$?
  # Same flush window as the timeout path: the caller classifies from ATTEMPT_LOG right after this returns.
  sleep 0.2
  return "$rc"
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
hang_attempts=0
while true; do
  run_attempt "$@"
  rc=$?
  if [ "$rc" -eq 0 ]; then
    if [ "$attempt" -gt 1 ]; then
      echo "::notice::retry passed on attempt ${attempt}; the earlier failure was transient"
    fi
    exit 0
  fi

  if [ "$ATTEMPT_TIMED_OUT" -eq 1 ]; then
    hang_attempts=$((hang_attempts + 1))
    if [ "$hang_attempts" -ge "$HANG_MAX_ATTEMPTS" ]; then
      echo "::error::Gradle invocation hung after ${hang_attempts} attempts (the process did not exit); not retrying"
      exit 1
    fi

    delay=$HANG_RETRY_DELAY
    sleep_seconds=$(resolve_sleep_seconds "${KOIL_GRADLE_RETRY_SLEEP:-$delay}" "$delay")
    echo "::warning::Gradle invocation hung on attempt ${attempt}; retrying a fresh build in ${delay}s..."
    sleep "$sleep_seconds"
    attempt=$((attempt + 1))
    continue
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
