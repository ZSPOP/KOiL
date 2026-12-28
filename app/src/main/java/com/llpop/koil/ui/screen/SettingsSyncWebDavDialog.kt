package com.llpop.koil.ui.screen

import androidx.compose.foundation.relocation.bringIntoViewRequester
import com.llpop.koil.ui.component.rememberImeFieldScrollRequester
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.glass.GlassTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.drop
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.MutableState
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.ui.component.KOiLNoWhitespaceInput
import com.llpop.koil.ui.component.KOiLPasswordMask
import com.llpop.koil.ui.component.KOiLGlassDialog
import com.llpop.koil.ui.screen.settings.SyncViewModel
import com.llpop.koil.ui.theme.KOiLColors
import org.koin.androidx.compose.koinViewModel
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.theme.KOiLLineHeight
import com.llpop.koil.ui.component.icons.KOiLIcons
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/**
 * WebDAV configuration dialog: opened by the WebDAV row under the "export & backup" card.
 *
 * Rendered independently of the sync panel: the panel only shows when the switch is on or unconfigured, and after the switch is turned off
 * the user must still be able to change address / account / password, so the dialog must hang at page level, not inside the panel.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun WebDavConfigDialog(
    tappedOnField: MutableState<Boolean>,
    onDismiss: () -> Unit,
) {
    val syncVm: SyncViewModel = koinViewModel()
    val syncUi by syncVm.uiState.collectAsStateWithLifecycle()
    val focusManager: FocusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    // Every dialog exit drops focus and the keyboard first: a focused field keeps the cursor blinking, and an open keyboard sits over
    // the hint the result raises at the bottom of the page
    val dropKeyboard: () -> Unit = {
        focusManager.clearFocus(force = true)
        keyboard?.hide()
    }
            // The three drafts use TextFieldState (Compose's state-based text API):
            // the value-based TextField(value, onValueChange) is deprecated; only the state version has InputTransformation/OutputTransformation.
            val urlState = rememberTextFieldState(syncUi.effectiveUrl)
            val usernameState = rememberTextFieldState(syncUi.effectiveUsername)
            // The password draft = the real stored password (refilled once when it arrives asynchronously); masked while the eye is off, plain while lit.
            // When never set, prefill the built-in default password: that basis comes from SyncConfig alone, the UI no longer computes it again.
            val pwdState = rememberTextFieldState(syncUi.effectivePasswordDraft)

            // —— Enter jumps to the next field: three signals funnelled into one ——
            // 1) the IME sends ImeAction → onKeyboardAction
            // 2) a hardware / external keyboard Enter key event → onPreviewKeyEvent
            // 3) the IME submits Enter as a character (Chinese pads a space, English pads a newline) → callback when KOiLNoWhitespaceInput strips it
            // Path 3 is the most common real path on a soft keyboard, and the root cause of the earlier "Enter does nothing".
            val navGateAt = remember { mutableLongStateOf(0L) }
            val urlSubmitTick = remember { mutableIntStateOf(0) }
            val usernameSubmitTick = remember { mutableIntStateOf(0) }
            val pwdSubmitTick = remember { mutableIntStateOf(0) }

            fun navToNextField() {
                val now = System.currentTimeMillis()
                if (now - navGateAt.longValue < 350L) return // the same Enter caught by two signals jumps only once
                navGateAt.longValue = now
                focusManager.moveFocus(FocusDirection.Next)
            }

            fun submitWebDavPassword() {
                val now = System.currentTimeMillis()
                if (now - navGateAt.longValue < 350L) return
                navGateAt.longValue = now
                // Enter only closes the keyboard: writing is "save and test"'s job alone
                dropKeyboard()
            }

            LaunchedEffect(Unit) {
                snapshotFlow { urlSubmitTick.intValue }.drop(1).collect { navToNextField() }
            }
            LaunchedEffect(Unit) {
                snapshotFlow { usernameSubmitTick.intValue }.drop(1).collect { navToNextField() }
            }
            LaunchedEffect(Unit) {
                snapshotFlow { pwdSubmitTick.intValue }.drop(1).collect { submitWebDavPassword() }
            }
            // When the stored value arrives asynchronously, refill the field; skip it when identical to the current content, so the cursor being typed into is not interrupted.
            LaunchedEffect(syncUi.effectiveUrl) {
                val v = syncUi.effectiveUrl
                if (urlState.text.toString() != v) urlState.setTextAndPlaceCursorAtEnd(v)
            }
            LaunchedEffect(syncUi.effectiveUsername) {
                val v = syncUi.effectiveUsername
                if (usernameState.text.toString() != v) usernameState.setTextAndPlaceCursorAtEnd(v)
            }
            // The key is the value this effect actually reads. Keyed on syncUi.password alone it stayed put whenever the
            // derived value moved on its own: effectivePasswordDraft also depends on passwordEverSet and passwordInvalid,
            // so a change in either of those two (clearing, or a ciphertext that stops decrypting) updated the value
            // without re-running the effect, leaving the field showing the older text.
            LaunchedEffect(syncUi.effectivePasswordDraft) {
                val v = syncUi.effectivePasswordDraft
                if (pwdState.text.toString() != v) pwdState.setTextAndPlaceCursorAtEnd(v)
            }
            // A focus handle per box: Enter (IME Next) jumps explicitly to the next box instead of relying on the default focus search
            val urlFocus = remember { FocusRequester() }
            val usernameFocus = remember { FocusRequester() }
            val pwdFocus = remember { FocusRequester() }
            // A field-level scroll request per box (the app-wide basis): a whole-block request aligns the block to the viewport top —
            // on a short viewport (split screen / landscape) the three boxes exceed the viewport and tapping the first also jumps; field level moves only the distance needed.
            var urlFocused by remember { mutableStateOf(false) }
            var usernameFocused by remember { mutableStateOf(false) }
            var pwdFocused by remember { mutableStateOf(false) }
            val urlBringIntoView = rememberImeFieldScrollRequester(urlFocused)
            val usernameBringIntoView = rememberImeFieldScrollRequester(usernameFocused)
            val pwdBringIntoView = rememberImeFieldScrollRequester(pwdFocused)
            // The panel's own padding is zero and the title is drawn here instead of by the library: the library renders the title row and
            // the padding ring *outside* the content it composes, and the tap-to-clear-focus handler is attached to the content column,
            // so anything beyond it (title band, edge ring) was a dead zone. With a zero inset and a local title, the visible panel is exactly
            // the content area, and that handler covers 100% of it — the same reason taps clear focus anywhere in the edit / add forms,
            // whose sheet also runs a zero insideMargin.
            // An outside tap while a field holds the keyboard is a "get out of my way" tap, not "close the form": it drops focus and the
            // keyboard and leaves the panel open. Once nothing is focused, the same tap closes the dialog as before.
            KOiLGlassDialog(
                show = true,
                onDismissRequest = {
                    if (urlFocused || usernameFocused || pwdFocused) dropKeyboard() else onDismiss()
                },
                insideMargin = DpSize(0.dp, 0.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
                ) {
                    Spacer(Modifier.height(24.dp))
                    // The library's title row, reproduced with its exact basis (title4 size, Medium, centred, 12dp below)
                    Text(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                        text = stringResource(R.string.koil_sync_webdav_title),
                        fontSize = MiuixTheme.textStyles.title4.fontSize,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        color = MiuixTheme.colorScheme.onBackground,
                    )
                    Spacer(Modifier.height(14.dp))
                    GlassTextField(
                        state = urlState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(urlFocus)
                            .bringIntoViewRequester(urlBringIntoView)
                            // When the IME gives only a "character" and no action (some Chinese IMEs submit Enter as commit / newline),
                            // onKeyboardAction never fires, so Enter is intercepted at the key-event level here.
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown &&
                                    (event.key == Key.Enter || event.key == Key.NumPadEnter)
                                ) {
                                    navToNextField()
                                    true
                                } else {
                                    false
                                }
                            }
                            .onFocusChanged { focusState ->
                                tappedOnField.value = focusState.isFocused
                                urlFocused = focusState.isFocused
                                // No autosave on blur any more (see the password field): nothing is written until "save and test"
                            },
                        label = stringResource(R.string.koil_sync_url),
                        useLabelAsPlaceholder = true,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        inputTransformation = KOiLNoWhitespaceInput { urlSubmitTick.intValue++ },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = androidx.compose.ui.text.input.ImeAction.Next,
                        ),
                        // Enter jumps explicitly to the next box; performDefaultAction is not called to avoid clashing with the manual focus move
                        onKeyboardAction = { navToNextField() },
                    )
                    Spacer(Modifier.height(10.dp))
                    GlassTextField(
                        state = usernameState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(usernameFocus)
                            .bringIntoViewRequester(usernameBringIntoView)
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown &&
                                    (event.key == Key.Enter || event.key == Key.NumPadEnter)
                                ) {
                                    navToNextField()
                                    true
                                } else {
                                    false
                                }
                            }
                            .onFocusChanged { focusState ->
                                tappedOnField.value = focusState.isFocused
                                usernameFocused = focusState.isFocused
                            },
                        label = stringResource(R.string.koil_sync_username),
                        useLabelAsPlaceholder = true,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        inputTransformation = KOiLNoWhitespaceInput { usernameSubmitTick.intValue++ },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Ascii,
                            imeAction = androidx.compose.ui.text.input.ImeAction.Next,
                        ),
                        onKeyboardAction = { navToNextField() },
                    )
                    Spacer(Modifier.height(10.dp))
                    var showPwd by remember { mutableStateOf(false) }
                    GlassTextField(
                        state = pwdState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(pwdFocus)
                            .bringIntoViewRequester(pwdBringIntoView)
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown &&
                                    (event.key == Key.Enter || event.key == Key.NumPadEnter)
                                ) {
                                    submitWebDavPassword()
                                    true
                                } else {
                                    false
                                }
                            }
                            .onFocusChanged { focusState ->
                                tappedOnField.value = focusState.isFocused
                                pwdFocused = focusState.isFocused
                                // Blur no longer writes: editing the password and tapping outside used to persist the intermediate
                                // value silently ("deleted one character, closed the panel, and it saved itself"). Every field in this
                                // form now lands on disk only through "save and test", one single path, no surprises.
                            },
                        label = stringResource(
                            when {
                                syncUi.passwordSet -> R.string.koil_sync_app_password_set
                                // Set and then cleared = the user actively disabled it, the effective password is empty and does not fall back to the built-in default.
                                // Saying "the built-in preset password will be used" here would be a lie: the illusion that filling it in or not both connect.
                                syncUi.passwordEverSet -> R.string.koil_sync_app_password_unset
                                else -> R.string.koil_sync_app_password_unset_builtin
                            },
                        ),
                        useLabelAsPlaceholder = true,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = androidx.compose.ui.text.input.ImeAction.Done,
                        ),
                        // Done: dismiss the keyboard after persisting (performDefaultAction not called, to avoid duplicating clearFocus)
                        onKeyboardAction = { submitWebDavPassword() },
                        // Masking is handled by OutputTransformation (the state version has no visualTransformation parameter)
                        outputTransformation = if (showPwd) null else KOiLPasswordMask,
                        // As the two boxes above: the Enter recognition right after inputTransformation
                        inputTransformation = KOiLNoWhitespaceInput { pwdSubmitTick.intValue++ },
                        trailingIcon = {
                            IconButton(onClick = { showPwd = !showPwd }) {
                                Icon(
                                    imageVector = if (showPwd) KOiLIcons.Hide else KOiLIcons.Show,
                                    // The screen-reader label switches with the state: reads "hide password" when plain, "show password" when masked
                                    contentDescription = stringResource(
                                        if (showPwd) R.string.koil_a11y_hide_secret else R.string.koil_a11y_show_secret,
                                    ),
                                    tint = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.6f),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        },
                    )
                    // Password status row + plain storage / invalidation warning
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val passwordWarn = syncUi.passwordInvalid || (syncUi.passwordSet && !syncUi.passwordEncrypted)
                        Text(
                            text = when {
                                // "No stored password" is not the same as "no password": on a fresh install the built-in default is in
                                // effect and connects fine, so saying "not set" next to "connected" contradicted itself. Only the state the
                                // user created themselves (set, then cleared = deliberately no password) reads as "not set".
                                !syncUi.passwordSet && syncUi.passwordEverSet ->
                                    stringResource(R.string.koil_sync_app_password_unset)
                                !syncUi.passwordSet ->
                                    stringResource(R.string.koil_sync_app_password_unset_builtin)
                                syncUi.passwordInvalid -> stringResource(R.string.koil_sync_password_invalid)
                                !syncUi.passwordEncrypted -> stringResource(R.string.koil_sync_password_plain_warn)
                                else -> stringResource(R.string.koil_sync_app_password_set)
                            },
                            fontSize = KOiLType.CaptionLarge,
                            lineHeight = KOiLLineHeight.LineFourteen,
                            color = if (passwordWarn && syncUi.passwordSet) KOiLColors.Warning
                            else MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.8f),
                            modifier = Modifier.weight(1f).padding(top = 4.dp),
                        )
                        // "Clear" is only a convenience: it empties the account and password boxes so they do not have to be
                        // deleted character by character. It writes nothing by itself — persisting (including "save an empty
                        // value = really clear it") belongs to "save and test", like every other edit in this form.
                        val hasText = usernameState.text.isNotEmpty() || pwdState.text.isNotEmpty()
                        if (hasText) {
                            Text(
                                text = stringResource(R.string.koil_sync_password_clear),
                                fontSize = KOiLType.CaptionLarge,
                                color = KOiLColors.Primary,
                                modifier = Modifier
                                    .padding(top = 4.dp, start = 8.dp)
                                    .clickable {
                                        usernameState.setTextAndPlaceCursorAtEnd("")
                                        pwdState.setTextAndPlaceCursorAtEnd("")
                                    },
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    // —— Save and test the connection: persist the config draft + PROPFIND verification ——
                    // No surfaceVariant 0.6 pale base: it is nearly the same as the card background and
                    // on device reads as a plain line of text; use a solid primary button (transparency lowered while busy),
                    // the same button language as "back up now" above, so the form's submit action stands up.
                    // The official button row: "test connection" left (persist config + PROPFIND verification), "close" right,
                    // both at the ordinary level, no self-drawn corners or primary base any more
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        GlassDialogButton(
                            onClick = {
                                // The result appears as a hint under the panel: drop the keyboard first so it is not sitting under the IME
                                dropKeyboard()
                                // The draft is passed verbatim (possibly empty): an empty account or password is a deliberate
                                // "cleared" and must be saved as such, instead of being skipped as "not touched this round".
                                syncVm.saveAndTest(
                                    urlState.text.toString(),
                                    usernameState.text.toString(),
                                    pwdState.text.toString(),
                                )
                            },
                            modifier = Modifier.weight(1f),
                            role = GlassDialogButtonRole.Primary,
                        ) {
                            Text(
                                text = stringResource(R.string.koil_sync_webdav_test),
                                style = MiuixTheme.textStyles.button,
                            )
                        }
                        GlassDialogButton(
                            onClick = {
                                dropKeyboard()
                                onDismiss()
                            },
                            modifier = Modifier.weight(1f),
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
