package com.llpop.koil.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.data.oil.PriceDbOutcome
import com.llpop.koil.ui.component.KOiLGlassCapsule
import top.yukonga.miuix.kmp.preference.ArrowPreference
import com.llpop.koil.ui.screen.settings.SettingsUiState
import com.llpop.koil.ui.screen.settings.formatCheckedText
import com.llpop.koil.ui.screen.settings.SettingsViewModel
import com.llpop.koil.ui.theme.KOiLColors
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.SinkFeedback
import top.yukonga.miuix.kmp.utils.pressable
import java.util.Locale
import com.llpop.koil.ui.theme.KOiLType
import androidx.compose.runtime.getValue

/**
 * The lower half of the "oil price library" row as its own card: the diagnostics entry + automatic update.
 *
 * Kept apart from the data card because the two differ in nature: above is "the data in the library", here is "how to maintain it";
 * squeezed into one card, scrolling to the bottom would read the grid, buttons and switch as one layer of information.
 */
@Composable
internal fun PriceDbRowsSection(
    viewModel: SettingsViewModel,
    uiState: SettingsUiState,
    onOpenDiagnostics: () -> Unit,
) {
    val priceDbStatus by viewModel.priceDbStatus.collectAsStateWithLifecycle()
    // The diagnostics entry's subtitle: when there is a check time, state it plainly (this page is the sync health report);
    // only when it has never been checked (0) fall back to the "what is inside" sentence, never a fake 1970 time.
    //
    // The label follows the result: when the source lags and the check was skipped, lastCheckedAt is still written (the Syncer's receipt is success=true),
    // the time is right and the "last checked" claim is wrong — that run verified nothing. So it becomes "check skipped · time";
    // both labels are equally long, so the width differs by one middle dot and the row height never wraps because of wording.
    // The label changes only when the library has an effective date: otherwise the status line may read "not verified" and the two sentences together say "checked yet not checked".
    val diagCheckedAt = formatCheckedText(priceDbStatus.lastCheckedAt)
    val dbHasEffectiveDate = priceDbStatus.adjustWindowEffectiveDate ?: priceDbStatus.adjustWindowDate
    val diagCheckSkipped = priceDbStatus.lastOutcome is PriceDbOutcome.SourceLagging &&
        !dbHasEffectiveDate.isNullOrBlank()
    val diagSummary = if (diagCheckedAt != null) {
        stringResource(
            if (diagCheckSkipped) R.string.koil_pdb_diag_entry_checked_skipped
            else R.string.koil_pdb_diag_entry_checked,
            diagCheckedAt,
        )
    } else {
        stringResource(R.string.koil_pdb_diag_entry_sub)
    }
    ArrowPreference(
        title = stringResource(R.string.koil_pdb_diag_entry),
        summary = diagSummary,
        onClick = onOpenDiagnostics,
        endActions = {
            // The library version moves from the former title row to the right of this row: the title row is gone entirely,
            // and the version is one statement of "how new this library is", better off following the diagnostics entry than taking a row of its own.
            if (priceDbStatus.versionLabel != "V——") {
                KOiLGlassCapsule(
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = priceDbStatus.versionLabel,
                        fontSize = KOiLType.CaptionLarge,
                        fontWeight = FontWeight.Medium,
                        color = KOiLColors.Primary,
                    )
                }
            }
        },
    )
}

/**
 * The auto-update switch, pulled out of the diagnostics row so it can sit at the end of the card:
 * with API (EIA) turned into a link row, two arrow rows now sit next to each other and this switch no longer
 * splits them. The card reads Price DB details -> API (EIA) -> Auto update.
 *
 * Same SettingSwitchRow as the price-change reminder / home current-month spend: the official row body decides
 * row height, title size, subtitle colour and press highlight.
 */
