# KOiL Cloud Sync Design (Jianguoyun WebDAV · private data backup/restore)

> Goal: give fuel records "author-personal-use grade" cloud backup/restore, with no paid dependency and no third-party SDK.

---

## 1. Background and scope

### 1.1 Current state
- Fuel records (`koil_record`) and user settings (DataStore `KOiL_settings`) are stored locally only, with manual CSV / JSON import and export.
- Manual backup/restore: `SettingsViewModel.exportBackup()` (§7.10, a full JSON backup) and `importBackup()` (parse and restore), format version 1.
- **Automatic cloud sync is live**: `CloudSyncManager` handles debounced pushes on change, automatic restore into an empty database and manual preview restore; §5–§7 of this document describe the current implementation.

### 1.2 Goal
- **Automatically** back private data up to the user's own Jianguoyun WebDAV folder, restorable with one action after switching devices or reinstalling.
- A manual entry point plus visible status (a new "cloud sync" section on the settings page).

### 1.3 Explicitly out of scope (discussion outcome)
| Not doing | Reason |
|---|---|
| **Uploading the fuel price database** | the 31-province prices are public data derived from external APIs and can be re-seeded; uploading adds no value and introduces complex merge semantics |
| Uploading derived state such as the window calendar | same as above, it is rebuildable; at most a nice-to-have for "faster on a new device", never required |
| Field-level bidirectional incremental merge (concurrent edits on several devices) | the author uses mostly one device; no field-level merge and no version vectors; avoided with "union before push + conditional write on ETag + controlled restore" |
| Third-party SDK / self-hosted server | Jianguoyun WebDAV is a plain HTTP protocol (Ktor is already there), zero SDK |

---

## 2. Overall design

```
                    ┌─────────────────────────────┐
  Local Room        │                             │   Jianguoyun WebDAV
  koil_record       │  CloudSyncManager           │   dav.jianguoyun.com/dav/KOiL/
                    │   · record change → PUT full snapshot │──►  koil_backup.json (fixed name)
                    │   · first run/manual → GET + restore merge │◄──  (the cloud is always the latest mirror)
                    └─────────────────────────────┘
```

**Core idea: reuse the existing backup format and add three pieces — a transport layer, a scheduling layer and UI.**
The cloud holds **one fixed-name file** `koil_backup.json` (a full snapshot, idempotently overwritten). Sync semantics = the one-way mirror "local is authoritative → the cloud mirrors it" plus two controlled pull paths for restore.

---


### 3.1 Record fields (identical to exportBackup, derived fields kept so they can be recomputed)

```json
{
  "date": "2026-10-20", "mileage": 89050.5, "oilAmount": 42.35,
  "payableAmount": 365.0, "actualAmount": 360.0,
  "oilPrice": 8.63, "oilGrade": "92", "province": "GD", "source": "entry_page",
  "distance": 512.0, "oilDays": 7, "oilConsumption": 8.27, "costPerKm": 0.70
}
```

- Storage semantics: **the merge key is the unique index `(reoilDate, mileage)`** (the same yardstick as CSV import and backfill validation), and `id` is not carried across devices.
- Derived fields (distance/oilDays/consumption/costPerKm) are kept in the snapshot (consistent with the existing backup), but restoring does not depend on them — local derivation recomputes them automatically.

### 3.2 Settings do not take part in sync

- Cloud sync **backs up fuel records only**; user settings (themeMode / language / default region / price-database switches / EIA key and 13 items in total) **do not travel with the cloud backup or restore**, staying local to each device.
- Rationale (user decision): settings are personal preferences and reconfiguring on a new device is cheap; private credentials such as the EIA key do not circulate through a cloud file outside the source bundle, reducing exposure.
- Manual backup (§7.10 `exportBackup`) keeps its original behaviour (records + settings) and is decoupled from the cloud-sync scope.


```json
{
  "version": 1,
  "exportTime": "2026-10-30 10:00:00",
  "recordCount": 128,
  "records": [...],
  "meta": { "appVersion": "1.2.3", "deviceName": "" }
}
```


---

## 4. WebDAV client design (new `data/sync/WebDavClient.kt`)

