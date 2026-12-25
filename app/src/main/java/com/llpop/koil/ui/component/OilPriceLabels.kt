package com.llpop.koil.ui.component

import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.llpop.koil.data.oil.FuelGrades
import com.llpop.koil.data.oil.Provinces

/**
 * Display names for the oil-price database.
 *
 * Storage keys are province / grade **codes** (`GD`, `92`); display text always comes from the resource layer through
 * [Provinces.labelRes] / [FuelGrades.labelRes]. No localisation table lives in code any more: a missing translation now
 * surfaces as a missing resource instead of a silent Chinese fallback in an English UI.
 */

@Composable
fun provinceLabel(code: String): String = localizedString(Provinces.labelRes(code))

@Composable
fun gradeLabel(code: String): String = localizedString(FuelGrades.labelRes(code))

/** Shorthand for the segmented tab row only (`92#`); four equal tabs cannot hold the full grade name. */
@Composable
fun gradeTabLabel(code: String): String = localizedString(FuelGrades.tabLabelRes(code))

/**
 * Resolves a string in the app language even when the surrounding composition root carries a different configuration.
 *
 * Every current popup (`GlassPopupOverlay`) renders inside the root scaffold and therefore inherits MainScreen's
 * configuration override, so the fallback branch below is **not reachable today**; it is kept as a guard for a future
 * standalone window owner. The lookup context is remembered per (context, configuration, locale): rebuilding it on every
 * recomposition would allocate a Context per item while the 31-province list scrolls.
 */
@Composable
private fun localizedString(id: Int, vararg args: Any): String {
    val appLocale = LocalAppLocale.current
    val base = LocalConfiguration.current
    if (appLocale == null || appLocale == base.locales[0]) {
        return stringResource(id, *args)
    }
    val context = LocalContext.current
    val localized = remember(context, base, appLocale) {
        context.createConfigurationContext(Configuration(base).apply { setLocale(appLocale) })
    }
    return localized.getString(id, *args)
}

/** Resource-id form, unit-testable without an Android context (coverage can be asserted by id). */
@StringRes
internal fun provinceLabelRes(code: String): Int = Provinces.labelRes(code)

@StringRes
internal fun gradeLabelRes(code: String): Int = FuelGrades.labelRes(code)
