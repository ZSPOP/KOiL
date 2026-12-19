package com.llpop.koil.ui.screen

import androidx.compose.foundation.layout.PaddingValues
import top.yukonga.miuix.kmp.basic.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.data.oil.EiaProbe
import com.llpop.koil.data.oil.EiaProbeStatus
import com.llpop.koil.ui.component.KOiLGlassCapsule
import com.llpop.koil.ui.theme.KOiLColors
import com.llpop.koil.ui.theme.KOiLType
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * What the row's capsule says, derived from the switch, the key and the last probe.
 *
 * Order matters: "turned off" outranks everything (a stale "connected" next to an off switch reads as a bug), and
 * "no key" outranks the probe (an old success would otherwise keep claiming a connection that can no longer happen).
 */
internal enum class EiaRowStatus { CONNECTED, REFUSED, TIMEOUT, UNSET, DISABLED, UNTESTED }

internal fun eiaRowStatusOf(enabled: Boolean, keySet: Boolean, probe: EiaProbe?): EiaRowStatus = when {
    !enabled -> EiaRowStatus.DISABLED
    !keySet -> EiaRowStatus.UNSET
    probe == null -> EiaRowStatus.UNTESTED
    probe.status == EiaProbeStatus.OK -> EiaRowStatus.CONNECTED
    probe.status == EiaProbeStatus.REJECTED -> EiaRowStatus.REFUSED
    else -> EiaRowStatus.TIMEOUT
}

/** Status word, shared by the row capsule and the dialog's own line so the two can never disagree. */
@Composable
internal fun eiaStatusText(status: EiaRowStatus): String = stringResource(
    when (status) {
        EiaRowStatus.CONNECTED -> R.string.koil_set_eia_status_connected
        EiaRowStatus.REFUSED -> R.string.koil_set_eia_status_refused
        EiaRowStatus.TIMEOUT -> R.string.koil_set_eia_status_timeout
        EiaRowStatus.UNSET -> R.string.koil_set_eia_status_unset
        EiaRowStatus.DISABLED -> R.string.koil_set_eia_status_disabled
        EiaRowStatus.UNTESTED -> R.string.koil_set_eia_status_untested
    },
)

/** Only a confirmed round trip gets the primary colour; everything else is neutral, with failures on the warning colour. */
@Composable
internal fun eiaStatusColor(status: EiaRowStatus): Color = when (status) {
    EiaRowStatus.CONNECTED -> KOiLColors.Primary
    EiaRowStatus.REFUSED, EiaRowStatus.TIMEOUT -> KOiLColors.Warning
    else -> MiuixTheme.colorScheme.onBackgroundVariant
}

/**
 * The row-end capsule. Same geometry as [SyncStatusBadge] on the cloud-config row: display only, no press feedback,
 * so that two adjacent rows with the same purpose look like the same control.
 */
@Composable
internal fun EiaStatusBadge(status: EiaRowStatus) {
    KOiLGlassCapsule(
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = eiaStatusText(status),
            fontSize = KOiLType.CaptionLarge,
            fontWeight = FontWeight.Medium,
            color = eiaStatusColor(status),
        )
    }
}
