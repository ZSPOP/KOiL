package com.llpop.koil.ui.component

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.llpop.koil.R
import com.llpop.koil.ui.theme.KOiLColors
import com.llpop.koil.util.AppClock
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.glass.GlassPopupAnchor
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import java.util.Locale
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.component.GlassPopupOverlay
import com.llpop.koil.ui.component.icons.KOiLIcons

/**
 * A hand-built date picker dialog (soft-glass style).
 * - Anchored popup (GlassPopupOverlay): hugs the bottom of the date field, flips upwards when space runs out, never covered by the dialog card
 * - Swipe up / down to change month (two-card carousel): the current month follows the finger while the adjacent one appears from the other side; on release the month changes by displacement + velocity, with rubber-band rebound at the edges
 * - Dates outside the current month are greyed (the tail of the previous month / the head of the next), and a tap jumps to that month
 * - Today: primary-coloured number + a small primary dot below; dates with fuel records get a dot marker
 * - A "today" shortcut at the bottom + cancel / confirm
 * - anchorBounds: the anchor area (the field box in screen coordinates: boundsInWindow + window screen offset); null anchors to the call site
 */
@Composable
fun KOiLDatePickerDialog(
    initialDate: String,
    recordDates: Set<String> = emptySet(),
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    anchorBounds: IntRect? = null,
    anchor: GlassPopupAnchor? = null,
) {
    val initial = remember(initialDate) {
        runCatching { LocalDate.parse(initialDate) }.getOrDefault(AppClock.today())
    }
    var selected by remember { mutableStateOf(initial) }
    var viewMonth by remember { mutableStateOf(YearMonth.from(initial)) }
    val today = AppClock.today()
    val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    // Trilingual copy
    val weekLabels = stringArrayResource(R.array.koil_cal_week)
    val monthFormat = stringResource(R.string.koil_cal_month)

    // The entrance animation is driven by GlassPopupOverlay (miuix spring scale + tween fade), so none is applied here

    // ===== Swipe month change: two-card carousel state =====
    val offsetY = remember { mutableFloatStateOf(0f) }       // current grid drag offset (px)
    val gridHeight = remember { mutableIntStateOf(0) }       // actual grid height (px)
    val switching = remember { mutableStateOf(false) }       // whether the month-change animation is running (gestures / taps disabled)
    val dragActive = remember { mutableStateOf(false) }      // whether a drag is held
    val settleTarget = remember { mutableFloatStateOf(0f) }       // target offset after release (px): 0 = rebound, ±H = month change
    val settleDelta = remember { mutableIntStateOf(0) }      // month direction to change after release
    val settleTick = remember { mutableIntStateOf(0) }       // incremented to trigger the month-change animation
    val settleVelocity = remember { mutableFloatStateOf(0f) } // absolute velocity on release (px/ms), used for the month-change duration
    val curAlpha = remember { mutableFloatStateOf(1f) }      // current layer alpha (month change 1→0 / rubber-band floor 0.5)
    val prevVisible = remember { mutableStateOf(false) }     // whether the preview layer renders (during a drag or the month-change animation)
    val dragDir = remember { mutableIntStateOf(0) }          // gesture-locked direction: +1 = next-month preview, -1 = previous-month preview (fixed by the first move to avoid flicker when dragging past zero)

    /** Builds a month grid: tail of the previous month + current month + head of the next (5~6 rows naturally) */
    fun buildCells(ym: YearMonth): List<Pair<LocalDate, Boolean>> {
        val firstWeekday = ym.atDay(1).dayOfWeek.value % 7 // Sunday = 0
        val total = ym.lengthOfMonth()
        // Fixed at 6 rows: the grid height is independent of the month and the panel height stays constant,
        // so dragging to change month never re-lays out the whole panel because the row count changed (which shows as the panel jumping down and bouncing back)
        val rows = 6
        val cells = ArrayList<Pair<LocalDate, Boolean>>(rows * 7)
        val prevMonth = ym.minusMonths(1)
        val prevTotal = prevMonth.lengthOfMonth()
        for (i in 0 until firstWeekday) {
            cells.add(prevMonth.atDay(prevTotal - firstWeekday + 1 + i) to true)
        }
        for (d in 1..total) cells.add(ym.atDay(d) to false)
        val tail = rows * 7 - firstWeekday - total
        val nextMonth = ym.plusMonths(1)
        for (i in 1..tail) cells.add(nextMonth.atDay(i) to true)
        return cells
    }

    val curCells = remember(viewMonth) { buildCells(viewMonth) }

    // Future months are unreachable (matching the web max=today): when the viewed month is today's month, moving to the next month is blocked
    val todayMonth = YearMonth.from(today)
    val canNextMonth = viewMonth < todayMonth
    // No lower bound on past months — back-entry allows any earlier date, and business validation blocks anything before the first record
    val canPrevMonth = true

    /** Changes the month (the real switch after the animation / the direct switch on an arrow tap) */
    fun goMonth(delta: Int) {
        viewMonth = viewMonth.plusMonths(delta.toLong())
    }

    // Release handling: a month change is a direct switch (as with the arrows: one frame, no slide-out / slide-in animation —
    // keeping the two-card slide on swipe would make the numbers appear to flick with an animation after release),
    // while finger-following and the preview layer during the drag are kept; only a miss / boundary takes the rebound (320ms overshoot + 280ms ease alpha)
    val easeOpacity = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f) // CSS ease (for the rebound alpha)
    LaunchedEffect(settleTick.intValue) {
        if (settleTick.intValue == 0) return@LaunchedEffect
        val start = offsetY.floatValue
        // Rebound: 320ms overshoot spring + 280ms ease alpha (only the current layer returns; the preview layer is hidden immediately in the gesture coroutine)
        val ease = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)
        coroutineScope {
            launch {
                animate(start, 0f, animationSpec = tween(durationMillis = 320, easing = ease)) { v, _ ->
                    offsetY.floatValue = v
                }
            }
            launch {
                animate(curAlpha.floatValue, 1f, animationSpec = tween(durationMillis = 280, easing = easeOpacity)) { v, _ ->
                    curAlpha.floatValue = v
                }
            }
        }
        offsetY.floatValue = 0f
        switching.value = false
    }

    // The official glass panel mounted on the root Scaffold's full-screen layer: covers the dialog, is never clipped, and has the glass effect
    val anchorRect = anchorBounds?.let {
        androidx.compose.ui.geometry.Rect(
            it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat(),
        )
    } ?: androidx.compose.ui.geometry.Rect.Zero
    GlassPopupOverlay(
        show = true,
        anchorBounds = anchorRect,
        anchor = anchor,
        backdrop = rememberPopupBackdrop(),
        onDismissRequest = onDismiss,
        // A 6-row month at enlarged font is about 548dp; 480dp would clip the "today" button at the bottom
        maxHeight = 600.dp,
        minWidth = 300.dp,
        // Panel padding zeroed: the whole area is taken over by the gesture layer at the content's outermost level, and the official verticalScroll layer
        // receives no drag even along the panel edge, so the calendar content never scrolls as a block
        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 320.dp)
                // The official dropdown content is wrapped in verticalScroll and dispatches pre-scroll to children before scrolling;
                // here the whole vertical available amount is consumed up front so the scroll container never sees displacement,
                // so no matter where or how often you swipe, the content never scrolls as a block (and the today button never slides out of view)
                .nestedScroll(object : NestedScrollConnection {
                    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
                        if (available.y != 0f) Offset(0f, available.y) else Offset.Zero

                    override fun onPostScroll(
                        consumed: Offset,
                        available: Offset,
                        source: NestedScrollSource,
                    ): Offset = if (available.y != 0f) Offset(0f, available.y) else Offset.Zero
                })
                // The official GlassDropdownPopup fixes scrollable=true internally, so the calendar content gets wrapped in
                // verticalScroll and the whole content can be dragged anywhere in the panel. Here, at the content's outermost level,
                // only vertical drags are swallowed (past touchSlop and vertically dominant), while taps and the in-grid month-change gesture
                // are children that receive events before this layer, so their behaviour is unchanged
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var accY = 0f
                        var accX = 0f
                        var vertical = false
                        var decided = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: break
                            if (change.positionChanged()) {
                                accY += change.position.y - change.previousPosition.y
                                accX += change.position.x - change.previousPosition.x
                                if (!decided) {
                                    if (abs(accY) > viewConfiguration.touchSlop && abs(accY) >= abs(accX)) {
                                        vertical = true; decided = true
                                    } else if (abs(accX) > viewConfiguration.touchSlop) {
                                        decided = true
                                    }
                                }
                                if (vertical) event.changes.forEach { it.consume() }
                            }
                            if (change.changedToUpIgnoreConsumed()) break
                        }
                    }
                },
        ) {
            // The panel background is provided by GlassPopupOverlay's glass container (one layer),
            // so no blur is applied here, avoiding a two-layer glass look
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
                    // ===== Top: month switch (arrows) =====
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .clickable(
                                    enabled = !switching.value && canPrevMonth,
                                    onClickLabel = stringResource(R.string.koil_cal_prev_month),
                                ) { goMonth(-1) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = KOiLIcons.ChevronBack,
                                contentDescription = null,
                                tint = if (canPrevMonth) MiuixTheme.colorScheme.onBackground
                                else MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.35f),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = String.format(Locale.ROOT, monthFormat, viewMonth.year, viewMonth.monthValue),
                            fontSize = KOiLType.Title,
                            fontWeight = FontWeight.Medium,
                            color = MiuixTheme.colorScheme.onBackground,
                        )
                        Spacer(Modifier.weight(1f))
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .clickable(
                                    enabled = !switching.value && canNextMonth,
                                    onClickLabel = stringResource(R.string.koil_cal_next_month),
                                ) { goMonth(1) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = KOiLIcons.ChevronForward,
                                contentDescription = null,
                                tint = if (canNextMonth) MiuixTheme.colorScheme.onBackground
                                else MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.35f),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    // ===== Weekday header ===== (the gap uses padding-top rather than a Spacer:
                    // a Spacer's intrinsic height is 0 and the official viewport maths misses it, letting a 6-row month squeeze the "today" button out)
                    Row(modifier = Modifier.fillMaxWidth().padding(top = 14.dp)) {
                        weekLabels.forEach { w ->
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = w,
                                    fontSize = KOiLType.BodySmall,
                                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                                )
                            }
                        }
                    }

                    // ===== Date grid (two-card carousel container) =====
                    // The card background is solid (not blur): the layer carrying graphicsLayer translationY cannot hold
                    // backdrop-filter elements (soft-glass rule: transform and backdrop-filter conflict)
                    // Height policy: during a drag / month-change animation the container height takes the target month's row count directly — the preview layer matches the container,
                    // nothing is clipped at any point, and on reset the height is already in place with no transition jitter; when idle it follows the current month's row count (5~6)
                    // Cells grow with enlarged font: the grid container height derives from cellH, so the two must share one source,
                    // otherwise the outer height(gridH) + clipToBounds would clip the enlarged numbers.
                    // Capped at 1.5x: beyond that the dialog no longer fits.
                    val gridFontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
                        .coerceIn(1f, 1.5f)
                    // A 6-row month scales the cell height by 5/6 so the grid total is about the same as a 5-row month
                    // (with a native 6-row month the official popup's intrinsic-height viewport comes up short and the "today" button is squeezed to zero height)
                    val cellH = 40.dp * gridFontScale
                    // The panel itself is glass, so the grid card cannot lay another solid background,
                    // or the 1-31 block would show as an opaque patch; made transparent, the colour comes through from the glass panel
                    val cardBg = Color.Transparent
                    val gridRows = curCells.size / 7
                    val previewDelta = when {
                        // Until the preview layer is removed it always follows settleDelta (including the one frame of the deferred reset removal), avoiding a side-switch jump
                        prevVisible.value && settleDelta.intValue != 0 -> settleDelta.intValue
                        switching.value && settleDelta.intValue != 0 -> settleDelta.intValue
                        dragDir.intValue != 0 -> dragDir.intValue
                        else -> if (offsetY.floatValue < 0) 1 else -1
                    }
                    val previewRows = remember(viewMonth, previewDelta) {
                        if (previewDelta != 0) buildCells(viewMonth.plusMonths(previewDelta.toLong())).size / 7 else gridRows
                    }
                    val effRows = if ((dragActive.value || prevVisible.value) && previewDelta != 0) previewRows else gridRows
                    val targetGridH = cellH * effRows + 2.dp * (effRows - 1)
                    val gridH by animateDpAsState(
                        targetValue = targetGridH,
                        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
                    )
                    Box(
                        modifier = Modifier
                            .padding(top = 8.dp)
                            .fillMaxWidth()
                            .height(gridH)
                            .clipToBounds() // Matches the web overflow:hidden: the month-change content switches only inside the grid area, never covering the weekday / month header
                            .onSizeChanged { gridHeight.intValue = it.height }
                            .pointerInput(viewMonth, switching.value) {
                                if (switching.value) return@pointerInput
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    // Arrow and other controls ignore taps (the top area is outside the grid and needs no filtering)
                                    var totalDy = 0f
                                    var velocity = 0f
                                    var lastY = down.position.y
                                    var lastT = java.lang.System.nanoTime()
                                    dragActive.value = true
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull() ?: break
                                        if (change.positionChanged()) {
                                            val dy = change.position.y - lastY
                                            totalDy += dy
                                            // Direction locked by the first move (+1 = swipe up → next-month preview, -1 = swipe down → previous-month preview); it never flips sign with offsetY during the gesture
                                            if (dragDir.intValue == 0 && dy != 0f) {
                                                dragDir.intValue = if (dy > 0) -1 else 1
                                            }
                                            val now = java.lang.System.nanoTime()
                                            val dt = (now - lastT) / 1_000_000f
                                            // Velocity smoothing v = v×0.65 + inst×0.35
                                            if (dt > 0) velocity = velocity * 0.65f + (dy / dt) * 0.35f
                                            lastY = change.position.y
                                            lastT = now
                                            // Edge rubber band: damping 0.25 + max displacement ±70px when the direction is unreachable
                                            val boundary = (totalDy < 0 && !canNextMonth) || (totalDy > 0 && !canPrevMonth)
                                            offsetY.floatValue = if (boundary) (totalDy * 0.25f).coerceIn(-70f, 70f) else totalDy
                                            // The current layer's alpha floor is 0.5 at the edge and 1 elsewhere
                                            curAlpha.floatValue = if (boundary) {
                                                (1f - abs(offsetY.floatValue) / 70f * 0.5f).coerceIn(0.5f, 1f)
                                            } else 1f
                                        }
                                        if (change.changedToUpIgnoreConsumed()) break
                                    }
                                    dragActive.value = false
                                    settleVelocity.floatValue = abs(velocity)
                                    val H = gridHeight.intValue.coerceAtLeast(1)
                                    // fling = clamp(v×200, ±140)
                                    val fling = (velocity * 200f).coerceIn(-140f, 140f)
                                    // Direction consistency: judged only by the net displacement / net velocity along the first-move direction dragDir.
                                    // During the drag the preview layer is locked to dragDir and never switches sides; if the release judged delta by the final direction while dragDir was opposite,
                                    // the preview layer would jump across the screen (2H) the instant the animation starts, causing a one-sided flash.
                                    // Along dragDir the net is negative: only -net ≥ threshold changes the month, and any reverse drag always rebounds without changing.
                                    val netTotal = (totalDy + fling) * dragDir.intValue
                                    val netDy = totalDy * dragDir.intValue
                                    val ok = (-netTotal >= 60f) || (-netDy >= 55f)
                                    var delta = if (ok) dragDir.intValue else 0
                                    if (delta < 0 && !canPrevMonth) delta = 0
                                    if (delta > 0 && !canNextMonth) delta = 0
                                    if (delta != 0) {
                                        // Month change = direct switch (as with the arrows): done in one frame,
                                        // no slide-out / slide-in — ruling out the numbers flicking with an animation after release
                                        switching.value = true
                                        goMonth(delta)
                                        offsetY.floatValue = 0f
                                        curAlpha.floatValue = 1f
                                        prevVisible.value = false
                                        dragDir.intValue = 0
                                        switching.value = false
                                    } else {
                                        // Miss / boundary: rebound. The preview layer is hidden immediately (matching the web: bg hidden immediately),
                                        // only the current layer rebounds, and the animation runs in an outer LaunchedEffect
                                        prevVisible.value = false
                                        dragDir.intValue = 0
                                        switching.value = true
                                        settleDelta.intValue = 0
                                        settleTarget.floatValue = 0f
                                        settleTick.intValue++
                                    }
                                }
                            },
                        contentAlignment = Alignment.TopStart,
                    ) {
                        // The adjacent-month preview layer: appears from the opposite side according to the drag direction (drag up = next month from below, drag down = previous month from above)
                        // Direction: during the drag the locked dragDir is used (avoiding flicker when crossing zero); the direct-switch path
                        // removes the preview layer synchronously on the release frame and needs no settleDelta direction
                        // Future months are not previewed (matching the web max=today rubber band); zIndex 0 sits at the bottom
                        // previewDelta is already defined where the container height is computed and is reused here
                        val previewCanGo = if (previewDelta > 0) canNextMonth else canPrevMonth
                        // During a drag the preview layer needs a reachable direction; on the direct-switch frame (prevVisible=true) it renders unconditionally
                        // (does only the rebound path briefly set true? No — the direct switch removes it synchronously; this is a defensive condition)
                        val showPreview = (dragActive.value || prevVisible.value) &&
                            (prevVisible.value || (previewCanGo && abs(offsetY.floatValue) > 6f))
                        if (showPreview) {
                            val previewMonth = viewMonth.plusMonths(previewDelta.toLong())
                            val previewCells = remember(previewMonth) { buildCells(previewMonth) }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .zIndex(0f)
                                    .graphicsLayer {
                                        // The preview layer stays opaque throughout (matching the web: no alpha animation on the background month)
                                        translationY = (gridHeight.intValue * previewDelta) + offsetY.floatValue
                                    },
                            ) {
                                CalendarCard(
                                    modifier = Modifier.fillMaxWidth(),
                                    background = cardBg,
                                ) {
                                    CalendarGrid(
                                        cells = previewCells,
                                        cellHeight = cellH,
                                        selected = selected,
                                        today = today,
                                        recordDates = recordDates,
                                        dateFmt = dateFmt,
                                        monthOfGrid = previewMonth,
                                        maxDate = today,
                                        onPick = { d -> onConfirm(d.format(dateFmt)) },
                                    )
                                }
                            }
                        }
                        // The current-month layer (finger-following drag): zIndex 1 covers the preview layer, which only shows as it slides away
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .zIndex(1f)
                                .graphicsLayer {
                                    translationY = offsetY.floatValue
                                }
                                .alpha(curAlpha.floatValue),
                        ) {
                            CalendarCard(
                                modifier = Modifier.fillMaxWidth(),
                                background = cardBg,
                            ) {
                                CalendarGrid(
                                    cells = curCells,
                                    cellHeight = cellH,
                                    selected = selected,
                                    today = today,
                                    recordDates = recordDates,
                                    dateFmt = dateFmt,
                                    monthOfGrid = viewMonth,
                                    maxDate = today,
                                    onPick = { d -> onConfirm(d.format(dateFmt)) },
                                )
                            }
                        }
                    }
                    // The back-to-today shortcut: switch to today's month and select today
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.koil_cal_today),
                            fontSize = KOiLType.BodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = MiuixTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(percent = 50))
                                .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.14f))
                                .clickable {
                                    viewMonth = todayMonth
                                    selected = today
                                }
                                .padding(horizontal = 16.dp, vertical = 7.dp),
                        )
                    }
                }
        }
    }
}

