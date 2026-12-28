package com.llpop.koil.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.ui.component.effect.rememberEffectiveGlassSpec
import com.llpop.koil.ui.component.effect.rememberKOiLGlassEdgeStrokeStatic
import com.llpop.koil.ui.theme.LocalKOiLDarkTheme
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

/**
 * The KOiL glass bottom sheet: delegates straight to the official [GlassBottomSheet].
 *
 * Division of labour with [KOiLGlassDialog]: confirmations and short content use the small dialog; long forms such as back-entry / edit use the bottom sheet,
 * whose form is closer to native mobile (full-width rise, rounded top, drag handle, dismissible by pulling down).
 *
 * Layout contract: pass `insideMargin` = 0 — the title row is centred by the official side and the body's horizontal padding is supplied by each content block,
 * so the field rows sit in a zero-horizontal-inset container (each field fixes its own inner margin, and an outer one would double-indent).
 *
 * Scrolling: the content must also attach `overScrollVertical` — the panel's overscroll drag and rebound rely on `LocalBottomSheetNestedScrollConnection`
 * handing over; a plain `verticalScroll` only scrolls itself and never hands the gesture to the panel, which shows up as "the content will not move".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KOiLFormSheet(
    show: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    startAction: (@Composable () -> Unit)? = null,
    endAction: (@Composable () -> Unit)? = null,
    onConfirm: (() -> Unit)? = null,
    confirmEnabled: Boolean = true,
    renderInRootScaffold: Boolean = true,
    /**
     * A full-width action bar that stays at the sheet's bottom (the blue Done in the official demo).
     *
     * Not placed inside the scrolling content: with long content it would scroll away and the user would have to reach the bottom to see "confirm";
     * nor does it replace the tick in the header's right slot — the official demo has both, the tick for those who know the gesture and the button for everyone else.
     * When provided it is laid out in the same column as the scrolling content, the button owns one strip at the bottom, and the last row is never covered by it.
     */
    bottomAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    // The sampling source (base layer + page layer composed at [SheetContentAlpha]) and the sheet's own layer; semantics in [OverlayHost].
    // It must be taken at the call site: the sheet body composes inside the root overlay host, where LocalPageBackdrop reads as null,
    // so otherwise the dropdowns / calendars inside could only fall back to a solid colour
    val host = rememberOverlayHost(SheetContentAlpha)
    // The keyboard / status bar insets must likewise be taken at the call site (the page tree): the sheet body's lambda composes in the root host,
    // where WindowInsets.ime / statusBars often read 0 and the cap would resolve to the full screen, i.e. no cap at all
    // Only an on/off boolean for the keyboard enters composition (it flips twice per animation); the ime height itself is read in the measure phase:
    // during the keyboard animation the system pushes a new ime value every frame; reading it in composition would recompose the whole subtree each frame and the panel would lag the keyboard,
    // showing up as the sheet rising half a beat late. In layout it only re-measures each frame without recomposing
    val imeVisible = WindowInsets.isImeVisible
    // Only the insets object is taken here (the object itself is stable); the concrete pixel values are read in the measure phase
    val imeInsets = WindowInsets.ime
    val navInsets = WindowInsets.navigationBars
    val density = LocalDensity.current
    val windowInfo = LocalWindowInfo.current
    val topInset = with(density) { WindowInsets.statusBars.getTop(density).toDp() }
    // Both the cap and the bottom padding follow the ime's real progress, changing continuously per frame during the animation, with no more "one frame suddenly
    // deciding the keyboard is hidden → cap released / bottom padding jumping a tier" step, and the panel no longer retracts and then bounces back
    val imeMemory = remember { ImeMemory() }
    // The source of truth for the header's floating band (progressive blur / lift), see [rememberSheetScrollSource]
    val sheetScroll = rememberSheetScrollSource()
    // The header's right tick: the call site provides only the save action, and its form / sampling source match the left cross
    val confirmAction: (@Composable () -> Unit)? = if (onConfirm == null) {
        null
    } else {
        val onClick = onConfirm
        { SheetConfirmAction(onClick, confirmEnabled) }
    }
    GlassBottomSheet(
        show = show,
        onDismissRequest = onDismissRequest,
        backdrop = host.backdrop,
        modifier = modifier,
        renderInRootScaffold = renderInRootScaffold,
        // As in the official demo: the header (handle + title + actions on both sides) floats above the body, and the body passes under the title when scrolling,
        // with the gradient blur band pressing on the part passing through. When omitted (default false) the header owns a row and the body always sits below the title,
        // so the content never shows passing under the title
        progressiveBlur = true,
        title = title,
        // Both sides of the header's main row are laid out by the official side; the left slot defaults to a close button (the official demo's round glass icon button),
        // the right slot is left to the business (save / confirm) and is hidden when not provided
        startAction = startAction ?: { SheetCloseAction(onDismissRequest) },
        endAction = endAction ?: confirmAction,
        // The stroke is the app-wide basis (static: it does not recompose per frame with tilt while the sheet is open); other material / padding / host switch
        // all take the official defaults, consistent with the demo
        stroke = rememberKOiLGlassEdgeStrokeStatic(
            isDark = LocalKOiLDarkTheme.current,
            spec = rememberEffectiveGlassSpec(),
        ),
        insideMargin = DpSize(0.dp, 0.dp),
        // The source of truth for the floating band: real scroll + upward overscroll lift (see the notes on rememberSheetScrollSource)
        scrollOffset = sheetScroll.headerOffset,
    ) { innerPadding ->
        // The sheet itself is the glass surface: the four locals and tap-blank-to-dismiss-the-keyboard are issued by [OverlayHostSurface],
        // so inner hints and dividers know to take colour from the sampled base (a solid surfaceContainer tint would show as a colour patch on glass)
        OverlayHostSurface(
            host = host,
            // The horizontal navigation bar inset is always applied (not flush in a landscape rail); vertical padding follows the keyboard progress below
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal)),
        ) {
            // Width only, no fillMaxSize: fillMaxSize would stretch the panel to the capped height,
            // so a sheet with three rows would grow to a full screen. Height must keep following content, and the bottom button
            // lands on align(BottomCenter) at the panel's real bottom edge (the content's bottom when the content is short)
            Box(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        // The keyboard-state cap + bottom padding are both computed continuously from ime progress in the measure phase
                        .imeAwareContent(
                            imeInsets = imeInsets,
                            navInsets = navInsets,
                            imeVisible = imeVisible,
                            memory = imeMemory,
                            windowInfo = windowInfo,
                            topInset = topInset,
                        ),
                ) {
                    // The scroll area and the bottom action bar are the two items of one column, and the button no longer floats above the content:
                    // with short content the button hugs the last item (no more dead white reserved for a floating button),
                    // and with long content the scroll area takes the remaining height and the last row is never covered by the button.
                    Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .fillMaxWidth()
                            // The overscroll modifier must sit on the outer layer of the scroll container (the same as the page lists):
                            // placed inside, it cannot see gestures outside the container and neither overscroll nor hand-over triggers
                            .overScrollVertical(onOffsetChanged = sheetScroll.overScrollHandler)
                            .verticalScroll(sheetScroll.contentScroll)
                            // The official form: innerPadding inside the scroll container, the header height counted into the scrolling content,
                            // so the body passes under the title instead of being clipped below it
                            .padding(innerPadding),
                    ) {
                        content()
                    }
                    if (bottomAction != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                // Navigation bar padding: the panel already touches the screen bottom, and the button must not sit on the gesture bar
                                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                                .padding(horizontal = 24.dp, vertical = 12.dp),
                        ) {
                            bottomAction()
                        }
                    }
                }
            }
        }
    }
}

