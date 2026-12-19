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
#   2. target_commitish can only be "master": Gitee's default branch, of a different origin than GitHub's SHA,
#      and writing a SHA returns 404.
#   3. the download goes through a 302 redirect, so verification needs -L or only the 302 is seen. A 302 may also mean
#      "the asset was just uploaded and the CDN is not ready", so the verification retry window must be minutes, not seconds.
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

# The job this runs inside is 60 minutes (gitee-mirror.yml; android-release.yml is also 60 and spends about 12 on the build).
# Budgets are computed inside that envelope rather than picked as isolated constants, because the phases compete for it:
#   pre-upload metadata + one upload attempt (UP_BUDGET) + a possible retry + verification + cleanup.
#
# JOB_OVERHEAD is the **sum of every non-upload phase's own bound**, not an estimate. Each bound below is enforced by the
# `timeout` command around the call (or by a wall-clock deadline), so this arithmetic cannot be quietly outgrown:
#   META   -- five calls at 60s (tag lookup, Release create, asset list, and the re-read that **each** failed upload issues,
#             so a create plus two failed attempts makes five) = 300s
#   VERIFY -- two URLs (upload-response URL, then the self-built fallback), each CHECK_URL_BUDGET seconds in total
#             (deadline, not per probe) = 480s
#   CLEAN  -- three list rounds (30s + 5s each) = 105s, plus up to 3 Release deletions at 30s + 30s = 180s,
#             plus up to 3 orphan tag deletions at 30s = 90s (the two kinds come from different inputs and stack)
# A past review measured the old constant 900 against five --max-time 600 probes (~3095s worst per URL) and it was 3x under.
# The `timeout` wrapper is what makes the numbers true rather than nominal: curl checks --retry-max-time only *between*
# attempts, so one in-flight transfer still runs its whole --max-time (measured: --max-time 3 --retry-max-time 1 = 4.21s).
# Overridable (both constants) so the offline rehearsal compresses the clock instead of sleeping for an hour.
META_BUDGET=300
CHECK_URL_BUDGET="${KOIL_MIRROR_CHECK_URL_BUDGET:-240}"
LIST_CLEAN_BUDGET=105
DELETE_CANDIDATE_BUDGET=60
DELETE_CANDIDATES=3
ORPHAN_CANDIDATE_BUDGET=30
ORPHAN_CANDIDATES=3
JOB_BUDGET="${KOIL_MIRROR_JOB_BUDGET:-3600}"
JOB_OVERHEAD="${KOIL_MIRROR_JOB_OVERHEAD:-$(( META_BUDGET + 2 * CHECK_URL_BUDGET + LIST_CLEAN_BUDGET + DELETE_CANDIDATES * DELETE_CANDIDATE_BUDGET + ORPHAN_CANDIDATES * ORPHAN_CANDIDATE_BUDGET ))}"

# The upload budget, in seconds, from the file size: size / 8KB/s, times 1.5, never below 1200.
# Measured uplink from a GitHub runner (overseas) to Gitee (mainland): 13.6-16.9 KB/s, so 8KB/s with a 1.5x margin covers it.
# Capped at (JOB_BUDGET - JOB_OVERHEAD - 120): a single attempt that does not fit inside the job would be cancelled
# mid-flight, leaving only "cancelled" in the log. Two branches make that honest instead of silent:
#   - when the cap cannot hold even the 1200s floor, the job simply cannot carry this package: fail before any request
#     instead of spending the job to end as "cancelled";
#   - when the size-derived budget exceeds the cap, the attempt is clamped to the cap and the log names both numbers,
#     so a slow package is recognisable as "the job ran out of room", not as "the link died".
APK_BYTES=$(stat -c%s "$APKF_PATH")
UP_BUDGET_CAP=$((JOB_BUDGET - JOB_OVERHEAD - 120))
UP_BUDGET_MIN=1200
if [ "$UP_BUDGET_CAP" -lt "$UP_BUDGET_MIN" ]; then
  fail "Gitee mirror aborted: job ${JOB_BUDGET}s minus overhead ${JOB_OVERHEAD}s leaves ${UP_BUDGET_CAP}s for the upload, under the ${UP_BUDGET_MIN}s floor; raise KOIL_MIRROR_JOB_BUDGET or shrink the package"
