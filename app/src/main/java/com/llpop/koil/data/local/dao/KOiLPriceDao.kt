package com.llpop.koil.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.llpop.koil.data.local.entity.KOiLPriceEntity
import kotlinx.coroutines.flow.Flow

/** The grouped projection of [KOiLPriceDao.provinceDateCounts]: province name + the number of effective dates covered */
data class ProvinceDateCount(
    val province: String,
    val dateCount: Int,
)

/** Per-grade row count projection for diagnostics */
data class GradeRowCount(
    val grade: String,
    val rowCount: Int,
)

@Dao
interface KOiLPriceDao {

    /**
     * The effective date of the most recent **[non-stranded adjustment]** (windows are nationwide and identical across provinces; a stranded round does not reset the valuation base).
     *
     * MAX rather than `ORDER BY effectiveDate DESC LIMIT 1`: the latter sorts every matching row before taking the head,
     * while MAX just scans for the maximum, saving the sort and the list allocation. The primary key is (province, grade, effectiveDate)
     * and isStranded is not one of its columns, so both routes scan, but at different costs.
     */
    @Query("SELECT MAX(effectiveDate) FROM koil_prices WHERE isStranded = 0")
    suspend fun getLatestNonStrandedEffectiveDate(): String?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(prices: List<KOiLPriceEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(price: KOiLPriceEntity)

    @Query("DELETE FROM koil_prices")
    suspend fun clear()

    /** The price for a given province + grade + effective date */
    @Query(
        "SELECT * FROM koil_prices WHERE province = :province AND grade = :grade " +
            "AND effectiveDate = :date LIMIT 1"
    )
    suspend fun getPrice(province: String, grade: String, date: String): KOiLPriceEntity?

    /** The latest price not later than the given date (price-deviation check / display) */
    @Query(
        "SELECT * FROM koil_prices WHERE province = :province AND grade = :grade " +
            "AND effectiveDate <= :date ORDER BY effectiveDate DESC LIMIT 1"
    )
    suspend fun getLatestPrice(province: String, grade: String, date: String): KOiLPriceEntity?

    /**
     * The latest price strictly earlier than the given date (**the previous window**'s price, excluding the date itself).
     * The "equal-price fake record" verdict must use this: with effectiveDate <= :date the primary key guarantees one row per province/grade/day,
     * so it would return the record itself, the difference would always be 0, and every real adjustment would be misjudged as a gap.
     */
    @Query(
        "SELECT * FROM koil_prices WHERE province = :province AND grade = :grade " +
            "AND effectiveDate < :date ORDER BY effectiveDate DESC LIMIT 1"
    )
    suspend fun getPriceBefore(province: String, grade: String, date: String): KOiLPriceEntity?

    /** Every price (backup export) */
    @Query("SELECT * FROM koil_prices ORDER BY effectiveDate ASC")
    fun observeAll(): Flow<List<KOiLPriceEntity>>

    /**
     * A province's non-stranded prices (ascending by effective date).
     * Used for the "equal-price fake record" purge before seeding — filtered directly in SQL, reading only this province's rows,
     * avoiding the jank of loading the whole table and filtering in memory, which would read a 2000+ row table 31 times during the 31-province back-fill.
     */
    @Query(
        "SELECT * FROM koil_prices WHERE province = :province AND isStranded = 0 " +
            "ORDER BY effectiveDate ASC"
    )
    suspend fun getNonStrandedByProvince(province: String): List<KOiLPriceEntity>

    /**
     * All prices of a province (ascending by grade, then effective date).
     * Lets the "stranded gap" verdict read this province's data in one go: it used to query row by row over 4 grades × every past window,
     * about 10k queries while back-filling 31 provinces, now one per province.
     */
    @Query(
        "SELECT * FROM koil_prices WHERE province = :province " +
            "ORDER BY grade ASC, effectiveDate ASC"
    )
    suspend fun getByProvince(province: String): List<KOiLPriceEntity>

    /**
     * Every record for a given effective date.
     * Before a purge, summarise the impact of the suspicious dates by province/row count for the deletion log;
     * suspicious dates are usually a single digit, so one query puts no memory pressure.
     */
    @Query("SELECT * FROM koil_prices WHERE effectiveDate IN (:dates)")
    suspend fun getByEffectiveDates(dates: List<String>): List<KOiLPriceEntity>

    @Query("SELECT COUNT(*) FROM koil_prices")
    suspend fun count(): Int

    /** Number of provinces covered (SQL aggregation instead of a full-table in-memory count) */
    @Query("SELECT COUNT(DISTINCT province) FROM koil_prices")
    suspend fun countProvinces(): Int

    /** Number of effective dates covered in a given province (completeness verdict: re-seed that province when covered window days < expected) */
    @Query("SELECT COUNT(DISTINCT effectiveDate) FROM koil_prices WHERE province = :province")
    suspend fun countDatesForProvince(province: String): Int

    /**
     * Number of effective dates covered in the current policy year for a given province.
     * Strictly greater than [yearStart] (January 1): a 12-31 window takes effect on 01-01 but belongs to the prior
     * window year via windowYearFromEffective, so that row must not count as current-year coverage.
     */
    @Query("SELECT COUNT(DISTINCT effectiveDate) FROM koil_prices WHERE province = :province AND effectiveDate > :yearStart")
    suspend fun countDatesForProvinceSince(province: String, yearStart: String): Int

    /**
     * Number of effective dates covered per province (one GROUP BY aggregation).
     * The settings page's completeness-gap statistic used to run [countDatesForProvince] for each of the 31 provinces, making the first cold-start frame wait for 31 more queries;
     * one grouped aggregation replaces it, with missing provinces counted as 0 (the caller supplies the default).
     */
    @Query(
        "SELECT province AS province, COUNT(DISTINCT effectiveDate) AS dateCount " +
            "FROM koil_prices GROUP BY province"
    )
    suspend fun provinceDateCounts(): List<ProvinceDateCount>

    /** Number of stranded holding rows (isStranded = 1) in the price library */
    @Query("SELECT COUNT(*) FROM koil_prices WHERE isStranded = 1")
    suspend fun countStranded(): Int

    /** Per-grade row count, for diagnostics: which grades the nationwide library actually covered */
    @Query("SELECT grade AS grade, COUNT(*) AS rowCount FROM koil_prices GROUP BY grade")
    suspend fun gradeRowCounts(): List<GradeRowCount>

    /** Number of grades covered */
    @Query("SELECT COUNT(DISTINCT grade) FROM koil_prices")
    suspend fun countGrades(): Int

    /** Number of adjustments (distinct effective dates) */
    @Query("SELECT COUNT(DISTINCT effectiveDate) FROM koil_prices")
    suspend fun countAdjustments(): Int

    /** The latest effective date in the database */
    @Query("SELECT MAX(effectiveDate) FROM koil_prices")
    suspend fun maxDate(): String?

    /**
     * The latest effective date that has already taken effect.
     *
     * A pre-announced row dated in the future (the source publishing the next window before its day) must not vouch for
     * freshness: it would clamp the age to 0 and hide a library that has missed a whole cycle.
     */
    @Query("SELECT MAX(effectiveDate) FROM koil_prices WHERE effectiveDate <= :today")
    suspend fun maxDateUpTo(today: String): String?

    /** All distinct effective dates in the database (for the one-off abnormal-record purge) */
    @Query("SELECT DISTINCT effectiveDate FROM koil_prices")
    suspend fun distinctEffectiveDates(): List<String>

    /** Deletes a single row by primary key (province+grade+effective date) (for the one-off abnormal-record purge) */
    @Query("DELETE FROM koil_prices WHERE province = :province AND grade = :grade AND effectiveDate = :date")
    suspend fun deleteByKey(province: String, grade: String, date: String)


    /** Any record for a given effective date (the nationwide verdict of whether window W1 has been adjusted) */
    @Query("SELECT * FROM koil_prices WHERE effectiveDate = :date LIMIT 1")
    suspend fun getByDate(date: String): KOiLPriceEntity?

    @Query("SELECT * FROM koil_prices WHERE province = :province AND grade = :grade AND isStranded = 0 AND effectiveDate <= :date ORDER BY effectiveDate DESC LIMIT 1")
    suspend fun getLatestNonStranded(province: String, grade: String, date: String): KOiLPriceEntity?

    @Query("SELECT * FROM koil_prices WHERE province = :province AND grade = :grade ORDER BY effectiveDate ASC")
    fun observeByProvinceGrade(province: String, grade: String): Flow<List<KOiLPriceEntity>>

    /** All the province|grade|effective-date idempotency keys of that province (no duplicate insert on a re-seed / back-fill) */
    @Query("SELECT DISTINCT province || '|' || grade || '|' || effectiveDate FROM koil_prices WHERE province = :province")
    suspend fun keysForProvince(province: String): List<String>

    @Query("SELECT * FROM koil_prices WHERE province = :province AND grade = :grade ORDER BY effectiveDate ASC")
    suspend fun getByProvinceGrade(province: String, grade: String): List<KOiLPriceEntity>



    @Query("SELECT * FROM koil_prices WHERE province = :province AND grade = :grade ORDER BY effectiveDate DESC LIMIT 1")
    suspend fun getNewest(province: String, grade: String): KOiLPriceEntity?

    /** Reactive latest price: re-emits after any database write (network seeding / adjustment update), driving the home four-cell grid's and current price's live refresh (curing the blank data after a cold start) */
    @Query("SELECT * FROM koil_prices WHERE province = :province AND grade = :grade ORDER BY effectiveDate DESC LIMIT 1")
    fun observeNewest(province: String, grade: String): Flow<KOiLPriceEntity?>

    /** Display-layer fallback: the latest effective price not later than the given date (reactive) — next-day prices are not shown before a window's 24:00 */
    @Query(
        "SELECT * FROM koil_prices WHERE province = :province AND grade = :grade " +
            "AND effectiveDate <= :date ORDER BY effectiveDate DESC LIMIT 1"
    )
    fun observeNewestUpTo(province: String, grade: String, date: String): Flow<KOiLPriceEntity?>

    /** Reactive row count: fires when the database goes from empty to populated (seeding done) and refreshes the whole home page */
    @Query("SELECT COUNT(*) FROM koil_prices")
    fun observeCount(): Flow<Int>


    /** The previous adjustment day's price (rise/fall comparison: latest vs previous adjustment day) — strictly truncated to today so future prices never take part */
    @Query(
        "SELECT * FROM koil_prices WHERE province = :province AND grade = :grade AND effectiveDate <= :today " +
            "AND effectiveDate < (SELECT MAX(effectiveDate) FROM koil_prices " +
            "WHERE province = :province AND grade = :grade AND effectiveDate <= :today) " +
            "ORDER BY effectiveDate DESC LIMIT 1"
    )
    suspend fun getPrevious(province: String, grade: String, today: String): KOiLPriceEntity?

    /** Every price (CSV export) */
    @Query("SELECT * FROM koil_prices ORDER BY province ASC, grade ASC, effectiveDate ASC")
    suspend fun getAll(): List<KOiLPriceEntity>
}
