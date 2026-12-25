#!/usr/bin/env bash
# Offline rehearsal of gitee-mirror.sh. PR Check (the pr-check job of android-build.yml) runs it on every
# PR because it covers only [failure paths] -- exactly the parts a normal release never reaches: a list read failure and
# an undeletable tag only appear when something is broken, and keep=5 deletes nothing before the sixth version.
#
# Usage: bash .github/scripts/test-gitee-mirror.sh
# Exit code 0 = all passed; non-zero = some case failed (the failing scenario name is printed).
#
# How: fake curl + fake git are put first in PATH. The fake curl returns fixed responses by URL shape (-w output templated
# per format token, aligned with real curl); the fake git only makes del_tag succeed, so the delete section really reaches
# "tag first, then Release" instead of continuing away. It records arguments in git.log, which S6 asserts on:
# "git really received --delete refs/tags/V9.0.3", not just the script's own log.

set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
MIRROR="${SCRIPT_DIR}/gitee-mirror.sh"

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/bin"

# -- fake curl ---------------------------------------------------------------
# Supports -o / -w / -X DELETE; for /releases?per_page=100 it can simulate "close on receipt" through $WORK/failcount
# (curl exit 56, body 0 bytes). Every DELETE is recorded in $WORK/deletes.log.
cat > "$WORK/bin/curl" <<'STUB'
#!/usr/bin/env bash
args=("$@"); url=""; out=""; fmt=""; method="GET"; upfile=""
for ((i=0;i<${#args[@]};i++)); do
  case "${args[$i]}" in
    -o) out="${args[$((i+1))]}";;
    -w) fmt="${args[$((i+1))]}";;
    -X) method="${args[$((i+1))]}";;
    # The upload's -F "file=@<path>" names the package: the stub reports its byte count as size_upload, so the log's
    # throughput comes from what was "sent" instead of a fabricated number (see the attempt_upload comment).
    -F) upfile="${args[$((i+1))]#file=@}"; i=$((i+1));;
    # -A has its value skipped explicitly: a UA string starting with http would be misjudged as a URL by the http* branch.
    -A) i=$((i+1));;
    http*) url="${args[$i]}";;
  esac
done
[ "$method" = "DELETE" ] && echo "$url" >> "$STUB_WORK/deletes.log"
# Real curl truncates the -o target when the request starts, so a call that dies before answering leaves an EMPTY file.
# Without this the stub leaves the previous run's body behind and a failed create reads a stale id (which is exactly the
# "create reported a Release it never got" shape the diagnostic work exists to catch).
[ -n "$out" ] && : > "$out"

if [[ "$url" == *"releases?per_page"* && -f "$STUB_WORK/failcount" ]]; then
  n=$(cat "$STUB_WORK/failcount" 2>/dev/null || echo 0)
  if [ "$n" -gt 0 ]; then
    echo $((n-1)) > "$STUB_WORK/failcount"
    echo "curl: (56) Recv failure: Connection reset by peer" >&2
    exit 56
  fi
fi

# dl_size overrides the bytes a probe reports: the verification step compares that number with the package on disk,
# so a rehearsal that uses a full-size fixture has to declare the matching size here.
sz=$(cat "$STUB_WORK/dl_size" 2>/dev/null || echo 1000)
# The Release metadata is the verification gate now, so its asset entry needs a name and a size. meta_size overrides the
# reported size (a truncated upload), meta_missing drops the asset entirely (the upload was accepted but nothing landed),
# and meta_no_size keeps the name but omits the size field -- the shape measured on V9.0.4, where Gitee listed the asset
# and the file downloaded at exactly the local byte count while the entry itself carried no size at all.
apk=$(cat "$STUB_WORK/apk_name" 2>/dev/null || echo "KOiL-V9.0.9-vc100-release.apk")
msz=$(cat "$STUB_WORK/meta_size" 2>/dev/null || echo "$sz")
# The asset only appears in the metadata after the upload: the pre-upload "does the asset already exist" read must see an
# empty list, otherwise every case silently takes the idempotent skip and never exercises the upload.
if [ -f "$STUB_WORK/meta_missing" ]; then
  assets='[]'
elif [ -f "$STUB_WORK/uploaded" ] || [ -f "$STUB_WORK/pre_exist" ]; then
  if [ -f "$STUB_WORK/meta_no_size" ]; then
    assets="[{\"name\":\"$apk\"}]"
  else
    assets="[{\"name\":\"$apk\",\"size\":$msz}]"
  fi
else
  assets='[]'
fi
code=200; body=""
if   [[ "$url" == *"/releases/tags/"* ]]; then
  # rel_after=N makes the tag lookup miss N times before answering: that is the "the create timed out but the POST landed"
  # shape, and the only way to prove the script looks before it posts again.
  if [ -f "$STUB_WORK/rel_after" ]; then
    n=$(cat "$STUB_WORK/rel_after" 2>/dev/null || echo 0)
    if [ "$n" -gt 0 ]; then
      echo $((n-1)) > "$STUB_WORK/rel_after"
      code=404; body='{"message":"Not Found"}'
    else
      code=200; body='{"id":99001,"tag_name":"V9.0.9"}'
    fi
  else
    code=404; body='{"message":"Not Found"}'
  fi
elif [[ "$url" == *"releases?per_page"* ]]; then
  code=200
  # The asset name must be realistic: cleanup only counts entries where assets contain a file starting with KOiL-
  # (see the CAND jq filter), and a fake name like a.apk makes ELIGIBLE=0, always taking "nothing to clean",
  # so the delete section never executes.
  body='[{"id":1,"tag_name":"V9.0.3","assets":[{"name":"KOiL-V9.0.3-vc100-release.apk"}]},{"id":2,"tag_name":"V9.0.4","assets":[{"name":"KOiL-V9.0.4-vc100-release.apk"}]},{"id":3,"tag_name":"V9.0.5","assets":[{"name":"KOiL-V9.0.5-vc100-release.apk"}]},{"id":4,"tag_name":"V9.0.6","assets":[{"name":"KOiL-V9.0.6-vc100-release.apk"}]},{"id":5,"tag_name":"V9.0.7","assets":[{"name":"KOiL-V9.0.7-vc100-release.apk"}]},{"id":6,"tag_name":"V9.0.8","assets":[{"name":"KOiL-V9.0.8-vc100-release.apk"}]}]'
elif [[ "$url" == *"/attach_files"* ]]; then
  # S14: a multipart upload has a silent tail by design -- the body is complete and only the server's final 201 is
  # outstanding. up_tail_sleep delays that answer to reproduce the shape the removed "below 4KB/s for 30 seconds" gate
  # used to abort (measured: V9.0.4 at 541.5s, V9.0.5 at 603.7s, both lost on a tail that was about to succeed).
  if [ -f "$STUB_WORK/up_tail_sleep" ]; then sleep "$(cat "$STUB_WORK/up_tail_sleep")"; fi
  code=201; body='{"browser_download_url":"https://gitee.example/dl.apk"}'
elif [[ "$url" == *"/releases" && "$method" == "POST" ]]; then
  # create_fail_left=N makes the first N create attempts die the way a real one did on V9.0.3: no response at all
  # (curl exit 28 here, "killed by the phase timeout" in production), empty body.
  if [ -f "$STUB_WORK/create_fail_left" ]; then
    n=$(cat "$STUB_WORK/create_fail_left" 2>/dev/null || echo 0)
    if [ "$n" -gt 0 ]; then
      echo $((n-1)) > "$STUB_WORK/create_fail_left"
      echo "curl: (28) Operation timed out after 60000 milliseconds with 0 bytes received" >&2
      exit 28
    fi
  fi
  code=201; body='{"id":99001,"tag_name":"V9.0.9"}'