/** The margin kept between the sheet's top edge and the status bar, matching the 16dp visual rhythm outside */
private val SheetTopGap = 16.dp

/** The shortest content area when the keyboard fills the screen; below this the form is unusable */
private val MinContentHeight = 200.dp

/** Extra space at the bottom beyond the navigation bar when the keyboard is hidden, matching the page lists' bottom rhythm */
private val IdleExtraGap = 16.dp

/**
 * Remembers the ime peak (px) across frames as the denominator for keyboard progress. Read and written only in the measure phase, never in snapshot state.
 *
 * The denominator must stay constant through one keyboard animation: using this frame's ime every frame would pin progress at 1,
 * and the bottom padding would jump from 40dp to 12dp within one frame, creating a new step. So the current peak is recorded into [peakImePx] first,
 * and committed to [maxImePx] only once the keyboard is fully hidden (ime back to zero), which becomes the denominator for the next round.
 */
private class ImeMemory {
    /** The keyboard height measured last round, used as the denominator during this round's animation */
    var maxImePx: Int = 0
    /** The peak in progress for this round, committed when the keyboard hides */
    var peakImePx: Int = 0
}

/**
 * Keyboard-state content cap + bottom padding, all computed continuously from the ime's real progress in the **measure phase**.
 *
 * Both must be continuous, otherwise hiding the keyboard gives "retract downwards, then bounce up a little":
 * - cap: the official `BottomSheetContentLayout` caps only at `windowHeight - topInset`, excluding the keyboard,
 *   so a long form pushes past the top once the keyboard rises. Here the height is limited to window height − status bar − keyboard − top margin − bottom padding,
 *   where the keyboard height is the real per-frame value, so the cap opens and closes frame by frame with no visible/hidden binary switch.
 * - bottom padding: with the keyboard fully out only [ImeGap] is needed; fully hidden it must give way to the navigation bar + 16dp. Interpolated linearly by the ime / max-ime ratio,
 *   the padding grows and shrinks with the keyboard; without interpolation the tail of the dismissal would add about 40dp at once and the panel would pop.
 */
