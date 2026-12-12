package com.llpop.koil.ui.component

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.MiuixIndication
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.theme.KOiLLineHeight

/**
 * 「本次加满（跳枪）」开关行：录入页 / 编辑弹窗 / 补录弹窗三处共用。
 *
 * 判定权完全在用户：加 25L 可以是加满（剩 40L 补到跳枪），加 60L 也可能未满，不按油量推断。
 * 油耗只在「满箱 → 满箱」区间结算，未满记录待下次加满后一次结算。
 *
 * 勾选控件用 [Checkbox] 而不是 `Switch`：这是表单里的多选勾选，不是设置页那种开关行；
 * `onClick = null` 让控件不消费指针，点击统一由整行承担。行上挂 Miuix 按压指示，同时屏蔽
 * `BasicComponent` 的内层默认指示，避免叠两层。
 *
 * 布局契约（三段间距都写死，不再往高亮里塞间距）：
 * - 上 12dp：上方内容 → 块上缘，由调用方在高亮**之外**补（录入卡走表单 Column bottom、
 *   弹窗走行上 Spacer），按压时高亮顶边与上一字段之间仍留 12dp 卡片底色；
 * - 块内 8dp：高亮顶边 → 标题（[insideMargin] top）；
 * - 下 16dp：由 [bottomInset] 定语义归属。录入卡传 16dp——本行是卡片最后一项，高亮从块上缘
 *   铺到卡片底边，这 16dp 在高亮**之内**（顶角直角、底角随卡片圆角）；两个弹窗用默认 8dp——
 *   高亮停在块下缘，之后的 16dp 由调用方在外补（见 `OverviewScreen` 下方 Column 的 top 16dp）。
 * - [insideMargin] 横向固定 16dp：调用方必须放在零横向内距容器里，外层再加 `padding(horizontal)`
 *   会双重缩进、高亮跟着缩窄。高亮只覆盖颜色、不参与布局。
 *
 * 无障碍：行级 `semantics { toggleableState }` 声明勾选；内层 `Checkbox` 的 `onClick = null`
 * 让它不挂交互语义，与行 `clickable`（`mergeDescendants = true`）合并成一个节点，
 * TalkBack 读一行即得「标题 + 副标题 + 勾选状态」。
 */
@Composable
fun FullTankSwitchRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 8.dp,
) {
    val interactionSource = remember { MutableInteractionSource() }
    // 屏蔽 BasicComponent 内层 clickable 的默认指示：按压高亮只由下面这一层显式 indication 画，
    // 两层同时画会在同一块矩形上叠出更重的色。
    // 这里必须给「全透明的 MiuixIndication」而不是 null：LocalIndication 是非空
    // ProvidableCompositionLocal<Indication>，provide null 编译不过（CardSegment 里的 null
    // 是传给 clickable 的 nullable 参数，不是 provide 进 CompositionLocal 的值）。
    CompositionLocalProvider(LocalIndication provides MiuixIndication(Color.Transparent)) {
        BasicComponent(
            modifier = modifier
                .semantics {
                    // 双保险：内层 Checkbox 自身也会挂 toggleableState（Miuix 0.9.4 Checkbox.kt），
                    // 经 clickable 的 mergeDescendants 合并进行节点，状态本已可读。这里再挂一份是同值覆盖，
                    // 只为防御 Miuix 内部实现变化；不要据此认为「状态可读性由本行负责」。
                    toggleableState = if (checked) ToggleableState.On else ToggleableState.Off
                }
                .indication(
                    interactionSource = interactionSource,
                    indication = MiuixIndication(MiuixTheme.colorScheme.onBackground),
                ),
            // 块内上距固定 8dp（基准块口径）；块内下距由 [bottomInset] 决定：
            // 录入卡 16dp（高亮铺到卡底，间距在高亮内）、弹窗 8dp（高亮停在块下缘，见 KDoc）。
            // BasicComponent 的 56dp 最小行高只是下限，录入卡 8+37+16≈65dp 自然超过它。
            insideMargin = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomInset),
            onClick = { onCheckedChange(!checked) },
            role = Role.Checkbox,
            interactionSource = interactionSource,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.koil_add_full_tank),
                        fontSize = KOiLType.BodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.onBackground,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.koil_add_full_tank_hint),
                        fontSize = KOiLType.CaptionLarge,
                        lineHeight = KOiLLineHeight.LineFifteen,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                // onClick = null：控件不消费指针，整行点击才是唯一入口（与原来的开关行同一策略）
                Checkbox(
                    state = if (checked) ToggleableState.On else ToggleableState.Off,
                    onClick = null,
                )
            }
        }
    }
}
