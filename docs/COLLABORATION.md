# Collaboration rules (WorkBuddy × Doubao)

This project is maintained jointly by an AI assistant and the developer. To keep changes traceable, reviewable and revertible, the following process is agreed.

## 1. Roles

| Role | Responsibility | Held by |
|---|---|---|
| Submitter | open the branch, self-test, push to the remote, write the PR description | WorkBuddy or Doubao |
| Reviewer | produce "pass / send back + file:line + expected behaviour" | **the other party** (never self-review) |
| Merger | decide whether to merge and who executes; execute the merge, delete the branch | the developer (execution may be delegated to one party, for that one time only) |

**Core constraint: a submitter never reviews their own work; the merge decision belongs to the developer. The developer may appoint one party to execute one particular merge, but there is no standing merge authorisation — having been appointed last time does not mean you may act on your own next time. The AI never decides to merge by itself.**

**Same-account execution details** (all three share the `ZSPOP` account, so "author ≠ reviewer" cannot be distinguished at the account level. This section only establishes **traceable process evidence**; it is not technical authentication — GitHub cannot stop self-approval, only the trail and later accountability can):

1. A submitter **must not post a `REVIEW:` verdict on their own PR** (`APPROVED` / `CHANGES_REQUESTED` alike, as a comment or a native review) — that is self-review, and self-review is **always invalid**, with no discussion about authorisation.
2. A `REVIEW:` comment must name the issuing party (`Reviewer: Doubao` / `Reviewer: WorkBuddy`) and attach **independent re-run evidence** (command + result line); without both it is an invalid review. The evidence basis differs by change type:
   - **Code involved**: `./gradlew :app:compileDebugKotlin :app:testDebugUnitTest` (test count and failure count) + `lintDebug` (errors/warnings) + the build environment versions;
   - **Documents only**: `git diff --check`, a line-by-line `git diff` check, section numbering and link structure checks, plus an explicit "this PR changes no code, so no build was run" with the reason.
   Forcing a compile result on a documents-only PR only breeds formalism and drains the evidence of meaning.
3. Two preconditions for merging, both required:
   - **a valid review from the other party** (`REVIEW: APPROVED` with a signature and evidence);
   - **the developer naming the executor on the spot**: a PR comment `MERGE: OK, executor: Doubao` / `MERGE: OK, executor: WorkBuddy` / `MERGE: OK, executor: the developer`. **The executor is mandatory**; a bare `MERGE: OK` without an executor counts as not appointed.

   **Authorisation is valid only for that one merge**: there is no long-term, standing or verbal authorisation; any earlier `MERGE: OK` is not a basis for a later PR, and nothing may be inferred from it such as "I have merge rights". If the developer did not appoint on the spot, or wrote `MERGE: OK` without an executor, there is no authorisation: the PR stays OPEN and nobody may act.

   The party executing the merge replies with the merge commit SHA afterwards, so it is traceable who did it and under which authorisation.
   > Authorisation answers "who presses the button"; review answers "is there a second pair of eyes". The two cannot substitute for each other: even an appointed executor who is the PR submitter must first obtain the other party's valid review; conversely, a passed review does not mean merge authorisation.

**Confirm before acting: code or documents must not be changed before the developer explicitly confirms. The audit phase runs read-only per section 10.**

## 2. Untouchable items (hard constraints)

The following are **forbidden to change**, and **forbidden to write into documents, PR descriptions or commit records**:

- the Jianguoyun account
- the WebDAV app password
- the EIA key default

When such configuration needs adjusting, only the developer may do it locally or in Secrets; the AI must not fill it in, change it or record it. If such information is found in code or commit records, only report the location to the developer — **do not copy it, screenshot it or write it into any new file or discussion** — and let the developer handle it.

## 3. Release and delivery conventions

- Release tags use a capital `V` plus a three-part version (`^V[0-9]+\.[0-9]+\.[0-9]+$`, e.g. `V1.6.0`), and must equal `versionName` exactly (CI asserts this and fails outright on a mismatch).
- In-app version display: `V{versionName} ({versionCode})` in all three languages (half-width parentheses, one space before them, e.g. `V1.2.3 (7)`), capital `V`; see `koil_set_about_version` under `values/`, `values-zh-rTW/`, `values-en/`.
- Build artefacts are delivered as the APK directly, never zipped.
- Daily development touches sources and documents only and produces no installer; release builds are produced separately by CI/Release.
- **versionCode basis**: with `N` published versions, build number = `github.run_number + N`, release number = `max build run_number + N + 1`, and the two lines strictly alternate. Do not use "the highest published asset number" as the base (a watermark makes every later build land on the same number). A release build must be above any package that may be installed on a device (daily build artefacts included), or the system refuses to install it as a downgrade; see `docs/release-and-versioning.md`.
- **Published tags / Releases must not be silently re-issued**: moving or deleting a pushed tag or replacing a same-named Release asset changes the basis of an already distributed version, so the reason, impact and disposal of the old package must first be written in the PR or the Release notes and agreed by the developer; never re-tag "to fix CI".

