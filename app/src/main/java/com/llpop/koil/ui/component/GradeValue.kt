package com.llpop.koil.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import com.llpop.koil.domain.logic.NumberFormat
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The value row in the grade selector: `92# · ¥7.89/L` / `0# · ¥7.89/L`.
 *
 * The home entry card and the back-entry / edit dialogs each had their own version (the home page used two segments, grade in medium weight + price in small grey,
 * the dialogs one bold "grade · price" run, with diesel shown as `0#`). Consolidated here, both sides share one source.
 *
 * The grade keeps the input field's text size (`MiuixTheme.textStyles.main`, 17sp) and the price drops one tier as secondary information:
 * a whole 17sp bold run does not fit in a half-width field (the trailing price would be clipped).
 */
@Composable
@ReadOnlyComposable
internal fun gradeValueLabel(grade: String, price: Double?): AnnotatedString {
    // Only the grade number is shown: `92#` / `0#`. Diesel used to read `0# diesel`, a good deal longer than a petrol grade,
    // and it squeezed the following price out of a half-width field (the card, detail and summary already show `0#` anyway).
    val label = "$grade#"
    val priceText = price?.let { "¥${NumberFormat.measure(it)}/L" } ?: "¥--/L"
    val mainSize = MiuixTheme.textStyles.main.fontSize
    val onSurface = MiuixTheme.colorScheme.onBackground
    // The separator dot and the price use the same size / weight / colour as the grade, so the row reads as one
    return buildAnnotatedString {
        withStyle(SpanStyle(fontSize = mainSize, fontWeight = FontWeight.Bold, color = onSurface)) {
            append(label)
            append(" · $priceText")
        }
    }
}

/**
 * The surface background shared by input fields and selectors, using the same formula as `GlassTextFieldDefaults`' private default:
 * dark `onBackground` 26/255 white, light 24/255 white.
 *
 * The official `defaultBackgroundColor()` is private, so it is recomputed here;
 * otherwise the selector would use `secondaryContainer` while the input field uses the glass default, giving two greys side by side on one screen.
 */
@Composable
@ReadOnlyComposable
internal fun fieldSurfaceColor(): Color {
    val scheme = MiuixTheme.colorScheme
    val isDark = scheme.background.luminance() < 0.5f
    return scheme.onBackground.copy(alpha = if (isDark) 26f / 255f else 24f / 255f)
}