/** One month card: a solid rounded background carrying the grid, used by the two-card carousel layers (so numbers never float superimposed) */
@Composable
private fun CalendarCard(
    modifier: Modifier = Modifier,
    background: Color,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(background),
    ) {
        content()
    }
}

/** One month grid (starting Sunday, out-of-month dates greyed, future disabled, today with a primary dot below, records with dots) */
@Composable
private fun CalendarGrid(
    cells: List<Pair<LocalDate, Boolean>>,
    cellHeight: androidx.compose.ui.unit.Dp,
    selected: LocalDate,
    today: LocalDate,
    recordDates: Set<String>,
    dateFmt: DateTimeFormatter,
    monthOfGrid: YearMonth,
    maxDate: LocalDate,
    onPick: (LocalDate) -> Unit,
) {
    val rows = cells.size / 7
    Column {
        for (r in 0 until rows) {
            Row(modifier = Modifier.fillMaxWidth()) {
                for (c in 0 until 7) {
                    val (date, isGhost) = cells[r * 7 + c]
                    val isSelected = date == selected
                    val isToday = date == today
                    val hasRecord = recordDates.contains(date.format(dateFmt))
                    val isFuture = date.isAfter(maxDate)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = cellHeight),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 34.dp, minHeight = 34.dp)
                                .clip(CircleShape)
                                .background(if (isSelected) KOiLColors.Primary else Color.Transparent)
                                .clickable(enabled = !isFuture) { onPick(date) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = date.dayOfMonth.toString(),
                                fontSize = KOiLType.BodyLarge,
                                fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                                color = when {
                                    isSelected -> Color.White
                                    isFuture -> MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.30f)
                                    isGhost -> MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.35f)
                                    isToday -> KOiLColors.Primary
                                    else -> MiuixTheme.colorScheme.onBackground
                                },
                            )
                        }
                        // Bottom markers: today dot (primary) + record dot (primary) side by side; hidden when selected
                        if (!isSelected && (isToday || hasRecord)) {
                            Row(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 3.dp),
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                if (isToday) {
                                    Box(
                                        modifier = Modifier
                                            .size(4.dp)
                                            .clip(CircleShape)
                                            .background(KOiLColors.Primary),
                                    )
                                }
                                if (hasRecord) {
                                    if (isToday) Spacer(Modifier.width(2.dp))
                                    Box(
                                        modifier = Modifier
                                            .size(3.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (isToday) KOiLColors.Primary.copy(alpha = 0.45f)
                                                else KOiLColors.Primary
                                            ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
        }
    }
}