### 4.1 Capabilities and implementation
| Capability | Implementation |
|---|---|
| PUT upload | `PUT /dav/KOiL/koil_backup.json`, body = JSON text |
| GET pull | `GET` the same URL, 404 = no backup in the cloud |
| MKCOL create directory | `MKCOL /dav/KOiL/` before the first upload; 405 = already exists, ignore; 409 = missing parent, create ancestors level by level |
| Auth | **Basic Auth** (username + app password, the app password requested separately) |
| Transport | reuses the same Ktor HttpClient as `OilPriceNetwork` (the 8s timeout may be relaxed to 15s, ContentNegotiation not needed) |

### 4.2 Endpoint conventions
- Default endpoint `https://dav.jianguoyun.com/dav/KOiL/`, changeable on the settings page (compatible with self-hosted Nextcloud and other WebDAV servers).
- Fixed file name `koil_backup.json` (a timestamped name would make it impossible to locate the latest).

### 4.3 Security
- **App password**: Jianguoyun's "app password" mechanism — the main password is never exposed and a leak can be revoked separately.
- **Storage**: the app password is **encrypted with Android Keystore** before being stored in DataStore (the key `KOiL-sync-app-password` holds ciphertext only); when Keystore is unavailable it falls back to plaintext and the UI labels it "stored unencrypted" (an author-use fallback, documented here).
- Transport is HTTPS + Basic; the data is plaintext in the user's own netdisk (within the app password's authorisation), a privacy level comparable to self-hosting.

---

## 5. Sync semantics (core decisions)

### 5.1 Push: local ∪ cloud → cloud mirror
- After a trigger (see §6) it first `GET`s the cloud snapshot, uses `RecordMerger.missing` to merge "records only in the cloud and not in the local deletion tombstones" into the local database, then generates a full snapshot and **PUT**s it back.
- The PUT carries a precondition: `If-Match: <etag>` when the cloud already has a file, `If-None-Match: *` when it does not; a 412 from the server counts as a concurrent conflict, so it re-fetches, merges and retries (`pushWithRetry`, at most 3 attempts).
- Two devices pushing in sequence therefore never overwrite each other wholesale: the earlier pusher's new records are merged in by the later pusher before it uploads.
- When the same `(reoilDate, mileage)` key holds different values on the two sides, the record already on this device wins (`missing` only adds keys unique to the cloud), with no field-level merge.

