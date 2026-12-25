#!/usr/bin/env python3
"""Fail the PR check when line coverage drops below the recorded baseline.

Scope is deliberately narrow: three packages whose behaviour is pure logic and can be tested on the JVM. The rest of
the app is UI, platform plumbing and generated code, where a percentage says nothing useful and a gate would only
invite tests written to satisfy a number.

The numbers below are a floor, not a target. They were measured from a real CI report (a recorded CI run) and set just
under it:

    domain/logic   measured 95.6%  -> floor 95.0
    data/sync      measured 19.7%  -> floor 19.0
    data/oil       measured 19.9%  -> floor 19.0

The point is to notice a decline, so raising one is a deliberate act after a PR that actually adds tests. Lowering one
belongs in the same PR that removes coverage, with the reason in the PR body.

Exits 0 on pass, 1 when a package is below its floor, 2 when the input cannot be judged at all (missing or unreadable
file, unparsable XML, a package that vanished, a counter that is not a number). Anything unexpected is a failure: a gate
that passes because it could not read the report is worse than no gate.
"""

from __future__ import annotations

import argparse
import sys
import xml.etree.ElementTree as ET

# Package path as it appears in the JaCoCo report, and the line-coverage floor in percent.
FLOORS = {
    "com/llpop/koil/domain/logic": 95.0,
    "com/llpop/koil/data/sync": 19.0,
    "com/llpop/koil/data/oil": 19.0,
}


def line_ratio(element: ET.Element) -> tuple[int, int] | None:
    for counter in element.findall("counter"):
        if counter.get("type") == "LINE":
            return int(counter.get("covered", "0")), int(counter.get("missed", "0"))
    return None


def main() -> int:
    parser = argparse.ArgumentParser(description="Check per-package line coverage floors")
    parser.add_argument("report", help="path to jacocoDebugUnitTestReport.xml")
    args = parser.parse_args()

    try:
        root = ET.parse(args.report).getroot()
    except FileNotFoundError:
        print(f"ERROR: no coverage report at {args.report}", file=sys.stderr)
        return 2
    except OSError as exc:
        # A directory where the file should be, an unreadable mount, a permission problem: the report exists but cannot
        # be read. Same verdict as a missing one -- the gate cannot answer the question, and this is emphatically not
        # "coverage dropped" -- so it must not surface as an uncaught traceback with exit status 1.
        print(f"ERROR: cannot read {args.report}: {exc}", file=sys.stderr)
        return 2
    except ET.ParseError as exc:
        print(f"ERROR: cannot parse {args.report}: {exc}", file=sys.stderr)
        return 2

    packages = {pkg.get("name"): pkg for pkg in root.findall("package")}
    # Two kinds of bad news, and they get different exit codes: "below the floor" (1) is a real coverage regression,
    # "the report cannot answer the question" (2) is a broken gate. Collapsing them would let a renamed package or a
    # dropped counter look like an ordinary regression, and the fix for the two is not the same.
    unusable: list[str] = []
    failed: list[str] = []
    print(f"{'package':32} {'covered':>8} {'missed':>7} {'pct':>7} {'floor':>6}")
    for name, floor in FLOORS.items():
        package = packages.get(name)
        if package is None:
            print(f"{name:32} {'--':>8} {'--':>7} {'--':>7} {floor:>6.1f}  MISSING FROM REPORT")
            unusable.append(f"{name}: absent from the report (renamed, moved, or excluded?)")
            continue
        try:
            ratio = line_ratio(package)
        except (TypeError, ValueError) as exc:
            # A counter whose attributes are not integers is a malformed report, not a coverage figure. Judge it the
            # same way as a missing counter: the gate cannot answer the question.
            unusable.append(f"{name}: LINE counter is not numeric ({exc})")
            print(f"{name:32} {'--':>8} {'--':>7} {'--':>7} {floor:>6.1f}  BAD COUNTER")
            continue
        if ratio is None:
            unusable.append(f"{name}: no LINE counter in the report")
            print(f"{name:32} {'--':>8} {'--':>7} {'--':>7} {floor:>6.1f}  NO LINE DATA")
            continue
        covered, missed = ratio
        total = covered + missed
        if total == 0:
            unusable.append(f"{name}: report holds no lines for this package")
            print(f"{name:32} {covered:>8} {missed:>7} {'--':>7} {floor:>6.1f}  NO LINES")
            continue
        percentage = 100.0 * covered / total
        verdict = "ok" if percentage >= floor else "BELOW"
        print(f"{name:32} {covered:>8} {missed:>7} {percentage:>6.1f}% {floor:>6.1f}  {verdict}")
        if percentage < floor:
            failed.append(f"{name}: {percentage:.1f}% is below the {floor:.1f}% floor")

    if unusable or failed:
        if failed:
            print("\nCoverage gate failed:", file=sys.stderr)
            for failure in failed:
                print(f"  - {failure}", file=sys.stderr)
            print(
                "\nIf coverage genuinely dropped, add the tests or lower the floor in scripts/check_coverage.py"
                " in the same PR, and say why in the PR body.",
                file=sys.stderr,
            )
        if unusable:
            print("\nCoverage gate could not judge the report:", file=sys.stderr)
            for problem in unusable:
                print(f"  - {problem}", file=sys.stderr)
            print(
                "\nNothing here is a coverage number: the report is missing evidence. Check that the task ran and"
                " that the package or its LINE counter still exists.",
                file=sys.stderr,
            )
        return 2 if unusable else 1
    print("\nAll covered packages are at or above their floors.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
