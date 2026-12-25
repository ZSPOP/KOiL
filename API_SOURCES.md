# KOiL Fuel Price Database · API Data Sources

> Last updated: 2026-11-13 | Maintainer: Doubao Agent (this file must be updated whenever the network layer or a source changes)
> Convention: data sources are never shown on the app's settings page; this file plus the code comments are the only authoritative record.

## 1. Sources currently in use (6: 4 price/calendar sources + 1 crude fallback + 1 FX source — do not add or remove casually)

| # | Role | Domain | Endpoint | Method | Fields provided | Key-free |
|---|---|---|---|---|---|---|
| 1 | **Primary (price curve)** | youjia.abapi.cn (Abapi) | `/api/chart-data.php?province=<URL-encoded province>&range=year` | GET | Historical price curve: `dates[]` + `p92[]/p95[]/p98[]/p0[]` (CNY/litre), latest price; **`range=year` measured at roughly 220–222 points over the past year** (without the parameter it is only the last 30 days); ⚠️ **curve dates lag the real adjustment day by about 3 days** (effective 9-24, price changes on 9-27) | ✅ |
| 2 | **Live price (today's price) + anchor window day** | v2.xxapi.cn (Youxin API) → api.ruseo.cn (Ruseo API), same-origin mutual backup | `/api/oilPrice` (xxapi) `/api/oilprice` (ruseo) | GET | Today's price for 31 provinces × 89/92/95/98/0 **plus this round's change** (xxapi field `n92Change`, ruseo `gasoline_92_chg`); `date` (the latest window's effective day) − 1 = the real window day (stranded windows included). **Today's price is verified with this source** (see "2026-11-13 measurement" below) | ✅ |
| 3 | **Holiday source** | cdn.jsdelivr.net (npm package `chinese-days`) | `/npm/chinese-days/dist/years/{year}.json` | GET | **Current-year holidays + make-up workdays**: `{"holidays":{date:info}, "workdays":{date:info}, "inLieuDays":{...}}`; holidays = days off, workdays = make-up days (weekend working days count as workdays); jsDelivr CDN + npm distribution, a GitHub Action scrapes the State Council notices → stable, long maintained, key-free. Valid online responses are cached per year in app-internal storage; when all remote sources fail or time out, the raw cache is used, and a corrupt cache is treated as a miss | ✅ |
| 4 | **Crude oil price** | api.eia.gov (US EIA official) + the WPSR price table on www.eia.gov (same official data, a second publication path) | ①`v2/petroleum/pri/spt/data/?frequency=daily&facets[series][]=RBRTE...&api_key=<registered key>` (history) ②`petroleum/prices/data/12_series/D/PET_PRI_SPT_S1_D.json` (last 6 trading days, key-free) | GET | Brent daily settlement (RBRTE) history; window average vs baseline average × 7.33 barrels/ton × runtime FX rate (see #6) → CNY/ton. **① and ② are the same series with the same unit, but ② is about 3 days ahead of ①**, merged by date taking the newer value | ⚠️ ① needs a free registered key (changeable on the settings page; a built-in free key is the default, see `AppSettings.DEFAULT_EIA_API_KEY`, visible in the public repo, and quota exhaustion degrades to Tencent automatically); ② is key-free, and a parse failure silently falls back to ① |
| 5 | **Crude fallback** | qt.gtimg.cn (Tencent Finance) | `/q=hf_OIL` (needs Referer `https://gu.qq.com/` + UA) | GET | Brent live price / previous close → today's change → CNY/ton (rough estimate) | ✅ |
| 6 | **USD/CNY FX** | data-api.ecb.europa.eu (ECB official SDMX) → www.ecb.europa.eu (official XML, backup) → latest.currency-api.pages.dev (third path) | ①`/service/data/EXR/D.USD+CNY.EUR.SP00.A?startPeriod=&endPeriod=&format=csvdata` ②`/stats/eurofxref/eurofxref-daily.xml` ③`/v1/currencies/usd.json` | GET | USD/CNY month-to-date weekday average: ① returns both the `USD/EUR` and `CNY/EUR` series, **divided day by day** to get USD/CNY and then averaged (dividing the averages first is wrong); ② only gives 29 currencies for **the latest trading day**, useless for historical months and "month-end points"; ③ an aggregator, taking only `usd.cny` and trusting only the `date` in the response body (the jsDelivr channel lags a day, so the Pages channel is always used) | ✅ all key-free |

### ⚠️ Source roles (fixed after the 2026-11-13 incident — never mixed up)

| Purpose | Which source | Why |
|---|---|---|
| **Today's price / verification** | xxapi (ruseo as backup) | Gives the new price plus `change` on the day itself; 31 provinces in one response |
| **Historical curve / seeding** | youjia `range=year` | The only source with a one-year curve; its delay is absorbed by "window merge + effective date +1" and does not affect historical correctness |

**2026-11-13 measurement** (officially from 11-12 24:00, petrol down 645 CNY/ton, diesel down 625 CNY/ton, effective 11-13):

| Source | date | Guangdong 92# | change | Conclusion |
|---|---|---|---|---|
| youjia `chart-data.php` | 2026-11-13 | **8.91** | field absent | Date already advanced to today, price still the previous round → **date filled, price not** |
| youjia web page `/province/广东` | 2026-11-13 | 8.91 / 9.65 / 8.60 | — | Same origin as the API, same stale data, **not an endpoint-path problem** |
| xxapi `/api/oilPrice` | 2026-11-13 | **8.39** | **-0.52** | Updated; Beijing 8.37, Shanghai 8.33, Tibet 9.24 (all -0.51~-0.52) |
| ruseo `/api/oilprice` | 2026-11-13 | 8.39 | -0.52 | Same-origin mirror |

Consequence (before the fix): `OilPriceDbSyncer` only accepted `updateDate == today` → took youjia's 8.91 → identical to the 8.91 in the database → judged "no change" → window day + 1 → **judged stranded and persisted**; when filling stranded windows `OilPriceSeeder` also wrote a held-price record "11-13 stranded 8.91". The official price really dropped, and the user saw "stranded today + old price".

After the fix:
- Today's price comes from xxapi and `change` decides directly: only `|change| ≈ 0` is stranded, otherwise the adjustment is stored (the effective date still goes through the window merge + 1, hitting the same idempotency key `province|grade|effectiveDate` as youjia's later backfill)
- With only youjia available (all live sources down) `change` is null → **no stranded verdict is drawn**, and it reports "the source price did not change, so stranding cannot be confirmed"
- `OilPriceSeeder`'s threshold for filling stranded windows becomes "window day +1 < today": no filling on the effective day itself, so "the source has not updated yet" is not written down as stranded

