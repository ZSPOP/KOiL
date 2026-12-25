#!/usr/bin/env python3
"""
Advance the KOiL version number by the "base 20" rule.

Rule (each of the three segments takes 0..20 and carries at 20):
    1.3.0   -> 1.3.1       last segment +1 (current version)
    1.1.19  -> 1.1.20      last segment +1
    1.1.20  -> 1.2.0       the last segment is already 20, so it wraps to 0 and the middle segment +1
    1.2.20  → 1.3.0
    1.20.20 -> 2.0.0       the middle segment is 20 as well, so it moves on to the first segment

No automatic increment takes part in the build: versionName is a constant written by hand in app/build.gradle.kts,
and versionCode is injected by CI (see the comment there). This script only computes the next versionName and updates
every place that must change with it, so a hand-computed carry cannot go wrong.

Usage:
    python3 scripts/bump_version.py                # print only, no file changes
    python3 scripts/bump_version.py --apply        # really write: versionName + release date + CHANGELOG heading
    python3 scripts/bump_version.py --apply --date YYYY-MM-DD   # pin the release day (defaults to today)
    python3 scripts/bump_version.py --apply --no-changelog      # only the build script, leave CHANGELOG alone

CHANGELOG: if a "## Unreleased" staging section exists, its heading is renamed to the new version and its entries are
kept -- that is how notes written in the feature PRs become this release's notes. With no such section the script
inserts an empty heading, and someone still has to write the entries into it.

Two things stay manual after --apply, and the script prints them:
    1. the CHANGELOG entries for the new version (carried over if "## Unreleased" existed, written by hand if not)
    2. tag with a capital V: V<a.b.c>
"""

from __future__ import annotations

import argparse
import datetime as _dt

_CST = _dt.timezone(_dt.timedelta(hours=8))  # Asia/Shanghai, fixed offset, independent of the machine zone and tzdata
import re
import sys
from pathlib import Path

BASE = 20  # maximum value per segment; carrying at the limit

ROOT = Path(__file__).resolve().parent.parent
GRADLE = ROOT / "app" / "build.gradle.kts"
CHANGELOG = ROOT / "CHANGELOG.md"

VERSION_RE = re.compile(r'(versionName\s*=\s*")(\d+)\.(\d+)\.(\d+)(")')
DATE_RE = re.compile(r'(KOIL_RELEASE_DATE", "\\")(\d{4}-\d{2}-\d{2})(\\")')
# The staging section feature PRs write into. Matched exactly, not as a prefix: "## Unreleased notes" is prose, not a heading
# this script should rename.
UNRELEASED_RE = re.compile(r"^## Unreleased[ \t]*$", re.MULTILINE)


def parse_version(text: str) -> tuple[int, int, int]:
    m = VERSION_RE.search(text)
    if not m:
        sys.exit("error: versionName not found in app/build.gradle.kts")
    return int(m.group(2)), int(m.group(3)), int(m.group(4))


def next_version(v: tuple[int, int, int]) -> tuple[int, int, int]:
    a, b, c = v
    c += 1
    if c > BASE:
        c = 0
        b += 1
    if b > BASE:
        b = 0
        a += 1
    return a, b, c


