package com.llpop.koil.domain.logic

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs

/**
 * 数字显示规范化（全局统一口径）：
 * - 金额类（应付/实付/优惠/每公里成本/总额）：formatMoney —— 固定 2 位小数（人民币分币显式）
 * - 度量类（油价/油耗/油量/单价）：formatMeasure —— 最多 2 位小数，尾零裁剪，整数不显示小数点
 * - 百分比类（异常偏差等）：formatPct —— 最多 1 位小数，尾零裁剪，整数不显示小数点
 *
 * 实现要点：
 * ① `BigDecimal(double)` 走二进制精确值，2.675 → 2.67499999… → 舍成 2.67（用户可见的"少一分钱"），
 *    统一采用 `BigDecimal.valueOf` （即 Double.toString 的十进制语义），与用户心算一致；
 * ② `-0.0001` 舍入后是 -0.00，界面出现"负零"，统一把零值归一为正零；
 * ③ NaN / ±Infinity（除零、上游脏数据）会让 `BigDecimal` 构造抛 NumberFormatException，
 *    而调用点全在 UI 绘制与 CSV 导出路径上（=闪退），因此返回占位符 `--`。
 */
object NumberFormat {

    /** 非有限值占位符（与各页面 "--" 空态一致，避免把 NaN/∞ 当数字展示） */
    const val PLACEHOLDER = "--"

    /** 金额：固定 2 位小数 */
    fun money(v: Double): String = fixed(v, 2)

    /**
     * 金额（带千分位，固定 2 位小数）：合计类大额数字用（1240 → 1,240.00）。
     * 与 [money] 的唯一差别是整数部分加千分位——四位以上金额在双栏里逐位扫读容易数错位，
     * 小数位规则完全一致（分币显式、四舍五入到分）。
     */
    fun moneyGrouped(v: Double): String {
        if (!v.isFinite()) return PLACEHOLDER
        val bd = BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP)
        val negative = bd.signum() < 0
        val abs = bd.abs()
        val intPart = abs.toBigInteger().toString()
        val frac = abs.subtract(BigDecimal(abs.toBigInteger()))
            .movePointRight(2).toBigInteger().toString().padStart(2, '0')
        val sb = StringBuilder(intPart.length + intPart.length / 3 + 4)
        intPart.forEachIndexed { i, ch ->
            if (i > 0 && (intPart.length - i) % 3 == 0) sb.append(',')
            sb.append(ch)
        }
        if (negative) sb.insert(0, '-')
        return "$sb.$frac"
    }

    /** 度量值：最多 2 位小数，剪尾零，整数不带小数点（7.00 → 7，7.50 → 7.5，7.856 → 7.86） */
    fun measure(v: Double): String = trimmed(v, 2)

    /**
     * 按**显示口径**（四舍五入到分，HALF_UP）规整后的符号：>0 涨、<0 跌、0 视为没变。
     *
     * 「该不该显示涨跌」这类判断必须走这里，不要在各处写 `abs(x) >= 0.005`：
     * 前者与用户眼睛看到的数字是同一套舍入（半分 → 0.01，而非消失），
     * 后者在多处各写一份，口径迟早分叉。非有限值按 0 处理，与 [PLACEHOLDER] 同源。
     */
    fun signumAtDisplay(v: Double): Int = scaled(v, 2)?.signum() ?: 0

    /** 显示口径下是否为零（= 不该显示涨跌/省多花）。 */
    fun isZeroAtDisplay(v: Double): Boolean = signumAtDisplay(v) == 0

    /** 固定在百分位（两位小数、不剪尾零）：用于卡片内需要位数对齐的度量（油耗 5.80、油价 8.10） */
    fun fixedAtHundredth(v: Double): String = fixed(v, 2)

    /**
     * 十进制四舍五入到百分位（两位小数），**返回值**：计算层派生值（油耗、每公里成本、单价等）落库/落结构前用。
     *
     * 与 [fixedAtHundredth] / [money] 共用同一套舍入（`BigDecimal.valueOf` 的十进制语义 + HALF_UP），
     * 而不是先按浮点 `floor(x+0.5)` 舍一遍、显示层再按 HALF_UP 舍第二遍——两套口径在
     * 半分边界上会分叉：`1.005` 浮点式得 1.00（`1.005*100 = 100.4999…`，半分被吞），
     * `-0.005` 浮点式得 0.00（朝零舍），而用户心算与涨跌判定都按 1.01 / -0.01 走。
     * 计算层抢先舍错一次，显示层再舍也补不回来。
     *
     * 非有限值原样透传（上游 NaN 不该静默变 0）；零值统一正零，避免 -0.00 流到下游。
     */
    fun roundToHundredth(v: Double): Double = scaled(v, 2)?.toDouble() ?: v

    /** 百分比：最多 1 位小数，剪尾零，整数不带小数点（20.0 → 20，20.55 → 20.6） */
    fun pct(v: Double): String = trimmed(v, 1)

    /**
     * 大数值（总里程/总油量/整数金额）：四舍五入到整数并加千分位（10992 → 10,992）
     * 摘要区 21sp 大数字用，避免五位数挤满格子且难以扫读
     */
    fun grouped(v: Double): String {
        if (!v.isFinite()) return PLACEHOLDER
        val digits = BigDecimal.valueOf(abs(v)).setScale(0, RoundingMode.HALF_UP).toBigInteger().toString()
        val sb = StringBuilder(digits.length + digits.length / 3)
        digits.forEachIndexed { i, ch ->
            if (i > 0 && (digits.length - i) % 3 == 0) sb.append(',')
            sb.append(ch)
        }
        return if (v < 0) "-$sb" else sb.toString()
    }

    private fun fixed(v: Double, scale: Int): String =
        scaled(v, scale)?.toPlainString() ?: PLACEHOLDER

    private fun trimmed(v: Double, scale: Int): String {
        val bd = scaled(v, scale) ?: return PLACEHOLDER
        val s = bd.stripTrailingZeros()
        return if (s.scale() <= 0) s.toBigInteger().toString() else s.toPlainString()
    }

    /** 十进制四舍五入到 scale 位；非有限值返回 null；零值统一正零（消除 "-0.00"） */
    private fun scaled(v: Double, scale: Int): BigDecimal? {
        if (!v.isFinite()) return null
        val bd = BigDecimal.valueOf(v).setScale(scale, RoundingMode.HALF_UP)
        return if (bd.signum() == 0) bd.abs() else bd
    }
}
