#!/usr/bin/env bash
# Mirror the release APK to a Gitee Release and delete versions beyond the retention count.
#
# Usage: gitee-mirror.sh <apk file path> [tag]
#   with no tag, $GITHUB_REF_NAME is used; the asset name is the APK file name (already carrying -vcN).
#
# Callers (both share this one copy so they cannot drift):
#   - android-release.yml: automatic mirror on a V* tag push
#   - gitee-mirror.yml: workflow_dispatch re-upload of historical versions
#
# Failure semantics differ by caller (see the fail function below):
#   - android-release.yml (tag push, automatic release): ::warning + exit 0 only.
#     The GitHub Release is already out; a broken mirror must not drag down the real release.
#   - gitee-mirror.yml (workflow_dispatch, re-upload): exit 1 so the job goes red.
#     The re-upload chain protects no published artifact, and leaving a green run with an empty Release
#     that has no APK is worse than red -- a silent gap would only be found by reading logs.
# So this script deliberately does not use set -e; every failure goes through the explicit fail exit.
#
# Known limitations (read before changing anything):
#   1. the attach_files delete endpoint returns 405 in practice, so a single asset cannot be deleted. Cleanup can only
#      delete the whole Release, and deleting a Release does not delete its tag, so a real delete is two calls.
#   2. target_commitish must name a branch that exists on Gitee, of a different origin than GitHub's SHA, and writing
#      a SHA returns 404. The name is read from the repository's own default_branch rather than hard-coded, because
#      the default was renamed master -> main and a literal name silently broke Release creation.
#   3. the download goes through a 302 redirect to a CDN host, and that mapping needs minutes to propagate after an
#      upload (measured on V9.0.3: still 302 more than 2.5 minutes after the asset itself was stored). Gating the mirror
#      on it turned a healthy upload into a red run, so the gate is the Release metadata's asset size, which Gitee reports
#      for a stored asset immediately, and the download is only a bounded spot check whose failure is a ::notice::.
#   4. a GitHub Release created with GITHUB_TOKEN does not trigger the release event again (GitHub's recursion guard),
#      so a re-upload cannot be event-driven and must be dispatched by hand.

set -uo pipefail

# The single failure exit. $1 is the human reason: state which step and what state.
# $2 is optional: it overrides the default ::error text. The default says "mirror incomplete", but a cleanup-phase failure
# (e.g. an orphan tag that cannot be deleted) happens after upload and verification have passed, and copying the default would
# point debugging the wrong way -- the re-upload chain has more failure surfaces than "it did not upload".
fail() {
  echo "::warning::$1"
  # Report the failure to the caller through the step output, so the release workflow can re-dispatch the mirror job
  # instead of leaving "the GitHub Release is out, the Gitee side has no APK, and the run is green" -- the exact state
  # this script refuses to accept. Written on every failure path: cleanup failures are re-dispatchable too (idempotent).
  if [ -n "${GITHUB_OUTPUT:-}" ]; then
    echo "mirror_failed=1" >> "$GITHUB_OUTPUT"
  fi
  if [ "${GITHUB_EVENT_NAME:-}" = "workflow_dispatch" ]; then
    echo "::error::${2:-Gitee mirror failed (${TAG:-<empty>}): mirror incomplete, a Release without an APK may be left on Gitee}"
    exit 1
  fi
  echo "::warning::Gitee mirror aborted (release flow unaffected)"
  exit 0
}

# Deleting a Gitee tag can only go through the git protocol: the API has no single-tag endpoint --
# GET /repos/{o}/{r}/tags/{name} and DELETE on the same path both return an HTML 404 (measured),
# only the list GET /tags and the create POST /tags exist. The old DELETE-API code never worked:
# every run returned 404 as just a warning, the log looked like a clean finish, and no tag was ever deleted.
#
# The token goes in http.extraHeader instead of being spliced into the URL: when git fails with a spliced URL,
# the remote address including the token lands in the log verbatim, and a secret in a log cannot be withdrawn.
del_tag() {
  # Precondition: cwd must be a git repository (both workflows check out, so it holds).
  # Running it standalone on a laptop reports "not a git repository" -- that is expected, not a broken script.
  local tag="$1" log=/tmp/gitee-deltag.log
  # Single quotes: the credential is expanded by git when it spawns sh, so characters like @ : / in the token break nothing.
  # The first, empty credential.helper= is a reset: otherwise a global or checkout-provided
  # gh auth git-credential is consulted first and hands GitHub credentials to Gitee, which is bound to fail.
  local helper='!f() { echo "username=$GITEE_OWNER"; echo "password=$GITEE_TOKEN"; }; f'
  # timeout 30: the only network operation in the script without --max-time. Stuck in an auth handshake / DNS / TCP
  # black hole it would hang until the job timeout kills it, leaving only "cancelled" in the log with no clue whose fault
  # it was. A tag is a few dozen bytes, so 30s is ample, and it is the number JOB_OVERHEAD's cleanup bound counts on.
  # A timeout returns 124 and falls into the failure branch below (return 1); downstream idempotence and continue logic are unchanged.
  if GIT_TERMINAL_PROMPT=0 timeout 30 git -c credential.helper= -c credential.helper="$helper" \
       push "https://gitee.com/${GITEE_OWNER}/${GITEE_REPO}.git" \
       --delete "refs/tags/${tag}" >"$log" 2>&1; then
    echo "deleted tag ${tag} (git push --delete)"
    return 0
  fi
  # Idempotence: when the Release delete succeeded and the tag delete failed, a rerun hits "tag does not exist".
  # That is not a failure, so treat it as success, or every cleanup round emits a false warning.
  if grep -q 'remote ref does not exist' "$log" 2>/dev/null; then
    echo "tag ${tag} no longer exists (idempotent skip)"
    return 0
  fi
  # Only the token value is redacted, then lines matching remote: / fatal: are kept --
  # the old whole-slab grep -v '^remote:' also filtered out the most useful line,
  # "remote: ZSPOP: Incorrect username or password (access token)".
  # The URL never carried credentials, and remote lines contain no token either.
  if [ -n "${GITEE_TOKEN:-}" ]; then
    # No .bak: a backup holds the pre-redaction text, i.e. leaves the token in the same directory, which defeats redaction.
    sed -i "s|${GITEE_TOKEN}|***|g" "$log" 2>/dev/null || true
    rm -f "$log.bak"
  fi
  echo "::warning::failed to delete tag ${tag}: $(grep -E '^(remote:|fatal:)' "$log" | tail -3 | tr '\n' ' ' | head -c 300)"
  return 1
}