def main() -> None:
    ap = argparse.ArgumentParser(description="Advance the KOiL version number by the base-20 rule")
    ap.add_argument("--apply", action="store_true", help="actually write files (print only by default)")
    ap.add_argument("--date", help="release date YYYY-MM-DD, defaults to today")
    ap.add_argument("--no-changelog", action="store_true", help="leave CHANGELOG.md alone (no heading rename, no insert)")
    args = ap.parse_args()

    gradle_text = GRADLE.read_text(encoding="utf-8")
    cur = parse_version(gradle_text)
    nxt = next_version(cur)
    tag = "V{}.{}.{}".format(*nxt)
    # The date is anchored to Beijing time: CI compares the tag commit date in Asia/Shanghai, not the build machine zone
    now = _dt.datetime.now(_CST)
    commit_day = now.date()
    # A bump run after 23:00 almost certainly commits on the next day; the default writes that day so it does not cross midnight again
    if now.hour >= 23:
        commit_day += _dt.timedelta(days=1)
        print(f"! current time {now:%H:%M} (Asia/Shanghai); committing now crosses into the next day, so the date defaults to {commit_day}")
    date = args.date or commit_day.isoformat()
    if not re.fullmatch(r"\d{4}-\d{2}-\d{2}", date):
        sys.exit(f"error: --date needs YYYY-MM-DD, got {date}")

    # Two staging headings mean the file was hand-edited. Renaming one would leave the other above the release with no
    # version to belong to, and the next release would claim it -- refuse rather than pick one.
    if not args.no_changelog and len(UNRELEASED_RE.findall(CHANGELOG.read_text(encoding="utf-8"))) > 1:
        sys.exit("error: CHANGELOG.md has more than one '## Unreleased' heading; merge them into one before releasing")

    # Alignment self-check: CI requires KOIL_RELEASE_DATE to equal the tag commit date or the day after.
    # The typed value and the default go through the same check: the default passes by definition right now, but the condition is written in full
    # so changing where the default comes from later (e.g. reading the latest commit date) cannot silently slip through.
    allowed = {commit_day, commit_day + _dt.timedelta(days=1)}
    if date not in {d.isoformat() for d in allowed}:
        print(f"! typed {date} is outside the CI-allowed range {min(allowed)} ~ {max(allowed)}"
              f" (commit day or the day after); the release pipeline will fail with a date mismatch")

    print(f"current: {cur[0]}.{cur[1]}.{cur[2]}")
    print(f"next:    {nxt[0]}.{nxt[1]}.{nxt[2]}   (tag with {tag})")
    print(f"release date: {date}   (now {now:%Y-%m-%d %H:%M} Asia/Shanghai)")
    # Say which CHANGELOG path --apply will take, so a preview answers the question a preview is for.
    if not args.no_changelog:
        _log = CHANGELOG.read_text(encoding="utf-8")
        if f"## {nxt[0]}.{nxt[1]}.{nxt[2]}\n" in _log:
            print(f"CHANGELOG: '## {nxt[0]}.{nxt[1]}.{nxt[2]}' already exists, it will be left alone")
        elif UNRELEASED_RE.search(_log):
            print(f"CHANGELOG: '## Unreleased' found, it will be renamed to '## {nxt[0]}.{nxt[1]}.{nxt[2]}' with its entries")
        else:
            print(f"CHANGELOG: no '## Unreleased', an empty '## {nxt[0]}.{nxt[1]}.{nxt[2]}' heading will be inserted")

    if not args.apply:
        print("\nThis is a preview. Add --apply to write the files.")
        return

    # 1) versionName
    new_name = "{}.{}.{}".format(*nxt)
    gradle_text = VERSION_RE.sub(lambda m: f'{m.group(1)}{new_name}{m.group(5)}', gradle_text, count=1)
    # 2) release date
    m_date = DATE_RE.search(gradle_text)
    if not m_date:
        sys.exit("error: KOIL_RELEASE_DATE not found")
    gradle_text = DATE_RE.sub(lambda m: f"{m.group(1)}{date}{m.group(3)}", gradle_text, count=1)
    GRADLE.write_text(gradle_text, encoding="utf-8")

    # 3) CHANGELOG: claim the staging section if one exists, otherwise insert an empty heading
    changelog_action = None
    if not args.no_changelog:
        log = CHANGELOG.read_text(encoding="utf-8")
        head = "## {}\n".format(new_name)
        if head in log:
            changelog_action = "left the existing heading alone"
            print(f"notice: CHANGELOG already has {head.strip()}, leaving it alone")
        elif UNRELEASED_RE.search(log):
            # Entries written by feature PRs live under "## Unreleased". Renaming the heading carries them into the release
            # instead of leaving them stranded above it, which is what an insert would do: the release would ship with an
            # empty section and the notes would still say "Unreleased" after the version was out.
            log = UNRELEASED_RE.sub("## {}".format(new_name), log, count=1)
            CHANGELOG.write_text(log, encoding="utf-8")
            changelog_action = "renamed the Unreleased heading, entries kept"
        else:
            anchor = re.search(r"^## \d+\.\d+\.\d+", log, re.MULTILINE)
            if anchor:
                log = log[: anchor.start()] + head + "\n" + log[anchor.start():]
            else:
                # No section yet (a fresh baseline): the new heading starts the list.
                log = log.rstrip("\n") + "\n\n" + head + "\n"
            CHANGELOG.write_text(log, encoding="utf-8")
            changelog_action = "inserted an empty heading"

    print("\nwritten:")
    print(f"  app/build.gradle.kts  versionName = {new_name}")
    print(f"  app/build.gradle.kts  KOIL_RELEASE_DATE = {date}")
    if changelog_action:
        print(f"  CHANGELOG.md          {changelog_action}")
    print("\nstill manual:")
    print(f"  0. KOIL_RELEASE_DATE must match the date of the commit the tag points at (usually the day it merged to main);"
          f" the day itself or the next day is allowed: for a cross-day release use --date <commit day>"
          f" (CI compares the commit date, not the tag date);"
          f" if the merge slipped past midnight, change the date to the real merge day and reopen the PR")
    print(f"  1. CHANGELOG: '{new_name}' needs notes. If feature PRs staged them under '## Unreleased' they are already"
          f" there; otherwise write them now -- the script only creates the heading")
    print(f"  2. tag on release: {tag}")


if __name__ == "__main__":
    main()
