package com.llpop.koil.ui.screen

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.llpop.koil.R
import androidx.compose.ui.res.stringResource
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.ui.component.GlassDialogTextButton
import com.llpop.koil.ui.component.KOiLGlassDialog
import com.llpop.koil.ui.component.KOiLNoWhitespaceInput
import com.llpop.koil.ui.component.KOiLPasswordMask
import com.llpop.koil.ui.component.icons.KOiLIcons
import com.llpop.koil.ui.screen.settings.SettingsViewModel
import com.llpop.koil.ui.theme.KOiLColors
import com.llpop.koil.ui.theme.KOiLLineHeight
import com.llpop.koil.ui.theme.KOiLType
import org.koin.androidx.compose.koinViewModel
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * EIA configuration dialog, opened by the "API (EIA)" row.
 *
 * The source switch lives in here instead of on the row because the row now carries a status capsule + chevron, the same
 * shape as the cloud-config row. Two switches stacked in one card read as two unrelated toggles; a row that opens a
 * dialog reads as "there is a thing behind this", which is what a key + a connectivity verdict actually is.
 */
@Composable
internal fun EiaConfigDialog(onDismiss: () -> Unit) {
    val viewModel: SettingsViewModel = koinViewModel()
    val storedKey by viewModel.eiaApiKey.collectAsStateWithLifecycle()
    val enabled by viewModel.eiaEnabled.collectAsStateWithLifecycle()
    val probe by viewModel.eiaProbe.collectAsStateWithLifecycle()
    val lastSuccess by viewModel.eiaLastSuccess.collectAsStateWithLifecycle()
    val testing by viewModel.eiaTesting.collectAsStateWithLifecycle()
    val testResult by viewModel.eiaTestResult.collectAsStateWithLifecycle()
    val loaded by viewModel.eiaLoaded.collectAsStateWithLifecycle()

    var showKey by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { viewModel.clearEiaTestResult() }

    // Nothing is drawn until the stored key has landed. The field starts from whatever is stored, so building it on a
    // placeholder would make what the user sees depend on whether the settings read finished first - and the previous
    // answer to that was an effect that patched the field afterwards, which could land on top of a half-typed key.
    // The row that opens this dialog is gated on the same flag, so in practice the value is already here.
    if (!loaded) return

    // The draft is written to storage only by "save and test": typing must not persist a half-typed key that the next
    // forecast refresh would use. Nothing writes this field from outside after it is created.
    val keyState = rememberTextFieldState(storedKey)

    val draftKey = keyState.text.toString()
    val status = eiaRowStatusOf(enabled = enabled, keySet = draftKey.isNotBlank(), probe = probe)

    KOiLGlassDialog(
        show = true,
        onDismissRequest = onDismiss,
        // Zero inset: the panel's own padding is drawn here so the whole visible panel is the content area
        insideMargin = DpSize(0.dp, 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
        ) {
            Spacer(Modifier.height(24.dp))
            Text(
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                text = stringResource(R.string.koil_set_eia_key_title),
                fontSize = MiuixTheme.textStyles.title4.fontSize,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                color = MiuixTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(14.dp))

            // —— Source switch. The subtitle carries the live state instead of a second paragraph below:
            // with the switch off it says what is used instead, and with it on it says how far the data runs —
            // which is the first thing anyone opening this dialog wants to know.
            val subtitle = when {
                !enabled -> stringResource(R.string.koil_set_eia_sub_tencent)
                probe?.dataDate != null && probe?.sampleDays != null -> stringResource(
                    R.string.koil_set_eia_stat_data,
                    shortDate(probe?.dataDate.orEmpty()),
                    // Passed as text on purpose: a %d here makes lint demand a plural form for a phrase that
                    // reads identically at 1 and 3 in both Chinese locales.
                    (probe?.sampleDays ?: 0).toString(),
                )
                probe?.dataDate != null -> stringResource(
                    R.string.koil_set_eia_stat_data_only,
                    shortDate(probe?.dataDate.orEmpty()),
                )
                else -> stringResource(R.string.koil_set_eia_stat_data_none)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.koil_set_eia_enable),
                        fontSize = KOiLType.BodyLarge,
                        // Medium matches the weight the settings list uses for a switch row's title, so the dialog and
                        // the page behind it read as one set of controls rather than two
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.onBackground,
                    )
                    Text(
                        modifier = Modifier.padding(top = 2.dp),
                        text = subtitle,
                        // BodySmall rather than CaptionLarge: the subtitle carries a live state (data as-of day, sample
                        // count) that has to be legible, not a footnote. The colour is the one every settings row already uses
                        // for its subtitle (onSurfaceVariantSummary) - onBackgroundVariant is a darker tone, so matching the
                        // size alone still left this line reading as a different kind of text from the rows behind the dialog.
                        fontSize = KOiLType.BodySmall,
                        lineHeight = KOiLLineHeight.LineFourteen,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                Spacer(Modifier.size(12.dp))
                Switch(checked = enabled, onCheckedChange = viewModel::setEiaEnabled)
            }
            Spacer(Modifier.height(14.dp))

            // —— Key + status word. The key is meaningless while the source is off, so the whole block fades with it ——
            Column(modifier = Modifier.alphaIf(!enabled)) {
                GlassTextField(
                    state = keyState,
                    modifier = Modifier.fillMaxWidth(),
                    lineLimits = TextFieldLineLimits.SingleLine,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Done,
                    ),
                    enabled = enabled,
                    // Enter drops the keyboard only: writing belongs to "save and test" alone
                    inputTransformation = KOiLNoWhitespaceInput { },
                    outputTransformation = if (showKey) null else KOiLPasswordMask,
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }, enabled = enabled) {
                            Icon(
                                imageVector = if (showKey) KOiLIcons.Hide else KOiLIcons.Show,
                                contentDescription = stringResource(
                                    if (showKey) R.string.koil_a11y_hide_secret else R.string.koil_a11y_show_secret,
                                ),
                                tint = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.6f),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    },
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        modifier = Modifier.weight(1f),
                        text = when {
                            draftKey.isBlank() -> stringResource(R.string.koil_set_eia_key_unset)
                            draftKey == AppSettings.DEFAULT_EIA_API_KEY -> stringResource(R.string.koil_set_eia_key_builtin)
                            else -> stringResource(R.string.koil_set_eia_key_custom)
                        },
                        fontSize = KOiLType.CaptionLarge,
                        lineHeight = KOiLLineHeight.LineFourteen,
                        color = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.8f),
                    )
                    Spacer(Modifier.size(8.dp))
                    EiaStatusBadge(status)
                }
            }

            Spacer(Modifier.height(10.dp))
            // The test verdict rides on the "last success" line rather than taking a row of its own: a separate line
            // would repeat the capsule's verdict one inch below it, and a dialog that grows a line every time you press
            // a button jumps while you are looking at it.
            val resultText = when (testResult) {
                "ok" -> stringResource(R.string.koil_set_eia_result_ok)
                "rejected" -> stringResource(R.string.koil_set_eia_result_rejected)
                "failed" -> stringResource(R.string.koil_set_eia_result_failed)
                "nokey" -> stringResource(R.string.koil_set_eia_result_nokey)
                else -> null
            }
            Column(modifier = Modifier.alphaIf(!enabled)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = lastSuccess?.let {
                            stringResource(R.string.koil_set_eia_stat_success, shortDateTime(it.atMillis))
                        } ?: stringResource(R.string.koil_set_eia_stat_never),
                        fontSize = KOiLType.CaptionLarge,
                        lineHeight = KOiLLineHeight.LineFourteen,
                        color = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.8f),
                    )
                    if (resultText != null) {
                        Text(
                            text = " · $resultText",
                            fontSize = KOiLType.CaptionLarge,
                            lineHeight = KOiLLineHeight.LineFourteen,
                            color = if (testResult == "ok") KOiLColors.Primary else KOiLColors.Warning,
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                GlassDialogTextButton(
                    text = stringResource(R.string.koil_common_close),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.size(12.dp))
                GlassDialogTextButton(
                    text = if (testing) stringResource(R.string.koil_set_eia_testing)
                    else stringResource(R.string.koil_set_eia_test),
                    onClick = {
                        viewModel.setEiaEnabled(enabled)
                        viewModel.saveAndTestEia(keyState.text.toString())
                    },
                    modifier = Modifier.weight(1f),
                    enabled = !testing && enabled,
                    role = top.yukonga.miuix.kmp.glass.GlassDialogButtonRole.Primary,
                )
            }
        }
    }
}

/** Fades a block while the source is off, instead of hiding it: the key and the last result stay readable, just not actionable. */
private fun Modifier.alphaIf(faded: Boolean): Modifier =
    this.graphicsLayer { alpha = if (faded) 0.45f else 1f }

/** `1998-12-15` → `12-15`: the year is noise on a row that already says "data through". */
private fun shortDate(iso: String): String = if (iso.length >= 10) iso.substring(5) else iso

private val PROBE_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

private fun shortDateTime(millis: Long): String =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(PROBE_TIME_FORMAT)
