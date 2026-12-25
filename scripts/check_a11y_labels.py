#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Accessibility label check: does every icon-only button say what it does?

Why it is needed:
    Audit item B4 listed 27 `contentDescription = null` sites and warned that an icon inside a button would leave
    TalkBack reading nothing but "button". Auditing those 27 by hand found the opposite: every one of them is a
    decorative glyph sitting next to a text label, which is exactly what `null` is for -- giving them descriptions would
    make TalkBack read the same thing twice. The real buttons all carry a label already.

    So the list was a false alarm, but the underlying risk is real and nothing stops the next one: a new icon-only
    button is trivially written, and neither the compiler nor `lintDebug` fails on it (Compose's lint rule for
    `contentDescription` only fires on `Icon` with an obviously missing one, not on a button whose touched-child text or
    description comes from elsewhere).

What it checks:
    For every `IconButton(` / `GlassIconButton(` / `KOiLGlassCapsule(` call in `app/src/main`, look inside its trailing
    lambda for anything a screen reader can read:
      1. a non-null `contentDescription = ...`, or
      2. a `Text(` / `text =` inside it (the button is labelled by its own text).
    A call with neither is reported. `contentDescription = null` does not count -- that is the decorative case, and a
    button may not be decorative.

Escape hatch:
    `// a11y-exempt: <reason>` anywhere in the block marks a deliberate exception (for example a button whose label is
    supplied by an enclosing `semantics { }` block). The reason is required by the convention, not enforced by the script.

What it deliberately does not do:
    - it does not judge `Icon(...)` outside a button: decorative icons are the normal case and must stay `null`;
    - it cannot see a label that a wrapper composable adds (`GlassSheet` renders its own IconButton with a label), which is
      why a definition site (`fun IconButton(`) is skipped rather than inspected;
    - it does not check ordering, focus, or touch-target size -- only "is there a label at all".

Usage:
    python3 scripts/check_a11y_labels.py              # check; exit code 1 when an unlabelled button exists
    python3 scripts/check_a11y_labels.py --self-test   # rehearse both directions on fixtures
    python3 scripts/check_a11y_labels.py --verbose     # also print what it inspected
