package com.llpop.koil.ui.screen

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.domain.logic.NumberFormat
import com.llpop.koil.domain.logic.RecordWithDerived
import com.llpop.koil.ui.theme.KOiLColors
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Next
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.component.CardCornerRadius
import com.llpop.koil.ui.component.CardSegment
import com.llpop.koil.ui.component.rememberGlassActive
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import com.llpop.koil.ui.component.icons.KOiLIcons
import com.llpop.koil.ui.component.KOiLSpace



@Composable
internal fun monthTitle(monthKey: String): String {
    val parts = monthKey.split("-")
    val year = parts.getOrNull(0)?.toIntOrNull()
    val month = parts.getOrNull(1)?.toIntOrNull()
    return if (parts.size == 2 && year != null && month != null)
        stringResource(R.string.koil_ov_month_title, year, month)
    else monthKey
}

@Composable
internal fun yearTitle(yearKey: String): String {
    val year = yearKey.toIntOrNull()
    return if (year != null) stringResource(R.string.koil_ov_year_title, year) else yearKey
}

/** 年份小结：「已记录 N 个月」。月份数按去重后的 yyyy-MM 计，与组内月份行的条数一致。 */
@Composable
internal fun yearMonthsText(months: Int): String =
    pluralStringResource(R.plurals.koil_ov_year_months, months, months)

/**
 * 展开态下的月份行只写「12 月」：年份已经由父行给出，再写一遍「2026年12月」会把同一个
 * 年份说两次。收起态看不到月份行，所以这里不保留年份口径，月明细页的整月标题仍走 [monthTitle]。
 */
@Composable
internal fun monthLabel(monthKey: String): String {
    val month = monthKey.split("-").getOrNull(1)?.toIntOrNull()
    return if (month != null) stringResource(R.string.koil_ov_month_label, month) else monthKey
}

/**
 * 年份组：整组是**一张卡**。
 *
 * 收起时只有父行，就是列表里一张独立的年份卡；展开时父行点亮一档
 * （`surfaceContainerHigh`）、下面接一组内嵌的月份行，行间露出卡底，读成「这张卡里装着
 * 这几个月的索引」。点父行折叠/展开；点子行进该月明细（子行自己消费点击）。
 *
 * 层级靠明度差表达，不走描边：深浅两套里 `surface` / `surfaceContainer` 的角色正好互换——
 * 深色容器是 `surfaceContainer`(#242424)、内嵌行落到 `surface`(#000)；浅色容器是
 * `surface`(#F7F7F7)、内嵌行回到 `surfaceContainer`(#FFF)。父行两套都是
 * `surfaceContainerHigh`(#333 / #EBEBEB)，所以展开时深色抬亮、浅色压暗。
 */
