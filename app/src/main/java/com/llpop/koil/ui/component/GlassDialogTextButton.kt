package com.llpop.koil.ui.component

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonDefaults
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The single-line text button inside glass dialogs.
 *
 * The official side only offers [GlassDialogButton] (taking RowScope content), so the "cancel / confirm" buttons at the bottom of dialogs
 * would otherwise repeat `Text(style = textStyles.button)` everywhere, hence this thin layer:
 * the label is one line with ellipsis overflow, and colour and press feedback are left to [GlassDialogButton].
 */
@Composable
fun GlassDialogTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    role: GlassDialogButtonRole = GlassDialogButtonRole.Normal,
    insideMargin: PaddingValues = GlassDialogButtonDefaults.InsideMargin,
) {
    GlassDialogButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        role = role,
        insideMargin = insideMargin,
    ) {
        Text(
            text = text,
            style = MiuixTheme.textStyles.button,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
