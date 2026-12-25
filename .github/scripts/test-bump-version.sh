#!/usr/bin/env bash
# Rehearsal for scripts/bump_version.py -- offline, seconds, no network.
#
# What it protects: --apply rewrites the version and the CHANGELOG in one go, and every mistake here ships. A released
# version whose notes say "Unreleased", two staging sections with only one renamed, notes attributed to a version that
# was already out: none of those break a build, and a human only notices after the Release is published. The four
# CHANGELOG paths are cheap to pin down, so they are pinned here instead of in a habit.
set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REAL_ROOT="$SCRIPT_DIR/../.."
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT

PASSED=0
FAILED=0
ok() { echo "  ✅ $1"; PASSED=$((PASSED + 1)); }
bad() { echo "  ❌ $1"; FAILED=$((FAILED + 1)); }

# A throwaway copy of the three files the script touches, so --apply never runs against the real tree.
setup() {
  rm -rf "$WORK/repo"
  mkdir -p "$WORK/repo/scripts" "$WORK/repo/app"
  cp "$REAL_ROOT/scripts/bump_version.py" "$WORK/repo/scripts/"
  cat > "$WORK/repo/app/build.gradle.kts" <<'GRADLE'
android {
    defaultConfig {
        versionName = "9.0.6"
        buildConfigField("String", "KOIL_RELEASE_DATE", "\"1998-12-21\"")
    }
}
GRADLE
  cat > "$WORK/repo/CHANGELOG.md" <<'LOG'
# KOiL CHANGELOG

## 9.0.6

Previous release.

## 9.0.5

Older release.
LOG
}
run_apply() { ( cd "$WORK/repo" && python3 scripts/bump_version.py --apply --date 1998-12-21 "$@" ); }
run_preview() { ( cd "$WORK/repo" && python3 scripts/bump_version.py --date 1998-12-21 ); }

echo "S1: '## Unreleased' is renamed and keeps its entries"
setup
python3 - "$WORK/repo/CHANGELOG.md" <<'PY'
import sys
p = sys.argv[1]
s = open(p).read().replace("## 9.0.6\n", "## Unreleased\n\n- first note\n- second note\n\n## 9.0.6\n", 1)
open(p, "w").write(s)
PY
run_apply > "$WORK/o1.txt" 2>&1
grep -q '^## 9.0.7$' "$WORK/repo/CHANGELOG.md" && ok "heading renamed to 9.0.7" || bad "heading is not ## 9.0.7"
grep -q -- '- second note' "$WORK/repo/CHANGELOG.md" && ok "entries kept" || bad "entries were lost"
grep -q 'Unreleased' "$WORK/repo/CHANGELOG.md" && bad "an Unreleased heading survived" || ok "no Unreleased left"
grep -q 'renamed the Unreleased heading' "$WORK/o1.txt" && ok "summary says renamed" || bad "summary does not say renamed"
python3 - "$WORK/repo/app/build.gradle.kts" <<'PY' && ok "versionName advanced" || bad "versionName did not advance"
import sys
sys.exit(0 if 'versionName = "9.0.7"' in open(sys.argv[1]).read() else 1)
PY

echo "S2: no staging section keeps the old behaviour (insert an empty heading)"
setup
run_apply > "$WORK/o2.txt" 2>&1
python3 - "$WORK/repo/CHANGELOG.md" <<'PY' && ok "empty ## 9.0.7 inserted above ## 9.0.6" || bad "insert path is wrong"
import sys
s = open(sys.argv[1]).read()
i = s.index("## 9.0.7")
sys.exit(0 if "## 9.0.6" in s[i:] and s[i:].strip().splitlines()[0] == "## 9.0.7" else 1)
PY
grep -q 'inserted an empty heading' "$WORK/o2.txt" && ok "summary says inserted" || bad "summary does not say inserted"

echo "S3: an existing version heading is left alone, no duplicate"
setup
python3 - "$WORK/repo/CHANGELOG.md" <<'PY'
import sys
p = sys.argv[1]
s = open(p).read().replace("## 9.0.6\n", "## 9.0.7\n\n- already written\n\n## 9.0.6\n", 1)
open(p, "w").write(s)
PY
run_apply > "$WORK/o3.txt" 2>&1
[ "$(grep -c '^## 9.0.7$' "$WORK/repo/CHANGELOG.md")" -eq 1 ] && ok "one 9.0.7 heading only" || bad "duplicate 9.0.7 heading"
grep -q -- '- already written' "$WORK/repo/CHANGELOG.md" && ok "existing entries untouched" || bad "existing entries changed"
grep -q 'left the existing heading alone' "$WORK/o3.txt" && ok "summary says left alone" || bad "summary does not say left alone"

