package com.llpop.koil.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.ui.theme.PagerGestureMode
import com.llpop.koil.ui.theme.FloatingBottomBarStyle
import com.llpop.koil.ui.theme.KOiLColors
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.NumberPicker
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.component.KOiLGlassDialog
import com.llpop.koil.ui.component.KOiLSpace
import com.llpop.koil.ui.component.icons.KOiLIcons



internal val GRADES = listOf("92", "95", "98", "0")

/** The cloud-sync defaults all live in com.llpop.koil.data.sync.SyncConfig, so the UI keeps no copies of its own */

@Composable
internal fun DataIoDialogItem(
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    dividerAbove: Boolean = false,
    insideMargin: PaddingValues = BasicComponentDefaults.InsideMargin,
) {
    // The dialog's action rows go back to ArrowPreference instead of a hand-drawn 0.5dp divider
    // (settings-style pages have no dividers and rows are separated by insideMargin's 16dp of space).
    // The row node spans the panel width horizontally (content is inset by insideMargin), so the press highlight spans
    // the full width like a row inside a settings card and is clipped to the panel's corners by the outer layer, not an inset square block
    ArrowPreference(
        title = title,
        summary = subtitle,
        insideMargin = insideMargin,
        startAction = icon?.let { vector ->
            {
                Icon(
                    imageVector = vector,
                    contentDescription = null,
                    tint = MiuixTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(end = 16.dp),
                )
            }
        },
        onClick = onClick,
    )
}

