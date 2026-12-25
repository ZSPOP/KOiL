package com.llpop.koil.data.sync

import com.llpop.koil.data.local.entity.KOiLRecordEntity

/**
 * First-pairing reconciliation: **compute only, never write**. On the first sync with a non-empty database the old implementation pushed silently — users knew
 * neither what happened nor that the cloud records missing locally would be overwritten. Here the difference between the two sides is computed and handed to the user.
 *
 * What the panel shows: `both` (same key on both sides), `cloudOnly` (cloud only, **tombstones must be subtracted** or "merge" becomes
 * another delete-and-revive entrance), `localOnly` (local only), `conflict` (same key, different content, ⊆ both),
 * plus `tombstoneSkipped` (keys the cloud has and this device already deleted). Why that class must be separate: after subtracting tombstones
 * `both + cloudOnly + localOnly` cannot equal the key union (the filtered keys belong to neither side), and only by listing the skipped count does
 * `both+K+T+S = union` hold, letting the panel say "there are N cloud records that will not come back because you deleted them here".
 */
object SyncReconcile {

    /** The user's three-way choice on the panel */
    enum class Mode { MERGE, LOCAL_WINS, CLOUD_WINS }

    data class Stats(
        val localCount: Int,
        val cloudCount: Int,
        val bothCount: Int,
        val cloudOnlyCount: Int,
        val localOnlyCount: Int,
        val conflictCount: Int,
        val tombstoneSkippedCount: Int,
        val unionCount: Int,
    ) {
        /** Partition self-check: four classes + tombstone skips = the key union. This equation proves no key is counted twice or missed */
        val partitioned: Boolean
            get() = bothCount + cloudOnlyCount + localOnlyCount + tombstoneSkippedCount == unionCount

        /** The two sides are identical: no merge action needed */
        val identical: Boolean
            get() = cloudOnlyCount == 0 && localOnlyCount == 0 && conflictCount == 0

        /** Whether merging would touch data (only adds, never removes: only cloud-only records are inserted) */
        val mergeInserts: Int get() = cloudOnlyCount
    }

    fun compute(
        local: List<KOiLRecordEntity>,
        cloud: List<BackupCodec.RecordData>,
        tombstones: Set<String>,
    ): Stats {
        // Multiple rows for one key: only the first counts (the table has a unique reoilDate+mileage index, so this is not expected)
        val localByKey = LinkedHashMap<String, KOiLRecordEntity>(local.size)
        local.forEach { localByKey.putIfAbsent(RecordMerger.keyOf(it.reoilDate, it.mileage), it) }
        val cloudByKey = LinkedHashMap<String, BackupCodec.RecordData>(cloud.size)
        cloud.forEach {
            val key = RecordMerger.keyOf(it.reoilDate, it.mileage)
            cloudByKey.putIfAbsent(key, it)
        }

        val bothKeys = localByKey.keys.intersect(cloudByKey.keys)
        val localOnlyKeys = localByKey.keys - cloudByKey.keys
        val cloudOnlyRaw = cloudByKey.keys - localByKey.keys
        // A tombstone outranks "cloud only": a key deleted here and not yet pushed must not count as a record to pull back
        val skipped = cloudOnlyRaw.filter { it in tombstones }.toSet()
        val cloudOnlyKeys = cloudOnlyRaw - skipped

        val conflicts = bothKeys.count { key ->
            val l = localByKey.getValue(key)
            val c = cloudByKey.getValue(key)
            !sameContent(l, c)
        }

        return Stats(
            localCount = localByKey.size,
            cloudCount = cloudByKey.size,
            bothCount = bothKeys.size,
            cloudOnlyCount = cloudOnlyKeys.size,
            localOnlyCount = localOnlyKeys.size,
            conflictCount = conflicts,
            tombstoneSkippedCount = skipped.size,
            unionCount = (localByKey.keys + cloudByKey.keys).size,
        )
    }

    /**
     * Content comparison after the same key (date + mileage).
     * Only the 9 base fields persisted in the database are compared: derived fields in the cloud snapshot such as distance/oilConsumption are recomputed locally,
     * and comparing them would report "derived precision differences" as conflicts.
     */
    fun sameContent(local: KOiLRecordEntity, cloud: BackupCodec.RecordData): Boolean =
        local.mileage == cloud.mileage &&
            local.oilAmount == cloud.oilAmount &&
            local.payableAmount == cloud.payableAmount &&
            local.actualAmount == cloud.actualAmount &&
            local.oilPrice == cloud.oilPrice &&
            local.oilGrade == cloud.oilGrade &&
            local.province == cloud.province &&
            local.source == cloud.source &&
            local.isFullTank == cloud.isFullTank
}

/**
 * The gate for automatic pushing: background-change triggers and launch re-pushes must all pass through it.
 *
 * "Configuration complete" alone is not enough — at the moment the user has just enabled sync and the reconciliation panel is still open the configuration is complete,
 * so an automatic push would merge and write back both sides before the user chooses, defeating all three options on the panel.
 * The first reconciliation's completion marker reuses [com.llpop.koil.data.settings.AppSettings.syncEverConfigured]:
 * once the user chooses on the panel, MERGE / LOCAL_WINS go through uploadLocalSnapshot and CLOUD_WINS goes through
 * applyCloudAsTruth; both set the marker and complete their write, so this gate only blocks the automatic path and never deadlocks the flow.
 */
fun autoPushAllowed(configured: Boolean, firstPairDone: Boolean): Boolean =
    configured && firstPairDone