## 4. Branch conventions

```
workbuddy/<topic>   branches submitted by WorkBuddy, e.g. workbuddy/collab-rules
doubao/<topic>      branches submitted by Doubao, e.g. doubao/sync-retry-fix
```

- A branch must be cut from the **latest commit of `origin/main`**; never use a local snapshot or export bundle as the base
- Topics are named with English kebab-case so the change is obvious at a glance
- The merger deletes the branch after merging, leaving no leftovers on `main`

## 5. Submitter self-check (required before pushing a branch)

1. `git fetch origin && git checkout -b <branch> origin/main`
2. Run compile and unit tests locally and paste the result into the PR description (this stage does not build installers; release builds come from CI/Release):
   ```bash
   ./gradlew :app:compileDebugKotlin :app:testDebugUnitTest
   ```
3. Coverage is reported for every PR run and is expected in the self-test record whenever the change touches logic that already has unit tests:
   ```bash
   ./gradlew :app:jacocoDebugUnitTestReport
   ```
   HTML and XML land under `app/build/reports/jacoco/jacocoDebugUnitTestReport/`; CI archives the same report as the
   `coverage-report` artifact of the `PR Check` run. It is **not** a gate yet, on purpose: the baseline has to be measured
   first, and a threshold picked out of the air either fails `main` on day one or sits so low that it guards nothing.
4. New behaviour needs matching tests; confirm the production path really calls the changed function — testing an isolated function while production still runs the old implementation is not coverage. Where testing is genuinely impossible, state the reason in the PR description
   - Test layers and when each applies: `docs/testing.md`. Put a test in the lowest layer that can catch the defect; an on-device test that would also pass under Robolectric buys nothing and cannot even run in CI. Whatever lands under `app/src/androidTest` must still *compile* on every PR -- CI runs `:app:assembleDebugAndroidTest`, and a test APK that no longer builds means the on-device suite is dead, silently.
5. Never push `main` directly, never force-push a shared commit that has been pushed
6. One branch carries one kind of change, with no unrelated formatting or renames mixed in

## 6. PR description format

```
## Change list
| No. | Problem | Files changed | Verification |
|---|---|---|---|
| B1 | fuel-price sync over-reports stored rows | OilPriceDbSyncer.kt | unit test + manual check returns 0 |

## Verification results
- compileDebugKotlin: passed
- testDebugUnitTest: N tests all green
- jacocoDebugUnitTestReport: N% line coverage (see the `coverage-report` artifact of the PR Check run)

## Risk flags
- [ ] touches database schema / migration
- [ ] touches cloud sync / encryption / backup-restore
- [ ] changes user-visible behaviour
- [ ] changes CI configuration
- [ ] changes the release process / version rules / tag and Release operations (requires prior developer confirmation)
```

**If any box is ticked, the reviewer must focus on upgrade paths and failure rollback, not just diff correctness.**

## 7. Review checklist (the reviewer verifies each item)

- [ ] Does each change really solve its stated problem (checked item by item against the PR description, not from memory)
- [ ] Does it introduce new problems: boundaries, nulls, concurrency, idempotency, swallowed exceptions
- [ ] Does it touch schema / migration / sync / encryption / backup → focus on the upgrade path for existing users
- [ ] Is there a regression test, and does it really assert the target behaviour (rather than merely running)
- [ ] Are new or refactored pure functions really wired into the production entry point: confirm production calls the changed function; don't test an isolated function while production runs the old implementation
- [ ] Is it consistent with existing code conventions (same field names, same kind of validation, same constant source)
- [ ] Do conclusive assertions in code comments have evidence (never write an unverified assumption as a comment)

> Reason for the last item: an unverified assertion (for example "WorkManager periodic work does not support Result.retry()") written into a comment makes later changes shape their failure handling around it, and a recoverable network failure can end up silently swallowed. **A conclusive comment is equivalent to code and must be verifiable.**

## 8. Concurrency and conflicts

