package com.llpop.koil.ui.component

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.data.update.AboutCapsuleState
import com.llpop.koil.data.update.AboutUpdateStatus
import com.llpop.koil.data.update.UpdateDownloadState
import com.llpop.koil.data.update.resolveCapsuleState
import com.llpop.koil.ui.screen.settings.DownloadSample
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.squircle.rememberSquircleShape
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.theme.KOiLType
import androidx.compose.foundation.LocalIndication

/** The capsule width as a fraction of screen width (measured at 63%; a ratio rather than fixed dp so it neither overflows on small screens nor distorts on large ones) */
// internal rather than private: the about page's status-row progress bar must match this capsule's width,
 // and two separate 0.63f literals would eventually drift
internal const val ACTION_WIDTH_FRACTION = 0.63f

/** The capsule is 52dp tall with half of it as the corner radius → the ends are full semicircles (a true capsule) */
private val ACTION_HEIGHT = 52.dp
private val ACTION_CORNER = ACTION_HEIGHT / 2

/** Progress bar thickness: thicker than a divider (1dp), thinner than a text stroke, visible without stealing the scene */

/**
 * The about page's capsule button + download progress bar.
 *
 * Five forms / six trigger paths (all derived from external state; the component holds no business state):
 * - no version newer than this device → not shown (returns immediately when [status] is not Newer)
 * - a new version not yet downloaded → "new version available", a tap starts the download
 * - downloading → the capsule itself is the progress bar: a fill from the left + "downloaded 52%", a tap pauses (resume continues from the same bytes)
 * - paused → the fill stays where it stopped + "paused 52%", a tap resumes
 * - download finished ([readyTag] equals the current tag) → the whole capsule is filled + "install the latest version", a tap launches the installer
 * - downloaded but the package was deleted / a newer release appeared → [readyTag] no longer matches, back to "new version available"
 * - download failed → "retry", a tap restarts the download
 *
 * Cancelling is not on this capsule: pause and cancel are different intents, and one gesture must not carry two meanings.
 * The cancel entry is the status line under the version (see AboutHero's clickable status copy).
 */
@Composable
fun KoilAboutUpdateButton(
    status: AboutUpdateStatus,
    downloadState: UpdateDownloadState,
    /** The tag of the package already on disk (a snapshot of [com.llpop.koil.data.update.ApkUpdater.readyTag]) */
    readyTag: String?,
    /**
     * Also treated as "download failed". For the path "the direct link is not ready yet → re-check in place → still unavailable":
     * that is a download-side failure while [status] is still Newer (the version really exists), so the capsule must not be hidden entirely.
     */
    extraFailed: Boolean,
    onDownload: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onInstall: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    /** The same frosted glass as the info card below: when not passed it falls back to a solid surfaceContainer */
    blurBackdrop: LayerBackdrop? = null,
) {
    val capsule = resolveCapsuleState(status, downloadState, readyTag, extraFailed)
    if (capsule == AboutCapsuleState.Hidden) return

    val sample = when (downloadState) {
        is UpdateDownloadState.Downloading -> DownloadSample(
            percent = downloadState.percent,
            received = downloadState.received,
            total = downloadState.total,
        )
        is UpdateDownloadState.Paused -> DownloadSample(
            percent = downloadState.percent,
            received = downloadState.received,
            total = downloadState.total,
        )
        else -> null
    }
    val paused = downloadState is UpdateDownloadState.Paused
    // -1 means "no usable percentage" (nothing started, or the total is unknown): kept in one place so the label and the fill cannot disagree
    val percent = sample?.percent ?: -1

    val label = when (capsule) {
        // The capsule carries the action, so "retry" says what a tap does; the status line above carries the fact "download failed"
        AboutCapsuleState.Failed -> stringResource(R.string.koil_about_action_retry)
        AboutCapsuleState.Install -> stringResource(R.string.koil_about_action_install)
        AboutCapsuleState.Downloading -> when {
            // The resume handshake: no byte of this transfer has landed, and whether it continues or restarts is still unknown.
            // Naming the phase is honest; a percentage here would be last run's number.
            (downloadState as? UpdateDownloadState.Downloading)?.probing == true ->
                stringResource(R.string.koil_about_progress_continuing)
            // Unknown total: no percentage to show, only the bytes on disk (indeterminate fill runs underneath)
            percent < 0 -> stringResource(R.string.koil_about_downloaded, sample?.receivedMb() ?: "0.0")
            // Paused says so in words: the fill stopped mid-way, and "downloaded 52%" would imply the transfer is still running
            paused -> stringResource(R.string.koil_about_progress_paused, percent)
            else -> stringResource(R.string.koil_about_progress_pct, percent)
        }
        // The capsule carries the action, not the fact: "new version available" already sits on the status line above,
        // and repeating it in the button leaves the user guessing what a tap does
        else -> stringResource(R.string.koil_about_action_download)
    }
    val onClick = when (capsule) {
        AboutCapsuleState.Downloading -> if (paused) onResume else onPause
        AboutCapsuleState.Failed -> onRetry
        AboutCapsuleState.Install -> onInstall
        else -> onDownload
    }
    // The fill follows the same percentage as the copy: determinate when the total is known, an endless sweep when it is not.
    // Finished / installable fills the whole capsule, so "there is a package waiting" reads at a glance without any percentage.
    val fraction: Float? = when (capsule) {
        AboutCapsuleState.Install -> 1f
        AboutCapsuleState.Downloading -> sample?.fraction
        else -> null
    }
    val indeterminate = capsule == AboutCapsuleState.Downloading && fraction == null && sample != null

    // The background goes through the app's only primitive: the official puredThinGlass material + the app-wide edge.
    // No longer "this page passing its own radius / tint" — the material tier and light/dark are set by material,
    // so the about page's capsule shares one background with the cards and the bottom bar.
    val actionShape = rememberSquircleShape(remember { GlassShape(ACTION_CORNER) })
    val glassSurface = if (blurBackdrop != null) {
        Modifier.koilGlassPanelSurface(
            shape = actionShape,
            backdrop = blurBackdrop,
        )
    } else {
        null
    }
    // Glass off: the unified fallback (solid + stroke + shadow) replaces the Button's own flat solid background
    val glassFallback = if (blurBackdrop == null || glassSurface == null) {
        Modifier.koilGlassFallbackSurface(actionShape)
    } else {
        null
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // A Box rather than miuix's Button: the fill must sit between the glass and the text and run edge to edge inside the capsule,
        // and a Button's own content padding would inset it into a second, smaller capsule.
        Box(
            modifier = Modifier
                .fillMaxWidth(ACTION_WIDTH_FRACTION)
                .height(ACTION_HEIGHT)
                .then(glassSurface ?: glassFallback ?: Modifier)
                .clickable(
                    role = Role.Button,
                    interactionSource = null,
                    indication = LocalIndication.current,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            CapsuleProgressFill(
                fraction = fraction,
                indeterminate = indeterminate,
                corner = ACTION_CORNER,
            )
            Text(
                text = label,
                fontSize = KOiLType.Headline,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 20.dp),
                color = if (fraction != null && fraction > 0f) Color.White
                else MiuixTheme.colorScheme.onSurfaceContainer,
            )
        }
    }
}

