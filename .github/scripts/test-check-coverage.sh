#!/usr/bin/env bash
# Rehearsal for scripts/check_coverage.py -- offline, seconds, no Gradle, no network.
#
# What it protects: the coverage gate is the only thing standing between "coverage quietly fell" and "nobody noticed", and
# its failure modes are all silent. A gate that passes because the report was missing, because a package got renamed, or
# because it read the wrong counter number is worse than no gate at all -- it reports green. So every case below is about
# the direction of the verdict: below the floor must fail, absent input must fail, and only real data at or above the
# floor may pass.
#
# The fixture numbers are pinned to the floors in scripts/check_coverage.py: S3 passes exactly at 95/100 for the 95.0
# floor, and S2 asserts the "19.0% floor" wording. Raising a floor therefore means updating these fixtures in the same
# PR. That coupling is deliberate -- the rehearsal must not keep passing against floors that no longer exist.
set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CHECK="$SCRIPT_DIR/../../scripts/check_coverage.py"
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT

PASSED=0
FAILED=0
ok() { echo "  ✅ $1"; PASSED=$((PASSED + 1)); }
bad() { echo "  ❌ $1"; FAILED=$((FAILED + 1)); }

# Writes a report with one <package> per argument: name:covered:missed
write_report() {
  local out="$1"; shift
  {
    echo '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
    echo '<report name="fixture">'
    for spec in "$@"; do
      IFS=: read -r name covered missed <<< "$spec"
      echo "  <package name=\"$name\">"
      echo "    <counter type=\"LINE\" missed=\"$missed\" covered=\"$covered\"/>"
      echo "  </package>"
    done
    echo '</report>'
  } > "$out"
}

# Runs the gate, captures stdout+stderr and the exit code into RC/OUT.
run_gate() {
  OUT=$(python3 "$CHECK" "$1" 2>&1)
  RC=$?
}

echo "S1: every package above its floor -> pass"
write_report "$WORK/pass.xml" \
  "com/llpop/koil/domain/logic:196:8" \
  "com/llpop/koil/data/sync:250:750" \
  "com/llpop/koil/data/oil:250:750"
run_gate "$WORK/pass.xml"
[ "$RC" = 0 ] && ok "exit 0" || bad "expected exit 0, got $RC"
grep -q "at or above their floors" <<< "$OUT" && ok "says the gate passed" || bad "missing pass summary"

echo "S2: a package below its floor -> fail, and name it"
write_report "$WORK/low.xml" \
  "com/llpop/koil/domain/logic:196:8" \
  "com/llpop/koil/data/sync:150:850" \
  "com/llpop/koil/data/oil:250:750"
run_gate "$WORK/low.xml"
[ "$RC" = 1 ] && ok "exit 1" || bad "expected exit 1, got $RC"
grep -q "data/sync: 15.0% is below the 19.0% floor" <<< "$OUT" && ok "names the package and both numbers" \
  || bad "verdict text does not name the package and the numbers"

echo "S3: exact floor is a pass, not a failure"
# 95 covered of 100 lines is exactly the domain/logic floor
write_report "$WORK/edge.xml" \
  "com/llpop/koil/domain/logic:95:5" \
  "com/llpop/koil/data/sync:190:810" \
  "com/llpop/koil/data/oil:190:810"
run_gate "$WORK/edge.xml"
[ "$RC" = 0 ] && ok "exit 0 at the exact floor" || bad "expected exit 0 at the exact floor, got $RC"

echo "S4: a package missing from the report -> fail closed, not 'not measured'"
write_report "$WORK/missing-pkg.xml" \
  "com/llpop/koil/domain/logic:196:8" \
  "com/llpop/koil/data/sync:250:750"
run_gate "$WORK/missing-pkg.xml"
[ "$RC" = 2 ] && ok "exit 2" || bad "expected exit 2, got $RC"
grep -q "com/llpop/koil/data/oil: absent from the report" <<< "$OUT" && ok "names the absent package" \
  || bad "absent package not named"

echo "S5: a report path that does not exist -> fail closed"
run_gate "$WORK/does-not-exist.xml"
[ "$RC" = 2 ] && ok "exit 2" || bad "expected exit 2, got $RC"
grep -q "no coverage report at" <<< "$OUT" && ok "says the report is missing" || bad "missing-file message absent"

echo "S6: unparsable XML -> fail closed"
printf '<report><package name="com/llpop/koil/domain/logic">\n' > "$WORK/broken.xml"
run_gate "$WORK/broken.xml"
[ "$RC" = 2 ] && ok "exit 2" || bad "expected exit 2, got $RC"

echo "S7: a package with no LINE counter -> fail closed"
cat > "$WORK/no-line.xml" << 'EOF'
<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<report name="fixture">
  <package name="com/llpop/koil/domain/logic"><counter type="INSTRUCTION" missed="5" covered="95"/></package>
  <package name="com/llpop/koil/data/sync"><counter type="LINE" missed="750" covered="250"/></package>
  <package name="com/llpop/koil/data/oil"><counter type="LINE" missed="750" covered="250"/></package>
</report>
EOF
run_gate "$WORK/no-line.xml"
[ "$RC" = 2 ] && ok "exit 2" || bad "expected exit 2, got $RC"
grep -q "no LINE counter" <<< "$OUT" && ok "explains the missing counter" || bad "missing-counter message absent"

echo "S8: a package with zero countable lines -> fail closed, not 100%"
write_report "$WORK/zero.xml" \
  "com/llpop/koil/domain/logic:0:0" \
  "com/llpop/koil/data/sync:250:750" \
  "com/llpop/koil/data/oil:250:750"
run_gate "$WORK/zero.xml"
[ "$RC" = 2 ] && ok "exit 2" || bad "expected exit 2, got $RC"

echo "S9: a report path that is a directory -> fail closed, not exit 1"
mkdir -p "$WORK/a-directory.xml"
run_gate "$WORK/a-directory.xml"
[ "$RC" = 2 ] && ok "exit 2" || bad "expected exit 2, got $RC"
grep -q "cannot read" <<< "$OUT" && ok "says the report cannot be read" || bad "unreadable-report message absent"

echo "S10: a LINE counter that is not numeric -> fail closed, not exit 1"
cat > "$WORK/bad-counter.xml" << 'EOF'
<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<report name="fixture">
  <package name="com/llpop/koil/domain/logic"><counter type="LINE" missed="5" covered="lots"/></package>
  <package name="com/llpop/koil/data/sync"><counter type="LINE" missed="750" covered="250"/></package>
  <package name="com/llpop/koil/data/oil"><counter type="LINE" missed="750" covered="250"/></package>
</report>
EOF
run_gate "$WORK/bad-counter.xml"
[ "$RC" = 2 ] && ok "exit 2" || bad "expected exit 2, got $RC"
grep -q "not numeric" <<< "$OUT" && ok "explains the bad counter" || bad "bad-counter message absent"

echo
if [ "$FAILED" = 0 ]; then
  echo "all passed ($PASSED checks)"
  exit 0
fi
echo "$FAILED of $((PASSED + FAILED)) checks failed"
exit 1
