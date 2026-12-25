#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Three-locale strings.xml parity check: KOiL's values / values-zh / values-zh-rTW.

Why it is needed:
    Android's runtime fallback is **silent** -- one key missing from values-zh does not crash the Chinese UI,
    does not warn, and only quietly shows the English default line. That kind of defect is visible only when a Chinese
    screen is actually opened, so the repository needs a machine check instead of a person counting 573 keys on every change.

What it checks (four classes, all of them "silent degradation if unchecked"):
    1. key set mismatch -- a language missing or carrying an extra string or plurals;
    2. placeholder mismatch -- the same key has a different count, position or type of `%1$s` / `%2$d` across locales.
       This is more dangerous than a missing key: one argument short in stringResource throws
       IllegalFormatException at runtime instead of showing wrong copy;
    3. plurals internal mismatch -- placeholders differ between the one / other quantities of one plurals entry;
    4. plurals missing other -- other is Android's fallback quantity, and without it some locales resolve to nothing.

What it does not do (to avoid false positives):
    - it does not require identical quantity sets. Chinese with only other is correct, English must have one + other;
    - it does not compare the copy itself. Whether wording should match is a human judgement; the machine only looks at structure and placeholders.

Usage:
    python3 scripts/check_i18n_parity.py            # check the three files in the repository
    python3 scripts/check_i18n_parity.py --self-test  # rehearse "does it fail when broken" on in-memory fake data
