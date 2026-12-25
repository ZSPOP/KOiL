package com.llpop.koil.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The single mount host for the on-device Compose tests (audit item A4).
 *
 * Why a host rather than a bare `setContent`: the miuix components this app is built from resolve their shape, colour
 * and popup anchors through [MiuixTheme], and anything that opens a popup or a dropdown additionally needs a root
 * [Scaffold] to attach to -- without it a panel renders no nodes at all and the failing assertion looks like a product
 * bug. Every on-device test goes through here so that "the screen did not render" can never be a harness artefact.
 *
 * Delay no assertion on the first frame: the device does real composition, layout and, for the glass surfaces, real
 * blur, all of which finish asynchronously. `rule.waitForIdle()` before asserting, or use `waitUntil { }` when waiting on
 * something that is not a composition change.
 */
internal fun ComposeContentTestRule.hostMiuix(content: @Composable () -> Unit) {
    setContent {
        MiuixTheme {
            Scaffold(modifier = Modifier.fillMaxSize()) { _ ->
                content()
            }
        }
    }
}
