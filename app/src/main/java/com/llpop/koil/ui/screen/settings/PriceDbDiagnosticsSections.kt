package com.llpop.koil.ui.screen.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.data.oil.OilPriceSourceSnapshot
import com.llpop.koil.data.oil.PriceDbOutcome
import com.llpop.koil.ui.component.icons.KOiLIcons
import com.llpop.koil.util.AppClock
import com.llpop.koil.ui.component.KOiLGlassCapsule
import com.llpop.koil.ui.theme.KOiLColors
import com.llpop.koil.ui.theme.KOiLType
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 「油價資料庫」二级页里的诊断块。
 *
 * 原先「調價記錄」与「診斷與同步」是两个二级页，同一批库状态要在两处各看一遍；
 * 现在并成一个页面，本文件只提供这个页面用到的四段内容：
 * 状态头 → 来源明细 → 最近同步流水 → 重新校驗按钮。
 */

// ---- 状态映射：与设置卡状态线同一口径（红=未初始化 / 黄=本窗口待同步 / 绿=最新）----

private fun statusColor(status: SettingsViewModel.PriceDbStatus): Color = when {
    status.total == 0 -> KOiLColors.Alert
    status.windowRecordMissing -> KOiLColors.OutcomeWarning
    else -> KOiLColors.PriceDown
}

@Composable
private fun statusText(status: SettingsViewModel.PriceDbStatus): String {
    val effective = status.adjustWindowEffectiveDate?.takeLast(5)
        ?: status.adjustWindowDate?.takeLast(5) ?: ""
    return when {
        status.total == 0 -> stringResource(R.string.koil_pdb_state_empty)
        status.windowRecordMissing ->
            stringResource(R.string.koil_pdb_state_pending, effective.ifBlank { "—" })
        status.windowStranded ->
            stringResource(R.string.koil_pdb_state_stranded, status.strandedKeptDate ?: effective)
        effective.isNotBlank() -> stringResource(R.string.koil_pdb_state_fresh, effective)
        else -> stringResource(R.string.koil_pdb_not_checked)
    }
}

@Composable
internal fun DiagnosticsStatusHeader(
    status: SettingsViewModel.PriceDbStatus,
    updating: Boolean,
    onRecheck: () -> Unit,
) {
    val tone = statusColor(status)
    // 单行：结论在左、动作在右。原来「重新校驗」是卡外一整块全宽蓝按钮——它是次要动作
    // （后台每 8 小时自己跑一轮），却占了整页最显眼的一块，把注意力从「有没有问题」上抢走。
    // 收进卡内右上角的玻璃胶囊后，整页只剩一个物件，也不再是三块硬拼。
    // 状态文案用 weight(1f) + 单行省略：左边长状态（如「資料庫待同步 · 11-27」）不许挤压胶囊。
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 13.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(tone),
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = statusText(status),
            fontSize = KOiLType.Subtitle,
            fontWeight = FontWeight.SemiBold,
            color = tone,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(10.dp))
        KOiLGlassCapsule(
            fallbackColor = Color.White.copy(alpha = 0.10f),
            contentPadding = PaddingValues(horizontal = 11.dp, vertical = 6.dp),
            onClick = if (updating) null else onRecheck,
        ) {
            if (updating) {
                CircularProgressIndicator(
                    size = 12.dp,
                    strokeWidth = 1.5.dp,
                    colors = ProgressIndicatorDefaults.progressIndicatorColors(
                        foregroundColor = Color.White,
                        backgroundColor = Color.Transparent,
                    ),
                )
            } else {
                Icon(
                    imageVector = KOiLIcons.Refresh,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(12.dp),
                )
            }
            Spacer(Modifier.width(5.dp))
            Text(
                text = stringResource(R.string.koil_pdb_diag_recheck),
                fontSize = KOiLType.CaptionLarge,
                fontWeight = FontWeight.Medium,
                color = Color.White.copy(alpha = if (updating) 0.6f else 0.92f),
                maxLines = 1,
            )
        }
    }
}

/** 同一张卡内的分段细线（16dp 侧内距，1dp 高，白 8%）。 */
@Composable
private fun SectionDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(1.dp)
            .background(Color.White.copy(alpha = 0.08f)),
    )
}

/** 上次检查时刻 → 「MM-dd HH:mm」；0/负值（从未检查）返回 null，调用方据此不出时间。 */
internal fun formatCheckedText(at: Long): String? {
    if (at <= 0) return null
    val dt = LocalDateTime.ofInstant(Instant.ofEpochMilli(at), ZoneId.systemDefault())
    return DateTimeFormatter.ofPattern("MM-dd HH:mm").format(dt)
}