# -- budgets. The envelope is not a constant: the callers derive it from the package size with `--plan` below and pass it
#    in KOIL_MIRROR_JOB_BUDGET. Budgets are computed inside that envelope rather than picked as isolated constants, because
#    the phases compete for it:
#      pre-upload metadata + one upload attempt (UP_BUDGET) + a possible retry + verification + cleanup.
#
# JOB_OVERHEAD is the **sum of every non-upload phase's own bound**, not an estimate. Each bound below is enforced by the
# `timeout` command around the call (or by a wall-clock deadline), so this arithmetic cannot be quietly outgrown:
#   META   -- nine calls at 60s or less (tag lookup, default-branch read, two create attempts with a lookup after each,
#             the asset list, and the re-read that **each** failed upload issues) = 510s
#             The second create attempt only happens after a lookup proved the first one landed nowhere, so five of the
#             nine calls are the create/lookup chain: 60 + 30 + 60 + 60 + 60 + 60 + 60 + 60 + 60.
#   VERIFY -- three metadata reads at 60s (the asset size is read from the Release, see phase 3) plus one bounded spot
#             download of SPOT_CHECK_BUDGET seconds = 3 * 60 + 90 = 270s
#   CLEAN  -- three list rounds (30s + 5s each) = 105s, plus up to 3 Release deletions at 30s + 30s = 180s,
#             plus up to 3 orphan tag deletions at 30s = 90s (the two kinds come from different inputs and stack)
# A past review measured the old constant 900 against five --max-time 600 probes (~3095s worst per URL) and it was 3x under.
# The `timeout` wrapper is what makes the numbers true rather than nominal: curl checks --retry-max-time only *between*
# attempts, so one in-flight transfer still runs its whole --max-time (measured: --max-time 3 --retry-max-time 1 = 4.21s).
# Overridable (all of them) so the offline rehearsal compresses the clock instead of sleeping for an hour.
META_BUDGET=510
SPOT_CHECK_BUDGET="${KOIL_MIRROR_SPOT_CHECK_BUDGET:-90}"
VERIFY_BUDGET=$(( 3 * 60 + SPOT_CHECK_BUDGET ))
LIST_CLEAN_BUDGET=105
DELETE_CANDIDATE_BUDGET=60
DELETE_CANDIDATES=3
ORPHAN_CANDIDATE_BUDGET=30
ORPHAN_CANDIDATES=3
# Empty means "size it from the package" (see below), not "use a default": a fixed envelope is what clamped the upload to
# 1325s inside the release job and then left no room for a retry, and it is what made a bigger APK silently too big.
JOB_BUDGET="${KOIL_MIRROR_JOB_BUDGET:-}"
JOB_OVERHEAD="${KOIL_MIRROR_JOB_OVERHEAD:-$(( META_BUDGET + VERIFY_BUDGET + LIST_CLEAN_BUDGET + DELETE_CANDIDATES * DELETE_CANDIDATE_BUDGET + ORPHAN_CANDIDATES * ORPHAN_CANDIDATE_BUDGET ))}"

# The rate the envelope is sized from: 5KB/s. Measured uplink from a GitHub runner to Gitee is 13.6-16.9KB/s (V9.0.4:
# 541-631s for 8.59MB), once 1630KB/s -- but it has also been seen slower than 8KB/s, which is why the design floor sits
# well under the measurements. With the 1.5x margin the outright cutoff is about 3.3KB/s: an upload slower than that is a
# broken link, not a tight budget. Read this as "when do we give up", never as expected throughput.
UP_RATE_BYTES=5120
# What a second attempt needs to be worth starting: the retry window left in the envelope. 900s covers both measured slow
# failures (541.5s, 603.7s) instead of only the ones that die instantly.
MIRROR_RETRY_RESERVE=900
# The pause between retries of a read that failed. Overridable only so the offline rehearsal can run in seconds: it
# exercises eight retry paths and would otherwise spend two minutes waiting for answers that never arrive. Production
# keeps the 5s unless something explicitly sets the variable.
RETRY_SLEEP="${KOIL_MIRROR_RETRY_SLEEP:-5}"

# --plan <bytes>: print the envelope a package of that size needs and exit before any request:
#   minutes=<job timeout the caller must set>  budget=<what to pass as KOIL_MIRROR_JOB_BUDGET>
#   upload=<the attempt's own budget>          window=<the retry window that leaves>
# The callers run this in a step of their own and feed the first two into `timeout-minutes` and the env, so the job is
# always sized for the package. This is the fix for "the numbers were picked by hand and the next APK outgrew them".
if [ "${1:-}" = "--plan" ]; then
  PLAN_BYTES="${2:-}"
  if ! [[ "$PLAN_BYTES" =~ ^[0-9]+$ ]]; then
    echo "::error::--plan needs the package size in bytes, got '${PLAN_BYTES}'"; exit 2
  fi
  PLAN_UPLOAD=$(awk -v b="$PLAN_BYTES" -v r="$UP_RATE_BYTES" \
    'BEGIN{ t=b/r*1.5; if (t<1200) t=1200; printf "%d", int(t) }')
  PLAN_BUDGET=$(( PLAN_UPLOAD + JOB_OVERHEAD + MIRROR_RETRY_RESERVE ))
  # One minute of the job goes to the steps around the script (checkout, artifact download / APK download); the budget
  # handed to the script is what is left, so the arithmetic closes instead of quietly borrowing that minute.
  PLAN_MINUTES=$(( (PLAN_BUDGET + 60 + 59) / 60 ))
  if [ "$PLAN_MINUTES" -gt 350 ]; then
    echo "::error::a ${PLAN_BYTES}-byte package needs ${PLAN_MINUTES} minutes, past the 350 a mirror job may take; the package is too large for this chain"
    exit 3
  fi
  printf 'minutes=%s\nbudget=%s\nupload=%s\nwindow=%s\n' \
    "$PLAN_MINUTES" "$(( PLAN_MINUTES * 60 - 60 ))" "$PLAN_UPLOAD" \
    "$(( PLAN_MINUTES * 60 - 60 - JOB_OVERHEAD - PLAN_UPLOAD ))"
  exit 0
fi

APKF_PATH="${1:-}"
TAG="${2:-${GITHUB_REF_NAME:-}}"
APKF="$(basename "${APKF_PATH:-}")"

GITEE_MIRROR_KEEP="${GITEE_MIRROR_KEEP:-5}"
GITEE_MIRROR_DRY_RUN="${GITEE_MIRROR_DRY_RUN:-true}"

# Pre-validation: an illegal KEEP must be caught before any network request. Otherwise the error only surfaces in the
# cleanup section after the upload finished (measured up to 456s), i.e. after uploading the whole APK for nothing.
if ! [[ "$GITEE_MIRROR_KEEP" =~ ^[0-9]+$ ]]; then
  fail "GITEE_MIRROR_KEEP must be a non-negative integer, got ${GITEE_MIRROR_KEEP}"
fi

API="https://gitee.com/api/v5/repos/${GITEE_OWNER:-}/${GITEE_REPO:-}"
DOWN_URL="https://gitee.com/${GITEE_OWNER:-}/${GITEE_REPO:-}/releases/download/${TAG}/${APKF}"

# Guard 1: the ref must be a V tag. On dispatch the ref is mandatory, and picking a branch would treat "main" as a tag
# and create a Gitee Release called main.
if [[ ! "$TAG" =~ ^V[0-9]+ ]]; then
  fail "Gitee mirror skipped: ref is not a V tag (${TAG:-<empty>})"
fi
if [ -z "${GITEE_TOKEN:-}" ] || [ -z "${GITEE_OWNER:-}" ] || [ -z "${GITEE_REPO:-}" ]; then
  fail "Gitee mirror skipped: GITEE_TOKEN / GITEE_OWNER / GITEE_REPO are not all configured"
fi
if [ ! -f "${APKF_PATH}" ]; then
  fail "Gitee mirror skipped: artifact not found (${APKF_PATH:-<empty>})"
fi