@Composable
internal fun SettingRow(
    title: String,
    subtitle: String,
    value: String,
    onClick: () -> Unit,
    /**
     * Whether the dialog this row opens is currently open on top of it. When true the row keeps the press highlight,
     * so "this is the row I tapped" still reads continuously after the dialog covers the page.
     */
    holdDownState: Boolean = false,
    showArrow: Boolean = true,
    arrowIcon: androidx.compose.ui.graphics.vector.ImageVector =
        KOiLIcons.ChevronForward,
    badgeDot: Boolean = false,
    subtitleMaxLines: Int = 1,
    /** Custom row-end content (badges etc.); once given, the value text is no longer rendered */
    endContent: (@Composable () -> Unit)? = null,
) {
    // The row body goes back to ArrowPreference (16dp insideMargin, theme type sizes, the official chevron),
    // with value in endActions and the red dot as a reminder marker before value.
    ArrowPreference(
        title = title,
        summary = subtitle.ifEmpty { null },
        onClick = onClick,
        holdDownState = holdDownState,
        endActions = {
            if (badgeDot) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(KOiLColors.Alert),
                )
                Spacer(Modifier.width(6.dp))
            }
            if (endContent != null) {
                endContent()
            } else if (value.isNotEmpty()) {
                Text(
                    text = value,
                    fontSize = KOiLType.BodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    )
}

/** Oil-price up/down colour (the detail page's basis: up red / down green) */
internal val PriceUpColor = KOiLColors.PriceUp

internal val PriceDownColor = KOiLColors.PriceDown

/**
 * Stepper input row: title + subtitle + [− number unit +] on the right.
 * Interaction: tapping the number opens the official NumberPicker wheel (stepped by step, written back on selection); the ± buttons still step tier by tier and commit immediately;
 * wheel confirmation goes through onCommit (out-of-range is clamped by range), and cancelling changes nothing.
 */
@Composable
internal fun StepperInputRow(
    title: String,
    summary: String,
    value: Int,
    range: IntRange,
    step: Int,
    suffix: String,
    horizontalPadding: Dp = 16.dp,
    onFieldTap: () -> Unit = {},
    onCommit: (Int) -> Unit,
) {
    val clamped = value.coerceIn(range)
    // The wheel is tiered by step: 5..200 step 5 → 40 tiers, one notch is exactly one step, with no chopped values off 5
    val safeStep = step.coerceAtLeast(1)
    val tickCount = ((range.last - range.first) / safeStep).coerceAtLeast(0)
    val tickOfValue = ((clamped - range.first) / safeStep).coerceIn(0, tickCount)
    var pickerOpen by remember { mutableStateOf(false) }
    var pendingTick by remember { mutableIntStateOf(0) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = KOiLType.TitleLarge,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = summary,
                fontSize = KOiLType.BodyLarge,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        Spacer(Modifier.width(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            // − blue circle (22dp) — a pure symbol button, given a screen-reader action label (TalkBack otherwise reads only "−" with no purpose)
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(KOiLColors.Primary)
                    .clickable(
                        onClickLabel = stringResource(R.string.koil_stepper_decrease, title),
                    ) {
                        onCommit((clamped - safeStep).coerceIn(range))
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text("−", fontSize = KOiLType.BodyLarge, fontWeight = FontWeight.Bold, color = Color.White)
            }
            Spacer(Modifier.width(8.dp))
            // Value area: tapping opens the official NumberPicker wheel (the former "tap the number and type in place" is replaced by the wheel)
            Text(
                text = clamped.toString(),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(
                        onClickLabel = stringResource(R.string.koil_stepper_picker, title),
                    ) {
                        pendingTick = tickOfValue
                        pickerOpen = true
                        onFieldTap()
                    }
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                fontSize = KOiLType.Title,
                fontWeight = FontWeight.Bold,
                color = MiuixTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = suffix,
                fontSize = KOiLType.BodyLarge,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
            Spacer(Modifier.width(8.dp))
            // + blue circle (22dp) — a pure symbol button, given a screen-reader action label (TalkBack otherwise reads only "+" with no purpose)
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(KOiLColors.Primary)
                    .clickable(
                        onClickLabel = stringResource(R.string.koil_stepper_increase, title),
                    ) {
                        onCommit((clamped + safeStep).coerceIn(range))
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text("+", fontSize = KOiLType.BodyLarge, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
    }
    if (pickerOpen) {
        KOiLGlassDialog(
            show = true,
            onDismissRequest = { pickerOpen = false },
            title = title,
            summary = summary,
        ) {
            Column {
                NumberPicker(
                    value = pendingTick,
                    onValueChange = { pendingTick = it },
                    modifier = Modifier.fillMaxWidth(),
                    range = 0..tickCount,
                    label = { idx -> "${range.first + idx * safeStep}" },
                    visibleItemCount = 5,
                    wrapAround = false,
                )
                Spacer(Modifier.height(16.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(KOiLSpace.RowGap),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    GlassDialogButton(
                        onClick = { pickerOpen = false },
                        modifier = Modifier.weight(1f),
                        role = GlassDialogButtonRole.Normal,
                    ) {
                        Text(
                            text = stringResource(R.string.koil_common_cancel),
                            style = MiuixTheme.textStyles.button,
                        )
                    }
                    GlassDialogButton(
                        onClick = {
                            onCommit((range.first + pendingTick * safeStep).coerceIn(range))
                            pickerOpen = false
                        },
                        modifier = Modifier.weight(1f),
                        role = GlassDialogButtonRole.Primary,
                    ) {
                        Text(
                            text = stringResource(R.string.koil_common_confirm),
                            style = MiuixTheme.textStyles.button,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    trailingContent: (@Composable () -> Unit)? = null,
    /** Inline content to the right of the title (a status badge). Passing it switches to a self-drawn title, because SwitchPreference's title takes only a String */
    titleTrailing: (@Composable () -> Unit)? = null,
) {
    if (titleTrailing == null) {
        // The switch row goes back to SwitchPreference, with extra content hung in endActions before the switch.
        SwitchPreference(
            checked = checked,
            onCheckedChange = onCheckedChange,
            title = title,
            summary = subtitle,
            endActions = {
                if (trailingContent != null) {
                    trailingContent()
                    Spacer(Modifier.width(8.dp))
                }
            },
        )
        return
    }
    // The badge must sit next to the title, so the title area is drawn here: BasicComponent's overload without a title,
    // with padding, minimum height and the whole-row tap ripple still supplied by miuix, and type size and colour taken from BasicComponent's
    // internal layout values (headline1 / body2), consistent with the SwitchPreference rows above.
    BasicComponent(
        endActions = {
            if (trailingContent != null) {
                trailingContent()
                Spacer(Modifier.width(8.dp))
            }
            // The Switch carries its own `Modifier.toggleable` (miuix 0.9.4 Switch.kt: toggleable when `onCheckedChange != null`,
            // semantics only otherwise), and it consumes the tap, so tapping the switch runs only this callback
            // and does not fire twice alongside the whole-row onClick as a "double flash".
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        },
        onClick = { onCheckedChange(!checked) },
        onClickLabel = title,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                fontSize = MiuixTheme.textStyles.headline1.fontSize,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.width(6.dp))
            titleTrailing()
        }
        Text(
            text = subtitle,
            fontSize = MiuixTheme.textStyles.body2.fontSize,
            // The same token as the summary inside SwitchPreference: this row is self-drawn when it carries a badge,
            // and it formerly used onBackgroundVariant, one step brighter than the other subtitles on the page, looking like another palette.
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
internal fun langLabel(lang: AppSettings.Language) = when (lang) {
    AppSettings.Language.SYSTEM -> stringResource(R.string.koil_lang_system)
    AppSettings.Language.ZH_CN -> stringResource(R.string.koil_lang_zh_cn)
    AppSettings.Language.ZH_TW -> stringResource(R.string.koil_lang_zh_tw)
    AppSettings.Language.EN -> stringResource(R.string.koil_lang_en)
}

@Composable
internal fun styleLabel(style: FloatingBottomBarStyle) = when (style) {
    FloatingBottomBarStyle.Miuix -> stringResource(R.string.koil_style_miuix)
    FloatingBottomBarStyle.IosLike -> stringResource(R.string.koil_style_ios)
}

@Composable
internal fun pagerGestureLabel(mode: PagerGestureMode) = when (mode) {
    PagerGestureMode.CrossAxis -> stringResource(R.string.koil_pager_gesture_cross_axis)
    PagerGestureMode.Native -> stringResource(R.string.koil_pager_gesture_native)
}