### 5.2 Pull restore: only two controlled paths (to avoid "deletions coming back to life")
| Path | Trigger | Merge strategy |
|---|---|---|
| **A. First-run automatic restore** | sync enabled **and** local record count == 0 | `insertAllIgnore` the whole set directly (settings are not synced and not written back) |
| **B. Manual "restore from the cloud"** | button on the settings page | local count == 0 → same as A; local has data → **preview merge** (reusing CSV import's four groups: valid/duplicate/mileage_conflict/error), then `insertAllIgnore` after user confirmation (IGNORE hits the unique index to avoid duplicates, **nothing local is deleted**) |

- **No** "automatic merge pull on every launch": the launch phase only does "automatic restore into an empty database"; other merges happen only before a push and on a manual restore.
- **Deletions travel with the snapshot**: a local delete first writes a local tombstone (`syncDeletedKeys`), and on push it is merged with the cloud's `deleted`, expired entries are trimmed, and it is written into the snapshot's `deleted` field (since v2). Another device that pulls skips those records by tombstone, so "A deleted it, B pushed and it came back" no longer happens.
- **Data beats deletion**: if a record with the same key is still present locally, it is newer than the deletion — it is registered in `syncRevivedKeys` and the next push removes that cloud deletion. This is a deliberate reverse protection so an expired tombstone cannot permanently suppress real data.
- **The deletion history cache** (`syncDeletedCache`) only serves repair: it takes part in merging only when the cloud version is older than this build's, or when this device has never written the new format. Otherwise every normal sync would write hundreds of historical deletions for a cost out of proportion to the benefit.
- Merge-key conflicts (same day and mileage with different values): push merges defer to this device; a manual restore goes through the preview groups (valid / duplicate / mileage_conflict / error) and a human confirmation, never an automatic overwrite.

### 5.3 Setting application rule
- A restore **does not apply** the cloud settings (the settings block is ignored); each device keeps its own settings.

---

### 5.4 First-pairing reconciliation (non-empty database + the cloud already has a backup)

The old implementation pushed straight up here: records unique to the cloud were silently swallowed and the user neither knew what happened nor what was lost. It is now **compute only, write nothing**, and hands the set difference to the user to choose from.

Trigger: the sync switch is turned on (or "save and test the connection" succeeds and automatically runs the same flow), the local database has records, and **first pairing has not completed yet**.

| Probe result | Panel |
|---|---|
| No snapshot in the cloud | no panel, upload the first snapshot directly |
| The cloud snapshot parses | a reconciliation panel: how many records on each side, how many only in the cloud, how many only locally, how many skipped by tombstones |
| The cloud snapshot is unreadable | an overwrite confirmation: by default not a byte is written, and a copy is kept before overwriting |

Three options:

- **Merge (recommended)**: add the cloud-only records into the local database, delete nothing on either side, then write back to the cloud;
- **Local wins**: overwrite the cloud, cloud-only records disappear (**save a copy first**);
- **Cloud wins**: rebuild the local database, local-only records disappear (**save a copy first**).

**Background automatic pushing is forbidden while the panel is up.** This is a hard constraint and was a real defect: the trigger layer only looked at "configuration complete" and started pushing, and the configuration was complete the moment the panel appeared, so when the change subscription's `onStart` re-emitted a signal the background merged and wrote back immediately and all three options came to nothing. Automatic pushing now passes two gates, `autoPushAllowed(configured, firstPairDone)`, and the gate only opens after the user taps an option.

### 5.5 When the cloud snapshot is unreadable

When `isRoundTrippable` fails (the structure is not a backup, or the version exceeds this build's capability): **not a byte is written**, the status is recorded as `fail:corrupt`, and the settings page offers a manual entry point.

- Automatic pushes and scheduled retries never overwrite, otherwise a v3/v4 snapshot would be pushed up as "0 records" and someone else's deletions and archives would be gone;
- When the user chooses "overwrite anyway", a copy is written first, named `koil_backup.before-<UTC millis>.json`, keeping at most 3;
- Once the overwrite succeeds, or turning the sync switch off and on re-probes the cloud as readable, the panel is withdrawn — no need to toggle the switch first.

### 5.6 Local copies

Before all three actions ("local wins" / "cloud wins" / "overwrite a broken snapshot") the cloud content about to be overwritten is written into the app's private directory, and the settings page's "restore from a copy" lists the rollback points. Restoring a copy only inserts and never deletes locally, using `insertAllIgnore` to avoid duplicates.

---

## 6. Scheduling and triggers (new `data/sync/CloudSyncManager.kt`)

### 6.1 Automatic push on change
```
db.invalidationTracker.createFlow("koil_record")   // table-level invalidation flow, only signals "something was written"
  .onStart { emit(...) }      // one extra emission: implements "check once on every launch"
  .debounce(5s)               // consecutive adds/edits coalesce into one push
  → pushRequests(CONFLATED) → pushRequestLoop consumes serially
  → 30s minimum interval (waits until the window ends if needed, never dropping events)
  → build the snapshot and PUT (on failure record the status silently and retry with backoff)
```
- A table-level invalidation flow rather than `observeAll()`: the latter pulls the whole table into a `List<Entity>` and runs a full `equals`, so every write costs O(n) comparison and allocation; the invalidation flow is equally sensitive to inserts/updates/deletes and has more complete semantics.
- The queue is `CONFLATED`: multiple changes during a burst keep only the latest, the consumer is serial, so events do not pile up.
- **Automatic pushing is gated during first pairing**: see §5.4. Explicit entry points (panel confirmation, back up now, the first upload when the cloud has no snapshot) bypass the queue and call directly.
- The subscription lives in `CloudSyncManager` (an app-level Koin singleton), **without touching any add logic in AddViewModel/RecordsViewModel**; settings changes **do not** trigger a push.
- **Unchanged content is not re-sent**: after building the snapshot it is compared with the cloud content fetched in this run, and when they are identical the PUT is skipped and only the status row is updated. The most common source is the previous push merging cloud-only records into the local database and the table invalidation flow firing again 5s later — that run's JSON is byte-for-byte identical to the cloud.

### 6.2 Launch chain (KOiLApplication)
1. Not configured → return immediately, do nothing.
2. Local record count is 0:
   - pull a restore preview and restore automatically when every check passes (path A);
   - local empty but tombstones non-empty → push once so the cloud mirror reflects this deletion (those records were deleted on this device and must not be restored back).
3. Local has records: when the last status is `fail:` and first pairing is done → retry one push. No retry before first pairing completes, for the reason in §5.4.
4. Network failures are silent: normal app use is unaffected, the status is recorded in `KOiL-sync-last-status`, and it waits for the next change or manual action.

### 6.3 Manual entry points (settings page)
- "Back up now" → force a PUT (not subject to the 30s debounce).
- "Restore from the cloud" → path B.

### 6.4 Failure retries
- A single push: exponential backoff (15s → 60s, 3 attempts in total) then give up and record the status;
- In-process retries: after a failure the request goes back on the queue with an increasing interval **60s → 120s → 300s cap**, reset to zero after one success. A fixed 60s would wake 60 times an hour while offline, which is exactly why this ramp exists;
- The next launch / next change retries automatically. The original design deliberately left out a periodic Worker to avoid idle traffic; that decision was reversed in §6.5 once "the phone is in a drawer for weeks" became the normal case rather than the exception.

### 6.5 Periodic worker (new `data/sync/CloudSyncWorker.kt`)
Every existing trigger needs the app to be alive: the startup check, the change throttle, the manual button. A phone that is not opened for weeks therefore never uploads what was recorded on it, and the cloud mirror silently ages.

```
WorkManager, unique name "KOiL_cloud_push", every 6h, NetworkType.CONNECTED
  → the only decision: shouldWorkerPush(configured, firstPairDone, lastStatus, lastPushAt, now)
  → pushNow(force = false, allowOverwriteCorrupt = false)
```

- **One push path.** The worker calls the same `pushNow` as every other trigger, so it downloads the cloud snapshot, merges the records other devices pushed and writes back the union. It never pulls into the database on its own — restore stays an explicit user action (§5.2).
- **`force = false`**: the worker obeys the same 30 s gate as a change-triggered push, so a run firing right after the user opened the app does not upload twice.
- **`allowOverwriteCorrupt = false`**: overwriting an unreadable cloud file requires the user's decision on the panel (§5.5), never a timer.
- **The gate is a pure function** (`data/sync/SyncPushGate.kt`) so it can be unit tested: not configured → no; first pairing not settled on the panel → no (§5.4, an automatic push there would retire the three panel options); stored status is `fail:corrupt` → no; still inside the 30 s window → no.
- **Registered unconditionally**, like the price worker: with sync off the run is woken, decides "no" and exits without touching the network. Registering and cancelling from the settings switch would mean maintaining WorkManager state in two places, with a switch/schedule mismatch as the failure mode.
- **No worker-level retry.** `pushNow` returns false both when the throttle skipped the push and when the in-process retries were exhausted, so the worker cannot tell "did nothing" from "failed"; `Result.retry()` would only buy wake-ups and the next six-hour cycle is the natural retry.
- Background restrictions still apply: the system may delay the cycle (Doze), which is why the foreground paths remain the primary trigger and this one only fills the gap.

---

## 7. UI design (the "cloud sync" section on the settings page)

### 7.1 Layout (matching the existing fuel-price-database section style)
```
┌─ Cloud sync (koil_sync_section)────────────┐
│ [switch] Cloud sync     status row (last run / not configured) │
│ WebDAV address (default dav.jianguoyun.com/dav/KOiL/) │
│ Account / app password (password field)                     │
│ [Back up now] [Restore from the cloud] (restore needs a confirmation dialog when records > 0) │
│ Help row: how to request a Jianguoyun app password (link copy)      │
└────────────────────────────────────────────┘
```
- Not configured (URL/account/password any of them empty) → the switch is greyed out plus a red hint row (matching the notification / location permission hint style).
- Status row: `ok@MM-dd HH:mm` (backed up) / `restore@…` (restored) / `restore-none@…` (nothing to restore) / `fail:<reason>` (failed) / empty (never synced). `fail:corrupt` maps on its own to the manual entry point for "the cloud backup is unreadable".
- A persistent primary-colour "Apply" button in the bottom bar: the panel's selection does not take effect before it is tapped.
- When the local copy count is > 0 the settings page shows a "restore from a copy" entry; with no copies it is hidden, avoiding a panel that is always empty.

### 7.2 Trilingual keys (`koil_` prefix convention)
About 12 new keys: `koil_sync_section`, `koil_sync_switch`, `koil_sync_url`, `koil_sync_username`, `koil_sync_app_password`, `koil_sync_help_app_password`, `koil_sync_backup_now`, `koil_sync_restore`, `koil_sync_status_*` (not configured / backed up / failed / restoring), `koil_sync_restore_confirm_title/msg`, `koil_sync_restore_done/failed` and so on, completed in all three languages (zh-CN/en/zh-rTW) together.

---

## 8. Implementation steps (code touch points)

### 8.1 New files
| File | Responsibility |
|---|---|
| `data/sync/WebDavClient.kt` | Ktor WebDAV transport (PUT/GET/MKCOL + Basic Auth + password read via Keystore decryption) |
| `data/sync/CloudSyncManager.kt` | orchestration: change subscription/debounce, snapshot building, pushing, restore merging, status maintenance |
| `data/sync/BackupCodec.kt` | **extracted from SettingsViewModel** — backup JSON generation/parsing (buildJsonString + field mapping → a standalone object shared by both entry points) |
| `ui/screen/settings/SyncViewModel.kt` | cloud-sync section state + actions on the settings page (or merged into SettingsViewModel, decided at implementation time) |

### 8.2 Modified files
| File | Change |
|---|---|
| `di/AppModule.kt` | register `singleOf(::WebDavClient)`, `singleOf(::CloudSyncManager)`, `viewModelOf(::SyncViewModel)` |
| `KOiLApplication.kt` | add "cloud-sync first pull / status refresh" to the launch chain (matching §6.2) |
| `data/settings/AppSettings.kt` | new keys: `KOiL-sync-enabled` / `-url` / `-username` / `-app-password` (ciphertext) / `-last-push-at` / `-last-status` (settings writes never trigger a sync push) |
| `ui/screen/settings/SettingsScreen.kt` | add the cloud-sync section (reusing section / divider / dropdown component styles) |
| `strings.xml` + `values-en` + `values-zh-rTW` | trilingual keys |
| `SettingsViewModel.kt` | `exportBackup`/`importBackup` switch to `BackupCodec` (behaviour unchanged, avoiding duplicate implementations); the restore logic gains a reusable preview-merge entry point |

### 8.3 Explicitly unchanged
- No Room schema change (no new tables, overwrite upgrades are safe, DB version stays 1).
- No KOiLRecordDao structure change (merging reuses `insertAllIgnore` + the unique index).
- No change to any fuel-price-database logic.

---

## 9. Boundaries and risks

| Item | Notes |
|---|---|
| Data volume | full snapshots are <1MB; against Jianguoyun's free 1GB/month upload quota that is <0.1% utilisation, no pressure |
| Concurrent edits on several devices | sequential push merging is supported (ETag precondition + fetch-and-merge before pushing); concurrent changes to different values for the same key defer to this device, with no field-level conflict merge |
| Deletion sync | semi-automatic: tombstones travel with the snapshot (since v2) and other devices skip those records after pulling; but when a record with the same key is still present locally, data wins and the tombstone is revoked, so an expired deletion cannot suppress real data |
| First-configuration cost | the user has to request a Jianguoyun app password manually (one-off, the help row gives guidance) |
| WebDAV unavailable | silent degradation: every app feature is unaffected, only the status row hints; retried automatically later |
| Password security | Keystore encryption is the primary path; plaintext plus a UI label when unavailable |
| Restore validation | reuses the CSV four-group decision (date format/mileage chain/duplicates); bad data goes into the error group and never breaks the local database |
| First pairing | no background pushing until the panel is decided; explicit paths are unrestricted, and all three options set the pairing flag once done |
| Re-sending | when the pending content is byte-identical to the cloud, the PUT is skipped and only the status row is updated |

---

## 10. Acceptance criteria (definition of done)

1. The settings page can configure WebDAV (URL/account/app password), complete in all three languages.
2. With sync on, adding/editing/deleting any record → pushed to the cloud within 5s (verifiable by packet capture or the status row).
3. A new device (empty local database) with sync on → pulls and restores automatically: the record count matches the cloud (settings do not travel with sync).
4. Manual "restore from the cloud": with local data it goes through the preview merge, with no resurrected deletions and no duplicate inserts.
5. Offline / wrong password: the app keeps working, the status row hints the failure, and it retries successfully once the network returns.
6. The fuel price database does not travel with sync (a new device rebuilds it automatically once online, behaviour unchanged).
7. First pairing: with a non-empty database and a cloud backup, the reconciliation panel appears first; while it is up and the app is idle (≥5s debounce + 30s frequency gate) the cloud record count does not change.
8. Redundant pushes: two triggers in a row with no data change in between produce no PUT on the second.
9. Zero-warning build; no DB schema involvement.
