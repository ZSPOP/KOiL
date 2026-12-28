package com.llpop.koil.ui.screen

import com.llpop.koil.ui.component.rememberPopupBackdrop
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.interaction.MutableInteractionSource
import top.yukonga.miuix.kmp.utils.SinkFeedback
import top.yukonga.miuix.kmp.utils.pressable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.drop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.glass.GlassTextFieldDefaults
import com.llpop.koil.ui.component.KOiLDecimalInput
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.boundsInWindow
import top.yukonga.miuix.kmp.glass.glassPopupAnchorValue
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.domain.logic.NumberFormat
import java.time.LocalDate
import com.llpop.koil.ui.component.gradeValueLabel
import com.llpop.koil.ui.component.fieldSurfaceColor
import com.llpop.koil.ui.component.groupedCardItems
import com.llpop.koil.ui.component.rememberImeFieldScrollRequester
import com.llpop.koil.ui.component.CardItem
import com.llpop.koil.ui.component.LocalOnGlassSurface
import com.llpop.koil.ui.component.KOiLGlassCapsule
import com.llpop.koil.ui.component.KOiLVerticalDivider
import com.llpop.koil.ui.component.KOiLScreenScaffold
import com.llpop.koil.ui.component.pageContentPadding
import com.llpop.koil.ui.component.ImeGap
import com.llpop.koil.ui.screen.add.AddUiState
import com.llpop.koil.ui.screen.add.AddViewModel
import com.llpop.koil.ui.screen.add.prewarmOcrCameraProvider
import com.llpop.koil.ui.theme.KOiLColors
import org.koin.androidx.compose.koinViewModel
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.DropdownArrowEndAction
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.component.blur.rememberBlurBackdrop
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import com.llpop.koil.ui.component.GlassPopupOverlay
import com.llpop.koil.ui.component.pageScrollModifiers
import com.llpop.koil.ui.component.rememberSnackbar
import com.llpop.koil.ui.component.FullTankCheckbox
import com.llpop.koil.ui.component.PayableFillIcon
import com.llpop.koil.ui.component.payableFillSuggestion
import com.llpop.koil.ui.component.KOiLDateField
import com.llpop.koil.ui.component.KOiLSpace
import com.llpop.koil.ui.component.icons.KOiLIcons