elif [[ "$url" == *"/releases/99001"* ]]; then
  code=200; body="{\"id\":99001,\"assets\":$assets}"
  # meta_fail_left=N breaks the first N metadata reads (000, empty body) to prove the size check retries instead of
  # reporting a mirror failure on one flake.
  if [ -f "$STUB_WORK/meta_fail_left" ]; then
    n=$(cat "$STUB_WORK/meta_fail_left" 2>/dev/null || echo 0)
    if [ "$n" -gt 0 ]; then
      echo $((n-1)) > "$STUB_WORK/meta_fail_left"
      code=000; body=""
    fi
  fi
elif [ "$method" = "DELETE" ]; then
  # Deleting a Gitee tag cascades to its Release, so the DELETE after a successful tag delete is measured as 404.
  # This branch is the longest-commented and riskiest spot in the script (see the 404 branch of gitee-mirror.sh);
  # returning 200 by default would never reach it, so it is verified separately through a switch file.
  code=$(cat "$STUB_WORK/delcode" 2>/dev/null || echo 200); body=''
else code=200; body='x'; fi

# Upload rehearsals: upfail_left counts attach_files responses that are dropped (the measured failure was HTTP 100 only,
# after the whole body had been sent), and up_time replaces time_total so "the attempt used most of the budget" is stubbable.
if [[ "$url" == *"/attach_files"* && -f "$STUB_WORK/upfail_left" ]]; then
  n=$(cat "$STUB_WORK/upfail_left" 2>/dev/null || echo 0)
  if [ "$n" -gt 0 ]; then
    echo $((n-1)) > "$STUB_WORK/upfail_left"
    code=000; body=""
    # up_code names the status of that dropped attempt (401 rejection / 100 interim). It is consumed here so the
    # retry (when the code allows one) meets a real 201 and the case can assert the whole path.
    if [ -f "$STUB_WORK/up_code" ]; then
      code=$(cat "$STUB_WORK/up_code"); rm -f "$STUB_WORK/up_code"
    fi
  fi
fi

# The asset only lands in the Release metadata when the upload really answered 201, so the "already uploaded" marker is
# set here, after every override had its say -- setting it inside the branch would make a dropped upload look stored.
if [[ "$url" == *"/attach_files"* && "$code" = "201" ]]; then touch "$STUB_WORK/uploaded"; fi

# S9: the upload-response URL still 404s after the upload. The mirror must stay green (the metadata gate is what counts)
# and say so through a ::notice:: -- a CDN that has not caught up is an observation, not a failure.
if [ -f "$STUB_WORK/up_url_fail" ] && [[ "$url" == *"gitee.example"* ]]; then
  code=404; sz=0
fi

# A probe that breaks right after an upload: this no longer decides the run (the metadata gate does), but it must degrade
# into a ::notice:: rather than a failure, and it must never be mistaken for a metadata mismatch. Kept as a counter so a
# change that turns the spot check back into a gate still trips a case instead of passing quietly.
if [ -f "$STUB_WORK/dl_fail_left" ] && [ "$out" = "/dev/null" ]; then
  n=$(cat "$STUB_WORK/dl_fail_left" 2>/dev/null || echo 0)
  if [ "$n" -gt 0 ]; then
    echo $((n-1)) > "$STUB_WORK/dl_fail_left"
    code=000; sz=0
  fi
fi

