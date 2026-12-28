package com.llpop.koil.ui.screen

import com.llpop.koil.ui.component.rememberPopupBackdrop
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.drop
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.glass.GlassTextFieldDefaults
import com.llpop.koil.ui.component.KOiLDecimalInput
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.domain.logic.NumberFormat
import com.llpop.koil.ui.component.gradeValueLabel
import com.llpop.koil.ui.component.fieldSurfaceColor
import com.llpop.koil.ui.screen.records.DialogUiState
import com.llpop.koil.ui.theme.KOiLColors
import com.llpop.koil.ui.component.provinceLabel
import kotlin.math.abs
import top.yukonga.miuix.kmp.basic.DropdownArrowEndAction
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.theme.KOiLType
import top.yukonga.miuix.kmp.glass.glassPopupAnchorValue
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import com.llpop.koil.ui.component.LocalOnGlassSurface
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import com.llpop.koil.ui.component.GlassPopupOverlay
import com.llpop.koil.ui.component.FullTankCheckbox
import com.llpop.koil.ui.component.PayableFillIcon
import com.llpop.koil.ui.component.payableFillSuggestion
import com.llpop.koil.ui.component.KOiLDateField
import com.llpop.koil.ui.component.KOiLFormSheet
import com.llpop.koil.ui.component.rememberSnackbar
import com.llpop.koil.ui.component.rememberImeFieldScrollRequester
import com.llpop.koil.ui.component.icons.KOiLIcons



