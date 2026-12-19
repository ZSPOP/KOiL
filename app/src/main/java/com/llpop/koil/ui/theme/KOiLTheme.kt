package com.llpop.koil.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/**
 * KOiL brand colours (aligned with the web visual tokens §14):
 * - primary: iOS system blue #0071E3 (dark #0A84FF)
 * - background: near-white hsl(40 22% 98%) / dark hsl(240 8% 5%) — Miuix defaults are close, only the primary is overridden
 * - the three soft-glass tiers live in the component layer via miuix-blur (see BlurBackground)
 */
object KOiLColors {
    val Primary = Color(0xFF0071E3)
    val PrimaryDark = Color(0xFF0A84FF)
    val PrimaryContainer = Color(0xFFE8F2FE)
    val OnPrimaryContainer = Color(0xFF004A99)
    /** Alert colour for permission / password errors (red family, visible in both light and dark) */
    val Warning = Color(0xFFE5484D)
    /**
     * Warning colour for oil-price verification failures (amber).
     *
     * Deliberately apart from [Warning]'s red: red means "price up" on the data page, and if verification failures were red too
     * red would carry both "price up" and "failure" in one app. Amber is equally visible, colour-blind friendly,
     * and steers clear of the up/down semantics. Used only for the failure class of the price card's "last check result"; other places keep [Warning].
     */
    val OutcomeWarning = Color(0xFFE8A33D)

    // ===== Up / down (data page / record card / price detail) =====
    /** Price up / raised (red). Previously scattered as same-named values in PriceUpColor, UpColor and more */
    val PriceUp = Color(0xFFE53935)
    /** Price down / lowered (green) */
    val PriceDown = Color(0xFF43A047)

    // PriceUp's red 0xFFE53935 carries two other meanings in this repo. Mixing same-named, differently-meant values in one token
    // means whoever recolours "delete" later would incidentally recolour "price up". Same value, separate semantics — that is the granularity a token deserves.
    /** Destructive action (deleting a record, deletion confirmation). Same value as PriceUp, but the meaning is an action, not the market */
    val Danger = Color(0xFFE53935)
    /** Hint / error marker (red dot, failed import row, incomplete province table). Same value as PriceUp, a reminder in meaning */
    val Alert = Color(0xFFE53935)

    // ===== Three fuel-economy tiers (record card / six metrics) =====
    // Two light/dark sets on purpose: dark orange 0xFFE65100 lacks contrast on a dark page, so dark mode moves one step lighter.
    /** High (bad): light mode */
    val AttentionDay = Color(0xFFE65100)
    /** High (bad): dark mode */
    val AttentionNight = Color(0xFFFF8A65)
    /** Low (good): light mode */
    val GoodDay = Color(0xFF2E7D32)
    /** Low (good): dark mode */
    val GoodNight = Color(0xFF66BB6A)
    /** Middle tier (neither good nor bad, such as the prediction hint) */
    val NeutralAmber = Color(0xFFF59E0B)

    // The **dark end** of the record card's left bar gradient. The bar is not one colour but a two-stop gradient (light on top, dark below),
    // so the dark end gets its own two tokens; do not substitute AttentionDay — that would flatten the gradient into a solid block.
    /** Dark end of the high bar gradient */
    val AttentionDayDeep = Color(0xFFD84315)
    /** Dark end of the middle bar gradient */
    val NeutralAmberDeep = Color(0xFFD97706)

    // ===== Three status colours + 10% container backgrounds =====
    /** Error / blocked */
    val Error = Color(0xFFFF3B30)
    /** Error container background (10% alpha) */
    val ErrorContainer = Color(0x1AFF3B30)
    /** Warning / to be confirmed */
    val Caution = Color(0xFFFF9500)
    /** Warning container background (10% alpha) */
    val CautionContainer = Color(0x1AFF9500)
    /** Passed / normal */
    val Success = Color(0xFF34C759)
    /** Passed container background (10% alpha) */
    val SuccessContainer = Color(0x1A34C759)
}

/**
 * The theme brightness **actually in effect** right now (user setting → system).
 *
 * Components must not use `isSystemInDarkTheme()` for colours: the theme is a setting (follow system / light / dark), and
 * with the system light and the app set to dark, reading the system value draws card highlights and grid bases inverted (bright blocks on a pure black page).
 * [KOiLTheme] issues it and components always read it from here.
 */
val LocalKOiLDarkTheme = staticCompositionLocalOf { false }

@Composable
fun KOiLTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    // With useMonet=false the Miuix static palette is not overridden.
    // Official values (same in 0.9.4):
    //   light surface (page / Scaffold base) = #F7F7F7, surfaceContainer (cards) = #FFFFFF
    //   dark surface = #000000 (pure black base), surfaceContainer = #242424 (dark grey cards)
    // The page base comes from Miuix Scaffold's default containerColor=surface and cards use surfaceContainer,
    // so no .copy override is needed at all; only the primary is replaced.
    val colors = if (darkTheme) {
        darkColorScheme(primary = KOiLColors.PrimaryDark)
    } else {
        lightColorScheme(primary = KOiLColors.Primary)
    }
    CompositionLocalProvider(LocalKOiLDarkTheme provides darkTheme) {
        MiuixTheme(colors = colors, content = content)
    }
}
