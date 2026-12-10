package com.llpop.koil.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.data.oil.PriceDbOutcome
import com.llpop.koil.ui.component.KOiLGlassCapsule
import top.yukonga.miuix.kmp.preference.ArrowPreference
import com.llpop.koil.ui.screen.settings.SettingsUiState
import com.llpop.koil.ui.screen.settings.formatCheckedText
import com.llpop.koil.ui.screen.settings.SettingsViewModel
import com.llpop.koil.ui.theme.KOiLColors
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.SinkFeedback
import top.yukonga.miuix.kmp.utils.pressable
import java.util.Locale
import com.llpop.koil.ui.theme.KOiLType
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/**
 * 「油價資料庫」行的下半段，单独一张卡：诊断入口 + 自动更新。
 *
 * 与数据卡分开是因为这两件事的性质不同：上面是"库里的数据"，这里是"怎么维护它"；
 * 挤在一张卡里，一路滚到底会以为宫格、按钮、开关是同一层信息。
 */
@Composable
internal fun PriceDbRowsSection(
    viewModel: SettingsViewModel,
    uiState: SettingsUiState,
    onOpenDiagnostics: () -> Unit,
) {
    val priceDbStatus by viewModel.priceDbStatus.collectAsStateWithLifecycle()
    // 诊断入口的副标题：有检查时刻就摆在明面上（这一页就是同步体检报告），
    // 从没查过（0）才退回"里面有什么"的说明句，不显示 1970 那种假时间。
    //
    // 标签跟着结论走：源滞后跳过时 lastCheckedAt 仍会写（Syncer 的回执是 success=true），
    // 时间没错、错的是"最近检查"这个说法——那次根本没核验。所以换成「核驗略過 · 时间」，
    // 两个标签都是四个字，宽度只差一个中点，行高不因文案变化而折行。
    // 只有库里有生效日才换标签：否则状态线可能正显示「未核驗」，两句叠读成"查了又没查"。
    val diagCheckedAt = formatCheckedText(priceDbStatus.lastCheckedAt)
    val dbHasEffectiveDate = priceDbStatus.adjustWindowEffectiveDate ?: priceDbStatus.adjustWindowDate
    val diagCheckSkipped = priceDbStatus.lastOutcome is PriceDbOutcome.SourceLagging &&
        !dbHasEffectiveDate.isNullOrBlank()
    val diagSummary = if (diagCheckedAt != null) {
        stringResource(
            if (diagCheckSkipped) R.string.koil_pdb_diag_entry_checked_skipped
            else R.string.koil_pdb_diag_entry_checked,
            diagCheckedAt,
        )
    } else {
        stringResource(R.string.koil_pdb_diag_entry_sub)
    }
    Column {
        ArrowPreference(
            title = stringResource(R.string.koil_pdb_diag_entry),
            summary = diagSummary,
            onClick = onOpenDiagnostics,
            endActions = {
                // 库版本从原来的标题行挪到这一行右侧：标题行整行已删，
                // 版本是"这一库有多新"的一句话，跟着诊断入口走比单独占一行合适。
                if (priceDbStatus.versionLabel != "V——") {
                    KOiLGlassCapsule(
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = priceDbStatus.versionLabel,
                            fontSize = KOiLType.CaptionLarge,
                            fontWeight = FontWeight.Medium,
                            color = KOiLColors.Primary,
                        )
                    }
                }
            },
        )
        // —— 自动更新：紧跟诊断入口、摞在 API（EIA）上方 ——
        // 与「調價提醒」「首頁本月油費」同一枚 SettingSwitchRow：行高、标题字号、
        // 副标题色、按下高亮全部由官方行体决定，本卡不再自绘这一行。
        // 副标题只说机制（每 8 小时一轮，与同步器的周期任务同值）；
        // 「上一次几点查过」已经由上一行的诊断入口承担，不在这里重复一遍。
        val autoOn = uiState.priceDbAutoUpdate
        SettingSwitchRow(
            title = stringResource(R.string.koil_pdb_auto_short),
            subtitle = stringResource(
                if (autoOn) R.string.koil_pdb_auto_sub_on else R.string.koil_pdb_auto_sub_off,
            ),
            checked = autoOn,
            onCheckedChange = viewModel::setPriceDbAutoUpdate,
        )
    }
}

