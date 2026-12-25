package com.llpop.koil.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.util.LocaleManager
import java.util.Locale

/** The product of the host language override: target locale, the Configuration used, the overridden Context, the restored owner. */
internal class HostLocalization(
    val locale: Locale,
    val overrideConfig: Configuration,
    val localizedContext: Context,
    val resultRegistryOwner: ActivityResultRegistryOwner,
)

/**
 * Runtime language switching: overrides Configuration + LocalContext by the selected Language
 * so stringResource takes resources for the target locale immediately (no Activity restart).
 *
 * Under "follow system" it takes the locale from the window's current configuration rather than Locale.getDefault():
 * the former is always current when the system language changes (the manifest declares locale|layoutDirection so the Activity is not recreated),
 * while the latter depends on the framework updating the process default Locale and may lag a beat. It is also used as a remember key;
 * otherwise after a system language change, with language still SYSTEM, remember hits the old value and the UI stays in the previous language.
 */
@Composable
internal fun rememberHostLocalization(
    language: AppSettings.Language,
    baseConfig: Configuration = LocalConfiguration.current,
    baseContext: Context = LocalContext.current,
): HostLocalization {
    val systemLocales = baseConfig.locales
    val locale = remember(language, systemLocales) {
        if (language == AppSettings.Language.SYSTEM) systemLocales[0]
        else LocaleManager.resolve(language)
    }
    val overrideConfig = remember(locale, baseConfig) {
        Configuration(baseConfig).apply { setLocale(locale) }
    }
    val localizedContext = remember(overrideConfig, baseContext) {
        baseContext.createConfigurationContext(overrideConfig)
    }
    // After overriding LocalContext, activity-compose 1.9.3's
    // LocalActivityResultRegistryOwner fallback resolution (walking the LocalContext.base chain looking for
    // ActivityResultRegistryOwner) fails because createConfigurationContext's wrapper
    // chain contains no Activity, so the home location-permission launcher throws
    // No ActivityResultRegistryOwner. The owner is therefore resolved from the original baseContext and put back explicitly.
    val registryOwner = remember(baseContext) {
        var cur: Context? = baseContext
        while (cur is ContextWrapper && cur !is ActivityResultRegistryOwner) {
            cur = cur.baseContext
        }
        cur as? ActivityResultRegistryOwner
    }
    check(registryOwner != null) { "KOiL: cannot resolve ActivityResultRegistryOwner from baseContext" }
    return HostLocalization(locale, overrideConfig, localizedContext, registryOwner)
}

/**
 * Clears focus proactively when switching to another app / going to the home screen.
 * When the window regains focus the system returns it to the last focused node on the ComposeView — the home entry card's
 * input field is exactly that, so returning to the app "pops the keyboard once"; worse, the home page's
 * "keyboard visible && home field focused → formBringIntoView" side effect drags the whole page back to home through the Pager's scroll chain,
 * looking like "it jumped to home and put the cursor in the field".
 * force = true clears the focus group too, so no node is left for the system to restore.
 */
@Composable
internal fun ClearInputFocusOnWindowBlur() {
    val windowInfo = LocalWindowInfo.current
    val focusManager = LocalFocusManager.current
    LaunchedEffect(windowInfo) {
        snapshotFlow { windowInfo.isWindowFocused }
            .collect { isFocused -> if (!isFocused) focusManager.clearFocus(force = true) }
    }
}
