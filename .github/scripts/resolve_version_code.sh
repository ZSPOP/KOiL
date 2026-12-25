#!/usr/bin/env bash
# Derive the versionCode, in one copy for both workflows that need it.
#
# Usage: resolve_version_code.sh build|release
#
#   build    RAW = github.run_number + released count          (android-build.yml; a Build's number IS run_number + N)
#   release  RAW = largest Build run_number + released count + 1 (android-release.yml fallback path; see the long note
#            in android-release.yml for why the release line interleaves with the Build line instead of using a watermark)
#
# Both modes share everything else, and that shared part is the reason this file exists: the Release list has to be read
# with three separate guards, and a copy that drifts is a silently disabled gate, not a build failure.
#
# Writes three snapshots to $GITHUB_ENV (and prints a one-line summary):
#   KOIL_CI_VERSION_CODE        the number to build with (already raised if the range collapsed)
#   KOIL_CI_VERSION_CODE_RAW    the number before any raise -- Verify compares this one, so an anomaly cannot self-heal
#   KOIL_CI_MAX_PUBLISHED       largest published number at this moment; Verify compares against this fixed snapshot
#
# Exits 1 on any read/parse failure. "Unreadable means 0" is never acceptable here: 0 disables the monotonicity gate.
set -uo pipefail

MODE="${1:-}"
if [ "$MODE" != "build" ] && [ "$MODE" != "release" ]; then
  echo "resolve_version_code: expected 'build' or 'release', got '${MODE:-<empty>}'" >&2
  exit 2
fi

ERR=$(mktemp)
trap 'rm -f "$ERR"' EXIT

# Fetch the Release list once and parse locally. Merge the paginated pages with jq -s 'add': the shape of gh's multi-page
# output on array endpoints varies by version (2.86 merges pages into one array; with --jq it prints one array per page,
# concatenated), and slurp + add holds for both shapes without depending on gh internals.
# stderr is captured separately: on failure the real gh reason (403 / 502 / network) must be printed too, because
# "read failed" alone does not tell whether to retry or fix permissions.
if ! RELEASE_PAGES=$(gh api "repos/$GITHUB_REPOSITORY/releases?per_page=100" --paginate 2>"$ERR"); then
  echo "::error::failed to read the Release list (gh api exited non-zero): $(tr '\n' ' ' < "$ERR" | head -c 500)"
  exit 1
fi

# An empty body is also "unreadable": when gh exits 0 with an empty body (proxy returning empty / truncated connection),
# jq -s gets empty input, add yields null, REL_COUNT and MAX both degrade to 0, and the later "RAW > snapshot MAX" holds
# forever. This is the second leak path next to "non-zero exit".
if [ -z "$(printf '%s' "$RELEASE_PAGES" | tr -d '[:space:]')" ]; then
  echo "::error::the Release list came back empty (gh api exited 0 without a body); cannot derive versionCode"
  exit 1
fi

# Do not write `add // []`: it would also coerce a literal null into an empty array (gh exits 0 while a proxy returns
# null), the same consequence as an empty body. Here the add result must be an array; null / object / string all fail.
if ! RELEASES=$(printf '%s' "$RELEASE_PAGES" \
     | jq -s -e 'add | if type == "array" then . else error("not an array") end | map(select(.draft == false and .prerelease == false))'); then
  echo "::error::failed to parse the Release list (the body is not a JSON array, or is null); cannot derive versionCode"
  exit 1
fi
REL_COUNT=$(printf '%s' "$RELEASES" | jq 'length')

# Take the asset name rather than the whole asset object: browser_download_url inside it also contains -vcN, so after an
# asset rename the two would yield different numbers and sort | tail would pick an arbitrary one.
# A parse failure must not be silent -- reading it as 0 disables the gate; only "no asset carrying -vcN" should be 0.
# Note: an asset that exists but lacks name also lands on 0 without an error (jq prints the literal "null", which has no
# -vcN). A GitHub asset always has a name; a missing name can only come from a trimmed synthetic response, so it is
# treated as "no parsable number" -- deliberately different from "parse failure" above, so a structural anomaly and
# "no assets" stay distinct.
if ! ASSET_NAMES=$(printf '%s' "$RELEASES" | jq -r '.[] | (.assets // [])[].name'); then
  echo "::error::failed to parse the Release asset names (malformed assets field); cannot derive the largest published versionCode"
  exit 1
fi
MAX_PUBLISHED=$(printf '%s\n' "$ASSET_NAMES" | grep -oE -- '-vc[0-9]+' | sed 's/-vc//' | sort -n | tail -1 || true)
# 0 only when the list is readable and holds no released version; unreadable cases already failed above.
MAX_PUBLISHED=${MAX_PUBLISHED:-0}

if [ "$MODE" = "build" ]; then
  RAW=$(( ${GITHUB_RUN_NUMBER:-0} + REL_COUNT ))
  BASIS="run_number ${GITHUB_RUN_NUMBER:-0} + $REL_COUNT released version(s)"
else
  if ! RUN_NUMBERS=$(gh api "repos/$GITHUB_REPOSITORY/actions/runs?per_page=100" --paginate \
       --jq '.workflow_runs[] | select(.name == "Build") | .run_number' 2>"$ERR"); then
    echo "::error::failed to read the Build run list (gh api exited non-zero): $(tr '\n' ' ' < "$ERR" | head -c 500)"
    exit 1
  fi
  BUILD_MAX=$(printf '%s\n' "$RUN_NUMBERS" | grep -E '^[0-9]+$' | sort -n | tail -1 || true)
  if [ -z "$BUILD_MAX" ]; then
    # Both causes must be printed: the debugging directions differ completely, and only saying "workflow name changed"
    # sends people to rename it.
    echo "::error::no run_number in the Build run list. Common causes: (1) this repository never ran the Build workflow (main only ever got docs commits skipped by paths-ignore); (2) the Build workflow was renamed, so name == \"Build\" matches nothing."
    exit 1
  fi
  RAW=$(( BUILD_MAX + REL_COUNT + 1 ))
  BASIS="largest Build $BUILD_MAX + $REL_COUNT released version(s) + 1"
fi

NEXT=$RAW
if [ "$NEXT" -le "$MAX_PUBLISHED" ]; then
  echo "::warning::derived number $NEXT does not exceed the largest published $MAX_PUBLISHED (the records disagree); falling back to $MAX_PUBLISHED+1"
  NEXT=$(( MAX_PUBLISHED + 1 ))
fi
# The fallback only raises the injected number, not RAW: the Verify "RAW > snapshot MAX" assertion still fails, so a
# genuinely inconsistent range turns the run red instead of publishing a possibly colliding number.
# Hand both baseline snapshots to Verify: Verify does not re-query on the spot -- when a release runs concurrently with
# a build (push main and push V tag on the same commit), the production package publishes first with a number one
# higher, and a fresh query would misjudge a normal build as a versionCode rollback.
{
  echo "KOIL_CI_VERSION_CODE=$NEXT"
  echo "KOIL_CI_VERSION_CODE_RAW=$RAW"
  echo "KOIL_CI_MAX_PUBLISHED=$MAX_PUBLISHED"
} >> "${GITHUB_ENV:-/dev/null}"
echo "versionCode = $BASIS = $NEXT (raw planned $RAW, largest published at build start $MAX_PUBLISHED)"
