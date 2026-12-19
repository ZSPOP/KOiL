# KOiL Releases and Version Numbers

For maintainers. The README keeps only the build entry point; this file records the release procedure, the version-number constraints and the signing setup.

## Release procedure

1. **Advance the version name and release date**: run this at the repository root

   ```bash
   python3 scripts/bump_version.py                 # dry run first: current → next + tag name
   python3 scripts/bump_version.py --apply         # actually writes
   python3 scripts/bump_version.py --apply --date 2026-12-01   # pass it explicitly when tagging spans days
   ```

   The script computes the next `versionName` by the base-20 rule and updates three places at once: `versionName`,
   `KOIL_RELEASE_DATE` (this is what the about page shows as "release date", and it must be **the date of the commit the tag points at**
   — usually the day `main` was merged — or the day after, or CI's release-date gate rejects it. Note it is not "the day the tag
   was pushed": when `main` is merged and the tag pushed a day later, these two dates differ), and the section heading in
   `CHANGELOG.md`. Do not edit `versionCode` by hand.
   **Do not compute the carry by hand**: writing `1.1.20 → 1.1.21` violates this basis, and CI only catches it when a tag is pushed.
   `--apply` only inserts the CHANGELOG heading and no content, so the entries still need a human. **Write the entries in the
   feature PR** — the release PR should change only the version and the heading; deferring copy to the release PR means it gets
   exactly one review, at a point when the code context is already gone.
2. **Merge into main**: merge the feature branch into `main` and push.
   **A release PR may only be merged after the review verdict has landed and the maintainer has explicitly ordered "merge"**:
   "read", "got it" and "let me look" are not authorisation; a reviewer saying "mergeable" does not by itself mean it may be merged.
   CI being green only means compilation, tests and lint passed, not that the release notes are final. Tagging needs a separate
   order; the existence of step 3 does not mean it is authorised.
   A review filed seconds before a merge has happened before, with wording issues then settled inside the merge itself; so has
   a merge that landed while the review still said "needs fixes". Merging is finalising, and a release PR has no second chance.
   **Before merging, pull the review timeline and confirm the last review was submitted earlier than the moment of merging** — do
   not just look at "the latest verdict is mergeable" — a review may land between your reading the page and clicking merge. In
   one past release a squash merge landed five seconds before the "needs fixes" re-review arrived, so three required fixes
   (the README version number, a comment pointing at a deleted symbol, and a false delta in the CHANGELOG) went into `main`
   with the merge and needed another PR to repair.
   Likewise, numbers in review records and PR descriptions get cited as evidence by later readers, so verify them yourself before
   writing them.
   **If the latest verdict is "needs fixes" or a rejection, every item must be fixed and a matching re-review passed before
   merging**; "under discussion" or "partly answered" is not a pass, and an earlier "mergeable" cannot override a later "needs
   fixes". A past release shows the textbook case: the verdict changed to "needs fixes" (README version, a comment pointing at
   a deleted symbol, a CHANGELOG number), the thread only carried an unrelated basis discussion, and the merge went in 64 minutes
   later with all three items reaching `main`.
3. **Tag**: `git tag -a V<versionName> -m "KOiL V<versionName>"` → `git push origin V<versionName>`
   (for `1.2.0` this is `V1.2.0`)
4. CI builds automatically, verifies the signature, produces `KOiL-V*-vc*-release.apk` and attaches it to a Release of the same name

Pushing the tag is the release; there is no second confirmation. Confirm the `versionName` really advanced before pushing.

## Version-number rules

