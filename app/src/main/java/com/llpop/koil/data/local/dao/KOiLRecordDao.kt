package com.llpop.koil.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.llpop.koil.data.local.entity.KOiLRecordEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface KOiLRecordDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(record: KOiLRecordEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(records: List<KOiLRecordEntity>)

    /**
     * Batch import: one transactional batch insert that skips rows hitting the (reoilDate,mileage) unique index (IGNORE,
     * no whole-batch rollback). Returns each rowId, -1 meaning ignored, so the caller can count the real inserts.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(records: List<KOiLRecordEntity>): List<Long>

    @Update
    suspend fun update(record: KOiLRecordEntity)

    @Query("DELETE FROM koil_record WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM koil_record WHERE id = :id")
    suspend fun getById(id: Long): KOiLRecordEntity?

    @Query("SELECT * FROM koil_record ORDER BY reoilDate DESC, id DESC")
    fun observeAll(): Flow<List<KOiLRecordEntity>>

    // getPage / getFirstPage removed — the list page uses a full Flow + LazyColumn, so cursor pagination has no caller.
    // Room still generates a Dao implementation and query validation for them, making it pure dead code.

    /** The latest record by date and same-day mileage (for "last fill-up" and similar) */
    @Query("SELECT * FROM koil_record ORDER BY reoilDate DESC, mileage DESC, id DESC LIMIT 1")
    suspend fun getLatest(): KOiLRecordEntity?

    /** Live observation of the latest record (the home page's "last fill-up" card stays subscribed and refreshes on any add/edit/delete) */
    @Query("SELECT * FROM koil_record ORDER BY reoilDate DESC, mileage DESC, id DESC LIMIT 1")
    fun observeLatest(): Flow<KOiLRecordEntity?>

    /**
     * Total amount paid in a range (the home page's "fuel cost this month / last month").
     * The range is left-closed and right-open [start, end), and the argument is a yyyy-MM-dd string — the column already has a reoilDate index,
     * lexicographic order equals time order, so it is an indexed range scan and never reads the whole table.
     * SUM returns NULL for an empty range, hence Double?, and callers treat it as 0.0.
     */
    @Query("SELECT SUM(actualAmount) FROM koil_record WHERE reoilDate >= :start AND reoilDate < :end")
    fun observeActualSum(start: String, end: String): Flow<Double?>

    /**
     * The one-shot version of the range total (left-closed, right-open, using the reoilDate index); NULL for an empty range.
     * For one-off computations such as notifications / the monthly report — they live outside the UI lifecycle and need no Flow subscription.
     */
    @Query("SELECT SUM(actualAmount) FROM koil_record WHERE reoilDate >= :start AND reoilDate < :end")
    suspend fun sumActual(start: String, end: String): Double?

    /** The earliest record by date and same-day mileage (for first-baseline validation; editing excludes the target itself) */
    @Query("SELECT * FROM koil_record ORDER BY reoilDate ASC, mileage ASC, id ASC LIMIT 1")
    suspend fun getEarliest(): KOiLRecordEntity?

    /** The chronologically last record before a given date (< date): the previous date's largest mileage */
    @Query(
        "SELECT * FROM koil_record WHERE reoilDate < :date " +
            "ORDER BY reoilDate DESC, mileage DESC, id DESC LIMIT 1",
    )
    suspend fun getBeforeDate(date: String): KOiLRecordEntity?

    /** The chronologically first record after a given date (> date): the next date's smallest mileage */
    @Query(
        "SELECT * FROM koil_record WHERE reoilDate > :date " +
            "ORDER BY reoilDate ASC, mileage ASC, id ASC LIMIT 1",
    )
    suspend fun getAfterDate(date: String): KOiLRecordEntity?

    /** All records of a given date in physical mileage order (duplicate test + dynamic mileage neighbours) */
    @Query("SELECT * FROM koil_record WHERE reoilDate = :date ORDER BY mileage ASC, id ASC")
    suspend fun getSameDayRecords(date: String): List<KOiLRecordEntity>

    /** All records of a given date excluding a given id, ordered by mileage for edit validation */
    @Query(
        "SELECT * FROM koil_record WHERE reoilDate = :date AND id != :excludeId " +
            "ORDER BY mileage ASC, id ASC",
    )
    suspend fun getSameDayRecordsExcluding(date: String, excludeId: Long): List<KOiLRecordEntity>

    /** Exact same-day same-mileage duplicate detection (pre-check) */
    @Query("SELECT COUNT(*) FROM koil_record WHERE reoilDate = :date AND mileage = :mileage")
    suspend fun countSameDayMileage(date: String, mileage: Double): Int


    /**
     * Records within a date range, left-closed right-open (`>= start`, `< end`) — the same window as [sumActual].
     * The two used to disagree (this one included `end`), so a caller passing a month's last day got one extra day of
     * records compared with the totals; every current caller spans `1970-01-01..2999-12-31`, where the two are equal,
     * but the window is stated once and in one direction so a future month-range call cannot silently differ.
     */
    @Query(
        "SELECT * FROM koil_record WHERE reoilDate >= :start AND reoilDate < :end " +
            "ORDER BY reoilDate ASC, mileage ASC, id ASC",
    )
    suspend fun getRange(start: String, end: String): List<KOiLRecordEntity>

    @Query("SELECT COUNT(*) FROM koil_record")
    suspend fun count(): Int

    /**
     * Aggregates for the diagnostic report: how many records, the date bounds and how many months they span.
     *
     * Deliberately a projection rather than rows handed to the caller: the report is meant to be pasted into a chat,
     * so the query can only ever return these four numbers and no record content can leak through a later edit.
     */
    @Query(
        "SELECT COUNT(*) AS count, MIN(reoilDate) AS earliest, MAX(reoilDate) AS latest, " +
            "COUNT(DISTINCT substr(reoilDate, 1, 7)) AS months FROM koil_record",
    )
    suspend fun diagnosticTotals(): DiagnosticTotals
}
