# KOiL Fuel Price Database Mechanics

> Records the complete logic of the KOiL fuel price database so later iterations do not forget it.
> Any mechanic change must update this document, `CHANGELOG.md` and `API_SOURCES.md` (the data-source side) together.
> The authoritative source list and measured samples live in `API_SOURCES.md` at the repository root; this document and the header comments of `OilPriceDbSyncer.kt` / `AppDatabase.kt` index each other.

---

## 1. Data model

Table `koil_prices`, primary key `(province, grade, effectiveDate)`:

| Field | Notes |
|---|---|
| province | Province (31 provinces / municipalities, `OilPriceDbSyncer.PROVINCES`) |
| grade | Fuel grade code: `92` / `95` / `98` / `0` (labels come from the resource layer) |
| effectiveDate | **Effective date = authoritative window day + 1 day** (a window is effective "at 24:00" → really effective at 0:00 the next day) |
| price | CNY/L; **stranded window = held price (the previous window's price)** |
| source | Source URL (abapi / window stranded · held (abapi) / official verification) |
| isVerified | Official verification flag |
| isStranded | 0 = adjustment window, 1 = stranded window (the window day arrived but the price did not change) |

> The table is `koil_prices` with the fields above; the current schema is v1 (database file `KOiL.db`). Any schema change must raise the version and add a Migration; `fallbackToDestructiveMigration` is forbidden.


---

## 2. Anchor chain

An anchor is one known window day. **①②③④ only provide a single anchor date; ⑤ infers the whole current-year window calendar**.

| Level | Source | What is taken | Notes |
|---|---|---|---|
| ① | **xxapi** (v2.xxapi.cn/api/oilPrice) | latest window's effective day − 1 day | **Preferred** (primary of the same-origin pair) |
| ② | **ruseo** (api.ruseo.cn/api/oilprice) | latest window's effective day − 1 day | Same-origin backup to ① (fallback) |
| ③ | **abapi full-year curve** (abapiAnchor) | latest adjustment day (**effective day − 3 days**) | Measured 18/18 matching the NDRC notice |
| ④ | **NDRC notice** | notice title year + month/day = authoritative window day (stranded included) | Scraped page; when the notice format changes the scrape is empty → skipped automatically, the main chain is unaffected |
| ⑤ | **Local inference** (calculateAdjustDates) | the current year's window-day list inferred from the anchor | Pure local computation, works offline |

> **Multi-source consistency is observable**: the anchor hit source (xxapi/ruseo/abapi/ndrc/none) is persisted to `KOiL-price-db-last-anchor-source`; each successful sync writes the composite snapshot `KOiL-price-db-last-sources` ("anchor:xxapi · today's price:abapi"), and the price-database area of the settings page shows "sync sources".

**Supporting caches (not a level, but critical)**:
- An in-memory cache (`cachedAdjustDates`) plus a persisted cache (`settings.priceDbAdjustDates`, comma separated): after a restart the app reuses the window calendar it inferred last time;
- **A cache hit means no empty degradation even when ①-④ all fail** (eliminating fake effective dates); a cache hit still runs the fake-date purge as usual;
- **Cross-year invalidation**: when the first day's year in the memory/persisted cache differs from this year → clear the cache and recompute (rolling automatically onto the new year's calendar, the current-year basis recounted from zero, no need to clear the database);
- **When the anchor is missing**: `getAdjustDates()` returns an empty list → the caller degrades (seedProvince uses abapi's original date); the top-up chain does not seed before the calendar is ready (fake-date discipline, the launch task polls every 30s until it is ready).

---

## 3. Window-calendar inference rules (⑤)

`calculateAdjustDates(anchor, holidaySet, workdaySet)`:

- Anchors follow **"10 workdays ≈ 14 calendar days + holiday shifts"**:
  - **Forward**: from the anchor (if in this year) every +10 workdays until the year's end;
  - **Backward**: from the anchor every −10 workdays back to the year's first adjustment.
- Workday determination: make-up workdays (workdays) count as workdays; weekends that are not make-up days do not; days off (holidays) do not (chinese-days data: days off + make-up workdays).
- Holiday data comes from **chinese-days** (jsDelivr → unpkg → npmmirror, three CDN fallbacks), fetching last year / this year / next year; a missing year falls back to pure workday counting.
- The result is ascending and covers historical and future windows, written to `settings.priceDbAdjustDates` (comma-separated persistence).
- Date normalization `OilPriceDateUtil.normalize`: accepts `yyyy-MM-dd` / `yyyy/MM/dd` / `yyyy年M月d日` / `M月d日` / `M-d`; without a year it infers the current year, and a month earlier than the current month is taken as the next year; unrecognised input returns null.

---

## 4. Seeding flow (seedProvince)

Fetch one province's current-year curve (abapi range=year, measured at roughly 220–222 points covering the past year and including the previous year) and write it:

1. **Idempotent**: skip by the `province|grade|effectiveDate` key when it already exists (re-seeding / top-up never inserts duplicates);
2. **Change-point inserts**: only store points where "the price changed" (adjustment days); effective date = `adjustToWindow(abapiDate) + 1` (a lagging abapi date → merged into the nearest authoritative window day ≤ it, then + 1 day);
3. **Write gate**: `eff > today` is always skipped (no future effective date ever appears in the database);
5. **Stranded top-up**: for every **passed window**, if "window day + 1" has no effective record and there is no change point added this run → insert a stranded record (`isStranded=true`):
   - **Held price** = the last price point in the abapi curve **≤ window day** (no current-year lower bound);
   - **First-window stranding** (e.g. 1-06): no point before that day in the current-year curve → fall back to **the previous year's last adjustment point (last year-end price)**;

**Trigger**: `seedRemainingProvinces` (immediate update / scheduled update tail + launch fallback):
- Each province is fetched independently; a single province failing leaves a gap without blocking others; `seedLock` CAS prevents concurrency; 4-way parallelism with 200ms between groups eases abapi rate limiting;
- **No seeding until the calendar is ready**: `fillRemainingProvincesIfCalendarReady` returns whether it ran, and the launch task retries every 30s (keeping the fake-date discipline).

---

## 5. One-off seeding + continuous incremental model

- **First online seeding**: `initPriceDb` (when the database is empty, seed the default province's whole year; no built-in price snapshot any more); other provinces are completed in the background by `seedRemainingProvinces`;
- Afterwards **never re-seed** (guaranteed by the idempotency key);
- When a new window day arrives → **increment records**: adjustment (inserted by the adjustment check verifyProvince) or stranded (inserted by the stranded top-up);
- **No cross-year clearing**: `purge` deletes only "fake dates inside 1-1 ~ 12-31 of this year", **previous years are always kept**, history accumulates.

---

## 6. Fake-date purge

`purgeIllegalEffectiveDates(dates)`:

- The allowlist = every window day of the current-year calendar plus 1 day;
- **Deletes only**: records whose effective date is "inside this year 1-1 ~ 12-31" **and** not in the allowlist (e.g. 09-27 seeded by a degraded path);
- **Never touches previous years.**
- Call sites: when `getAdjustDates` infers successfully, **on a cache hit**, and when the settings page opens / refreshes its state (`purgeIllegalEffectiveDatesIfReady`).

---

## 7. Statistics basis

| Display item | Basis |
|---|---|
| **Adjustments N** (database card on the settings page) | the number of **window days that already happened this year (stranded included)** in the window calendar = `adjustDates.count { it < today }` |
| **Records N** | all records in the database (change points + stranded windows, `COUNT(*)`) |
| **Up/down counts** (records page summary) | among records with `isStranded=false`, the counts with diff>0.001 / diff<-0.001 (the first record counts once a predecessor exists, e.g. 01-21 counts as an up after 1-06 landed) |
| **Stranded count** (records page summary) | `records.count { it.isStranded }` |
| **Net change / cumulative up / down amounts** | only the diff sum of non-stranded adjustments |
| **Gap hint** | a province whose covered windows < threshold, or with a stranded gap → a red warning bar (prompting a top-up) |


---

## 8. Price-adjustment record page display basis (PriceAdjustRecordScreen / ViewModel)

- Data source: `observeByProvinceGrade` queries the database (ascending), **including stranded records directly** (no completion at the display layer);
- **Date display**: adjustment records = effective date (e.g. 10-16); **stranded records = window day (effective date − 1 day, e.g. 10-15)** (consistent with the database card's "adjustment day");
- **Stranded row**: grey date/price/label + a grey "stranded" chip + a trailing "held at the 09-25 price";
- **First-window stranding** (keptFrom=null): the trailing text shows "held at last year's price";
- **Trend chart**: the price series includes stranded records (same price → a horizontal line), steps are correct; above 60 points it samples evenly;
- **Province switching**: horizontal chips plus left/right arrows.

---

## 9. Adjustment detection / update mechanism

`checkAndUpdate(force)` (8-hour throttle + automatic-update switch + concurrency CAS):

2. **Only sources with "data date == today" take part in today's verification**: a lagging primary is skipped (the window archive still applies, no fake adjustment record);
3. **Stranded decision**: the sampled price differs from the newest price in the database by < `STRANDED_EPSILON` (0.005):
   - **No stranded verdict on the window day itself**: if today is a window day, an unchanged daytime price only returns "the price takes effect after 24:00", without writing `lastWindowChecked=today`;
   - **The stranded verdict is only recorded "the day after the window day"**: repeated checks on non-window days do not roll the version number (otherwise V rolls onto the check date);
   - Otherwise it returns "not a window day, held normally".
4. **Change detection → incremental write**: verification only for the default province (`verifyProvince`):
   - Effective date = merged window day + 1; when the window calendar is not ready → skip this increment;
   - **Write gate**: only write when `eff == today` (the real effective day) — price jitter on non-window days (source rounding) no longer writes a fake change point at "the previous window's effective date"; real adjustments are written naturally by the next day's verification / seeding;
   - A single source having a price is enough to write (a real adjustment necessarily changes the price; same-price non-stranded fake points are cleaned by purge).
5. **Window rolling archive**: the `nextAdjustment` interface text → falls back to the next future window in the locally inferred calendar; an old next that has passed → promoted to prev; an expired forecast is archived directly as prev (so the first sync is not permanently missing prev).
6. **Failures do not lock 8h**: a failure does not write `lastCheckAt` — if failures also stamped the throttle, one transient failure would lock automatic detection for 8 hours; after a failure the timestamp stays as it was, and the next launch / periodic Worker retries at once.
7. **Scheduled update**: about every 8 hours (OilPriceSyncWorker); a notification switch controls pushing (silent when unauthorised).
8. **Launch fallback**: nationwide top-up (30s polling until the calendar is ready) + fake-date purge.

### Price notifications

`notifyPriceChanges(context)` (controlled by the `pricePush` switch):

| Notification | Trigger | ID |
|---|---|---|
| **Adjustment effective** | the latest effective day of the default province + grade changes, **and the price really changed** (prev==null or prev.price != newest.price — a stranded held price no longer mis-sends "adjusted to the same price"); the first enable anchors silently without disturbing | default |
| **Day-before reminder** | the next unexpired window == tomorrow (idempotent de-dup `KOiL-price-last-window-reminded`) | 1002 |
| **Window-day reminder** | today == the window day → "effective tonight at 24:00" (idempotent de-dup `KOiL-price-last-window-day-reminded`); trigger = a one-off Worker (precise scheduling at 00:05 on the window day via `scheduleWindowDayReminder`, REPLACE policy) + launch/8h periodic fallback | 1003 (independent) |

---

## 10. Forecast magnitude


- **Primary EIA** (official Brent spot RBRTE, free key configurable, `eiaEnabled` switch + `eiaApiKey`):
  - **Two publication paths**: the v2 API (`api.eia.gov/v2/petroleum/pri/spt`, full history) and the WPSR price-table JSON (`www.eia.gov/petroleum/prices/data/12_series/D/PET_PRI_SPT_S1_D.json`, key-free, last 6 trading days). Both are series `RBRTE` and both in USD/bbl, **with no basis difference**, but v2 measures about 3 days behind WPSR (2026-11-10: v2 stuck at 11-03, WPSR already at 11-06). The handling is to merge by date taking the newer value; the increment only overwrites the days it carries and **never rewrites v2's whole history** — when EIA revises old values, backtests (reading fixed data) and production would quietly diverge. A failed incremental request falls back silently to pure v2: the feature does not break, the data is just a few days older. Before the top-up this round's magnitude was -464 CNY/ton, after it -846 CNY/ton (the difference is 11-04's single-day drop of 15.19 USD);
  - **Baseline day** = the effective date of the newest **non-stranded adjustment** in the database (a stranded round does not reset the baseline — the official rule keeps the baseline anchored to the last real adjustment);
  - **Baseline-day snapping**: the effective date = window day + 1 day, and the abapi anchor is written as "effective day − 3 days", so the effective date is snapped to "the nearest window day within ±3 days" before taking the baseline — using the effective date shifted by one day leaves errors (24 of 30 measured windows have an effective date that is itself an EIA trading day, mean amount error 26.0, max 109.7 CNY/ton), and hard-subtracting 1 day still skews abapi records;
  - **Baseline average** = the EIA trading-day average over the previous window span (previous window day, baseline window day] — **taken by span, not "the previous 10 trading days"**: spans crossing National Day / Spring Festival have 11–15 trading days, and fixing the lookback drops the head of the span and shifts the baseline toward the tail (measured max error 90.3 CNY/ton for holiday-crossing windows). When the grid has no earlier window it falls back to "the previous 10 trading days";
  - **Current-window average** = the EIA trading-day average over (previous window day, today], **taking only trading days inside the window, never backfilling from the previous window** (backfilling mixes in the previous window's trend and dilutes the magnitude toward 0; one measured window had only 2 days inside it, and mixing in 8 old days diluted the magnitude to -91.5 CNY/ton (old coefficient basis), versus -678.6 CNY/ton using only the two days inside);
  - **Domestic holiday rule**: EIA keeps trading on Chinese days off → **counted** (the official figure is the average over the whole pricing-cycle span, not over "the days China works"); EIA market-closed days have no price → excluded from the average, **never forward-filled** (repeating a closing price artificially flattens volatility, exactly the error this fix exists to remove);
  - **Magnitude** = (current-window average − baseline average) × 7.33 barrels/ton × FX(CNY/USD), **passthrough coefficient k = 1** (no fitting, no rolling, no segmentation). The old implementation was "change rate × 56.5 CNY/ton", and 56.5 was only a snapshot of (Brent 108 USD, FX 7.14): `56.5 = 0.01 × 7.33 × 7.14 × 108` — freezing FX and the oil price into one snapshot makes it systematically wrong as soon as the price level drifts (the implied coefficient measured between 23.4 and 69.5, mean difference from the unit-conversion basis 74.9, max 362.4 CNY/ton);
  - **FX fetched at runtime** (`KOiLUsdCnyRateRepository`, ECB daily rates averaged over the month's workdays): the old static monthly table (`UsdCnyMonthly.RATES`, 35 months from 2023-12) was deleted — it only updated on release, so an app not updated for three months would map every month after 2026-12 back to 2026-11's 6.6676, with the error growing linearly with the age of the build. The primary is ECB SDMX (`data-api.ecb.europa.eu`, one request returning both the `USD/EUR` and `CNY/EUR` series, **divided day by day** into USD/CNY and then averaged, never averaging first and dividing after); the backup is the official ECB `eurofxref-daily.xml` (only the latest trading day, useless for historical months); the third path is fawazahmed0/currency-api (a different institution, used only when the first two fail); then the cache (always usable, marked stale after 90 days). Cache first, never blocking the first screen; only a fresh install without a cache waits synchronously (15s cap); when the target month has fewer than 3 workday samples it falls back to the previous complete month. **Frankfurter is banned**: v1 response headers carry `deprecation` (flagged deprecated since 2026-05-18), and v2 is not on the ECB fixing basis (on days ECB does not fix and on weekends it returns dates and values that do not exist in the ECB series, which would make `dataThrough` an invented date and incomparable with backtests). The backtest reads `docs/KOiL-fx-usdcny-daily-2023-12_2026-11.csv` (raw ECB SDMX daily data, 749 rows) and aggregates the monthly averages itself — 2026-11 aggregates to 6.667572, matching the old static table's 6.6676 digit for digit;
  - **Why k is not fitted**: a least-squares fit over 25 announced rounds gives k = 0.978 ≈ 1, median 1.167 — using the median pushes the MAE back up from 153.0 to 176.2; the regulated rounds (04-07, 09-11, 09-24, 10-29) are administrative price suppression, **one-directional** (4 of 15 up-rounds were suppressed, 0 of 8 down-rounds were supported) and their magnitudes (435–830) fully overlap the unregulated 75–1160, **so there is neither a threshold nor a coefficient to fit**; the only honest answer is to admit that portion of the bias;
  - **Backtest basis (acceptance on 22 rounds, excluding the unexplained 04-21)**: 22 rounds give MAE 133.5 / P90 265.8 / direction 86.4% (gates ≤155 / ≤300 / ≥80%, passed); including 04-21, 23 rounds give MAE 153.0 / P90 300.4 / direction 82.6%, where 04-21 is a separately unexplained item (notice −555 vs mechanism +0.5 CNY/ton), so by the final decision it is "unexplained, not counted in the gates" and 300.4 is only disclosed for transparency without changing the gates; the same 23-round basis before the change was MAE 194.2 / P90 504.0;
  - **Side bias (known, unfixed)**: after excluding the regulated rounds, up-rounds average −120.7 over 11 rounds and down-rounds average +124.1 over 8; excluding 04-21 as well, the 7 down-rounds average +58.9, median +73.7, 5/7 positive → the down side carries a "underestimated by about 60–75 CNY/ton" non-monotonic bias that no single coefficient can fix, so it is kept as a known error;
  - Missing baseline (no non-stranded adjustment in the database) → falls back to "this window vs last window" period-over-period (direction reference only); window calendar not ready → falls back to a hard "last 10 vs previous 10" split.
  - **Sample days**: the number of trading days counted in this window grows from 1 to 10 as the window progresses, and the UI always states "N trading days counted" — **never /10**: the number of EIA trading days and domestic workdays are naturally unequal (11 of 30 windows ≠ 10), and hardcoding /10 would make users think data is missing. The magnitude converges as the sample grows, and without the label a small-sample estimate would be misread as a full-window conclusion.
  - **Stranding threshold**: |magnitude| < 50 CNY/ton → the official round makes **no adjustment** (the unadjusted amount is rolled into the next one or offset), and the UI says "mechanism forecast: stranded (magnitude about X CNY/ton)" with **no** CNY/litre conversion shown (<50 CNY/ton converts to less than 0.04 CNY/litre, which usually rounds to 0.00). Without a separate branch it would show "expected down about 0 CNY/ton" or "expected up about 47 CNY/ton", and the user would expect an adjustment while the notice says "no change". The decision is extracted into the pure function `forecastDirection()` with unit tests, and the boundary is strictly less than (exactly 50 counts as an adjustment);
- **Degrade to / choose Tencent directly** (qt.gtimg.cn Brent futures live, key-free): single-day ΔP × 7.33 barrels/ton × FX → CNY/ton (a rough estimate, labelled "single-day reference" in the UI, never passed off as a window magnitude);
- **Any source failing → an `EstimateOutcome` with a reason**: only FX unavailable → `FxUnavailable` (the UI shows "fetching the FX rate, cannot estimate yet" and produces a number automatically once the snapshot arrives); Tencent down as well or other reasons → `Unavailable` (the UI shows no empty-state copy). Neither ever reports a fake value;
- **Data-through label**: the EIA path returns `dataDate` (the last trading day used), and the UI labels it "through MM-dd". After merging the WPSR increment it is usually 0–3 trading days behind today; if the upstream skips a whole batch it lags more — then "N trading days counted" shrinks in step, the two numbers always agree, and no separate "data delay" notice is needed.
- **Source publication date**: the incremental path's top-level `release_date` is surfaced too, written as "through 11-06 · source published 11-09". The two numbers are separate because their dimensions differ: the former is "which day the data reaches", the latter "which day the authority published it", measured 3 days apart. Giving only the former, users take the source's rhythm for "the app is broken"; giving only the latter, users do not know where the data actually reaches. Three invariants: `release_date` is formatted `M/d/yyyy` (no zero padding, measured `11/9/2026`); it is omitted when not a single price point was parsed (a publication date has nothing to refer to); it is omitted when it is earlier than the data's last day (publication cannot precede the data day, so if that appears the field semantics changed, and showing it as-is would state the unknown as a concrete date). It is `null` when the increment fails, and the UI hides that whole block.

---

## 11. Database and schema boundaries

- Database file `KOiL.db`, current schema v1, tables created from the current entities on install; any later entity/index change must raise the version and add a Migration;
- No existing data file is adopted; there is no migration code and no version rollback path;
- `fallbackToDestructiveMigration` is forbidden (a clearing upgrade loses data);
- WAL mode (bulk writes do not block queries); the schema is exported to `app/schemas/<version>/` as the current structure baseline.

---

## 12. Notification-permission memory

- New DataStore key `KOiL-notification-permission-requested`;
- MainActivity requests the notification permission **once, on a fresh install only**, and records the flag whether allowed or denied; after a denial it does not repeat an ineffective request on every launch (Android 13+ silently refuses to prompt after a denial);
- The push switch on the settings page: tapping it while unauthorised → opens the system notification settings; the switch refreshes automatically on return to the app.

---

## 13. Known boundaries and dependencies

| Item | Notes |
|---|---|
| **Unofficial sources** | abapi/ruseo/xxapi are all third-party, and prices and dates may lag or differ slightly by 1–3 days — **the database logic is closed; the remaining uncertainty is the sources** (today's price trusts only updateDate==today and skips verification when it lags) |
| Extreme anchor degradation | ①-④ all failing with no cache → empty degradation (seedProvince uses abapi's original date); ⑤ works offline, so a missing anchor is very unlikely; the launch top-up polls every 30s waiting for the calendar |
| abapi only provides the current year | the first-window stranded held price cannot be taken → that record is skipped (kept as is, no wrong price) |
| Per-province missing windows | abapi occasionally misses a province/window → the gap red bar prompts a top-up |
| Fresh install offline | empty database; seeding resumes automatically on launch / immediate update once online |
| Cross-year review | history is kept in the database, but the records page has no per-year dimension yet (optional before 2027) |
| EIA quota | about 1000 calls/day on the free key; failures degrade to Tencent automatically |

---

## Appendix: core DataStore keys (`KOiL_settings`)

| Key | Type | Purpose |
|---|---|---|
| `KOiL-price-db-adjust-dates` | String | authoritative window calendar (comma separated, persisted cache) |
| `KOiL-price-db-last-window-checked` | String | latest verified window (basis of version V) |
| `KOiL-price-db-last-check-at` | Long | last check timestamp (8h throttle; not written on failure) |
| `KOiL-price-db-last-update-date` / `-init-at` / `-cache` | — | database-card status display |
| `KOiL-price-db-last-anchor-source` / `-last-sources` | String | multi-source consistency display |
| `KOiL-price-db-auto-update` | Boolean | automatic-update switch |
| `KOiL-price-last-notified-date` / `-last-window-reminded` / `-last-window-day-reminded` | String | notification idempotent de-duplication |
| `KOiL-eia-api-key` / `-eia-enabled` | — | EIA crude estimation configuration |
| `KOiL-notification-permission-requested` | Boolean | the notification permission has been requested |
| `KOiL-record-seeded` | Boolean | one-off seed flag |