// ===== Edit-record dialog (a replica of the back-entry card: field structure / icons / red error state / mileage range hint / validation hint bar / payable read-only auto-computed / save grey-to-blue; the only difference: the date is read-only) =====
@Composable
internal fun EditRecordDialog(
    uiState: DialogUiState,
    onMileageChange: (String) -> Unit,
    onOilAmountChange: (String) -> Unit,
    onActualAmountChange: (String) -> Unit,
    onGradeChange: (String) -> Unit,
    onProvinceChange: (String) -> Unit,
    onFullTankChange: (Boolean) -> Unit,
    onPayableChange: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    // Saving / confirming drops focus: a focused field in the overlay keeps the cursor blinking, and the keyboard may pop back after the panel retracts.
    // Every save entry (bottom save, title-bar tick) goes through this one wrapper, so fixing it once is enough
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val dismissFocusAndSave: () -> Unit = {
        focusManager.clearFocus(force = true)
        keyboard?.hide()
        onSave()
    }
    // Hints raised inside this sheet go to the one global hint layer (HintLayer): a floating capsule in its own window,
    // above every overlay. This sheet used to mount its own bar in an `overlay` slot, which was a second form of the
    // same thing — one message, one look, one layer, everywhere.
    val emitHint = rememberSnackbar()
    KOiLFormSheet(
        show = true,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.koil_rec_edit_title),
        // The tick in the header's right slot equals the bottom save, with exactly the same enablement criteria as the save button
        onConfirm = dismissFocusAndSave,
        confirmEnabled = uiState.editReady && !uiState.isSavingEdit,
    ) {
        Column {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)) {
            // Fuelling province (the same dropdown as the settings page)
            ProvinceSelectField(province = uiState.editProvince, onProvinceChange = onProvinceChange)
            Spacer(Modifier.height(14.dp))
            // First row: date (read-only, unmodifiable) + grade (drives that day's reference price)
            Row(verticalAlignment = Alignment.Top) {
                KOiLDateField(
                    modifier = Modifier.weight(1f),
                    date = uiState.editDate,
                    recordDates = uiState.editRecordDates,
                    onDateSelected = null,
                )
                Spacer(Modifier.width(14.dp))
                GradePriceSelect(
                    grade = uiState.editGrade,
                    price = uiState.editReferencePrice,
                    onGradeSelected = onGradeChange,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(14.dp))
            // Opening shows the mileage range hint for that date (read-only) at once (aligned with the back-entry card: between the date and mileage rows)
            if (uiState.editRangeMin != null || uiState.editRangeMax != null) {
                MileageRangeHint(
                    rangeMin = uiState.editRangeMin,
                    rangeMax = uiState.editRangeMax,
                )
                Spacer(Modifier.height(14.dp))
            }
            // Second row: mileage + volume (red error state aligned with the back-entry card)
            Row {
                EditField(
                    label = stringResource(R.string.koil_add_field_mileage),
                    icon = KOiLIcons.Speed,
                    value = uiState.editMileage,
                    onValueChange = onMileageChange,
                    keyboardType = KeyboardType.Number,
                    error = uiState.editMileageConflictType.isNotBlank() || uiState.editSameDayExists,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(14.dp))
                EditField(
                    label = stringResource(R.string.koil_add_field_oil_amount),
                    icon = KOiLIcons.WaterDrop,
                    value = uiState.editOilAmount,
                    onValueChange = onOilAmountChange,
                    keyboardType = KeyboardType.Decimal,
                    error = uiState.editOverTank,
                    modifier = Modifier.weight(1f),
                    trailing = if (uiState.editOilAmount.isNotBlank()) {
                        {
                            FullTankCheckbox(
                                checked = uiState.editIsFullTank,
                                onCheckedChange = onFullTankChange,
                                onHint = emitHint,
                            )
                        }
                    } else {
                        null
                    },
                )
            }
            Spacer(Modifier.height(14.dp))
            // Third row: payable (read-only, auto-computed) + paid (aligned with the back-entry card)
            Row {
                EditField(
                    label = stringResource(R.string.koil_add_field_payable),
                    icon = KOiLIcons.Payable,
                    value = uiState.editPayableAmount,
                    onValueChange = onPayableChange,
                    keyboardType = KeyboardType.Decimal,
                    readOnly = true,
                    // Placeholder when payable is not computed (volume / reference price missing)
                    placeholder = stringResource(R.string.koil_rec_payable_pending),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(14.dp))
                EditField(
                    label = stringResource(R.string.koil_add_field_actual),
                    icon = KOiLIcons.IncomeReceipt,
                    value = uiState.editActualAmount,
                    onValueChange = onActualAmountChange,
                    isLastField = true,
                    keyboardType = KeyboardType.Decimal,
                    error = uiState.editDeviationExceeded || uiState.editOverPayable,
                    modifier = Modifier.weight(1f),
                    fillSuggestion = payableFillSuggestion(
                        actualAmount = uiState.editActualAmount,
                        payableAmount = uiState.editPayableAmount,
                    ),
                )
            }
            }
            // The spacing under the click row is allocated by "whether the block really renders": that is decided only by the two predicates below,
            // and the card and hint bar no longer judge it each (otherwise fixing one and forgetting the other leaves a gap with no content).
            // top 16dp = block model ③ "block bottom edge → content block below", outside the highlight (the sheet's highlight stops at the block's bottom edge).
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp)) {
                val hasSummary = hasPaymentSummary(
                    uiState.editPayableAmount.toDoubleOrNull(),
                    uiState.editActualAmount.toDoubleOrNull(),
                    uiState.editOilAmount.toDoubleOrNull(),
                    uiState.editReferencePrice,
                )
                val hasHint = hasPrecheckHint(
                    beforeFirst = uiState.editBeforeFirst,
                    sameDayExists = uiState.editSameDayExists,
                    mileageConflictType = uiState.editMileageConflictType,
                    deviationExceeded = uiState.editDeviationExceeded,
                    overPayable = uiState.editOverPayable,
                    overTank = uiState.editOverTank,
                    ready = uiState.editReady,
                )
                // The paid summary block (aligned with the web PaymentSummaryCard: discount overview / actual unit price / reference price comparison)
                if (hasSummary) {
                    PaymentSummaryCard(
                        payable = uiState.editPayableAmount.toDoubleOrNull(),
                        actual = uiState.editActualAmount.toDoubleOrNull(),
                        fuelAmount = uiState.editOilAmount.toDoubleOrNull(),
                        referencePrice = uiState.editReferencePrice,
                    )
                    // This 8dp only needs to exist when the card really drew
                    if (hasHint) Spacer(Modifier.height(8.dp))
                }
                if (hasHint) {
                    // The edit validation hint bar (a replica of the back-entry card: date boundaries / same-day duplicate / mileage chain / deviation A+B / paid > payable / tank capacity, green when passing)
                    BackfillPrecheckHint(
                        beforeFirst = uiState.editBeforeFirst,
                        sameDayExists = uiState.editSameDayExists,
                        mileageConflictType = uiState.editMileageConflictType,
                        mileageConflictDate = uiState.editMileageConflictDate,
                        mileageConflictValue = uiState.editMileageConflictValue,
                        deviationPct = uiState.editDeviationPct,
                        deviationExceeded = uiState.editDeviationExceeded,
                        overPayable = uiState.editOverPayable,
                        overTank = uiState.editOverTank,
                        tankCapacity = uiState.editTankCapacity,
                        ready = uiState.editReady,
                        readyText = stringResource(R.string.koil_rec_edit_ready),
                    )
                }
                // Save-failure hints (unique constraint conflicts etc.)
                if (uiState.saveError) {
                    Spacer(Modifier.height(8.dp))
                    SaveErrorHint()
                }
                // These 20dp are the "content block → button row" gap: drawn only when a block really renders. In the empty state the block's bottom edge
                // is already in place thanks to the column's top 16dp (block model ③), and adding 20dp would make 36dp —
                // exactly the loose value the developer originally complained about; conditioned, the empty state is 16dp, matching the finalized design.
                if (hasSummary || hasHint || uiState.saveError) {
                    Spacer(Modifier.height(20.dp))
                }
                Row(modifier = Modifier.fillMaxWidth()) {
                    GlassDialogButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                        role = GlassDialogButtonRole.Normal,
                    ) {
                        Text(
                            text = stringResource(R.string.koil_common_cancel),
                            style = MiuixTheme.textStyles.button,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    GlassDialogButton(
                        onClick = dismissFocusAndSave,
                        modifier = Modifier.weight(1f),
                        enabled = uiState.editReady && !uiState.isSavingEdit,
                        // The Primary role = primary base: lit only when validation passes, the grey-out meaning matching the former "blue means save"
                        role = GlassDialogButtonRole.Primary,
                    ) {
                        Text(
                            text = stringResource(R.string.koil_common_save),
                            style = MiuixTheme.textStyles.button,
                        )
                    }
                }
            }
        }
    }
}

