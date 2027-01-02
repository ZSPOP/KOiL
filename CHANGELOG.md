# KOiL CHANGELOG

User-visible changes are staged under `## Unreleased`. The release tooling renames that section when a version tag is cut.

## Unreleased

- A fresh install right after New Year now seeds last year's upstream history against last year's real adjustment windows: the seeding alignment calendar carries the prior-year full window projection, so the rolling-year curve points snap to authoritative window days instead of being stored as the source's lagging raw dates. The home province's prior-year history is no longer dropped just because the live check wrote the current round before seeding ran, and the adjustment-record page opens on the latest policy year present in the library rather than an empty current year.
- Window statistics are counted by the year that owns each window, so the previous year's overview no longer mixes in the next year's early rounds across the year boundary. The active calendar keeps a short prior-year tail only to hold the most recent real round's baseline; annual counts and the legal effective-date whitelist stay year-scoped.
- The forecast estimate falls back to the live single-day reference instead of printing a guessed 10-vs-10 difference when the calendar has no past window on the grid, or when the anchor cannot land on the authoritative window grid. The stale previous-round anchor no longer pins the previous-window date either: only a genuine window day from the current calendar is accepted as the stored prev archive, otherwise the calendar's last past window takes over.
- The persisted window calendar carries a schema version: an older stored calendar (written before this upgrade) is re-projected instead of reused, so an upgrade that lands after New Year no longer keeps a stale one-year-scoped calendar and skips refresh.
- Source freshness on the settings lamp matches the syncer gate: today, the current window's effective day, or the newest settled effective day in the library counts as current, so the two surfaces never disagree on the same source date.
- The home price-library summary now reports the current calendar year: before the first adjustment round of the new year lands, the main block shows an empty current-year state instead of carrying over last year's completed round total. The previous year's full overview stays available on the adjustment-record page's year switcher; a 12-31 window opening on 01-01 still belongs to the previous year on the record basis.
- In that empty current-year state the main block title keeps the year label (e.g. "2027 adjustments") instead of a generic placeholder. A library that already holds records reads "first adjustment round not landed yet" followed by the year's planned window total (e.g. "· 25 rounds a year") whenever a projected calendar exists; an empty library still reads "No adjustments captured yet". The period count and its unit are unchanged, and with no round landed in the year the previous period's up/down badge no longer hangs beside the zero. Long-pressing the block keeps the yearly summary pending instead of reporting a settled zero net change before the first round lands.
- The previous-year window archive holds only that year's window days: the cross-year projection keeps its prior-year tail for the active calendar alone, and the archive storage drops any date that does not belong to its year, so the seeding alignment calendar no longer counts stray windows or seeds last year's opening points onto a wrong year's effective date.
- The records page time filter now runs from shortest to longest: last 3 months, last 6 months, this year, all.
- The diagnostic report records the EIA WPSR incremental table separately from the v2 history channel: its HTTP status, parsed point count, and the release_date both before and after validation, so a missing publish date can be traced to a block, a structure change, or a validation drop instead of staying ambiguous.

## 1.1.5

- Receipt capture now cross-checks what it reads: the printed unit price times the printed volume has to match a third printed number before that pair is trusted, so the volume no longer depends on which side of the ticket the layout was read from. A unit price is no longer offered as the paid amount, and a discount ticket keeps the amount actually paid instead of being replaced by the original total. When the three numbers do not multiply out, the amount still comes from the ticket and is marked as not cross-checked, so an unusual ticket is filled and flagged instead of silently accepted.
- A cluster reading printed on the same row as a gauge scale no longer disappears with it: the `x1000 r/min` and `km/h` marks are removed from the number extraction instead of the whole line being dropped, so `123456 km` beside a tacho scale is still read as the mileage and the scale figure is not.
- The capture page's instruction fades out about two and a half seconds after it appears, so it stops covering the amount column or the mileage digits it sits on top of; both lines stay up long enough to be read once and then leave the frame to the picture, in portrait and landscape alike. Camera stills also reach the recognizer as shot again - a centre crop sized to the preview window used to fire on every 4:3 capture and discard roughly two fifths of the width - and the low-contrast retry keeps more text detail while still averaging away the moire of a photographed screen.
- The price database now judges a source by the adjustment window rather than by the calendar day: a source dated the latest effective date of the current window counts as current, instead of showing as lagging on every day except the one the window opened, and the source lamp on the settings page follows the same rule. The dead ruseo mirror is gone from the fallback chain, the anchor labels and the API notes. A successful EIA save-and-test now repaints the forecast card immediately rather than waiting for the next cycle or a manual refresh.

