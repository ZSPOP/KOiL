package com.llpop.koil.ui.screen.settings

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.data.oil.EiaProbe
import com.llpop.koil.ui.component.CardItem
import com.llpop.koil.ui.component.groupedCardItems
import com.llpop.koil.ui.screen.EiaStatusBadge
import com.llpop.koil.ui.screen.PriceDbAutoUpdateRow
import com.llpop.koil.ui.screen.PriceDbRowsSection
import com.llpop.koil.ui.screen.SettingRow
import com.llpop.koil.ui.screen.eiaRowStatusOf
import top.yukonga.miuix.kmp.basic.SmallTitle

/**
 * The "price database" group: the maintenance rows of an already-collected library, not the data card.
 *
 * The data card (price / progress / coverage / update now) moved up to the home page; what is left here is
 * "how to maintain this library" — diagnostics, the EIA source, and auto-update. The whole group hangs on
 * [PriceDbStatus.statsLoaded]: the title is gated too, or the screen shows "a title while the card is not there".
 */
internal fun LazyListScope.priceDbSection(
    viewModel: SettingsViewModel,
    uiState: SettingsUiState,
    status: SettingsViewModel.PriceDbStatus,
    eiaKey: String,
    eiaEnabled: Boolean,
    eiaProbe: EiaProbe?,
    eiaLoaded: Boolean,
    eiaDialogOpen: Boolean,
    onOpenEiaDialog: () -> Unit,
    onOpenDiagnostics: () -> Unit,
) {
    if (!status.statsLoaded) return
    item { SmallTitle(text = stringResource(R.string.koil_set_section_price_db)) }
    groupedCardItems(
        keyPrefix = "settings_source_rows",
        outerBottomPadding = 12.dp,
        items = buildList {
            add(CardItem("rows") { PriceDbRowsSection(viewModel, uiState, onOpenDiagnostics) })
            if (eiaLoaded) {
                add(CardItem("eia") {
                    SettingRow(
                        title = stringResource(R.string.koil_set_eia_key_title),
                        subtitle = stringResource(R.string.koil_set_eia_key_sub),
                        value = "",
                        onClick = onOpenEiaDialog,
                        holdDownState = eiaDialogOpen,
                        // Same capsule + chevron as the cloud-config row: the switch moved into the dialog,
                        // so what is left here is "what is the state" and "there is more behind this".
                        endContent = {
                            EiaStatusBadge(
                                status = eiaRowStatusOf(
                                    enabled = eiaEnabled,
                                    keySet = eiaKey.isNotBlank(),
                                    probe = eiaProbe,
                                ),
                            )
                        },
                    )
                })
            }
            // Auto update last: with API (EIA) now a link row, the two arrow rows sit next to each other
            // and the only switch sits at the end of the card instead of splitting them.
            add(CardItem("auto") { PriceDbAutoUpdateRow(viewModel, uiState) })
            // The card face no longer pins the "sync source: ..." raw snapshot string: that string is a Chinese key
            // hard-concatenated in code, unreadable and unlocalizable on the traditional Chinese / English UI; the
            // same information is already split per source with badges on the "diagnostics & sync" page.
        },
    )
}
