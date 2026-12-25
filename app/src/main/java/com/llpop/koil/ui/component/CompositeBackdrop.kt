package com.llpop.koil.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Density
import com.llpop.koil.ui.component.blur.LocalBlurEnabled
import top.yukonga.miuix.kmp.blur.Backdrop

/**
 * Marks that the `LocalPageBackdrop` at the current composition position is already "the composed overlay sampling source".
 *
 * Inside a sheet/dialog the composed result is re-issued as `LocalPageBackdrop` (the dropdowns, calendars and
 * glass cards in the content all consume that one). If the inside ran [rememberOverlayBackdrop] again, the page layer would be weighted
 * twice and the wallpaper layer stacked twice as well — ending up both too bright and too washed out. With this mark the composed copy is reused directly.
 */
internal val LocalOverlayBackdropApplied = staticCompositionLocalOf { false }

/**
 * The full sampling source for overlays (dropdown / calendar panels): whoever provides it, the overlay samples only that layer and no longer composes its own.
 *
 * The only provider is a page with `ownWallpaper = true` (the page is its own base layer, with no outer wallpaper behind it).
 * Such a page does not rely on the outer wallpaper and records a whole UI layer itself (surface background + content): the overlay hangs off the root host,
 * so composing "page layer + wallpaper layer" as usual would sample the outer full-page layer and let the outer wallpaper show through.
 * The scaffold hands over this page's whole layer instead, and the overlay samples only this page: it blurs the curves and cards but never the outer wallpaper.
 *
 * Bottom sheets / dialogs do **not** provide this: their overlays sample [LocalPageBackdrop] instead (the sheet's current
 * "page + base" composed layer). That composed layer covers the whole window, so a panel extending past the sheet is not clipped empty like a single blitted image.
 */
internal val LocalOverlaySampleBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/**
 * The page-layer weight for bottom sheets.
 *
 * Uses the official `secondaryBackdrop`'s equal weight of 1.0: base and page layers compose at the same weight, and what shows through the glass is
 * "wallpaper + page structure" itself. It was previously pushed down to 0.5 for fear that the overview page's large blocks (solid primary buttons, rows of small cards)
 * would be smeared into one flat patch by a 60dp gaussian; on-device comparison of the 0.5 / 1.0 versions confirmed equal weight still separates the layers clearly
 * and is closer to the official demo than the washed-out version, so it returned to the official basis, unified across the three overlays (sheet / dialog / dropdown).
 */
internal const val SheetContentAlpha = 1.0f

/**
 * The page-layer weight for confirmation dialogs.
 *
 * Same as [SheetContentAlpha], the official equal weight of 1.0. It was previously 0.5 to avoid the settings page's six
 * `surfaceContainer` card groups showing their hard outline; on-device comparison confirmed equal weight keeps the card layering natural,
 * so the reduced weight is no longer needed.
 */
internal const val DialogContentAlpha = 1.0f

/**
 * The page-layer weight for dropdown panels.
 *
 * Same as [SheetContentAlpha], the official equal weight of 1.0, the same basis as sheets and dialogs.
 */
internal const val PopupContentAlpha = 1.0f

/**
 * The overlay sampling source: base layer (wallpaper/surface colour) composed with the page layer. The structure follows the official example `GlassPage.kt`'s
 * `secondaryBackdrop` — a custom [Backdrop] drawing several recorded layers in sequence inside one `drawBackdrop`,
 * with coordinates and residual forwarded from the first layer.
 *
 * @param base the base layer, drawn in full.
 * @param contentAlpha the alpha the page layer is stacked with. The official version weights both layers equally; the parameter is kept here only for comparison (0.5 used to be
 *   the value for washing out page structure so large blocks do not smear together), and all three overlays (sheet / dialog / dropdown)
 *   currently pass 1.0, matching the official version exactly.
 */
internal fun compositeBackdrop(
    base: Backdrop,
    content: Backdrop,
    contentAlpha: Float,
): Backdrop = object : Backdrop {
    override val isCoordinatesDependent: Boolean = true
    // Residual alignment takes the first drawn layer, consistent with the official secondaryBackdrop
    override val offsetResidualX: Float get() = base.offsetResidualX
    override val offsetResidualY: Float get() = base.offsetResidualY

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
        downscaleFactor: Float,
    ) {
        with(base) { drawBackdrop(density, coordinates, layerBlock, downscaleFactor) }
        with(content) {
            drawBackdrop(
                density = density,
                coordinates = coordinates,
                layerBlock = {
                    layerBlock?.invoke(this)
                    alpha *= contentAlpha
                },
                downscaleFactor = downscaleFactor,
            )
        }
    }
}

/**
 * The page sampling source for overlays shipped inside official components (e.g. `GlassDropdownPreference`'s dropdown panel).
 *
 * These components mount their own host internally and do not go through [rememberOverlayBackdrop], so the switch test is given separately:
 * it returns null when off and the official component lands on an opaque background, so you never get "switch off but the dropdown is still blurred".
 */
@Composable
internal fun rememberPageBackdropForGlass(): Backdrop? = rememberPopupBackdrop()

/**
 * The sampling source for dropdowns / overlays: the same composition as sheets, with the page layer stacked at [PopupContentAlpha] (currently 1.0).
 */
@Composable
internal fun rememberPopupBackdrop(): Backdrop? = rememberOverlayBackdrop(PopupContentAlpha)

/**
 * Gets the source for an overlay: page layer + base layer composed at [contentAlpha].
 *
 * Returns null when the blur switch is off — the same basis as [rememberBlurBackdrop] (all backdrops pass null).
 * With `backdrop == null` the official overlay takes `glassPanel` down the `fallback` path: an opaque `containerColor`
 * panel plus the stroke and shadow kept as-is, the only "no glass" form the official version has (`glassPanel` exposes no
 * `enabled`, so a "translucent but not blurred" middle state cannot occur).
 *
 * When the host page has no separately recorded wallpaper layer (e.g. the about page using its own recorded layer), fall back to the page layer itself.
 */
@Composable
internal fun rememberOverlayBackdrop(contentAlpha: Float): Backdrop? {
    if (!LocalBlurEnabled.current) return null
    val page = LocalPageBackdrop.current
    // First look for a ready-made full sampling source: a page with its own base hands over its whole layer. This must be checked before
    // the "already inside an overlay" short-circuit — otherwise a dropdown in such a page would first reuse the "whole page + wallpaper" composition
    // and keep showing the outer wallpaper.
    LocalOverlaySampleBackdrop.current?.let { return it }
    // Already inside a sheet/dialog: LocalPageBackdrop is the whole-window composition, reused directly,
    // which avoids weighting twice and avoids sampling a layer limited to the sheet's area
    if (LocalOverlayBackdropApplied.current) return page
    val wallpaper = LocalWallpaperBackdrop.current
    return when {
        page == null -> wallpaper
        // Fall back to the page layer only when there really is no base layer. Even at weight 1.0 it must compose: the official secondaryBackdrop
        // likewise draws the base and page layers together; the page layer alone carries no wallpaper, so taking it alone loses the base
        wallpaper == null -> page
        else -> remember(page, wallpaper, contentAlpha) {
            compositeBackdrop(wallpaper, page, contentAlpha)
        }
    }
}