"""

from __future__ import annotations

import argparse
import copy
import re
import sys
import xml.etree.ElementTree as ET
from collections.abc import Callable
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
RES_DIR = REPO_ROOT / "app" / "src" / "main" / "res"

# The base locale is values (English, the fallback for every unknown system locale); the other two must match its structure.
BASE_LOCALE = "values"
LOCALES = ("values", "values-zh", "values-zh-rTW")
LOCALE_LABELS = {"values": "en", "values-zh": "zh-Hans", "values-zh-rTW": "zh-Hant"}

# %1$s / %2$d / %s / %d / %1$.2f / %% -- only the "placeholder position + type" matters, not width or precision.
_PLACEHOLDER = re.compile(r"%%|%(?:(\d+)\$)?[-#+ 0,(]*\d*(?:\.\d+)?([a-zA-Z])")


def placeholder_signature(text: str) -> tuple[tuple[int, str, int], ...]:
    """Turn the placeholders in a string into a comparable signature.

    Returns ((position, type character, count), ...):
    - an explicit position (`%1$s`) uses its own number;
    - an implicit position (`%s` / `%d`) is numbered from 1 in order of appearance -- that is how Java's Formatter
      consumes arguments, so `"%s ... %d"` and `"%1$s ... %2$d"` are equivalent and must compare as equal;
    - `%%` is an escaped percent sign and consumes no argument, so it must be excluded or `"100%%"` reads as one placeholder.
    """
    entries: list[tuple[int, str, int]] = []
    implicit = 0
    for match in _PLACEHOLDER.finditer(text):
        raw = match.group(0)
        if raw == "%%":
            continue
        index = match.group(1)
        kind = match.group(2)
        if index is None:
            implicit += 1
            position = implicit
        else:
            position = int(index)
        entries.append((position, kind, 1))

    merged: dict[tuple[int, str], int] = {}
    for position, kind, count in entries:
        key = (position, kind)
        merged[key] = merged.get(key, 0) + count
    return tuple(sorted((k[0], k[1], v) for k, v in merged.items()))


def describe_signature(signature: tuple[tuple[int, str, int], ...]) -> str:
    if not signature:
        return "no placeholders"
    parts = []
    for position, kind, count in signature:
        suffix = f"×{count}" if count > 1 else ""
        parts.append(f"%{position}${kind}{suffix}")
    return " ".join(parts)


def ensure_other_quantity(name: str, items: dict[str, str], path: Path) -> None:
    """plurals must have other -- it is Android's fallback quantity in every locale.

    It is a separate function so --self-test can rehearse it directly: the check happens at parse time,
    and if it were buried in _parse the rehearsal could only build already-parsed bad data and never reach it.
    """
    if "other" not in items:
        raise SystemExit(f"[FAIL] {path.name}: entry `{name}` plurals is missing other (Android's fallback quantity)")


class LocaleFile:
    """The structured content of one strings.xml: strings and plurals collected separately."""

    def __init__(self, locale: str) -> None:
        self.locale = locale
        self.path = RES_DIR / locale / "strings.xml"
        self.strings: dict[str, str] = {}
        self.plurals: dict[str, dict[str, str]] = {}
        self.line_numbers: dict[str, int] = {}
        self._parse()

    def _parse(self) -> None:
        if not self.path.is_file():
            raise SystemExit(f"[FAIL] resource file not found: {self.path}")

        raw_lines = self.path.read_text(encoding="utf-8").splitlines()
        for number, line in enumerate(raw_lines, start=1):
            match = re.search(r'<(?:string|plurals)\s+name="([^"]+)"', line)
            if match:
                self.line_numbers.setdefault(match.group(1), number)

        root = ET.parse(self.path).getroot()
        for element in root:
            name = element.get("name")
            if element.tag == "string":
                if name in self.plurals:
                    self._conflict(name, "appears in both string and plurals")
                self.strings[name] = element.text or ""
            elif element.tag == "plurals":
                if name in self.strings:
                    self._conflict(name, "appears in both string and plurals")
                items = {}
                for item in element:
                    items[item.get("quantity")] = item.text or ""
                ensure_other_quantity(name, items, self.path)
                self.plurals[name] = items

    def _conflict(self, name: str, reason: str) -> None:
        raise SystemExit(f"[FAIL] {self.path.name}: entry `{name}` {reason}")

    def location(self, name: str) -> str:
        line = self.line_numbers.get(name)
        return f"{self.path.relative_to(REPO_ROOT)}:{line}" if line else str(self.path.relative_to(REPO_ROOT))


def check(base: LocaleFile, other: LocaleFile, problems: list[str]) -> None:
    label = LOCALE_LABELS[other.locale]

    missing_strings = sorted(set(base.strings) - set(other.strings))
    extra_strings = sorted(set(other.strings) - set(base.strings))
    missing_plurals = sorted(set(base.plurals) - set(other.plurals))
    extra_plurals = sorted(set(other.plurals) - set(base.plurals))

    for name in missing_strings:
        problems.append(f"[missing key] {label} lacks string `{name}` (base at {base.location(name)})")
    for name in extra_strings:
        problems.append(f"[extra key] {label} has an extra string `{name}` ({other.location(name)})")
    for name in missing_plurals:
        problems.append(f"[missing key] {label} lacks plurals `{name}` (base at {base.location(name)})")
    for name in extra_plurals:
        problems.append(f"[extra key] {label} has an extra plurals `{name}` ({other.location(name)})")

    # Placeholders: the same key must match across locales. Missing keys are reported above; only shared keys are compared here.
    for name in sorted(set(base.strings) & set(other.strings)):
        expected = placeholder_signature(base.strings[name])
        actual = placeholder_signature(other.strings[name])
        if expected != actual:
            problems.append(
                f"[placeholder] string `{name}`: base {describe_signature(expected)} / "
                f"{label} {describe_signature(actual)} ({other.location(name)})"
            )

    for name in sorted(set(base.plurals) & set(other.plurals)):
        # Check the base first: placeholders must agree across the quantities of one plurals entry,
        # or the same sentence takes different arguments when the locale switches between one and other.
        base_signatures = {q: placeholder_signature(t) for q, t in base.plurals[name].items()}
        if len(set(base_signatures.values())) > 1:
            problems.append(
                f"[plurals internal] `{name}` base placeholders differ between quantities: "
                + " / ".join(f"{q} {describe_signature(s)}" for q, s in sorted(base_signatures.items()))
            )

        expected = base_signatures.get("other")
        for quantity, text in sorted(other.plurals[name].items()):
            actual = placeholder_signature(text)
            if expected is not None and actual != expected:
                problems.append(
                    f"[plurals placeholder] `{name}` quantity `{quantity}`: base other "
                    f"{describe_signature(expected)} / {label} {describe_signature(actual)}"
                    f" ({other.location(name)})"
                )


def run_checks(files: dict[str, LocaleFile]) -> list[str]:
    problems: list[str] = []
    base = files[BASE_LOCALE]
    for locale in LOCALES:
        if locale == BASE_LOCALE:
            continue
        check(base, files[locale], problems)
    return problems


def load_all() -> dict[str, LocaleFile]:
    return {locale: LocaleFile(locale) for locale in LOCALES}


def self_test() -> int:
    """Rehearse that the check really fails: build four known breakages in memory and confirm each is reported.

    These four breakages are the reason this script exists -- a missing key, an extra key, a placeholder arity change,
    and a plurals entry without other. Any one of them going green after a script edit means the check has degraded.
    """
    # Parse the real files once: originals is both the final "real files still green" subject and the copy source for each case.
    originals = load_all()

    def clone() -> dict[str, LocaleFile]:
        # Deep-copy the parsed result and mutate only the copy's dictionaries: nothing is written, real files are untouched,
        # and the XML is not re-parsed per case (four cases x three locales = 12 redundant parses).
        return copy.deepcopy(originals)

    cases: list[tuple[str, str, Callable[[dict[str, LocaleFile]], None]]] = []

    def case_missing_key(files):
        # Pick the first string in the base dynamically: no hard-coded business key -- a hard-coded one silently disables
        # the rehearsal once that key is renamed or removed (which is exactly how the placeholder case broke).
        victim = next(iter(files[BASE_LOCALE].strings))
        del files["values-zh"].strings[victim]

    def case_extra_key(files):
        files["values-zh"].strings["__self_test_extra__"] = "x"

    def case_bad_arity(files):
        # Pick the first base key with at least one placeholder and give zh-Hant a different position and type,
        # `%9$d`: any valid implementation must report it. The case used to pin the two placeholders of koil_pdb_countdown,
        # and once that copy shrank to a single placeholder the rehearsal became a no-op.
        victim = next(
            name
            for name, text in files[BASE_LOCALE].strings.items()
            if placeholder_signature(text)
        )
        files["values-zh-rTW"].strings[victim] = "%9$d kW"

    def case_missing_other(files):
        # This check fires at parse time, so the rehearsal calls the function directly with "one only, no other" data.
        ensure_other_quantity("__self_test_plurals__", {"one": "%1$d items"}, files["values"].path)

    cases = [
        ("missing key", "[missing key]", case_missing_key),
        ("extra key", "[extra key]", case_extra_key),
        ("placeholder mismatch", "[placeholder]", case_bad_arity),
        ("plurals missing other", "[FAIL]", case_missing_other),
    ]

    failures = 0
    for label, expected_marker, mutate in cases:
        files = clone()
        try:
            mutate(files)
            problems = run_checks(files)
        except SystemExit as exc:  # plurals missing other throws at parse time
            message = str(exc)
            ok = expected_marker in message
            print(f"{'PASS' if ok else 'FAIL'} rehearsal \"{label}\": {'reported as expected' if ok else 'not reported'} -- {message}")
            failures += 0 if ok else 1
            continue
        ok = any(expected_marker in problem for problem in problems)
        print(f"{'PASS' if ok else 'FAIL'} rehearsal \"{label}\": {'reported as expected' if ok else 'not reported'} -- {problems or 'no output'}")
        failures += 0 if ok else 1

    # The real files must still be green after the rehearsal, or the rehearsal polluted state or they were already broken.
    real_problems = run_checks(originals)
    ok = not real_problems
    print(f"{'PASS' if ok else 'FAIL'} real files still green after the rehearsal: {real_problems or 'no problems'}")
    failures += 0 if ok else 1

    return 1 if failures else 0


def main() -> int:
    parser = argparse.ArgumentParser(description="three-locale strings.xml structure and placeholder parity check")
    parser.add_argument("--self-test", action="store_true", help="rehearse whether the four breakages are caught")
    args = parser.parse_args()

    if args.self_test:
        return self_test()

    files = load_all()
    counts = {locale: (len(f.strings), len(f.plurals)) for locale, f in files.items()}
    for locale in LOCALES:
        strings, plurals = counts[locale]
        print(f"{LOCALE_LABELS[locale]:<8}({locale:<14}) {strings} strings + {plurals} plurals = {strings + plurals}")

    problems = run_checks(files)
    if problems:
        print()
        for problem in problems:
            print(problem)
        print(f"\n[FAIL] {len(problems)} mismatch(es).")
        return 1

    print("\n[OK] three-locale keys, placeholders and plurals structure agree.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