> **Excluded FX source**: Frankfurter (`api.frankfurter.dev`) — v1 sends `deprecation: @1779103800` in the response headers (flagged deprecated since 2026-05-18, still not shut down), and its v2 successor **is not on the ECB fixing basis**: it produces a value on days ECB does not fix, and invents values for Saturdays where ECB has no data (measured: `v2/rates?base=USD&quotes=CNY` returns 6.6666 for 2026-11-10 and 6.6642 for 2026-11-07). Using it would make `dataThrough` a date that does not exist and make production and backtest bases incomparable, so it is **forbidden** (do not "helpfully upgrade" to v2 in a later version). Also: the CFETS RMB central parity (`chinamoney.com.cn`) sits behind an openresty WAF — GET / POST / with cookies all return 403, so it cannot be automated.


```json
// 2026-10-26 measured anonymous response: {"code":4030,"msg":"未携带 API Key，匿名试用次数已用完。请在请求里带上自己的 Key","data":{"limit_daily":5,"used":63,"need_key":1}}
// The dedicated forecast endpoint /api/oil-price-forecast is paid on the same origin and is not integrated.

// Primary youjia.abapi.cn GET /api/chart-data.php?province=广东&range=year
// Returns { "dates": [...], "p92": [...], "p95": [...], "p98": [...], "p0": [...],
//           "history": [{ "date": "yyyy-MM-dd", "c92": signed CNY/L change, "c95": ..., "c98": ..., "c0": ... }] }
// The c* value belongs to the same lagging source date; subtract it from that point's price only to recover the held price before the first observed adjustment.

// Anchor source xxapi GET https://v2.xxapi.cn/api/oilPrice → { "code":0, "data":[{ "regionName":"广东", "date":"2026-10-16", "n92":8.63, ... }] }
// Anchor source ruseo GET https://api.ruseo.cn/api/oilprice → { "code":0, "data":{ "list":[{ "region":"广东", "date":"2026-10-16", "gasoline_92":8.63, ... }] } }

// EIA crude GET https://api.eia.gov/v2/petroleum/pri/spt/data/?frequency=daily&data[0]=value&facets[series][]=RBRTE&sort[0][column]=period&sort[0][direction]=desc&length=30&api_key=<Key>
// Returns { "response": { "total": 10003, "data": [{ "period": "2026-10-20", "value": 115.22, ... }] } }

// EIA incremental GET https://www.eia.gov/petroleum/prices/data/12_series/D/PET_PRI_SPT_S1_D.json (no key needed)
// Returns { "release_date": "11/9/2026", "next_release_date": "11/10/2026",
//        "thead": ["11/06/26", ...], "tbody": [{ "section": "Crude Oil", "data": { "RBRTE": ["indent_0", "Brent - Europe", "1987 - 2026", "97.83", ...] } }] }
// Same series (RBRTE) and same unit (USD/bbl) as the previous one, but v2 lags it by about 3 days; only the last 6 trading days are taken, overwritten by date
// `release_date` is "the date the source published this batch" (M/d/yyyy, no zero padding), not "the date the data runs through" —
// measured: published 11-09, data only through 11-06. The app surfaces it in the UI as "through 11-06 · source published 11-09"

// Tencent fallback GET https://qt.gtimg.cn/q=hf_OIL (Header Referer: https://gu.qq.com/)
// Returns v_hf_OIL="110.45,-1.12,...,111.70,...,2026-10-26,布伦特原油" (index0 = live price, index7 = previous close)
```

