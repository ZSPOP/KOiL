package com.llpop.koil.ui.screen.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.ui.component.KOiLFormSheet
import com.llpop.koil.ui.component.KOiLSpace
import com.llpop.koil.ui.component.rememberSnackbar
import com.llpop.koil.ui.theme.KOiLLineHeight
import com.llpop.koil.ui.theme.KOiLType
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The diagnostic-report sheet: the whole text is shown before anything leaves the device, and the only action is
 * "copy". There is no export to a file and no upload path -- the text goes to the clipboard, and the user decides
 * where it goes from there.
 *
 * Showing the text first is the point, not a convenience: the report is the one artefact that is meant to be shared,
 * so the user must be able to read exactly what will be shared rather than trusting a promise.
 */
@Composable
internal fun SettingsDiagnosticSheet(
    show: Boolean,
    context: Context,
    text: String,
    loading: Boolean,
    failed: Boolean,
    onDismiss: () -> Unit,
) {
    if (!show) return
    val copiedText = stringResource(R.string.koil_set_diag_copied)
    val snackbar = rememberSnackbar()

    KOiLFormSheet(
        show = true,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.koil_set_diag),
        bottomAction = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(KOiLSpace.RowGap),
                modifier = Modifier.fillMaxWidth(),
            ) {
                GlassDialogButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Normal,
                ) {
                    Text(
                        text = stringResource(R.string.koil_set_diag_close),
                        style = MiuixTheme.textStyles.button,
                    )
                }
                GlassDialogButton(
                    onClick = {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        // Only claim success when the text actually reached the clipboard
                        if (clipboard != null) {
                            clipboard.setPrimaryClip(
                                ClipData.newPlainText(context.getString(R.string.koil_set_diag), text),
                            )
                            snackbar(copiedText)
                        }
                    },
                    modifier = Modifier.weight(1f),
                    // Loading counts as "nothing to copy yet": otherwise the sheet still holds the previous report and the
                    // button would copy that while the screen says it is collecting
                    enabled = !loading && !failed && text.isNotBlank(),
                    // Primary = the action this sheet exists for; "close" stays neutral so the eye lands on "copy"
                    role = GlassDialogButtonRole.Primary,
                ) {
                    Text(
                        text = stringResource(R.string.koil_set_diag_copy),
                        style = MiuixTheme.textStyles.button,
                    )
                }
            }
        },
    ) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(
                text = stringResource(R.string.koil_set_diag_hint),
                fontSize = KOiLType.BodySmall,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
            Spacer(Modifier.height(8.dp))
            if (failed) {
                // Nothing was collected, so there is nothing to preview and nothing to copy: say so rather than
                // showing an empty box the user would read as "the app has no data"
                Text(
                    text = stringResource(R.string.koil_set_diag_failed),
                    fontSize = KOiLType.BodySmall,
                    color = MiuixTheme.colorScheme.error,
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        // Monospace so the column alignment survives a paste into a chat; the report is read line by line
                        text = if (loading) stringResource(R.string.koil_set_diag_loading) else text,
                        fontSize = KOiLType.CaptionLarge,
                        lineHeight = KOiLLineHeight.LineFourteen,
                        fontFamily = FontFamily.Monospace,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                }
            }
        }
    }
}
