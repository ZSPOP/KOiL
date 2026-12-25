# KOiL Releases and Version Numbers

Maintainer notes for the release procedure, version constraints, signing and CI gates.

## Release procedure

1. **Prepare the version commit**

   ```bash
   python3 scripts/bump_version.py                 # dry run
   python3 scripts/bump_version.py --apply         # write version files
   python3 scripts/bump_version.py --apply --date YYYY-MM-DD
   ```

   The script updates `versionName`, `KOIL_RELEASE_DATE` and the `CHANGELOG.md` heading together. Feature work should stage user-visible notes under `## Unreleased`; the release commit should normally only change version metadata and the CHANGELOG heading.

   `KOIL_RELEASE_DATE` is the date shown on the About screen. It must match the tagged commit date or the following day. It is not the build machine time and should not be derived from the clock at compilation.

2. **Merge the release commit**

   Merging requires a green required check and an explicit maintainer merge instruction after the final review verdict. CI success alone is not merge authorization, and a later review verdict supersedes an earlier approval or passing comment.

3. **Create and push the tag**

   ```bash
   git tag -a V<versionName> -m "KOiL V<versionName>"
   git push origin V<versionName>
   ```

   Pushing the tag starts publication. Confirm that `versionName`, the release date and the CHANGELOG section are correct first. Tagging is a separate action from merging.

4. **CI publishes the APK**

   The release workflow verifies the tag, signing certificate, version sequence and release date, then publishes `KOiL-V<versionName>-vc<versionCode>-release.apk` and mirrors it to Gitee. An existing GitHub Release for the same tag causes publication to fail rather than overwriting an asset.

## Version rules

| Item | Rule |
|---|---|
| `versionName` | Digits only in Gradle; the Git tag adds the capital `V` prefix. Each numeric segment uses the base-20 carry rule. Use `scripts/bump_version.py` instead of calculating carries by hand. |
| `versionCode` | Monotonic across CI builds and releases; never edit it by hand. |
| Tag | `V<versionName>`; the tag without `V` must equal Gradle `versionName`. |
| Asset name | `KOiL-<tag>-vc<versionCode>-release.apk` |

For a fresh repository with `N` published releases:

- CI build number: `github.run_number + N`
- CI release number: `max(build run_number) + N + 1`

The two lines alternate and must never reuse a number. Locally, `KOIL_CI_VERSION_CODE` can be injected for test packages; without it the Gradle fallback is `1`. A local package must not exceed the next CI-assigned code and must not be treated as a formal release.

The first public release may use a `0.x` version. The tag must match `versionName`, and each numeric segment must stay within the CI-supported `0..20` range.

## Local test packages

Use the same signature and an allowed test `versionCode` for overwrite installation during one iteration. Do not invent a permanently high code, because Android refuses downgrades and an excessive local code can block later CI releases.

The `koilTestApk` Gradle property produces a separate `.test` application ID and a `-test` version suffix so the test package can coexist with the release package.

## Signing secrets

The keystore and `keystore.properties` are never committed. GitHub Actions requires:

| Secret | Content |
|---|---|
| `SIGNING_KEYSTORE_B64` | Base64 encoding of the release keystore |
| `SIGNING_PROPERTIES` | Complete `keystore.properties` text |

Gitee mirroring additionally uses:

| Secret / variable | Content |
|---|---|
| `GITEE_TOKEN` | Token with permission to manage releases and assets |
| `GITEE_OWNER` | Gitee repository owner |
| `GITEE_REPO` | Gitee repository name |

The release workflow verifies the release certificate SHA-256 fingerprint before upload:

```text
cc962f1e2524ba8273c9d668436e9926d8a056e49b816e680c730518d46ffe4b
```

## CI release gates

A tag is rejected unless all applicable checks pass:

- Both signing secrets are present and the APK uses the expected certificate.
- `versionCode` is above the highest published value.
- The tag matches `V<digits>.<digits>.<digits>` and equals `versionName` after removing `V`.
- The version is newer than every existing release tag and satisfies the segment rules.
- The tagged commit is an ancestor of `main`.
- No GitHub Release with the same tag already exists.
- `KOIL_RELEASE_DATE` matches the tagged commit date or the next day.
- The required PR check for the release commit is green.

## Operational notes

- CHANGELOG wording must correspond to actual user-visible behavior or code.
- Do not force-push or recreate an already published release tag to replace its APK; use a new version.
- `keystore/` and `keystore.properties` are equivalent to the private key and must be excluded when sharing source archives.
- If CI run numbering is reset after rebuilding the pipeline, the monotonic `versionCode` gate may require an explicit one-time CI offset.