/**
 * Entry page (the full M2 implementation)
 * - last fuelling bar (one-tap reuse)
 * - fuelling form: date / grade (price-linked) / mileage / volume / payable (auto-computed) / paid
 * - live pre-checks: duplicate / mileage decrease / distance / price deviation
 * - adding a record to the database
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun AddScreen(
    modifier: Modifier = Modifier,
    bottomPadding: androidx.compose.ui.unit.Dp = 0.dp,
    /** Tap the entry page's "this month / last month spend" row: open that month's detail (argument yyyy-MM) */
    onOpenMonth: (String) -> Unit = {},
    /** The "quick entry" shortcut increments on every tap: scrolls the entry page back to the top of the form (the user may be sitting on the last fuelling card below) */
    scrollToTopSignal: Int = 0,
    /** Open the OCR capture secondary page. */
    onOpenOcr: () -> Unit = {},
    viewModel: AddViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // One-off feedback goes through the global Snackbar (hung on the root host, not lost on page switches)
    val snackbar = rememberSnackbar()

    LaunchedEffect(Unit) {
        prewarmOcrCameraProvider(context)
    }

    // One-off feedback for a successful entry (state is cleared so the next visit does not repeat the hint)
    // The wording is resolved during composition: context.getString must not be read in a side effect (it may pick up the old locale after a Configuration change)
    val precheckAddedText = stringResource(R.string.koil_precheck_added)
    LaunchedEffect(uiState.addSuccess) {
        if (uiState.addSuccess) {
            snackbar(precheckAddedText)
            viewModel.consumeAddSuccess()
        }
    }

    // The top-bar blur decision uses list state (see KOiLScreenScaffold's listState parameter)
    val listState = rememberLazyListState()
    LaunchedEffect(scrollToTopSignal) {
        if (scrollToTopSignal > 0 && (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0)) {
            listState.animateScrollToItem(0)
        }
    }
    // The page's own backdrop, recorded on the scrolling container below (the top-bar fade band and the card glass both sample it)
    val pageBackdrop = rememberBlurBackdrop()
    KOiLScreenScaffold(
        title = stringResource(R.string.koil_nav_input),
        modifier = modifier,
        backdrop = pageBackdrop,
        listState = listState,
        actions = {
            GlassIconButton(onClick = onOpenOcr) {
                Icon(
                    imageVector = KOiLIcons.Scan,
                    contentDescription = stringResource(R.string.koil_ocr_entry_cd),
                    tint = MiuixTheme.colorScheme.onSurface,
                    modifier = Modifier.size(28.dp),
                )
            }
        },
    ) { innerPadding, topPadding, scrollBehavior, pageBackdrop ->
        val imeVisible = WindowInsets.isImeVisible
        // Scrolling after the keyboard appears is handled by FormField itself (rememberImeFieldScrollRequester):
        // only the focused field is scrolled into view rather than requesting the whole card — on a short viewport the card is taller than the visible area,
        // so a whole-card request can only stick to the top and even tapping the first field jumps.

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .pageScrollModifiers(
                    enableScrollEndHaptic = true,
                    showTopAppBar = true,
                    topAppBarScrollBehavior = scrollBehavior,
                )
                // Under edge-to-edge the keyboard does not resize the window, so imePadding is added to keep the form's bottom (paid / submit) clear of it
                .imePadding(),
            // Bottom padding goes through contentPadding (the same idiom as the overview and settings pages).
            // With the keyboard up only 12dp is kept: the bottom floating bar is already covered, and a full navigation-bar height would look like "content failed to render";
            // the bottomPadding (the bar's own height) is yielded only when the keyboard is down.
            // Horizontal margins are not given by the scaffold: CardSegment / groupedCardItems' outerHorizontalPadding(12dp) carries them
            overscrollEffect = null,
            contentPadding = pageContentPadding(
                innerPadding,
                extraBottom = if (imeVisible) ImeGap else bottomPadding,
            ),
        ) {

            // This month / last month spend: its own card (a different topic from the price grid, so not merged).
            // A switch in the settings page's notifications group controls its visibility, on by default; when off no item is produced at all, leaving no gap.
            if (uiState.showMonthSpend) {
                groupedCardItems(
                    keyPrefix = "add_monthSpend",
                    outerBottomPadding = 12.dp,
                    items = listOf(
                        CardItem("monthSpend") {
                            MonthSpendBar(
                                monthSpend = uiState.monthSpend,
                                prevMonthSpend = uiState.prevMonthSpend,
                                spendDate = uiState.spendDate,
                                onOpenMonth = onOpenMonth,
                            )
                        },
                    ),
                )
            }

            // The last fuelling bar: one card per group, absent when there is no previous record
            if (uiState.lastRecord != null) {
                groupedCardItems(
                    keyPrefix = "add_lastRecord",
                    outerBottomPadding = 12.dp,
                        items = listOf(
                        CardItem("lastRecord") {
                            LastRecordBar(uiState = uiState, onApply = viewModel::applyLastRecord)
                        },
                    ),
                )
            }
            // The fuelling form / pre-check hints / submit button: three CardItems through one entry point,
            // with the group's bottom distance carried by groupedCardItems' outerBottomPadding
            groupedCardItems(
                keyPrefix = "add_form",
                outerBottomPadding = 12.dp,
                items = listOf(
                    CardItem("form") {
                    Column {
                        // Form rows: bottom 12dp = block model ① "content above → block top edge", kept outside the highlight —
                        // if the top distance went into the row's insideMargin the highlight would run up under the previous field and look glued to the row above.
                        Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 12.dp)) {
                            // First row: date (today by default, read-only; component structure unified with back entry / edit, editability later just passes a callback) + grade (price-linked)
                            FormRow {
                                KOiLDateField(
                                    modifier = Modifier.weight(1f),
                                    date = uiState.date,
                                )
                                Spacer(Modifier.width(12.dp))
                                GradeField(
                                    modifier = Modifier.weight(1f),
                                    grade = uiState.oilGrade,
                                    price = uiState.currentPrice,
                                    onGradeSelected = viewModel::setOilGrade,
                                    backdrop = pageBackdrop,
                                )
                            }
                            Spacer(Modifier.height(14.dp))

                            // Second row: mileage + volume
                            FormRow {
                                FormField(
                                    modifier = Modifier.weight(1f),
                                    icon = KOiLIcons.Speed,
                                    label = stringResource(R.string.koil_add_field_mileage),
                                    value = uiState.mileage,
                                    onValueChange = viewModel::setMileage,
                                    keyboardType = KeyboardType.Number,
                                    error = uiState.precheck.mileageDecreased || uiState.precheck.isDuplicate,
                                )
                                Spacer(Modifier.width(12.dp))
                                FormField(
                                    modifier = Modifier.weight(1f),
                                    icon = KOiLIcons.WaterDrop,
                                    label = stringResource(R.string.koil_add_field_oil_amount),
                                    value = uiState.oilAmount,
                                    onValueChange = viewModel::setOilAmount,
                                    keyboardType = KeyboardType.Decimal,
                                    error = uiState.precheck.oilOverTank,
                                    trailing = if (uiState.oilAmount.isNotBlank()) {
                                        {
                                            FullTankCheckbox(
                                                checked = uiState.isFullTank,
                                                onCheckedChange = viewModel::setFullTank,
                                                onHint = snackbar,
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                )
                            }
                            Spacer(Modifier.height(14.dp))

                            // Third row: payable + paid
                            FormRow {
                                FormField(
                                    modifier = Modifier.weight(1f),
                                    icon = KOiLIcons.Payable,
                                    label = stringResource(R.string.koil_add_field_payable),
                                    value = uiState.payableAmount,
                                    onValueChange = {},
                                    keyboardType = KeyboardType.Decimal,
                                    readOnly = true,
                                    placeholder = stringResource(R.string.koil_rec_payable_pending),
                                )
                                Spacer(Modifier.width(12.dp))
                                FormField(
                                    modifier = Modifier.weight(1f),
                                    icon = KOiLIcons.IncomeReceipt,
                                    label = stringResource(R.string.koil_add_field_actual),
                                    value = uiState.actualAmount,
                                    isLastField = true,
                                    onValueChange = viewModel::setActualAmount,
                                    keyboardType = KeyboardType.Decimal,
                                    error = uiState.precheck.priceDeviationExceeded || uiState.precheck.amountOverPayable,
                                    fillSuggestion = payableFillSuggestion(
                                        actualAmount = uiState.actualAmount,
                                        payableAmount = uiState.payableAmount,
                                    ),
                                )
                            }
                        }
                    }
                    },
                    CardItem("precheck") {
                        Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            PrecheckBanner(uiState = uiState)
                        }
                    },
                    CardItem("submit") {
                        // Bottom 16dp = miuix's in-row baseline (BasicComponentDefaults.InsideMargin), the same distance as other cards' last row to the card bottom;
                        // it used to be a uniform 8dp on all sides, and after cards became whole glass sheets the button sat noticeably
                        // closer to the card's bottom edge than on other cards
                        val focusManager = LocalFocusManager.current
                        val keyboard = LocalSoftwareKeyboardController.current
                        Box(modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 16.dp)) {
                            // Add-record button (all checks pass → blue and submittable, otherwise never submittable)
                            Button(
                    // Submit drops focus: otherwise the cursor keeps blinking in the last filled field and the keyboard stays up.
                    // clearFocus(force) first so unfocusable parents yield too, then an explicit hide to catch
                    // devices where clearFocus only moves focus and does not drop the keyboard
                    onClick = {
                        focusManager.clearFocus(force = true)
                        keyboard?.hide()
                        viewModel.addRecord()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp),
                    enabled = uiState.precheck.isReady && !uiState.isAdding,
                    // The primary button's preset carries its own disabled palette (dark blue in dark mode, not pure black)
                    colors = ButtonDefaults.buttonColorsPrimary(color = KOiLColors.Primary),
                ) {
                    Text(
                        text = if (uiState.isAdding) stringResource(R.string.koil_add_adding) else stringResource(R.string.koil_add_add_record),
                        fontSize = KOiLType.Title,
                        fontWeight = FontWeight.Medium,
                            )
                        }
                        }
                    },
                ),
            )
        }
    }

}