private fun Modifier.imeAwareContent(
    imeInsets: WindowInsets,
    navInsets: WindowInsets,
    imeVisible: Boolean,
    memory: ImeMemory,
    windowInfo: WindowInfo,
    topInset: Dp,
): Modifier = layout { measurable, constraints ->
    val imePx = imeInsets.getBottom(this)
    if (imePx > memory.peakImePx) memory.peakImePx = imePx
    if (imePx == 0 && memory.peakImePx > 0) {
        memory.maxImePx = maxOf(memory.maxImePx, memory.peakImePx)
        memory.peakImePx = 0
    }
    // The geometry itself lives in the pure function [sheetImeGeometry]: this only reads insets and measures px, and the maths is covered by unit tests
    val geometry = sheetImeGeometry(
        imePx = imePx,
        imeVisible = imeVisible,
        maxImePx = memory.maxImePx,
        windowPx = windowInfo.containerSize.height,
        topInsetPx = topInset.roundToPx(),
        navBottomPx = navInsets.getBottom(this),
        imeGapPx = ImeGap.roundToPx(),
        idleExtraPx = IdleExtraGap.roundToPx(),
        minContentPx = MinContentHeight.roundToPx(),
        topGapPx = SheetTopGap.roundToPx(),
        maxHeightPx = constraints.maxHeight,
    )
    val capPx = geometry.contentCapPx
    val bottomSpacePx = geometry.bottomSpacePx
    val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = capPx))
    layout(placeable.width, placeable.height + bottomSpacePx) {
        placeable.placeRelative(0, 0)
    }
}

/**
 * The KOiL glass bottom list sheet: title + scrollable content + a button area pinned to the bottom.
 *
 * Division of labour with [KOiLFormSheet]: the form sheet scrolls as a whole with the button following the content, read then tap;
 * a purely informational detail only needs the list to scroll and the button to stay, so use this. The content height is capped at [maxContentHeight],
 * beyond which only the content area scrolls, the panel stops growing, and the bottom button always stays visible.
 *
 * Layout contract as in [KOiLFormSheet]: pass `insideMargin` = 0 and leave horizontal padding to the content blocks;
 * the bottom navigation bar inset is carried by the button area, so scrolling to the end is never covered by the system gesture bar.
 */
@Composable
fun KOiLListSheet(
    show: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    maxContentHeight: Dp = 480.dp,
    footer: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    // As in KOiLFormSheet: the sampling source and own layer are taken by [rememberOverlayHost]
    val host = rememberOverlayHost(SheetContentAlpha)
    // As in KOiLFormSheet: the scroll state is given to the sheet as the floating band's source of truth, not the library's internal accumulator
    val sheetScroll = rememberSheetScrollSource()
    GlassBottomSheet(
        show = show,
        onDismissRequest = onDismissRequest,
        backdrop = host.backdrop,
        modifier = modifier,
        // As in KOiLFormSheet: the header floats above the body and the official gradient blur band applies when the list scrolls past the title
        progressiveBlur = true,
        title = title,
        // As in KOiLFormSheet: the left slot gets a close button, identical to the form sheet; the right slot stays empty
        // (the detail sheet has nothing to confirm and already has the pinned button area below)
        startAction = { SheetCloseAction(onDismissRequest) },
        // The stroke as above; other material / padding / host switch all take the official defaults
        stroke = rememberKOiLGlassEdgeStrokeStatic(
            isDark = LocalKOiLDarkTheme.current,
            spec = rememberEffectiveGlassSpec(),
        ),
        insideMargin = DpSize(0.dp, 0.dp),
        scrollOffset = sheetScroll.headerOffset,
    ) { innerPadding ->
        // As in KOiLFormSheet: the four locals and tap-blank-to-dismiss-the-keyboard are issued by [OverlayHostSurface]
        OverlayHostSurface(
            host = host,
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        ) {
            // The overscroll modifier likewise sits on the outer layer of the scroll container: inside it cannot see gestures outside the container,
            // and both the pull rebound and the hand-over of "content at its end, pass to the panel" stop working
            // The official form: innerPadding inside the scroll container so the list passes under the title; the bottom button area
            // is outside the scroll area, so the premise of being pinned to the panel bottom is unchanged.
            // The cap is computed from the list height itself: the header height is counted into the scrolling content, so
            // innerPadding's top is added back to get the visible list height [maxContentHeight]
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxContentHeight + innerPadding.calculateTopPadding())
                    .overScrollVertical(onOffsetChanged = sheetScroll.overScrollHandler)
                    .verticalScroll(sheetScroll.contentScroll)
                    .padding(innerPadding),
                content = content,
            )
            if (footer != null) {
                KOiLHorizontalDivider(Modifier.padding(horizontal = KOiLSpace.SheetInset))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = KOiLSpace.SheetInset, end = KOiLSpace.SheetInset, top = KOiLSpace.GroupGap),
                    horizontalArrangement = Arrangement.spacedBy(KOiLSpace.GroupGap),
                    verticalAlignment = Alignment.CenterVertically,
                    content = footer,
                )
            }
        }
    }
}