## 1.1.4

- Updated the Miuix UI library to 0.9.5-rc08. Upstream rebuilt its glass colour-blend shaders (specialised and shared per built-in material, at most three colour layers per pass), which fixes the Vulkan shader failure that could crash the app on Snapdragon 8 Elite / Adreno 830 devices; the same rebuild can move glass blending slightly on other GPUs, which is why the light-mode glass cards were re-checked on a device. Glass dropdowns no longer stick open when tapped twice quickly, closing a stacked dialog no longer hides the keyboard of the dialog underneath it, badges stay circular inside the navigation bar, and the number picker reports its value while the wheel is dragged instead of only after release.

- Record cards now name the province a fill happened in before the station unit price, so two fills of the same grade at similar prices in different provinces no longer look alike; records saved without a province keep the plain line. Both price lines on the card fall back to an ellipsis instead of clipping a digit when the system font size is large, and nothing changes at the default size.
- The forecast card's stranded headline now reads as a prediction (expected unchanged) rather than a settled outcome, and the threshold note under the amount is gone, since the advice chip on the card already says the price is not expected to move.

## 1.1.3

- The capture page now enters and leaves with the same slide transition and edge-swipe back gesture as the other secondary pages instead of appearing instantly over the add page; it is a navigation destination of its own now, so the side rail stays closed while it is open and the system back key leaves it the same way.
- The capture page now takes its field colour from the page background instead of painting itself black, so it follows the light and dark themes like every other page; in light mode the shutter's disc and ring take a light grey tint instead of pure white so the shutter matches the album and torch buttons, the busy spinners, the permission prompt and the candidate chips follow the theme too, and the finder window keeps its own black so a preview that has not drawn a frame yet never shows the page through.
- Glass cards in light mode no longer carry an extra solid white underlay: the library folds its own tints in rc07, so the cards keep their contrast against the page without it, and settings dropdowns now bind to the selected value instead of a position index.
- Followed the library's own rc07 defaults where KOiL had been holding the previous behaviour: glass cards and capsules now honour the system smooth-corner setting, a closing dropdown releases touches the moment its exit animation starts, and the top bar padding and side rail clearance come from the library's constants, so wide screens stay aligned with the rail.
- Updated the Miuix UI library to 0.9.5-rc07. Upstream changed the rounded-corner geometry, the app bar blur band and the bottom bar spacing, so glass corners, the top bar blur and the navigation bar inset look slightly different; the library also fixes glass seams and popup touch handling.

## 1.1.2

- Added capture assist: photograph a printed receipt or the odometer and the volume, amount, grade and mileage are read on the device and offered as editable values, with the receipt's other amounts one tap away and the receipt-then-odometer session filling both at once.
- Gallery import and manual entry remain available, and a receipt dated before today opens the backfill sheet with that date instead of writing today's record.
- The camera permission is requested only by capture assist, and the camera is declared optional so a device without one can still install.
- Fixed the records order for two fill-ups entered on the same day, which followed entry order instead of mileage and could drop the later record's fuel consumption as a false odometer rollback.
- Fixed a rejected field still raising a save failure dialog, which sent the user looking for a storage problem that did not exist.
- Fixed amount and grade candidates needing two taps before the selection stuck, and fixed the empty icon slot in front of an unselected grade candidate.
- Fixed landscape page insets and a squeezed WebDAV button in landscape.
- Release APKs now ship `arm64-v8a` only, because the on-device recognition model travels inside the APK.

## 1.1.1

- Fixed truncated home statistic counts and inconsistent alignment across the statistic, forecast and period cards.
- Fixed forecast trend indicator placement so its base aligns with the reference numeral midline.
- Fixed cloud sync status placement and kept retained local backup copies accessible from the sync action row.

## 1.1.0

- Fixed yearly fuel-price adjustment counts and net changes when early windows had no stored price, with cross-year held-price fallback, offset-date reconciliation and archived yearly window calendars.

## 1.0.0

- Initial release.
