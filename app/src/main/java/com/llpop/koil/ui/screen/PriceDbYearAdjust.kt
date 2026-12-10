package com.llpop.koil.ui.screen

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.ui.component.KOiLHorizontalDivider
import com.llpop.koil.ui.screen.settings.SettingsViewModel.PriceDbStatus
import com.llpop.koil.ui.theme.KOiLColors
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.theme.KOiLType

/**
 * 「今年淨漲跌」弹窗内容（点宫格主块弹出）：上半一段居中结论，中间一条内缩分割线，
 * 下半三格均分上调 / 下调 / 搁浅次数。
 *
 * 数字全部取 [PriceDbStatus] 里的 mainYear* 字段，与「調價詳情」页同一口径（默认省 92#、
 * 同一个纯函数算出来），所以两边逐位一致，不在这里二次统计。
 */
@Composable
internal fun MainYearAdjustContent(status: PriceDbStatus) {
    // 净涨跌 = 累计上调 − 累计下调。0 也按「上漲 ¥0.00」呈现，与详情页汇总卡保持同一套文案。
    val net = status.mainYearRise - status.mainYearFall
    val valueColor = if (net >= 0) KOiLColors.PriceUp else KOiLColors.PriceDown
    Column(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.koil_pdb_net_change),
                fontSize = KOiLType.CaptionLarge,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
            Spacer(Modifier.height(5.dp))
            Text(
                text = if (net >= 0) {
                    stringResource(R.string.koil_pdb_net_up, net)
                } else {
                    stringResource(R.string.koil_pdb_net_down, -net)
                },
                // 结论比下面三格的 16sp 大一档（KOiLType.Display = 20sp）：
                // 上下同字号会把这四块读成等权数据表，丢掉「一句结论 + 三项明细」的层级
                fontSize = KOiLType.Display,
                fontWeight = FontWeight.Bold,
                color = valueColor,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(15.dp))
        // 分割线用全站那一条（采样玻璃上自动换低 alpha 的白），水平内缩由弹窗内距给
        KOiLHorizontalDivider()
        Spacer(Modifier.height(15.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            YearAdjustCell(
                modifier = Modifier.weight(1f),
                label = stringResource(R.string.koil_pdb_up_count),
                value = stringResource(R.string.koil_pdb_count_times, status.mainYearUpCount),
                valueColor = KOiLColors.PriceUp,
            )
            YearAdjustCell(
                modifier = Modifier.weight(1f),
                label = stringResource(R.string.koil_pdb_down_count),
                value = stringResource(R.string.koil_pdb_count_times, status.mainYearDownCount),
                valueColor = KOiLColors.PriceDown,
            )
            YearAdjustCell(
                modifier = Modifier.weight(1f),
                label = stringResource(R.string.koil_pdb_stranded_count),
                value = stringResource(R.string.koil_pdb_count_times, status.mainYearStrandedCount),
                valueColor = MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
    }
}

/** 弹窗下半的一格：标签 11sp 在上、数值 16sp Bold 在下，三格等权居中。 */
@Composable
internal fun YearAdjustCell(
    modifier: Modifier = Modifier,
    label: String,
    value: String,
    valueColor: Color,
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            fontSize = KOiLType.CaptionLarge,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = value,
            fontSize = KOiLType.Title,
            fontWeight = FontWeight.Bold,
            color = valueColor,
            maxLines = 1,
        )
    }
}

/** 通知参数里的第 n 个整数（plurals 的 count 必须是 Int，而 args 是 List<Any>） */