/**
 * The confirm action in the header's right slot: the official demo's round glass icon button (tick), a tap equal to the save at the content's bottom.
 *
 * The backdrop is not passed explicitly: `GlassIconButton` defaults to `inheritTopBarMaterial = true` in a header context
 * and consumes the sampling layer issued by the header (the same one as the left cross); passing another copy would be ignored anyway.
 *
 * Greying out does not use `Modifier.alpha`: alpha on the whole button wraps another offscreen layer around it, and in light mode
 * that layer's rectangular background / shadow shows as a square grey patch outside the round button (especially glaring with glass off).
 * Only the icon tint is dimmed here; the button body follows the same draw path as the left cross, so the shape always matches.
 * Semantics match the bottom save button's [enabled]: when disabled it only fades and ignores taps.
 */
@Composable
private fun SheetConfirmAction(
    onClick: () -> Unit,
    enabled: Boolean,
) {
    GlassIconButton(
        onClick = { if (enabled) onClick() },
        // As in the official demo: 12dp in the right slot
        modifier = Modifier.padding(end = 12.dp),
    ) {
        Icon(
            imageVector = remember { MiuixIcons.Symbol.Ok.toImageVector() },
            // Icon-only button: TalkBack needs semantics, otherwise it only says "button"
            contentDescription = stringResource(R.string.koil_common_save),
            tint = MiuixTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.4f),
        )
    }
}

/**
 * The default action in the header's left slot: the official demo's round glass icon button, closing on tap.
 *
 * The sampling source as in [SheetConfirmAction]: not passed explicitly but issued by the header, so the two circles match naturally.
 */
@Composable
private fun SheetCloseAction(
    onDismissRequest: () -> Unit,
) {
    GlassIconButton(
        onClick = onDismissRequest,
        // As in the official demo: the button is not flush, 12dp in the left slot
        modifier = Modifier.padding(start = 12.dp),
    ) {
        Icon(
            imageVector = remember { MiuixIcons.Symbol.Close1.toImageVector() },
            // Icon-only button: TalkBack needs semantics, otherwise it only says "button"
            contentDescription = stringResource(R.string.koil_common_close),
            tint = MiuixTheme.colorScheme.onSurface,
        )
    }
}

/**
 * The displacement source for the sheet header's floating band: real scroll + upward overscroll lift.
 *
 * When the official `GlassBottomSheet` is given `scrollOffset = null` it accumulates nested scroll displacement itself
 * (`BottomSheetContentLayout.contentScrollOffset`). That accumulator leaves a few px behind after one rebound,
 * and the band's test is `offset > 1f` and `(offset / rampDistance) > 0.001` with almost no dead zone,
 * so the band rests a few percent opaque, looking like "not fully retracted, a little left over".
 *
 * Reading only `ScrollState.value` (the official demo's way) fixes the residual but misses the other half of the displacement: a back-entry form
 * sheet with less than a screen of content cannot scroll at all and `ScrollState.value` stays 0, while a pull actually lifts the content
 * by `overScrollVertical` a visible amount — and that displacement is exactly what used to make the band appear.
 *
 * So both real displacements are summed: real scroll (exactly 0 back at the top) + overscroll lift (exactly 0 once released), guaranteed to return to zero.
 */
@Stable
private class SheetScrollSource(
    val contentScroll: ScrollState,
    liftOffset: MutableFloatState,
) {
    /** The overscroll offset reported by `overScrollVertical`: negative when the content is lifted, negated into an upward displacement */
    val overScrollHandler: (Float) -> Unit = { value ->
        liftOffset.floatValue = (-value).coerceAtLeast(0f)
    }

    val headerOffset: () -> Float = {
        contentScroll.value.toFloat() + liftOffset.floatValue
    }
}

@Composable
private fun rememberSheetScrollSource(): SheetScrollSource {
    val contentScroll = rememberScrollState()
    val liftOffset = remember { mutableFloatStateOf(0f) }
    return remember(contentScroll, liftOffset) { SheetScrollSource(contentScroll, liftOffset) }
}