@Composable
private fun MonthSpendBar(
    monthSpend: Double,
    prevMonthSpend: Double,
    spendDate: String,
    onOpenMonth: (String) -> Unit,
) {
    // spendDate empty = the ViewModel has not computed the reference date on the first frame, so nothing is drawn, avoiding a flash of ¥0.00 before the real amount
    val today = remember(spendDate) {
        if (spendDate.isBlank()) null else runCatching { LocalDate.parse(spendDate) }.getOrNull()
    } ?: return

    val prev = remember(today) { today.minusMonths(1) }
    val monthTitle = stringResource(
        R.string.koil_add_month_spend_title,
        today.monthValue,
        today.dayOfMonth,
    )
    val prevTitle = if (prev.year == today.year) {
        stringResource(R.string.koil_add_prev_spend_title, prev.monthValue)
    } else {
        stringResource(R.string.koil_add_prev_spend_title_year, prev.year, prev.monthValue)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = KOiLSpace.CardInset, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpendColumn(
            modifier = Modifier.weight(1f),
            title = monthTitle,
            amount = monthSpend,
            isCurrent = true,
            // Each column is tappable on its own: left opens this month, right last month, avoiding the ambiguity of one bar reaching only one month
            onClick = { onOpenMonth(monthKeyOf(today.year, today.monthValue)) },
        )
        KOiLVerticalDivider(Modifier.height(32.dp))
        SpendColumn(
            modifier = Modifier
                .weight(1f)
                .padding(start = 16.dp),
            title = prevTitle,
            amount = prevMonthSpend,
            isCurrent = false,
            onClick = { onOpenMonth(monthKeyOf(prev.year, prev.monthValue)) },
        )
    }
}