fi
UP_NEED=$(awk -v b="$APK_BYTES" -v floor="$UP_BUDGET_MIN" 'BEGIN{ t=b/8192*1.5; if (t<floor) t=floor; printf "%d", int(t) }')
UP_BUDGET="$UP_NEED"
if [ "$UP_NEED" -gt "$UP_BUDGET_CAP" ]; then
  UP_BUDGET="$UP_BUDGET_CAP"
  echo "the package needs ${UP_NEED}s at 8KB/s but the job can only give ${UP_BUDGET_CAP}s: clamping this attempt to the cap"
fi

# When a second attempt is still affordable. The whole point of a retry is "the first one died early": a retry that starts
# after a nearly complete attempt just hits the same wall and pushes verification out of the job (that is how a run ends with
# only "cancelled" and no cause). So the window is what remains of the job after one more full attempt and the phases after it:
#   8.59MB -> 3600 - 1155 - 1573 = 872s, which covers both measured failures (541.5s, 603.7s) but refuses a 1000s one.
# A window below a minute is no window: the attempt would be refused anyway, and the honest answer is "re-dispatch".
UP_RETRY_AFTER=$((JOB_BUDGET - JOB_OVERHEAD - UP_BUDGET))
if [ "$UP_RETRY_AFTER" -lt 60 ]; then UP_RETRY_AFTER=0; fi
# Printed so the job arithmetic is visible in the log and in the rehearsal: tuning this used to require re-deriving three
# numbers from a failed run.
echo "upload budget ${UP_BUDGET}s (cap ${UP_BUDGET_CAP}s), retry window ${UP_RETRY_AFTER}s, job ${JOB_BUDGET}s, overhead ${JOB_OVERHEAD}s (meta ${META_BUDGET} + verify $((2 * CHECK_URL_BUDGET)) + clean $((LIST_CLEAN_BUDGET + DELETE_CANDIDATES * DELETE_CANDIDATE_BUDGET + ORPHAN_CANDIDATES * ORPHAN_CANDIDATE_BUDGET)))"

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
#   Measured uplink from a GitHub runner (overseas) to Gitee (mainland): 13.6-15.5 KB/s (V1.0.4, 8.59MB: 541-631s).
#   The floor is therefore 8KB/s with a 1.5x margin -- 8.59MB -> 1573s. A fixed 1200s only held up to about 16MB at
#   13.6KB/s, so it would have started failing silently as the APK grew, and bumping a constant by hand every release
#   is the kind of number nobody remembers to revisit.
#   The rate gate was removed after it killed two healthy uploads (V1.0.4 at 541.5s, V1.0.5 at 603.7s): multipart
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
# Verification download: the per-probe --max-time is supplied by check_url from the URL's remaining deadline
# (CHECK_URL_BUDGET above), so five probes cannot each burn 600 seconds and push the job into "cancelled".
# The rate-based give-up stays: below 2KB/s over 60 seconds is a genuinely dead link.
CHECK_CURL=(--connect-timeout 10 --speed-limit 2048 --speed-time 60)

# -- 1) create the Release. Idempotent: reuse a Release that already exists under the same tag, never recreate.
#    The only way to recreate is deleting the whole one (limitation 1), which would make a rerun destructive.
REL=$(tcurl 60 -sS "${GET_CURL[@]}" "${AUTH[@]}" "${API}/releases/tags/${TAG}" 2>/dev/null || true)
REL_ID=$(printf '%s' "$REL" | jq -r 'if type=="object" then (.id // empty) else empty end' 2>/dev/null || true)
if [ -n "$REL_ID" ]; then
  echo "reusing the existing Gitee Release: ${TAG} (id=${REL_ID})"
