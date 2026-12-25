package com.llpop.koil.ui.screen

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.ui.component.KOiLHorizontalDivider
import com.llpop.koil.ui.screen.settings.SettingsViewModel.PriceDbStatus
import com.llpop.koil.ui.theme.KOiLColors
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.theme.KOiLType

/**
 * The "year net change" dialog's content (opened by tapping the grid's main block): a centred conclusion on top, an inset divider in the middle,
 * and three equally split cells below for the counts of raised / lowered / unchanged.
 *
 * Every number comes from [PriceDbStatus]'s mainYear* fields, on the same basis as the "price change detail" page (default province 92#,
 * the same pure function), so the two agree digit for digit and nothing is recounted here.
 */
@Composable
internal fun MainYearAdjustContent(status: PriceDbStatus) {
    // Net change = cumulative raised − cumulative lowered. Zero also renders as "up ¥0.00", keeping the detail page's summary card wording.
    val net = status.mainYearRise - status.mainYearFall
    val valueColor = when {
        !status.mainYearStatisticsComplete -> MiuixTheme.colorScheme.onBackgroundVariant
        net >= 0 -> KOiLColors.PriceUp
        else -> KOiLColors.PriceDown
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.koil_pdb_net_change),
                fontSize = KOiLType.CaptionLarge,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
            Spacer(Modifier.height(5.dp))
            Text(
                text = if (!status.mainYearStatisticsComplete) {
                    stringResource(R.string.koil_pdb_stats_pending)
                } else if (net >= 0) {
                    stringResource(R.string.koil_pdb_net_up, net)
                } else {
                    stringResource(R.string.koil_pdb_net_down, -net)
                },
                // The conclusion is one tier above the three cells' 16sp (KOiLType.Display = 20sp):
                // the same size would read these four blocks as an equally weighted data table, losing the "one conclusion + three details" hierarchy
                fontSize = KOiLType.Display,
                fontWeight = FontWeight.Bold,
                color = valueColor,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(15.dp))
        // The divider is the app-wide one (auto-switching to low-alpha white on sampled glass); the horizontal inset comes from the dialog's padding
        KOiLHorizontalDivider()
        Spacer(Modifier.height(15.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            YearAdjustCell(
                modifier = Modifier.weight(1f),
                label = stringResource(R.string.koil_pdb_up_count),
                value = stringResource(R.string.koil_pdb_count_times, status.mainYearUpCount),
                valueColor = KOiLColors.PriceUp,
            )
            YearAdjustCell(
                modifier = Modifier.weight(1f),
                label = stringResource(R.string.koil_pdb_down_count),
                value = stringResource(R.string.koil_pdb_count_times, status.mainYearDownCount),
                valueColor = KOiLColors.PriceDown,
            )
            YearAdjustCell(
                modifier = Modifier.weight(1f),
                label = stringResource(R.string.koil_pdb_stranded_count),
                value = stringResource(R.string.koil_pdb_count_times, status.mainYearStrandedCount),
                valueColor = MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
    }
}

/** One cell of the dialog's lower half: an 11sp label on top and a 16sp Bold value below, three cells equally weighted and centred. */
@Composable
private fun YearAdjustCell(
    modifier: Modifier = Modifier,
    label: String,
    value: String,
    valueColor: Color,
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            fontSize = KOiLType.CaptionLarge,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = value,
            fontSize = KOiLType.Title,
            fontWeight = FontWeight.Bold,
            color = valueColor,
            maxLines = 1,
        )
    }
}

/** The nth integer in the notification arguments (plurals' count must be an Int while args is List<Any>) */