/** Back-entry validation hints (user-confirmed rules: earlier than the first record / same-day duplicate / mileage chain / deviation A+B / paid > payable / tank capacity, green when passing; readyText supports different wording for the edit and back-entry cards) */
@Composable
internal fun BackfillPrecheckHint(
    beforeFirst: Boolean,
    sameDayExists: Boolean,
    mileageConflictType: String,
    mileageConflictDate: String,
    mileageConflictValue: Double,
    deviationPct: Double?,
    deviationExceeded: Boolean,
    overPayable: Boolean,
    overTank: Boolean,
    tankCapacity: Double,
    ready: Boolean,
    readyText: String,
) {
    // "Whether to draw" is decided by the caller's hasPrecheckHint, so no check is repeated here;
    // the when's else below is only a fallback (the predicates guarantee at least one match)
    val text = when {
        beforeFirst -> stringResource(R.string.koil_rec_bf_before_first)
        sameDayExists -> stringResource(R.string.koil_rec_bf_dup)
        mileageConflictType == "prev" -> stringResource(
            R.string.koil_rec_bf_mileage_prev, mileageConflictDate, mileageConflictValue
        )
        mileageConflictType == "next" -> stringResource(
            R.string.koil_rec_bf_mileage_next, mileageConflictDate, mileageConflictValue
        )
        deviationExceeded && deviationPct != null -> stringResource(
            R.string.koil_precheck_deviation, deviationPct
        )
        overPayable -> stringResource(R.string.koil_precheck_over_payable)
        overTank -> stringResource(R.string.koil_precheck_over_tank, tankCapacity.toInt())
        ready -> readyText
        else -> return
    }
    val blocking = beforeFirst || sameDayExists ||
        mileageConflictType.isNotBlank() || deviationExceeded || overPayable || overTank
    val onGlass = LocalOnGlassSurface.current
    // Semantic container colours are 10% alpha tints tuned for solid cards; on a sampled glass overlay they are halved again,
    // otherwise the whole bar shows as a patch of colour. The meaning is left to the text colour itself.
    val (bg, fg) = if (blocking) KOiLColors.CautionContainer to KOiLColors.Caution
    else KOiLColors.SuccessContainer to KOiLColors.Success
    val bgOnGlass = if (onGlass) bg.copy(alpha = 0.055f) else bg
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(bgOnGlass)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(text, fontSize = KOiLType.BodySmall, color = fg)
    }
}

