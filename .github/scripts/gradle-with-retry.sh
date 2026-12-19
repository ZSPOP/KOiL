#!/usr/bin/env bash
# Gradle build wrapper: retry once, and only when the failure belongs to the "dependency resolution / network flake" family.
#
# Background (Build #73): the runner occasionally sees connection flakes to Maven Central, and stable versions such as
# junit/robolectric also report "Could not find" -- the dependency declaration is fine and a rerun passes. The old behaviour was a red CI,
# a human noticing it, and a manual rerun; this script automates that step while holding two boundaries:
#   1. real failures of compile/test/lint are not retried -- the retry result is bound to be the same, burning about 3 minutes and diluting what red means;
#   2. retry exactly once -- two resolution failures in a row are not a flake, and a human must look.
#
# Detection signature (tightened after the PR #24 review):
#   - "Could not find" only counts in dependency-coordinate form (group:artifact:), no bare matching any more --
#     otherwise a genuine configuration-time error such as "Could not find method foo()" from a broken Gradle script would be retried too;
#   - plugin resolution failures count as resolution failures: they read "was not found in any of the following sources"
#     and name the artefact as "could not resolve plugin artifact" (note the lowercase c), neither of which the
#     dependency-coordinate patterns above match. A plugin marker is the same fetch as any other module, so a flake
#     there is a flake (observed on the dependency-upgrade PR: one run failed in 8s, the rerun passed);
#   - network signatures such as timeout/reset only count together with "Could not resolve / Could not GET" --
#     a failing unit-test stack trace naturally contains "Read timed out" (the fallback-chain timeout test), and bare matching misjudges it.
# Note: the recovery under a real flake can only be verified when CI actually hits one; a green run on this PR is not evidence.
set -uo pipefail

LOG=$(mktemp)
: > "$LOG"
attempt() {
  "$@" 2>&1 | tee -a "$LOG"
  return ${PIPESTATUS[0]}
}

if attempt "$@"; then
  exit 0
fi

# Primary feature: direct evidence of the dependency-resolution family
is_resolution_failure=0
if grep -qiE \
  'Could not resolve all (files|dependencies)|Could not (GET|HEAD|download)|Could not find [^[:space:]]+:[^[:space:]]+:|could not resolve plugin artifact|was not found in any of the following sources' \
  "$LOG"; then
  is_resolution_failure=1
fi
# Secondary feature: network-layer errors must co-occur with a resolution action; alone they do not count (they may come from a test assertion stack trace)
if [ "$is_resolution_failure" -eq 0 ] \
  && grep -qE 'Could not (resolve|GET)' "$LOG" \
  && grep -qE 'Read timed out|Connection reset|connection (timed out|was reset)|UnknownHost|Software caused connection abort|Premature EOF|response (429|5[0-9]{2})' \
     "$LOG"; then
  is_resolution_failure=1
fi

if [ "$is_resolution_failure" -eq 0 ]; then
  echo "::error::Gradle build failed (not a dependency/network error, not retrying)"
  exit 1
fi

echo "::warning::dependency-resolution/network failure detected (see the log above), retrying once..."
if attempt "$@"; then
  echo "::notice::retry passed, confirming a runner-side dependency-resolution flake"
  exit 0
fi
echo "::error::Gradle build still failed after one retry (both attempts were dependency/network errors, not a flake)"
exit 1