else
  # Creating a Release is not idempotent: CURL (without --retry-all-errors) is used deliberately here.
  REL=$(tcurl 60 -sS "${CURL[@]}" -X POST "${AUTH[@]}" \
    -H "Content-Type: application/json" \
    -d "$(jq -n --arg t "$TAG" '{tag_name:$t, name:$t, target_commitish:"master", prerelease:false,
          body:("Gitee mirror, production-signed build; source and full release notes in the GitHub Release " + $t)}')" \
    "${API}/releases" 2>/dev/null || true)
  REL_ID=$(printf '%s' "$REL" | jq -r 'if type=="object" then (.id // empty) else empty end' 2>/dev/null || true)
  if [ -z "$REL_ID" ]; then
    fail "failed to create the Gitee Release: $(printf '%s' "$REL" | head -c 300)"
  fi
  echo "created Gitee Release: ${TAG} (id=${REL_ID})"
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
    -F "file=@${APKF_PATH}" -o /tmp/gitee-up.json -w '%{http_code} %{time_total}' \
    "${API}/releases/${REL_ID}/attach_files" 2>/dev/null || true)
  # No `|| echo "000 0"`: on curl failure -w still prints (as "000 0.000000"),
  # and appending a line would make UP_META two lines and `${UP_META##* }` take the later 0.
  # Only a completely silent curl falls back.
  UP_META=${UP_META:-000 0}
  UP=$(cat /tmp/gitee-up.json 2>/dev/null || true)
  UP_URL=$(printf '%s' "$UP" | jq -r '.browser_download_url // empty' 2>/dev/null || true)
  UP_CODE=${UP_META%% *}
  UP_SECS=${UP_META##* }
  # Throughput goes straight into the log: no more hand-computing "bytes / duration" when tuning the budget.
  UP_KBPS=$(awk -v b="$APK_BYTES" -v s="$UP_SECS" 'BEGIN{ if (s+0 > 0) printf "%.1f", b/1024/s; else printf "n/a" }' 2>/dev/null || echo n/a)
  echo "upload returned HTTP ${UP_META%% *} in ${UP_SECS}s (${UP_KBPS} KB/s)"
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
  #      real 201 never arrives -- the exact V1.0.4 and V1.0.5 shape), 408, 429, 5xx, and codes this script has never
  #      seen (a proxy 3xx, another 1xx). A whitelist of transient codes was the old shape, and every unlisted code
  #      was then reported as "check your token" while the real cause was the link.
  #   2. the first attempt died early enough that one more full attempt still fits inside the job (see UP_RETRY_AFTER).
  #      A whole-file upload can be cut at 541s after the body was already sent and succeed on the next run in 617s,
  #      which is worth repeating; a retry that starts after a nearly complete attempt just hits the same wall and
  #      pushes verification out of the job, ending the run with only "cancelled" in the log.
  # The retry only runs on the re-upload chain (workflow_dispatch, a 60-minute job of its own). The automatic release caller
  # shares its 60 minutes with a 12-minute build, so a second attempt there would eat the room the verification needs --
  # and it has a better recovery path anyway: the dispatch workflow is what a human (or the release notes) points at.
  FIRST_SECS=${UP_SECS%%.*}
  case "$UP_CODE" in
    400|401|403|404|405|409|413|422) UP_RETRYABLE=0 ;;
    *) UP_RETRYABLE=1 ;;
  esac
  if [ "$UP_RETRYABLE" -eq 0 ]; then
    fail "failed to upload the asset to Gitee: HTTP ${UP_CODE} is a rejection, not a flake; retrying will not help -- check GITEE_TOKEN, write permission on the repository and the asset size limit: $(printf '%s' "$UP" | head -c 300)"
  fi
  if [ "${GITHUB_EVENT_NAME:-}" != "workflow_dispatch" ]; then
    fail "failed to upload the asset to Gitee: HTTP ${UP_CODE} after ${FIRST_SECS}s, and the automatic release flow does not retry inside its own job; re-dispatch gitee-mirror.yml for ${TAG}: $(printf '%s' "$UP" | head -c 300)"
  fi
  if [ "${FIRST_SECS:-0}" -le "$UP_RETRY_AFTER" ]; then
    echo "retrying the upload: the first attempt failed with HTTP ${UP_CODE} after ${FIRST_SECS}s, inside the ${UP_RETRY_AFTER}s retry window"
    attempt_upload \
      || fail "failed to upload the asset to Gitee after two attempts: $(printf '%s' "$UP" | head -c 300)"
  else
    fail "failed to upload the asset to Gitee: the first attempt already used ${FIRST_SECS}s, past the ${UP_RETRY_AFTER}s retry window (a second attempt would not fit the job); re-dispatch the workflow instead of retrying inside the job: $(printf '%s' "$UP" | head -c 300)"
  fi
fi

# -- 3) anonymous download verification. "Upload returned success" proves nothing about others getting the right file:
#    prefer the download URL Gitee itself returned (always valid), and the self-built URL only as a fallback --
#    the rule "asset URL = /releases/download/{tag}/{file}" has never been verified locally.
CHECK_URL="${UP_URL:-$DOWN_URL}"
LOCAL_SIZE=$(stat -c%s "$APKF_PATH")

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