/** Back-entry / edit save-failure hint (red), never swallowing the exception silently */
@Composable
internal fun SaveErrorHint() {
    // As the validation bar above: the tint is thinned on glass so a red patch does not sit on the surface
    val onGlass = LocalOnGlassSurface.current
    val bg = if (onGlass) KOiLColors.ErrorContainer.copy(alpha = 0.055f) else KOiLColors.ErrorContainer
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = stringResource(R.string.koil_rec_save_failed),
            fontSize = KOiLType.BodySmall,
            color = KOiLColors.Error,
        )
    }
}

/** The mileage range hint shown once a date is picked (neutral information, non-blocking) */
@Composable
internal fun MileageRangeHint(rangeMin: Double?, rangeMax: Double?) {
    val text = when {
        rangeMin != null && rangeMax != null ->
            stringResource(R.string.koil_rec_bf_mileage_range, rangeMin.toInt(), rangeMax.toInt())
        rangeMin != null ->
            stringResource(R.string.koil_rec_bf_mileage_range_min, rangeMin.toInt())
        else ->
            stringResource(R.string.koil_rec_bf_mileage_range_max, rangeMax?.toInt() ?: 0)
    }
    // On a solid card this layer is 8% white + fixed grey text; on sampled glass a white base glows into a patch,
    // and the grey text fades on a light theme's white glass. On glass it becomes an extremely low-alpha onSurface groove + a theme-following grey.
    val onGlass = LocalOnGlassSurface.current
    val hintBg = if (onGlass) {
        MiuixTheme.colorScheme.onSurface.copy(alpha = 0.05f)
    } else {
        Color(0x14FFFFFF)
    }
    val hintTextColor = if (onGlass) {
        MiuixTheme.colorScheme.onSurface.copy(alpha = 0.7f)
    } else {
        Color(0xFF9AA0A6)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(hintBg)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(text, fontSize = KOiLType.BodySmall, color = hintTextColor)
    }
}

/** Fuelling province selection field (anchored dropdown: pops right under the field, flips up when space runs out, base colour the same as the home dropdown, drives the reference price / payable / deviation pre-checks) */
/** Fuelling province selection field (official glass dropdown: hosted at Scaffold root level, glass panel + page backdrop sampling) */
/** Fuelling province selection field (grey rounded-box trigger + official glass dropdown, panel hung on the root Scaffold's full-screen layer) */
@Composable
internal fun ProvinceSelectField(province: String, onProvinceChange: (String) -> Unit) {
    val showPicker = remember { mutableStateOf(false) }
    val anchorBounds = remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    // The value text acts as the anchor: the panel expands from the value and the value fades during expansion (the same as the settings dropdown)
    val popupAnchor = rememberGlassPopupAnchor()
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = KOiLIcons.FuelPump,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.onBackgroundVariant,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = stringResource(R.string.koil_rec_field_province),
                fontSize = KOiLType.BodySmall,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                // Isomorphic to GlassTextField, so the height naturally matches the field's row height
                .clip(RoundedCornerShape(GlassTextFieldDefaults.CornerRadius))
                .background(fieldSurfaceColor())
                .onGloballyPositioned { anchorBounds.value = it.boundsInWindow() }
                .clickable { showPicker.value = true }
                .padding(
                    horizontal = GlassTextFieldDefaults.InsideMargin.width,
                    vertical = GlassTextFieldDefaults.InsideMargin.height,
                ),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (province.isBlank()) stringResource(R.string.koil_add_pick_province) else provinceLabel(province),
                    style = MiuixTheme.textStyles.main,
                    fontWeight = if (province.isBlank()) FontWeight.Normal else FontWeight.Bold,
                    color = if (province.isBlank()) MiuixTheme.colorScheme.onBackgroundVariant else MiuixTheme.colorScheme.onBackground,
                    maxLines = 1,
                )
                Spacer(Modifier.weight(1f))
                // The anchor hangs only on the right chevron: the value stays on the left and the panel aligns the field's right edge to the chevron group's right edge
                Row(
                    modifier = Modifier.glassPopupAnchorValue(popupAnchor),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DropdownArrowEndAction(actionColor = MiuixTheme.colorScheme.onBackgroundVariant)
                }
            }
        }
    }
    GlassPopupOverlay(
        show = showPicker.value,
        anchorBounds = anchorBounds.value,
        anchor = popupAnchor,
        backdrop = rememberPopupBackdrop(),
        onDismissRequest = { showPicker.value = false },
        maxHeight = 360.dp,
    ) {
        PROVINCES.forEach { p ->
            GlassPopupItem(
                text = provinceLabel(p),
                selected = p == province,
                onClick = {
                    onProvinceChange(p)
                    showPicker.value = false
                },
            )
        }
    }
}

