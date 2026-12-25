package com.llpop.koil.ui.screen.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.ui.component.KOiLGlassDialog
import com.llpop.koil.ui.component.LocalPageBackdrop
import com.llpop.koil.ui.theme.KOiLLineHeight
import com.llpop.koil.ui.theme.KOiLType
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme

/**
 * The terms / privacy sheet: one body of text plus a close button.
 *
 * The about page has only one native Scaffold and no page-level backdrop scope, so the backdrop
 * recorded on this page is supplied explicitly here, only then does the dialog get glass.
 */
@Composable
internal fun AboutLegalSheet(
    sheet: String,
    onDismiss: () -> Unit,
    overlayBackdrop: Backdrop?,
    backdrop: Backdrop,
) {
    CompositionLocalProvider(LocalPageBackdrop provides (overlayBackdrop ?: backdrop)) {
        val titleRes = if (sheet == "terms") R.string.koil_set_about_terms
        else R.string.koil_set_about_privacy
        val bodyRes = if (sheet == "terms") R.string.koil_set_about_terms_body
        else R.string.koil_set_about_privacy_body
        KOiLGlassDialog(
            show = true,
            onDismissRequest = onDismiss,
            scrollable = true,
            title = stringResource(titleRes),
        ) {
            Column {
                Text(
                    text = stringResource(bodyRes),
                    fontSize = KOiLType.BodySmall,
                    lineHeight = KOiLLineHeight.LineNineteen,
                    color = colorScheme.onBackgroundVariant,
                )
                Spacer(Modifier.height(14.dp))
                GlassDialogButton(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    role = GlassDialogButtonRole.Normal,
                ) {
                    Text(
                        text = stringResource(R.string.koil_common_close),
                        style = MiuixTheme.textStyles.button,
                    )
                }
            }
        }
    }
}