## 2. Field dependencies (who provides what → where it is stored)

| App capability | Data source | Local storage (DataStore key) |
|---|---|---|
| Today's fuel price (four grades) | **abapi single source** | Room `KOiL_record` |
| Price history / trend (↑3.9%) | Primary curve + in-database window comparison | Room (seed + sync rolling archive) |
| **Forecast magnitude (mechanism estimate: expected up about 270 CNY/ton)** | **EIA crude estimate** (window average vs baseline average × 7.33 barrels/ton × monthly FX rate → CNY/litre); on EIA failure it degrades to Tencent's daily ΔP; the UI labels the source as "mechanism estimate" / "single-day reference" and always adds "actual may differ due to regulation and estimation, refer to the NDRC notice" | None (computed on the fly, never persisted) |
| Latest passed window W1 / version Vxxx | prev archive → next − 14 inference → lastWindowChecked | `KOiL-price-db-prev-next-adjustment` / `lastWindowChecked` |

> **Window-day inference (design notes)**
> ① The authoritative window day = secondary anchor (xxapi → ruseo same-origin backup) + chinese-days holiday inference, walking back from the anchor to the year's first adjustment and forward to the year's end, covering historical and future windows (measured 25/25 hits), without depending on NDRC pagination;
> ② Effective date = authoritative window day + 1 (effective at 24:00 → really effective the next day), so the deviation pre-check during the adjustment day does not mistakenly use that night's new price;
> ③ Today's price verification only runs for the default province: the primary abapi lags on adjustment days, and two sources' same-day prices naturally disagree, so verifying every province would pile up fake pendings; other provinces are covered by historical seeding, and disagreements only prompt adoption;
> ④ Successfully inferred window days are persisted to DataStore (`KOiL-price-db-adjust-dates`, comma separated) and reused after a restart — never degrade with an empty window day, or "original date + 1" would be written as a fake effective date and pollute the database's `MAX(effectiveDate)`; the degraded path uses abapi's original date / same-day value without adding 1;
> ⑤ Isolated fake effective dates in the database are caught by `purgeIllegalEffectiveDates`: it deletes only isolated records "inside the current year, not equal to any window day + 1, and with the same price as the previous record for the same province and grade", always keeping previous years (`AUTO_PURGE_ENABLED` can turn it off).