@Composable
internal fun PriceDbAutoUpdateRow(
    viewModel: SettingsViewModel,
    uiState: SettingsUiState,
) {
    // The subtitle states only the mechanism (one round every 8 hours, the same value as the syncer's periodic job);
    // "when it was last checked" is already carried by the diagnostics entry above, not repeated here.
    val autoOn = uiState.priceDbAutoUpdate
    SettingSwitchRow(
        title = stringResource(R.string.koil_pdb_auto_short),
        subtitle = stringResource(
            if (autoOn) R.string.koil_pdb_auto_sub_on else R.string.koil_pdb_auto_sub_off,
        ),
        checked = autoOn,
        onCheckedChange = viewModel::setPriceDbAutoUpdate,
    )
}

/**
 * The capsules in the right column of the main-plus-secondary grid: one metric per row (icon + name + value on the right).
 * The height takes no fixed value and is split evenly by the outer Column's weight, so the three are always equal — the grid's total height is still decided by the main block's three rows,
 * and this round only unifies the corners without adding height to the grid.
 */
@Composable
internal fun StatPillItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: Int,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    // The tappable one (record): the same press as the main block — Sink sink-in + no system ripple,
    // otherwise a rectangular ripple flashes inside the rounding. pressable comes before clip, so the press stays rounded.
    val pillInteraction = remember { MutableInteractionSource() }
    val pillPressFeedback = remember { SinkFeedback() }
    Row(
        modifier = modifier
            .then(
                if (onClick != null) {
                    Modifier.pressable(
                        interactionSource = pillInteraction,
                        indication = pillPressFeedback,
                        delay = null,
                    )
                } else {
                    Modifier
                },
            )
            .clip(RoundedCornerShape(14.dp))
            .background(MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.08f))
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = pillInteraction,
                        indication = null,
                        onClickLabel = stringResource(R.string.koil_pdb_records),
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = KOiLColors.Primary,
            modifier = Modifier.size(13.dp),
        )
        // As the main block's row: the icon box still has slack and 7dp reads like 10dp, so it is pulled to 4dp.
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            fontSize = KOiLType.BodySmall,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = countText(value),
            fontSize = KOiLType.Title,
            fontWeight = FontWeight.SemiBold,
            color = MiuixTheme.colorScheme.onBackground,
        )
    }
}

/**
 * The record row's value string: abbreviated past ten thousand.
 *
 * The usable width inside the cell is only about 48dp (a 16sp semi-bold digit is ~9.3dp wide + icon 13 / gap 7 + the two-character label 24),
 * and four digits is the limit of the current geometry. The count grows with period × province × grade together (2852 = 31×4×23,
 * plus a fixed 124 per period) and passes ten thousand within two years, so it cannot wait to overflow before being fixed:
 * below ten thousand it shows exactly as before, above it the abbreviated ten-thousand form (1.0 / 12), keeping the character count constant so neither cell width nor row height moves.
 */
@Composable
private fun countText(value: Int): String {
    if (value < 10_000) return value.toString()
    val wrapper = stringResource(R.string.koil_pdb_count_wan)
    // Below a hundred thousand keep one decimal (1.2), above it round (12) — one more digit would hit the right padding.
    // The decimal is computed before choosing the tier: "%.1f" of 99,500..99,999 is "10.0" itself,
    // while a full hundred thousand writes "10", and one number in two forms ("10.0" / "10") would look like two magnitudes.
    // This tier therefore rounds to whole ten thousands, matching the hundred-thousand-plus form.
    val oneDecimal = String.format(Locale.US, "%.1f", value / 10_000.0)
    val body = when {
        oneDecimal == "10.0" -> "10"
        value < 100_000 -> oneDecimal
        else -> (value / 10_000).toString()
    }
    return String.format(Locale.US, wrapper, body)
}

/**
 * The "year net change" dialog's content (opened by tapping the grid's main block): a centred conclusion on top, an inset divider in the middle,
 * and three equally split cells below for the counts of raised / lowered / unchanged.
 *
 * Every number comes from [PriceDbStatus]'s mainYear* fields, on the same basis as the "price change detail" page (default province 92#,
 * the same pure function), so the two agree digit for digit and nothing is recounted here.
 */