/** The same basis as the first 7 characters of a record date: yyyy-MM, zero-padded */
private fun monthKeyOf(year: Int, month: Int): String = "%04d-%02d".format(year, month)

/** One column of the spend bar: title (with its range basis) + amount. The amount has two decimals and thousands separators, so four digits need no counting. */
@Composable
private fun SpendColumn(
    modifier: Modifier,
    title: String,
    amount: Double,
    isCurrent: Boolean,
    onClick: () -> Unit,
) {
    // The same press feedback as cards app-wide (the whole column sinks slightly), not the system ripple:
    // on a glass card a ripple is one rectangular white flash whose edge also lands on the middle divider
    val interaction = remember { MutableInteractionSource() }
    val pressFeedback = remember { SinkFeedback() }
    Column(
        modifier = modifier
            .pressable(interactionSource = interaction, indication = pressFeedback, delay = null)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(vertical = 2.dp),
    ) {
        Text(
            text = title,
            fontSize = KOiLType.CaptionLarge,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "¥${NumberFormat.moneyGrouped(amount)}",
            fontSize = KOiLType.Display,
            fontWeight = FontWeight.Bold,
            // This month is the current value and shares primary with the price card's amount; last month is historical and falls back to body colour, giving the two columns rank without fighting
            color = if (isCurrent) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onBackground,
            maxLines = 1,
        )
    }
}

// ===== Last fuelling bar =====
@Composable
private fun LastRecordBar(
    uiState: AddUiState,
    onApply: () -> Unit,
) {
    val last = uiState.lastRecord
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = KOiLSpace.CardInset, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = KOiLIcons.Timer,
            contentDescription = null,
            tint = MiuixTheme.colorScheme.onBackgroundVariant,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.koil_add_last_refuel),
                fontSize = KOiLType.BodySmall,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
            if (last != null) {
                Text(
                    // Everything goes through NumberFormat: concatenating Doubles directly ("45.0 L" / "volume 38.0") brings a stray decimal point, and amount.toInt() truncates the cents,
                    // inconsistent with the app-wide amount basis (two decimals).
                    text = "${last.reoilDate.takeLast(5)} · ${NumberFormat.measure(last.mileage)} km · " +
                        "${NumberFormat.measure(last.oilAmount)} L · ¥${NumberFormat.money(last.actualAmount)}",
                    fontSize = KOiLType.Body,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onBackground,
                    maxLines = 1,
                )
            } else {
                Text(
                    text = stringResource(R.string.koil_add_no_record),
                    fontSize = KOiLType.Body,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
            }
        }
        if (last != null) {
            // The same glass capsule as the data page's back entry: the base comes from the component and the meaning sits only in the text colour.
            // This one is tappable: onClick enters the component's pressable path with a Sink bounce.
            KOiLGlassCapsule(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                onClick = onApply,
            ) {
                Text(
                    text = stringResource(R.string.koil_add_apply_last),
                    fontSize = KOiLType.BodySmall,
                    fontWeight = FontWeight.Medium,
                    color = KOiLColors.Primary,
                )
            }
        }
    }
}

