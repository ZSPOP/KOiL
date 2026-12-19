package com.llpop.koil

import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.data.sync.BackupCodec
import com.llpop.koil.data.sync.RecordMerger
import com.llpop.koil.data.sync.SyncReconcile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-computation regression of the first-pairing reconcile (review items 1/2 of PR 2):
 * - K must subtract tombstones: keys deleted locally but still in the cloud must not count as "cloud-only records to pull back";
 * - the four classes + tombstone skips = the key union, with conflicts ⊆ keys present on both sides.
 */
class SyncReconcileTest {

    private fun local(
        date: String,
        km: Double,
        amount: Double = 40.0,
        price: Double? = 8.00,
        grade: String? = "92",
        province: String? = "\u5E7F\u4E1C",
        source: String? = "entry_page",
        full: Boolean = true,
    ) = KOiLRecordEntity(
        reoilDate = date,
        mileage = km,
        oilAmount = amount,
        payableAmount = amount * (price ?: 8.0),
        actualAmount = amount * (price ?: 8.0),
        oilPrice = price,
        oilGrade = grade,
        province = province,
        source = source,
        isFullTank = full,
    )

    private fun cloud(
        date: String,
        km: Double,
        amount: Double = 40.0,
        price: Double? = 8.00,
        grade: String? = "92",
        province: String? = "\u5E7F\u4E1C",
        source: String? = "entry_page",
        full: Boolean = true,
    ) = BackupCodec.RecordData(
        reoilDate = date,
        mileage = km,
        oilAmount = amount,
        payableAmount = amount * (price ?: 8.0),
        actualAmount = amount * (price ?: 8.0),
        oilPrice = price,
        oilGrade = grade,
        province = province,
        source = source,
        isFullTank = full,
    )

    @Test
    fun `three deleted locally and still in the cloud — K must be zero, not three`() {
        val deletedDates = listOf("2026-01-01", "2026-01-02", "2026-01-03")
        val tombstones = deletedDates.map { RecordMerger.keyOf(it, 1000.0) }.toSet()
        val cloudRecords = deletedDates.map { cloud(it, 1000.0) } + listOf(cloud("2026-01-04", 2000.0))

        val stats = SyncReconcile.compute(
            local = listOf(local("2026-01-05", 3000.0)),
            cloud = cloudRecords,
            tombstones = tombstones,
        )

        // the three deleted ones do not count as cloud-only, only as "deleted, skipped"
        assertEquals(3, stats.tombstoneSkippedCount)
        // of the 4 cloud entries, 3 are blocked by tombstones → K leaves only 1 (not 4)
        assertEquals(1, stats.cloudOnlyCount)
        assertTrue(stats.partitioned)
    }

    @Test
    fun `tombstones mixed into cloud-only keys — only undeleted ones count towards K`() {
        val tombstones = setOf(RecordMerger.keyOf("2026-02-01", 500.0))
        val stats = SyncReconcile.compute(
            local = listOf(local("2026-02-02", 600.0)),
            cloud = listOf(
                cloud("2026-02-01", 500.0),   // deleted
                cloud("2026-02-03", 700.0),   // genuinely cloud-only
            ),
            tombstones = tombstones,
        )
        assertEquals(1, stats.cloudOnlyCount)
        assertEquals(1, stats.tombstoneSkippedCount)
        assertEquals(1, stats.localOnlyCount)
        assertEquals(0, stats.bothCount)
        assertTrue(stats.partitioned)
    }

    @Test
    fun `the four classes plus tombstone skips equal the key union`() {
        val tombstones = setOf(RecordMerger.keyOf("2026-03-05", 1500.0))
        val localRecords = listOf(
            local("2026-03-01", 1100.0),                    // on both sides, identical content
            local("2026-03-02", 1200.0, amount = 30.0),     // on both sides, different content
            local("2026-03-03", 1300.0),                    // local only
        )
        val cloudRecords = listOf(
            cloud("2026-03-01", 1100.0),
            cloud("2026-03-02", 1200.0, amount = 40.0),
            cloud("2026-03-04", 1400.0),                    // cloud only
            cloud("2026-03-05", 1500.0),                    // in the cloud, deleted locally
        )

        val stats = SyncReconcile.compute(localRecords, cloudRecords, tombstones)

        assertEquals(2, stats.bothCount)
        assertEquals(1, stats.conflictCount)
        assertEquals(1, stats.cloudOnlyCount)
        assertEquals(1, stats.localOnlyCount)
        assertEquals(1, stats.tombstoneSkippedCount)
        assertEquals(5, stats.unionCount)
        // the equation itself is the proof that "no key was counted twice or missed"
        assertEquals(
            stats.unionCount,
            stats.bothCount + stats.cloudOnlyCount + stats.localOnlyCount + stats.tombstoneSkippedCount,
        )
        assertTrue(stats.partitioned)
    }

