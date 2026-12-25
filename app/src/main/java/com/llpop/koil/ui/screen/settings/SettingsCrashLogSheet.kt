package com.llpop.koil.ui.screen.settings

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.ui.component.KOiLFormSheet
import com.llpop.koil.ui.component.KOiLSpace
import com.llpop.koil.ui.component.icons.KOiLIcons
import com.llpop.koil.ui.component.rememberSnackbar
import com.llpop.koil.ui.theme.KOiLLineHeight
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.util.CrashReporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.SnackbarDuration
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The crash-log sheet: one crash at a time (new -> old), paging inside the page, the body scrolling on its own
 * so the action bar stays pinned at the bottom and "clear / export" is reachable without scrolling through
 * the whole stack.
 *
 * [entries] arrives already loaded by the page: the load is keyed on the dialog flag there, so this sheet stays
 * a pure renderer and its paging index resets whenever a new list lands.
 */
@Composable
internal fun SettingsCrashLogSheet(
    show: Boolean,
    context: Context,
    logText: String,
    entries: List<String>,
    onDismiss: () -> Unit,
    onCleared: () -> Unit,
) {
    if (!show) return
    var index by remember(entries) { mutableIntStateOf(0) }
    val clearedText = stringResource(R.string.koil_set_crash_cleared)
    val exportOkText = stringResource(R.string.koil_set_crash_export_ok)
    val exportFailText = stringResource(R.string.koil_set_crash_export_fail)
    val scope = rememberCoroutineScope()
    // Crash-log action results go through the global Snackbar
    // Clearing is a one-line confirmation (4s); exporting carries a file path worth reading (10s, with the x)
    val snackbar = rememberSnackbar()
    val snackbarLong = rememberSnackbar(
        duration = SnackbarDuration.Long,
        withDismissAction = true,
    )

    KOiLFormSheet(
        show = true,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.koil_set_crash_log),
        bottomAction = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(KOiLSpace.RowGap),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (logText.isNotBlank()) {
                    GlassDialogButton(
                        onClick = {
                            scope.launch {
                                CrashReporter.clear(context)
                                onCleared()
                                snackbar(clearedText)
                            }
                        },
                        modifier = Modifier.weight(1f),
                        role = GlassDialogButtonRole.Normal,
                    ) {
                        Text(
                            text = stringResource(R.string.koil_set_crash_clear),
                            style = MiuixTheme.textStyles.button,
                        )
                    }
                }
                GlassDialogButton(
                    onClick = {
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { CrashReporter.exportToDownloads(context) }
                            snackbarLong(if (ok) exportOkText else exportFailText)
                        }
                    },
                    modifier = Modifier.weight(1f),
                    enabled = logText.isNotBlank(),
                    role = GlassDialogButtonRole.Normal,
                ) {
                    Text(
                        text = stringResource(R.string.koil_set_crash_export),
                        style = MiuixTheme.textStyles.button,
                    )
                }
            }
        },
    ) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            if (logText.isBlank() || entries.isEmpty()) {
                Text(
                    text = stringResource(R.string.koil_set_crash_none),
                    fontSize = KOiLType.Body,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
            } else {
                val current = entries.getOrNull(index.coerceIn(0, entries.lastIndex)) ?: logText
                val entryScroll = rememberScrollState()
                LaunchedEffect(index) { entryScroll.scrollTo(0) }
                Text(
                    // plurals can only use pluralStringResource: stringResource only accepts R.string,
                    // passing R.plurals is a direct lint Error (ResourceType)
                    text = pluralStringResource(
                        R.plurals.koil_set_crash_count,
                        entries.size,
                        entries.size,
                    ),
                    fontSize = KOiLType.BodySmall,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp)
                        .verticalScroll(entryScroll),
                ) {
                    Text(
                        text = current,
                        fontSize = KOiLType.CaptionLarge,
                        lineHeight = KOiLLineHeight.LineFourteen,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                }
                // The paging row: < older . x / y . newer > (the list runs new -> old, the left arrow points older)
                if (entries.size > 1) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        IconButton(
                            onClick = { index = (index + 1).coerceAtMost(entries.lastIndex) },
                            enabled = index < entries.lastIndex,
                        ) {
                            Icon(
                                imageVector = KOiLIcons.ChevronBack,
                                contentDescription = stringResource(R.string.koil_set_crash_older),
                                tint = MiuixTheme.colorScheme.onSurface,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Text(
                            text = stringResource(
                                R.string.koil_set_crash_position,
                                index + 1,
                                entries.size,
                            ),
                            fontSize = KOiLType.BodySmall,
                            color = MiuixTheme.colorScheme.onBackgroundVariant,
                            modifier = Modifier.padding(horizontal = 12.dp),
                        )
                        IconButton(
                            onClick = { index = (index - 1).coerceAtLeast(0) },
                            enabled = index > 0,
                        ) {
                            Icon(
                                imageVector = KOiLIcons.ChevronForward,
                                contentDescription = stringResource(R.string.koil_set_crash_newer),
                                tint = MiuixTheme.colorScheme.onSurface,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
