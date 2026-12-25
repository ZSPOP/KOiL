package com.llpop.koil.ui.component

import androidx.compose.ui.unit.dp

/**
 * Shared optical center for trailing actions in entry fields.
 *
 * The grade and date dropdown chevrons settle about 21dp from the field's trailing edge. Checkbox and filled action
 * boxes have different widths, so each end inset is derived from this center instead of sharing one right gap.
 */
internal val FieldTrailingActionCenterFromEnd = 21.dp

/** Miuix [top.yukonga.miuix.kmp.basic.Checkbox] lays out at 26dp. */
internal val FullTankCheckboxSize = 26.dp

/** Size of the payable-to-paid fill action box. */
internal val PayableFillIconSize = 28.dp