@Composable
internal fun YearGroupCard(
    yearKey: String,
    totalDistanceKm: Double,
    totalAmount: Double,
    expanded: Boolean,
    modifier: Modifier = Modifier,
    onToggle: () -> Unit,
    monthRows: @Composable ColumnScope.() -> Unit = {},
) {
    // 箭头随展开状态旋转：展开朝下、折叠朝右，与月份行里的 › 同一个方向语汇
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        label = "yearChevron",
    )
    val scheme = MiuixTheme.colorScheme
    val isDark = scheme.surfaceContainer.luminance() < 0.5f
    // 收起态两套都是 surfaceContainer（就是普通卡片）；浅色展开时容器要退到 surface，
    // 否则内嵌行（surfaceContainer 白）和容器（白）糊成一片，行间那条 10dp 的缝就消失了。
    val groupColor = if (expanded && !isDark) scheme.surface else scheme.surfaceContainer
    // 父行只点亮顶部两角：底部要平接下面那组内嵌行，用和卡片同一个 20dp 轮廓才不露缝。
    val headerShape = remember { GlassShape(CardCornerRadius, CardCornerRadius, 0.dp, 0.dp) }
    // 父行自己接点击（不带涟漪、不下沉），所以需要一个独立的 interactionSource
    val headerInteraction = remember { MutableInteractionSource() }
    CardSegment(
        isFirst = true,
        isLast = true,
        modifier = modifier,
        color = groupColor,
        glass = true,
        // 年份这一层不做按压反馈：它只是分组刻度，整行下沉会读成「一个可点的入口」，
        // 和下面真正可点的月份行混淆。点击仍然有效，只是不画涟漪/不下沉。
        pressFeedbackType = PressFeedbackType.None,
        onClick = null,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                // 与正上方「異常油耗記錄」卡等高（实测 68dp）：两张卡在列表里紧邻，
                // 高度不一致会被读成两种不同的行规格。展开/收起整卡高度不跳。
                .heightIn(min = 68.dp)
                .then(
                    if (expanded) {
                        Modifier.clip(headerShape).background(scheme.surfaceContainerHigh)
                    } else {
                        Modifier
                    }
                )
                .clickable(
                    interactionSource = headerInteraction,
                    indication = null,
                    onClick = onToggle,
                )
                .padding(horizontal = KOiLSpace.CardInset),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 列表图标（官方 ListView：三点 + 三线）裸放、不加底块：带一块圆角矩形会读成
            // 「另一个入口」。着色跟右边标题/数字同一档 onBackground，不再用主色——
            // 这一年行里已经没有别的强调色，蓝色图标会跳成第二个视觉重心。
            Icon(
                imageVector = KOiLIcons.ListView,
                contentDescription = null,
                tint = scheme.onBackground,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = yearTitle(yearKey),
                fontSize = KOiLType.Title,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
                maxLines = 1,
            )
            // 小结与年份同一行：拆成两行会让父行比下面的月份行高出一截，
            // 而它承载的信息量只够一行。
            // 口径：年份 · 该年总里程 · 该年实付合计，三段之间用「·」串成一句，
            // 数字与下面月份行的「N 筆 · ¥ … · xxL」同字号同色（14sp Bold + onBackground）。
            Spacer(Modifier.width(6.dp))
            Text(
                text = "·",
                fontSize = KOiLType.BodyLarge,
                fontWeight = FontWeight.Bold,
                color = scheme.onBackground,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = NumberFormat.grouped(totalDistanceKm) + " km",
                fontSize = KOiLType.BodyLarge,
                fontWeight = FontWeight.Bold,
                color = scheme.onBackground,
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "·",
                fontSize = KOiLType.BodyLarge,
                fontWeight = FontWeight.Bold,
                color = scheme.onBackground,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "¥" + NumberFormat.moneyGrouped(totalAmount),
                fontSize = KOiLType.BodyLarge,
                fontWeight = FontWeight.Bold,
                color = scheme.onBackground,
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.weight(1f))
            RowChevron(rotation = rotation)
        }
        if (expanded) {
            // 只给顶部 10dp：每行自己带 10dp 下边距，最后一行那一份正好当卡底留白，
            // 再叠一个 Column 底内距会变成 20dp，卡底就比行缝宽一倍。
            Column(Modifier.padding(top = 10.dp)) { monthRows() }
        }
    }
}

/** ④ 月度小结：「N条 · 共 ¥X · YL」（金额与油量为当月合计） */
@Composable
internal fun monthSummaryText(records: List<RecordWithDerived>): String {
    var totalAmount = 0.0
    var totalOil = 0.0
    for (rr in records) {
        totalAmount += rr.record.actualAmount
        totalOil += rr.record.oilAmount
    }
    return pluralStringResource(
        R.plurals.koil_ov_month_summary,
        records.size,
        records.size,
        NumberFormat.moneyGrouped(totalAmount),
        NumberFormat.fixedAtHundredth(totalOil),
    )
}

/**
 * 行尾「›」：**整段照搬**设置页 `ArrowPreference.Defaults` 里的实现 ——
 * `Symbol.Next` + `SymbolWeights.Light` + `Image(painter=rememberSymbolPainter(...))`
 * + `size(10,16).wrapContentSize(Center).size(12,32)` + `onSurfaceVariantActions` 着色。
 *
 * 唯一改动是 `defaultSize` 显式写 24.dp（官方传 0f 走库内默认）：它只影响 painter 的固有尺寸，
 * 布局尺寸由 12×32 那层决定，所以不改变绘制结果，只是避免固有尺寸为 0 时绘制阶段算出负 inset
 * 官方传 0f 走的就是这个默认值；显式给 24dp 会把图形画小一半（实测 12×24px，
 * 正好是设置页 26×48px 的一半，这就是前几版「看着一样」的真正原因）。
 * 给 0f 又会在固有尺寸为 0 时算出负 inset 崩溃（`Width and height must be greater than or equal to zero`）。
 */
@Composable
private fun RowChevron(rotation: Float = 0f) {
    Image(
        painter = rememberSymbolPainter(
            symbol = MiuixIcons.Symbol.Next,
            weight = SymbolWeights.Light,
            defaultSize = 24.dp,
        ),
        contentDescription = null,
        colorFilter = ColorFilter.tint(MiuixTheme.colorScheme.onSurfaceVariantActions),
        modifier = Modifier
            .size(width = 10.dp, height = 16.dp)
            // 第三参 unbounded 必须为 true —— 官方字节码里就是 wrapContentSize(Alignment.Center, unbounded = true)。
            // 默认 false 时子级只能拿到外层 10×16 的约束，符号被压成 3.4×6.9dp（12×24px），
            // 与设置页 7.4×13.7dp（26×48px）差两倍 —— 这就是前几版「改了跟没改一样」的真根因。
            .wrapContentSize(Alignment.Center, unbounded = true)
            .size(width = 12.dp, height = 32.dp)
            .rotate(rotation),
    )
}

