package com.llpop.koil.data.local

import android.util.Log
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.data.sync.RecordMerger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * The only entry point for **user writes** (cloud-sync database writes bypass it and use the bare DAO).
 *
 * The reason for the split: the tombstone/revocation markers should only ever be triggered by a human action.
 * - a user add/edit hitting a tombstone → set a revocation mark (a revocation outranks a tombstone: "deleted by mistake, re-entered" must not be deleted on the spot);
 * - a user delete → write a tombstone + clear that key's revocation mark;
 * - a sync insert / sync-side delete → not a single marker may be left (otherwise the next push would send those changes up as this device's claim).
 *
 * Writes only, never reads: query paths go straight to the DAO, and one more forwarding layer would only add call sites without benefit.
 */
class RecordStore(
    private val dao: KOiLRecordDao,
    private val settings: AppSettings,
) {

    /** A user adds one record. Hitting a tombstone (deleted then re-entered) sets a revocation mark */
    suspend fun insert(record: KOiLRecordEntity): Long {
        markRevivedIfTombstoned(listOf(record))
        return dao.insert(record)
    }

    /** A user batch-writes (CSV import, backup restore). A duplicate same-key row is ignored */
    suspend fun insertAll(entities: List<KOiLRecordEntity>): Int {
        if (entities.isEmpty()) return 0
        markRevivedIfTombstoned(entities)
        return dao.insertAllIgnore(entities).count { it != -1L }
    }

    /** A user edit. The date/mileage may have changed, so the revocation verdict uses the "new key" */
    suspend fun update(record: KOiLRecordEntity) {
        markRevivedIfTombstoned(listOf(record))
        dao.update(record)
    }

    /**
     * A user delete. A tombstone is kept only after a successful cloud-sync push (otherwise it accumulates meaninglessly).
     *
     * **The order must not be reversed**: delete the record first, then write the tombstone. Reversed, a process killed between the two steps leaves
     * the inconsistent state "tombstone present + record still there" — the sync side's [RecordMerger.dataWinsOverDeletion]
     * sees the record still local, registers the tombstone just written as a "revocation", and drops the cloud deletion on the next push,
     * so this deletion is revoked permanently and the user can never delete the record again.
     *
     * With the current order, a crash or a failed tombstone write leaves "the cloud still has it, the local database has no tombstone":
     * the next push merges the cloud snapshot into local, judges it as "in the cloud, not local, never deleted",
     * and inserts it back — the deletion is effectively revoked. So a failed tombstone write must be reported to the caller truthfully
     * (see the return value); it is neither a failed deletion nor a silent success.
     */
    suspend fun delete(record: KOiLRecordEntity): DeleteOutcome = deleteWith(
        record = record,
        everConfigured = { settings.syncEverConfigured.first() },
        writeTombstone = { settings.markRecordDeleted(record.reoilDate, record.mileage) },
    )

    /**
     * An injectable implementation for [delete]: the two IO actions come from the caller, while "how many retries, what failure to report" stays here.
     * With this seam the test can construct "the tombstone write fails" directly without faking a whole [AppSettings].
     *
     * The two lambdas are not default parameters of [delete] so the call contract stays a single `delete(record)` shape,
     * and the injection point opens only to same-module tests.
     */
    internal suspend fun deleteWith(
        record: KOiLRecordEntity,
        everConfigured: suspend () -> Boolean,
        writeTombstone: suspend () -> Unit,
    ): DeleteOutcome {
        dao.deleteById(record.id)
        // The record is already gone from the database at this point: what remains only decides "when the cloud copy is dropped".
        // A failed write must not report a failed deletion (the record really was deleted, and reporting failure would contradict the list),
        // but neither may it count as full success (a lost tombstone would merge the record back on the next push), so SyncMarkFailed is returned separately.
        repeat(TOMBSTONE_ATTEMPTS) { attempt ->
            try {
                // The verdict reads the hasEverConfiguredSync marker: "URL non-empty + username non-empty" is defeated by the built-in default address;
                // a device that never configured cloud sync needs no tombstone and counts as success
                if (!everConfigured()) return DeleteOutcome.Deleted
                writeTombstone()
                return DeleteOutcome.Deleted
            } catch (e: CancellationException) {
                // A suspension-point cancellation must propagate and not be swallowed as a "failed write"
                throw e
            } catch (e: Exception) {
                Log.w(
                    "KOiL",
                    "delete tombstone write failed (${attempt + 1}/$TOMBSTONE_ATTEMPTS): " +
                        "${e.javaClass.simpleName} ${e.message}",
                )
                // Yield between the two attempts: if the first failure is a DataStore concurrent-write race, an immediate retry very likely fails too
                if (attempt < TOMBSTONE_ATTEMPTS - 1) delay(TOMBSTONE_RETRY_DELAY_MS)
            }
        }
        return DeleteOutcome.SyncMarkFailed
    }

    /**
     * Sets a revocation mark only for records that **hit a tombstone**.
     * A record never deleted should not enter this set — every extra key means one more cloud deletion dropped on push,
     * and that deletion was a real action on another device.
     */
    private suspend fun markRevivedIfTombstoned(entities: List<KOiLRecordEntity>) {
        val tombstones = settings.syncDeletedKeys.first()
        if (tombstones.isEmpty()) return
        entities.forEach { r ->
            val key = RecordMerger.keyOf(r.reoilDate, r.mileage)
            if (key in tombstones) settings.markRecordRevived(key)
        }
    }

    private companion object {
        /** Tombstone write attempts: the first plus one retry */
        const val TOMBSTONE_ATTEMPTS = 2

        /** Interval between the two attempts: sidestepping the transient race of concurrent DataStore writes */
        const val TOMBSTONE_RETRY_DELAY_MS = 50L
    }
}

/**
 * Deletion result. A failed row delete still throws; this only distinguishes "was the tombstone written".
 *
 * The two failure kinds mean completely different things to the user:
 * - row delete failed = the record is still there, it can be retried, and the UI says "delete failed"
 * - tombstone failed = the record is already deleted but cloud sync does not know, and the next push may merge it back, so the UI must say so
 */
enum class DeleteOutcome {
    /** Row deleted and the tombstone written (or cloud sync was never configured and none was needed) */
    Deleted,

    /** Row deleted but the tombstone failed twice: the next sync may bring this record back */
    SyncMarkFailed,
}