> **Multi-source consistency is observable**: ① the hit source of the anchor chain is persisted to `KOiL-price-db-last-anchor-source` (xxapi/ruseo/abapi/ndrc/none — following the node that actually hit, with an automatic skip when the NDRC D4 fourth-level fallback changes format); ② each successful sync writes a composite snapshot to `KOiL-price-db-last-sources` ("anchor:xxapi · today's price:abapi"), and the price-database area of the settings page shows one "sync sources" row, making data trustworthiness transparent and the fallback chain's health diagnosable; ③ a reminder is added on new window days (WorkManager one-off at 00:05 on the window day plus a launch/8h periodic fallback, notification id 1003 independent, de-duplicated via DataStore `KOiL-price-last-window-day-reminded`).

**⚠️ Current reliability**: adjustment window day = locally inferred window calendar (xxapi/ruseo anchor + abapi curve as double fallback, persisted without empty degradation); forecast magnitude = EIA official crude (free key built in) + Tencent fallback; price = abapi single source (historical curve seeding + today's price verification). **No paid dependency, no single point of failure**.

## 3. Known bias (22-round backtest basis, for reading numbers only)

- **Downturn rounds**: the announced cut is systematically larger than the mechanism value, by about 60–75 CNY/ton.
- **Upturn rounds**: the fit is good, the announced magnitude essentially matches the mechanism value, with no systematic bias of the same size.
- **Do not change the algorithm**: the existing review verdict is that any direction-segmented or dynamic fitting makes the overall MAE worse, so the single `k=1` basis is kept; this section only explains "why downturn rounds always look conservative" when reading numbers, and is not a tuning or acceptance gate.
- The 22-round acceptance basis remains MAE 133.5 / P90 265.8 / direction 86.4% (gates ≤155 / ≤300 / ≥80%), see `docs/fuel-price-database.md`.

## 4. Candidate sources researched but not integrated (do not search again)

### A. Free, key-free (can be added immediately)
| Source | Capability | Suitable for |
|---|---|---|
| Eastmoney data centre adjustment history table (data.eastmoney.com/cjsj/oil_default.html, same origin as AKShare `energy_oil_hist`) | Adjustment dates plus petrol/diesel changes over the years | Official cross-check of the rolling window archive |

### B. Free with a registered key
| Source | Free quota | Suitable for |
|---|---|---|
| Juhe juhe.cn `apis.juhe.cn/gnyj/query` | 50 calls/day | Third price source, arbitrating when two sources disagree |
| Jisuapi today's fuel price | Quota on registration | Per-province price reference |
| EIA opendata (already integrated as #4) | Free indefinitely (register at www.eia.gov/opendata/register.php with name/email/Private citizen) | Official crude/product history |

### C. Paid
| Source | Notes |
|---|---|
| ShowAPI (138-46 fuel price / 138-49 quotes including `next_change_time`) | Adjustment window cross-check |
| Istero (free 20 calls/day, paid 2000 calls/day) | 31-province verification needs the paid tier |

### D. Official authorities (not APIs, HTML can be scraped)
| Source | Notes |
|---|---|
| NDRC ndrc.gov.cn / MOFCOM oilsyggs.mofcom.gov.cn | Official notice plus provincial maximum retail price schedules for every adjustment, suitable for low-frequency cross-checks on adjustment days |

## 5. Maintenance discipline
1. Changing or adding a source: register it in this document first (domain, endpoint, fields, measured sample), then change `data/oil/OilPriceNetwork.kt`
2. Changing the response format: update `YOUJIA_GRADE_MAP` / date parsing (OilPriceDateUtil) in the same change
3. Forecast / window parsing: prefer local inference (window calendar) + EIA estimation (forecast magnitude), avoiding regexes over Chinese text
4. This file and the header comment of `OilPriceNetwork.kt` index each other; both must change together