# The upload budget, in seconds, from the file size: size / 8KB/s, times 1.5, never below 1200.
# Measured uplink from a GitHub runner (overseas) to Gitee (mainland): 13.6-16.9 KB/s, so 8KB/s with a 1.5x margin covers it.
# Those two measurements are historical, from slow runs (V9.0.4: 8.59MB took 541-631s). The same link has since been
# observed far faster -- release a recorded CI run moved 8.6MB in 5.16s, about 1630 KB/s, a hundred times the numbers
# above. So read 8KB/s as a floor for the timeout, not as an expected throughput: the budget is a "this is stuck" upper
# bound, and tightening it towards the fast figure would turn one bad minute on the wire into a failed release.
# Capped at (JOB_BUDGET - JOB_OVERHEAD - 120): a single attempt that does not fit inside the job would be cancelled
# mid-flight, leaving only "cancelled" in the log. Two branches make that honest instead of silent:
#   - when the cap cannot hold even the 1200s floor, the job simply cannot carry this package: fail before any request
#     instead of spending the job to end as "cancelled";
#   - when the size-derived budget exceeds the cap, the attempt is clamped to the cap and the log names both numbers,
#     so a slow package is recognisable as "the job ran out of room", not as "the link died".
APK_BYTES=$(stat -c%s "$APKF_PATH")
UP_NEED=$(awk -v b="$APK_BYTES" -v r="$UP_RATE_BYTES" \
  'BEGIN{ t=b/r*1.5; if (t<1200) t=1200; printf "%d", int(t) }')
# No envelope from the caller means "size it here", not "fall back to an hour": a local run and any caller that forgot the
# variable still gets a job that fits this package, instead of a clamp nobody reads.
if [ -z "$JOB_BUDGET" ]; then
  JOB_BUDGET=$(( UP_NEED + JOB_OVERHEAD + MIRROR_RETRY_RESERVE ))
  echo "no KOIL_MIRROR_JOB_BUDGET given, sizing the envelope from the package: ${JOB_BUDGET}s (upload ${UP_NEED}s + phases ${JOB_OVERHEAD}s + retry reserve ${MIRROR_RETRY_RESERVE}s)"
fi
UP_BUDGET_CAP=$((JOB_BUDGET - JOB_OVERHEAD - 120))
UP_BUDGET_MIN=1200
if [ "$UP_BUDGET_CAP" -lt "$UP_BUDGET_MIN" ]; then
  fail "Gitee mirror aborted: job ${JOB_BUDGET}s minus overhead ${JOB_OVERHEAD}s leaves ${UP_BUDGET_CAP}s for the upload, under the ${UP_BUDGET_MIN}s floor; raise KOIL_MIRROR_JOB_BUDGET or shrink the package"
fi
UP_BUDGET="$UP_NEED"
if [ "$UP_NEED" -gt "$UP_BUDGET_CAP" ]; then
  UP_BUDGET="$UP_BUDGET_CAP"
  echo "the package needs ${UP_NEED}s at ${UP_RATE_BYTES} bytes/s but the job can only give ${UP_BUDGET_CAP}s: clamping this attempt to the cap"
fi

# When a second attempt is still affordable. The whole point of a retry is "the first one died early": a retry that starts
# after a nearly complete attempt just hits the same wall and pushes verification out of the job (that is how a run ends with
# only "cancelled" and no cause). So the window is what remains of the job after one more full attempt and the phases after it:
#   8.59MB -> upload 2517s at the 5KB/s floor + 1155s of phases + 900s reserve = a 4572s envelope (77 minutes), leaving
#   the reserve as the window: it covers both measured failures (541.5s, 603.7s) but refuses one that already used 1000s.
# A window below a minute is no window: the attempt would be refused anyway, and the honest answer is "re-dispatch".
UP_RETRY_AFTER=$((JOB_BUDGET - JOB_OVERHEAD - UP_BUDGET))
if [ "$UP_RETRY_AFTER" -lt 60 ]; then UP_RETRY_AFTER=0; fi
# Printed so the job arithmetic is visible in the log and in the rehearsal: tuning this used to require re-deriving three
# numbers from a failed run.
echo "upload budget ${UP_BUDGET}s (cap ${UP_BUDGET_CAP}s), retry window ${UP_RETRY_AFTER}s, job ${JOB_BUDGET}s, overhead ${JOB_OVERHEAD}s (meta ${META_BUDGET} + verify ${VERIFY_BUDGET} + clean $((LIST_CLEAN_BUDGET + DELETE_CANDIDATES * DELETE_CANDIDATE_BUDGET + ORPHAN_CANDIDATES * ORPHAN_CANDIDATE_BUDGET)))"

# The token only travels in a header, never in the URL -- a URL appears verbatim in the Actions log.
AUTH=(-H "Authorization: token ${GITEE_TOKEN}")
# Every request needs a timeout. Without it: GitHub runners are overseas, the upload to Gitee can hang with no response,
# and curl waits forever by default -- one measured Mirror step stayed stuck for 9 minutes without returning,
# and only a manual cancel ended it, or it would have held the job (default timeout 360 minutes).
# --retry-all-errors cannot be dropped: --retry only retries a whitelist (5xx / 429 / some timeouts),
# and "connection reset / empty reply" (curl exit 52/56) is not on it -- measured against a server that closes on receipt,
# --retry 2 opened a single connection and never retried once. One past cleanup skip came from exactly that
# (the log line `Gitee Release list read failed, cleanup skipped:` had nothing after the colon, because the only
#  exit code had been swallowed by 2>/dev/null).
# Requires curl >= 7.71; GitHub runners ship 8.x; an old local curl reports unknown option, which is expected.
CURL=(--connect-timeout 10 --max-time 60 --retry 3 --retry-delay 5 --retry-max-time 50)
# retry-all-errors may only go to idempotent requests. It resends POSTs as well -- creating a Release is not idempotent,
# and a resend hits 400 "already exists" -> no .id in the response -> fail -> an empty Release without an APK is left while
# the automatic release path stays green. That is exactly the state the header comment names as unacceptable.
GET_CURL=("${CURL[@]}" --retry-all-errors)
# The list has its own set: --retry-max-time 90 cannot survive --max-time 180. The rule is "stop retrying once the retry window
# exceeds retry-max-time", and a single attempt alone can eat 180 seconds -- already outside the window on entry,
# so curl never retries and the timeout case that most needs a retry gets none; plus 3 application-level rounds means a worst case of
# 3x180 = 540 seconds just to read a few dozen KB. 30 seconds is ample for a JSON list, cutting it to about 100 seconds.
LIST_CURL=("${CURL[@]}" --max-time 30 --retry-all-errors)
# The upload has its own parameter set: no --retry (a POST retry would re-upload the whole file),
# and -- deliberately -- no --speed-limit / --speed-time.
#   There is exactly one give-up line left: the **budget** below, computed from the file size rather than as a constant.
#   Measured uplink from a GitHub runner (overseas) to Gitee (mainland): 13.6-15.5 KB/s (V9.0.4, 8.59MB: 541-631s).
#   The floor is therefore 8KB/s with a 1.5x margin -- 8.59MB -> 1573s. A fixed 1200s only held up to about 16MB at
#   13.6KB/s, so it would have started failing silently as the APK grew, and bumping a constant by hand every release
#   is the kind of number nobody remembers to revisit.
#   The rate gate was removed after it killed two healthy uploads (V9.0.4 at 541.5s, V9.0.5 at 603.7s): multipart
#   upload has a silent tail by design -- the body is complete and only the server's final 201 is outstanding -- so the
#   measured rate drops to 0 for exactly as long as Gitee needs to finalise, and "below 4KB/s for 30 seconds" fired on
#   a request that was about to succeed. A bare retry of the same transport without the gate came back 201 on the first
#   try (measured on a throwaway Release), which is the evidence that the gate, not the link, was the abort.
UP_CURL=(--connect-timeout 10 --max-time "$UP_BUDGET")

