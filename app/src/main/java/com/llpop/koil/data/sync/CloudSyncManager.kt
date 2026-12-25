package com.llpop.koil.data.sync

import androidx.annotation.VisibleForTesting
import androidx.room.withTransaction
import com.llpop.koil.BuildConfig
import com.llpop.koil.data.local.AppDatabase
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.domain.logic.inChronologicalOrder
import com.llpop.koil.util.AppClock
import com.llpop.koil.util.TimeFormats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import android.util.Log

/**
 * Cloud-sync orchestration (docs/cloud-sync-design.md):
 * - Push: local ∪ cloud → the cloud mirror. Every push first downloads the cloud snapshot, merges cloud-only records into local, then writes the full set back;
 *   the PUT carries If-Match / If-None-Match and a 412 conflict triggers a re-pull, merge and retry — two devices pushing in turn never overwrite each other's whole package.
 * - Sync scope: fuel records only (settings are neither backed up nor restored, and a settings block in a cloud file is ignored on restore).
 * - Restore: only two controlled paths — (1) automatic first restore into an empty local database; (2) the manual "restore from cloud" (preview and merge, never deleting locally).
 * - Explicitly out of scope: price-database upload, settings sync, automatic deletion sync (deletions do not propagate by themselves, only a controlled restore confirms them).
 * - Failure retry: exponential backoff (15s → 60s, 3 attempts) then record the state, and retry automatically on the next launch / change.
 *
 * Time formatting goes through `java.time` throughout (the same set as `ui/` and `data/oil/`) and no longer pulls in `SimpleDateFormat` —
 * with both APIs in play two timestamps on one screen were computed with different timezone/locale rules, and that did diverge.
 */