echo "S4: '## Unreleased notes' is prose, not a staging section"
setup
python3 - "$WORK/repo/CHANGELOG.md" <<'PY'
import sys
p = sys.argv[1]
s = open(p).read().replace("## 9.0.6\n", "## Unreleased notes\n\n- prose\n\n## 9.0.6\n", 1)
open(p, "w").write(s)
PY
run_apply > "$WORK/o4.txt" 2>&1
grep -q '^## Unreleased notes$' "$WORK/repo/CHANGELOG.md" && ok "prose heading untouched" || bad "prose heading was rewritten"
grep -q '^## 9.0.7$' "$WORK/repo/CHANGELOG.md" && ok "a new heading was inserted instead" || bad "no new heading"

echo "S5: two staging sections are refused, and nothing is written"
setup
python3 - "$WORK/repo/CHANGELOG.md" <<'PY'
import sys
p = sys.argv[1]
s = open(p).read().replace("## 9.0.6\n", "## Unreleased\n\n- a\n\n## Unreleased\n\n- b\n\n## 9.0.6\n", 1)
open(p, "w").write(s)
PY
cp "$WORK/repo/CHANGELOG.md" "$WORK/before.md"
cp "$WORK/repo/app/build.gradle.kts" "$WORK/before.gradle"
run_apply > "$WORK/o5.txt" 2>&1; RC=$?
[ "$RC" -ne 0 ] && ok "exits non-zero" || bad "accepted two staging sections"
grep -q 'more than one' "$WORK/o5.txt" && ok "says why" || bad "error message does not explain"
cmp -s "$WORK/repo/CHANGELOG.md" "$WORK/before.md" && ok "CHANGELOG untouched" || bad "CHANGELOG was modified"
cmp -s "$WORK/repo/app/build.gradle.kts" "$WORK/before.gradle" && ok "build.gradle untouched" || bad "build.gradle was modified"

echo "S6: --no-changelog leaves CHANGELOG alone"
setup
python3 - "$WORK/repo/CHANGELOG.md" <<'PY'
import sys
p = sys.argv[1]
s = open(p).read().replace("## 9.0.6\n", "## Unreleased\n\n- kept for later\n\n## 9.0.6\n", 1)
open(p, "w").write(s)
PY
# A truncated fixture would make the two cmp checks below pass against two empty files.
grep -q '^## Unreleased$' "$WORK/repo/CHANGELOG.md" && ok "fixture really has the staging section" || bad "fixture is missing the staging section"
cp "$WORK/repo/CHANGELOG.md" "$WORK/before6.md"
run_apply --no-changelog > "$WORK/o6.txt" 2>&1
cmp -s "$WORK/repo/CHANGELOG.md" "$WORK/before6.md" && ok "CHANGELOG untouched" || bad "CHANGELOG was modified"
grep -q 'versionName = "9.0.7"' "$WORK/repo/app/build.gradle.kts" && ok "versionName still advanced" || bad "versionName did not advance"

echo "S7: the preview names the path --apply would take"
setup
run_preview > "$WORK/o7.txt" 2>&1
grep -q "no '## Unreleased'" "$WORK/o7.txt" && ok "preview reports the insert path" || bad "preview is silent about the path"
python3 - "$WORK/repo/CHANGELOG.md" <<'PY'
import sys
p = sys.argv[1]
s = open(p).read().replace("## 9.0.6\n", "## Unreleased\n\n- x\n\n## 9.0.6\n", 1)
open(p, "w").write(s)
PY
run_preview > "$WORK/o8.txt" 2>&1
grep -q "will be renamed" "$WORK/o8.txt" && ok "preview reports the rename path" || bad "preview does not report the rename"
python3 - "$WORK/repo/CHANGELOG.md" <<'PY'
import sys
p = sys.argv[1]
s = open(p).read().replace("## Unreleased\n", "## 9.0.7\n", 1)
open(p, "w").write(s)
PY
run_preview > "$WORK/o9.txt" 2>&1
grep -q "already exists, it will be left alone" "$WORK/o9.txt" && ok "preview reports the already-exists path" || bad "preview does not report the already-exists path"

echo
if [ "$FAILED" -gt 0 ]; then
  echo "FAILED: $FAILED of $((PASSED + FAILED))"
  exit 1
fi
echo "all passed"
