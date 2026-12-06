package com.llpop.koil

import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.data.sync.BackupCodec
import com.llpop.koil.util.AppClock
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/**
 * 「内容未变不重传」的判据测试。
 *
 * 背景：[BackupCodec.buildBackup] 每次都写入当前秒级 exportTime，两次推送之间至少隔 30s，
 * 逐字节比对永远不相等。若判据退化成字符串比较，跳过 PUT 的分支就是死代码（PR #9 评审 P1）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class BackupCodecSameContentTest {

    @After
    fun tearDown() {
        AppClock.setTestClock(null)
    }

    private fun freezeAt(epochSecond: Long) {
        AppClock.setTestClock(
            Clock.fixed(
                Instant.parse("2026-12-06T06:00:00Z").plusSeconds(epochSecond),
                ZoneId.of("Asia/Shanghai"),
            )
        )
    }

    private fun entity(date: String, km: Double, amount: Double = 40.0) = KOiLRecordEntity(
        reoilDate = date,
        mileage = km,
        oilAmount = amount,
        payableAmount = amount * 8.0,
        actualAmount = amount * 8.0,
        oilPrice = 8.0,
        oilGrade = "92",
        province = "广东",
        source = "entry_page",
        isFullTank = true,
    )

    @Test
    fun `同一批数据隔两分钟生成_字节不同但判定内容相同`() {
        val records = listOf(entity("2026-01-01", 1000.0), entity("2026-01-02", 1100.0))

        freezeAt(0)
        val first = BackupCodec.buildBackup(records, "test")
        freezeAt(120)
        val second = BackupCodec.buildBackup(records, "test")

        // 前提：exportTime 参与序列化，字节确实不同 —— 否则这个测试证明不了什么
        assertNotEquals(first, second)
        assertTrue(BackupCodec.sameContent(first, second))
    }

    @Test
    fun `记录不同_判定内容不同`() {
        freezeAt(0)
        val a = BackupCodec.buildBackup(listOf(entity("2026-01-01", 1000.0)), "test")
        val b = BackupCodec.buildBackup(listOf(entity("2026-01-01", 1200.0)), "test")
        assertFalse(BackupCodec.sameContent(a, b))
    }

    @Test
    fun `条数不同_判定内容不同`() {
        freezeAt(0)
        val a = BackupCodec.buildBackup(listOf(entity("2026-01-01", 1000.0)), "test")
        val b = BackupCodec.buildBackup(
            listOf(entity("2026-01-01", 1000.0), entity("2026-01-02", 1100.0)), "test",
        )
        assertFalse(BackupCodec.sameContent(a, b))
    }

    @Test
    fun `删除历史不同_判定内容不同`() {
        freezeAt(0)
        val records = listOf(entity("2026-01-01", 1000.0))
        val a = BackupCodec.buildBackup(records, "test")
        val b = BackupCodec.buildBackup(
            records, "test",
            // at 取「一天前」：墓碑有保留窗口，给个超出窗口的时间会被裁掉，两边就真的一样了
            deleted = listOf(
                BackupCodec.DeletedEntry("2025-12-01|900.0", AppClock.millis() - 86_400_000L),
            ),
        )
        assertFalse(BackupCodec.sameContent(a, b))
    }

    @Test
    fun `完全相同_判定相同`() {
        freezeAt(0)
        val a = BackupCodec.buildBackup(listOf(entity("2026-01-01", 1000.0)), "test")
        assertTrue(BackupCodec.sameContent(a, a))
        assertEquals(a, a)
    }

    @Test
    fun `任一侧不是合法JSON_判为不同_宁可多传一次`() {
        freezeAt(0)
        val a = BackupCodec.buildBackup(listOf(entity("2026-01-01", 1000.0)), "test")
        assertFalse(BackupCodec.sameContent(a, "<html>502 Bad Gateway</html>"))
        assertFalse(BackupCodec.sameContent("{}", a))
    }
}
