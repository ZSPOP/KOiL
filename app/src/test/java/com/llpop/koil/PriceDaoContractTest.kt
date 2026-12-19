package com.llpop.koil

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.data.local.AppDatabase
import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.local.entity.KOiLPriceEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The price table's query contract (Robolectric: real Room, running real SQL rather than a mock).
 *
 * The focus is the **open/closed interval difference** between `getPriceBefore` and `getLatestPrice`:
 * the former's "previous price" is relied on directly by the purge safety gate (`getPriceBefore` + the same-price check),
 * so writing `<` as `<=` makes a stranded window take itself as the previous price, and historical price changes get wrongly deleted.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class PriceDaoContractTest {

    private lateinit var db: AppDatabase
    private lateinit var dao: KOiLPriceDao

    private val p = "\u5E7F\u4E1C"
    private val g = "92\u53F7\u6C7D\u6CB9"

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.koilPriceDao()
    }

    @After
    fun tearDown() = db.close()

    private fun row(date: String, price: Double, stranded: Boolean = false) = KOiLPriceEntity(
        province = p,
        grade = g,
        effectiveDate = date,
        price = price,
        source = "test",
        isVerified = true,
        isStranded = stranded,
    )

    @Test
    fun `getPriceBefore is strictly less and does not take itself as the previous price`() = runBlocking {
        dao.insertAll(listOf(row("2026-11-10", 8.00), row("2026-11-17", 8.30)))

        // with 11-17 as the boundary: the previous price must be 11-10
        assertEquals("2026-11-10", dao.getPriceBefore(p, g, "2026-11-17")?.effectiveDate)
        // the boundary lands exactly on the first entry: there is nothing earlier, so null (not itself)
        assertNull(dao.getPriceBefore(p, g, "2026-11-10"))
    }

    @Test
    fun `getLatestPrice allows equality with the query day`() = runBlocking {
        dao.insertAll(listOf(row("2026-11-10", 8.00), row("2026-11-17", 8.30)))
        assertEquals("2026-11-17", dao.getLatestPrice(p, g, "2026-11-17")?.effectiveDate)
        // an earlier query day must not see a future price
        assertEquals("2026-11-10", dao.getLatestPrice(p, g, "2026-11-16")?.effectiveDate)
    }

    @Test
    fun `getPrevious skips the latest entry and takes the one before`() = runBlocking {
        dao.insertAll(
            listOf(row("2026-11-03", 7.90), row("2026-11-10", 8.00), row("2026-11-17", 8.30)),
        )
        assertEquals("2026-11-10", dao.getPrevious(p, g, "2026-11-17")?.effectiveDate)
        // with a single entry there is no "previous adjustment day"
        assertNull(dao.getPrevious(p, g, "2026-11-03"))
    }

    @Test
    fun `getPrevious does not reach into the future`() = runBlocking {
        dao.insertAll(listOf(row("2026-11-10", 8.00), row("2026-11-24", 9.00)))
        // today is 11-17: the latest visible is 11-10, and nothing above that
        assertNull(dao.getPrevious(p, g, "2026-11-17"))
    }

    @Test
    fun `a primary-key conflict overwrites rather than inserts`() = runBlocking {
        dao.insert(row("2026-11-10", 8.00))
        dao.insert(row("2026-11-10", 8.66))
        assertEquals(1, dao.count())
        assertEquals(8.66, dao.getPrice(p, g, "2026-11-10")!!.price, 0.0001)
    }

    @Test
    fun `different provinces and grades do not interfere`() = runBlocking {
        dao.insertAll(
            listOf(
                row("2026-11-10", 8.00),
                KOiLPriceEntity("\u6D59\u6C5F", g, "2026-11-10", 7.80, "test", true),
                KOiLPriceEntity(p, "95\u53F7\u6C7D\u6CB9", "2026-11-10", 8.60, "test", true),
            ),
        )
        // two entries were inserted for Guangdong on the same day (92/95), still one effective day; the Zhejiang entry must not count towards Guangdong
        assertEquals(8.00, dao.getLatestPrice(p, g, "2026-11-17")!!.price, 0.0001)
        assertEquals(1, dao.countDatesForProvince(p))
        assertEquals(2, dao.countProvinces())
        assertEquals(2, dao.countGrades())
    }

    @Test
    fun `the distinct effective-day count covers all provinces`() = runBlocking {
        dao.insertAll(
            listOf(
                row("2026-11-10", 8.00),
                KOiLPriceEntity("\u6D59\u6C5F", g, "2026-11-10", 7.80, "test", true),
                row("2026-11-17", 8.30),
            ),
        )
        // two provinces on 11-10 count as one adjustment
        assertEquals(2, dao.countAdjustments())
    }

    /**
     * Freshness basis: the full-table MAX may sit in the future when the source pre-announces the next window,
     * so "how many days behind" must come from the newest row that has already taken effect.
     */
    @Test
    fun `maxDateUpTo ignores a pre-announced future row but counts today`() = runBlocking {
        dao.insertAll(listOf(row("2026-12-11", 8.00), row("2026-12-25", 8.40)))
        assertEquals("2026-12-25", dao.maxDate())
        // today 12-16: the 12-25 row has not taken effect yet
        assertEquals("2026-12-11", dao.maxDateUpTo("2026-12-16"))
        // closed interval: a row dated today took effect at 00:00 and must count
        assertEquals("2026-12-25", dao.maxDateUpTo("2026-12-25"))
        // nothing has taken effect yet (every row is ahead of today) → the caller falls back, no invented date
        assertNull(dao.maxDateUpTo("2026-12-10"))
    }
}