/**
 * 主从宫格右列的胶囊：一枚指标一行（图标 + 名称 + 右侧数值）。
 * 高度不吃固定值，由外层 Column 的 weight 均分，三枚永远等高 —— 宫格总高仍由主块三行决定，
 * 本轮只统一圆角，不给宫格增加高度。
 */
@Composable
internal fun StatPillItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: Int,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    // 可点的那枚（「記錄」）：与主块同一套按压 —— Sink 下沉 + 无系统涟漪，
    // 否则圆角内会闪一块矩形水波纹。pressable 在 clip 之前，按下仍是圆角。
    val pillInteraction = remember { MutableInteractionSource() }
    val pillPressFeedback = remember { SinkFeedback() }
    Row(
        modifier = modifier
            .then(
                if (onClick != null) {
                    Modifier.pressable(
                        interactionSource = pillInteraction,
                        indication = pillPressFeedback,
                        delay = null,
                    )
                } else {
                    Modifier
                },
            )
            .clip(RoundedCornerShape(14.dp))
            .background(MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.08f))
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = pillInteraction,
                        indication = null,
                        onClickLabel = stringResource(R.string.koil_pdb_records),
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = KOiLColors.Primary,
            modifier = Modifier.size(13.dp),
        )
        // 同主块那一行：图标盒里还有留白，7dp 排出来像 10dp，收到 4dp。
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            fontSize = KOiLType.BodySmall,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = countText(value),
            fontSize = KOiLType.Title,
            fontWeight = FontWeight.SemiBold,
            color = MiuixTheme.colorScheme.onBackground,
        )
    }
}

/**
 * 「記錄」条的数值串：满万换成缩写。
 *
 * 格内可用宽只有约 48dp（16sp 半粗数字每位 ~9.3dp + 图标 13/间距 7 + 「記錄」两字 24），
 * 四位数是现有几何下的极限。条数按「期 × 省 × 油號」一起涨（2852 = 31×4×23，
 * 每期固定 +124），不到两年就会过万，所以不能等它溢出再补：
 * 万以下照原样精确显示，万以上 `1.0万 / 12万`，字符数恒定，格宽与行高都不用动。
 */
@Composable
internal fun countText(value: Int): String {
    if (value < 10_000) return value.toString()
    val wrapper = stringResource(R.string.koil_pdb_count_wan)
    // 不足十万保留一位小数（1.2万），十万以上取整（12万）——再多一位就会顶到右内边。
    // 一位小数先算出来再判档：99,500..99,999 的 "%.1f" 本身就是 "10.0"，
    // 而十万整位写的是 "10"，同一个数出现两种写法（"10.0万" / "10万"）会像两个量级。
    // 这一档直接按整万给，与十万以上保持同一种表现。
    val oneDecimal = String.format(Locale.US, "%.1f", value / 10_000.0)
    val body = when {
        oneDecimal == "10.0" -> "10"
        value < 100_000 -> oneDecimal
        else -> (value / 10_000).toString()
    }
    return String.format(Locale.US, wrapper, body)
}

/**
 * 「今年淨漲跌」弹窗内容（点宫格主块弹出）：上半一段居中结论，中间一条内缩分割线，
 * 下半三格均分上调 / 下调 / 搁浅次数。
 *
 * 数字全部取 [PriceDbStatus] 里的 mainYear* 字段，与「調價詳情」页同一口径（默认省 92#、
 * 同一个纯函数算出来），所以两边逐位一致，不在这里二次统计。
 */
