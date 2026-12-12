package com.llpop.koil.ui.screen

import androidx.compose.foundation.relocation.bringIntoViewRequester
import com.llpop.koil.ui.component.rememberImeFieldScrollRequester
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.text.input.KeyboardType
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
 * WebDAV 配置弹窗：卡片「匯出與備份」下方的 WebDAV 行打开。
 *
 * 独立于同步面板渲染：面板只在开关打开或未配置时露出，开关关掉之后
 * 用户仍要能改地址/账号/密码，所以弹窗必须挂在页面级，不能藏在面板里。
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
            // 三个草稿改用 TextFieldState（Compose 的 state 版文本 API）：
            // 值版 TextField(value, onValueChange) 已弃用，state 版才有 InputTransformation/OutputTransformation。
            val urlState = rememberTextFieldState(syncUi.effectiveUrl)
            val usernameState = rememberTextFieldState(syncUi.effectiveUsername)
            // 密码草稿 = 存储里的真实密码（异步到达后回填一次），眼睛关闭时掩码、点亮显示明文。
            // 没设置过时预填内置默认密码：口径统一由 SyncConfig 给，界面不再自己算一遍。
            val pwdState = rememberTextFieldState(syncUi.effectivePasswordDraft)

            // —— 回车跳下一项：三条信号统一收口 ——
            // 1) 输入法发了 ImeAction → onKeyboardAction
            // 2) 硬件/外接键盘的 Enter 键事件 → onPreviewKeyEvent
            // 3) 输入法把回车当成字符提交（中文补空格、英文补换行）→ 被 KOiLNoWhitespaceInput 抹掉时回调
            // 第 3 条是软键盘最常见的真实路径，也是此前「按回车没反应」的根因。
            val navGateAt = remember { mutableLongStateOf(0L) }
            val urlSubmitTick = remember { mutableIntStateOf(0) }
            val usernameSubmitTick = remember { mutableIntStateOf(0) }
            val pwdSubmitTick = remember { mutableIntStateOf(0) }

            fun navToNextField() {
                val now = System.currentTimeMillis()
                if (now - navGateAt.longValue < 350L) return // 同一次回车被两条信号同时捕获时只跳一次
                navGateAt.longValue = now
                focusManager.moveFocus(FocusDirection.Next)
            }

            fun submitWebDavPassword() {
                val now = System.currentTimeMillis()
                if (now - navGateAt.longValue < 350L) return
                navGateAt.longValue = now
                val v = pwdState.text.toString()
                if (v.isNotBlank() && v != syncUi.password) syncVm.setPassword(v)
                focusManager.clearFocus()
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
            // 只有用户真实输入过的密码才允许被落盘：**绝不**用默认密码兜底。
            // 否则「清空密码 → 重新打开开关 → 点立即备份」会把默认密码写回存储，
            // 用户刚做的停用被自己一次点击静默撤销。这个变量原来自己又算了一遍口径，
            // 与 SyncConfig 分裂，所以现在只判「有没有输入」。
            val effectivePwd: String? = pwdState.text.toString().takeIf { it.isNotBlank() }
            // 存储里的值异步到达时回填到输入框；与当前内容一致就不动，避免打断正在输入的光标。
            LaunchedEffect(syncUi.effectiveUrl) {
                val v = syncUi.effectiveUrl
                if (urlState.text.toString() != v) urlState.setTextAndPlaceCursorAtEnd(v)
            }
            LaunchedEffect(syncUi.effectiveUsername) {
                val v = syncUi.effectiveUsername
                if (usernameState.text.toString() != v) usernameState.setTextAndPlaceCursorAtEnd(v)
            }
            LaunchedEffect(syncUi.password) {
                val v = syncUi.effectivePasswordDraft
                if (pwdState.text.toString() != v) pwdState.setTextAndPlaceCursorAtEnd(v)
            }
            // 三个框各自的焦点句柄：回车（IME Next）显式跳到下一个框，不依赖默认的焦点查找
            val urlFocus = remember { FocusRequester() }
            val usernameFocus = remember { FocusRequester() }
            val pwdFocus = remember { FocusRequester() }
            // 三个框各自一个字段级滚动请求（全站同一口径）：整块请求会让整块对齐到可视区顶部——
            // 矮视口（分屏/横屏）下三框总高超过可视区，点第一个框也会跟着跳；字段级只动需要的距离。
            var urlFocused by remember { mutableStateOf(false) }
            var usernameFocused by remember { mutableStateOf(false) }
            var pwdFocused by remember { mutableStateOf(false) }
            val urlBringIntoView = rememberImeFieldScrollRequester(urlFocused)
            val usernameBringIntoView = rememberImeFieldScrollRequester(usernameFocused)
            val pwdBringIntoView = rememberImeFieldScrollRequester(pwdFocused)
            KOiLGlassDialog(
                show = true,
                onDismissRequest = onDismiss,
                title = stringResource(R.string.koil_sync_webdav_title),
            ) {
                // 包住三框的容器只负责间距；滚动请求由各框自己承担（见上方 requester）
                Column {
                    Spacer(Modifier.height(14.dp))
                    GlassTextField(
                        state = urlState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(urlFocus)
                            .bringIntoViewRequester(urlBringIntoView)
                            // IME 只给「字符」不给 action 时（部分中文输入法把回车当上屏/换行提交），
                            // onKeyboardAction 收不到，所以就地在键事件层面拦 Enter。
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
                                val v = urlState.text.toString()
                                if (!focusState.isFocused && v != syncUi.url) syncVm.setUrl(v)
                            },
                        label = stringResource(R.string.koil_sync_url),
                        useLabelAsPlaceholder = true,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        inputTransformation = KOiLNoWhitespaceInput { urlSubmitTick.intValue++ },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = androidx.compose.ui.text.input.ImeAction.Next,
                        ),
                        // 回车显式跳下一个框；不调 performDefaultAction，避免与手动移焦冲突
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
                                val v = usernameState.text.toString()
                                if (!focusState.isFocused && v != syncUi.username) syncVm.setUsername(v)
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
                                val v = pwdState.text.toString()
                                if (!focusState.isFocused && v.isNotBlank() && v != syncUi.password) {
                                    syncVm.setPassword(v)
                                }
                            },
                        label = stringResource(
                            when {
                                syncUi.passwordSet -> R.string.koil_sync_app_password_set
                                // 设置过又被清空 = 用户主动停用，有效密码为空，不会再回落内置默认。
                                // 这里若还说「将使用内置预设密码」，就是在骗他：填不填都能连的错觉。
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
                        // Done：落盘后收起键盘（不调 performDefaultAction，避免与 clearFocus 重复动作）
                        onKeyboardAction = { submitWebDavPassword() },
                        // 掩码由 OutputTransformation 承担（state 版没有 visualTransformation 参数）
                        outputTransformation = if (showPwd) null else KOiLPasswordMask,
                        // 同前两框：紧跟在 inputTransformation 之后补上回车识别
                        inputTransformation = KOiLNoWhitespaceInput { pwdSubmitTick.intValue++ },
                        trailingIcon = {
                            IconButton(onClick = { showPwd = !showPwd }) {
                                Icon(
                                    imageVector = if (showPwd) KOiLIcons.Hide else KOiLIcons.Show,
                                    // 读屏标签随当前状态切换：明文态读出「隐藏密码」，密文态读出「显示密码」
                                    contentDescription = stringResource(
                                        if (showPwd) R.string.koil_a11y_hide_secret else R.string.koil_a11y_show_secret,
                                    ),
                                    tint = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.6f),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        },
                    )
                }
                // 密码状态行 + 明文存储/失效警示
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val passwordWarn = syncUi.passwordInvalid || (syncUi.passwordSet && !syncUi.passwordEncrypted)
                    Text(
                        text = when {
                            !syncUi.passwordSet -> stringResource(R.string.koil_sync_app_password_unset)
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
                    if (syncUi.passwordSet) {
                        Text(
                            text = stringResource(R.string.koil_sync_password_clear),
                            fontSize = KOiLType.CaptionLarge,
                            color = KOiLColors.Primary,
                            modifier = Modifier
                                .padding(top = 4.dp, start = 8.dp)
                                .clickable {
                                    syncVm.clearPassword()
                                    pwdState.setTextAndPlaceCursorAtEnd("")
                                },
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                // —— 保存并测试连接：配置草稿落盘 + PROPFIND 验证 ——
                // 不用 surfaceVariant 0.6 淡底：它和卡片底色几乎同色，
                // 真机上读起来像一行纯文字；用主色实底按钮（busy 时降透明度），
                // 与上方「立即备份」同一套按钮语言，表单的提交动作才立得住。
                // 官方按钮行：左「測試連線」（配置落盘 + PROPFIND 验证）、右「關閉」，
                // 两枚同为普通档，不再自绘圆角与主色底
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GlassDialogButton(
                        onClick = {
                            syncVm.saveAndTest(
                                urlState.text.toString(),
                                usernameState.text.toString(),
                                effectivePwd,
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
                        onClick = onDismiss,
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