@Composable
internal fun DiagnosticsChannels(status: SettingsViewModel.PriceDbStatus) {
    // 两个通道各自读自己的源代号和日期，判据不再一样：
    // 锚点源管「最新调价窗口从哪来」，在新窗口之前它本来就不动，所以只看命中没命中；
    // 今日价源管「今天的油价」，日期不是今天就是滞后，没有日期就是不可用。
    // 以前两盏灯都只判「快照里有没有名字」——名字在、日期旧也照样亮绿，等于把滞后说成正常。
    val today = remember { AppClock.today().toString() }
    val anchor = OilPriceSourceSnapshot.parse(status.lastSyncSources, OilPriceSourceSnapshot.KEY_ANCHOR)
    val live = OilPriceSourceSnapshot.parse(status.lastSyncSources, OilPriceSourceSnapshot.KEY_LIVE)
    // 原来「來源」是单独一张卡、三行标题 + 三枚胶囊：在整页里它是第三个并列物件，
    // 加上卡外那块蓝按钮，正是「硬拼」感的来源。真正要回答的只有一句——两个通道通不通，
    // 所以压成卡底一行，两个源各带一枚自己的灯。
    // 不再重复日期：11-27 已经在卡头说了，「今日已更新」也就是这里说的「正常」。
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 13.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChannelTag(
                name = stringResource(R.string.koil_pdb_ch_anchor),
                source = anchor.name,
                tone = if (anchor.isPresent) KOiLColors.PriceDown else KOiLColors.Alert,
                state = if (anchor.isPresent) stringResource(R.string.koil_pdb_ch_ok)
                else stringResource(R.string.koil_pdb_ch_off),
            )
            // 原来两个源之间是一枚「·」：在 13sp 下面它只是一颗孤立的小灰点，
            // 既不起分隔作用又像没擦干净的字。改用 12dp 留白分隔。
            Spacer(Modifier.width(12.dp))
            val liveFresh = live.freshToday(today)
            // 老快照里没有日期段（升级前写的 `今日价:xxapi`）：不能说它新鲜，也不能说它滞后，
            // 落一个中性「未校驗」。点一次「立即更新」后快照就带上日期，这行随之进入正常判断。
            val liveDated = live.date != null
            val todayTone = when {
                !live.isPresent -> KOiLColors.Alert
                liveFresh -> KOiLColors.PriceDown
                !liveDated -> MiuixTheme.colorScheme.onBackgroundVariant
                else -> KOiLColors.OutcomeWarning
            }
            ChannelTag(
                name = stringResource(R.string.koil_pdb_ch_today),
                source = live.name,
                tone = todayTone,
                state = when {
                    !live.isPresent -> stringResource(R.string.koil_pdb_ch_off)
                    liveFresh -> stringResource(R.string.koil_pdb_ch_ok)
                    liveDated -> stringResource(R.string.koil_pdb_ch_lag)
                    else -> stringResource(R.string.koil_pdb_ch_unknown)
                },
            )
        }
    }
}

/**
 * 卡底一个通道：6dp 灯 + 角色词 + 上游代号 + 状态词。
 *
 * 灯是「通/不通」的二值信号，正常时它只是让这行有个锚点；真正要读的是右边那个词，
 * 所以异常时是「词」跟着变色（灯和词同色），而不是只让一颗小点在深色底上发光——那在暗色下几乎看不见。
 *
 * 代号（xxapi / ruseo / youjia）比角色词低一档、降一半墨：它是"这个角色此刻连的是谁"的注脚，
 * 不该抢状态词。没有代号（源不可用或老快照）时整段省掉，不占宽度也不出空位。
 */
@Composable
private fun ChannelTag(name: String, source: String?, tone: Color, state: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(tone),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = name,
            fontSize = KOiLType.Body,
            color = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.80f),
            maxLines = 1,
        )
        if (source != null) {
            Spacer(Modifier.width(3.dp))
            Text(
                text = stringResource(R.string.koil_pdb_ch_src_fmt, source),
                fontSize = KOiLType.CaptionLarge,
                color = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.55f),
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(4.dp))
        Text(
            text = state,
            fontSize = KOiLType.Body,
            fontWeight = if (tone == KOiLColors.PriceDown) FontWeight.Normal else FontWeight.Medium,
            color = tone,
            maxLines = 1,
        )
    }
}

private const val HISTORY_VISIBLE_MAX = 3