/**
 * The capsule's own progress fill: a rounded-left, straight-right block drawn **inside** the glass capsule.
 *
 * Clipped to the same corner as the capsule so the left end is the capsule's own semicircle and the right end is a plain vertical cut,
 * which is what makes the growing edge read as "a level" rather than "a second pill sliding inside".
 * The whole layer is drawn below the text (see the caller) and above the glass, so the blur stays visible everywhere the fill does not reach.
 */
@Composable
private fun BoxScope.CapsuleProgressFill(
    fraction: Float?,
    indeterminate: Boolean,
    corner: Dp,
) {
    if (fraction == null && !indeterminate) return
    val fillColor = MiuixTheme.colorScheme.primary
    val target = fraction ?: 0f
    val animated by animateFloatAsState(
        targetValue = target,
        animationSpec = tween(220),
        label = "capsuleFill",
    )
    // Indeterminate: a soft band sliding left to right, never a hard edge; the caller passes fraction == null then
    val transition = rememberInfiniteTransition(label = "capsuleIndeterminate")
    val sweep by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "capsuleSweep",
    )
    Canvas(
        modifier = Modifier
            .matchParentSize()
            .clip(RoundedCornerShape(corner)),
    ) {
        if (indeterminate) {
            val bandWidth = size.width * 0.45f
            val start = -bandWidth + (size.width + bandWidth) * sweep
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        fillColor.copy(alpha = 0f),
                        fillColor.copy(alpha = 0.55f),
                        fillColor.copy(alpha = 0f),
                    ),
                    startX = start,
                    endX = start + bandWidth,
                ),
                size = size,
            )
        } else {
            drawRect(
                color = fillColor.copy(alpha = 0.55f),
                size = Size(size.width * animated, size.height),
            )
        }
    }
}

/**
 * The about page's two-row info card: app version and release date.
 *
 * Both use `showArrow = false`: these rows are not a way out,
 * and a chevron would suggest a tap opens somewhere else (tapping app version only checks for updates in place).
 */
@Composable
fun KoilAboutInfoCard(
    versionName: String,
    versionCode: Int,
    releaseDate: String,
    onCheck: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Following the official about page's pattern (AboutScreen grouped card): no more self-sampling — GlassCard lays only a translucent fill,
    // letting the page's animated background show through, with the page's sampled layer doing the blur and the card no longer attaching textureBlur.
    GlassCard(
        modifier = modifier.fillMaxWidth(),
    ) {
        // BasicComponent rather than ArrowPreference: the latter hardcodes the chevron into endActions,
        // with no way to turn it off; these rows are not a way out (tapping app version only checks in place), so they must not carry a chevron.
        BasicComponent(
            title = stringResource(R.string.koil_about_app_version),
            endActions = {
                Text(
                    text = stringResource(
                        R.string.koil_set_about_version,
                        versionName,
                        versionCode,
                    ),
                    fontSize = KOiLType.BodyLarge,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            },
            onClick = onCheck,
        )
        BasicComponent(
            title = stringResource(R.string.koil_about_release_date),
            endActions = {
                Text(
                    text = releaseDate,
                    fontSize = KOiLType.BodyLarge,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            },
            // Display-only row: no onClick is passed (the source signature is a nullable click `(() -> Unit)? = null`),
            // rather than an empty lambda — the latter makes TalkBack read it as a button that does nothing when tapped
        )
    }
}