# Every non-upload request also runs under `timeout`, which is the real bound: curl checks --retry-max-time only between
# attempts, so with --retry 3 --retry-max-time 50 --max-time 60 one call can still spend 60s on the last attempt after
# 50s of retry budget (measured with a stub server: --max-time 3 --retry-max-time 1 took 4.21s for two requests).
# The metadata / list / delete phases above are sized from these hard bounds, not from curl's own numbers.
tcurl() { local bound="$1"; shift; timeout "$bound" curl "$@"; }
# What actually went wrong, in words. Both the outer `timeout` and curl report through the exit status, and the old code
# threw it away with `|| true`: a create that timed out at 60s printed "failed to create the Gitee Release:" and nothing
# else, which is indistinguishable from an HTTP error whose body happens to be empty. Measured on V9.0.3, where the
# timeout had to be inferred from the 55s gap between two log lines.
curl_reason() {
  case "${1:-0}" in
    0) printf '' ;;
    124) printf 'killed by the phase timeout, no response arrived' ;;
    6) printf 'host name resolution failed' ;;
    7) printf 'connection failed' ;;
    28) printf "curl's own --max-time expired" ;;
    52) printf 'empty reply from the server' ;;
    56) printf 'connection reset while receiving' ;;
    35) printf 'TLS handshake failed' ;;
    *) printf 'curl exited %s' "$1" ;;
  esac
}
# Spot check of the public download URL (not a gate, see phase 3): one probe, bounded by SPOT_CHECK_BUDGET.
CHECK_CURL=(--connect-timeout 10 --speed-limit 2048 --speed-time 60)

# -- 1) create the Release. Two facts shape this block:
#      - creating is not idempotent: a resend hits 400 "already exists", the id is lost, and an empty Release is left
#        behind while the caller looks fine. So a blind retry is forbidden and CURL (no --retry-all-errors) is used;
#      - "no response" is not "no Release": a request killed by `timeout` may still have been executed by Gitee
#        (measured on V9.0.3: the create returned an empty body at the 55th second; the dispatched rerun 20s later found
#        nothing and created it in 13s, i.e. the first POST did not land -- but nothing proves that in general).
#    Hence every failed create is followed by a **lookup** before a second POST, and the loop is capped at two POSTs,
#    which is what META_BUDGET prices.
lookup_release() {
  tcurl 60 -sS "${GET_CURL[@]}" "${AUTH[@]}" "${API}/releases/tags/${TAG}" 2>/dev/null \
    | jq -r 'if type=="object" then (.id // empty) else empty end' 2>/dev/null || true
}

# One POST. Leaves CREATE_ID / CREATE_CODE / CREATE_RC / CREATE_BODY / CREATE_ERR for the caller and create_diag.
# It sets globals instead of printing the id: called as `X=$(create_release ...)` the function body runs in a subshell and
# every one of those variables is lost, so create_diag printed "HTTP 000" with no reason -- the same empty-diagnostic
# shape this whole change exists to remove. Caught by S26.
create_release() {
  local branch="$1"
  CREATE_CODE=$(tcurl 60 -sS "${CURL[@]}" -o /tmp/gitee-create.json -w '%{http_code}' -X POST "${AUTH[@]}" \
    -H "Content-Type: application/json" \
    -d "$(jq -n --arg t "$TAG" --arg b "$branch" '{tag_name:$t, name:$t, target_commitish:$b, prerelease:false,
          body:("Gitee mirror, production-signed build; source and full release notes in the GitHub Release " + $t)}')" \
    "${API}/releases" 2>/tmp/gitee-create.err)
  CREATE_RC=$?
  CREATE_BODY=$(head -c 300 /tmp/gitee-create.json 2>/dev/null || true)
  CREATE_ERR=$(head -c 200 /tmp/gitee-create.err 2>/dev/null | tr '\n' ' ' || true)
  CREATE_ID=$(printf '%s' "$CREATE_BODY" | jq -r 'if type=="object" then (.id // empty) else empty end' 2>/dev/null || true)
}

# "HTTP 000 (killed by the phase timeout ...) [stderr: ...]" -- the whole point of the exercise: one line that says
# which layer failed, instead of an empty string after a colon.
create_diag() {
  local d="HTTP ${CREATE_CODE:-000}" why
  why=$(curl_reason "${CREATE_RC:-0}")
  [ -n "$why" ] && d="${d} (${why})"
  [ -n "${CREATE_BODY:-}" ] && d="${d} -- response: $(printf '%s' "$CREATE_BODY" | tr '\n' ' ')"
  [ -n "${CREATE_ERR:-}" ] && d="${d} -- stderr: ${CREATE_ERR}"
  printf '%s' "$d"
}

REL_ID=$(lookup_release)
if [ -n "$REL_ID" ]; then
  echo "reusing the existing Gitee Release: ${TAG} (id=${REL_ID})"
else
  # target_commitish must name a branch that exists on Gitee, otherwise the tag cannot be created and the Release
  # call fails with a tag-creation error. A hard-coded name breaks the moment the repository renames its default
  # branch (observed: master -> main), so read the repository's own default instead. A failed lookup falls back to
  # main and lets the create report the real error rather than masking it here.
  DEFAULT_BRANCH=$(tcurl 30 -sS "${GET_CURL[@]}" "${AUTH[@]}" "${API}" 2>/dev/null \
    | jq -r 'if type=="object" then (.default_branch // empty) else empty end' 2>/dev/null || true)
  if [ -z "$DEFAULT_BRANCH" ]; then
    DEFAULT_BRANCH="main"
    echo "notice: could not read the Gitee default branch, falling back to ${DEFAULT_BRANCH}"
  else
    echo "Gitee default branch: ${DEFAULT_BRANCH}"
  fi
  for _create_round in 1 2; do
    create_release "$DEFAULT_BRANCH"
    REL_ID="$CREATE_ID"
    if [ -n "$REL_ID" ]; then
      echo "created Gitee Release: ${TAG} (id=${REL_ID})"
      break
    fi
    echo "::warning::create attempt ${_create_round}/2 failed: $(create_diag)"
    # Look before posting again: if the POST did land, a second one only earns a 400 and hides the real success.
    REL_ID=$(lookup_release)
    if [ -n "$REL_ID" ]; then
      echo "the Release exists after all; reusing it (id=${REL_ID}) -- the POST failed in transit, not at Gitee"
      break
    fi
    if [ "$_create_round" -eq 2 ]; then
      fail "failed to create the Gitee Release after 2 attempts, and the lookup found nothing after each: $(create_diag)"
    fi
    echo "the lookup after the first attempt found no Release either; posting once more"
  done
fi

# -- 2) upload the asset. multipart with field name file; Gitee has no presigned upload flow like GitHub.
#    Skip when an asset of the same name exists, keeping repeated dispatches idempotent.
EXIST=$(tcurl 60 -sS "${GET_CURL[@]}" "${AUTH[@]}" "${API}/releases/${REL_ID}" 2>/dev/null \
  | jq -r '(.assets // [])[].name' 2>/dev/null | grep -x -- "$APKF" || true)
UP_URL=""

