package com.llpop.koil.ui.screen

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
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
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.component.CardSegment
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

/** 年份小结：「N 个月 · ¥X」（月份数按去重后的 yyyy-MM 计，金额为整年合计） */
@Composable
internal fun yearSummaryText(records: List<RecordWithDerived>): String {
    val months = records.map { it.record.reoilDate.take(7) }.toSet().size
    val amount = records.sumOf { it.record.actualAmount }
    return pluralStringResource(R.plurals.koil_ov_year_summary, months, months, NumberFormat.money(amount))
}

/**
 * 年份分组标题：左「2026 年」，右「12 个月 · ¥5,832」，整行点击折叠/展开该年月份。
 *
 * 不做成胶囊/分段条：它只是列表内的分组刻度，点一下收起来，不参与任何筛选语义
 * （上方四档范围条管的是「看多长的时间」，年份标题只管「这一年的月份要不要铺开」）。
 */
@Composable
internal fun YearHeaderRow(
    yearKey: String,
    summary: String?,
    expanded: Boolean,
    modifier: Modifier = Modifier,
    onToggle: () -> Unit,
) {
    // 箭头随展开状态旋转：展开朝下、折叠朝右，与月份行里的 › 同一个方向语汇
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        label = "yearChevron",
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onToggle)
            .padding(horizontal = KOiLSpace.CardInset, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = yearTitle(yearKey),
            fontSize = KOiLType.Subtitle,
            fontWeight = FontWeight.SemiBold,
            // 比「加油记录」区块标题（16 主色）弱一档、比月份行（16 主色）浅一色：
            // 年份是分组刻度，先看见「这是列表」，再看见「这是哪一年」，最后才是月份。
            color = MiuixTheme.colorScheme.onBackgroundVariant,
        )
        Spacer(Modifier.weight(1f))
        if (summary != null) {
            Text(
                text = summary,
                fontSize = KOiLType.CaptionLarge,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.width(6.dp))
        }
        Icon(
            imageVector = KOiLIcons.ChevronForward,
            contentDescription = null,
            tint = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.55f),
            modifier = Modifier
                .size(16.dp)
                .rotate(rotation),
        )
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
        NumberFormat.money(totalAmount),
        NumberFormat.fixed2(totalOil),
    )
}

/**
 * 月度索引行：一行一个月，右侧是「N 笔 · 共 ¥xxx · xxL」，整行点进该月明细。
 *
 * 数据页不再逐笔铺记录卡——逐笔内容在 [MonthDetailScreen]；这里只留索引，
 * 一年的数据也只有 12 行，滚动手感与信息密度都比流水好。
 */
@Composable
internal fun MonthIndexRow(
    monthKey: String,
    summary: String?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    CardSegment(
        isFirst = true,
        isLast = true,
        modifier = modifier,
        glass = true,
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = KOiLSpace.CardInset, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = monthTitle(monthKey),
                fontSize = KOiLType.Title,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.weight(1f))
            if (summary != null) {
                Text(
                    text = summary,
                    fontSize = KOiLType.CaptionLarge,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                    maxLines = 1,
                    softWrap = false,
                )
                Spacer(Modifier.width(6.dp))
            }
            Icon(
                imageVector = KOiLIcons.ChevronForward,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.55f),
                modifier = Modifier.size(16.dp),
            )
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