"""

from __future__ import annotations

import argparse
import re
import sys
import tempfile
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
MAIN_ROOT = REPO_ROOT / "app" / "src" / "main" / "java"

BUTTON_CALLS = ("IconButton(", "GlassIconButton(", "KOiLGlassCapsule(")

# `contentDescription = null` (and `contentDescription = null,`) is the decorative case and must not count as a label.
NULL_DESCRIPTION_RE = re.compile(r"contentDescription\s*=\s*null\b")
LABEL_RE = re.compile(r"contentDescription\s*=\s*(?!null\b)\S")
TEXT_RE = re.compile(r"(?<![\w.])(?:Text|BasicText)\s*\(|\btext\s*=\s*(?!null\b)\S")
EXEMPT_RE = re.compile(r"a11y-exempt")

LINE_COMMENT_RE = re.compile(r"//[^\n]*")


def strip_line_comments(src: str) -> str:
    """Blanks out `//` comments so a commented-out label or a doc mention is not read as code."""
    return LINE_COMMENT_RE.sub(lambda m: " " * len(m.group(0)), src)


def block_span(src: str, open_paren_index: int) -> tuple[int, int]:
    """Span of the trailing lambda of a call, by brace counting; falls back to the next 600 chars when there is none."""
    depth = 0
    i = open_paren_index
    while i < len(src):
        ch = src[i]
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                break
        i += 1
    # Skip to the first `{` after the argument list closes; anything else means no trailing lambda.
    j = i + 1
    while j < len(src) and src[j] in " \t\r\n.":
        j += 1
    if j >= len(src) or src[j] != "{":
        return open_paren_index, min(len(src), open_paren_index + 600)
    depth = 0
    k = j
    while k < len(src):
        if src[k] == "{":
            depth += 1
        elif src[k] == "}":
            depth -= 1
            if depth == 0:
                return j, k + 1
        k += 1
    return j, len(src)


def is_definition(src: str, index: int) -> bool:
    """`fun IconButton(` declares the component; a call site is what this script judges."""
    line_start = src.rfind("\n", 0, index) + 1
    return "fun " in src[line_start:index]


def check_file(path: Path, verbose: bool) -> list[str]:
    src = path.read_text(encoding="utf-8", errors="replace")
    code = strip_line_comments(src)
    problems: list[str] = []
    for call in BUTTON_CALLS:
        start = 0
        while True:
            index = code.find(call, start)
            if index == -1:
                break
            start = index + len(call)
            if is_definition(code, index):
                continue
            span_start, span_end = block_span(code, index + len(call) - 1)
            block = code[span_start:span_end]
            line = code.count("\n", 0, index) + 1
            # The marker is itself a `//` comment, so it has to be read from the raw text while the label checks read
            # the comment-free copy (a commented-out description must not count)
            if EXEMPT_RE.search(src[span_start:span_end]):
                if verbose:
                    print(f"  (exempt {label(path)}:{line} {call[:-1]})")
                continue
            if LABEL_RE.search(block) or TEXT_RE.search(block):
                if verbose:
                    print(f"  (ok {label(path)}:{line} {call[:-1]})")
                continue
            problems.append(
                f"{label(path)}:{line}: {call[:-1]} has neither a contentDescription nor its own text "
                f"-- TalkBack would read only \"button\"",
            )
    return problems


def label(path: Path) -> str:
    try:
        return str(path.relative_to(REPO_ROOT))
    except ValueError:
        return str(path)


def scan(root: Path, verbose: bool = False) -> list[str]:
    if not root.is_dir():
        return []
    problems: list[str] = []
    for path in sorted(root.rglob("*.kt")):
        problems.extend(check_file(path, verbose))
    return problems


SELF_TEST_CASES = {
    # name: (file content, expected number of problems)
    "unlabelled_icon_button": (
        """
        @Composable
        fun Bad() {
            IconButton(onClick = {}) {
                Icon(imageVector = Icons.Delete, contentDescription = null)
            }
        }
        """,
        1,
    ),
    "labelled_icon_button": (
        """
        @Composable
        fun Good() {
            IconButton(onClick = {}) {
                Icon(imageVector = Icons.Delete, contentDescription = stringResource(R.string.delete))
            }
        }
        """,
        0,
    ),
    "button_with_own_text": (
        """
        @Composable
        fun Good() {
            KOiLGlassCapsule(onClick = {}) {
                Icon(imageVector = Icons.Refresh, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text(text = stringResource(R.string.recheck))
            }
        }
        """,
        0,
    ),
    "definition_is_skipped": (
        """
        @Composable
        fun IconButton(onClick: () -> Unit) {
            Box { }
        }
        """,
        0,
    ),
    "exempt_marker": (
        """
        @Composable
        fun Ok() {
            IconButton(onClick = {}) {
                // a11y-exempt: the enclosing row sets a merged description
                Icon(imageVector = Icons.Delete, contentDescription = null)
            }
        }
        """,
        0,
    ),
    "commented_out_label_does_not_count": (
        """
        @Composable
        fun Bad() {
            IconButton(onClick = {}) {
                // contentDescription = stringResource(R.string.oops) was removed
                Icon(imageVector = Icons.Delete, contentDescription = null)
            }
        }
        """,
        1,
    ),
    "decorative_icon_outside_button_is_fine": (
        """
        @Composable
        fun Fine() {
            Row {
                Icon(imageVector = Icons.Timer, contentDescription = null)
                Text(text = "last record")
            }
        }
        """,
        0,
    ),
    "label_passed_through": (
        """
        @Composable
        fun Pass(contentDescription: String, icon: ImageVector) {
            GlassIconButton(onClick = {}) {
                Icon(imageVector = icon, contentDescription = contentDescription)
            }
        }
        """,
        0,
    ),
}


def self_test() -> int:
    failures = 0
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp) / "src"
        root.mkdir()
        for name, (body, expected) in SELF_TEST_CASES.items():
            path = root / f"{name}.kt"
            path.write_text(
                "package com.llpop.koil\n\n// fixtures keep the indentation of real code\n" + body,
                encoding="utf-8",
            )
            found = len(check_file(path, verbose=False))
            status = "ok" if found == expected else "FAIL"
            if status == "FAIL":
                failures += 1
            print(f"  [{status}] {name}: expected {expected}, found {found}")
    if failures:
        print(f"self-test failed: {failures} case(s)")
        return 1
    print(f"self-test passed: {len(SELF_TEST_CASES)} cases")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="Check that every icon-only button has an accessibility label.")
    parser.add_argument("--self-test", action="store_true", help="run the fixture rehearsals and exit")
    parser.add_argument("--verbose", action="store_true", help="print every button inspected")
    args = parser.parse_args()

    if args.self_test:
        return self_test()

    problems = scan(MAIN_ROOT, verbose=args.verbose)
    if problems:
        print("Unlabelled icon-only buttons:")
        for problem in problems:
            print(f"  {problem}")
        print(
            "\nAdd a contentDescription, give the button visible text, or mark it \"// a11y-exempt: <reason>\" "
            "when an enclosing semantics block supplies the label.",
        )
        return 1
    print("[OK] every icon-only button in app/src/main has a label")
    return 0


if __name__ == "__main__":
    sys.exit(main())
