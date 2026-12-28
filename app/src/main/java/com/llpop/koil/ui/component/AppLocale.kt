package com.llpop.koil.ui.component

import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import java.util.Locale

/**
 * The language chosen inside the app (not the system language).
 *
 * Why it exists: MainScreen overrides the language **inside its own composition** with LocalConfiguration / LocalContext,
 * so stringResource follows the switch immediately; but every standalone Compose window (Dialog / Popup) creates a new composition root,
 * and ProvideCompositionLocals re-provides those two Locals from that window's own context/configuration —
 * washing the override away, so on a real device the main screen is English while the back-entry / edit dialog opened from it is all Chinese.
 *
 * A custom CompositionLocal is inherited from the parent into the child composition (a Dialog's child composition carries parentCompositionContext),
 * so the window rebuild cannot wash it away; [OilPriceLabels] re-resolves province / grade strings with it when the window configuration disagrees.
 */
val LocalAppLocale = staticCompositionLocalOf<Locale?> { null }

/**
 * Resolves a string for the in-app locale from a standalone window such as a system Dialog.
 *
 * Compose Dialog/Popup windows can replace LocalConfiguration with their own window configuration.
 * The inherited [LocalAppLocale] remains stable, so resource lookup must use it explicitly there.
 */
@Composable
fun appStringResource(@StringRes id: Int, vararg args: Any): String {
    val appLocale = LocalAppLocale.current
    val configuration = LocalConfiguration.current
    if (appLocale == null || appLocale == configuration.locales[0]) {
        return stringResource(id, *args)
    }

    val context = LocalContext.current
    val localizedContext = remember(context, configuration, appLocale) {
        context.createConfigurationContext(
            Configuration(configuration).apply { setLocale(appLocale) },
        )
    }
    return localizedContext.getString(id, *args)
}