| Item | Rule |
|---|---|
| `versionName` | Digits only, no `V` (writing `V1.2.0` makes CI's assertion fail); advance by **base 20**, each of the three segments taking `0..20` and carrying at `20`: `1.1.19 → 1.1.20`, `1.1.20 → 1.2.0`, `1.2.20 → 1.3.0`, `1.20.20 → 2.0.0`; advance it with `scripts/bump_version.py` |
| `versionCode` | Only increases. With `N` published versions: build number = `run_number + N`; release number = `max build run_number + N + 1`. The two lines strictly alternate and never share a number; **do not use "the highest published number" as the base** (reason below); do not edit it by hand |
| Tag | Capital `V` (`V1.2.3`); with the V removed it must equal `versionName` |
| Asset name | `KOiL-<tag>-vc<versionCode>-release.apk` |

The `versionCode` rule: only increases, and a release build must be above any distributed package.

```
KOIL_CI_RUN_NUMBER  →  KOIL_CI_VERSION_CODE  →  1
```

In CI it is injected from `run_number`; locally, without the environment variable, it falls back to the baseline value `1`.

## Building a local test package

A local package on the baseline `1` is below the published version and the system refuses to install it. Pass the current maximum CI run number explicitly:

```bash
KOIL_CI_VERSION_CODE=<current max run_number> ./gradlew :app:assembleRelease
```

- A local package's number **must not exceed** the next CI build's number; do not jump to a huge number either, or it blocks every later release
- The same number can be reused within one iteration: the same signature and versionCode allow an overwrite install
- Keep `versionName` equal to the published version, or the in-app update hint becomes wrong

### How local package numbers relate to CI

Taking a fresh repository as the example: 0 published versions, max build `run_number = 1`.

| Stage | versionCode |
|---|---|
| First build artefact (run 1) | `1 + 0 = 1` |
| Local test package (may be rebuilt many times) | ≤ 1 |
| Pushing the `V1.2.3` tag | `1 + 0 + 1 = 2` (publishes a Release) |
| First build after the release (run 2, with 1 published version) | `2 + 1 = 3` |

The pattern is that **the two lines alternate**: the build number rises with `run_number`, the release number takes "max build number + 1", and after a release the published count `N` rises by 1, exactly cancelling the next `run_number`'s `+1`.

**Do not switch to a watermark such as "highest published number + 1"**: after a release the published number leads `run_number`, so every later build below it lands on the same number and consecutive builds necessarily collide. Likewise, do not "fix" an odd-looking range with the watermark method — that would move release numbers backwards.

There is one safety precondition: a local package number must not exceed the next CI number.

Recompute after a release: once the phone runs the release build, a local package can no longer use a number below the installed version (Android forbids downgrade installs).

## Signing

Signing material never enters the repository, only GitHub Actions Secrets:

| Secret | Content |
|---|---|
| `SIGNING_KEYSTORE_B64` | base64 of `koil-release.keystore` |
| `SIGNING_PROPERTIES` | the full text of `keystore.properties` |

The workflow decodes them into `keystore/` before building. Missing either secret fails the build; it never silently falls back to debug signing. Before uploading and publishing it also asserts the release certificate's SHA-256 fingerprint:

```
cc962f1e2524ba8273c9d668436e9926d8a056e49b816e680c730518d46ffe4b
```

## Pre-publish checks in CI

Any mismatch fails outright, so a bad package is never published:

- Both signing secrets present and recoverable
- The artefact is signed with the release certificate and the fingerprint matches
- `versionCode` strictly above the highest published value
- The tag matches `V<digits>.<digits>.<digits>`
- With the V removed the tag equals `versionName`
- Every segment is 0..20 with a major of at least 1, and the version is strictly above every existing tag
- The tagged commit is an ancestor of `main`
- No Release of the same name exists
- `KOIL_RELEASE_DATE` equals the tagged commit's date or the day after (catching "forgot to update the release date")

## Notes

- **Release-note wording is checked to the same standard as technical assertions**: every CHANGELOG entry must map to code or
  `strings.xml`, UI copy in quotes must match character for character, and even "how users will react" descriptions must fit
  operations that can actually happen. A past entry once described "the record is deleted and the row is gone from the list" as
  "delete it again" — there was nothing left to delete. Fix imprecision instead of filing it as cosmetic because "it does not affect
  runtime": merging is finalising, and one pass leaves it in the repository
- **A same-named tag overwrites the Release asset**: CI fails outright when a Release of the same name exists; do not re-push the
  same tag without changing the code
- `keystore/` is equivalent to the private key. Delete it before distributing sources, zipping or uploading to a netdisk;
  `.gitignore` only applies to git operations
- A reset CI counter (platform change, pipeline rebuild) zeroes `run_number`, and CI's "versionCode must not go backwards"
  assertion catches that kind of incident
- **The release-date gate compares against the tagged commit's date**: when the tag sits on a merge commit it uses **the merge day**.
  So if the version was bumped yesterday and merged and tagged today, `KOIL_RELEASE_DATE` must be **the merge day** (today);
  writing the bump day is rejected — deliberately, the gate is not broken. The gate allowing "that day or the next day" exists
  precisely to cover cross-day cases like a `23:59` commit or a `00:10` tag.
