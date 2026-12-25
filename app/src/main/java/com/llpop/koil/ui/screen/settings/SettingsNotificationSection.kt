package com.llpop.koil.ui.screen.settings

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.llpop.koil.R
import com.llpop.koil.data.update.UpdateChannelIssue
import com.llpop.koil.data.update.updateChannelIssue
import com.llpop.koil.ui.component.CardItem
import com.llpop.koil.ui.component.KOiLSpace
import com.llpop.koil.ui.component.groupedCardItems
import com.llpop.koil.ui.screen.SettingSwitchRow
import com.llpop.koil.ui.screen.openNotificationSettings
import com.llpop.koil.ui.theme.KOiLColors
import com.llpop.koil.ui.theme.KOiLLineHeight
import com.llpop.koil.ui.theme.KOiLType
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text

/**
 * The system notification permission and the health of the "app update" channel, resolved once per page and
 * shared by the master switch, its denial hint and the subtitle wording.
 */
internal class NotificationPermissionState(
    val granted: Boolean,
    val channelIssue: UpdateChannelIssue,
    /**
     * Writes the master switch, dealing with the permission in the same place: granted writes through,
     * not granted jumps to the system notification settings and lights the switch on the way back.
     */
    val setNotifyEnabled: (Boolean) -> Unit,
)

/**
 * Tracks the notification permission and the update channel while the settings page is visible.
 *
 * The permission is re-read on every ON_RESUME: the user may have changed it in the system settings, and the
 * switch has to follow that rather than keep the value read when the page first composed.
 *
 * [onEnable] is captured through [rememberUpdatedState] because the lifecycle observer outlives the lambda
 * instance of a single recomposition.
 */
@Composable
internal fun rememberNotificationPermissionState(
    onEnable: (Boolean) -> Unit,
): NotificationPermissionState {
    val context = LocalContext.current
    val currentOnEnable by rememberUpdatedState(onEnable)

    var granted by remember { mutableStateOf(hasNotificationPermission(context)) }
    // The user tapped the switch wanting it on but it is not granted: jump to the system notification settings
    // and wait for the return, then turn the switch on automatically in ON_RESUME
    var pendingOpen by remember { mutableStateOf(false) }
    // The "app update" channel may be turned off on the system side, or merely muted: neither pops a banner,
    // and the app's own switch cannot tell which, so the subtitle states which one it is
    var channelIssue by remember { mutableStateOf(updateChannelIssue(context)) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                granted = hasNotificationPermission(context)
                channelIssue = updateChannelIssue(context)
                // After returning from the system notification settings with the grant, turn the push switch on
                // automatically (the user just expressed the intent "I want it on")
                if (granted && pendingOpen) {
                    pendingOpen = false
                    currentOnEnable(true)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    return NotificationPermissionState(
        granted = granted,
        channelIssue = channelIssue,
        setNotifyEnabled = { on ->
            when {
                !on -> currentOnEnable(false)
                granted -> currentOnEnable(true)
                else -> {
                    // HyperOS silently rejects a runtime request after the notification permission is denied,
                    // so jump straight to the system notification settings instead of asking again
                    pendingOpen = true
                    openNotificationSettings(context)
                }
            }
        },
    )
}

private fun hasNotificationPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED

/**
 * The "message push" group: one master switch, its denial hint, and the two per-feature switches that hang off it.
 *
 * The price-adjustment reminder used to sit two sections away in "price data", so turning the reminder off
 * meant finding the right section first; it belongs under the switch that governs it.
 */
internal fun LazyListScope.notificationSection(
    uiState: SettingsUiState,
    permission: NotificationPermissionState,
    context: Context,
    onPriceAlertChange: (Boolean) -> Unit,
    onAddMonthSpendChange: (Boolean) -> Unit,
) {
    if (uiState.loaded) {
        item { SmallTitle(text = stringResource(R.string.koil_set_section_notify)) }
    }
    groupedCardItems(
        keyPrefix = "settings_notify",
        outerBottomPadding = 12.dp,
        items = buildList {
            if (!uiState.loaded) return@buildList
            // The "system notifications" master switch: the price-adjustment and new-version reminders share the
            // system notification permission, one switch governs both ends (channels stay independent, the user can
            // still turn one channel off in the system settings)
            // The same disease as blur: notifyEnabled defaults to true, so an existing user who had turned it off
            // sees an "on -> off" flash on a cold start
            add(CardItem("notify") {
                SettingSwitchRow(
                    title = stringResource(R.string.koil_set_notify),
                    subtitle = when (permission.channelIssue) {
                        UpdateChannelIssue.Disabled ->
                            stringResource(R.string.koil_set_notify_sub_channel_off)
                        UpdateChannelIssue.Quiet ->
                            stringResource(R.string.koil_set_notify_sub_channel_quiet)
                        UpdateChannelIssue.None ->
                            stringResource(R.string.koil_set_notify_sub)
                    },
                    checked = uiState.notifyEnabled && permission.granted,
                    onCheckedChange = permission.setNotifyEnabled,
                )
            })
            if (!permission.granted) {
                add(CardItem("notifyDenied") {
                    Text(
                        text = stringResource(R.string.koil_set_notify_denied),
                        fontSize = KOiLType.CaptionLarge,
                        lineHeight = KOiLLineHeight.LineFourteen,
                        color = KOiLColors.Warning,
                        modifier = Modifier
                            .padding(horizontal = KOiLSpace.CardInset)
                            .offset(y = (-3).dp)
                            .clickable { openNotificationSettings(context) },
                    )
                })
            }
            add(CardItem("priceAlert") {
                SettingSwitchRow(
                    title = stringResource(R.string.koil_set_price_alert),
                    subtitle = stringResource(R.string.koil_set_price_alert_sub),
                    checked = uiState.priceAlert,
                    onCheckedChange = onPriceAlertChange,
                )
            })
            // The show / hide switch for the entry page's "this month / last month fuel cost" two columns: the user
            // explicitly asked for it in the "message push" group, right after the price-adjustment reminder. It
            // involves neither notifications nor permissions, purely an entry-page display item, so it carries no
            // permission linkage
            add(CardItem("addMonthSpend") {
                SettingSwitchRow(
                    title = stringResource(R.string.koil_set_add_month_spend),
                    subtitle = stringResource(R.string.koil_set_add_month_spend_sub),
                    checked = uiState.addMonthSpend,
                    onCheckedChange = onAddMonthSpendChange,
                )
            })
        },
    )
}