# One upload attempt. Prints the outcome and returns 0 only when the asset is confirmed to exist on Gitee.
# The upload is the only long operation in the chain, so the duration and status go straight into the log: otherwise the
# log only shows "uploading ..." and the next line, with no way to tell slow from timed out from rate-limited.
attempt_upload() {
  echo "uploading ${APKF} (${APK_BYTES} bytes, budget ${UP_BUDGET}s)"
  UP_META=$(curl -sS "${UP_CURL[@]}" -X POST "${AUTH[@]}" \
    -F "file=@${APKF_PATH}" -o /tmp/gitee-up.json \
    -w '%{http_code} %{time_total} %{size_upload} %{speed_upload}' \
    "${API}/releases/${REL_ID}/attach_files" 2>/dev/null || true)
  # No `|| echo "000 0 0 0"`: on curl failure -w still prints (as "000 0.000000 0 0"),
  # and appending a line would make UP_META two lines and the read below take the wrong one.
  # Only a completely silent curl falls back.
  UP_META=${UP_META:-000 0 0 0}
  UP=$(cat /tmp/gitee-up.json 2>/dev/null || true)
  UP_URL=$(printf '%s' "$UP" | jq -r '.browser_download_url // empty' 2>/dev/null || true)
  # read, not `${META##* }`: four fields now, and taking the last one would read speed as the duration.
  read -r UP_CODE UP_SECS UP_SENT UP_RATE <<< "$UP_META"
  UP_CODE=${UP_CODE:-000}; UP_SECS=${UP_SECS:-0}; UP_SENT=${UP_SENT:-0}; UP_RATE=${UP_RATE:-0}
  # The old line divided the package size by the duration, so a request that died before its first body byte left
  # still printed the whole file as transferred (V9.0.2: HTTP 000 after 10s was logged as 847.2 KB/s, which reads as a
  # healthy fast upload). size_upload/speed_upload are curl's own accounting of what actually went out.
  UP_KBPS=$(awk -v r="$UP_RATE" 'BEGIN{ printf "%.1f", r/1024 }' 2>/dev/null || echo n/a)
  if [ "$UP_SENT" = "0" ]; then
    echo "upload returned HTTP ${UP_CODE} in ${UP_SECS}s: no body bytes were sent (the transfer never started)"
  else
    echo "upload returned HTTP ${UP_CODE} in ${UP_SECS}s (${UP_SENT} of ${APK_BYTES} bytes sent, ${UP_KBPS} KB/s)"
  fi
  if [ -n "$UP_URL" ]; then
    echo "uploaded asset: ${UP_URL}"
    return 0
  fi
  # Guard 2: a missing browser_download_url does not mean the upload failed -- the field name or structure may just differ
  # from expectation. Re-read the Release and confirm the asset really landed instead of misjudging success.
  if tcurl 60 -sS "${GET_CURL[@]}" "${AUTH[@]}" "${API}/releases/${REL_ID}" 2>/dev/null \
       | jq -e --arg n "$APKF" '(.assets // []) | map(.name) | index($n) != null' >/dev/null 2>&1; then
    echo "upload response had no browser_download_url, but re-reading confirms the asset exists: ${APKF}"
    return 0
  fi
  return 1
}

if [ -n "$EXIST" ]; then
  echo "asset already exists, skipping the upload (idempotent rerun)"
elif attempt_upload; then
  : # land the asset, that is all this section does
else
  # One retry, and only when both conditions hold. Two conditions:
  #   1. the status code is not a rejection. The rejection list is explicit and narrow -- 400 (bad request), 401
  #      (dead token), 403 (no write permission / per-hour quota), 404, 405, 409, 413 (asset too large), 422 --
  #      because those are answered by configuration, and a retry seconds later cannot change the answer: retrying them
  #      only mislabels a configuration problem as "the network hiccuped". Everything else is treated as transient
  #      and retried once: 000 (no response, truncated, timed out), 100 (Gitee answers an interim "continue" and the
  #      real 201 never arrives -- the exact V9.0.4 and V9.0.5 shape), 408, 429, 5xx, and codes this script has never
  #      seen (a proxy 3xx, another 1xx). A whitelist of transient codes was the old shape, and every unlisted code
  #      was then reported as "check your token" while the real cause was the link.
  #   2. the first attempt died early enough that one more full attempt still fits inside the job (see UP_RETRY_AFTER).
  #      A whole-file upload can be cut at 541s after the body was already sent and succeed on the next run in 617s,
  #      which is worth repeating; a retry that starts after a nearly complete attempt just hits the same wall and
  #      pushes verification out of the job, ending the run with only "cancelled" in the log.
  # Both callers size their job from the package (`--plan`) and both run the mirror in a job of its own, so the retry rule
  # is now the same for both: it depends only on whether a second full attempt still fits. The release chain used to share
  # its 60 minutes with the build and had to refuse the retry outright -- that is gone with the dedicated job.
  FIRST_SECS=${UP_SECS%%.*}
  case "$UP_CODE" in
    400|401|403|404|405|409|413|422) UP_RETRYABLE=0 ;;
    *) UP_RETRYABLE=1 ;;
  esac
  if [ "$UP_RETRYABLE" -eq 0 ]; then
    fail "failed to upload the asset to Gitee: HTTP ${UP_CODE} is a rejection, not a flake; retrying will not help -- check GITEE_TOKEN, write permission on the repository and the asset size limit: $(printf '%s' "$UP" | head -c 300)"
  fi
  if [ "${FIRST_SECS:-0}" -le "$UP_RETRY_AFTER" ]; then
    echo "retrying the upload: the first attempt failed with HTTP ${UP_CODE} after ${FIRST_SECS}s, inside the ${UP_RETRY_AFTER}s retry window"
    attempt_upload \
      || fail "failed to upload the asset to Gitee after two attempts: $(printf '%s' "$UP" | head -c 300)"
  else
    fail "failed to upload the asset to Gitee: the first attempt already used ${FIRST_SECS}s, past the ${UP_RETRY_AFTER}s retry window (a second attempt would not fit the job); re-dispatch the workflow instead of retrying inside the job: $(printf '%s' "$UP" | head -c 300)"
  fi
fi

# Probe the download URL: print "status code \t bytes \t last-hop URL".
# - tab separated: redirect_url may be empty or contain spaces, and space separation would misalign downstream parsing.
# - a UA is sent: the Gitee download CDN sometimes rejects bare curl without one.
# - redirect_url is the final hop after the whole redirect chain, showing where a 302/000 got stuck.
probe_size() {
  local url="$1" max_time="$2" out
  out=$(curl -sSL \
    -A "KOiL-CI/1.0 (+https://github.com/ZSPOP/KOiL)" \
    -o /dev/null \
    -w '%{http_code}\t%{size_download}\t%{redirect_url}' \
    "${CHECK_CURL[@]}" --max-time "$max_time" "$url" 2>/dev/null || true)
  if [ -z "$out" ]; then
    printf '000\t0\t\n'
  else
    printf '%s\n' "$out"
  fi
}

# -- 3) verification. Two different questions, answered on purpose from two different sources:
#    a) "is the whole file really on Gitee": the Release metadata (GET /releases/{id}) carries `size` for each asset --
#       Gitee's own record of what it stored. When it is there, it is the gate: a millisecond read that never touches the
#       download CDN, and the only check that can tell "stored, whole" from "stored, truncated".
#       Measured on V9.0.4: the upload answered 201, the asset downloaded at exactly the local byte count -- and the
#       metadata entry carried the name with no `size` field at all. The old gate read `size` alone, so it reported
#       "the Release metadata reports no asset named ..." for an asset that was listed and complete, and reddened the
#       first real tag of this chain. Hence four states below instead of one: the difference between "not listed",
#       "listed but unsized" and "the read failed" is what was missing.
#    b) "can a user download it right now": one bounded probe of the public URL, best effort. A 302 for a while after an
#       upload is normal (the CDN mapping propagates; measured over 2.5 minutes on V9.0.3), so a failing probe is a
#       ::notice::, never a failure. Gating on it is what turned a healthy upload into a red run.
LOCAL_SIZE=$(stat -c%s "$APKF_PATH")

