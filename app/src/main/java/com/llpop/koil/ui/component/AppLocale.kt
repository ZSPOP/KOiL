package com.llpop.koil.ui.component

import androidx.compose.runtime.staticCompositionLocalOf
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
