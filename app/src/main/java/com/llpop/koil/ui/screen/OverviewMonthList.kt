package com.llpop.koil.ui.screen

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



/** 构建正序前一条记录映射（用于环比与区间） */
internal fun buildPrevMap(records: List<RecordWithDerived>): Map<Long, RecordWithDerived> {
    val map = mutableMapOf<Long, RecordWithDerived>()
    val asc = records.asReversed()
    for (i in 1 until asc.size) {
        map[asc[i].record.id] = asc[i - 1]
    }
    return map
}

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