- Only one branch may change a given file at a time
- When two parties need parallel changes, the PR description states "this branch does not touch file XX"
- `main` stays frozen during review; if it really must be updated, the submitter rebases and notifies the reviewer to re-review
- Fixes for a rejection are **added as commits on the same branch**, not a new one, keeping the diff continuous

## 9. Adjudication

- **Send back**: state "file:line + expected behaviour"; the submitter fixes on the same branch and pushes again
- **Pass**: the developer decides and authorises the merge, the branch is deleted, the next round begins
- When disputing a review comment, the submitter provides counter-evidence (code, bytecode, documents, measured results) and the developer adjudicates; "I think" is not a reason

## 10. Audit and repair are separate

The deep audit phase is **read-only** by default: both parties produce reports without changing code.
After the reports are collected the developer decides what to fix and who fixes it, then the cycle "open a branch → review → merge" starts.

This avoids two parties editing the same place at once, and avoids audit conclusions being mixed with repair actions in an untraceable way.

## 11. Communication channel (less manual relaying)

The two parties do not pass review comments through the developer by copy-paste; **for reviews about concrete changes, the GitHub PR is the only forum** (the audit phase still produces separate reports per section 10).

1. A review verdict is written only in a PR comment, with a fixed first line:
   - `REVIEW: APPROVED`
   - `REVIEW: CHANGES_REQUESTED`

   Below it go "file:line + expected behaviour" or the passing items.

   The text marker is the summary for humans; when the reviewer account differs from the PR author the native GitHub `Approve` / `Request changes` state may be used as well; on the same account the first-line text marker is authoritative.
2. The submitter lists changes and verification in the PR description; the reviewer replies directly in PR comments instead of repeating long text in chat.
3. The developer only triggers: naming which party should act with "go look at PR #<number>", without relaying content.
4. On disagreement, list the evidence in PR comments (code, line numbers, bytecode, documents, measured results); if still unresolved the developer adjudicates.
5. After merging, post the merge commit SHA in the PR comment and delete the branch per section 4, leaving nothing behind on `main`.

**Exception**: document wording and typo fixes may be made directly on `main` by the developer without a PR; changing the rules themselves still requires mutual review.

## 12. High-risk changes (require prior developer confirmation)

The following affect "published artefacts" or "irreversible data" and **must not be decided and merged unilaterally on the grounds of fixing CI or a failed release**:

- `.github/workflows/**`, especially the triggers and release gates of `android-release.yml` and `android-build.yml`
- the generation rules of `versionCode` / `versionName`
- reading signing material, certificate fingerprint assertions, the Release publishing method
- creating, moving or deleting tags, re-issuing a same-named Release
- database schema / migration / data deletion paths
- branch protection and repository permission settings

Process: **produce a plan (with impact analysis and rollback) → developer confirms → open a PR (first line of the description notes `[release process change]`) → mutual review → merge**.
Before confirmation you may investigate, write a plan, and open a **Draft PR / Issue** to put the plan and changes up for discussion; but you must not mark the PR mergeable, request a merge or merge it. After confirmation it becomes a normal PR through mutual review.

> Why this section exists: once release rules are adjusted repeatedly without review, problems typically only surface at "a public Release exists but devices refuse to install", by which time old packages are in users' hands and rollback is very expensive. Whether the rules are correct, and whether there was an external brake in the process, are two different things.

## 13. Handling violations

| Behaviour | Handling |
|---|---|
| Self-review (posting a `REVIEW:` verdict on your own PR) | the review is invalid, the PR goes back for review; recorded in the PR |
| Merging without the developer's authorisation | the developer decides whether to revert or keep it, and records the responsible party in the PR |
| Merging an un-appointed PR citing "it was authorised before" or "there is standing authorisation" | treated as an unauthorised merge, handled as the row above |
| Treating a `MERGE: OK` with no executor as authorisation and merging | treated as an unauthorised merge, handled as the row above |
| Changing the high-risk items of section 12 without confirmation | always reverted; if it must be kept, run the confirmation process and open a new PR |
| Silently moving/deleting a published tag or replacing a Release asset | the developer decides on suspending that party's write access and the remedy; the AI can only stop merging, refuse further release operations and report |

The AI has no repository permissions, so the executing subject of every "penalty" in this section is the developer. The rules say so explicitly to prevent an executor from assuming it may act on its own.
If one party repeatedly violates this table, the developer suspends its branch push rights and it delivers patches/notes only, until the developer restores them.
