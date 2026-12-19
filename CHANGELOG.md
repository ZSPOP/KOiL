# KOiL CHANGELOG

User-visible changes, one section per release.

## 1.0.0

First public release.

- Fuel log: add, edit and backfill records by date and mileage, with the unit
  price filled in from province, fuel grade and date
- Derived metrics: fuel consumption and cost per kilometre, with month-over-month
  and trend statistics
- Overview by month, and a detail page with unit-price and volume trends plus the
  mean of the last five valid consumption figures
- Fuel price database: 31 provincial-level regions x every fuel grade, with
  one-tap updates and incremental seeding
- Adjustment windows: calendar with reminders, and crude estimation from EIA
  Brent spot degrading to Tencent futures
- Home screen widget: this month's fuel cost, the 92# price and a "Log" button;
  the long-press launcher shortcut "Log fill-up" jumps straight to the add page
- CSV export/import, JSON full backup with versioned restore, and WebDAV sync
  with tombstone-based conflict merging
- Light and dark themes; Simplified Chinese, Traditional Chinese and English
- In-app update check and local crash logs (at most 10, exportable)