// ===== Form rows / fields =====
@Composable
private fun FormRow(content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        content = content,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FormField(
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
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
    // The same Enter may be caught by both the ImeAction and the character submission: jump only once within 350ms,
    // otherwise it jumps two fields (the same latch as the settings page)
    var navGateAt by remember { mutableLongStateOf(0L) }
    val advanceFromField: () -> Unit = {
        val now = System.currentTimeMillis()
        if (now - navGateAt >= 350L) {
            navGateAt = now
            if (isLastField) focusManager.clearFocus() else focusManager.moveFocus(FocusDirection.Next)
        }
    }
    LaunchedEffect(Unit) {
        snapshotFlow { submitTick.intValue }.drop(1).collect { advanceFromField() }
    }
    val state = rememberTextFieldState(value)
    var fieldFocused by remember { mutableStateOf(false) }
    val activeFillSuggestion = fillSuggestion?.takeIf { fieldFocused && state.text.isEmpty() }
    val overlayText = activeFillSuggestion ?: placeholder
    // After the keyboard appears only this field is scrolled into view (the app-wide basis). Home used to request the whole card:
    // on a short viewport the card is taller than the visible area and can only stick to the top, so tapping the first field jumped too; now it is per field.
    val fieldBringIntoView = rememberImeFieldScrollRequester(fieldFocused)
    // Refilled when the external value changes; only overwritten while unfocused, so the cursor being typed into is not interrupted
    LaunchedEffect(value, fieldFocused) {
        if (!fieldFocused && state.text.toString() != value) {
            state.setTextAndPlaceCursorAtEnd(value)
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.drop(1).collect { onValueChange(it) }
    }
    // The same palette as the settings page (the three EIA / WebDAV fields): the default glass surface base + a primary border on focus.
    // The error state only turns the border / label red and overrides nothing else — otherwise it is one component with two looks again.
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
        // miuix TextField has no placeholder parameter, so a Box overlay implements the "to be computed" placeholder (the same approach as the back-entry card)
        Box(modifier = Modifier.fillMaxWidth()) {
            GlassTextField(
                state = state,
                modifier = Modifier
                    .fillMaxWidth()
                    // Read-only fields (such as the auto-computed payable) stay out of the focus order so Enter can skip them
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
                    .onFocusChanged {
                        fieldFocused = it.isFocused
                    },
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
                    // The same size as the text typed inside, so the hint is not one size smaller than the input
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

/** A row inside a glass panel: selected is bold + primary + a tick, matching the official popup menu's look */

// ===== Grade selection field (row style the same as DateField: label row + 52dp field; the popup uses the official glass dropdown: anchored to the field, the panel escapes card clipping, and samples the page backdrop) =====
@Composable
private fun GradeField(
    modifier: Modifier = Modifier,
    grade: String,
    price: Double?,
    onGradeSelected: (String) -> Unit,
    backdrop: LayerBackdrop?,
) {
    val gradeLabels = listOf("92", "95", "98", "0")
    val showMenu = remember { mutableStateOf(false) }
    var gradeBounds by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    val gradeAnchor = rememberGlassPopupAnchor()
    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = KOiLIcons.OilBarrel,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.onBackgroundVariant,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = stringResource(R.string.koil_add_grade_title),
                fontSize = KOiLType.BodySmall,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
        Spacer(Modifier.height(6.dp))
        // Isomorphic to DateField and FormField(GlassTextField): same corners / same padding / same row text, so the heights come out equal naturally
        Box(
            modifier = Modifier
                .fillMaxWidth()
                // Records the field's whole window rectangle so the glass panel can align right below it
                .onGloballyPositioned { gradeBounds = it.boundsInWindow() }
                // Isomorphic to GlassTextField: same corners, same padding, same row text, so the heights come out equal naturally
                .clip(RoundedCornerShape(GlassTextFieldDefaults.CornerRadius))
                .background(fieldSurfaceColor())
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
                // Value on the left, chevron on the right (the anchor hangs only on the right chevron); the wording shares gradeValueLabel with the back-entry dialog, one source
                Text(
                    text = gradeValueLabel(grade, price),
                    style = MiuixTheme.textStyles.main,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    modifier = Modifier.glassPopupAnchorValue(gradeAnchor),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // The same dropdown chevron as the settings page's language picker (miuix DropdownArrowEndAction)
                    DropdownArrowEndAction(
                        actionColor = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                }
            }
        }
    }

    // Goes through the root host's glass panel
    GlassPopupOverlay(
        show = showMenu.value,
        anchorBounds = gradeBounds,
        anchor = gradeAnchor,
        backdrop = rememberPopupBackdrop(),
        onDismissRequest = { showMenu.value = false },
        maxHeight = 360.dp,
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

// ===== Live pre-check banner =====
@Composable
private fun PrecheckBanner(uiState: AddUiState) {
    val precheck = uiState.precheck
    val precheckText = when (precheck.messageKey) {
        "duplicate" -> stringResource(R.string.koil_precheck_duplicate)
        "mileage_decreased" -> stringResource(
            R.string.koil_precheck_mileage_decreased,
            precheck.messageArgs.firstOrNull() ?: 0,
        )
        "over_payable" -> stringResource(R.string.koil_precheck_over_payable)
        "over_tank" -> stringResource(R.string.koil_precheck_over_tank, precheck.messageArgs.firstOrNull() ?: 0)
        "deviation" -> stringResource(R.string.koil_precheck_deviation, precheck.messageArgs.firstOrNull() ?: 0.0)
        "ready" -> stringResource(
            R.string.koil_precheck_ready,
            precheck.messageArgs.getOrNull(0) ?: 0.0,
            precheck.messageArgs.getOrNull(1) ?: 0.0,
        )
        "added" -> stringResource(R.string.koil_precheck_added)
        "add_failed" -> stringResource(R.string.koil_precheck_add_failed_generic)  // fixed wording, never leaking internal exceptions
        else -> stringResource(R.string.koil_precheck_default)
    }
    // Semantic container colours are 10% alpha tints tuned for solid cards; laid on sampled glass they still show as a patch of colour.
    // On glass the tint is halved again and the default solid grey becomes a thin onSurface wash, with the meaning left to the text colour itself.
    val onGlass = LocalOnGlassSurface.current
    val (bgColor, textColor) = when {
        precheck.isDuplicate || precheck.mileageDecreased ->
            (if (onGlass) KOiLColors.ErrorContainer.copy(alpha = 0.055f) else KOiLColors.ErrorContainer) to
                KOiLColors.Error
        precheck.priceDeviationExceeded ->
            (if (onGlass) KOiLColors.CautionContainer.copy(alpha = 0.055f) else KOiLColors.CautionContainer) to
                KOiLColors.Caution
        // "Added" and "submittable" share the green success state (a grey default would look like a hint and an error at once)
        precheck.isReady || precheck.messageKey == "added" ->
            (if (onGlass) KOiLColors.SuccessContainer.copy(alpha = 0.055f) else KOiLColors.SuccessContainer) to
                KOiLColors.Success
        else ->
            // A groove base inside the card group: the theme's secondary disabled colour, one step brighter than the card in dark and pale grey in light
            (if (onGlass) MiuixTheme.colorScheme.onSurface.copy(alpha = 0.06f)
            else MiuixTheme.colorScheme.disabledSecondaryVariant) to
                MiuixTheme.colorScheme.onBackgroundVariant
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bgColor)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (precheck.isReady) {
                Text(
                    text = "✓",
                    fontSize = KOiLType.BodyLarge,
                    fontWeight = FontWeight.Bold,
                    color = textColor,
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = precheckText,
                fontSize = KOiLType.Body,
                color = textColor,
            )
        }
    }
}

