package com.llpop.koil.ui.screen.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.ui.screen.DataIoDialogItem
import com.llpop.koil.ui.component.GlassDialogTextButton
import com.llpop.koil.ui.component.KOiLFormSheet
import com.llpop.koil.ui.component.icons.KOiLIcons

/**
 * The import / export entries: CSV on top (human-readable, Excel can open it), the whole JSON package below
 * (only this app can restore it).
 *
 * Each action dismisses the sheet first and then starts its work, so the picker never opens behind a sheet
 * that is still on screen.
 */
@Composable
internal fun SettingsDataIoSheet(
    show: Boolean,
    onDismiss: () -> Unit,
    onExportCsv: () -> Unit,
    onImportRecords: () -> Unit,
    onExportBackup: () -> Unit,
    onRestore: () -> Unit,
) {
    if (!show) return
    // The same shape as the edit / back-entry card: bottom sheet, a round x at the top left, centred title,
    // row nodes still span the panel width (insideMargin 0), and the panel clips its own corners for the
    // full-width highlight.
    KOiLFormSheet(
        show = true,
        onDismissRequest = onDismiss,
        // The title matches the entry row's name, so the sheet itself says "which actions these are";
        // the content then does not repeat a big title at the top.
        title = stringResource(R.string.koil_set_data_io_title),
    ) {
        // Row padding 24/12: the horizontal 24 is the text indent while the row node still spans the panel width,
        // so the highlight is full width; the vertical 12 gives a row height that fits the 4 options on one
        // screen without them sticking together.
        val rowMargin = PaddingValues(horizontal = 24.dp, vertical = 12.dp)
        // —— CSV section: human-readable, Excel can open it ——
        DataIoDialogItem(
            insideMargin = rowMargin,
            icon = KOiLIcons.Forward,
            title = stringResource(R.string.koil_set_export_records),
            onClick = {
                onDismiss()
                onExportCsv()
            },
        )
        DataIoDialogItem(
            dividerAbove = true,
            insideMargin = rowMargin,
            icon = KOiLIcons.Import,
            title = stringResource(R.string.koil_set_import_records),
            onClick = {
                onDismiss()
                onImportRecords()
            },
        )

        // —— JSON section: the whole package, only this app can restore it ——
        DataIoDialogItem(
            dividerAbove = true,
            insideMargin = rowMargin,
            icon = KOiLIcons.Backup,
            title = stringResource(R.string.koil_set_backup),
            onClick = {
                onDismiss()
                onExportBackup()
            },
        )
        DataIoDialogItem(
            dividerAbove = true,
            insideMargin = rowMargin,
            icon = KOiLIcons.MoveFile,
            title = stringResource(R.string.koil_set_restore),
            onClick = {
                onDismiss()
                onRestore()
            },
        )
        // Cancel: horizontal 24, top 12. The sheet can also be dismissed by tapping outside, pulling down or back,
        // this is a clear exit for "I do not want to choose any".
        GlassDialogTextButton(
            text = stringResource(R.string.koil_common_cancel),
            onClick = onDismiss,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, start = 24.dp, end = 24.dp),
        )
    }
}