# One metadata read answers both questions about the asset: is it listed, and what size did Gitee record for it.
# Prints "<state>|<value>":
#   sized|<bytes>    listed, and Gitee reports a size -- the strong gate
#   unsized|<empty>  listed, but Gitee reports no size for it (measured on V9.0.4)
#   absent|<empty>   the Release answered and does not list this asset name
#   http|<code>      the read itself did not answer -- nothing can be concluded about the asset
# A state word rather than "an empty size" on purpose: "" cannot be told apart from "jq found nothing", and conflating
# those two is exactly what produced the false "no asset named" report.
asset_state() {
  local tmp code size
  tmp=$(mktemp)
  code=$(tcurl 60 -sS "${GET_CURL[@]}" "${AUTH[@]}" -o "$tmp" -w '%{http_code}' "${API}/releases/${REL_ID}" 2>/dev/null || true)
  case "${code:-000}" in
    200)
      if jq -e --arg n "$APKF" '(.assets // []) | map(.name) | index($n) != null' "$tmp" >/dev/null 2>&1; then
        size=$(jq -r --arg n "$APKF" '(.assets // []) | map(select(.name == $n)) | (.[0].size // empty)' "$tmp" 2>/dev/null || true)
        if [ -n "$size" ] && [ "$size" != "null" ]; then
          printf 'sized|%s\n' "$size"
        else
          printf 'unsized|\n'
        fi
      else
        printf 'absent|\n'
      fi
      ;;
    *) printf 'http|%s\n' "${code:-000}" ;;
  esac
  rm -f "$tmp"
}

CHECK_URL="${UP_URL:-$DOWN_URL}"
STATE=unknown
VALUE=""
REMOTE_SIZE=""
for _size_try in 1 2 3; do
  IFS='|' read -r STATE VALUE <<< "$(asset_state)"
  if [ "$STATE" = "sized" ] && [ "$VALUE" = "$LOCAL_SIZE" ]; then
    REMOTE_SIZE="$VALUE"
    break
  fi
  case "$STATE" in
    sized)   echo "asset size check ${_size_try}/3: the Release metadata reports ${VALUE} bytes for ${APKF}, local ${LOCAL_SIZE} bytes" ;;
    unsized) echo "asset size check ${_size_try}/3: the Release metadata lists ${APKF} but reports no size for it" ;;
    absent)  echo "asset size check ${_size_try}/3: the Release metadata does not list ${APKF}" ;;
    *)       echo "asset size check ${_size_try}/3: the metadata read did not answer (HTTP ${VALUE})" ;;
  esac
  [ "$_size_try" -lt 3 ] && sleep "$RETRY_SLEEP"
done

if [ "$STATE" = "sized" ] && [ -n "$REMOTE_SIZE" ]; then
  echo "Gitee mirror check passed: the Release metadata reports ${REMOTE_SIZE} bytes for ${APKF}"
elif [ "$STATE" = "sized" ]; then
  fail "Gitee mirror check failed: the Release metadata reports ${VALUE} bytes for ${APKF}, local ${LOCAL_SIZE} bytes; cleanup skipped because the check failed"
elif [ "$STATE" = "unsized" ]; then
  # Gitee lists the asset but records no size, so the metadata proves existence and not wholeness. The byte count then
  # has to come from the file itself: one bounded probe, and its answer is the gate because nothing else is left to
  # trust. When even that cannot answer (the 302 window right after an upload), the asset is still listed by Gitee's
  # own metadata, so the run stays green and says what it could not confirm -- the alternative is the false red this
  # branch exists for.
  IFS=$'\t' read -r CODE SIZE REDIRECT <<< "$(probe_size "$CHECK_URL" "$SPOT_CHECK_BUDGET")"
  if [ "$CODE" = "200" ] && [ "$SIZE" = "$LOCAL_SIZE" ]; then
    echo "Gitee mirror check passed: the Release metadata lists ${APKF} without a size, the download reported ${SIZE} bytes"
  elif [ "$CODE" = "200" ]; then
    fail "Gitee mirror check failed: the Release metadata lists ${APKF} without a size and the download reported ${SIZE} bytes, local ${LOCAL_SIZE} bytes; cleanup skipped because the check failed"
  else
    echo "::notice::the Release metadata lists ${APKF} without a size and the download could not be measured (HTTP ${CODE}${REDIRECT:+ / last hop ${REDIRECT}}); counted as listed, not as verified-whole"
    echo "Gitee mirror check passed: the Release metadata lists ${APKF} (no size reported, length unconfirmed)"
  fi
else
  fail "Gitee mirror check failed: ${APKF} is not in the Release metadata after 3 reads (last state: ${STATE}, HTTP ${VALUE:-unknown}); cleanup skipped because the check failed"
fi

# The spot check reuses the probe below only for its -w format; it has no retry loop, because a slow CDN is expected and
# the metadata above has already answered the question the mirror actually cares about.
IFS=$'\t' read -r CODE SIZE REDIRECT <<< "$(probe_size "$CHECK_URL" "$SPOT_CHECK_BUDGET")"
if [ "$CODE" = "200" ] && [ "$SIZE" = "$LOCAL_SIZE" ]; then
  echo "download spot check passed: HTTP ${CODE} / ${SIZE} bytes / ${CHECK_URL}"
else
  echo "::notice::download spot check did not pass yet: HTTP ${CODE} / ${SIZE} bytes${REDIRECT:+ (last hop ${REDIRECT})} / ${CHECK_URL}; expected right after an upload -- the CDN mapping catches up on its own, and the metadata check above already proves the asset is stored"
fi

# Gating this used to be a five-attempt retry loop over the download URL; it was removed with the switch to the metadata
# gate, because the loop could only ever convert "the CDN has not caught up yet" into a red run -- the very failure it
# existed to survive.

# -- 4) cleanup. A free Gitee repo gets 1GB (code plus assets combined) with a 100MB single-file cap;
#    each version is about 6.6MB, so about 150 versions fill it, not urgent -- but manual cleanup is bound to be forgotten.
#
#    Candidate criteria (three; missing one could silently delete the wrong thing):
#      a. tag name matches ^V[0-9]   -- excludes hand-made or otherwise-purposed Releases
#      b. contains a KOiL-* asset    -- excludes Releases with no mirrored build
#      c. excludes the current TAG   -- when re-uploading an old version that Release has an old created_at,
#                                       may rank outside keep; without the exclusion it would be deleted right after upload
#
#    Ordering uses the version number (sort -V), not created_at: cleanup means "keep the newest few versions".
#    created_at lies in the re-upload case -- a re-uploaded old version is just created and would be protected as "recent",
#    while a newer version number gets deleted first (a re-uploaded old version must never outrank a newer one).
#    sort -V orders versions and handles V1.9 / V1.10 digit widths correctly, with no fallback to plain string ordering.
# Reading the list retries up to 3 times. --retry-all-errors does not cover "HTTP 200 with an empty or truncated body",
# which is exactly the common shape under rate limiting, so both the retry and the criterion sit in the application layer: can jq produce an array.
#
# Do not take RC with `|| true`: that yields the 0 of true and loses the exit code, the only thing that classifies the failure;
# and no 2>/dev/null either -- a past log had nothing after "cleanup skipped:", because
# stderr was swallowed and there was no telling reset(56) from timeout(28).
ALL=""; RC=0; BYTES=0
for _try in 1 2 3; do
  ERR=$(mktemp)
  ALL=$(tcurl 30 -sS "${LIST_CURL[@]}" "${AUTH[@]}" "${API}/releases?per_page=100" 2>"$ERR"); RC=$?
  BYTES=$(printf '%s' "$ALL" | wc -c)
  # Check the byte count before handing it to jq. Measured: jq 1.6 returns 0 for `-e 'type=="array"'` on empty input
  # (no output still counts as pass), only 1.7 correctly returns 4; an empty body silently slips past the guard on 1.6.
  #
  # But that was not the cause of that skip: the runner has jq 1.7, and that warning printing at all proves
  # $ALL really was 0 bytes and the guard worked (1.6 would pass silently and then `jq 'length'`
  # would see an empty string). This layer targets old images and local dev environments.
  if [ "$BYTES" -gt 0 ] && printf '%s' "$ALL" | jq -e 'type=="array"' >/dev/null 2>&1; then
    rm -f "$ERR"
    break
  fi
  echo "::warning::Gitee Release list read failed on attempt ${_try}/3 (curl exit ${RC}, ${BYTES} bytes): $(head -c 200 "$ERR" 2>/dev/null | tr '\n' ' ')"
  rm -f "$ERR"
  if [ "$_try" -lt 3 ]; then sleep "$RETRY_SLEEP"; fi
