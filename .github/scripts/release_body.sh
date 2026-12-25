#!/usr/bin/env bash
# Print the CHANGELOG.md section for one release, so the GitHub Release body is the notes the repository already wrote
# instead of a list generated from commit titles (which are internal: "ci(...)", "refactor(naming)...").
#
# Usage: release_body.sh <tag-or-version> [changelog]   ->  section body on stdout
#   0  the section was found and is non-empty
#   1  no section for that version, or the section is empty  (the caller falls back to generated notes)
#   2  bad usage: malformed version or the changelog file does not exist
#
# The heading line itself is not printed: GitHub shows the tag as the title already, and every section starts with the
# same "## x.y.z" that would just repeat it.
set -uo pipefail

TAG="${1:-}"
CHANGELOG="${2:-CHANGELOG.md}"

if [[ ! "$TAG" =~ ^V?[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
  echo "release_body: expected a version like V1.2.3 or 1.2.3, got '${TAG:-<empty>}'" >&2
  exit 2
fi
VER="${TAG#V}"

if [ ! -f "$CHANGELOG" ]; then
  echo "release_body: ${CHANGELOG} not found" >&2
  exit 2
fi

# Matching is done on the version alone, and it is exact: "## 9.0.3" must not be satisfied by "## 9.0.30" or by a
# "## 9.0.3.1" hotfix section, because publishing the wrong notes is silent and only a human would notice.
# Accepted heading shapes (the one bump_version.py writes is the first):
#   ## 9.0.3            ## [9.0.3]            ## V9.0.3            ## 9.0.3 - 1998-12-21
awk -v want="$VER" '
  function is_heading(line) { return line ~ /^##[ \t]+/ }
  function bare(line,   h) {
    h = line
    sub(/^##[ \t]+/, "", h)
    # "9.0.3 - 1998-12-21" -> "9.0.3"
    sub(/[ \t]+-[ \t].*$/, "", h)
    # "[9.0.3]" -> "9.0.3"
    gsub(/[][]/, "", h)
    # "V9.0.3" -> "9.0.3"
    sub(/^[Vv]/, "", h)
    sub(/[ \t]+$/, "", h)
    return h
  }
  is_heading($0) {
    if (bare($0) == want) { inside = 1; next }
    # The section ends at the next heading of any level-2 entry, even an unrelated one.
    if (inside) exit
    next
  }
  inside { lines[n++] = $0 }
  END {
    if (!inside) exit 1
    start = 0
    while (start < n && lines[start] ~ /^[ \t]*$/) start++
    end = n
    while (end > start && lines[end - 1] ~ /^[ \t]*$/) end--
    if (start >= end) exit 1
    for (i = start; i < end; i++) print lines[i]
  }
' "$CHANGELOG"
