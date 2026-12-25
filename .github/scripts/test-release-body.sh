#!/usr/bin/env bash
# Rehearsal for release_body.sh -- offline, seconds, no network.
#
# What it protects: the release body is taken from CHANGELOG.md, and a wrong match is silent. "## 9.0.3" matching
# "## 9.0.30", a section boundary missed so two releases merge, or the heading leaking into the body would all publish a
# plausible-looking body that is simply wrong. The real CHANGELOG.md is exercised too, against its own top section.
set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BODY="$SCRIPT_DIR/release_body.sh"
REAL="$SCRIPT_DIR/../../CHANGELOG.md"
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT

PASSED=0
FAILED=0
ok() { echo "  ✅ $1"; PASSED=$((PASSED + 1)); }
bad() { echo "  ❌ $1"; FAILED=$((FAILED + 1)); }

FIX="$WORK/CHANGELOG.md"
cat > "$FIX" <<'EOF'
# KOiL CHANGELOG

Intro line that belongs to no release.

## 9.0.30

Wrong-release section that must never be picked for 9.0.3.

## 9.0.3

Internal naming cleanup; no feature changes.

- Applied to one switch.
- A backup made before this version no longer carries it.

## 9.0.2

Bug fix only.

## 9.0.3.1

Hotfix section, also not 9.0.3.
EOF

echo "S1: the section for 9.0.3 is exactly that section"
OUT=$(bash "$BODY" V9.0.3 "$FIX"); RC=$?
[ "$RC" -eq 0 ] && ok "exit 0" || bad "exit should be 0, got $RC"
grep -q 'Internal naming cleanup' <<< "$OUT" && ok "the right section was taken" || bad "wrong section"
grep -q 'A backup made before this version' <<< "$OUT" && ok "the whole section is there" || bad "the section was truncated"
# The heading must not leak: GitHub prints the tag as the title, and a body starting with "## 9.0.3" duplicates it.
grep -q '^## ' <<< "$(head -1 <<< "$OUT")" && bad "the heading leaked into the body" || ok "the heading is not part of the body"
# Exact match only: 9.0.30 and 9.0.3.1 are different releases.
grep -q 'Wrong-release section' <<< "$OUT" && bad "9.0.3 matched the 9.0.30 section" || ok "9.0.30 did not match"
grep -q 'Hotfix section' <<< "$OUT" && bad "9.0.3 matched the 9.0.3.1 section" || ok "9.0.3.1 did not match"
grep -q 'Bug fix only' <<< "$OUT" && bad "the section ran past its own boundary" || ok "the section stopped at the next heading"

echo "S2: the version may come with or without the V prefix"
A=$(bash "$BODY" V9.0.3 "$FIX"); B=$(bash "$BODY" 9.0.3 "$FIX")
[ "$A" = "$B" ] && ok "V9.0.3 and 9.0.3 give the same body" || bad "the V prefix changed the result"

echo "S3: a section at end of file, with no trailing newline, is still read"
printf '## 2.0.0\nLast release, no newline at EOF' > "$WORK/tail.md"
OUT=$(bash "$BODY" V2.0.0 "$WORK/tail.md"); RC=$?
[ "$RC" -eq 0 ] && ok "exit 0" || bad "exit should be 0, got $RC"
[ "$OUT" = "Last release, no newline at EOF" ] && ok "the last line survived" || bad "the last line was lost: '$OUT'"

echo "S4: the heading may carry brackets or a date"
printf '## [3.1.0] - 1998-12-21\n\nWith a date.\n' > "$WORK/dated.md"
OUT=$(bash "$BODY" V3.1.0 "$WORK/dated.md"); RC=$?
[ "$RC" -eq 0 ] && ok "exit 0" || bad "exit should be 0, got $RC"
grep -q 'With a date' <<< "$OUT" && ok "the body was taken" || bad "the body was not taken"

echo "S5: an unknown version fails, so the caller can fall back to generated notes"
OUT=$(bash "$BODY" V9.9.9 "$FIX" 2>/dev/null); RC=$?
[ "$RC" -eq 1 ] && ok "exit 1" || bad "exit should be 1, got $RC"
[ -z "$OUT" ] && ok "nothing on stdout (an empty body would blank the Release)" || bad "stdout was not empty: '$OUT'"

echo "S6: an empty section is treated as missing, not published as a blank body"
printf '## 4.0.0\n\n## 3.9.9\n\nSomething.\n' > "$WORK/empty.md"
OUT=$(bash "$BODY" V4.0.0 "$WORK/empty.md" 2>/dev/null); RC=$?
[ "$RC" -eq 1 ] && ok "exit 1" || bad "exit should be 1, got $RC"
[ -z "$OUT" ] && ok "nothing on stdout" || bad "stdout was not empty"

echo "S7: bad usage is reported as such, not as a missing section"
bash "$BODY" main "$FIX" 2>/dev/null; [ "$?" -eq 2 ] && ok "a branch name is exit 2" || bad "a malformed version was not exit 2"
bash "$BODY" V9.0.3 "$WORK/nope.md" 2>/dev/null; [ "$?" -eq 2 ] && ok "a missing file is exit 2" || bad "a missing file was not exit 2"

echo "S8: the real CHANGELOG.md works in both seed and release states"
if grep -q '^## Unreleased$' "$REAL"; then
  ok "the seed file has an Unreleased section"
  RELEASE_FIX="$WORK/with-release.md"
  {
    printf '## 9.0.0\n\n- Seed release fixture.\n\n'
    cat "$REAL"
  } > "$RELEASE_FIX"
  OUT=$(bash "$BODY" V9.0.0 "$RELEASE_FIX"); RC=$?
  [ "$RC" -eq 0 ] && ok "a release heading above the seed file extracts (exit 0)" || bad "the release heading does not extract, exit $RC"
  [ -n "$OUT" ] && ok "the release body is non-empty ($(printf '%s' "$OUT" | wc -l) lines)" || bad "the release body is empty"
else
  TOP=$(grep -m1 -oE '^## [0-9]+\.[0-9]+\.[0-9]+' "$REAL" | awk '{print $2}')
  [ -n "$TOP" ] && ok "the release file has a version section (${TOP})" || bad "no version section found in the real CHANGELOG.md"
  OUT=$(bash "$BODY" "V${TOP}" "$REAL"); RC=$?
  [ "$RC" -eq 0 ] && ok "the top release section extracts (exit 0)" || bad "the top release section does not extract, exit $RC"
  [ -n "$OUT" ] && ok "the release body is non-empty ($(printf '%s' "$OUT" | wc -l) lines)" || bad "the release body is empty"
fi
# A version that does not exist must still fail against the real file.
bash "$BODY" V9.9.9 "$REAL" >/dev/null 2>&1; [ "$?" -eq 1 ] && ok "an absent version still fails on the real file" || bad "an absent version did not fail"

echo
if [ "$FAILED" -eq 0 ]; then echo "all passed"; else echo "some cases failed"; fi
exit "$FAILED"
