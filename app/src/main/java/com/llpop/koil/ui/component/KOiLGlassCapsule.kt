package com.llpop.koil.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import com.llpop.koil.ui.theme.LocalKOiLDarkTheme
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.squircle.rememberSquircleShape
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.SinkFeedback
import top.yukonga.miuix.kmp.utils.pressable

/**
 * Which backdrop a capsule uses while it expands and fades: glass only when fully collapsed (appear back at 1); during the animation it returns null and uses the solid fallback.
 *
 * Origin: with GlassDropdownPopup mounted on the same screen this capsule's glassPanel sampled the wallpaper layer as black
 * (measured on the home province capsule; gone once blur is off). The fade lasts only 180ms and the solid background is imperceptible in that window;
 * once the upstream sampling issue is fixed, changing this one place returns the whole app to real glass.
 */
@Composable
internal fun rememberCapsuleBackdrop(appear: Float): Backdrop? =
    if (appear >= 1f) LocalWallpaperBackdrop.current else null

/**
 * The app's only glass capsule (used by the data page's back-entry button and both dropdown pills on the oil-price detail).
 * Each capsule used to repeat sampling + stroke + fallback and drifted whenever a parameter changed; gathered here: one [GlassShape]
 * ([CardCornerRadius]), one set of [rememberEffectiveGlassSpec] parameters, one app-wide edge and one press-feedback push;
 * callers deal only with content and padding.
 *
 * @param surfaceAlpha alpha for the whole block (background + edge), used only where a capsule gives way to an anchor surface while expanding.
 * @param onClick null makes it a display-only capsule that takes no taps and gives no press feedback.
 *
 * There is only one material and **the background is no longer passed by the caller**: semantics are carried only by the text colour inside, and the capsule no longer lays a
 * semantic-colour solid (the 12% primary / 10% white blocks are all gone). Depth follows the same basis as the month-index row —
 * with glass on, 5.5% onSurface is laid over the glass (light: about #F0F0F0 on a white card, with blur and edge still in place),
 * and with glass not applying it falls back to a solid (#EEEEEE light, surfaceContainer dark) + the same app-wide edge.
 */
@Composable
fun KOiLGlassCapsule(
    modifier: Modifier = Modifier,
    backdrop: Backdrop? = LocalWallpaperBackdrop.current,
    surfaceAlpha: Float = 1f,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    /**
     * Corner radius of the capsule. The default is the app-wide [CardCornerRadius]; pass half the height to
     * get a round capsule (an icon-only one), which keeps this one component instead of a second lookalike.
     */
    cornerRadius: Dp = CardCornerRadius,
    onClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val capsuleShape = rememberSquircleShape(remember(cornerRadius) { GlassShape(cornerRadius) })
    val isDark = LocalKOiLDarkTheme.current
    val scheme = MiuixTheme.colorScheme
    // Background and edge both go through the app's only primitive (the same sampling parameters and edge as grouped cards).
    val panelSurface = Modifier.koilGlassPanelSurface(
        shape = capsuleShape,
        backdrop = backdrop,
        surfaceAlpha = surfaceAlpha,
    )
    // The neutral overlay of the light glass tier: over a white card both the gauze and the sample are near-white, and without this layer the capsule merges into the card.
    // Dark does not overlay (the gauze already reads on a dark base); the solid tier gets a value per light/dark, see the fallback branch.
    val glassTint = if (isDark) null else scheme.onSurface.copy(alpha = 0.055f * surfaceAlpha)
    val interaction = remember { MutableInteractionSource() }
    val pressFeedback = remember { SinkFeedback() }
    val clickableModifier = if (onClick != null) {
        Modifier
            .pressable(
                interactionSource = interaction,
                indication = pressFeedback,
                delay = null,
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
    } else {
        Modifier
    }
    val surface: Modifier = panelSurface?.let { glass ->
        if (glassTint != null) {
            glass.then(Modifier.clip(capsuleShape).background(glassTint))
        } else {
            glass
        }
    } ?: run {
        // Solid tier: light pushes one step grey (otherwise a white capsule on a white card shows only the edge), dark keeps the official
        // surfaceContainer solid — the same form as glass-off cards and the navigation bar.
        val color = if (isDark) scheme.surfaceContainer else lerp(scheme.surface, scheme.onSurface, 0.035f)
        Modifier.koilGlassFallbackSurface(capsuleShape, surfaceAlpha, color = color)
    }

    Box(
        modifier = modifier
            .then(surface)
            .then(clickableModifier),
    ) {
        Row(
            modifier = Modifier.padding(contentPadding),
            verticalAlignment = verticalAlignment,
            content = content,
        )
    }
}