@OptIn(kotlinx.coroutines.FlowPreview::class)
class CloudSyncManager(
    private val settings: AppSettings,
    private val recordDao: KOiLRecordDao,
    private val client: WebDavClient,
    private val db: AppDatabase,
    /** Snapshot copies saved before a "local/cloud wins" overwrite land in the app's private directory, which this needs */
    private val context: android.content.Context,
) {

    /**
     * The cloud snapshot cannot be understood (the structure is not a backup / the version exceeds this release's capability).
     * A separate type so the caller can tell "a network failure to retry" from "someone else's file that must not be overwritten".
     */
    internal class CorruptCloudSnapshotException : Exception("cloud snapshot is not round-trippable")

    /**
     * Failure retry interval. The default is the production behaviour; tests set it to empty/0 so the 412 case does not really sleep 75 seconds.
     * It is not a constructor parameter because Koin's `singleOf(::CloudSyncManager)` requires every parameter resolvable from the container.
     */
    @VisibleForTesting
    internal var retryDelaysMs: LongArray = DEFAULT_RETRY_DELAYS_MS

    companion object {
        /** Minimum interval between change pushes (30s): the rate gate that folds jittery consecutive entries into one push */
        private const val MIN_PUSH_INTERVAL_MS = 30_000L
        private const val RECORD_DEBOUNCE_MS = 5_000L
        /** File-name prefix of the pre-overwrite copy (`koil_backup.before-<UTC millis>.json`) */
        internal const val LOCAL_BACKUP_PREFIX = "koil_backup.before-"
        /**
         * In-process re-push interval (so one failure does not have to wait for the next launch).
         * Increasing rather than fixed: offline, waking every 60s and failing once each is 60 useless requests an hour;
         * after the third consecutive failure it drops to once per 5 minutes, and once online again it pushes normally within the 30s throttle.
         */
        private val FAILURE_RETRY_DELAYS_MS = longArrayOf(60_000L, 120_000L, 300_000L)
        private val DEFAULT_RETRY_DELAYS_MS = longArrayOf(15_000L, 60_000L)

        /**
         * State key for "the cloud snapshot cannot be understood": written in 1 place, read in 3 (the re-push loop, back up now, toggling the switch).
         * Note that the settings page reads the part **after** `fail:` (`substringAfter("fail:") == "corrupt"`),
         * so that half must not change either when the constant changes, or the settings page falls into the else branch and shows the raw key.
         */
        const val STATUS_FAIL_CORRUPT = "fail:corrupt"

        /**
         * Milliseconds still to wait before the next push is allowed.
         * A change arriving inside the throttle window must not be dropped; wait for the window to end and push then.
         */
        internal fun pushWaitMs(lastPushAt: Long, now: Long): Long =
            (MIN_PUSH_INTERVAL_MS - (now - lastPushAt)).coerceAtLeast(0L)
    }

    private val initialized = AtomicBoolean(false)
    private val pushMutex = Mutex()

    /** Consecutive failure count: used only to choose the re-push interval, reset to zero on any success */
    private var failureStreak = 0

    /** Change-triggered push requests: CONFLATED keeps only the latest, and the consumer processes serially, so events never pile up */
    private val pushRequests = Channel<Unit>(Channel.CONFLATED)

    /** Restore preview result (committed after the user confirms in the UI) */
    data class RestoreResult(
        val valid: List<KOiLRecordEntity>,
        val duplicates: Int,
        val errors: Int,
        val cloudRecordCount: Int,
        val skippedByTombstone: Int = 0,
        /**
         * The cloud snapshot cannot be understood (not a format this release can round-trip losslessly).
         * Then **nothing at all is restored**: if v3 only added fields, records would be readable but deleted would not,
         * and a user tapping "restore from cloud" would re-insert deleted records as restorable ones.
         */
        val broken: Boolean = false,
    )

    // ===== Startup wiring (KOiLApplication) =====

    fun init(scope: CoroutineScope) {
        if (!initialized.compareAndSet(false, true)) return
        scope.launch { startupCheck() }
        scope.launch { pushRequestLoop() }
        scope.launch { recordChangeCollector() }
    }

    // ===== Configuration state =====

    /** Whether it is configured (URL/account/password all present; the password is taken from the ciphertext or the plaintext fallback) */
    suspend fun isConfigured(): Boolean {
        if (!settings.syncEnabled.first()) return false
        val url = SyncConfig.effectiveUrl(settings.syncUrl.first())
        val username = SyncConfig.effectiveUsername(settings.syncUsername.first())
        if (url.isBlank() || username.isBlank()) return false
        return getAppPassword().isNotBlank()
    }

    /**
     * The effective app password (Keystore ciphertext first).
     *
     * - store empty: never set → fall back to the built-in default password; set then cleared → empty (the user disabled it, it must not quietly reconnect);
     * - store non-empty but undecryptable (the Keystore master key was lost after a device switch/reinstall): return empty and treat it as unconfigured, **never** take the default fallback,
     *   otherwise "the ciphertext I cannot open" would be taken as "not set" and silently replaced with the default account to connect.
     */
    suspend fun getAppPassword(): String {
        val stored = settings.syncAppPassword.first()
        if (stored.isBlank()) {
            return SyncConfig.effectivePassword("", settings.syncPasswordEverSet.first())
        }
        return if (settings.syncPasswordEncrypted.first()) {
            CryptoHelper.decrypt(stored) ?: ""
        } else stored
    }

    /**
     * Connection test (the settings page's "save and test connection"): PROPFIND to verify auth and reachability.
     *
     * The three overrides are the entry point for "test with the values just typed": persisting is asynchronous, so writing then reading storage back means authenticating
     * with "a snapshot I think is new but is actually old" (symptom: retyping the password and saving reports wrong credentials, and tapping again
     * makes the account field pass). A test should use the draft values in hand.
     *
     * Empty-value division of labour: the caller (SyncViewModel) already turns blank drafts into null, so the UI layer owns the "not entered" semantics;
     * this function only adds one more isNotBlank layer for password — `passwordOverride ?: getAppPassword()` means
     * "only null falls back to the existing password", and passing an empty string would send an empty password and be misreported as bad credentials. url/username need no
     * such fallback, since blanks fall back to the defaults through effectiveUrl / effectiveUsername.
     */
    suspend fun testConnection(
        urlOverride: String? = null,
        usernameOverride: String? = null,
        passwordOverride: String? = null,
    ): Boolean = testConnectionOutcome(urlOverride, usernameOverride, passwordOverride).ok

    /**
     * The same probe, keeping the reason: the switch has to go off when the server **refused the credentials**, and only then.
     * A rejected account/password is permanent ("will never get better on its own"); a network or protocol failure is not.
     */
    suspend fun testConnectionOutcome(
        urlOverride: String? = null,
        usernameOverride: String? = null,
        passwordOverride: String? = null,
    ): ConnectionCheck {
        val url = SyncConfig.effectiveUrl(urlOverride ?: settings.syncUrl.first())
        val username = SyncConfig.effectiveUsername(usernameOverride ?: settings.syncUsername.first())
        val password = passwordOverride?.takeIf { it.isNotBlank() } ?: getAppPassword()
        // Nothing to authenticate with: an incomplete configuration, not a credentials rejection
        if (url.isBlank() || username.isBlank() || password.isBlank()) return ConnectionCheck(ok = false)
        return client.checkConnectionDetailed(url, username, password)
    }

    // ===== Push =====

    /**
     * Every genuinely connected success path records "this configuration is verified": a successful push and a successful restore from cloud.
     * The settings page's "connected" follows this — once it has really connected, it should stop showing unverified.
     */
    private suspend fun markVerifiedAgainstCurrentConfig() {
        val url = SyncConfig.effectiveUrl(settings.syncUrl.first())
        val username = SyncConfig.effectiveUsername(settings.syncUsername.first())
        val password = getAppPassword()
        if (SyncConfig.isComplete(url, username, password)) {
            settings.setSyncVerifiedFingerprint(SyncConfig.fingerprint(url, username, password))
        }
    }

    /**
     * Push (change-triggered / periodic / manual back up now all come through here).
     *
     * @param force true = ignore the 30s rate gate and push at once; false = the same basis as the change trigger, skipping and returning false when less than
     *        [MIN_PUSH_INTERVAL_MS] has passed since the last successful push. force must really be read, otherwise "bypassing the rate gate"
     *        would only hold by accident.
     * @param allowOverwriteCorrupt the user has explicitly authorised overwriting an unreadable cloud file on the panel. Only
     *        `forceOverwriteCorrupt()` passes true — automatic pushes and timers never do, otherwise the "unreadable means no writing"
     *        guard would be bypassed by a timer.
     * @return whether the push succeeded; false when force=false and the push was throttled away
     */
    suspend fun pushNow(force: Boolean = true, allowOverwriteCorrupt: Boolean = false): Boolean {
        if (!isConfigured()) return false
        if (!force) {
            val last = settings.syncLastPushAt.first()
            if (AppClock.millis() - last < MIN_PUSH_INTERVAL_MS) return false
        }
        return pushWithRetry(allowOverwriteCorrupt)
    }

    /**
     * The serial consumer for change pushes: no event is dropped inside the throttle window and the push happens once it ends;
     * after a failure the request is put back on the CONFLATED queue after a delay, re-pushing in-process without waiting for the next launch.
     */
    private suspend fun pushRequestLoop() {
        for (ignored in pushRequests) {
            // First pairing not reconciled yet: an automatic push would defeat the reconciliation panel —
            // the user is still weighing "merge / local wins / cloud wins" while the cloud has already been merged and written back.
            // Explicit entries (panel confirmation, back up now, the first upload when the cloud is empty) do not go through the queue and call pushNow directly.
            if (!autoPushAllowed(isConfigured(), settings.syncFirstPairDone.first())) continue
            val last = settings.syncLastPushAt.first()
            val wait = pushWaitMs(last, AppClock.millis())
            if (wait > 0) kotlinx.coroutines.delay(wait)
            val ok = try {
                pushWithRetry()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!ok) {
                // The cloud is unreadable: re-pushing will not make it readable, so do not spin while the user has not decided on the panel
                if (settings.syncLastStatus.first() != STATUS_FAIL_CORRUPT) {
                    val idx = failureStreak.coerceAtMost(FAILURE_RETRY_DELAYS_MS.lastIndex)
                    failureStreak++
                    kotlinx.coroutines.delay(FAILURE_RETRY_DELAYS_MS[idx])
                    pushRequests.trySend(Unit)
                }
            } else {
                // One success returns it to the first tier; historical failures must not pin the interval at its longest
                failureStreak = 0
            }
        }
    }

    private suspend fun pushWithRetry(allowOverwriteCorrupt: Boolean = false): Boolean {
        pushMutex.withLock {
            var attempt = 0
            while (true) {
                try {
                    pushOnce(allowOverwriteCorrupt)
                    return true
                } catch (e: CancellationException) {
                    throw e
                } catch (_: CorruptCloudSnapshotException) {
                    // Retrying will not make someone else's file readable; the status line is already written, so fail and exit
                    return false
                } catch (e: Exception) {
                    attempt++
                    if (attempt <= retryDelaysMs.size) {
                        kotlinx.coroutines.delay(retryDelaysMs[attempt - 1])
                    } else {
                        settings.setSyncLastStatus("fail:" + failureKeyOf(e))
                        return false
                    }
                }
            }
        }
    }

    /**
     * Turns a give-up exception into a status key the settings page can translate.
     *
     * The client already speaks keys (`webdav:mkdir_denied:401`) and those are kept verbatim; everything else is classified
     * into a fixed key. Raw exception text must never be stored: the settings page renders keys, so a sentence would land in
     * the "unknown error" bucket in all three languages and leak the server's own wording into the UI.
     */
    private fun failureKeyOf(e: Exception, fallback: String = "io"): String {
        val message = e.message.orEmpty()
        return when {
            message.startsWith("webdav:") -> message.take(60)
            e is java.io.IOException -> "network"
            else -> fallback
        }
    }

    private suspend fun pushOnce(allowOverwriteCorrupt: Boolean = false) {
        val url = SyncConfig.effectiveUrl(settings.syncUrl.first())
        val username = SyncConfig.effectiveUsername(settings.syncUsername.first())
        val password = getAppPassword()

        // Records the tombstones and revocations as of the start of this push: keys deleted or re-recorded during the push must not be cleared by it
        val tombstonesAtStart = settings.syncDeletedKeys.first()
        val revivedAtStart = settings.syncRevivedKeys.first()
        val cacheAtStart = settings.syncDeletedCache.first()

        // Read the cloud snapshot before pushing: merge records other devices pushed that this device lacks,
        // then write back the full "local ∪ cloud" set, so the later writer cannot overwrite the earlier one's whole package.
        val snapshot = client.downloadWithMeta(url, BackupCodec.CLOUD_FILE_NAME, username, password)
        // Whether the file "exists" must follow 404/not-404, never whether the content is empty:
        // an empty file taken as absent would upload with If-None-Match: * and the server would return 412 forever because the file already exists.
        val cloudExists = snapshot.content != null
        val cloudBody = snapshot.content?.takeIf { it.isNotBlank() }
        // An automatic push likewise must not overwrite an unreadable cloud file: the timer does not know what happened on the panel,
        // and once it pushes a v3/v4 snapshot as "0 records" someone else's deletions and archives are gone.
        // Setting fail:corrupt here gives the settings page a manual entry ("overwrite anyway (a copy is kept first)").
        if (cloudBody != null && !allowOverwriteCorrupt && !isRoundTrippable(cloudBody)) {
            settings.setSyncLastStatus(STATUS_FAIL_CORRUPT)
            // It must throw: a plain return would make pushWithRetry believe "the push succeeded"
            // and "back up now" would report "backup complete" — with not a single byte uploaded.
            throw CorruptCloudSnapshotException()
        }
        val cloudParsed = cloudBody?.let { BackupCodec.parse(it) }
        val cloudDeleted = cloudParsed?.deleted ?: emptyList()
        if (cloudBody != null) mergeCloudIntoLocal(cloudBody)

        val records = recordDao.getRange("1970-01-01", "2999-12-31").inChronologicalOrder()
        // v4 basis: the cache is for **repair**, not a permanent fourth source. It takes part only when the cloud may have been wiped by an older client,
        // otherwise every normal sync would write hundreds of historical deletions (see prepareSnapshot's comment).
        val cache = cacheForRepair(cloudParsed?.version, cacheAtStart)
        val plan = prepareSnapshot(
            records, cloudDeleted, tombstonesAtStart, revivedAtStart, cache,
            history = cacheAtStart,
        )

        // The cloud already holds this content: no second PUT.
        // The most common source is the previous push merging cloud-only records into local, with another request arriving 5s later when the table invalidation fires —
        // the JSON computed then matches the cloud's business content and uploading it overwrites the same data verbatim, pure traffic.
        // The comparison is of content, not bytes: exportTime takes the current second on every build, so byte comparison is never equal.
        // This does not count as "not synced": identical content means the cloud is already mirrored, and the tail work still runs (clear tombstones, write status).
        if (cloudBody == null || !BackupCodec.sameContent(cloudBody, plan.json)) {
            client.upload(
                url, BackupCodec.CLOUD_FILE_NAME, plan.json, username, password,
                expectedEtag = snapshot.etag, cloudExists = cloudExists,
            )
        }

        // Clear only tombstones that existed **before the push started**; deletions added during the push must survive to the next round,
        // otherwise this round's snapshot still contains deleted records and the cloud pulls back what was just deleted.
        settings.clearSyncDeletedKeys(tombstonesAtStart)
        // The cache = the deletion history really written out this round. A v1 client wipes the deleted block on reading (it rebuilds the JSON),
        // and the next push restores it from this cache — "cache empty" cannot identify a first push, since a device that never deleted anything has an empty one too.
        settings.setSyncDeletedCache(plan.cache)
        settings.setLastPushedBackupVersion(BackupCodec.BACKUP_VERSION)
        // Clear only the revocations really removed from the cloud this round; marks made during the push stay for the next round
        settings.setSyncRevivedKeys(settings.syncRevivedKeys.first() - plan.clearedRevived)
        settings.setSyncLastPushAt(AppClock.millis())
        // The first genuinely successful push = "sync has been configured", and the tombstone verdict depends on it
        settings.setSyncEverConfigured()
        markVerifiedAgainstCurrentConfig()
        settings.setSyncLastStatus(
            "ok@${TimeFormats.minute()}"
        )
    }

    /**
     * When the deletion history cache takes part in a merge — it carries only a **repair** duty, it is not a permanent fourth source.
     *
     * Trigger (the frozen v4 plan): the cloud may have been wiped by an older client (version 1 or no version),
     * or this device has never written v2 (`lastPushedBackupVersion < BACKUP_VERSION`).
     * Otherwise the cache is stored as-is without taking part — making every normal sync write hundreds of
     * historical deletions for one occasional fault is a bad trade.
     *
     * The criterion uses a marker rather than "the cache is non-empty": a device that never deleted anything also has an empty cache, so using it would never repair.
     */
    private suspend fun cacheForRepair(
        cloudVersion: Int?,
        cache: Map<String, Long>,
    ): Map<String, Long> {
        if (cache.isEmpty()) return emptyMap()
        val lastPushed = settings.lastPushedBackupVersion.first()
        val cloudMightBeWiped = cloudVersion == null || cloudVersion < BackupCodec.BACKUP_VERSION
        return if (cloudMightBeWiped || lastPushed < BackupCodec.BACKUP_VERSION) cache else emptyMap()
    }

    /**
     * What one push has to write out: the JSON, the deletion set **really written into the JSON this time**,
     * the deletion history to store back locally, and the revocation keys really removed this round.
     *
     * `deleted` and `cache` are two sets and cannot be merged: only tombstones ∪ cloud are written out (the cache joins only during repair),
     * and the cache must retain history — overwriting it with "the written set" would zero out the repair ability after one normal push.
     */
    private data class SnapshotPlan(
        val json: String,
        val deleted: Map<String, Long>,
        val cache: Map<String, Long>,
        val clearedRevived: Set<String>,
    )

    /**
     * Builds the snapshot to write back to the cloud.
     *
     * `deleted` = (local tombstones ∪ cloud deleted ∪ cache) − revocations − "keys that still have local records".
     * The last term is "data beats deletion": the cloud says deleted while this device still has the record, so keep the record and drop the cloud deletion
     * (a revived record can be deleted again, a lost one cannot be recovered).
     *
     * All three sources are indispensable: without the cache, a v1 client wiping deleted can never be repaired;
     * without the cloud, two devices pushing in turn would remove each other's deletions.
     */
    private fun prepareSnapshot(
        records: List<KOiLRecordEntity>,
        cloudDeleted: List<BackupCodec.DeletedEntry>,
        tombstones: Set<String>,
        revived: Set<String>,
        /** The cache that takes **part** in this merge (empty when it does not) */
        cache: Map<String, Long>,
        now: Long = AppClock.millis(),
        /** All deletion history kept locally: used only to decide "what to remember", never written out */
        history: Map<String, Long> = emptyMap(),
    ): SnapshotPlan {
        val localKeys = records.map { RecordMerger.keyOf(it.reoilDate, it.mileage) }.toHashSet()
        // Trim once by window/limit first: the written JSON and the local cache must share one basis, or out-of-window keys
        // are trimmed every time and come back unchanged next time — an endless cycle that never writes out and never frees them
        val mergedForWrite = BackupCodec.pruneTombstones(
            RecordMerger.mergeTombstones(tombstones, cloudDeleted, cache, now),
            now,
        )
        // The cache keeps "all history": whether it takes part only decides whether to write it out, not whether to remember it
        val mergedAll = if (history.isEmpty()) mergedForWrite else BackupCodec.pruneTombstones(
            RecordMerger.mergeTombstones(tombstones, cloudDeleted, history, now),
            now,
        )
        val dataWins = RecordMerger.dataWinsOverDeletion(mergedAll, localKeys, revived)
        val target = mergedForWrite.filterKeys { it !in revived && it !in dataWins }
        val cacheOut = mergedAll.filterKeys { it !in revived && it !in dataWins }
        val json = BackupCodec.buildBackup(
            records.toList(),
            BuildConfig.VERSION_NAME,
            target.map { BackupCodec.DeletedEntry(it.key, it.value) },
        )
        return SnapshotPlan(json, target, cacheOut, revived + dataWins)
    }

    /**
     * Inserts the cloud snapshot's records missing locally (de-duplicated by the same-day same-mileage composite key, deletion tombstones skipped).
     * A corrupt/unknown cloud file skips the merge while still allowing the local snapshot to overwrite the bad file, so sync never deadlocks.
     */
    private suspend fun mergeCloudIntoLocal(cloudJson: String): Int {
        val parsed = try {
            BackupCodec.parse(cloudJson)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A parse failure skips the merge and may then be overwritten by the local snapshot: log one line so a corrupt cloud file does not vanish silently
            android.util.Log.w("KOiL", "cloud snapshot unparsable, merge skipped: ${e.javaClass.simpleName} ${e.message}")
            return 0
        }
        if (parsed.records.isEmpty() && parsed.deleted.isEmpty()) return 0
        val local = recordDao.getRange("1970-01-01", "2999-12-31")
        val localKeys = local.map { RecordMerger.keyOf(it.reoilDate, it.mileage) }.toHashSet()
        val tombstones = settings.syncDeletedKeys.first()
        val cache = cacheForRepair(parsed.version, settings.syncDeletedCache.first())
        val revived = settings.syncRevivedKeys.first()
        // Effective tombstones are not only the local set: the cloud deleted and deletions in the cache must block too,
        // otherwise a "pull-only" device (B opens the app and never writes to the cloud) would revive deleted records on seeing a v1 snapshot
        val merged = RecordMerger.mergeTombstones(
            tombstones, parsed.deleted, cache, AppClock.millis(),
        )
        // Data beats deletion: the record still exists locally → record a revocation, and the next push drops the cloud's deletion
        RecordMerger.dataWinsOverDeletion(merged, localKeys, revived)
            .forEach { settings.markRecordRevived(it) }
        val effective = RecordMerger.effectiveTombstones(merged, revived)
        val missing = RecordMerger.missing(parsed.records, local, effective)
        if (missing.isEmpty()) return 0
        return recordDao.insertAllIgnore(missing).count { it != -1L }
    }

    // ===== Restore =====

    /**
     * Downloads the cloud snapshot and builds a merge preview (no database write).
     *
     * Returns null: not configured, or the cloud has no backup.
     * Returns `broken = true`: the file is there but this release cannot read it (not a round-trippable format) — nothing may be restored,
     * otherwise v3's `deleted` cannot be read and deleted records would be inserted back as restorable ones.
     */
    suspend fun restorePreview(): RestoreResult? {
        if (!isConfigured()) return null
        val url = SyncConfig.effectiveUrl(settings.syncUrl.first())
        val username = SyncConfig.effectiveUsername(settings.syncUsername.first())
        val password = getAppPassword()

        val json = client.download(url, BackupCodec.CLOUD_FILE_NAME, username, password)
            ?.takeIf { it.isNotBlank() } ?: return null
        // Restoring is also "reading someone else's file": unreadable means the local database must not be touched, or v3's deleted cannot be read
        // and deleted records would be re-inserted as restorable ones — the push path is guarded, this one was not.
        if (!isRoundTrippable(json)) {
            return RestoreResult(emptyList(), 0, 0, 0, 0, broken = true)
        }
        // One parse yields both the total count and the valid records (avoiding countRecords + parseRecords parsing a large JSON twice)
        val parsed = BackupCodec.parse(json)
        val total = parsed.total

        // Compared with local: same day and mileage counts as a duplicate (the CSV-import composite-key basis, exact Double comparison)
        val existing = recordDao.getRange("1970-01-01", "2999-12-31")
        val keys = existing.map { it.reoilDate to it.mileage }.toSet()
        // Deletion tombstones outrank the duplicate test: a key deleted here must be skipped while the cloud's old snapshot still has it,
        // otherwise the "restore preview" would count it as restorable again and startupCheck would revive deleted data.
        val tombstones = settings.syncDeletedKeys.first()
        val candidates = RecordMerger.withoutTombstones(parsed.records, tombstones)
        val skippedByTombstone = parsed.records.size - candidates.size
        val valid = mutableListOf<KOiLRecordEntity>()
        var duplicates = 0
        for (r in candidates) {
            if (r.reoilDate to r.mileage in keys) duplicates++
            else valid.add(r.toEntity())
        }
        return RestoreResult(
            valid = valid,
            duplicates = duplicates,
            errors = (total - parsed.records.size).coerceAtLeast(0),
            cloudRecordCount = total,
            skippedByTombstone = skippedByTombstone,
        )
    }

    /**
     * Commits the restore: batch-inserts valid records (IGNORE idempotent against duplicates). Returns the number actually inserted.
     *
     * It must be mutually exclusive with pushing: restoring is "changing this device", and if a background push (record-change subscription / launch re-push) reads
     * the record set from **before** the restore and PUTs it, the cloud is overwritten with the old snapshot. This device would make up for it on the next push,
     * but two machines pushing in turn widen the inconsistency window, and merging tombstones meanwhile would spread the deletions.
     */
    suspend fun restoreCommit(result: RestoreResult): Int =
        pushMutex.withLock { restoreCommitLocked(result) }

    private suspend fun restoreCommitLocked(result: RestoreResult): Int {
        // The user may have deleted records between preview and confirmation: read the tombstones again before committing, otherwise
        // that deleted record in the preview would be re-inserted when the user taps "restore".
        val tombstones = settings.syncDeletedKeys.first()
        val pending = result.valid.filterNot {
            RecordMerger.isTombstoned(it.reoilDate, it.mileage, tombstones)
        }
        val inserted = if (pending.isEmpty()) 0
        else recordDao.insertAllIgnore(pending).count { it != -1L }
        // A restore is not a push: syncLastPushAt must not be written (it would make the settings page show "synced" and the 30s rate gate would swallow
        // the first real push after the restore). The state is marked restore@ separately, distinct from ok@.
        // inserted=0 (the cloud matches local / everything blocked by tombstones) no longer writes restore@ — it would look like
        // "a batch of data was just restored", making users think something lost had been recovered; restore-none@ is written instead to mean "no restore needed",
        // and the settings page tells them apart by prefix. Both start with restore: a restore ever executed = sync was ever configured.
        markVerifiedAgainstCurrentConfig()
        settings.setSyncLastStatus(
            (if (inserted > 0) "restore@" else "restore-none@") +
                TimeFormats.minute()
        )
        return inserted
    }


    // ===== First-pairing reconciliation (PR 2) =====

    /** Reconciliation preview: the difference between the two sides + the raw cloud snapshot + that snapshot's ETag (the later PUT reuses it without another GET) */
    data class ReconcilePreview(
        val stats: SyncReconcile.Stats,
        val cloudJson: String,
        val etag: String?,
    )

    /**
     * The three outcomes of the reconciliation probe. They **must** be separate:
     * - [NoCloud] the cloud has no file → a normal first upload
     * - [Ready] readable → show the panel
     * - [Corrupt] **the file is there but unreadable** → not a single character may be written
     *
     * Folding the three into "null" is the classic data-loss pattern: an unreadable v2 snapshot is taken as "no cloud backup"
     * and then wholly overwritten by the local snapshot, and the other device never sees the original content again. So a type is used here
     * rather than making the caller guess from `null`.
     */
    sealed interface ReconcileProbe {
        data object NoCloud : ReconcileProbe
        data class Ready(val preview: ReconcilePreview) : ReconcileProbe
        data class Corrupt(val raw: String, val reason: String) : ReconcileProbe
    }

    /** The specific reason it is unreadable. Wording lives only here so the two paths cannot diverge */
    private fun rejectReason(raw: String): String {
        if (!BackupCodec.looksLikeBackup(raw)) return "not_backup"
        // version is guaranteed non-null here: isRoundTrippable lets "no version" through
        val version = BackupCodec.parse(raw).version
        return "version:$version"
    }

    /**
     * Whether this cloud file can be **round-tripped losslessly** by this release: the structure is a backup and the version is within this release's capability
     * (an old format without a version is treated as round-trippable). Both automatic pushes and the reconciliation panel share this single criterion,
     * otherwise one path would block and the other overwrite anyway.
     */
    private fun isRoundTrippable(raw: String): Boolean {
        if (!BackupCodec.looksLikeBackup(raw)) return false
        val version = BackupCodec.parse(raw).version ?: return true
        // v1 reads as "deleted is empty" and upgrades to v2 on write-back — an upgrade that loses no semantics;
        // v2 is this release's format; v3 and later are unreadable in terms of whatever they add, and must be blocked.
        return version in 1..BackupCodec.BACKUP_VERSION
    }

    /**
     * Downloads the cloud snapshot and computes the difference. **No local write, no cloud write.**
     * Returns [ReconcileProbe.NoCloud] when unconfigured (the caller already tests isConfigured, so this does not repeat it).
     */
    suspend fun probeReconcile(): ReconcileProbe {
        if (!isConfigured()) return ReconcileProbe.NoCloud
        val url = SyncConfig.effectiveUrl(settings.syncUrl.first())
        val username = SyncConfig.effectiveUsername(settings.syncUsername.first())
        val password = getAppPassword()

        val snapshot = client.downloadWithMeta(url, BackupCodec.CLOUD_FILE_NAME, username, password)
        val body = snapshot.content?.takeIf { it.isNotBlank() } ?: return ReconcileProbe.NoCloud
        // The file is there but the structure is not a backup (error page / truncated / another format) → not a character may be written.
        // "parse yields 0 records" cannot be the test: a legal empty backup is also 0 records, and conflating them overwrites someone's data.
        // The criterion is **shared** with automatic pushes through isRoundTrippable; the two paths must not compute it separately
        if (!isRoundTrippable(body)) {
            return ReconcileProbe.Corrupt(body, rejectReason(body))
        }
        val parsed = BackupCodec.parse(body)
        // Cloud sync does not need "I recognise this number", it needs "I can round-trip it": read it in and write it back unchanged, with no semantics lost.
        // Only versions written by this release are accepted (plus the old format without a version). Using isKnownBackupVersion would let v2 through:
        // parse reads records only and buildBackup writes no deleted, so someone's v2 would be downgraded to v1 and written back to the cloud,
        // their deleted blocks silently vanish and deletion propagation stops working — no error, no warning, harder to spot than "unreadable".
        // Once PR 3 bumps BACKUP_VERSION to 2 and really reads/writes deleted, this verdict follows automatically.
        val local = recordDao.getRange("1970-01-01", "2999-12-31")
        val tombstones = settings.syncDeletedKeys.first()
        return ReconcileProbe.Ready(
            ReconcilePreview(
                stats = SyncReconcile.compute(local, parsed.records, tombstones),
                cloudJson = body,
                etag = snapshot.etag,
            )
        )
    }

    /**
     * The only way out for a paired device facing "the cloud is unreadable": probe again, **returning only if it is still unreadable**,
     * so the caller shows the panel; if another device has made it readable again (Ready) or the file is gone (NoCloud) it returns null
     * and the caller continues with a regular push instead of showing a corrupt panel with no content.
     *
     * This GET is sent only when the last state really was corrupt — the decision is independent of the ViewModel,
     * so it can be pinned at the manager layer (the UI layer has no coroutines-test and cannot be covered).
     *
     * **Network/server failures throw** (`downloadWithMeta` calls `error(...)` on a non-2xx): the caller must catch,
     * never call it bare from a gesture callback, or it crashes on the main thread.
     */
    suspend fun reprobeCorruptIfNeeded(): ReconcileProbe.Corrupt? {
        if (settings.syncLastStatus.first() != STATUS_FAIL_CORRUPT) return null
        return probeReconcile() as? ReconcileProbe.Corrupt
    }

    /**
     * The user insists on overwriting an unreadable cloud snapshot: save a copy first, then push.
     * Skipping the copy would bet that "the user does not need that unreadable data" — a bet we should not take.
     */
    suspend fun forceOverwriteCorrupt(raw: String): Boolean {
        // No copy, no overwrite. The cloud snapshot may hold records only another device has, and once it is overwritten
        // nothing can bring them back: silently continuing on a failed copy breaks the promise made two lines above.
        if (backupBeforeOverwrite(raw) == null) {
            settings.setSyncLastStatus("fail:backup")
            return false
        }
        // The user explicitly chose "overwrite anyway" on the panel: the only entrance allowed past "unreadable means no writing"
        return pushNow(force = true, allowOverwriteCorrupt = true)
    }


    /**
     * Executes the user's choice.
     *
     * - Merge: insert only cloud-only records (not ones deleted here) into local, then write the full local set back — **nothing is deleted**
     * - Local wins: save the old cloud snapshot as a local copy first, then overwrite the cloud with the full local set
     * - Cloud wins: save the old cloud snapshot as a local copy first, then rebuild local from the cloud (drop local-only records, let the cloud overwrite conflicts)
     */
    suspend fun applyReconcile(preview: ReconcilePreview, mode: SyncReconcile.Mode): Boolean {
        if (!isConfigured()) return false
        return pushMutex.withLock {
            try {
                when (mode) {
                    SyncReconcile.Mode.MERGE -> {
                        mergeCloudIntoLocal(preview.cloudJson)
                        uploadLocalSnapshot(preview.etag, preview.cloudJson)
                    }
                    SyncReconcile.Mode.LOCAL_WINS -> {
                        if (backupBeforeOverwrite(preview.cloudJson) == null) {
                            settings.setSyncLastStatus("fail:backup")
                            return@withLock false
                        }
                        uploadLocalSnapshot(preview.etag, preview.cloudJson)
                    }
                    SyncReconcile.Mode.CLOUD_WINS -> {
                        if (backupBeforeOverwrite(preview.cloudJson) == null) {
                            settings.setSyncLastStatus("fail:backup")
                            return@withLock false
                        }
                        applyCloudAsTruth(preview.cloudJson)
                    }
                }
                // The user has decided on the panel: only after that may automatic pushes run
                settings.setSyncFirstPairDone()
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: WebDavConflictException) {
                // The panel may stay open for a long time and another device pushed meanwhile: this is not a network problem, and the caller must re-run reconciliation.
                // The status string stores only the key: the data layer must not produce human language (English / Traditional Chinese users would see a Chinese sentence)
                settings.setSyncLastStatus("fail:conflict")
                throw e
            } catch (e: Exception) {
                // The panel's own failure, so the fallback key is "reconcile" rather than the push path's "io":
                // the status line must not put an exception's own sentence in front of the user either way
                settings.setSyncLastStatus("fail:" + failureKeyOf(e, fallback = "reconcile"))
                false
            }
        }
    }

    /** Overwrites the cloud with the full local set; the ETag comes from the reconciliation GET, with no extra request */
    private suspend fun uploadLocalSnapshot(expectedEtag: String?, cloudJson: String? = null) {
        val url = SyncConfig.effectiveUrl(settings.syncUrl.first())
        val username = SyncConfig.effectiveUsername(settings.syncUsername.first())
        val password = getAppPassword()
        val tombstonesAtStart = settings.syncDeletedKeys.first()
        val revivedAtStart = settings.syncRevivedKeys.first()
        val cacheAtStart = settings.syncDeletedCache.first()
        val records = recordDao.getRange("1970-01-01", "2999-12-31").inChronologicalOrder()
        val cloudParsed = cloudJson?.let { BackupCodec.parse(it) }
        val cloudDeleted = cloudParsed?.deleted ?: emptyList()
        val cache = cacheForRepair(cloudParsed?.version, cacheAtStart)
        val plan = prepareSnapshot(
            records, cloudDeleted, tombstonesAtStart, revivedAtStart, cache,
            history = cacheAtStart,
        )
        client.upload(
            url, BackupCodec.CLOUD_FILE_NAME,
            plan.json,
            username, password, expectedEtag = expectedEtag, cloudExists = true,
        )
        settings.clearSyncDeletedKeys(tombstonesAtStart)
        settings.setSyncDeletedCache(plan.cache)
        settings.setLastPushedBackupVersion(BackupCodec.BACKUP_VERSION)
        settings.setSyncRevivedKeys(settings.syncRevivedKeys.first() - plan.clearedRevived)
        settings.setSyncLastPushAt(AppClock.millis())
        settings.setSyncEverConfigured()
        markVerifiedAgainstCurrentConfig()
        settings.setSyncLastStatus(
            "ok@" + TimeFormats.minute()
        )
    }

    /**
     * Rebuilds local from the cloud: drop local-only records, overwrite conflicts with cloud content, add cloud-only ones.
     *
     * Deletions on the sync side do **not** write tombstones (v4 basis: a local record dropped because the cloud says so enters no tombstone, no cache, no deletion history),
     * otherwise the next push would send it back to the cloud and "obey the cloud" would hold only once.
     */
    private suspend fun applyCloudAsTruth(cloudJson: String) {
        val parsed = BackupCodec.parse(cloudJson)
        val cloudDeleted = parsed.deleted.associate { it.key to it.at }
        val cloudByKey = LinkedHashMap<String, BackupCodec.RecordData>()
        parsed.records.forEach {
            cloudByKey.putIfAbsent(RecordMerger.keyOf(it.reoilDate, it.mileage), it)
        }
        val local = recordDao.getRange("1970-01-01", "2999-12-31")
        val localKeys = HashSet<String>(local.size)
        val toDelete = mutableListOf<Long>()
        val toInsert = mutableListOf<KOiLRecordEntity>()
        local.forEach { r ->
            val key = RecordMerger.keyOf(r.reoilDate, r.mileage)
            localKeys.add(key)
            val c = cloudByKey[key]
            when {
                // Local only, or the cloud marks it deleted: follow the cloud → discard.
                // Sync-side deletions write no tombstone and enter no cache (otherwise the next push sends it back to the cloud
                // and "obey the cloud" holds only once)
                c == null -> toDelete.add(r.id)
                !SyncReconcile.sameContent(r, c) -> {            // Same key, different content: the cloud wins
                    toDelete.add(r.id)
                    toInsert.add(c.toEntity())
                }
            }
        }
        cloudByKey.forEach { (key, c) -> if (key !in localKeys) toInsert.add(c.toEntity()) }
        // Transaction: a process killed mid-way would leave a hole with neither old nor new rows, and the user would just see fewer records next time
        db.withTransaction {
            toDelete.forEach { recordDao.deleteById(it) }
            if (toInsert.isNotEmpty()) recordDao.insertAllIgnore(toInsert)
        }

        // The user just agreed to obey the cloud: revocation marks must be cleared, or the next push would re-drop the cloud's deletions
        settings.clearRevivedKeys()
        // Rebuild the cache from the cloud: otherwise the cache's "self-healing" on the next push would undo the deletions just obeyed.
        // Same-key entries still present in the cloud's records follow the records (data beats deletion)
        settings.setSyncDeletedCache(cloudDeleted.filterKeys { it !in cloudByKey })
        // This batch of local tombstones is now void: the cache is rebuilt from the cloud and records follow the cloud,
        // so keeping them would just occupy the 180-day window with keys that never take effect again
        settings.clearSyncDeletedKeys(settings.syncDeletedKeys.first())
        settings.setLastPushedBackupVersion(BackupCodec.BACKUP_VERSION)
        // Explicitly declare "configured": the tombstone verdict must not depend indirectly on lastStatus's "restore@" prefix —
        // a future status-copy change would silently disable tombstones and deleted records would be pulled back on the next push
        settings.setSyncEverConfigured()
        markVerifiedAgainstCurrentConfig()
        settings.setSyncLastStatus(
            "restore@" + TimeFormats.minute()
        )
    }

    /** Cloud copies saved before an overwrite (used by the settings page's "restore from a copy") */
    data class LocalBackup(
        val file: File,
        /** The UTC timestamp in the file name (trimming and ordering rely on it, so do not change its format) */
        val stamp: String,
        /** Display form: MM-dd HH:mm in local time (a raw UTC string is 8 hours off from when the user just acted) */
        val displayTime: String,
        val recordCount: Int,
        /**
         * How many records from this copy can still be added locally now.
         *
         * Reporting the total alone misleads: the copy holds "the full cloud before the overwrite", most of which is usually already local,
         * so restoring yields 0 new records and just says "no restore needed" — what the user perceives is "tapping did nothing".
         * -1 = the file is unreadable; 0 = everything already merged, only deletion value remains.
         */
        val mergeable: Int,
    )

    /** Converts the UTC timestamp in the file name to local readable time; returns it unchanged on parse failure (never swallow the information) */
    private fun formatBackupStamp(stamp: String): String =
        TimeFormats.parseFileStampUtc(stamp)?.let { TimeFormats.minute(it) } ?: stamp

    /** Lists the local copies, newest first. recordCount = -1 means the copy itself is unreadable */
    suspend fun listLocalBackups(): List<LocalBackup> = withContext(Dispatchers.IO) {
        // Fetch the full local set and the tombstones once each, not repeatedly inside the per-copy loop
        val local = recordDao.getRange("1970-01-01", "2999-12-31")
        val tombstones = RecordMerger.effectiveTombstones(
            settings.syncDeletedKeys.first().associateWith { 0L },
            settings.syncRevivedKeys.first(),
        )
        val dir = File(context.filesDir, "sync-backups")
        dir.listFiles { f: File -> f.name.startsWith(LOCAL_BACKUP_PREFIX) }
            ?.sortedByDescending { it.name }
            ?.map { f ->
                val text = try {
                    f.readText()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    ""
                }
                val parsed = if (BackupCodec.looksLikeBackup(text)) BackupCodec.parse(text) else null
                val stamp = f.name.removePrefix(LOCAL_BACKUP_PREFIX).removeSuffix(".json")
                LocalBackup(
                    file = f,
                    stamp = stamp,
                    displayTime = formatBackupStamp(stamp),
                    recordCount = parsed?.records?.size ?: -1,
                    // The same gate as "restore from cloud": keys blocked by tombstones do not count as addable
                    mergeable = parsed?.let { RecordMerger.missing(it.records, local, tombstones).size } ?: -1,
                )
            }
            .orEmpty()
    }

    /** Deletes a single copy; a missing file also counts as success (idempotent) */
    suspend fun deleteLocalBackup(backup: LocalBackup): Boolean = withContext(Dispatchers.IO) {
        runCatching { !backup.file.exists() || backup.file.delete() }.getOrDefault(false)
    }

    /** Clears every pre-overwrite copy, returning the number really deleted */
    suspend fun clearLocalBackups(): Int = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "sync-backups")
        dir.listFiles { f: File -> f.name.startsWith(LOCAL_BACKUP_PREFIX) }
            ?.count { runCatching { it.delete() }.getOrDefault(false) }
            ?: 0
    }

    /**
     * Restores from a copy: insert only, never delete locally (the same basis as "restore from cloud"). Returns the number inserted, or -1 when the copy is unreadable.
     * As with [restoreCommit], no concurrent push is allowed during a restore.
     */
    suspend fun restoreFromLocalBackup(backup: LocalBackup): Int = withContext(Dispatchers.IO) {
        pushMutex.withLock { restoreFromLocalBackupLocked(backup) }
    }

    private suspend fun restoreFromLocalBackupLocked(backup: LocalBackup): Int {
        val records = try {
            BackupCodec.parse(backup.file.readText()).records
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return -1
        }
        // Keys deleted here are not revived: the same tombstone gate as a cloud restore
        val tombstones = settings.syncDeletedKeys.first()
        val pending = RecordMerger.withoutTombstones(records, tombstones)
        if (pending.isEmpty()) return 0
        return recordDao.insertAllIgnore(pending.map { it.toEntity() }).count { it != -1L }
    }

    /**
     * Before a destructive overwrite, save the old cloud snapshot as a local copy (`koil_backup.before-<UTC>.json`), keeping only the latest 3.
     * An overwrite is irreversible: once a local-only record is covered by the cloud version, it is unrecoverable without a copy.
     */
    internal suspend fun backupBeforeOverwrite(cloudJson: String): File? = withContext(Dispatchers.IO) {
        try {
            val dir = File(context.filesDir, "sync-backups").apply { mkdirs() }
            // UTC + millis: two taps within one second must not overwrite each other, or "keep the latest 3" would degrade into one
            val stamp = TimeFormats.fileStampUtc()
            var file = File(dir, LOCAL_BACKUP_PREFIX + "$stamp.json")
            var seq = 1
            while (file.exists()) {
                seq++
                file = File(dir, LOCAL_BACKUP_PREFIX + "$stamp-$seq.json")
            }
            file.writeText(cloudJson)
            val kept = dir.listFiles { f -> f.name.startsWith(LOCAL_BACKUP_PREFIX) }
                ?.sortedBy { it.name }
                .orEmpty()
            // Keep the latest 3: sort ascending by file name (which contains the timestamp) and delete the earliest
            if (kept.size > 3) kept.dropLast(3).forEach { it.delete() }
            file
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** Automatic first-pull restore: empty local database and configured → restore directly (the all-valid merge preview case) */
    private suspend fun startupCheck() {
        try {
            val configured = isConfigured()
            if (!configured) return
            if (recordDao.count() == 0) {
                val preview = restorePreview()
                if (preview?.valid?.isNotEmpty() == true) {
                    restoreCommit(preview)
                }
                // Local empty but tombstones non-empty: the corresponding cloud records were deleted here and must not be
                // auto-restored by startupCheck. When every record is covered by tombstones preview.valid is empty,
                // and an empty/remaining snapshot is pushed here to clear the tombstones and mirror the local deletions to the cloud.
                if (settings.syncDeletedKeys.first().isNotEmpty()) {
                    pushWithRetry()
                }
            } else {
                // Local data present: re-push once if the last push failed (failure retry, not the restore path).
                // The same gate as the change subscription: no automatic push before the first pairing is reconciled.
                val lastStatus = settings.syncLastStatus.first()
                val paired = settings.syncFirstPairDone.first()
                if (lastStatus.startsWith("fail:") && autoPushAllowed(configured, paired)) {
                    pushWithRetry()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A failed startup check does not block startup; the next record change / manual backup retries automatically.
            // Still worth one line: the retry is automatic, so without this a permanently failing startup check looks
            // exactly like "there was nothing to push" (audit B1)
            Log.w("KOiL", "cloud sync startup check failed: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    // ===== Change subscription =====

    private suspend fun recordChangeCollector() {
        // Uses Room's table invalidation flow — it emits only a "set of table names" signal when koil_record is written,
        // running no query and materialising no entity, avoiding observeAll() pulling the whole table into List<Entity>
        // and then distinctUntilChanged() comparing the list with a full equals (O(n) object comparisons and O(n) allocations per write).
        // The invalidation flow fires on insert/update/delete, a fuller semantics than "row count changed" (editing a record pushes too).
        // onStart emits once extra: the invalidation flow does not emit an initial value on subscribe like observeAll, so this adds it explicitly,
        // realising "check once per launch whether the cloud needs a push" (internally throttled by the 30s minimum interval).
        db.invalidationTracker.createFlow("koil_record")
            .onStart { emit(setOf("koil_record")) }
            .debounce(RECORD_DEBOUNCE_MS)
            // Emits only a "something changed" signal and lets pushRequestLoop handle the throttle wait / failure re-push;
            // calling pushIfAllowed directly inside collect would drop events within 30s and never resend them.
            .collect { pushRequests.trySend(Unit) }
    }
}