    @Test
    fun `conflicts are a subset of keys on both sides and cannot exceed M`() {
        val stats = SyncReconcile.compute(
            local = listOf(local("2026-04-01", 100.0, amount = 10.0)),
            cloud = listOf(cloud("2026-04-01", 100.0, amount = 20.0)),
            tombstones = emptySet(),
        )
        assertEquals(1, stats.bothCount)
        assertEquals(1, stats.conflictCount)
        assertTrue(stats.conflictCount <= stats.bothCount)
    }

    @Test
    fun `identical content means no conflict`() {
        val stats = SyncReconcile.compute(
            local = listOf(local("2026-05-01", 100.0)),
            cloud = listOf(cloud("2026-05-01", 100.0)),
            tombstones = emptySet(),
        )
        assertEquals(1, stats.bothCount)
        assertEquals(0, stats.conflictCount)
        assertTrue(stats.identical)
    }

    @Test
    fun `any basic field differing counts as a conflict`() {
        val base = local("2026-06-01", 100.0)
        val variants = listOf(
            cloud("2026-06-01", 100.0, amount = 41.0),
            cloud("2026-06-01", 100.0, price = 8.10),
            cloud("2026-06-01", 100.0, grade = "95"),
            cloud("2026-06-01", 100.0, province = "\u6E56\u5357"),
            cloud("2026-06-01", 100.0, source = "backfill_modal"),
            cloud("2026-06-01", 100.0, full = false),
        )
        variants.forEach { v ->
            statsOf(base, v).let { assertEquals(1, it.conflictCount) }
        }
    }

    private fun statsOf(l: KOiLRecordEntity, c: BackupCodec.RecordData) =
        SyncReconcile.compute(listOf(l), listOf(c), emptySet())

    @Test
    fun `both sides empty — the union is zero`() {
        val stats = SyncReconcile.compute(emptyList(), emptyList(), emptySet())
        assertEquals(0, stats.unionCount)
        assertEquals(0, stats.conflictCount)
        assertTrue(stats.partitioned)
        assertTrue(stats.identical)
    }

    @Test
    fun `only local or only cloud`() {
        val onlyLocal = SyncReconcile.compute(listOf(local("2026-07-01", 100.0)), emptyList(), emptySet())
        assertEquals(1, onlyLocal.localOnlyCount)
        assertEquals(0, onlyLocal.cloudOnlyCount)
        assertEquals(0, onlyLocal.bothCount)

        val onlyCloud = SyncReconcile.compute(emptyList(), listOf(cloud("2026-07-02", 200.0)), emptySet())
        assertEquals(1, onlyCloud.cloudOnlyCount)
        assertEquals(0, onlyCloud.localOnlyCount)
        assertEquals(0, onlyCloud.bothCount)
    }

    @Test
    fun `a duplicated key counts once and must not inflate the union`() {
        val stats = SyncReconcile.compute(
            local = listOf(local("2026-08-01", 100.0), local("2026-08-01", 100.0, amount = 50.0)),
            cloud = listOf(cloud("2026-08-01", 100.0), cloud("2026-08-01", 100.0, amount = 60.0)),
            tombstones = emptySet(),
        )
        assertEquals(1, stats.unionCount)
        assertEquals(1, stats.bothCount)
        assertEquals(1, stats.localCount)
        assertEquals(1, stats.cloudCount)
    }

    @Test
    fun `the merge only adds, never removes — cloud-only is exactly the insert count`() {
        val tombstones = setOf(RecordMerger.keyOf("2026-09-03", 300.0))
        val stats = SyncReconcile.compute(
            local = listOf(local("2026-09-01", 100.0)),
            cloud = listOf(
                cloud("2026-09-01", 100.0),
                cloud("2026-09-02", 200.0),
                cloud("2026-09-03", 300.0),
            ),
            tombstones = tombstones,
        )
        assertEquals(1, stats.mergeInserts)
        assertFalse(stats.mergeInserts < 0)
    }
}
