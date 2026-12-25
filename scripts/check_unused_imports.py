#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Unused import check for KOiL's app/src/**/*.kt.

Why it is needed:
    The Kotlin compiler does **not** report unused imports (measured: :app:compileDebugKotlin stays silent about an
    `import kotlin.math.abs` inserted out of nowhere), and the IDE's grey hint exists only on a developer machine.
    So a dead import can only be removed by hand while editing code, and easily settles back into the repository -- it does not
    break the build, has no compiler backstop, and is the same kind of "silent degradation" as a missing locale key.

What it checks (one thing): whether the imported symbol is really referenced in the code **after comments are stripped**.
    - String literals and templates are **kept as-is**: `"¥${NumberFormat.measure(it)}"` is a real use.
      (The first version stripped strings too, which produced 718 false positives repo-wide, so that approach was dropped.)
    - Comments and KDoc take no part in the decision: naming something in a comment is not a compile dependency. A KDoc
      `[Name]` link to a removed import goes stale, which is an editing concern and not this gate's job.

What it does not do (to avoid false positives):
    - wildcard imports (`import a.b.*`) are skipped -- they cannot be decided statically.
    - operators and delegates are "imported but never named", so they are decided by semantics, not by name:
        * `getValue`: the file must contain a `val|var ... by` delegate;
        * `setValue`: the file must contain a `var ... by` delegate;
        * other operator names (`plus` / `get` / `contains` / `component1` ...): always let through.
      These are invoked through the operator convention and their names never appear in the source, so a name scan always false-positives.

Usage:
    python3 scripts/check_unused_imports.py             # check; exit code 1 when a dead import exists
    python3 scripts/check_unused_imports.py --fix       # delete in place
    python3 scripts/check_unused_imports.py --self-test # rehearse "does it fail when broken"
"""

from __future__ import annotations

import argparse
import re
import sys
import tempfile
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
SRC_ROOT = REPO_ROOT / "app" / "src"

IMPORT_PREFIX = "import "

# The name never appears but is invoked through the operator convention, so the import is required.
DELEGATE_OPERATORS = ("getValue", "setValue")
OPAQUE_OPERATORS = frozenset(
    {
        "provideDelegate",
        "plus",
        "minus",
        "times",
        "div",
        "rem",
        "plusAssign",
        "minusAssign",
        "timesAssign",
        "divAssign",
        "remAssign",
        "get",
        "set",
        "contains",
        "invoke",
        "rangeTo",
        "rangeUntil",
        "compareTo",
        "iterator",
        "next",
        "hasNext",
        "component1",
        "component2",
        "component3",
        "component4",
        "component5",
        "unaryPlus",
        "unaryMinus",
        "not",
        "inc",
        "dec",
    }
)

DELEGATE_ANY_RE = re.compile(r"\b(?:val|var)\s+\w+\s*(?::\s*\S+\s*)?by\s")
DELEGATE_VAR_RE = re.compile(r"\bvar\s+\w+\s*(?::\s*\S+\s*)?by\s")

# A named argument is `name = value` sitting inside an argument list, so it always follows `(` or `,`.
# A type annotation sits after `:`, which is why `val x: Type = y` survives this substitution and keeps its
# `Type` import alive. This matters because the name scan below cannot tell `Modifier.alpha(0.5f)` (a real use
# of an imported extension) from `color.copy(alpha = 0.5f)` (a parameter that merely shares the name) -- the
# latter kept `androidx.compose.ui.draw.alpha` and `kotlinx.coroutines.delay` alive in files that never used them.
NAMED_ARG_RE = re.compile(r"([(,])(\s*)[A-Za-z_]\w*(\s*)=(?![=>])")


def strip_comments(src: str) -> str:
    """Strip // and /* */ (KDoc included), keeping strings, character literals and string templates.

    A single regex will not do: the `//` inside `"https://…"` would be taken as the start of a comment, and from there
    the rest of the line (or the rest of the file) is swallowed, turning a live import into a dead one.
    """
    out: list[str] = []
    i, n, state = 0, len(src), "code"
    while i < n:
        ch = src[i]
        if state == "code":
            if src.startswith('"""', i):
                state = "triple"
                out.append('"""')
                i += 3
                continue
            if src.startswith('//', i):
                state = "line_comment"
                i += 2
                continue
            if src.startswith('/*', i):
                state = "block_comment"
                i += 2
                continue
            out.append(ch)
            i += 1
        elif state == "triple":
            if src.startswith('"""', i):
                state = "code"
                out.append('"""')
                i += 3
                continue
            out.append(ch)
            i += 1
        elif state == "line_comment":
            if ch == "\n":
                state = "code"
                out.append(ch)
            i += 1
        elif state == "block_comment":
            if src.startswith("*/", i):
                state = "code"
                i += 2
                continue
            i += 1
        else:  # string / char
            if ch == "\\":
                out.append(src[i : i + 2])
                i += 2
                continue
            if ch == state:
                state = "code"
            out.append(ch)
            i += 1
            continue
        if state == "code" and ch == '"':
            state = "string"
        elif state == "code" and ch == "'":
            state = "char"
    return "".join(out)


