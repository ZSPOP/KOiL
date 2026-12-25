package com.llpop.koil.ui.screen.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import top.yukonga.miuix.kmp.basic.Text
import androidx.compose.foundation.layout.width
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurColors
import top.yukonga.miuix.kmp.blur.textureBlur
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import com.llpop.koil.ui.theme.KOiLType
import androidx.compose.ui.text.style.TextOverflow

@Composable
internal fun BoxScope.AboutHero(
    logoPadding: PaddingValues,
    layoutDirection: androidx.compose.ui.unit.LayoutDirection,
    density: androidx.compose.ui.unit.Density,
    blurEnabled: Boolean,
    backdrop: LayerBackdrop?,
    logoBlend: List<BlendColorEntry>,
    iconProgress: () -> Float,
    /** The capsule gets its own earlier fade curve: it must already be dissolved before the card touches it */
    capsuleProgress: () -> Float,
    /** Whether the capsule is still composed: not composed after fading, avoiding an invisible yet clickable ghost button */
    capsuleVisible: Boolean,
    versionCodeProgress: () -> Float,
    /** Pixels the whole hero shifts up (at the list scroll speed): so the capsule does not stay put and let the card pass through */
    /** The version text under the logo: `1.2.3`, and `1.2.3 → 1.2.4` when a new version exists */
    versionLabel: String,
    /** The status text under the version: "new version available" / "cancel download" / "download failed", or a check conclusion */
    statusLabel: String?,
    /** Fade progress of the status text (0f hidden / 1f fully shown) */
    statusAlpha: () -> Float,
    /** Non-null only when the status line is itself an action ("cancel download" while downloading); null keeps it a plain caption */
    statusLabelClick: (() -> Unit)?,
    /** Status area's gap to the version / status area's fixed height / status area to the capsule top */
    statusGapTop: Dp,
    statusAreaHeight: Dp,
    statusToCapsule: Dp,
    /** Capsule slot height: exactly one capsule tall (52dp), constant */
    capsuleSlotHeight: Dp,
    /** Capsule and download progress bar: hero content, fading out with the hero and not sliding up */
    capsule: @Composable () -> Unit,
    /**
     * Whether a capsule really exists now: same source as [resolveCapsuleState] (non-Hidden means yes).
     * It only decides "compose the capsule or not"; the slot is always [capsuleSlotHeight] (52dp) regardless —
     * the hero's total height is fixed and the info card does not jump with the version state.
     */
    hasCapsule: Boolean,
    /** Whether the hero is still in its interactive range (scroll less than half): only used to decide whether to keep composing the capsule */
    interactive: Boolean,
    onMeasured: (androidx.compose.ui.unit.Dp) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                top = logoPadding.calculateTopPadding() + 52.dp,
                start = logoPadding.calculateStartPadding(layoutDirection),
                end = logoPadding.calculateEndPadding(layoutDirection),
            )
            .onSizeChanged { size ->
                with(density) { onMeasured(size.height.toDp()) }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            painter = painterResource(R.drawable.koil_logo),
            contentDescription = null,
            colorFilter = if (blurEnabled && backdrop != null) null
            else ColorFilter.tint(colorScheme.onBackground),
            modifier = Modifier
                .padding(top = 8.dp, bottom = 12.dp)
                .width(200.dp)
                .height(68.dp)
                .graphicsLayer {
                    val p = iconProgress()
                    alpha = 1 - p
                    scaleX = 1 - (p * 0.05f)
                    scaleY = 1 - (p * 0.05f)
                }
                .then(
                    if (blurEnabled && backdrop != null) {
                        Modifier.textureBlur(
                            backdrop = backdrop,
                            shape = RectangleShape,
                            blurRadius = 150f,
                            colors = BlurColors(blendColors = logoBlend),
                            contentBlendMode = BlendMode.DstIn,
                            enabled = true,
                        )
                    } else Modifier
                ),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    val p = versionCodeProgress()
                    alpha = 1 - p
                    scaleX = 1 - (p * 0.05f)
                    scaleY = 1 - (p * 0.05f)
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // One line even when a size rides along (`9.0.1 → 9.0.2 | 4.3 / 8.2 MB`): a wrap would push the status row down and the capsule would jump
            Text(
                color = colorScheme.onSurfaceVariantSummary,
                text = versionLabel,
                fontSize = KOiLType.BodyLarge,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // The second line under the version carries one fact at a time: "new version available" / "cancel download" (tappable) / "download failed",
            // and while a check runs its own conclusions. Duration and size live on the version line above, so this line never repeats a number.
            // The row keeps a fixed height whatever it holds, so the capsule does not jump when the copy changes.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    // The status row occupies a minimum height: every text is of equal height at 1.0x and the capsule does not jump;
                    // with a larger font it may grow taller (the hero height is measured and the list slot recomputes)
                    .heightIn(min = statusAreaHeight),
                contentAlignment = Alignment.Center,
            ) {
                if (statusLabel != null) {
                    Text(
                        color = colorScheme.onSurfaceVariantSummary,
                        text = statusLabel,
                        fontSize = KOiLType.BodyLarge,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(top = statusGapTop)
                            .graphicsLayer { alpha = statusAlpha() }
                            // "cancel download" is the only status line that is an action: cancelling is destructive, so it must not live on the capsule,
                            // where a tap already means pause. The tap target is the text itself — the row is a fixed height, so an extra inset would only clip it.
                            .then(
                                if (statusLabelClick != null) {
                                    Modifier.clickable(onClick = statusLabelClick)
                                } else Modifier
                            ),
                    )
                }
            }
        }
        // Status area to the capsule top: the capsule belongs to the hero and only fades out, no displacement
        Spacer(Modifier.height(statusToCapsule))
        // The slot is always one capsule tall (52dp) and the content is centred in it. Whether a new version exists, whether it is downloading, whether it scrolls,
        // the slot is the same height — the hero's total height does not jump and the info card does not move up or down.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(capsuleSlotHeight)
                // The capsule only fades out, no displacement: the curve is earlier than the logo's (dissolved before the card touches it),
                // otherwise it is a capsule dangling above the info card.
                .graphicsLayer { alpha = 1f - capsuleProgress() },
            contentAlignment = Alignment.Center,
        ) {
            if (hasCapsule && interactive && capsuleVisible) {
                capsule()
            } else {
                // interactive == false means no capsule composition: alpha is already 0, and keeping it would make an invisible yet clickable ghost button,
                // blocking the card sliding up.
                // This Spacer does not decide the slot height (the height is fixed by the outer height(capsuleSlotHeight)),
                // it only marks "a capsule was meant to go here" and lets the centring logic have content to centre even in the gap.
                Spacer(Modifier.height(52.dp))
            }
        }
    }
}

/**
 * One sample of the download progress cell in the status row.
 *
 * - [percent] < 0: the server gave no `Content-Length`, the denominator is unknown → the bar runs its indeterminate animation and the text only reports the downloaded amount
 * - [finished]: the download is over and this block is settling at 100% (the bar is definitely full then)
 */
/** What this status-row cell shows: downloading (including the just-finished moment) / pending-install conclusion / nothing (null) */
internal data class DownloadSample(
    val percent: Int,
    val received: Long,
    val total: Long,
) {
    val fraction: Float? get() = if (percent >= 0) percent / 100f else null
    fun receivedMb(): String = "%.1f".format(java.util.Locale.ROOT, received / 1048576f)
    fun totalMb(): String = "%.1f".format(java.util.Locale.ROOT, total / 1048576f)
}