done
if [ "$BYTES" -eq 0 ] || ! printf '%s' "$ALL" | jq -e 'type=="array"' >/dev/null 2>&1; then
  # (the byte-count criterion is the same: jq 1.6 lets empty input through, so jq alone is not enough)
  # Go through fail rather than a hard-coded exit 0: fail splits by caller -- the automatic release only warns and exits 0
  # (the Release is already out, the release chain must not suffer), the re-upload chain exits 1 so the job goes red. The old exit 0
  # let an unreadable list pass quietly on the re-upload chain too, exactly the "#38: the re-upload chain must not stay green with a gap" rule recurring elsewhere.
  fail "Gitee Release list read failed three times; cleanup was not executed this run (upload and check already completed, the mirror is usable)" \
       "Gitee mirror failed (${TAG}): cleanup not executed -- the list read failed three times. The APK and Release are kept; rerun once to recompute against the current list (cleanup is idempotent)"
fi
TOTAL=$(printf '%s' "$ALL" | jq 'length')
# Print the mirror version count separately: cleanup only counts entries meeting criteria a/b,
# and comparing TOTAL against the retention count would misjudge the dry-run list (e.g. only 6 of 8 count).
CAND=$(printf '%s' "$ALL" | jq -r '
  map(select(.tag_name | test("^V[0-9]")))
  | map(select(((.assets // []) | map(.name // "") | map(select(test("^KOiL-"))) | length) > 0))
  | .[] | "\(.id)\t\(.tag_name)"')
ELIGIBLE=$(printf '%s\n' "$CAND" | grep -c . || true)
echo "Gitee currently has ${TOTAL} Release(s), ${ELIGIBLE} of them mirror versions, keeping the ${GITEE_MIRROR_KEEP} highest version numbers (dry-run=${GITEE_MIRROR_DRY_RUN})"
# Named orphan tag sweep.
#
# Its position has two constraints: after ALL (the /releases list) is available -- so it can prove "this tag really has
# no Release"; and before the DEL_N "nothing to clean -> exit 0" -- otherwise this step never runs.
#
# Why named: the candidate criteria are built from /releases, and a tag without a Release is never reached.
# The swapped delete order stops new orphans, but older orphans already in place must be swept by name once.
#
# None of the three guards is optional. Naming the TAG currently being re-uploaded would create the reverse gap
# "Release without tag" -- harder to spot than an orphan, because the Release list still looks right.
# The orphan sweep failure flag. See the else branch below: this delete has no self-healing path, so a failure must make the whole chain red.
ORPHAN_FAIL=0

if [ -n "${GITEE_MIRROR_EXTRA_TAGS:-}" ]; then
  REL_TAGS=$(printf '%s' "$ALL" | jq -r '.[].tag_name' 2>/dev/null || true)
  # Do not write `for _t in ${X//,/ }`: unquoted it does word splitting + pathname expansion,
  # and a tag name with * or ? would expand into file names before the ^V[0-9] guard below, making the guard useless.
  IFS=',' read -ra _tags <<< "$GITEE_MIRROR_EXTRA_TAGS"
  # Orphan deletes share the same 30s-per-delete bound as the Release cleanup, so this run deletes at most
  # DELETE_CANDIDATES of them too; the rest stay for the next dispatch (the sweep is idempotent: it reads the
  # current list each time, and an orphan tag stays an orphan until deleted).
  _orphan_dels=0
  for _t in "${_tags[@]}"; do
    _t="${_t//[[:space:]]/}"
    [ -z "$_t" ] && continue
    if ! [[ "$_t" =~ ^V[0-9] ]]; then
      echo "::warning::skipping illegal tag name ${_t} (must match ^V[0-9], to avoid deleting something like main)"
      continue
    fi
    if [ "$_t" = "$TAG" ]; then
      echo "::warning::skipping current TAG ${_t} (it is the version being re-uploaded)"
      continue
    fi
    # Here-string, not a pipe: with `set -o pipefail`, `printf ... | grep -q` reports failure when grep exits early and
    # printf is killed by SIGPIPE -- an orphan check that silently says "no Release" and deletes the tag.
    if grep -qxF "$_t" <<< "$REL_TAGS"; then
      echo "::warning::${_t} still has a Release, not an orphan, skipping (use keep cleanup instead)"
      continue
    fi
    if [ "$GITEE_MIRROR_DRY_RUN" = "true" ]; then
      echo "[dry-run] would delete orphan tag ${_t} (no Release left in /releases)"
    elif [ "$_orphan_dels" -ge "$DELETE_CANDIDATES" ]; then
      echo "::warning::orphan deletes are capped at ${DELETE_CANDIDATES} per run (each costs up to 30s inside the job budget); ${_t} and any later tag are left for the next run"
      break
    else
      # The return value must be captured. An orphan tag is absent from /releases, so the cleanup candidates never reach it --
      # a failure here has no second chance (only rerunning the same dispatch retries), and a bare del_tag
      # would drop return 1, then DEL_N computes "nothing to clean" and exits 0, i.e. "came specifically to delete orphans,
      # failed, and stayed green". Same principle as "#38: the re-upload chain must not stay green with a gap".
      _orphan_dels=$(( _orphan_dels + 1 ))
      if ! del_tag "$_t"; then
        echo "::error::failed to delete orphan tag ${_t} with no self-healing path (it is absent from /releases); delete it by hand with git push --delete refs/tags/${_t}"
        ORPHAN_FAIL=1
      fi
    fi
  done
fi
# LC_ALL=C: sort -V version ordering is locale independent. -k2,2 compares only the tag field,
# otherwise the numeric id is compared first ("123\tV9.0.10" vs "45\tV9.0.9").
SORTED=$(printf '%s\n' "$CAND" | LC_ALL=C sort -V -t$'\t' -k2,2)
DEL_N=$(( ELIGIBLE - GITEE_MIRROR_KEEP ))
if [ "$DEL_N" -le 0 ]; then
  # With a failed orphan delete this "nothing to clean" would swallow the failure: ELIGIBLE <= KEEP is the norm (Gitee holds 2-3,
  # keep=5), leaving a single nice-looking exit 0 line. The failure must be paid before the exit.
  if [ "$ORPHAN_FAIL" = "1" ]; then
    fail "orphan tag cleanup failed (see the ::error above) and the Release cleanup has nothing to delete" \
      "Gitee cleanup failed (${TAG}): the mirror is complete (upload and check passed), but the orphan tag cleanup failed; delete it by hand with git push --delete"
  fi
  echo "nothing to clean"
  exit 0
fi
TO_DEL_ALL=$(printf '%s\n' "$SORTED" | head -n "$DEL_N" | awk -F'\t' -v cur="$TAG" '$2 != cur')
# One round deletes at most DELETE_CANDIDATES Releases. JOB_OVERHEAD prices 60s per candidate (30s tag + 30s Release),
# so the closed arithmetic only holds under that cap. keep=0 on the five Releases that exist today would want four
# deletions, i.e. 240s against the 180s priced in, and the run would end as "cancelled" inside cleanup -- the exact
# shape this PR exists to remove. Cleanup is idempotent (each run recomputes against the current list), so the remainder
# is deferred to the next run rather than deleted now.
TO_DEL=$(printf '%s\n' "$TO_DEL_ALL" | head -n "$DELETE_CANDIDATES")
DEL_TOTAL=$(printf '%s\n' "$TO_DEL_ALL" | grep -c . || true)
DEL_CAPPED=$(printf '%s\n' "$TO_DEL" | grep -c . || true)
if [ "$DEL_TOTAL" -gt "$DEL_CAPPED" ]; then
  echo "deleting ${DEL_CAPPED} Release(s) this run and deferring $(( DEL_TOTAL - DEL_CAPPED )) to the next one: one round deletes at most ${DELETE_CANDIDATES}, the number the job budget prices in"
fi
if [ -z "$TO_DEL" ]; then
  if [ "$ORPHAN_FAIL" = "1" ]; then
    fail "orphan tag cleanup failed (see the ::error above); the only pending item is the current TAG" \
      "Gitee cleanup failed (${TAG}): the mirror is complete (upload and check passed), but the orphan tag cleanup failed; delete it by hand with git push --delete"
  fi
  echo "nothing to clean (the only pending item is the current TAG)"
  exit 0
fi
# dry-run with real pending items -- the only moment that needs a human decision. A workflow comment saying "flip it to false
# around the sixth release" only works if someone remembers, and that day everyone sees just one "nothing to clean" line.
# Letting it raise an annotation: quiet normally, but pinned on the run list when it happens, one glance away.
if [ "$GITEE_MIRROR_DRY_RUN" = "true" ]; then
  DEL_PREVIEW=$(printf '%s\n' "$TO_DEL" | grep -c . || true)
  # The text must say what "you, this run" should do. The automatic chain already defaults to dry_run=false, so reaching here
  # mostly means a manual dispatch (inputs.dry_run defaults to true in gitee-mirror.yml) -- telling someone whose workflow
  # already says false to "set GITEE_MIRROR_DRY_RUN to false" leaves them with nowhere to go.
  echo "::warning::dry-run: ${DEL_PREVIEW} pending deletion(s) listed this run (see the [dry-run] lines above), nothing deleted. After confirming the list, dispatch again with dry_run=false"
fi

# An explicit statement before a real delete. dry_run used to require editing env in two files; with a dispatch
# input a dropdown click really deletes, and keep=0 can wipe every mirrored Release at once.
# That friction was a safety valve, and once removed the log must at least not hide this line -- otherwise a real delete
# and a rehearsal read almost the same in the logs.
if [ "$GITEE_MIRROR_DRY_RUN" != "true" ]; then
  DEL_COUNT=$(printf '%s\n' "$TO_DEL" | grep -c . || true)
  # With keep=0, "keeping 0" is literally true but reads as "everything deleted" -- actually the current TAG is excluded
  # from the delete list and one Release remains. In a real delete this line is the only confirmation, so it must be precise.
  if [ "$GITEE_MIRROR_KEEP" = "0" ]; then
    echo "::warning::dry-run=false, really deleting ${DEL_COUNT} Gitee Release(s) (keeping only the current ${TAG})"
  else
    echo "::warning::dry-run=false, really deleting ${DEL_COUNT} Gitee Release(s) (keeping the ${GITEE_MIRROR_KEEP} highest version numbers)"
  fi
fi
while IFS=$'\t' read -r rid rtag; do
  [ -z "${rid:-}" ] && continue
  if [ "$GITEE_MIRROR_DRY_RUN" = "true" ]; then
    echo "[dry-run] would delete tag=${rtag} / Release id=${rid} (tag via git push --delete, Release via API; tag first, then Release)"
    continue
  fi
  # Order: delete the tag first, the Release second.
  #
  # The reverse (Release then tag) causes orphan tags: when the tag delete fails the Release is already gone,
  # and the leftover "tag without Release" is permanently invisible to the candidate criteria (built from /releases) --
  # not in the next round, not in ten rounds, and the fault cannot heal. That is how orphans accumulate.
  #
  # After the swap, a failed tag delete leaves the Release in place, so it is still a candidate next round and retried automatically.
  # The cost is one extra del_tag round when the Release succeeds and the tag fails, handled idempotently (see del_tag).
  if ! del_tag "$rtag"; then
    # Capturing the return value is the point of the swap. Without it, del_tag's return 1 is decorative
    # (the script has no set -e), the next line deletes the Release anyway, and the orphan tag is recreated identically.
    echo "::warning::failed to delete tag ${rtag}, keeping Release id=${rid} for the next retry"
    continue
  fi
  # No `|| echo 000`: the same pitfall as UP_META -- on curl failure -w still prints 000,
  # and appending a line makes RC two lines, which `case` cannot match and treats as another error code.
  # DELETE on GET_CURL is safe: 404 is already mapped to "deleted together with the tag, treated as success",
  # so a repeated delete looks and ends the same; that leaves creating a Release as the only non-idempotent non-retry exception, easy to remember.
  # --max-time 30: the cleanup bound in JOB_OVERHEAD assumes 30s here and 30s in del_tag, per deleted candidate.
  RC=$(tcurl 30 -sS -o /dev/null -w '%{http_code}' "${GET_CURL[@]}" --max-time 30 -X DELETE "${AUTH[@]}" "${API}/releases/${rid}" 2>/dev/null || true)
  RC=${RC:-000}
  case "$RC" in
    200|204) echo "deleted Release id=${rid} (HTTP ${RC})" ;;
    # 404 is not a failure. The id was just read from /releases, so a 404 can only mean it is already gone --
    # measured: Gitee deleting a tag cascades to its Release (not the other way: deleting a Release keeps the tag).
    # When del_tag above succeeded this is bound to be 404. Calling it a failure would make the log look like the Release delete failed
    # although the goal was already met, and only a manual id comparison would confirm it.
    #
    # This branch holds only because a failed del_tag above continues -- reaching here means the tag was deleted and
    # the Release was carried away by the cascade. Reverting to "Release then tag" or dropping that continue (see #39)
    # turns 404 back into "a real failure silently swallowed".
    404) echo "Release id=${rid} no longer exists (deleted together with the tag), treated as success" ;;
    *) echo "::warning::deleting Release id=${rid} returned HTTP ${RC} (continuing, not blocking later items)" ;;
  esac
done <<< "$TO_DEL"

# The real-delete path must pay the failure once too: otherwise an orphan failure is drowned by later delete logs.
#
# Write it as if + explicit exit 0. `[ ... ] && fail` short-circuits to 1 when ORPHAN_FAIL=0,
# and that is the last statement of the script -- the process exit code becomes 1, so the main path "cleanup succeeded,
# no orphan failure" turns red unconditionally. The two earlier exits use the same form safely only because exit 0 follows them;
# that premise is written nowhere, so this one is unified into an if.
if [ "$ORPHAN_FAIL" = "1" ]; then
  fail "orphan tag cleanup failed (see the ::error above); the Release cleanup completed as planned" \
      "Gitee cleanup failed (${TAG}): the mirror is complete (upload and check passed), but the orphan tag cleanup failed; delete it by hand with git push --delete"
fi
exit 0