def imported_name(spec: str) -> str | None:
    """`a.b.Foo as Bar` -> Bar; `a.b.Foo` -> Foo; `a.b.*` -> None."""
    if spec.endswith("*"):
        return None
    match = re.match(r"([^\s]+)(?:\s+as\s+(\w+))?", spec)
    if not match:
        return None
    alias = match.group(2)
    return alias or match.group(1).split(".")[-1]


def find_unused(src: str) -> list[tuple[int, str, str]]:
    """Return [(line number, full import spec, simple name)], with line numbers starting at 1."""
    lines = src.split("\n")
    imports = [(idx + 1, line) for idx, line in enumerate(lines) if line.startswith(IMPORT_PREFIX)]
    if not imports:
        return []
    code = strip_comments("\n".join(line for line in lines if not line.startswith(IMPORT_PREFIX)))
    code = NAMED_ARG_RE.sub(r"\1\2", code)

    has_delegate = DELEGATE_ANY_RE.search(code) is not None
    has_var_delegate = DELEGATE_VAR_RE.search(code) is not None

    unused: list[tuple[int, str, str]] = []
    for lineno, line in imports:
        spec = line[len(IMPORT_PREFIX) :].strip()
        name = imported_name(spec)
        if name is None:
            continue
        if name == "getValue":
            if not has_delegate:
                unused.append((lineno, spec, name))
            continue
        if name == "setValue":
            if not has_var_delegate:
                unused.append((lineno, spec, name))
            continue
        if name in OPAQUE_OPERATORS:
            continue
        if not re.search(r"(?<![\w])" + re.escape(name) + r"\b", code):
            unused.append((lineno, spec, name))
    return unused


def iter_sources(root: Path):
    return sorted(root.rglob("*.kt"))


def scan(root: Path) -> list[tuple[Path, int, str, str]]:
    found: list[tuple[Path, int, str, str]] = []
    for path in iter_sources(root):
        for lineno, spec, name in find_unused(path.read_text(encoding="utf-8")):
            found.append((path, lineno, spec, name))
    return found


def apply_fix(root: Path) -> int:
    removed = 0
    for path in iter_sources(root):
        original = path.read_text(encoding="utf-8")
        lines = original.split("\n")
        dead_lines = {lineno for lineno, _, _ in find_unused(original)}
        if not dead_lines:
            continue
        kept = [line for idx, line in enumerate(lines, 1) if idx not in dead_lines]
        path.write_text("\n".join(kept), encoding="utf-8")
        removed += len(dead_lines)
    return removed


