package com.llpop.koil.ui.screen

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.ui.screen.records.DialogUiState
import com.llpop.koil.ui.screen.records.RecordsViewModel
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.component.FullTankCheckbox
import com.llpop.koil.ui.component.payableFillSuggestion
import com.llpop.koil.ui.component.KOiLDateField
import com.llpop.koil.ui.component.KOiLFormSheet
import com.llpop.koil.ui.component.rememberSnackbar
import com.llpop.koil.ui.component.icons.KOiLIcons

/**
 * The back-entry fuelling dialog (source=backfill_modal).
 *
 * It used to be hard-coded inside [RecordsScreen]; the month detail page's top bar needs the same dialog, so it is extracted here.
 * State and validation all come from [RecordsViewModel], so both pages get exactly the same form, hints and button criteria.
 */
@Composable
internal fun RecordsBackfillSheet(
    dlg: DialogUiState,
    viewModel: RecordsViewModel,
) {
    if (dlg.showBackfillDialog) {
        // Hints go to the one global hint layer (HintLayer), the floating capsule in its own window above every overlay —
        // this sheet used to mount a local bar in an `overlay` slot instead, a second form of the same thing.
        val emitHint = rememberSnackbar()
        KOiLFormSheet(
            show = true,
            onDismissRequest = viewModel::cancelBackfill,
            title = stringResource(R.string.koil_rec_backfill_title),
            // The tick in the header's right slot equals the bottom save, with the same enablement criteria as the save button
            onConfirm = viewModel::saveBackfill,
            confirmEnabled = dlg.backfillReady && !dlg.isSavingBackfill,
        ) {
            Column {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)) {
                // Fuelling province (the same dropdown as the settings page)
                ProvinceSelectField(province = dlg.backfillProvince, onProvinceChange = viewModel::setBackfillProvince)
                Spacer(Modifier.height(14.dp))
                // First row: date (editable in the calendar) + grade (drives the reference price for that day)
                Row(verticalAlignment = Alignment.Top) {
                    KOiLDateField(modifier = Modifier.weight(1f), date = dlg.backfillDate, recordDates = dlg.backfillRecordDates, onDateSelected = viewModel::setBackfillDate)
                    Spacer(Modifier.width(14.dp))
                    GradePriceSelect(
                        grade = dlg.backfillGrade,
                        price = dlg.backfillReferencePrice,
                        onGradeSelected = viewModel::setBackfillGrade,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(14.dp))
                // After picking a date, the mileage range for that interval can be entered (between the date and mileage rows)
                if (dlg.backfillRangeMin != null || dlg.backfillRangeMax != null) {
                    MileageRangeHint(
                        rangeMin = dlg.backfillRangeMin,
                        rangeMax = dlg.backfillRangeMax,
                    )
                    Spacer(Modifier.height(14.dp))
                }
                // Second row: mileage + fuel volume (icons / red error state aligned with the home entry card)
                Row {
                    EditField(
                        label = stringResource(R.string.koil_add_field_mileage),
                        icon = KOiLIcons.Speed,
                        value = dlg.backfillMileage,
                        onValueChange = viewModel::setBackfillMileage,
                        keyboardType = KeyboardType.Number,
                        error = dlg.backfillMileageConflictType.isNotBlank() || dlg.backfillSameDayExists,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(14.dp))
                    EditField(
                        label = stringResource(R.string.koil_add_field_oil_amount),
                        icon = KOiLIcons.WaterDrop,
                        value = dlg.backfillOilAmount,
                        onValueChange = viewModel::setBackfillOilAmount,
                        keyboardType = KeyboardType.Decimal,
                        error = dlg.backfillOverTank,
                        modifier = Modifier.weight(1f),
                        trailing = if (dlg.backfillOilAmount.isNotBlank()) {
                            {
                                FullTankCheckbox(
                                    checked = dlg.backfillIsFullTank,
                                    onCheckedChange = viewModel::setBackfillFullTank,
                                    onHint = emitHint,
                                )
                            }
                        } else {
                            null
                        },
                    )
                }
                Spacer(Modifier.height(14.dp))
                // Third row: payable (read-only, auto-computed) + paid (aligned with the home entry card)
                Row {
                    EditField(
                        label = stringResource(R.string.koil_add_field_payable),
                        icon = KOiLIcons.Payable,
                        value = dlg.backfillPayableAmount,
                        onValueChange = {},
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
                        value = dlg.backfillActualAmount,
                        onValueChange = viewModel::setBackfillActualAmount,
                        keyboardType = KeyboardType.Decimal,
                        error = dlg.backfillDeviationExceeded || dlg.backfillOverPayable,
                        modifier = Modifier.weight(1f),
                        fillSuggestion = payableFillSuggestion(
                            actualAmount = dlg.backfillActualAmount,
                            payableAmount = dlg.backfillPayableAmount,
                        ),
                    )
                }
                }
                // The spacing under the click row is allocated by "whether the block really renders": that is decided only by the two predicates below,
                // and the card and hint bar no longer judge it each (otherwise fixing one and forgetting the other leaves a gap with no content).
                // top 16dp = block model ③ "block bottom edge → content block below", outside the highlight (the sheet's highlight stops at the block's bottom edge).
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp)) {
                    val hasSummary = hasPaymentSummary(
                        dlg.backfillPayableAmount.toDoubleOrNull(),
                        dlg.backfillActualAmount.toDoubleOrNull(),
                        dlg.backfillOilAmount.toDoubleOrNull(),
                        dlg.backfillReferencePrice,
                    )
                    val hasHint = hasPrecheckHint(
                        beforeFirst = dlg.backfillBeforeFirst,
                        sameDayExists = dlg.backfillSameDayExists,
                        mileageConflictType = dlg.backfillMileageConflictType,
                        deviationExceeded = dlg.backfillDeviationExceeded,
                        overPayable = dlg.backfillOverPayable,
                        overTank = dlg.backfillOverTank,
                        ready = dlg.backfillReady,
                    )
                    // The paid summary block (aligned with the web PaymentSummaryCard: discount overview / actual unit price / reference price comparison)
                    if (hasSummary) {
                        PaymentSummaryCard(
                            payable = dlg.backfillPayableAmount.toDoubleOrNull(),
                            actual = dlg.backfillActualAmount.toDoubleOrNull(),
                            fuelAmount = dlg.backfillOilAmount.toDoubleOrNull(),
                            referencePrice = dlg.backfillReferencePrice,
                        )
                        // This 8dp only needs to exist when the card really drew
                        if (hasHint) Spacer(Modifier.height(8.dp))
                    }
                    if (hasHint) {
                    // Back-entry validation hints (user-confirmed rules: date boundaries / duplicates / mileage chain / deviation A+B / paid > payable / tank capacity)
                        BackfillPrecheckHint(
                            beforeFirst = dlg.backfillBeforeFirst,
                            sameDayExists = dlg.backfillSameDayExists,
                            mileageConflictType = dlg.backfillMileageConflictType,
                            mileageConflictDate = dlg.backfillMileageConflictDate,
                            mileageConflictValue = dlg.backfillMileageConflictValue,
                            deviationPct = dlg.backfillDeviationPct,
                            deviationExceeded = dlg.backfillDeviationExceeded,
                            overPayable = dlg.backfillOverPayable,
                            overTank = dlg.backfillOverTank,
                            tankCapacity = dlg.backfillTankCapacity,
                            ready = dlg.backfillReady,
                            readyText = stringResource(R.string.koil_rec_bf_ready),
                        )
                    }
                    // Save-failure hints (unique constraint conflicts etc.)
                    if (dlg.saveError) {
                        Spacer(Modifier.height(8.dp))
                        SaveErrorHint()
                    }
                    // These 20dp are the "content block → button row" gap: drawn only when a block really renders. In the empty state the block's bottom edge
                    // is already in place thanks to the column's top 16dp (block model ③), and adding 20dp would make 36dp —
                    // exactly the loose value the developer originally complained about; conditioned, the empty state is 16dp, matching the finalized design.
                    if (hasSummary || hasHint || dlg.saveError) {
                        Spacer(Modifier.height(20.dp))
                    }
                    Row(modifier = Modifier.fillMaxWidth()) {
                        GlassDialogButton(
                            onClick = viewModel::cancelBackfill,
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
                            onClick = viewModel::saveBackfill,
                            modifier = Modifier.weight(1f),
                            enabled = dlg.backfillReady && !dlg.isSavingBackfill,
                            // The Primary role = primary base: lit only when the entry is complete, the same meaning as the former "blue means save"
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
}