# Up to 5 attempts with 5/15/30/45 second gaps, but **the whole URL is capped at CHECK_URL_BUDGET seconds**: every probe
# gets the remaining budget as its --max-time and a gap that would cross the deadline is not slept through. Without
# that cap, five probes at 600 seconds each could not fit the 60-minute job, and the run ended as "cancelled" with no
# cause -- the failure the budget arithmetic above now forbids.
# Return 0 on success; on failure the last CODE / SIZE / REDIRECT are left for the fail text.
check_url() {
  local url="$1" attempt code size redirect
  local backoff=(5 15 30 45)
  local deadline=$(( SECONDS + CHECK_URL_BUDGET ))
  local remaining probe_budget
  for attempt in 1 2 3 4 5; do
    remaining=$(( deadline - SECONDS ))
    if [ "$remaining" -lt 1 ]; then
      echo "mirror check budget ${CHECK_URL_BUDGET}s exhausted after $(( attempt - 1 )) attempt(s)"
      return 1
    fi
    # A single probe is still allowed up to 600 seconds when the budget has that much left: 6.6MB at 37KB/s is a
    # legitimate slow link, not a dead one.
    probe_budget="$remaining"
    if [ "$probe_budget" -gt 600 ]; then probe_budget=600; fi
    IFS=$'\t' read -r code size redirect <<< "$(probe_size "$url" "$probe_budget")"
    CODE=$code
    SIZE=$size
    REDIRECT=$redirect
    if [ "$code" = "200" ] && [ "$size" = "$LOCAL_SIZE" ]; then
      return 0
    fi
    local why=""
    case "$code" in
      302) why=" (redirect chain not ready${redirect:+, last hop ${redirect}})" ;;
      000) why=" (connection failed)" ;;
    esac
    if [ "$attempt" -lt 5 ]; then
      # The gap must fit too: sleeping past the deadline only spends job time the cleanup still needs.
      if [ $(( SECONDS + backoff[attempt-1] + 1 )) -gt "$deadline" ]; then
        echo "mirror check attempt ${attempt}/5 failed (HTTP ${code} / ${size} bytes)${why}; ${CHECK_URL_BUDGET}s budget exhausted before another probe"
        return 1
      fi
      echo "mirror check attempt ${attempt}/5 failed (HTTP ${code} / ${size} bytes)${why}, retrying in $((backoff[attempt-1]))s"
      sleep "${backoff[$((attempt-1))]}"
    else
      echo "mirror check attempt ${attempt}/5 failed (HTTP ${code} / ${size} bytes)${why}, retries exhausted"
    fi
  done
  return 1
}

# The pass line must name the URL that actually passed: after a fallback the success is on DOWN_URL,
# and printing CHECK_URL (the one that just failed) sends debugging the wrong way.
OK_URL="$CHECK_URL"
if ! check_url "$CHECK_URL"; then
  if [ "$CHECK_URL" != "$DOWN_URL" ]; then
    # The fallback is a self-healing path: the run is green once the other URL passes, so no ::warning:: here
    # -- release review treats "0 warnings in run output" as a signal, and a recovered fallback would pollute it.
    # Only when neither URL passes does the fail() below emit a single ::warning::.
    echo "check via the upload-response URL failed (HTTP ${CODE} / ${SIZE} bytes), falling back to the self-built URL"
    if ! check_url "$DOWN_URL"; then
      fail "Gitee mirror check failed: HTTP ${CODE}${REDIRECT:+ (last hop ${REDIRECT})}, remote ${SIZE} bytes != local ${LOCAL_SIZE} bytes (${DOWN_URL}); cleanup skipped because the check failed"
    fi
    OK_URL="$DOWN_URL"
  else
    fail "Gitee mirror check failed: HTTP ${CODE}${REDIRECT:+ (last hop ${REDIRECT})}, remote ${SIZE} bytes != local ${LOCAL_SIZE} bytes (${CHECK_URL}); cleanup skipped because the check failed"
  fi
fi
echo "Gitee mirror check passed: HTTP ${CODE} / ${SIZE} bytes / ${OK_URL}"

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
  if [ "$_try" -lt 3 ]; then sleep 5; fi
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
    if printf '%s\n' "$REL_TAGS" | grep -qxF "$_t"; then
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
# otherwise the numeric id is compared first ("123\tV1.0.10" vs "45\tV1.0.9").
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