@Composable
internal fun DiagnosticsHistory(entries: List<SettingsViewModel.SyncLogEntry>) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionDivider()
        Text(
            text = stringResource(R.string.koil_pdb_diag_recent),
            fontSize = KOiLType.BodySmall,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
            modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 2.dp),
        )
        if (entries.isEmpty()) {
            Text(
                text = stringResource(R.string.koil_pdb_diag_empty),
                fontSize = KOiLType.BodySmall,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
            return@Column
        }
        // 逐条显示最近几条（不合并同结论）：用户要的是「确实在跑」的次数感，
        // 合并成「×5」虽然省行，但卡里只剩一条记录，反而看不出同步在发生。
        // 每行拆成两列：左边「做了什么」（核对到哪天、抓取、更新…），右边「结论」贴右边界。
        // 一整句挤在左边会剩下半行空白，两列顶到两端之后横向才是满的。
        entries.take(HISTORY_VISIBLE_MAX).forEach { entry ->
            val dt = LocalDateTime.ofInstant(Instant.ofEpochMilli(entry.at), ZoneId.systemDefault())
            val sides = historySides(entry.outcome, entry.source)
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = DateTimeFormatter.ofPattern("MM-dd HH:mm").format(dt),
                    fontSize = KOiLType.Body,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                    modifier = Modifier.width(80.dp),
                )
                Text(
                    text = sides.left,
                    fontSize = KOiLType.Body,
                    color = MiuixTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = sides.right,
                    fontSize = KOiLType.Body,
                    fontWeight = if (sides.attention) FontWeight.Medium else FontWeight.Normal,
                    color = sides.tone,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 流水一行拆成左右两列；[attention] 用来让「出问题 / 有变化」的结论比常态更重一档 */
private data class HistorySides(val left: String, val right: String, val tone: Color, val attention: Boolean)

/**
 * 流水一行的结论文案：每条都要压在一行内，所以用 [koil_pdb_hist_*] 这套短文案，
 * 不复用卡面那套完整句子（那套带「（非調整日，維持）」这类补充，一放就折两行）。
 * 日期只留 MM-DD：年份在「版本」里已经出现过，逐条重复没有信息量。
 */
@Composable
private fun historySides(outcome: PriceDbOutcome?, source: String? = null): HistorySides {
    val normal = MiuixTheme.colorScheme.onBackgroundVariant
    val good = KOiLColors.PriceDown
    val warn = KOiLColors.OutcomeWarning
    return when (outcome) {
        null -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_ok),
            stringResource(R.string.koil_pdb_hs_r_new), normal, false,
        )
        PriceDbOutcome.Busy -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_busy),
            stringResource(R.string.koil_pdb_hs_r_busy), normal, false,
        )
        PriceDbOutcome.AutoUpdateOff -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_auto_off),
            stringResource(R.string.koil_pdb_hs_r_auto_off), normal, false,
        )
        is PriceDbOutcome.Throttled -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_throttle),
            stringResource(R.string.koil_pdb_hs_r_throttle, outcome.hours), normal, false,
        )
        PriceDbOutcome.NoProvince -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_locate),
            stringResource(R.string.koil_pdb_hs_r_no_province), warn, true,
        )
        is PriceDbOutcome.FetchFailed, is PriceDbOutcome.Failed -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_fetch),
            stringResource(R.string.koil_pdb_hs_r_failed), warn, true,
        )
        is PriceDbOutcome.SourceLagging -> HistorySides(
            // 有源代号就直接写它（youjia / xxapi / ruseo），"數據源"这个泛称
            // 只能说明"有一路没更新"，说不出是哪一路——而这一路正是用户要判断的东西
            source ?: stringResource(R.string.koil_pdb_hs_l_source),
            if (outcome.repaired > 0) {
                stringResource(R.string.koil_pdb_hs_r_repaired_n, outcome.repaired)
            } else {
                stringResource(R.string.koil_pdb_hs_r_lag)
            },
            warn, true,
        )
        is PriceDbOutcome.UnchangedUnconfirmed -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_confirm),
            stringResource(R.string.koil_pdb_hs_r_unconfirmed), warn, true,
        )
        is PriceDbOutcome.WindowDay -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_window, outcome.date.takeLast(5)),
            stringResource(R.string.koil_pdb_hs_r_window), normal, false,
        )
        is PriceDbOutcome.Stranded -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_stranded, outcome.date.takeLast(5)),
            stringResource(R.string.koil_pdb_hs_r_stranded), warn, true,
        )
        is PriceDbOutcome.Unchanged -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_checked, outcome.date.takeLast(5)),
            stringResource(R.string.koil_pdb_hs_r_unchanged), normal, false,
        )
        is PriceDbOutcome.RepairedOnly -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_repaired),
            stringResource(R.string.koil_pdb_hs_r_repaired, outcome.repaired), good, true,
        )
        PriceDbOutcome.AlreadyAdjusted -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_already),
            stringResource(R.string.koil_pdb_hs_r_already), good, true,
        )
        is PriceDbOutcome.Updated -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_updated),
            if (outcome.failedProvinces > 0) {
                stringResource(R.string.koil_pdb_hs_r_updated_partial, outcome.records, outcome.failedProvinces)
            } else {
                stringResource(R.string.koil_pdb_hs_r_updated, outcome.records)
            },
            good, true,
        )
        PriceDbOutcome.NoNewRecords -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_ok),
            stringResource(R.string.koil_pdb_hs_r_new), normal, false,
        )
    }
}

