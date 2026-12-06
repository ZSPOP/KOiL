package com.llpop.koil

import com.llpop.koil.data.sync.autoPushAllowed
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 自动推送闸门（回归：首次配对面板形同虚设）。
 *
 * 现场是这样：用户刚开启同步、对账面板还挂着，后台的变更订阅与启动补推
 * 看到「配置齐备」就直接推，两边已被合并写回，面板上的三选一就全成了摆设。
 * 闸门的判定必须同时满足「配置齐备」与「首次对账已完成」，缺一不可。
 */
class SyncAutoPushGateTest {

    @Test
    fun `配置齐备且已对账才放行`() {
        assertTrue(autoPushAllowed(configured = true, everConfigured = true))
    }

    @Test
    fun `首次对账未完成一律挡下`() {
        assertFalse(autoPushAllowed(configured = true, everConfigured = false))
    }

    @Test
    fun `未配置也挡下`() {
        assertFalse(autoPushAllowed(configured = false, everConfigured = false))
        // 配置被清掉但历史上同步过（换机/停用后 Re-enable），同样不该自动推
        assertFalse(autoPushAllowed(configured = false, everConfigured = true))
    }
}