/** The paid summary block (aligned with the web PaymentSummaryCard: discount overview / actual unit price · reference price comparison) */
@Composable
internal fun PaymentSummaryCard(
    payable: Double?,
    actual: Double?,
    fuelAmount: Double?,
    referencePrice: Double?,
) {
    // "Whether to draw" is decided by the caller's hasPaymentSummary: with neither row having content the caller never calls it,
    // so no check is repeated here (otherwise the same condition is copied twice and one copy gets forgotten).
    val hasPayable = payable != null && payable > 0
    val hasActual = actual != null && actual > 0
    val hasFuel = fuelAmount != null && fuelAmount > 0
    val hasReference = referencePrice != null && referencePrice > 0

    val green = KOiLColors.Success
    val amber = KOiLColors.Caution
    val gray = MiuixTheme.colorScheme.onBackgroundVariant

    // First row: discount overview (shown when payable and paid both exist)
    var savingsText: String? = null
    var savingsColor: Color = gray
    if (hasPayable && hasActual) {
        val diff = payable - actual
        val pct = if (payable > 0) diff / payable * 100 else 0.0
        // The sign is decided by the display basis (money shows to the cent), avoiding a green / yellow mark on "¥0.00"
        val sign = NumberFormat.signumAtDisplay(diff)
        when {
            sign > 0 -> { savingsText = stringResource(R.string.koil_ps_savings, abs(diff), abs(pct)); savingsColor = green }
            sign < 0 -> { savingsText = stringResource(R.string.koil_ps_overpay, abs(diff)); savingsColor = amber }
            else -> { savingsText = stringResource(R.string.koil_ps_no_savings); savingsColor = gray }
        }
    }

    // Second row: the actual unit price comparison (volume > 0 and paid > 0)
    val actualUnitPrice = if (hasFuel && hasActual) actual / fuelAmount else null
    var unitDiffText: String? = null
    var unitDiffColor: Color = gray
    if (actualUnitPrice != null && actualUnitPrice > 0 && hasReference) {
        val diff = referencePrice - actualUnitPrice
        val pct = if (referencePrice > 0) diff / referencePrice * 100 else 0.0
        val sign = NumberFormat.signumAtDisplay(diff)
        when {
            sign > 0 -> { unitDiffText = stringResource(R.string.koil_ps_save_per_l, abs(diff), abs(pct)); unitDiffColor = green }
            sign < 0 -> { unitDiffText = stringResource(R.string.koil_ps_dear_per_l, abs(diff), abs(pct)); unitDiffColor = amber }
            else -> { unitDiffText = stringResource(R.string.koil_ps_match_ref); unitDiffColor = gray }
        }
    }

    // Discount overview block: 35% surfaceVariant is a very pale grey on a solid card; on sampled glass,
    // in the light theme surfaceVariant is near white and would become an obvious white card. On glass it becomes
    // an extremely low-alpha onSurface groove, only separating the layer from the input fields.
    val onGlass = LocalOnGlassSurface.current
    val summaryBg = if (onGlass) MiuixTheme.colorScheme.onSurface.copy(alpha = 0.05f)
    else MiuixTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(summaryBg)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Column {
            if (savingsText != null && hasPayable && hasActual) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.koil_ps_payable_actual, payable, actual),
                        fontSize = KOiLType.BodySmall,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Text(savingsText, fontSize = KOiLType.Body, fontWeight = FontWeight.SemiBold, color = savingsColor)
                }
                Spacer(Modifier.height(6.dp))
            }
            if (unitDiffText != null && actualUnitPrice != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = buildString {
                            append(stringResource(R.string.koil_ps_actual_unit, actualUnitPrice))
                            if (hasReference) append("  ·  ").append(stringResource(R.string.koil_ps_ref_price, referencePrice))
                        },
                        fontSize = KOiLType.BodySmall,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Text(unitDiffText, fontSize = KOiLType.BodySmall, fontWeight = FontWeight.Medium, color = unitDiffColor)
                }
            }
        }
    }
}

