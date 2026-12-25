# Testing layers

Three layers, each with a job the others cannot do. Put a new test in the lowest layer that can actually catch the
defect; an on-device test that would pass under Robolectric is a phone in CI's way for no gain.

| Layer | Location | Runs on | Command | Catches |
| --- | --- | --- | --- | --- |
| JVM unit tests | `app/src/test` (no Robolectric runner) | the build machine's JVM | `./gradlew :app:testDebugUnitTest` | calculation, parsing, state reducers, anything decided without Android |
| Robolectric + Compose | `app/src/test` with `@RunWith(RobolectricTestRunner::class)` | the build machine's JVM | same task | composition, layout, semantics, navigation and interaction logic -- with a simulated Android |
| On-device instrumented | `app/src/androidTest` | a real phone or emulator | `./gradlew :app:connectedDebugAndroidTest` | what the simulation structurally cannot represent: the real miuix glass and blur pipeline, real measure/paint, real touch dispatch, real fonts and locale |

## What lives where (and why)

Robolectric is the default for UI work: it is fast, it runs on the same `testDebugUnitTest` task as everything else, and
it needs no device. Its limit is that the glass surfaces fall back to the veil path there, so "it looks right" is not a
question it can answer; assertions written against the fallback would be fake coverage, which is why the Robolectric UI
tests pin behaviour and semantics rather than appearance.

That leaves a narrow, deliberate set for `androidTest`: the harness itself and the shared controls whose real rendering
decides whether a tap lands where the user aimed.

- `ComposeDeviceHarnessTest` -- proves the instrument works (theme mount, semantics, touch). Read it first when any other
  device test fails.
- `SegmentedTabRowDeviceTest` -- the app's single shared segmented control, exercised where the real material and real
  input run.
- `PerfBenchmarkTest` -- the on-device performance baseline, results via `adb logcat -s KOIL_PERF`.

## Writing an on-device Compose test

Mount through `hostMiuix` (`app/src/androidTest/java/com/llpop/koil/ui/ComposeDeviceHarness.kt`), never with a bare
`setContent`: it supplies `MiuixTheme` and the root `Scaffold` the miuix popups attach to, so a missing node means the
screen is wrong rather than the harness being incomplete.

```kotlin
@RunWith(AndroidJUnit4::class)
class SomeScreenDeviceTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun theThingTheUserTapsDoesTheThing() {
        rule.hostMiuix { SomeComponent(onConfirm = { confirmed = true }) }
        rule.waitForIdle()

        rule.onNodeWithText("Confirm").performClick()

        rule.runOnIdle { assertTrue(confirmed) }
    }
}
```

- `rule.waitForIdle()` before asserting; the device composes, measures and blurs asynchronously. Use `waitUntil { }` when
  waiting on something that is not a composition change.
- Keep device tests stateless and Koin-free where possible: a screen that needs the real graph also needs a seeded
  database, and that belongs in a smaller composable that can be mounted with plain parameters.
- Only assert what the layer can actually observe. Selection state, for instance, is only assertable if the component
  publishes it to semantics -- check the source, do not assume.

## CI

The PR check has no emulator, so instrumented tests are **compile-gated, not run**: `assembleDebugAndroidTest` builds the
test APK on every PR, which keeps them compiling against current app sources and current test libraries. Running them is
a manual step on a connected device, and the honest place to run them before a release is next to the UI regression pass.

A red `assembleDebugAndroidTest` is a real failure: the test APK not compiling means the on-device suite is already
dead, just silently.

Unit-test coverage is gated, not just reported. After the JVM tests run, `scripts/check_coverage.py` reads the JaCoCo
report and fails the check when line coverage in `domain/logic`, `data/sync` or `data/oil` falls below the floor recorded
in that script. Those three are the packages where behaviour is pure logic and a percentage means something; the rest of
the app is UI, platform plumbing and generated code, where a number would only encourage tests written to satisfy it.
The floors sit just under the measured baseline (95.0 against 95.6 in `domain/logic`, 19.0 against 19.7 and 19.9 in
`data/sync` and `data/oil`), so the gate notices a decline rather than chasing a target. Raising a floor is a deliberate
act after a PR that adds tests; lowering one belongs in the same PR that removes coverage, with the reason in the PR
body. A report that cannot be read -- missing file, unparsable XML, a package or counter that vanished -- fails the check
too, because a gate that passes on broken input is worse than no gate.

## Release checks on a device

None of this is covered on a device, so all of it is run by hand against the release candidate before the tag is
pushed. The CSV import, export and backup codecs do have unit and Robolectric tests, so what is missing here is the
end-to-end path: the system file picker, the real database, and the result snackbar the user actually sees.
Run the instrumented suite on the same pass rather than separately: it needs the same device and the same build.

- Glass and blur render correctly on the home, records and settings screens. Toggle the blur setting and confirm the
  change lands without a restart.
- Narrow the window until it collapses to a single pane while a second-level Settings page is open -- About, General
  settings, or Price adjustment records; those three are the ones tagged as settings-pane routes, and a month detail
  page is a full page and does not migrate. The page must move with the layout, not disappear; widening the window
  must bring it back.
- Rotate the device with the record edit dialog open, then return. The dialog keeps what was typed.
- Export a CSV, import it back, and restore a backup from a file. Record counts and the key fields must match the
  source, and the result snackbar must say what actually happened.
- Database upgrade: install an older same-signature build that uses the same database baseline, add a few records
  (leave one with as many fields blank as the form allows), then install the candidate over it. Record counts and key
  fields must be unchanged. Android refuses a downgrade when the candidate has a lower `versionCode`; use an allowed
  test code or uninstall first when intentionally switching from an unrelated older install. `MigrationTestHelper`
  is not wired while `AppDatabase` remains at schema version `1`; add migration coverage with the first schema change.
