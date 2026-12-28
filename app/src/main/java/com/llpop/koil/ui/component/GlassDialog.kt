package com.llpop.koil.ui.component

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.layout.DialogDefaults
import com.llpop.koil.ui.component.effect.rememberEffectiveGlassSpec
import com.llpop.koil.ui.component.effect.rememberKOiLGlassEdgeStrokeStatic
import com.llpop.koil.ui.theme.LocalKOiLDarkTheme

/**
 * The KOiL glass dialog: delegates straight to the official [GlassDialog].
 *
 * Hosted by the Scaffold's overlay host (rendered in the same window), with the backdrop taken from the page backdrop,
 * so it samples page content for real blur and supports predictive back and outside-tap dismissal; it no longer creates its own system Dialog window.
 *
 * Parameters keep the same signature as the existing call sites: contentPadding → insideMargin, maxHeight + scrollable
 * consumed by the content column itself, and widthFraction converted into maxWidth.
 */
@Composable
fun KOiLGlassDialog(
    show: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    summary: String? = null,
    // Defaults to the official DialogDefaults.insideMargin (24dp): dialog padding is decided only here, call sites no longer each pass their own,
    // and the padding on all four sides of every dialog app-wide comes from one number
    contentPadding: Dp = 24.dp,
    /**
     * Panel padding given per side, taking precedence over [contentPadding].
     * With 0 horizontal the content column sits flush with the panel edge, the row's press highlight fills the width, and the four corners are clipped by the panel's own
     * squircle; vertical padding is still kept. Dialog panels pass a [DpSize] on this basis.
     */
    insideMargin: DpSize? = null,
    scrollable: Boolean = false,
    maxHeight: Dp? = null,
    widthFraction: Float? = null,
    renderInRootScaffold: Boolean = true,
    /**
     * The official centred-form switch (matching `GlassDialog.largeScreen`):
     * - `null` (default) = decided automatically from the window size, always sliding up from the bottom on phones;
     * - `true` = forced centred scale + fade-in form (pass only where a "centred card" is meant, never app-wide).
     *
     * Note that the centred form brings three official constraints together: height capped at 2/3 of the window, corner radius fixed at 32dp,
     * and dismissal only by outside tap or back gesture (no drag-to-dismiss).
     */
    largeScreen: Boolean? = null,
    content: @Composable () -> Unit,
) {
    // Width is judged from the current container width, not Configuration.screenWidthDp: the latter reports the whole window width in split screen, on foldables and in a wide-screen rail,
    // which would size the dialog against more room than is actually available. The rail's two-pane test uses the same basis.
    val containerWidthDp = with(LocalDensity.current) {
        LocalWindowInfo.current.containerSize.width.toDp()
    }
    val maxWidth = if (widthFraction != null) {
        containerWidthDp * widthFraction
    } else {
        DialogDefaults.MaxWidth
    }
    // As in GlassSheet: the sampling source (base layer + page layer) and the dialog's own layer are taken by [rememberOverlayHost],
    // and must be captured at the call site and re-issued, otherwise the dialog body cannot read the page backdrop inside the root host
    val host = rememberOverlayHost(DialogContentAlpha)
    GlassDialog(
        onDismissRequest = onDismissRequest,
        show = show,
        backdrop = host.backdrop,
        modifier = modifier,
        title = title,
        summary = summary,
        maxWidth = maxWidth,
        // Material comes from rememberKOiLGlassOverlayMaterial, the same tier as bottom sheets;
        // the stroke likewise takes the app-wide basis (static, so dialog content does not recompose with device tilt)
        material = rememberKOiLGlassOverlayMaterial(),
        stroke = rememberKOiLGlassEdgeStrokeStatic(
            isDark = LocalKOiLDarkTheme.current,
            spec = rememberEffectiveGlassSpec(),
        ),
        renderInRootScaffold = renderInRootScaffold,
        largeScreen = largeScreen,
        insideMargin = insideMargin ?: DpSize(contentPadding, contentPadding),
    ) {
        // The dialog itself is the glass surface: the four locals and tap-content-to-dismiss-the-keyboard are issued by [OverlayHostSurface],
        // so inner hints and dividers pick colours from the sampled base rather than a solid surfaceContainer
        OverlayHostSurface(
            host = host,
            // The content column fills the dialog's available width: the official demo's dialog content always has a fillMaxWidth element,
            // without which the button Row's weight cannot resolve the full width and the press highlight draws only the part the content leaves
            modifier = Modifier
                .fillMaxWidth()
                .then(if (maxHeight != null) Modifier.heightIn(max = maxHeight) else Modifier)
                .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier),
        ) {
            // Only the panel's own content. The hint is deliberately not mounted here: as a row of this panel it grew the
            // panel just to hold itself, and as an overlay inside it, it sat at the panel's bottom edge covering body text.
            // It now lives in HintLayer — its own window layer above every overlay (see KOiLSnackbar.kt).
            content()
        }
    }
}
