package com.llpop.koil.ui.component

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.CheckboxDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The "this fill was full tank" marker, living inside the amount field as that field's trailing accessory.
 *
 * It deliberately uses the library's own [Checkbox] instead of a hand-drawn mark: the tick, the empty dot and the press
 * feedback (a circle-clipped alpha overlay, not a rectangular ripple) all come from the official side, so nothing here
 * has to track the library's look as it evolves.
 *
 * Two things are ours and only ours:
 * - the empty dot's fill: the official default is a mid grey that reads *lighter* than the field box it sits in, which
 *   makes the control look stuck on top of the surface instead of punched into it. It is recomputed from `onBackground`
 *   at a lower alpha than the field's own 26/255 in dark mode (deeper in light mode), so the dot is always one step
 *   darker than the box behind it;
 * - the end inset: it keeps the dot clear of the trailing corner curve and centers it on the same axis as the grade
 *   dropdown chevron.
 *
 * The checked state can also be announced after every tap through [onHint]: the dot alone carries no words, so the
 * change is confirmed on a visible hint bar. Call sites whose bar would be hidden (an overlay covers the root bar)
 * mount their own bar and pass the same lambda.
 */
@Composable
fun FullTankCheckbox(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    endInset: Dp = FieldTrailingActionCenterFromEnd - FullTankCheckboxSize / 2,
    /** Announces the new state on the visible hint bar; leave null where that bar would be covered. */
    onHint: ((String) -> Unit)? = null,
) {
    val scheme = MiuixTheme.colorScheme
    val isDark = scheme.background.luminance() < 0.5f
    val explanation = stringResource(R.string.koil_add_full_tank)
    val fullLabel = stringResource(R.string.koil_add_full_tank_on)
    val shortLabel = stringResource(R.string.koil_add_full_tank_off)
    // The field box is `onBackground` at 26/255 in dark mode (24/255 in light): one step the other way keeps the empty
    // dot darker than the box it is drawn on rather than lighter.
    val emptyAlpha = if (isDark) 12f / 255f else 40f / 255f
    val dashAlpha = if (isDark) 0.62f else 0.55f
    // The "not a full tank" mark is the library's indeterminate form — a filled dot with a dash through it — but in the
    // neutral fill above instead of the blue fill, so a glance reads "held back", not "partially chosen in blue".
    //
    // The library resolves its dot fill as `state == Off ? unchecked : checked`, so the indeterminate state paints the
    // *checked* fill and the *checked* mark colour. The neutral palette therefore has to be handed over as the checked
    // slot, and it is only handed over while the control really is indeterminate: when it is checked the defaults (blue
    // fill, white tick) stay untouched.
    val colors = if (checked) {
        CheckboxDefaults.checkboxColors()
    } else {
        CheckboxDefaults.checkboxColors().copy(
            checkedBackgroundColor = scheme.onBackground.copy(alpha = emptyAlpha),
            disabledCheckedBackgroundColor = scheme.onBackground.copy(alpha = emptyAlpha),
            checkedForegroundColor = scheme.onBackground.copy(alpha = dashAlpha),
            disabledCheckedForegroundColor = scheme.onBackground.copy(alpha = dashAlpha),
        )
    }
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            state = if (checked) ToggleableState.On else ToggleableState.Indeterminate,
            onClick = {
                val next = !checked
                onCheckedChange(next)
                onHint?.invoke(if (next) fullLabel else shortLabel)
            },
            colors = colors,
            modifier = Modifier.semantics { contentDescription = explanation },
        )
        if (endInset > 0.dp) Spacer(Modifier.width(endInset))
    }
}
