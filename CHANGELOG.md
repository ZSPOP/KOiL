# KOiL CHANGELOG

User-visible changes are staged under `## Unreleased`. The release tooling renames that section when a version tag is cut.

## Unreleased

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
