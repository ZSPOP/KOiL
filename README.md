<div align="center">

<img src="KOiL-logo-vector.svg" width="112" alt="KOiL" />

# KOiL

**Fuel records · price adjustments**

[![Build](https://github.com/ZSPOP/KOiL/actions/workflows/android-build.yml/badge.svg?branch=main)](https://github.com/ZSPOP/KOiL/actions/workflows/android-build.yml)
[![Release](https://img.shields.io/github/v/release/ZSPOP/KOiL?label=release&sort=semver)](https://github.com/ZSPOP/KOiL/releases)
![Android](https://img.shields.io/badge/Android-13%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.5.0-7F52FF?logo=kotlin&logoColor=white)
![License](https://img.shields.io/github/license/ZSPOP/KOiL)

</div>

KOiL is a local-first Android bookkeeping app: it records the amount, volume, unit price and mileage of every fill-up and derives fuel consumption and cost per kilometre; it also maintains a historical adjustment database for all 31 provincial-level regions and every fuel grade, tracking retail fuel price-adjustment windows.

Data lives only on the device by default. When you need several devices you can point it at your own WebDAV (Jianguoyun and the like), with no third-party cloud service involved.

## Download

- **GitHub**: pick the latest entry under [Releases](https://github.com/ZSPOP/KOiL/releases) and download `KOiL-Vx.y.z-vcN-release.apk`
- **Gitee mirror** (faster in mainland China): [gitee.com/ZSPOP/KOiL/releases](https://gitee.com/ZSPOP/KOiL/releases)

Requires Android 13 (API 33) or above; the package is about 8 MB. A same-signature build can install over the old one, but the system does not allow a downgrade install.

In-app "Settings → About → Check for updates" compares against the latest version automatically; you can also download the new build and install it over the old one.

## Features

### Bookkeeping

- Add, edit and backfill; validated by date and mileage to reduce duplicate entry
- Once the province and fuel grade are set, that day's unit price is filled in automatically, and can also be typed
- Fuel consumption and cost per kilometre are derived automatically, with month-over-month and trend statistics
- The overview summarises by month, and the detail page shows unit-price and volume trends
- The home page's "this month's fuel cost / last month's fuel cost" pair is tappable and opens that month's detail: each record with its month-over-month change, date chain and the mean of the last 5 valid consumption figures

### Fuel prices and adjustment windows

- A historical adjustment database for 31 provincial-level regions × every fuel grade, with one-tap updates and incremental seeding
- An adjustment-window calendar with reminders
- Crude estimation uses EIA Brent spot as the primary and degrades automatically to Tencent futures

### Home screen and shortcuts

- Long-press the app icon's "Record one" to jump straight to the add page
- Home screen widget: this month's amount paid, the 92# reference price and a "Record one" entry, refreshed as records change
  (on HyperOS add it under "Android widgets"; unreviewed third-party cards never appear under "MIUI widgets")

### Data export

- **CSV**: export and import for fuel records and price history
- **JSON**: full backup and restore, carrying a backup version so it can be restored across versions
- **WebDAV sync**: automatic backup, restore and conflict merging, with tombstone deletions, conditional requests and 412 retries

### Experience

- Dark / light themes
- Simplified Chinese / Traditional Chinese / English
- The overview and the price detail switch time range / fuel grade by swiping horizontally in the content area; swiping left moves to the next setting
- The four import-preview tabs can be switched three ways — tapping, dragging the tab strip, dragging the list below — with the highlight following live
- Crash logs are kept locally (at most 10, exportable)
- In-app update check

## First run

1. **Choose province and fuel grade**: selected when adding the first record; on first launch the app asks whether to enable automatic province detection, and the default province can be changed later in settings
2. **Record the first fill-up**: enter date, amount, volume and mileage; the unit price is filled in from the province, fuel grade and date
3. **Optional setup**: update the fuel price database, enable adjustment reminders and the monthly fuel-cost report; fill in WebDAV credentials when you need several devices

## Permissions, network and data

| Item | Purpose | Notes |
|---|---|---|
| Coarse location | recommend the province you are in | only `ACCESS_COARSE_LOCATION` is requested; it may be denied, and then the province is chosen manually |
| Notifications | adjustment-window reminders and the monthly fuel-cost report on the 1st | governed by the master "system notifications" switch |
| Network · fuel price sources | fetch public quotes | EIA Brent spot, degrading to Tencent futures on failure |
| Network · GitHub | check for updates | reads Release metadata |
| Network · WebDAV | optional cloud sync | connects only to the server you enter |

- Records, settings and crash logs are stored only on the device by default; there is no analytics, advertising or push SDK
- Uninstalling deletes local data; backups in the cloud are managed by your own WebDAV account
- Location is used only to recommend a province and never logs a track

### Data disclaimer

Fuel prices, adjustment windows and crude estimates are for reference only and are not refuelling advice. Actual prices follow the station's posted price and the NDRC notice.

## Tech stack

| Layer | Choice |
|---|---|
| Language | Kotlin 2.5.0 |
| UI | Jetpack Compose 1.13.1 + Miuix 0.9.5-rc06 |
| Architecture | single-module MVVM + Repository, Koin 4.2.2 |
| Local storage | Room 2.8.5 + DataStore |
| Network | Ktor 3.6.2 |
| Build | AGP 9.5.3 / Gradle 9.9.3 / JDK 21 |
| Platform | minSdk 33 (Android 13) / targetSdk 37 |

## Building from source

JDK 21, Android SDK Platform 37 and Build-Tools 37.0.0 are required; set the SDK path in `local.properties`:

```properties
sdk.dir=/path/to/android-sdk
```

```bash
export JAVA_HOME=/path/to/jdk21
./gradlew :app:assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

The debug package is `com.llpop.koil.debug` and can coexist with the release build. Before submitting, run:

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
```

Releases, version numbers and signing are covered in [docs/release-and-versioning.md](docs/release-and-versioning.md).

## Project structure

```
app/src/main/java/com/llpop/koil
├── data/       Room, DataStore, price sources, WebDAV, update check
├── domain/     record derivation and business rules
├── ui/         Compose pages, components and theme
├── di/         Koin dependency injection
└── util/       shared utilities
```

The Room schema is exported to `app/schemas/` with the current baseline `1`; a table change must raise the version and add a Migration.

## FAQ

**Why does the price in the app differ from the station's posted price?**
The prices come from the historical adjustment database and crude estimation, for trend reference; the actual transaction price is the station's.

**Why does WebDAV report the password as unusable after switching devices?**
The app password is encrypted on the device and the key does not travel with the backup, so simply enter it again.

**Will sync overwrite new records?**
Records merge on the unique date-and-mileage key and deletions travel as tombstones; conflicts and retries are covered in the cloud-sync design document.

**Why request only coarse location?**
Recommending a province needs no precise position, coarse precision is enough and saves battery.

**Will data be lost after an upgrade?**
A normal overwrite install leaves data alone. Only uninstalling and reinstalling clears local data, so export a JSON backup before switching devices or reinstalling.

## Development notes

**Why will a locally built package not install, or block the release build?**
A local package whose `versionCode` is below the installed version is refused by the system; jumping too high blocks later CI release builds. The rules are in the release document.

## Documents

- [CHANGELOG.md](CHANGELOG.md) — version change log
- [API_SOURCES.md](API_SOURCES.md) — fuel price data sources and endpoints
- [docs/fuel-price-database.md](docs/fuel-price-database.md) — price database sync, window calendar and degradation behaviour
- [docs/cloud-sync-design.md](docs/cloud-sync-design.md) — WebDAV backup/restore and conflict-merge basis
- [docs/release-and-versioning.md](docs/release-and-versioning.md) — release process, version numbers and signing

## Contributing

For bugs, suggestions or new features please [open an issue](https://github.com/ZSPOP/KOiL/issues/new). Run the unit tests and Lint once before opening a PR, and state the motivation for the change.

## License

[MIT](LICENSE) © 2026 ZSPOP