SELF_TEST_CASES = {
    "unused.kt": (
        """import androidx.compose.ui.unit.dp
import kotlin.math.abs
val x = 1
""",
        ["androidx.compose.ui.unit.dp", "kotlin.math.abs"],
    ),
    "used.kt": (
        """import androidx.compose.ui.unit.dp
import kotlin.math.abs
val x = 4.dp
val y = abs(1)
""",
        [],
    ),
    "template.kt": (
        """import com.llpop.koil.domain.logic.NumberFormat
val price = "¥${NumberFormat.measure(8.04)}/L"
""",
        [],
    ),
    "kdock_only.kt": (
        """import com.llpop.koil.ui.theme.KOiLType
/** Line height, see KOiLType.Metrics. */
val x = 1
""",
        ["com.llpop.koil.ui.theme.KOiLType"],
    ),
    "delegate_val.kt": (
        """import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
val a by remember { mutableStateOf(0) }
""",
        ["androidx.compose.runtime.setValue"],
    ),
    "delegate_var.kt": (
        """import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
var a by mutableStateOf(0)
""",
        [],
    ),
    "alias_unused.kt": (
        """import com.llpop.koil.ui.theme.KOiLType as Type
val x = 1
""",
        ["com.llpop.koil.ui.theme.KOiLType as Type"],
    ),
    "alias_used.kt": (
        """import com.llpop.koil.ui.theme.KOiLType as Type
val x = Type.Metrics
""",
        [],
    ),
    "wildcard.kt": (
        """import kotlin.math.*
val x = 1
""",
        [],
    ),
    "url_string.kt": (
        """import kotlin.math.abs
val url = "https://example.com/a"
val y = abs(1)
""",
        [],
    ),
    "prefix_name.kt": (
        """import kotlin.math.abs
val absValue = 1
""",
        ["kotlin.math.abs"],
    ),
    "named_arg_only.kt": (
        """import androidx.compose.ui.draw.alpha
val c = Color.White.copy(alpha = 0.7f)
""",
        ["androidx.compose.ui.draw.alpha"],
    ),
    "operator.kt": (
        """import androidx.compose.runtime.getValue
val a by remember { mutableStateOf(0) }
""",
        [],
    ),
}


def self_test() -> int:
    failures = 0
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        for filename, (body, expected) in SELF_TEST_CASES.items():
            (root / filename).write_text(body, encoding="utf-8")
            got = [spec for path, _, spec, _ in scan(root) if path.name == filename]
            if got != expected:
                failures += 1
                print(f"  x {filename}: expected {expected}, got {got}")
            else:
                print(f"  ✓ {filename}")
            (root / filename).unlink()

        # --fix must delete only the dead lines and leave live lines untouched
        fix_path = root / "fix.kt"
        fix_path.write_text(
            """import kotlin.math.abs
import kotlin.math.roundToInt
val x = roundToInt(1.0)
""",
            encoding="utf-8",
        )
        removed = apply_fix(root)
        left = fix_path.read_text(encoding="utf-8")
        if removed != 1 or "kotlin.math.abs" in left or "roundToInt" not in left:
            failures += 1
            print(f"  x fix: removed={removed}, left={left!r}")
        else:
            print("  ✓ fix")

    if failures:
        print(f"self-test failed: {failures} case(s)")
        return 1
    print(f"self-test passed: {len(SELF_TEST_CASES) + 1} case(s)")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fix", action="store_true", help="delete dead imports in place")
    parser.add_argument("--self-test", action="store_true", help="rehearse whether the checker itself is reliable")
    parser.add_argument("--root", default=str(SRC_ROOT), help="scan root (defaults to app/src)")
    args = parser.parse_args()

    if args.self_test:
        return self_test()

    root = Path(args.root)
    if not root.is_absolute():
        root = REPO_ROOT / root
    if not root.exists():
        print(f"scan root does not exist: {root}")
        return 2

    if args.fix:
        removed = apply_fix(root)
        print(f"removed {removed} dead import(s)")
        return 0

    found = scan(root)
    if not found:
        print(f"unused imports: 0 (scanned {len(iter_sources(root))} .kt files)")
        return 0

    print(f"unused imports: {len(found)}")
    for path, lineno, spec, name in found:
        print(f"  {path.relative_to(REPO_ROOT)}:{lineno}  {name}  <- {spec}")
    print("Run --fix to delete in place, or fix by hand; the gate requires 0.")
    return 1


if __name__ == "__main__":
    sys.exit(main())
