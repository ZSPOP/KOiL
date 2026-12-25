package com.llpop.koil

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.data.spend.MonthSpendNotifier
import com.llpop.koil.data.update.UpdateNotifier
import com.llpop.koil.ui.MainScreen
import com.llpop.koil.util.bestEffort
import com.llpop.koil.widget.ShortcutPublisher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

class MainActivity : ComponentActivity() {

    /**
     * Set to true when the "new version" notification is opened; MainScreen consumes it and clears it.
     * A Compose state rather than reading the intent directly: when the app is already in the foreground or background the notification goes through onNewIntent,
     * and that intent does not trigger recomposition -- only a state change does.
     */
    private var openAboutRequested by mutableStateOf(false)

    /**
     * Which month (yyyy-MM) to open when the "fuel-cost report" notification is tapped; MainScreen consumes it and clears it.
     * Same reasoning as openAboutRequested above: onNewIntent does not trigger recomposition, so it must go through state.
     */
    private var openMonthRequested by mutableStateOf<String?>(null)

    /** Long-press the icon's "Log fill-up" shortcut: back to the home tab stack bottom; MainScreen consumes it and clears it */
    private var openAddRequested by mutableStateOf(false)

    /**
     * The last light/dark decision applied. Used to repaint the system bars again when the window regains focus and on onResume:
     * from Android 15 the system resets the bar appearance at those moments, and without repainting it falls back to the "follow system" default.
     */
    private var appliedDarkTheme: Boolean? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        // Global crash capture is installed in KOiLApplication.onCreate (covers crashes during startup)
        // The system SplashScreen (native from Android 12+, compatibility library below that): brand droplet + KOiL
        installSplashScreen()
        super.onCreate(savedInstanceState)
        openAboutRequested = intent?.getBooleanExtra(UpdateNotifier.EXTRA_OPEN_ABOUT, false) == true
        if (openAboutRequested) acknowledgeUpdateNotification(intent)
        openMonthRequested = intent?.getStringExtra(MonthSpendNotifier.EXTRA_OPEN_MONTH)
            ?.takeIf { it.length == 7 }
        openAddRequested = intent?.action == ACTION_ADD_RECORD
        if (intent?.getBooleanExtra(EXTRA_SHORTCUT_ADD, false) == true) ShortcutPublisher.reportUsed(this)
        // Adjustment-push notification permission (requested at runtime on API 33+; asked once at first install and remembered after a refusal,
        // so no launch repeats a request that cannot succeed -- Android 13+ does not show the dialog again after a refusal; when the user wants it on, the settings toggle leads to system notification settings)
        // POST_NOTIFICATIONS has existed since minSdk 33, so no SDK_INT check is needed
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            lifecycleScope.launch {
                val requested = GlobalContext.get().get<AppSettings>().notificationPermissionRequested.first()
                if (!requested) {
                    ActivityCompat.requestPermissions(this@MainActivity, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 100)
                }
            }
        }
        // Paint once with the system light/dark first, then override it once MainScreen has resolved the theme from settings
        applySystemBars(isSystemDark())
        setContent {
            // **Do not** build a root dispatcher yourself.
            // rememberNavigationEventDispatcherOwner(true, null) creates a NavigationEventDispatcher completely isolated from the platform back chain,
            // while activity-compose 1.12's BackHandler registers on LocalNavigationEventDispatcherOwner first, so a BackHandler in a screen never
            // receives the back event and the gesture falls through to the Activity, which finishes -- the detail page's "swipe exits the app instead of returning one level".
            // ComponentActivity itself implements NavigationEventDispatcherOwner, and
            // getNavigationEventDispatcher() returns the OnBackPressedDispatcher's event pipeline
            // (already wired to window.onBackInvokedDispatcher in onCreate), so simply hand it to the composition.
            CompositionLocalProvider(
                LocalNavigationEventDispatcherOwner provides this@MainActivity,
            ) {
                MainScreen(
                    openAboutOnLaunch = openAboutRequested,
                    onOpenAboutHandled = { openAboutRequested = false },
                    openMonthOnLaunch = openMonthRequested,
                    onOpenMonthHandled = { openMonthRequested = null },
                    openAddOnLaunch = openAddRequested,
                    onOpenAddHandled = { openAddRequested = false },
                    onDarkThemeChange = ::applySystemBars,
                )
            }
        }
    }

    /** Notification taps (FLAG_ACTIVITY_CLEAR_TOP + SINGLE_TOP reuse the same instance) come through here */
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(UpdateNotifier.EXTRA_OPEN_ABOUT, false)) {
            openAboutRequested = true
            acknowledgeUpdateNotification(intent)
        }
        if (intent.action == ACTION_ADD_RECORD) openAddRequested = true
        if (intent.getBooleanExtra(EXTRA_SHORTCUT_ADD, false)) ShortcutPublisher.reportUsed(this)
        intent.getStringExtra(MonthSpendNotifier.EXTRA_OPEN_MONTH)?.takeIf { it.length == 7 }?.let {
            openMonthRequested = it
        }
    }

    /** The user opened the "new version available" notification: mark it known so it is not chased again after 7 days */
    private fun acknowledgeUpdateNotification(intent: android.content.Intent) {
        val tag = intent.getStringExtra(UpdateNotifier.EXTRA_TAG).orEmpty()
        if (tag.isBlank()) return
        lifecycleScope.launch {
            bestEffort { GlobalContext.get().get<UpdateNotifier>().markAcknowledged(tag) }
        }
    }

    // A first-launch notification permission refusal **does not change the switch**.
    //
    // This used to call `setNotifyEnabled(false)`: one hasty "don't allow" tap wrote the switch permanently off, and later,
    // even after enabling notifications in system settings, the switch stayed off and notifyIfNeeded returned false on its first check --
    // every resend path in the chain died, which looked like "the permission is granted and still not one notification arrives".
    // The settings toggle already shows the AND of the switch and the permission (`notifyEnabled && pushPermissionGranted`),
    // so a refusal naturally shows as off and a grant as on; the user's choice does not need to be frozen.
    // Uses the onRequestPermissionsResult callback to suppress DEPRECATION
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 100) {
            // Record that it was requested either way (only one dialog at first install; a refusal turns the push switch off alongside)
            val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
            bestEffort {
                lifecycleScope.launch {
                    val settings = GlobalContext.get().get<AppSettings>()
                    settings.setNotificationPermissionRequested(true)
                    // granted only decides "the dialog has been shown" and no longer rewrites the user's switch
                    if (!granted) {
                        Log.i("KOiL", "notification permission denied; keep notifyEnabled untouched")
                    }
                }
            }
        }
    }

    private fun isSystemDark(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /**
     * System bar appearance follows the app theme, not the system:
     * the theme is a setting, and with a light system plus a dark app theme the dark bar icons computed from the system value land on a pure black page and disappear.
     * Transparent background plus explicitly set icon brightness, with the bar content drawn by the screen itself (edge-to-edge layout, insets handled per screen).
     */
    private fun applySystemBars(isDark: Boolean) {
        appliedDarkTheme = isDark
        val style = if (isDark) {
            SystemBarStyle.dark(Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        window.isNavigationBarContrastEnforced = false
        enforceSystemBarsAppearance(isDark)
        // Some devices asynchronously reset the appearance to the default after enableEdgeToEdge; drop one frame and reapply
        window.decorView.post { enforceSystemBarsAppearance(isDark) }
    }

    private fun enforceSystemBarsAppearance(isDark: Boolean) {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !isDark
            isAppearanceLightNavigationBars = !isDark
        }
    }

    override fun onResume() {
        super.onResume()
        appliedDarkTheme?.let(::applySystemBars)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) appliedDarkTheme?.let(::applySystemBars)
    }

    companion object {
        /** Keep in step with the "Log fill-up" action registered dynamically by ShortcutPublisher */
        const val ACTION_ADD_RECORD = "com.llpop.koil.action.ADD_RECORD"
        /** Set by ShortcutPublisher only: opens the same sheet as the widget, but is a launcher-shortcut launch */
        const val EXTRA_SHORTCUT_ADD = "com.llpop.koil.extra.SHORTCUT_ADD"
    }
}
