package com.llpop.koil.ui.screen.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.ui.component.CardItem
import com.llpop.koil.ui.component.groupedCardItems
import com.llpop.koil.ui.screen.SettingRow
import com.llpop.koil.ui.screen.SettingSwitchRow
import com.llpop.koil.ui.screen.SyncPanelBody
import com.llpop.koil.ui.screen.SyncStatusBadge
import com.llpop.koil.ui.screen.syncPanelSubtitle
import top.yukonga.miuix.kmp.basic.SmallTitle

/**
 * The "data and sync" group: export entry, cloud config, the cloud-sync master switch and its panel.
 *
 * The rows pair up as "fuel records / full backup / price history" in three groups; ungrouped, the six rows
 * look identical and the user must read every subtitle to know which pair goes together.
 *
 * [syncEnabled] drives the panel: it is exposed only while the switch is on, because with two buttons bound to
 * fail plus a red line when unconfigured it only scares people.
 */
internal fun LazyListScope.dataSyncSection(
    sync: SyncUiState,
    dataIoDialogOpen: Boolean,
    webDavDialogOpen: Boolean,
    onOpenDataIo: () -> Unit,
    onOpenWebDav: () -> Unit,
    onToggleSync: (Boolean) -> Unit,
    onTestAndEnable: () -> Unit,
) {
    item {
        SmallTitle(
            text = stringResource(R.string.koil_set_section_data),
            insideMargin = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        )
    }
    groupedCardItems(
        keyPrefix = "settings_data",
        outerBottomPadding = 12.dp,
        items = buildList {
            add(CardItem("dataIo") {
                SettingRow(
                    title = stringResource(R.string.koil_set_data_io_title),
                    subtitle = stringResource(R.string.koil_set_data_io_sub),
                    value = "",
                    onClick = onOpenDataIo,
                    holdDownState = dataIoDialogOpen,
                )
            })
            add(CardItem("webDav") {
                SettingRow(
                    title = stringResource(R.string.koil_sync_cloud_config_title),
                    subtitle = stringResource(R.string.koil_sync_cloud_config_sub),
                    value = "",
                    onClick = onOpenWebDav,
                    holdDownState = webDavDialogOpen,
                    // The status badge always shows on this row: grey when unconfigured, blue when usable.
                    // Not rendered before the config has been read back from storage, otherwise the first frame
                    // flashes "not configured"
                    endContent = if (sync.loaded) ({
                        SyncStatusBadge(healthy = sync.verified, configured = sync.configured)
                    }) else null,
                )
            })
            if (sync.loaded) {
                add(CardItem("syncSwitch") {
                    SettingSwitchRow(
                        title = stringResource(R.string.koil_sync_switch),
                        subtitle = syncSwitchSubtitle(sync),
                        checked = sync.enabled,
                        onCheckedChange = { on ->
                            // No longer passing the default value down as a draft: the effective config is backed by
                            // SyncConfig in the data layer, the default value is never written to disk. The switch only
                            // handles "on / off + trigger one sync".
                            //
                            // Turning it on while unconfigured = the switch lights up and nothing happens (the silence
                            // the old version was most criticized for): the switch is a controlled component
                            // (checked = sync.enabled), so not calling here just bounces back.
                            // The off direction is always allowed — including when "turned on but the password will
                            // not decrypt", so the user can turn it off.
                            when {
                                // the off direction is always allowed
                                !on -> onToggleSync(false)
                                // Never configured: treat this tap as "go configure"
                                !sync.configured -> onOpenWebDav()
                                // Configured: always test before turning on, even when this configuration was verified
                                // before. The switch is a remembered state; a "verified" marker only says it worked
                                // once, and after the credentials change on the server side the switch would light up
                                // while every push fails silently. One PROPFIND per turn-on is cheap, and it makes
                                // "lit" mean "reachable right now".
                                else -> onTestAndEnable()
                            }
                        },
                        trailingContent = null,
                        titleTrailing = null,
                    )
                })
            }
            if (sync.enabled) {
                add(CardItem("syncPanel") {
                    SyncPanelBody()
                })
            }
        },
    )
}

@Composable
private fun syncSwitchSubtitle(sync: SyncUiState): String {
    val showPersistentStatus = sync.enabled ||
        sync.passwordInvalid ||
        sync.lastStatus.startsWith("fail:webdav:auth_denied")
    return if (showPersistentStatus) {
        syncPanelSubtitle(sync)
    } else {
        stringResource(R.string.koil_sync_switch_sub)
    }
}
