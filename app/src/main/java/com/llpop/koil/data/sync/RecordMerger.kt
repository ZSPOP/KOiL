package com.llpop.koil.data.sync

import com.llpop.koil.data.local.entity.KOiLRecordEntity

/**
 * Difference merge before a cloud-sync push.
 *
 * The composite key (reoilDate, mileage) matches the CSV import and restore-preview basis.
 * [tombstones] are record keys deleted locally but not yet pushed: they must be skipped when merging,
 * otherwise "device A deleted a record and the cloud's old snapshot pulls it back on push" would make it undeletable forever.
 * Duplicate same-key records inside a cloud snapshot keep only one.
 */
object RecordMerger {

    fun keyOf(reoilDate: String, mileage: Double): String = "$reoilDate|$mileage"

    /** Whether this record belongs to a deletion tombstone not yet pushed from this device. Restore preview and commit must both pass through it. */
    fun isTombstoned(reoilDate: String, mileage: Double, tombstones: Set<String>): Boolean =
        keyOf(reoilDate, mileage) in tombstones

    /** Filters tombstone keys out of a cloud snapshot; returns the records eligible for restoring. */
    fun withoutTombstones(
        records: List<BackupCodec.RecordData>,
        tombstones: Set<String>,
    ): List<BackupCodec.RecordData> {
        if (records.isEmpty() || tombstones.isEmpty()) return records
        return records.filterNot { isTombstoned(it.reoilDate, it.mileage, tombstones) }
    }

    // ===== Deletion propagation (snapshot v2) =====

    /**
     * Merges the three deletion sources: local tombstones (no timestamp, counted at [now]), the cloud's `deleted`, and the local cache.
     * **The later `at` wins per key** — the earlier one is already overridden and keeping it only removes one key and misses another.
     */
    fun mergeTombstones(
        local: Set<String>,
        cloud: List<BackupCodec.DeletedEntry>,
        cache: Map<String, Long>,
        now: Long,
    ): Map<String, Long> {
        val out = HashMap<String, Long>(local.size + cloud.size + cache.size)
        cache.forEach { (key, at) -> out[key] = at }
        cloud.forEach { e -> out[e.key] = maxOf(out[e.key] ?: Long.MIN_VALUE, e.at) }
        local.forEach { key -> if (key !in out) out[key] = now }
        return out
    }

    /**
     * Effective tombstones = (local ∪ cloud ∪ cache) − revocations. The order is fixed: a revocation always outranks a tombstone.
     * This is the only place doing that filtering, and both the read path (merge / restore preview) and the write path (push) take from it;
     * the moment they compute it separately you get "skipped when pulling, written back when pushing".
     */
    fun effectiveTombstones(merged: Map<String, Long>, revived: Set<String>): Set<String> =
        merged.keys - revived

    /** Keys hit by the cloud's `deleted` that still have local records: data beats deletion, recorded as a revocation (a revived record can be deleted again, a lost one cannot be recovered) */
    fun dataWinsOverDeletion(merged: Map<String, Long>, localKeys: Set<String>, revived: Set<String>): Set<String> =
        merged.keys.filter { it in localKeys && it !in revived }.toSet()

    fun missing(
        cloud: List<BackupCodec.RecordData>,
        local: List<KOiLRecordEntity>,
        tombstones: Set<String> = emptySet(),
    ): List<KOiLRecordEntity> {
        if (cloud.isEmpty()) return emptyList()
        val known = HashSet<Pair<String, Double>>(local.size + cloud.size + tombstones.size)
        local.forEach { known.add(it.reoilDate to it.mileage) }
        return cloud.mapNotNull { r ->
            val key = r.reoilDate to r.mileage
            when {
                key in known -> null
                isTombstoned(r.reoilDate, r.mileage, tombstones) -> null
                else -> {
                    known.add(key)
                    r.toEntity()
                }
            }
        }
    }
}