/**
 * The single criterion for "does the card draw", by which the caller decides whether to draw the card and whether to add the 8dp gap.
 * The condition uses the same fields as `BackfillPrecheckHint` internally, and the card itself does not judge twice.
 */
internal fun hasPaymentSummary(payable: Double?, actual: Double?, fuelAmount: Double?, referencePrice: Double?): Boolean {
    val hasPayable = payable != null && payable > 0
    val hasActual = actual != null && actual > 0
    val hasFuel = fuelAmount != null && fuelAmount > 0
    val hasReference = referencePrice != null && referencePrice > 0
    return (hasPayable && hasActual) || (hasFuel && hasActual && hasReference)
}

/** Keeps the rendering condition consistent with [BackfillPrecheckHint] (takes no height when there is neither a hint nor a pass) */
internal fun hasPrecheckHint(
    beforeFirst: Boolean,
    sameDayExists: Boolean,
    mileageConflictType: String,
    deviationExceeded: Boolean,
    overPayable: Boolean,
    overTank: Boolean,
    ready: Boolean,
): Boolean = beforeFirst || sameDayExists || mileageConflictType.isNotBlank() ||
    deviationExceeded || overPayable || overTank || ready

/** Back-entry dialog field (aligned with the home entry card's FormField: icon + label row, red error-state border / icon / label) */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditField(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    value: String,
    onValueChange: (String) -> Unit,
    // Modifier takes the first optional parameter slot (Compose convention)
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    readOnly: Boolean = false,
    error: Boolean = false,
    placeholder: String? = null,
    /** The last editable field in this window: Enter closes the keyboard instead of jumping to the next item */
    isLastField: Boolean = false,
    /** An accessory drawn inside the field box at its trailing edge; the text area gives way to it on its own. */
    trailing: (@Composable () -> Unit)? = null,
    /** A payable value offered only while this field is focused and empty; selecting it writes through [onValueChange]. */
    fillSuggestion: String? = null,
) {
    val errorColor = KOiLColors.Error
    val focusManager = LocalFocusManager.current
    val submitTick = remember { mutableIntStateOf(0) }
    val advanceFromField: () -> Unit = {
        if (isLastField) focusManager.clearFocus() else focusManager.moveFocus(FocusDirection.Next)
    }
    LaunchedEffect(Unit) {
        snapshotFlow { submitTick.intValue }.drop(1).collect { advanceFromField() }
    }
    val state = rememberTextFieldState(value)
    var fieldFocused by remember { mutableStateOf(false) }
    val activeFillSuggestion = fillSuggestion?.takeIf { fieldFocused && state.text.isEmpty() }
    val overlayText = activeFillSuggestion ?: placeholder
    // After the keyboard appears this field is scrolled into view (the app-wide basis): the overlay only lifts the panel to the keyboard top,
    // and on a short viewport (split screen / landscape) the panel's visible height is squeezed, so that lift is not enough and the field sticks half-hidden at the boundary.
    val fieldBringIntoView = rememberImeFieldScrollRequester(fieldFocused)
    // Refilled when the external value changes; only overwritten while unfocused, so the cursor being typed into is not interrupted
    LaunchedEffect(value, fieldFocused) {
        if (!fieldFocused && state.text.toString() != value) {
            state.setTextAndPlaceCursorAtEnd(value)
        }
    }
    // The text snapshot is collected once for the field's lifetime, so the callback has to be read through a
    // refreshed holder: a stale lambda would push its own older value back into the caller right after a write
    // from outside (candidate chips, fill suggestions), undoing what the caller just set.
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.drop(1).collect { currentOnValueChange(it) }
    }
    // The same palette as the settings page: the default glass surface base + a primary border on focus, and the error state swaps only the red
    val tfColors = if (error) {
        GlassTextFieldDefaults.textFieldColors(labelColor = errorColor, borderColor = errorColor)
    } else {
        GlassTextFieldDefaults.textFieldColors()
    }
    Column(modifier = modifier.bringIntoViewRequester(fieldBringIntoView)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (error) errorColor else MiuixTheme.colorScheme.onBackgroundVariant,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = label,
                fontSize = KOiLType.BodySmall,
                color = if (error) errorColor else MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
        Spacer(Modifier.height(6.dp))
        // miuix TextField has no placeholder parameter, so a Box overlay implements the "to be computed" placeholder (shown when value is empty)
        Box(modifier = Modifier.fillMaxWidth()) {
            GlassTextField(
                state = state,
                modifier = Modifier
                    .fillMaxWidth()
                    // Read-only fields (the auto-computed payable) stay out of the focus order
                    .focusProperties { canFocus = !readOnly }
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown &&
                            (event.key == Key.Enter || event.key == Key.NumPadEnter)
                        ) {
                            advanceFromField()
                            true
                        } else {
                            false
                        }
                    }
                    .onFocusChanged { fieldFocused = it.isFocused },
                readOnly = readOnly,
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(
                    keyboardType = keyboardType,
                    imeAction = if (isLastField) ImeAction.Done else ImeAction.Next,
                ),
                onKeyboardAction = { advanceFromField() },
                colors = tfColors,
                inputTransformation = KOiLDecimalInput { submitTick.intValue++ },
                trailingIcon = if (activeFillSuggestion != null || trailing != null) {
                    {
                        if (activeFillSuggestion != null) {
                            PayableFillIcon(
                                onClick = {
                                    state.setTextAndPlaceCursorAtEnd(activeFillSuggestion)
                                    onValueChange(activeFillSuggestion)
                                },
                            )
                        } else {
                            trailing?.invoke()
                        }
                    }
                } else {
                    null
                },
            )
            if (overlayText != null && state.text.isEmpty()) {
                Text(
                    text = overlayText,
                    // The same size as the text typed inside
                    style = MiuixTheme.textStyles.main,
                    color = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.5f),
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = GlassTextFieldDefaults.InsideMargin.width),
                )
            }
        }
    }
}

