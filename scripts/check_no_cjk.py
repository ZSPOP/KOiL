#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""No-Chinese check: Chinese lives only in the five allowed files.

Why it is needed:
    The repository rule is that Chinese is allowed only in five files -- values-zh/strings.xml,
    values-zh-rTW/strings.xml, docs/TRANSLATION_GLOSSARY.md, API_SOURCES.md and docs/fuel-price-database.md.
    Everything else (code, comments, KDoc, docs, scripts) is English. Neither the compiler nor lintDebug cares
    about a stray Chinese comment or a full-width parenthesis typed with a Chinese IME -- four such leaks were
    already committed in V1.1.0 -- so this checker pins the rule.

What it checks:
    Every text file in the repository (skipping .git, Gradle build output and similar generated trees) is scanned
    for CJK ideographs, CJK punctuation and full-width forms. A hit prints file:line and the offending line.

What it deliberately does not do:
    - it does not flag non-Chinese scripts (Arabic-Indic digits and the like);
    - it does not look inside binaries or generated build output;
    - a Chinese payload that must stay Chinese in source is written as a \\uXXXX escape: this scans the source
      text, so the escape is clean.

Usage:
    python3 scripts/check_no_cjk.py              # check; exit code 1 when a hit exists
    python3 scripts/check_no_cjk.py --self-test   # rehearse both directions on fixtures
"""

from __future__ import annotations

import argparse
import os
import re
import sys
import tempfile
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]

# The five files the repository rule allows Chinese in. Keep this list in sync with the rule.
ALLOWED = frozenset(
    {
        "app/src/main/res/values-zh/strings.xml",
        "app/src/main/res/values-zh-rTW/strings.xml",
        "docs/TRANSLATION_GLOSSARY.md",
        "API_SOURCES.md",
        "docs/fuel-price-database.md",
    }
)

SKIP_DIRS = frozenset({".git", ".gradle", ".kotlin", ".idea", "build"})

# CJK Unified Ideographs (incl. Ext A and compatibility), CJK punctuation (full-width comma, ideographic full
# stop, corner brackets ...) and full-width forms.
CJK_RE = re.compile(r"[\u3000-\u303f\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff\uff00-\uffef]")


def scan_file(path: Path) -> list[tuple[int, str]]:
    try:
        text = path.read_text(encoding="utf-8")
    except (UnicodeDecodeError, OSError):
        return []  # binary or unreadable: not a source text
    hits: list[tuple[int, str]] = []
    for no, line in enumerate(text.splitlines(), 1):
        if CJK_RE.search(line):
            hits.append((no, line.strip()))
    return hits


def scan(root: Path) -> list[str]:
    problems: list[str] = []
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames[:] = sorted(d for d in dirnames if d not in SKIP_DIRS)
        base = Path(dirpath)
        for name in sorted(filenames):
            path = base / name
            rel = path.relative_to(root).as_posix()
            if rel in ALLOWED:
                continue
            for no, line in scan_file(path):
                problems.append(f"{rel}:{no}: {line[:160]}")
    return problems


def self_test() -> int:
    # Fixture bodies are written with \uXXXX escapes so this script itself stays Chinese-free.
    cases = {
        "clean_english": (0, {"A.kt": "// plain english comment\n"}),
        "chinese_comment": (1, {"A.kt": "// \u4e2d\u6587\u6ce8\u91ca\n"}),
        "full_width_parens": (1, {"A.kt": "// API\uff08EIA\uff09 row\n"}),
        "full_width_digits": (1, {"A.kt": "// \uff11\uff12\uff13\n"}),
        "allowed_zh_strings": (0, {"app/src/main/res/values-zh/strings.xml": "<string>\u6cb9\u4ef7</string>\n"}),
        "allowed_tw_strings": (
            0,
            {"app/src/main/res/values-zh-rTW/strings.xml": "<string>\u6cb9\u50f9</string>\n"},
        ),
        "allowed_glossary": (0, {"docs/TRANSLATION_GLOSSARY.md": "\u672f\u8bed\n"}),
        "allowed_api_sources": (0, {"API_SOURCES.md": "\u6e90\n"}),
        "allowed_fuel_price_db": (0, {"docs/fuel-price-database.md": "\u6cb9\u4ef7\n"}),
        "build_output_skipped": (0, {"app/build/tmp/X.kt": "// \u4e2d\u6587\n"}),
        "generated_git_dir_skipped": (0, {".git/X": "\u4e2d\u6587\n"}),
    }
    failures = 0
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        for name, (expected, files) in cases.items():
            case_root = root / name
            for rel, body in files.items():
                target = case_root / rel
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_text(body, encoding="utf-8")
            found = len(scan(case_root))
            status = "ok" if found == expected else "FAIL"
            if status == "FAIL":
                failures += 1
            print(f"  [{status}] {name}: expected {expected}, found {found}")
    if failures:
        print(f"self-test failed: {failures} case(s)")
        return 1
    print(f"self-test passed: {len(cases)} cases")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="Check that no Chinese appears outside the five allowed files.")
    parser.add_argument("--self-test", action="store_true", help="run the fixture rehearsals and exit")
    args = parser.parse_args()

    if args.self_test:
        return self_test()

    problems = scan(REPO_ROOT)
    if problems:
        print("Chinese found outside the five allowed files:")
        for problem in problems:
            print(f"  {problem}")
        print(
            "\nWrite these in English (use a \\uXXXX escape for a literal full-width glyph) or, for a real exception, "
            "put the text in one of the five allowed files.",
        )
        return 1
    print("[OK] no Chinese outside the five allowed files")
    return 0


if __name__ == "__main__":
    sys.exit(main())
