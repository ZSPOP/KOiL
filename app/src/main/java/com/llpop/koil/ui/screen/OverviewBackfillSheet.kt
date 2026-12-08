package com.llpop.koil.ui.screen

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.animation.CapturedAnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.llpop.koil.util.AppClock
import com.llpop.koil.R
import com.llpop.koil.ui.component.CardItem
import com.llpop.koil.ui.component.CardSegment
import com.llpop.koil.ui.component.groupedCardItems
import com.llpop.koil.ui.component.KOiLHorizontalDivider
import com.llpop.koil.ui.component.pageScrollModifiers
import com.llpop.koil.ui.component.KOiLScreenScaffold
import com.llpop.koil.ui.component.pageContentPadding
import com.llpop.koil.domain.logic.ConsumptionStatus
import com.llpop.koil.domain.logic.NumberFormat
import com.llpop.koil.ui.screen.overview.DialogUiState
import com.llpop.koil.ui.screen.overview.OverviewViewModel
import com.llpop.koil.ui.theme.KOiLColors
import kotlin.math.abs
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassIconButton
import com.llpop.koil.ui.component.LocalWallpaperBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.component.FullTankSwitchRow
import com.llpop.koil.ui.component.KOiLDateField
import com.llpop.koil.ui.component.KOiLFormSheet
import com.llpop.koil.ui.component.KOiLListSheet
import com.llpop.koil.ui.component.blur.rememberBlurBackdrop
import com.llpop.koil.ui.component.KOiLGlassCapsule
import com.llpop.koil.ui.component.KOiLPillPlus
import com.llpop.koil.ui.component.KOiLSegmentedTabRow
import com.llpop.koil.ui.component.KOiLSpace
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.llpop.koil.ui.component.icons.KOiLIcons

/**
 * 补录加油记录弹窗（source=backfill_modal）。
 *
 * 原来写死在 [OverviewScreen] 里，月度明细页顶栏要复用同一个弹窗，抽到这里。
 * 状态与校验全部由 [OverviewViewModel] 提供，两个页面拿到的表单、提示、按钮判据完全一致。
 */
@Composable
internal fun OverviewBackfillSheet(
    dlg: DialogUiState,
    viewModel: OverviewViewModel,
) {
    if (dlg.showBackfillDialog) {
        KOiLFormSheet(
            show = true,
            onDismissRequest = viewModel::cancelBackfill,
            title = stringResource(R.string.koil_ov_backfill_title),
            // header 右槽的勾等同底部储存，可用条件与储存按钮完全同一套判据
            onConfirm = viewModel::saveBackfill,
            confirmEnabled = dlg.backfillReady && !dlg.isSavingBackfill,
        ) {
            Column {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)) {
                // 加油省份（与设置页同款下拉列表）
                ProvinceSelectField(province = dlg.backfillProvince, onProvinceChange = viewModel::setBackfillProvince)
                Spacer(Modifier.height(14.dp))
                // 第一行：日期（日历可改）+ 油号（联动当日参考单价）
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
                // 选日期后该区间可输入里程范围提示（日期行与里程行之间）
                if (dlg.backfillRangeMin != null || dlg.backfillRangeMax != null) {
                    MileageRangeHint(
                        rangeMin = dlg.backfillRangeMin,
                        rangeMax = dlg.backfillRangeMax,
                    )
                    Spacer(Modifier.height(14.dp))
                }
                // 第二行：里程 + 加油量（图标/红色错误态对齐首页录入卡）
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
                    )
                }
                Spacer(Modifier.height(14.dp))
                // 第三行：应付（只读自动计算）+ 实付（对齐首页录入卡）
                Row {
                    EditField(
                        label = stringResource(R.string.koil_add_field_payable),
                        icon = KOiLIcons.Payable,
                        value = dlg.backfillPayableAmount,
                        onValueChange = {},
                        keyboardType = KeyboardType.Decimal,
                        readOnly = true,
                        // 应付未计算（油量/参考价缺失）时显示占位
                        placeholder = stringResource(R.string.koil_ov_payable_pending),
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
                    )
                }
                }
                // 满箱标记（跳枪）：补录历史记录同样可标，默认勾选；整行铺满弹窗宽。
                // 块模型：上方 12dp = ①「上一字段 → 块上缘」，由上面字段容器的 bottom 12dp 承担
                //（不另加 Spacer——原块外上距是容器底距 13 与 Spacer 12 叠加的 25dp，现收敛到 12；
                // 实测字段底→标题顶 34dp，改后约 21–24dp，含行内留白）；
                // 块内上距 8dp 在行内；bottomInset 维持默认 8dp → 高亮停在块下缘，
                // 块下缘 → 下方内容块的 16dp 由下面 Column 的 top 16dp 在高亮之外补。
                FullTankSwitchRow(
                    checked = dlg.backfillIsFullTank,
                    onCheckedChange = viewModel::setBackfillFullTank,
                )
                // 跳枪行下方间距按「块是否真的渲染」分配：是否绘制只由下面两个谓词决定，
                // 卡片和提示条内部不再各判一次（否则改一处忘另一处就会「留了空档但没内容」）。
                // top 16dp = 块模型 ③「块下缘 → 下方内容块」，在高亮之外（弹窗高亮停在块下缘）。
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
                    // 实付综合信息块（对齐 Web PaymentSummaryCard：优惠概览/实际单价/参考价对比）
                    if (hasSummary) {
                        PaymentSummaryCard(
                            payable = dlg.backfillPayableAmount.toDoubleOrNull(),
                            actual = dlg.backfillActualAmount.toDoubleOrNull(),
                            fuelAmount = dlg.backfillOilAmount.toDoubleOrNull(),
                            referencePrice = dlg.backfillReferencePrice,
                        )
                        // 只有卡片真的画过，这段 8dp 才需要存在
                        if (hasHint) Spacer(Modifier.height(8.dp))
                    }
                    if (hasHint) {
                        // 补录校验提示（用户确认规则：日期边界/重复/里程链/偏差A+B/实付>应付/油箱容量）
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
                            readyText = stringResource(R.string.koil_ov_bf_ready),
                        )
                    }
                    // 保存失败提示（如唯一约束冲突等）
                    if (dlg.saveError) {
                        Spacer(Modifier.height(8.dp))
                        SaveErrorHint()
                    }
                    // 这 20dp 是「内容块 → 按钮行」的间距：有块真的渲染才画。空态时块下缘
                    // 已由上方列的 top 16dp 撑到位（块模型 ③），再加 20dp 就变成 36dp——
                    // 正是开发者最初抱怨的松散值，条件化后空态 = 16dp，与定稿图一致。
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
                            // Primary 角色 = 主色底：录满才亮起，与原来「蓝色可保存」的语义一致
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