/**
 * 月度索引行：一行一个月，右侧是「N 笔 · 共 ¥xxx · xxL」，整行点进该月明细。
 *
 * 它是年份组那张卡**内部**的一行：左右各内缩 10dp、圆角小一档（16dp）、底色比卡底暗一档
 * （深色取 surface 与 surfaceContainer 的 0.85 处 #1F1F1F——纯黑会黑成一个洞，读不出
 * 「卡里的一行」），行间 10dp 露出卡底——让「父行 + 若干月份行」读成一张卡，而不是几张并列的卡。
 *
 * 数据页不再逐笔铺记录卡——逐笔内容在 [MonthDetailScreen]；这里只留索引，
 * 一年的数据也只有 12 行。
 */
@Composable
internal fun MonthIndexRow(
    monthKey: String,
    summary: String?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    val isDark = scheme.surfaceContainer.luminance() < 0.5f
    // 深色：回到第一版口径，surface 与 surfaceContainer 的 0.85 处（#1F1F1F），
    // 继续走玻璃段——第一版月份行就是玻璃卡，行与行、行与容器靠玻璃薄纱与描边分层。
    // 浅色：0.85 那一档落到 #FEFEFE，跟白卡底（#F7F7F7）只差 7 级，整块读成一片白。
    // 实色面往 onSurface 压 3.5%（#EEEEEE）就够（比父行亮一点、比卡底暗一档，行间 10dp 的缝看得见）。
    // 玻璃面不吃这个 color（自绘实色会把采样结果盖掉，等于改了没反应），改由 glassTint 在玻璃之上
    // 叠一层 5.5% onSurface（白卡上约 #F0F0F0）：模糊和描边还在，层次也能读出来。
    val glassActive = rememberGlassActive()
    val rowColor = if (isDark) {
        lerp(scheme.surface, scheme.surfaceContainer, 0.85f)
    } else {
        lerp(scheme.surface, scheme.onSurface, 0.035f)
    }
    CardSegment(
        isFirst = true,
        isLast = true,
        modifier = modifier,
        color = rowColor,
        cornerRadius = 16.dp,
        outerHorizontalPadding = 10.dp,
        // 玻璃只在真生效时才开：关掉模糊（或设备不支持 RuntimeShader）时 CardSegment 会回落到
        // surfaceContainer 白底，把上面那条按档压深的灰吃掉，所以开关与配色必须同一个判据。
        glass = glassActive,
        glassTint = if (!isDark && glassActive) scheme.onSurface.copy(alpha = 0.055f) else null,
        // 月份行是真入口：保留按压反馈，形态与首页卡片一致（倾斜，不是整行下沉）
        pressFeedbackType = PressFeedbackType.Tilt,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = monthLabel(monthKey),
                fontSize = KOiLType.Title,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
            )
            Spacer(Modifier.weight(1f))
            if (summary != null) {
                Text(
                    text = summary,
                    // 与上方「N 筆異常油耗記錄」同款：BodyLarge(14sp) + Bold + onBackground，
                    // 之前用 12sp Medium 灰字，同一屏里读起来像注脚而不是正文。
                    fontSize = KOiLType.BodyLarge,
                    fontWeight = FontWeight.Bold,
                    color = scheme.onBackground,
                    maxLines = 1,
                    softWrap = false,
                )
                // 8dp：summary 末尾的「L」原本几乎贴着箭头，读成连在一起
                Spacer(Modifier.width(8.dp))
            }
            RowChevron()
        }
    }
}




/** 构建正序前一条记录映射（口径见 [com.llpop.koil.domain.logic.buildPrevRecordMap]） */
internal fun buildPrevMap(records: List<RecordWithDerived>): Map<Long, RecordWithDerived> =
    com.llpop.koil.domain.logic.buildPrevRecordMap(records)

/** 加油历史空态：无记录时的引导提示 */
@Composable
internal fun EmptyHistoryBox(onAddClick: (() -> Unit)? = null) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 40.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = KOiLIcons.WaterDrop,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.4f),
                modifier = Modifier.size(36.dp),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.koil_ov_empty_title),
                fontSize = KOiLType.Subtitle,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
            // 空状态引导——可一键前往录入页（仅当宿主传入导航回调时显示）
            if (onAddClick != null) {
                Spacer(Modifier.height(16.dp))
                // 低饱和主色底 + 主色文字：实心高饱和大色块在玻璃浮层下会被糊成整块，
                // 空态本身只是引导位，不需要抢视觉权重
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(KOiLColors.Primary.copy(alpha = 0.12f))
                        .clickable(onClick = onAddClick)
                        .padding(horizontal = 22.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.koil_ov_empty_action),
                        fontSize = KOiLType.Body,
                        fontWeight = FontWeight.SemiBold,
                        color = KOiLColors.Primary,
                    )
                }
            }
        }
    }
}
