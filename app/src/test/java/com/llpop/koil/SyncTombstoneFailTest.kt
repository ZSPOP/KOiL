package com.llpop.koil

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.data.local.AppDatabase
import com.llpop.koil.data.local.DeleteOutcome
import com.llpop.koil.data.local.RecordStore
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.data.settings.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 删除的两条失败路径：墓碑写失败时**记录确实已经删掉**，返回 [DeleteOutcome.SyncMarkFailed]，
 * 不能反过来报「删除失败」；取消则既不算成功也不算失败，要透传。
 *
 * 走 [RecordStore.deleteWith] 注入 lambda，所以不需要伪造整个 [AppSettings]。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class SyncTombstoneFailTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var dao: KOiLRecordDao
    private lateinit var store: RecordStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.KOiLRecordDao()
        store = RecordStore(dao, AppSettings(context))
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun entity(date: String = "2026-11-01", km: Double = 1000.0) = KOiLRecordEntity(
        reoilDate = date,
        mileage = km,
        oilAmount = 40.0,
        payableAmount = 320.0,
        actualAmount = 320.0,
        oilPrice = 8.0,
        oilGrade = "92",
        province = "广东",
        source = "entry_page",
        isFullTank = true,
    )

    /** 墓碑两次都写失败：记录已删，但结果是 SyncMarkFailed，不是「删除失败」 */
    @Test
    fun `墓碑两次都失败_记录已删且返回SyncMarkFailed`() = runBlocking {
        val row = entity().copy(id = dao.insert(entity()))
        var writeCalls = 0

        val outcome = store.deleteWith(
            record = row,
            everConfigured = { true },
            writeTombstone = { writeCalls++; throw IllegalStateException("DataStore 写失败") },
        )

        assertEquals(DeleteOutcome.SyncMarkFailed, outcome)
        assertEquals("墓碑应重试一次（共两次尝试）", 2, writeCalls)
        assertNull("记录必须已经删掉，否则就成了真的删除失败", dao.getById(row.id))
    }

    /** 首次失败、重试成功：仍是 Deleted，用户不该看到任何提示 */
    @Test
    fun `首次失败重试成功_返回Deleted`() = runBlocking {
        val row = entity(km = 1100.0).copy(id = dao.insert(entity(km = 1100.0)))
        var writeCalls = 0

        val outcome = store.deleteWith(
            record = row,
            everConfigured = { true },
            writeTombstone = {
                writeCalls++
                if (writeCalls == 1) throw IllegalStateException("瞬时 IO 失败")
            },
        )

        assertEquals(DeleteOutcome.Deleted, outcome)
        assertEquals("重试一次即成功，共两次尝试", 2, writeCalls)
        assertNull(dao.getById(row.id))
    }

    /** 墓碑阶段被取消：CancellationException 必须透传，不能被吞成 SyncMarkFailed */
    @Test
    fun `墓碑阶段取消_异常透传`() = runBlocking {
        val row = entity(km = 1200.0).copy(id = dao.insert(entity(km = 1200.0)))
        var writeCalls = 0

        var thrown: Throwable? = null
        try {
            store.deleteWith(
                record = row,
                everConfigured = { true },
                writeTombstone = { writeCalls++; throw CancellationException("scope 取消") },
            )
        } catch (e: Throwable) {
            thrown = e
        }

        assertTrue("取消应原样抛出，实际是 $thrown", thrown is CancellationException)
        assertEquals("取消后不该再重试", 1, writeCalls)
        assertNull("删行在墓碑之外，取消不影响记录已被删除", dao.getById(row.id))
    }

    /** 从未配置过云同步：不需要墓碑，直接算删除成功 */
    @Test
    fun `从未配置云同步_不写墓碑且返回Deleted`() = runBlocking {
        val row = entity(km = 1300.0).copy(id = dao.insert(entity(km = 1300.0)))
        var writeCalls = 0

        val outcome = store.deleteWith(
            record = row,
            everConfigured = { false },
            writeTombstone = { writeCalls++ },
        )

        assertEquals(DeleteOutcome.Deleted, outcome)
        assertEquals("没配同步就不该写墓碑", 0, writeCalls)
        assertNull(dao.getById(row.id))
    }

    /** 删行本身失败：异常必须抛出，绝不能落成 SyncMarkFailed——记录还在，该提示「删除失败」 */
    @Test
    fun `删行失败_异常抛出且不写墓碑`() = runBlocking {
        val row = entity(km = 1400.0).copy(id = dao.insert(entity(km = 1400.0)))
        var writeCalls = 0
        // 关库让 dao.deleteById 抛（等价于真实写失败），比伪造 DAO 更省事
        db.close()

        var thrown: Throwable? = null
        try {
            store.deleteWith(
                record = row,
                everConfigured = { true },
                writeTombstone = { writeCalls++ },
            )
        } catch (e: Throwable) {
            thrown = e
        }

        assertTrue("删行失败应抛给 ViewModel 的 onFailure，实际=$thrown", thrown is Exception)
        assertEquals("删行没成功就不该走到墓碑", 0, writeCalls)
    }
}