/** Grade selection + that day's reference price (aligned with the home entry GradeField: shows `92# · ¥X.XX/L`, tapping pops the anchored dropdown) */
/** Grade selection + that day's reference price (official glass dropdown, the price goes through the summary row) */
/** Grade selection + that day's reference price (grey rounded-box trigger + official glass dropdown) */
@Composable
internal fun GradePriceSelect(
    grade: String,
    price: Double?,
    onGradeSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val gradeLabels = listOf("92", "95", "98", "0")
    val showMenu = remember { mutableStateOf(false) }
    val anchorBounds = remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    val popupAnchor = rememberGlassPopupAnchor()
    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = KOiLIcons.OilBarrel,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.onBackgroundVariant,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(text = stringResource(R.string.koil_rec_grade), fontSize = KOiLType.BodySmall, color = MiuixTheme.colorScheme.onBackgroundVariant)
        }
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                // Isomorphic to GlassTextField (same corners / same padding / same row height), so the heights come out equal naturally
                .clip(RoundedCornerShape(GlassTextFieldDefaults.CornerRadius))
                .background(fieldSurfaceColor())
                .onGloballyPositioned { anchorBounds.value = it.boundsInWindow() }
                .clickable { showMenu.value = true }
                .padding(
                    horizontal = GlassTextFieldDefaults.InsideMargin.width,
                    vertical = GlassTextFieldDefaults.InsideMargin.height,
                ),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    // Shares gradeValueLabel with the home entry card: grades show only the label (`0#` / `92#`)
                    text = gradeValueLabel(grade, price),
                    style = MiuixTheme.textStyles.main,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                // The anchor hangs only on the right chevron: the value stays on the left and the panel's right edge aligns with the field's right edge
                Row(
                    modifier = Modifier.glassPopupAnchorValue(popupAnchor),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DropdownArrowEndAction(actionColor = MiuixTheme.colorScheme.onBackgroundVariant)
                }
            }
        }
    }
    GlassPopupOverlay(
        show = showMenu.value,
        anchorBounds = anchorBounds.value,
        anchor = popupAnchor,
        backdrop = rememberPopupBackdrop(),
        onDismissRequest = { showMenu.value = false },
        maxHeight = 240.dp,
    ) {
        gradeLabels.forEach { g ->
            val label = if (g == "0") stringResource(R.string.koil_add_grade_diesel)
                else stringResource(R.string.koil_add_grade_gasoline, g)
            GlassPopupItem(
                text = label,
                selected = g == grade,
                onClick = {
                    onGradeSelected(g)
                    showMenu.value = false
                },
            )
        }
    }
}