[ -n "$out" ] && printf '%s' "$body" > "$out"
if [ -n "$fmt" ]; then
  # Template per format token; never return "code time" for everything: the script uses -w '%{http_code}' for :403,
  # and real curl prints only 200. Returning "200 0.100" would stop case "$RC" from matching 200|204,
  # so a successful delete would be reported by the same code as a false warning "returned HTTP 200 0.100" --
  # and "delete succeeded" is exactly what this rehearsal must prove.
  s=${fmt//%\{http_code\}/$code}
  s=${s//%\{size_download\}/$sz}
  UP_TIME=$(cat "$STUB_WORK/up_time" 2>/dev/null || echo 0.100)
  s=${s//%\{time_total\}/$UP_TIME}
  # size_upload / speed_upload: real curl reports the bytes it actually put on the wire. The stub can only claim them
  # for a 201 (the body landed); every dropped attempt reports 0 bytes, which is the shape V9.0.2 logged wrongly as
  # "847.2 KB/s" -- a division of the file size by the duration, with nothing sent at all.
  UP_SENT=0
  if [ "$code" = "201" ] && [ -n "$upfile" ] && [ -f "$upfile" ]; then UP_SENT=$(stat -c%s "$upfile" 2>/dev/null || echo 0); fi
  UP_RATE=$(awk -v b="$UP_SENT" -v t="$UP_TIME" 'BEGIN{ if (t+0 > 0) printf "%.3f", b/t; else print 0 }')
  s=${s//%\{size_upload\}/$UP_SENT}
  s=${s//%\{speed_upload\}/$UP_RATE}
  # redirect_url: empty on a real curl success; the 302 diagnostic case names it through $WORK/redirect.
  s=${s//%\{redirect_url\}/$(cat "$STUB_WORK/redirect" 2>/dev/null || true)}
  # Real curl expands the \t in -w into a tab, printf '%s' does not -- without this line the script under test
  # cannot split with IFS=$\'\t\' read, gets the whole string as code, and never verifies.
  s=${s//\\t/$'\t'}
  printf '%s' "$s"
else
  printf '%s' "$body"
fi
STUB
chmod +x "$WORK/bin/curl"

# Fake git: for the delete section to run, del_tag must first succeed, or it continues and never deletes the Release.
# Only ls-remote (orphan cross-check) and push --delete (del_tag) matter, and both always succeed.
cat > "$WORK/bin/git" <<'GITSTUB'
#!/usr/bin/env bash
echo "$*" >> "$STUB_WORK/git.log"
exit 0
GITSTUB
chmod +x "$WORK/bin/git"

# Fake APK: 1000 bytes, only used to exercise the stat/size path.
head -c 1000 /dev/urandom > "$WORK/KOiL-V9.0.9-vc100-release.apk"

FAILED=0
ok()   { echo "  ✅ $1"; }
bad()  { echo "  ❌ $1"; FAILED=1; }

# run_mirror <event> <dry_run>  -- output goes to $WORK/last.log
run_mirror() {
  local event="$1" dry="$2" keep="${3:-5}" extra="${4:-}" apk="${5:-$WORK/KOiL-V9.0.9-vc100-release.apk}" overhead="${6-300}"
  # The stub keys the Release metadata by asset name, so every run tells it which package this is; "uploaded" is cleared
  # here because the metadata must not claim an asset before this run's upload actually happens.
  basename "$apk" > "$WORK/apk_name"
  rm -f "$WORK/uploaded"
  # The job clock is compressed here, not slept through: a real job is 60 minutes, the rehearsal runs it as 2000s
  # with 300s of overhead, so the 1000-byte fixture (budget floor 1200s) yields a 500s retry window.
  # 500 is deliberately neither budget/2 (600) nor budget/3 (400): with the old 400s overhead both fractions happened
  # to print the same number, so reverting the formula slipped through the whole rehearsal unnoticed.
  # Every case asserts against that 500s, which is what pins "job - overhead - one attempt".
  # GITHUB_OUTPUT always points at a file so the failure marker (mirror_failed=1) is asserted, not just printed.
  # KOIL_MIRROR_RETRY_SLEEP=0 removes the retry pause, the only real waiting left in this rehearsal: eight cases, each
  # failing twice before succeeding, spent 5s per retry -- about 80 of the 126 seconds the whole rehearsal used to take.
  # The pause is not what any case asserts; the number of attempts and the messages are.
  PATH="$WORK/bin:$PATH" \
  STUB_WORK="$WORK" \
  GITEE_OWNER=ZSPOP GITEE_REPO=KOiL GITEE_TOKEN=FAKE \
  GITHUB_EVENT_NAME="$event" \
  GITHUB_OUTPUT="$WORK/gh_output.txt" \
  KOIL_MIRROR_JOB_BUDGET="${7:-2000}" KOIL_MIRROR_JOB_OVERHEAD="$overhead" \
  KOIL_MIRROR_RETRY_SLEEP=0 \
  GITEE_MIRROR_KEEP="$keep" GITEE_MIRROR_DRY_RUN="$dry" GITEE_MIRROR_EXTRA_TAGS="$extra" \
  bash -c 'rm -f "$GITHUB_OUTPUT"; bash "$0" "$1" V9.0.9' "$MIRROR" "$apk" > "$WORK/last.log" 2>&1
}

echo "S1: first 2 attempts reset, the 3rd succeeds (dispatch, dry_run=true)"
echo 2 > "$WORK/failcount"
run_mirror workflow_dispatch true; RC=$?
W=$(grep -c 'read failed on attempt' "$WORK/last.log" || true)
[ "$RC" -eq 0 ] && ok "exit 0" || bad "exit should be 0, got $RC"
[ "$W" -eq 2 ] && ok "2 retry warnings" || bad "retry warnings should be 2, got $W"
grep -q '(curl exit 56, 0 bytes)' "$WORK/last.log" \
  && ok "warning carries the exit code and byte count" || bad "warning lacks the exit code / byte count"
# The observation point must be the ELIGIBLE result, not "keeping the 5 highest" -- the latter prints even when ELIGIBLE=0,
# and the previous version passed on exactly that (the stub asset was named a.apk).
grep -q '6 of them mirror versions' "$WORK/last.log" \
  && ok "list read and all 6 counted as cleanable" || bad "ELIGIBLE is not 6 (list unread or the filter is broken)"

echo "S2: all 3 attempts fail (dispatch, dry_run=false)"
echo 9 > "$WORK/failcount"
rm -f "$WORK/deletes.log"
run_mirror workflow_dispatch false; RC=$?
W=$(grep -c 'read failed on attempt' "$WORK/last.log" || true)
[ "$RC" -eq 1 ] && ok "exit 1" || bad "exit should be 1, got $RC"
[ "$W" -eq 3 ] && ok "3 retry warnings" || bad "retry warnings should be 3, got $W"
grep -q '::error::Gitee mirror failed' "$WORK/last.log" \
  && ok "::error:: emitted and the text points at cleanup not running" || bad "::error:: missing"
D=$(cat "$WORK/deletes.log" 2>/dev/null | wc -l)
[ "$D" -eq 0 ] && ok "no DELETE issued at all (no action without the list)" || bad "issued $D DELETE(s)"

echo "S3: all 3 attempts fail (automatic chain tag push)"
echo 9 > "$WORK/failcount"
run_mirror push false; RC=$?
[ "$RC" -eq 0 ] && ok "exit 0, the release chain is unaffected" || bad "exit should be 0, got $RC"
grep -q 'Gitee mirror aborted' "$WORK/last.log" && ok "mirror aborted reported" || bad "\"mirror aborted\" missing"

echo "S4: normal path"
rm -f "$WORK/failcount"
run_mirror workflow_dispatch true; RC=$?
W=$(grep -c 'read failed on attempt' "$WORK/last.log" || true)
[ "$RC" -eq 0 ] && ok "exit 0" || bad "exit should be 0, got $RC"
[ "$W" -eq 0 ] && ok "0 retry warnings (no noise)" || bad "the normal path emitted $W warning(s)"

echo "S6: delete section runs (keep=1, dry_run=false): 200 must be recognized as success"
# git.log is cleared too: otherwise a later case that triggers del_tag before S6 would make
# "git really received --delete V9.0.3" pass on that case's leftovers.
rm -f "$WORK/failcount" "$WORK/deletes.log" "$WORK/git.log"
run_mirror workflow_dispatch false 1; RC=$?
[ "$RC" -eq 0 ] && ok "exit 0" || bad "exit should be 0, got $RC"
grep -q 'deleted tag V9.0.3 (git push --delete)' "$WORK/last.log" \
  && ok "tag deleted" || bad "tag not deleted"
# The log alone is not enough: confirm git really received the --delete refs/tags/V9.0.3 action
grep -q -- '--delete refs/tags/V9.0.3' "$WORK/git.log" 2>/dev/null \
  && ok "git really received --delete refs/tags/V9.0.3" || bad "git received no tag delete"
grep -q 'deleted Release id=1 (HTTP 200)' "$WORK/last.log" \
  && ok "Release delete text correct (200 hit the case branch)" || bad "200 not recognized as success"
if grep -q 'returned HTTP 200 0.100' "$WORK/last.log"; then
  bad "false warning: -w did not follow real curl output"
else
  ok "no false warning"
fi
D=$(cat "$WORK/deletes.log" 2>/dev/null | wc -l)
[ "$D" -ge 1 ] && ok "a DELETE was really issued ($D)" || bad "no DELETE issued"

echo "S7: 404 branch -- tag deleted, Release carried away by the Gitee cascade"
rm -f "$WORK/failcount" "$WORK/deletes.log"; echo 404 > "$WORK/delcode"
run_mirror workflow_dispatch false 1; RC=$?
[ "$RC" -eq 0 ] && ok "exit 0" || bad "exit should be 0, got $RC"
grep -q 'no longer exists (deleted together with the tag), treated as success' "$WORK/last.log" \
  && ok "404 mapped to success" || bad "404 did not take the \"treated as success\" branch"
if grep -q '::warning::deleting Release' "$WORK/last.log"; then
  bad "404 was treated as a failure (a warning was emitted)"
else
  ok "404 not treated as a failure"
fi
rm -f "$WORK/delcode"

echo "S5: non-idempotent requests carry no --retry-all-errors"
grep -q 'GET_CURL=("${CURL\[@\]}" --retry-all-errors)' "$MIRROR" \
  && ok "GET_CURL exists" || bad "GET_CURL missing"
# The create-Release line must use CURL (without retry-all-errors), otherwise curl resends that POST:
# first create succeeds but the response is lost -> resend hits 400 already-exists -> no .id -> fail -> an empty Release is left.
# The upload line uses UP_CURL and is excluded by design.
POST_BAD=$(grep -- '-X POST' "$MIRROR" | grep -v 'UP_CURL' | grep -c 'GET_CURL' || true)
[ "$POST_BAD" -eq 0 ] && ok "no non-idempotent POST carries retry-all-errors" \
  || bad "$POST_BAD non-idempotent POST(s) carry retry-all-errors"
grep -q 'CREATE_CODE=$(tcurl 60 -sS "${CURL\[@\]}"' "$MIRROR" \
  && ok "create Release uses CURL explicitly" || bad "create Release does not use CURL explicitly"
grep -q 'LIST_CURL=("${CURL\[@\]}" --max-time 30' "$MIRROR" \
  && ok "list uses LIST_CURL (30s, not blocked by retry-max-time 90)" || bad "LIST_CURL missing"

echo "S8: the first metadata read flakes (000/empty) -> the size check retries instead of failing the mirror"
echo 2 > "$WORK/meta_fail_left"
run_mirror workflow_dispatch false; RC=$?
[ "$RC" -eq 0 ] && ok "exit 0" || bad "exit should be 0, got $RC"
grep -q 'Gitee mirror check passed: the Release metadata reports 1000 bytes' "$WORK/last.log" \
  && ok "the metadata size check is the passing gate" || bad "the metadata gate did not pass"
# Key: confirm first that a read really failed, otherwise this case just reruns the normal path.
grep -q 'asset size check 1/3: the metadata read did not answer (HTTP 000)' "$WORK/last.log" \
  && ok "the first read really failed and the retry ran" || bad "the first read did not fail; the retry is not covered"
grep -q 'Gitee mirror check failed' "$WORK/last.log" \
  && bad "a metadata flake was reported as a mirror failure" || ok "no false mirror failure"
rm -f "$WORK/meta_fail_left"

echo "S9: the download is still 302 after the upload -> the metadata gate passes, the spot check only notices"
rm -f "$WORK/failcount" "$WORK/deletes.log" "$WORK/dl_fail_left"
touch "$WORK/up_url_fail"
run_mirror workflow_dispatch false; RC=$?
[ "$RC" -eq 0 ] && ok "exit 0 (a CDN that has not caught up no longer reddens the mirror)" || bad "exit should be 0, got $RC"
grep -q 'Gitee mirror check passed: the Release metadata reports' "$WORK/last.log" \
  && ok "the pass line names the metadata, not the download" || bad "the metadata gate is not the pass line"
grep -q '::notice::download spot check did not pass yet' "$WORK/last.log" \
  && ok "the spot check noticed the failure as a ::notice::" || bad "the spot check did not report its observation"
# ::notice:: is not ::warning:: on purpose: release review treats warnings as "someone should look".
grep -q '::warning::download spot check' "$WORK/last.log" \
  && bad "the spot check used ::warning::" || ok "the spot check does not emit ::warning::"
grep -q '6 of them mirror versions' "$WORK/last.log" \
  && ok "the cleanup section ran normally (not blocked by a misjudgement)" || bad "the cleanup section did not run"
rm -f "$WORK/up_url_fail"

echo "S26: bounce -- the create times out, the lookup that follows finds the Release, no second POST"
rm -f "$WORK/failcount" "$WORK/deletes.log" "$WORK/uploaded"
echo 1 > "$WORK/create_fail_left"; echo 1 > "$WORK/rel_after"
run_mirror workflow_dispatch false; RC=$?
[ "$RC" -eq 0 ] && ok "exit 0 (the Release was reused, not re-created)" || bad "exit should be 0, got $RC"
grep -q '::warning::create attempt 1/2 failed: HTTP 000 (curl' "$WORK/last.log" \
  && ok "the failed create is reported with curl's exit reason, not an empty string" || bad "the create failure has no diagnostic"
grep -q 'the Release exists after all; reusing it (id=99001)' "$WORK/last.log" \
  && ok "the lookup found it and the run reused it" || bad "the lookup did not rescue the timed-out create"
[ "$(grep -c 'created Gitee Release' "$WORK/last.log")" -eq 0 ] \
  && ok "no second POST was sent (creating twice is what leaves an empty Release)" || bad "a second create was sent"
grep -q 'uploading ' "$WORK/last.log" && ok "the upload still ran" || bad "the run stopped before the upload"
rm -f "$WORK/create_fail_left" "$WORK/rel_after"

echo "S27: the create fails twice and the lookup finds nothing -> red, and the message says why"
rm -f "$WORK/failcount" "$WORK/deletes.log" "$WORK/uploaded"
echo 9 > "$WORK/create_fail_left"
run_mirror workflow_dispatch false; RC=$?
[ "$RC" -eq 1 ] && ok "exit 1 (the job goes red)" || bad "exit should be 1, got $RC"
[ "$(grep -c 'create attempt' "$WORK/last.log")" -eq 2 ] \
  && ok "exactly two create attempts (the cap the budget prices)" || bad "expected two create attempts, got $(grep -c 'create attempt' "$WORK/last.log")"
grep -q 'failed to create the Gitee Release after 2 attempts' "$WORK/last.log" \
  && ok "the failure names the two attempts" || bad "the failure text is missing"
grep -q "curl's own --max-time expired" "$WORK/last.log" \
  && ok "the diagnostic names the transport reason (the old message ended in an empty colon)" || bad "the diagnostic does not name the reason"
grep -q 'lookup after the first attempt found no Release either' "$WORK/last.log" \
  && ok "the second attempt only happens after a lookup" || bad "the second POST did not look first"
rm -f "$WORK/create_fail_left"

echo "S28: the metadata reports a size that does not match -> red, and cleanup is skipped"
rm -f "$WORK/failcount" "$WORK/deletes.log"
echo 999 > "$WORK/meta_size"
run_mirror workflow_dispatch false; RC=$?
[ "$RC" -eq 1 ] && ok "exit 1" || bad "exit should be 1, got $RC"
grep -q 'the Release metadata reports 999 bytes for KOiL-V9.0.9-vc100-release.apk, local 1000 bytes' "$WORK/last.log" \
  && ok "the mismatch names both numbers" || bad "the mismatch text is not usable"
D=$(cat "$WORK/deletes.log" 2>/dev/null | wc -l)
[ "$D" -eq 0 ] && ok "no cleanup after a failed check" || bad "$D DELETE(s) ran despite a failed check"
rm -f "$WORK/meta_size"

echo "S30: the metadata lists the asset without a size and the download matches -> green, judged by the download (V9.0.4 shape)"
rm -f "$WORK/failcount" "$WORK/deletes.log" "$WORK/up_url_fail" "$WORK/dl_fail_left"
touch "$WORK/meta_no_size"
run_mirror workflow_dispatch false; RC=$?
[ "$RC" -eq 0 ] && ok "exit 0 (a listed asset with no size field is no longer read as 'no asset')" || bad "exit should be 0, got $RC"
grep -q 'the Release metadata lists KOiL-V9.0.9-vc100-release.apk without a size, the download reported 1000 bytes' "$WORK/last.log" \
  && ok "the pass line says it judged by the download length" || bad "the pass line does not name the download"
grep -q 'no asset named' "$WORK/last.log" \
  && bad "the old 'no asset named' text is still produced" || ok "the misleading 'no asset named' text is gone"

echo "S31: the metadata lists the asset without a size and the download is short -> red (truncated), not a silent pass"
echo 999 > "$WORK/dl_size"
rm -f "$WORK/deletes.log"
run_mirror workflow_dispatch false; RC=$?
[ "$RC" -eq 1 ] && ok "exit 1" || bad "exit should be 1, got $RC"
grep -q 'lists KOiL-V9.0.9-vc100-release.apk without a size and the download reported 999 bytes, local 1000 bytes' "$WORK/last.log" \
  && ok "the mismatch names both numbers and says why it compared them" || bad "the mismatch text is not usable"
D=$(cat "$WORK/deletes.log" 2>/dev/null | wc -l)
[ "$D" -eq 0 ] && ok "no cleanup after a truncated download" || bad "$D DELETE(s) ran despite a failed check"
rm -f "$WORK/dl_size"

echo "S32: the metadata lists the asset without a size and the download never answers -> green with a notice, never a false red"
echo 40 > "$WORK/dl_fail_left"
run_mirror workflow_dispatch false; RC=$?
[ "$RC" -eq 0 ] && ok "exit 0 (a listed asset is not reddened because the CDN has not caught up)" || bad "exit should be 0, got $RC"
grep -q '::notice::the Release metadata lists KOiL-V9.0.9-vc100-release.apk without a size and the download could not be measured' "$WORK/last.log" \
  && ok "the notice says the length is unconfirmed" || bad "the notice is missing or the wrong shape"
grep -q 'length unconfirmed' "$WORK/last.log" \
  && ok "the pass line admits what it could not confirm" || bad "the pass line claims more than it measured"
rm -f "$WORK/dl_fail_left"

echo "S33: the metadata does not list the asset at all -> red, and the message says the read succeeded"
rm -f "$WORK/meta_no_size" "$WORK/failcount" "$WORK/deletes.log"
touch "$WORK/meta_missing"
run_mirror workflow_dispatch false; RC=$?
[ "$RC" -eq 1 ] && ok "exit 1" || bad "exit should be 1, got $RC"
grep -q 'is not in the Release metadata after 3 reads' "$WORK/last.log" \
  && ok "an absent asset is still a failure" || bad "an absent asset was not reported"
rm -f "$WORK/meta_missing"

echo "S10: the upload response is dropped once, inside the retry window -> one retry, then green"
rm -f "$WORK/failcount" "$WORK/deletes.log" "$WORK/up_url_fail" "$WORK/up_time"
echo 1 > "$WORK/upfail_left"
run_mirror workflow_dispatch false; RC=$?
[ "$RC" -eq 0 ] && ok "exit 0 after the retry" || bad "exit should be 0 after the retry, got $RC"
[ "$(grep -c 'uploading ' "$WORK/last.log")" -eq 2 ] \
  && ok "exactly two upload attempts" || bad "expected two upload attempts, got $(grep -c 'uploading ' "$WORK/last.log")"
grep -q 'retrying the upload' "$WORK/last.log" && ok "the retry was announced" || bad "the retry was not announced"
grep -q 'Gitee mirror check passed' "$WORK/last.log" && ok "final verdict is pass" || bad "the check did not pass"
# The dropped attempt must not report a throughput. The old line printed the package size divided by the duration, so a
# request that died before its first body byte read as a fast upload (V9.0.2: HTTP 000 after 10s logged 847.2 KB/s).
if grep -qE 'upload returned HTTP 000 in [0-9.]+s \(' "$WORK/last.log"; then
  bad "a dropped attempt still reports a throughput the transfer never reached"
else
  ok "a dropped attempt reports no throughput"
fi
grep -q 'no body bytes were sent' "$WORK/last.log" \
  && ok "a dropped attempt says it sent nothing" || bad "a dropped attempt is silent about sending nothing"
grep -qE 'upload returned HTTP 201 in [0-9.]+s \([0-9]+ of [0-9]+ bytes sent, [0-9.]+ KB/s\)' "$WORK/last.log" \
  && ok "the landed attempt reports the bytes it sent" || bad "the landed attempt does not report sent bytes"
# The static half: the number has to come from curl's own accounting. Without this a future edit could restore the
# "file size / duration" formula and every behavioural case above would still pass (the stub would feed it 201 only).
grep -q '%{size_upload}' "$MIRROR" && ok "the upload reports curl's size_upload" || bad "size_upload is not requested"
grep -q '%{speed_upload}' "$MIRROR" && ok "the upload reports curl's speed_upload" || bad "speed_upload is not requested"
! grep -q 'UP_KBPS=$(awk -v b="$APK_BYTES"' "$MIRROR" \
  && ok "the file-size-divided-by-duration formula is gone" || bad "the fabricated throughput formula is back"
rm -f "$WORK/upfail_left"

echo "S11: the first upload already used most of the budget -> no retry, fail with the re-dispatch hint"
rm -f "$WORK/upfail_left"
echo 1 > "$WORK/upfail_left"
echo 900 > "$WORK/up_time"
run_mirror workflow_dispatch false; RC=$?
[ "$RC" -ne 0 ] && ok "exit non-zero (the job goes red)" || bad "exit should be non-zero, got $RC"
[ "$(grep -c 'uploading ' "$WORK/last.log")" -eq 1 ] \
  && ok "exactly one upload attempt (no retry after a costly attempt)" || bad "expected one upload attempt, got $(grep -c 'uploading ' "$WORK/last.log")"
grep -q 're-dispatch the workflow instead of retrying inside the job' "$WORK/last.log" \
  && ok "the re-dispatch hint is printed" || bad "the re-dispatch hint is missing"
rm -f "$WORK/upfail_left" "$WORK/up_time"

echo "S12: HTTP 401 (dead token) inside the window -> no retry, fail with a configuration hint"
rm -f "$WORK/upfail_left" "$WORK/up_time" "$WORK/up_code"
echo 1 > "$WORK/upfail_left"
echo 401 > "$WORK/up_code"
run_mirror workflow_dispatch false; RC=$?
[ "$RC" -ne 0 ] && ok "exit non-zero" || bad "exit should be non-zero, got $RC"
[ "$(grep -c 'uploading ' "$WORK/last.log")" -eq 1 ] \
  && ok "exactly one attempt (a rejection is not retried)" || bad "expected one attempt, got $(grep -c 'uploading ' "$WORK/last.log")"
grep -q 'HTTP 401 is a rejection, not a flake' "$WORK/last.log" \
  && ok "the rejection is named with its code" || bad "the rejection hint is missing"
if grep -q 'retrying the upload' "$WORK/last.log"; then
  bad "a 401 was retried"
else
  ok "no retry on a 401"
fi
rm -f "$WORK/upfail_left" "$WORK/up_code"

echo "S13: HTTP 100 inside the retry window -> retried once, then green"
rm -f "$WORK/upfail_left" "$WORK/up_code" "$WORK/up_time"
echo 1 > "$WORK/upfail_left"
echo 100 > "$WORK/up_code"
# 450s of the 500s window: inside the window, and past budget/3 (400s), so a formula that fell back to a fraction of
# the budget both prints a different number here and refuses the retry.
echo 450 > "$WORK/up_time"
run_mirror workflow_dispatch false; RC=$?
[ "$RC" -eq 0 ] && ok "exit 0 after the retry" || bad "exit should be 0, got $RC"
[ "$(grep -c 'uploading ' "$WORK/last.log")" -eq 2 ] \
  && ok "exactly two upload attempts" || bad "expected two attempts, got $(grep -c 'uploading ' "$WORK/last.log")"
grep -q 'retrying the upload: the first attempt failed with HTTP 100 after 450s, inside the 500s retry window' "$WORK/last.log" \
  && ok "HTTP 100 classified as transient and retried inside the window" || bad "the retry did not name a 400s window (the window formula changed)"
grep -q 'Gitee mirror check passed' "$WORK/last.log" && ok "final verdict is pass" || bad "the check did not pass"
rm -f "$WORK/upfail_left" "$WORK/up_code" "$WORK/up_time"

echo "S15: an attempt past the retry window -> no retry, re-dispatch hint"
rm -f "$WORK/upfail_left" "$WORK/up_code" "$WORK/up_time"
echo 1 > "$WORK/upfail_left"
echo 100 > "$WORK/up_code"
# 501s: one second past the 500s window. A second full attempt would not fit the job's clock, so the honest answer is a re-dispatch.
echo 501 > "$WORK/up_time"
run_mirror workflow_dispatch false; RC=$?
[ "$RC" -ne 0 ] && ok "exit non-zero (the job goes red)" || bad "exit should be non-zero, got $RC"
[ "$(grep -c 'uploading ' "$WORK/last.log")" -eq 1 ] \
  && ok "exactly one attempt" || bad "expected one attempt, got $(grep -c 'uploading ' "$WORK/last.log")"
grep -q 'past the 500s retry window' "$WORK/last.log" \
  && ok "the refusal names the window" || bad "the refusal does not name the window"
grep -q 're-dispatch the workflow instead of retrying inside the job' "$WORK/last.log" \
  && ok "the re-dispatch hint is printed" || bad "the re-dispatch hint is missing"
rm -f "$WORK/upfail_left" "$WORK/up_code" "$WORK/up_time"

echo "S16: the release chain retries once inside its own job now that the mirror is a job of its own"
rm -f "$WORK/upfail_left" "$WORK/up_code" "$WORK/up_time"
echo 1 > "$WORK/upfail_left"
echo 100 > "$WORK/up_code"
# Inside the window on purpose (500s in this compressed clock): the point is that the push event no longer refuses the
# retry outright. It used to, because the mirror shared 60 minutes with a 12-minute build.
echo 300 > "$WORK/up_time"
run_mirror push false; RC=$?
[ "$RC" -eq 0 ] && ok "exit 0 (a broken mirror must not drag the release down)" || bad "exit should be 0, got $RC"
[ "$(grep -c 'uploading ' "$WORK/last.log")" -eq 2 ] \
  && ok "two attempts: the push caller retries like the dispatch caller" || bad "expected two attempts, got $(grep -c 'uploading ' "$WORK/last.log")"
grep -q 'retrying the upload' "$WORK/last.log" \
  && ok "the retry names the window it still fits in" || bad "the push caller still refuses the retry"
grep -q 'the automatic release flow does not retry inside its own job' "$MIRROR" \
  && bad "the old push-only refusal is back in the script" || ok "the push-only refusal is gone"
rm -f "$WORK/upfail_left" "$WORK/up_code" "$WORK/up_time"

echo "S14: a silent tail past the old 30s gate still comes back 201, with no retry"
rm -f "$WORK/upfail_left" "$WORK/up_code" "$WORK/up_time"
# The static assertion is what pins the gate itself: the fake curl parses only -o/-w/-X/-A/url, so a --speed-limit in
# UP_CURL would be invisible to any behavioural case here and S14 would stay green with the gate back in place.
# Measured: that is exactly what happened when the gate was reintroduced during review.
! grep -q 'UP_CURL=(.*--speed-limit' "$MIRROR" \
  && ok "the upload carries no --speed-limit" || bad "UP_CURL still carries --speed-limit"
! grep -q 'UP_CURL=(.*--speed-time' "$MIRROR" \
  && ok "the upload carries no --speed-time" || bad "UP_CURL still carries --speed-time"
grep -q 'UP_CURL=(--connect-timeout 10 --max-time "$UP_BUDGET")' "$MIRROR" \
  && ok "UP_CURL is connect-timeout plus the size budget only" || bad "UP_CURL is not the expected parameter set"
# The rehearsal injects KOIL_MIRROR_RETRY_SLEEP=0, so no behavioural case can see the production default any more.
# Assert the default itself: if someone turns 5 into 0 to shave the runner's time, production would retry immediately
# and every case here would still be green.
grep -q 'KOIL_MIRROR_RETRY_SLEEP:-5' "$MIRROR" \
  && ok "the retry pause still defaults to 5s in production" || bad "KOIL_MIRROR_RETRY_SLEEP no longer defaults to 5"

# 33 seconds, not "a bit over 30": it sits past the threshold the removed gate used, so a future gate at the same
# numbers would be caught by the behavioural case as well as by the static one above.
echo 33 > "$WORK/up_tail_sleep"
run_mirror workflow_dispatch false; RC=$?
rm -f "$WORK/up_tail_sleep"
[ "$RC" -eq 0 ] && ok "exit 0 with a silent tail" || bad "exit should be 0, got $RC (a silent tail aborted the upload again)"
[ "$(grep -c 'uploading ' "$WORK/last.log")" -eq 1 ] \
  && ok "one attempt, no retry needed" || bad "expected one attempt, got $(grep -c 'uploading ' "$WORK/last.log")"
grep -q 'upload returned HTTP 201' "$WORK/last.log" \
  && ok "the tail ended in 201" || bad "the upload did not reach 201"
grep -q 'Gitee mirror check passed' "$WORK/last.log" && ok "final verdict is pass" || bad "the check did not pass"
rm -f "$WORK/upfail_left" "$WORK/up_code" "$WORK/up_time"

echo "S17: an unlisted code (302 from a proxy) is transient by default -> retried once on the dispatch chain"
rm -f "$WORK/upfail_left" "$WORK/up_code" "$WORK/up_time"
echo 1 > "$WORK/upfail_left"
# 302, not 503: a 5xx sits in the old transient whitelist too, so it cannot tell "whitelist" from "rejection list".
echo 302 > "$WORK/up_code"
run_mirror workflow_dispatch false; RC=$?
[ "$RC" -eq 0 ] && ok "exit 0 after the retry" || bad "exit should be 0, got $RC"
[ "$(grep -c 'uploading ' "$WORK/last.log")" -eq 2 ] \
  && ok "exactly two upload attempts" || bad "expected two attempts, got $(grep -c 'uploading ' "$WORK/last.log")"
grep -q 'retrying the upload' "$WORK/last.log" && ok "302 retried" || bad "302 was not retried (the transient whitelist came back)"
if grep -q 'is a rejection, not a flake' "$WORK/last.log"; then
  bad "302 was reported as a rejection (the classification went back to a whitelist)"
else
  ok "302 is not reported as a rejection"
fi
rm -f "$WORK/upfail_left" "$WORK/up_code" "$WORK/up_time"

echo "S18: HTTP 403 (no write permission / per-hour quota) -> no retry, named as a rejection"
rm -f "$WORK/upfail_left" "$WORK/up_code" "$WORK/up_time"
echo 1 > "$WORK/upfail_left"
echo 403 > "$WORK/up_code"
run_mirror workflow_dispatch false; RC=$?
[ "$RC" -ne 0 ] && ok "exit non-zero" || bad "exit should be non-zero, got $RC"
[ "$(grep -c 'uploading ' "$WORK/last.log")" -eq 1 ] \
  && ok "exactly one attempt (a 403 is answered by configuration, not by waiting)" || bad "expected one attempt, got $(grep -c 'uploading ' "$WORK/last.log")"
grep -q 'HTTP 403 is a rejection, not a flake' "$WORK/last.log" \
  && ok "the 403 is named with its code" || bad "the 403 rejection hint is missing"
rm -f "$WORK/upfail_left" "$WORK/up_code" "$WORK/up_time"

echo "S19: a failure reports mirror_failed=1 through the step output (both callers)"
# The release caller cannot retry inside its own job, so the only recovery is a dispatch: without this output
# the run stays green with no APK on Gitee, which is the state this script refuses to accept.
echo 1 > "$WORK/upfail_left"
echo 100 > "$WORK/up_code"
echo 900 > "$WORK/up_time"
run_mirror push false; RC=$?
[ "$RC" -eq 0 ] && ok "the release chain itself stays green" || bad "exit should be 0 on the release chain, got $RC"
grep -qx 'mirror_failed=1' "$WORK/gh_output.txt" \
  && ok "mirror_failed=1 written to GITHUB_OUTPUT" || bad "the step output does not carry mirror_failed=1"
rm -f "$WORK/upfail_left" "$WORK/up_code" "$WORK/up_time"

echo "S20: the release workflow actually re-dispatches on that output"
# Static on purpose: the rehearsal cannot run GitHub Actions, and what broke twice is "the step exists but nothing
# consumes the flag" -- a behavioural test of the shell script alone can never see that.
RELEASE="${SCRIPT_DIR}/../workflows/android-release.yml"
grep -q '^        id: mirror' "$RELEASE" && ok "the mirror step carries id: mirror" || bad "the mirror step has no id: mirror"
grep -q "if: steps.mirror.outputs.mirror_failed == '1'" "$RELEASE" \
  && ok "a step is gated on the failure output" || bad "no step consumes mirror_failed"
grep -q 'gh workflow run gitee-mirror.yml' "$RELEASE" \
  && ok "the gated step dispatches gitee-mirror.yml" || bad "the gated step does not dispatch the mirror workflow"
grep -q '  actions: write' "$RELEASE" \
  && ok "the workflow requests actions: write (gh workflow run needs it)" || bad "actions: write is missing; gh workflow run would 403"
# The dispatch must name the tag, or the re-run mirrors whatever GITHUB_REF_NAME happens to be at dispatch time.
grep -q 'gh workflow run gitee-mirror.yml -f tag="${GITHUB_REF_NAME}" -f dry_run=false' "$RELEASE" \
  && ok "the dispatch passes the tag and dry_run=false" || bad "the dispatch does not pass the tag / dry_run"
# The mirror must be its own job with an envelope sized from the package: sharing the build's 60 minutes is what clamped
# the upload to 1325s and left a 120s window.
grep -q '^  gitee-mirror:' "$RELEASE" && ok "the mirror is its own job" || bad "the mirror is still a step of the build job"
grep -q 'needs: release-apk' "$RELEASE" && ok "the mirror job waits for the build" || bad "the mirror job does not depend on the build"
grep -q 'timeout-minutes: \${{ fromJSON(needs.release-apk.outputs.mirror_minutes) }}' "$RELEASE" \
  && ok "the mirror job's timeout comes from the plan, not a constant" || bad "the mirror job timeout is still hard-coded"
grep -q 'KOIL_MIRROR_JOB_BUDGET: \${{ needs.release-apk.outputs.mirror_budget }}' "$RELEASE" \
  && ok "the envelope handed to the script comes from the plan" || bad "the script is still told a constant budget"
grep -q '^      mirror_minutes: \${{ steps.mirror_plan.outputs.minutes }}' "$RELEASE" \
  && ok "the build job publishes the plan as job outputs" || bad "the plan is not exported from the build job"
MIRRORW="${SCRIPT_DIR}/../workflows/gitee-mirror.yml"
grep -q '^  plan:' "$MIRRORW" && ok "the manual re-upload plans its envelope first" || bad "the manual re-upload has no plan job"
grep -q 'timeout-minutes: \${{ fromJSON(needs.plan.outputs.minutes) }}' "$MIRRORW" \
  && ok "the manual re-upload timeout comes from the plan" || bad "the manual re-upload timeout is hard-coded"
grep -q 'KOIL_MIRROR_JOB_BUDGET: \${{ needs.plan.outputs.budget }}' "$MIRRORW" \
  && ok "the manual re-upload passes the planned envelope" || bad "the manual re-upload passes a constant"

echo "S21: the budget arithmetic is closed by real bounds, not by a guessed overhead"
# A past review measured JOB_OVERHEAD=900 against five --max-time 600 probes (~3095s per URL) and found the job could be
# cancelled inside the verification phase. The fix is that every non-upload phase has its own enforced bound:
# the overhead is the sum of them, each probe gets only what its URL has left, and the small metadata calls are at 60s.
grep -qF 'JOB_OVERHEAD="${KOIL_MIRROR_JOB_OVERHEAD:-$(( META_BUDGET' "$MIRROR" \
  && ok "overhead is the sum of the phase bounds" || bad "overhead went back to a guessed constant"
grep -q 'CURL=(--connect-timeout 10 --max-time 60' "$MIRROR" \
  && ok "metadata calls are bounded at 60s each" || bad "metadata calls are not bounded at 60s (META_BUDGET no longer holds)"
if grep -q 'CHECK_CURL=(.*--max-time 600' "$MIRROR"; then
  bad "verification still carries its own 600s per probe, so 5 probes cannot fit the job"
else
  ok "verification has no independent 600s per probe"
fi
# Verification is now one bounded spot probe, priced by a constant of its own: there is no retry loop left to bound.
grep -q 'CHECK_URL_BUDGET' "$MIRROR" \
  && bad "the five-attempt URL loop is back (CHECK_URL_BUDGET still exists)" || ok "the five-attempt URL loop is gone"
grep -q 'SPOT_CHECK_BUDGET="\${KOIL_MIRROR_SPOT_CHECK_BUDGET:-' "$MIRROR" \
  && ok "the spot probe is bounded by its own constant" || bad "the spot probe has no bound of its own"
grep -q 'VERIFY_BUDGET=$(( 3 \* 60 + SPOT_CHECK_BUDGET ))' "$MIRROR" \
  && ok "the verification phase is priced as metadata retries plus one spot probe" || bad "VERIFY_BUDGET does not match the verification code"
grep -q 'timeout 30 git' "$MIRROR" \
  && ok "the tag delete (the only unbounded call) is at 30s, matching the cleanup bound" || bad "the tag delete bound does not match the cleanup arithmetic"
# Anchored on the JOB_OVERHEAD line: the same expression also appears in the log-formatting echo below,
# so a file-wide grep would stay green after the term was dropped from the sum itself.
grep -F 'JOB_OVERHEAD="${KOIL_MIRROR_JOB_OVERHEAD:-$(( META_BUDGET' "$MIRROR" > "$WORK/overhead.line"
grep -qF 'ORPHAN_CANDIDATES * ORPHAN_CANDIDATE_BUDGET' "$WORK/overhead.line" \
  && ok "orphan deletes are priced in the overhead" || bad "orphan deletes are not in the overhead sum"
# Nine calls at 60s: two lookups (before and after each failed create), one default_branch read, two creates, the final
# lookup, and the asset list. 8*60 + 30 = 510.
grep -q '^META_BUDGET=510' "$MIRROR" \
  && ok "metadata is priced for nine calls (two creates plus the lookups around them)" \
  || bad "metadata is not priced for the create/lookup sequence (expected 510)"
grep -q 'tcurl() { local bound="$1"; shift; timeout "$bound" curl "$@"; }' "$MIRROR" \
  && ok "a timeout wrapper gives every retried call a hard bound" || bad "no timeout wrapper: curl's own retry can outlive --max-time"
# Only the upload may skip the wrapper: it has no --retry and its --max-time is the size budget itself.
# The verification probe is unwrapped too but carries no --retry, and its --max-time is SPOT_CHECK_BUDGET.
NO_WRAP=$(grep -n 'curl -sS' "$MIRROR" | grep -v tcurl | grep -vc 'curl -sSL' || true)
[ "$NO_WRAP" -eq 1 ] && ok "exactly one unwrapped retried curl (the upload)" || bad "$NO_WRAP unwrapped curl calls: their retry budget escapes the phase bound"
grep -q 'the package needs' "$MIRROR" && grep -q 'clamping this attempt to the cap' "$MIRROR" \
  && ok "a clamped attempt names both numbers instead of failing silently" || bad "the clamp is silent"
grep -qF 'if [ "$UP_BUDGET_CAP" -lt "$UP_BUDGET_MIN" ]' "$MIRROR" \
  && ok "a job too small for the floor fails before any request" || bad "no explicit failure when the cap cannot hold the floor"

echo "S22: one round deletes at most DELETE_CANDIDATES Releases, the number the budget prices in"
# keep=0 on the six fixtures wants six deletions; at 60s each that is 360s against the 180s JOB_OVERHEAD prices in,
# so the run would end as "cancelled" inside cleanup. The round is capped and the rest is deferred (cleanup is idempotent).
rm -f "$WORK/failcount" "$WORK/deletes.log" "$WORK/git.log"
run_mirror workflow_dispatch false 0; RC=$?
[ "$RC" -eq 0 ] && ok "exit 0" || bad "exit should be 0, got $RC"
D=$(cat "$WORK/deletes.log" 2>/dev/null | wc -l)
[ "$D" -eq 3 ] && ok "exactly 3 DELETEs (the cap)" || bad "expected 3 DELETEs, got $D"
grep -q 'deferring 3 to the next one' "$WORK/last.log" \
  && ok "the deferred deletions are named" || bad "the deferral is not reported"
grep -q 'really deleting 3 Gitee Release(s)' "$WORK/last.log" \
  && ok "the real-delete confirmation counts the capped number" || bad "the confirmation count is wrong"
grep -q 'DELETE_CANDIDATES' "$MIRROR" && grep -q 'head -n "$DELETE_CANDIDATES"' "$MIRROR" \
  && ok "the truncation is in the code, not only in the message" || bad "no truncation on the delete list"
rm -f "$WORK/deletes.log" "$WORK/git.log"

echo "S23: at most DELETE_CANDIDATES orphan tags are deleted per run, the rest is deferred with a warning"
# Orphan deletes cost up to 30s each and stack with the Release deletions, both priced separately in JOB_OVERHEAD.
rm -f "$WORK/failcount" "$WORK/deletes.log" "$WORK/git.log"
run_mirror workflow_dispatch false 5 "V9.9.6,V9.9.7,V9.9.8,V9.9.9"; RC=$?
[ "$RC" -eq 0 ] && ok "exit 0" || bad "exit should be 0, got $RC"
O=$(grep -c -- '--delete refs/tags/V9.9' "$WORK/git.log" 2>/dev/null || true)
[ "$O" -eq 3 ] && ok "exactly 3 orphan tag deletes (the cap)" || bad "expected 3 orphan deletes, got $O"
grep -q 'orphan deletes are capped at 3 per run' "$WORK/last.log" \
  && ok "the cap is announced, naming what is left for the next run" || bad "the cap warning is missing"
grep -q -- '--delete refs/tags/V9.0' "$WORK/git.log" 2>/dev/null \
  && ok "the Release cleanup still ran in the same run" || bad "the Release cleanup was skipped"
rm -f "$WORK/deletes.log" "$WORK/git.log"

echo "S24: a second dispatch finishes the deferred orphan (the sweep is idempotent)"
rm -f "$WORK/failcount" "$WORK/deletes.log" "$WORK/git.log"
run_mirror workflow_dispatch false 5 "V9.9.9"; RC=$?
[ "$RC" -eq 0 ] && ok "exit 0" || bad "exit should be 0, got $RC"
grep -q -- '--delete refs/tags/V9.9.9' "$WORK/git.log" 2>/dev/null \
  && ok "the remaining orphan is deleted on the next run" || bad "the deferred orphan was not finished"
grep -q 'orphan deletes are capped' "$WORK/last.log" && bad "a single orphan hit the cap warning" || ok "no cap warning for a single orphan"
rm -f "$WORK/deletes.log" "$WORK/git.log"

echo "S25: the envelope is derived from the package size, and nothing hard-codes it any more"
# The constants the derivation is built on are read back from the script, then the expected numbers are computed here --
# a constant that drifts is exactly the defect this case exists to stop (1325s was such a drift).
M_rate=$(grep -oE '^UP_RATE_BYTES=[0-9]+' "$MIRROR" | cut -d= -f2)
M_reserve=$(grep -oE '^MIRROR_RETRY_RESERVE=[0-9]+' "$MIRROR" | cut -d= -f2)
M_meta=$(grep -oE '^META_BUDGET=[0-9]+' "$MIRROR" | cut -d= -f2)
M_spot=$(grep -oE 'KOIL_MIRROR_SPOT_CHECK_BUDGET:-[0-9]+' "$MIRROR" | grep -oE '[0-9]+$')
M_list=$(grep -oE '^LIST_CLEAN_BUDGET=[0-9]+' "$MIRROR" | cut -d= -f2)
M_deln=$(grep -oE '^DELETE_CANDIDATES=[0-9]+' "$MIRROR" | cut -d= -f2)
M_delb=$(grep -oE '^DELETE_CANDIDATE_BUDGET=[0-9]+' "$MIRROR" | cut -d= -f2)
M_orn=$(grep -oE '^ORPHAN_CANDIDATES=[0-9]+' "$MIRROR" | cut -d= -f2)
M_orb=$(grep -oE '^ORPHAN_CANDIDATE_BUDGET=[0-9]+' "$MIRROR" | cut -d= -f2)
OVER=$(( M_meta + (3 * 60 + M_spot) + M_list + M_deln * M_delb + M_orn * M_orb ))

BYTES=8591785
NEED=$(awk -v b="$BYTES" -v r="$M_rate" 'BEGIN{ t=b/r*1.5; if (t<1200) t=1200; printf "%d", int(t) }')
PLAN=$(bash "$MIRROR" --plan "$BYTES")
P_MIN=$(printf '%s\n' "$PLAN" | sed -n 's/^minutes=//p')
P_BUDGET=$(printf '%s\n' "$PLAN" | sed -n 's/^budget=//p')
P_UPLOAD=$(printf '%s\n' "$PLAN" | sed -n 's/^upload=//p')
P_WINDOW=$(printf '%s\n' "$PLAN" | sed -n 's/^window=//p')
[ "$P_UPLOAD" = "$NEED" ] && ok "the plan sizes the upload from ${BYTES} bytes at the ${M_rate}B/s floor (${NEED}s)" \
  || bad "the planned upload is ${P_UPLOAD}s, expected ${NEED}s"
# The envelope must cover upload + phases + reserve exactly, rounded up to a whole minute (a job timeout is in minutes).
BASE=$(( NEED + OVER + M_reserve ))
[ "$P_BUDGET" -ge "$BASE" ] && [ $(( P_BUDGET - BASE )) -lt 60 ] \
  && ok "the envelope (${P_BUDGET}s) is upload+phases+reserve (${BASE}s) rounded up to a whole minute" \
  || bad "the envelope ${P_BUDGET}s does not match upload+overhead+reserve (${BASE}s)"
[ "$(( P_MIN * 60 - 60 ))" = "$P_BUDGET" ] && ok "the job timeout (${P_MIN} min) leaves exactly the planned budget" \
  || bad "the job timeout does not map back to the budget"
[ "$P_WINDOW" -ge "$M_reserve" ] && [ $(( P_WINDOW - M_reserve )) -lt 60 ] \
  && ok "the retry window (${P_WINDOW}s) is the reserve, plus at most the minute rounding" \
  || bad "the window is ${P_WINDOW}s, expected about the ${M_reserve}s reserve"
[ "$P_WINDOW" -ge 900 ] && ok "the window still covers the measured slow failures (541.5s, 603.7s)" \
  || bad "the window is too small to cover a 600s failure"

# A tiny package must hit the floor, not a negative envelope.
SMALL=$(bash "$MIRROR" --plan 1000)
[ "$(printf '%s\n' "$SMALL" | sed -n 's/^upload=//p')" = "1200" ] && ok "a small package floors the upload at 1200s" \
  || bad "the 1200s floor is gone"

# Past 350 minutes the plan must refuse instead of producing a job GitHub will kill.
bash "$MIRROR" --plan 2000000000 >/dev/null 2>&1; RC=$?
[ "$RC" -ne 0 ] && ok "an oversize package is refused before any request" || bad "an oversize package produced a plan anyway"

# Nothing may hard-code the envelope: that is what clamped the upload to 1325s.
grep -qE 'KOIL_MIRROR_JOB_BUDGET: "[0-9]+"' "$RELEASE" "$MIRRORW" \
  && bad "a workflow still hard-codes KOIL_MIRROR_JOB_BUDGET" || ok "no workflow hard-codes the envelope"
grep -q 'KOIL_MIRROR_JOB_BUDGET:-3600' "$MIRROR" \
  && bad "the script still defaults to a fixed 3600s envelope" || ok "the script sizes itself when no envelope is given"

# The script's own example must match the derivation, or the comment drifts from the code.
grep -q '8.59MB -> upload 2517s' "$MIRROR" \
  && ok "the script's worked example uses the derived numbers" || bad "the script's example drifted from the derivation"

echo "S29: with no envelope given, the script sizes itself instead of assuming an hour"
# Nothing in CI runs this way any more, but a local run (or a caller that forgets the variable) must not silently get the
# old 3600 default -- that default is what made the clamp look normal.
rm -f "$WORK/failcount" "$WORK/deletes.log"
basename "$WORK/KOiL-V9.0.9-vc100-release.apk" > "$WORK/apk_name"
rm -f "$WORK/uploaded"
PATH="$WORK/bin:$PATH" \
STUB_WORK="$WORK" \
GITEE_OWNER=ZSPOP GITEE_REPO=KOiL GITEE_TOKEN=FAKE \
GITHUB_EVENT_NAME=workflow_dispatch \
GITHUB_OUTPUT="$WORK/gh_output2.txt" \
KOIL_MIRROR_JOB_OVERHEAD=300 \
GITEE_MIRROR_KEEP=5 GITEE_MIRROR_DRY_RUN=true \
bash -c 'rm -f "$GITHUB_OUTPUT"; bash "$0" "$1" V9.0.9' "$MIRROR" "$WORK/KOiL-V9.0.9-vc100-release.apk" > "$WORK/last2.log" 2>&1
RC=$?
[ "$RC" -eq 0 ] && ok "exit 0" || bad "exit should be 0, got $RC"
grep -q 'no KOIL_MIRROR_JOB_BUDGET given, sizing the envelope from the package: 2400s' "$WORK/last2.log" \
  && ok "the envelope is derived from the package (1200 upload + 300 phases + 900 reserve)" \
  || bad "the envelope was not derived from the package"
grep -q 'retry window 900s' "$WORK/last2.log" \
  && ok "the derived envelope leaves the 900s reserve as the window" || bad "the derived window is not the reserve"
grep -q 'job 3600s' "$WORK/last2.log" \
  && bad "the script still fell back to a fixed 3600s envelope" || ok "no fixed 3600s fallback"

echo
if [ "$FAILED" -eq 0 ]; then echo "all passed"; else echo "some cases failed"; fi
exit "$FAILED"

