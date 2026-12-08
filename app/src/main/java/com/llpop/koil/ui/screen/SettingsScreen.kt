package com.llpop.koil.ui.screen


import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import com.llpop.koil.ui.component.groupedCardItems
import com.llpop.koil.ui.component.CardItem
import com.llpop.koil.ui.component.KOiLPasswordMask
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import top.yukonga.miuix.kmp.basic.IconButton
import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.drop
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import top.yukonga.miuix.kmp.glass.GlassTextField
import com.llpop.koil.ui.component.KOiLNoWhitespaceInput
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.DisposableEffect
import com.llpop.koil.R
import com.llpop.koil.data.sync.SyncConfig
import com.llpop.koil.ui.component.KOiLFormSheet
import com.llpop.koil.ui.component.GlassDialogTextButton
import com.llpop.koil.ui.component.pageScrollModifiers
import com.llpop.koil.ui.component.KOiLScreenScaffold
import com.llpop.koil.ui.component.pageContentPadding
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.focus.onFocusChanged
import com.llpop.koil.ui.component.rememberImeFieldScrollRequester
import androidx.compose.ui.input.pointer.pointerInput
import com.llpop.koil.ui.screen.settings.SettingsViewModel
import com.llpop.koil.ui.screen.settings.SyncViewModel
import com.llpop.koil.ui.theme.KOiLColors
import org.koin.androidx.compose.koinViewModel
import org.koin.core.context.GlobalContext
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.SnackbarDuration
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.util.CrashReporter
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.theme.KOiLLineHeight
import com.llpop.koil.data.update.UpdateChannelIssue
import com.llpop.koil.data.update.updateChannelIssue
import com.llpop.koil.data.update.UpdateChecker
import com.llpop.koil.ui.component.KOiLSpace
import com.llpop.koil.ui.component.rememberSnackbar
import com.llpop.koil.ui.component.blur.rememberBlurBackdrop
import com.llpop.koil.ui.component.icons.KOiLIcons



/**
 * 设置页（M4：14 项设置完整实现）
 */
@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    bottomPadding: androidx.compose.ui.unit.Dp = 0.dp,
    onOpenDiagnostics: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    onOpenMore: () -> Unit = {},
    viewModel: SettingsViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    // 全局焦点管理 + 输入框点击标志（用于"点击输入框外部即收起提交"，无需坐标计算）
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val tappedOnField = remember { mutableStateOf(false) }
    // 数据导入/导出弹窗开关：云同步卡与主函数尾部弹窗共享，声明在页面级（M-07 拆分时上提）
    val showDataIoDialog = remember { mutableStateOf(false) }
    // WebDAV 配置弹窗：入口是「匯出與備份」下方那一行，不再塞进同步面板里
    val showWebDavDialog = remember { mutableStateOf(false) }

    val importLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let { viewModel.previewCsv(it) } }

    val backupLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let { viewModel.importBackup(it) } }


    // 通知权限联动——未授权恒显示关；点开先请求；拒绝保持关 + 提示
    val context = LocalContext.current
    var pushPermissionGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    // 用户点了开关想开但未授权 → 跳系统通知设置后等待返回；ON_RESUME 检测到已授权则自动打开开关
    var pendingOpenPush by remember { mutableStateOf(false) }
    // 「应用更新」渠道在系统侧可能被关掉、也可能只是被设成静音——两种都不会弹横幅，
    // 而 App 自己的开关看不出来，所以在副标题里点明是哪一种
    var channelIssue by remember {
        mutableStateOf(updateChannelIssue(context))
    }
    // 返回前台时刷新权限状态（用户可能在系统设置里改动过通知/定位权限）
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                pushPermissionGranted =
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
                channelIssue = updateChannelIssue(context)
                // 跳系统通知设置授权返回后，自动补开推送开关（用户刚表达过"想开"的意图）
                if (pushPermissionGranted && pendingOpenPush) {
                    pendingOpenPush = false
                    viewModel.setNotifyEnabled(true)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        // 打开页面时做一次假生效日维护扫描。它已经和状态刷新解耦：自己一个防重入开关、
        // 等首帧数据落地后才动库，不再占用状态刷新的锁，也不会把“油价数据库”卡的首帧数据拖后。
        viewModel.runPriceDbMaintenanceOnce()
        viewModel.loadEiaApiKey()
    }

    val pageBackdrop = rememberBlurBackdrop()
    val listState = rememberLazyListState()
    KOiLScreenScaffold(
        title = stringResource(R.string.koil_set_title),
        modifier = modifier,
        backdrop = pageBackdrop,
        listState = listState,
    ) { innerPadding, topPadding, scrollBehavior, pageBackdrop ->
        val priceDbStatus by viewModel.priceDbStatus.collectAsStateWithLifecycle()
        val eiaKey by viewModel.eiaApiKey.collectAsStateWithLifecycle()
        val eiaEnabled by viewModel.eiaEnabled.collectAsStateWithLifecycle()
        val eiaLoaded by viewModel.eiaLoaded.collectAsStateWithLifecycle()

        // 崩溃日志状态提到列表外：关于区（LazyListScope 扩展）与日志状态 item 都要读它
        val crashContext = LocalContext.current
        var showCrashDialog by remember { mutableStateOf(false) }
        var crashLogText by remember { mutableStateOf("") }
        var crashCount by remember { mutableIntStateOf(0) }
        // 弹窗一次只显示一条崩溃（新→旧），crashIndex 指向当前这条
        var crashEntries by remember { mutableStateOf<List<String>>(emptyList()) }
        var crashIndex by remember { mutableIntStateOf(0) }
        val crashClearedText = stringResource(R.string.koil_set_crash_cleared)
        val crashExportOkText = stringResource(R.string.koil_set_crash_export_ok)
        val crashExportFailText = stringResource(R.string.koil_set_crash_export_fail)
        val crashScope = rememberCoroutineScope()
        // 崩溃日志操作结果走全局 Snackbar
        val crashSnackbar = rememberSnackbar(
            duration = SnackbarDuration.Long,
            withDismissAction = true,
        )
        val syncVm: SyncViewModel = koinViewModel()
        val syncUi by syncVm.uiState.collectAsStateWithLifecycle()

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .pageScrollModifiers(
                    enableScrollEndHaptic = true,
                    showTopAppBar = true,
                    topAppBarScrollBehavior = scrollBehavior,
                )
                .imePadding()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        val up = waitForUpOrCancellation()
                        if (up != null) {
                            if (!tappedOnField.value) {
                                focusManager.clearFocus()
                            }
                            tappedOnField.value = false
                        }
                    }
                },
            overscrollEffect = null,
            contentPadding = pageContentPadding(innerPadding, extraBottom = bottomPadding),
        ) {
            // 顶部避让 TopAppBar（含状态栏，折叠时高度联动）

            // ===== 通用设置：外观、录入、交互与阈值都收进二级页 =====
            if (uiState.loaded) {
                item { SmallTitle(text = stringResource(R.string.koil_set_section_preset)) }
                groupedCardItems(
                    keyPrefix = "settings_more",
                    outerBottomPadding = 12.dp,
                    items = listOf(
                        CardItem("more_entry") {
                            SettingRow(
                                title = stringResource(R.string.koil_set_more),
                                subtitle = stringResource(R.string.koil_set_more_sub),
                                value = "",
                                onClick = onOpenMore,
                            )
                        },
                    ),
                )
            }

            // ===== 消息推送：一处管全应用（总开关 + 调价提醒）=====
            if (uiState.loaded) {
                item { SmallTitle(text = stringResource(R.string.koil_set_section_notify)) }
            }
            groupedCardItems(
                keyPrefix = "settings_notify",
                outerBottomPadding = 12.dp,
                items = buildList {
                    if (uiState.loaded) {
                        // 「系统通知」总开关：调价提醒与新版本提醒共用系统通知权限，
                        // 一条开关管两端（渠道各自独立，用户仍可在系统设置里单独关掉某个渠道）
                        // 与 blur 同一病因：notifyEnabled 默认 true，存量关过的用户冷启动会「开→关」闪
                        add(CardItem("notify") {
                            SettingSwitchRow(
                                title = stringResource(R.string.koil_set_notify),
                                subtitle = when (channelIssue) {
                                    UpdateChannelIssue.Disabled ->
                                        stringResource(R.string.koil_set_notify_sub_channel_off)
                                    UpdateChannelIssue.Quiet ->
                                        stringResource(R.string.koil_set_notify_sub_channel_quiet)
                                    UpdateChannelIssue.None ->
                                        stringResource(R.string.koil_set_notify_sub)
                                },
                                checked = uiState.notifyEnabled && pushPermissionGranted,
                                onCheckedChange = { on ->
                                    if (on) {
                                        if (pushPermissionGranted) {
                                            viewModel.setNotifyEnabled(true)
                                        } else {
                                            // HyperOS 通知权限拒绝后运行时请求不弹框（静默拒绝）→ 直接跳系统通知设置，
                                            // 用户开启后返回 App（ON_RESUME）自动补开开关；跳转用 NEW_TASK + fallback 加固
                                            pendingOpenPush = true
                                            openNotificationSettings(context)
                                        }
                                    } else {
                                        viewModel.setNotifyEnabled(false)
                                    }
                                },
                            )
                        })
                        if (!pushPermissionGranted) {
                            add(CardItem("notifyDenied") {
                                Text(
                                    text = stringResource(R.string.koil_set_notify_denied),
                                    fontSize = KOiLType.CaptionLarge,
                                    lineHeight = KOiLLineHeight.Line14,
                                    color = KOiLColors.Warning,
                                    modifier = Modifier
                                        .padding(horizontal = KOiLSpace.CardInset)
                                        .offset(y = (-3).dp)
                                        .clickable { openNotificationSettings(context) },
                                )
                            })
                        }
                        // 调价提醒原先挂在「油价数据」段，与总开关隔了两段——用户要关提醒得先找对段，
                        // 挪到总开关下面，一格之内就能看到「总开关 / 其中一路」
                        add(CardItem("priceAlert") {
                            SettingSwitchRow(
                                title = stringResource(R.string.koil_set_price_alert),
                                subtitle = stringResource(R.string.koil_set_price_alert_sub),
                                checked = uiState.priceAlert,
                                onCheckedChange = viewModel::setPriceAlert,
                            )
                        })
                        // 首页「本月油费 / 上月油费」双栏的显隐开关：用户明确要求放在「消息推送」组、
                        // 紧跟调价提醒。它不涉及通知与权限，纯首页展示项，所以不带权限联动逻辑。
                        add(CardItem("homeMonthSpend") {
                            SettingSwitchRow(
                                title = stringResource(R.string.koil_set_home_month_spend),
                                subtitle = stringResource(R.string.koil_set_home_month_spend_sub),
                                checked = uiState.homeMonthSpend,
                                onCheckedChange = viewModel::setHomeMonthSpend,
                            )
                        })
                    }
                },
            )

            // ===== 油价数据库：状态卡 + 取数源（提醒已挪到「消息推送」段）=====
            // 整组挂在 statsLoaded 门控上：轻/重字段都齐了才入场，避免冷启动先画
            // 「V—— / 0 条」空壳再逐项补数据（标题也一起门控，否则会出现"标题在了卡还没来"）。
            if (priceDbStatus.statsLoaded) {
                item { SmallTitle(text = stringResource(R.string.koil_set_section_price_db)) }

                // 数据卡：油价 / 进度 / 宫格 / 立即更新 —— 讲"库里有什么"
                groupedCardItems(
                    keyPrefix = "settings_source",
                    outerBottomPadding = 12.dp,
                    items = listOf(CardItem("pricedb") { PriceDbSection(viewModel, uiState) }),
                )
                // 维护卡：诊断入口 / 自动更新 / API 密钥 —— 讲"怎么维护这一库"
                groupedCardItems(
                    keyPrefix = "settings_source_rows",
                    outerBottomPadding = 12.dp,
                    items = buildList {
                        add(CardItem("rows") { PriceDbRowsSection(viewModel, uiState, onOpenDiagnostics) })
                        if (eiaLoaded) {
                            add(CardItem("eia") {
                                SwitchPreference(
                                    checked = eiaEnabled,
                                    onCheckedChange = { viewModel.setEiaEnabled(it) },
                                    title = stringResource(R.string.koil_set_eia_key_title),
                                    summary = stringResource(R.string.koil_set_eia_key_sub),
                                    bottomAction = if (eiaEnabled) {
                                        null
                                    } else {
                                        {
                                            Column {
                                                Spacer(Modifier.height(8.dp))
                                                var showKey by remember { mutableStateOf(false) }
                                                val eiaState = rememberTextFieldState(eiaKey)
                                                // 键盘弹出后只把本字段滚进可视区（全站同一口径）
                                                var eiaFieldFocused by remember { mutableStateOf(false) }
                                                val eiaBringIntoView = rememberImeFieldScrollRequester(eiaFieldFocused)
                                                // DataStore 侧的值异步到达时回填；内容一致就不动，不打断正在输入的光标
                                                LaunchedEffect(eiaKey) {
                                                    if (eiaState.text.toString() != eiaKey) {
                                                        eiaState.setTextAndPlaceCursorAtEnd(eiaKey)
                                                    }
                                                }
                                                // 输入写回 ViewModel；drop(1) 跳过初值那一次，避免开局无谓回写
                                                LaunchedEffect(eiaState) {
                                                    snapshotFlow { eiaState.text.toString() }
                                                        .drop(1)
                                                        .collect { viewModel.setEiaApiKey(it) }
                                                }
                                                GlassTextField(
                                                    state = eiaState,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .bringIntoViewRequester(eiaBringIntoView)
                                                        .onFocusChanged { eiaFieldFocused = it.isFocused }
                                                        // 外接键盘的回车从这里进来，软键盘走下面的键盘动作 / 字符提交两条路
                                                        .onPreviewKeyEvent { event ->
                                                            if (event.type == KeyEventType.KeyDown &&
                                                                (event.key == Key.Enter || event.key == Key.NumPadEnter)
                                                            ) {
                                                                viewModel.setEiaApiKey(eiaState.text.toString())
                                                                focusManager.clearFocus()
                                                                true
                                                            } else {
                                                                false
                                                            }
                                                        },
                                                    lineLimits = TextFieldLineLimits.SingleLine,
                                                    keyboardOptions = KeyboardOptions(
                                                        keyboardType = KeyboardType.Ascii,
                                                        imeAction = androidx.compose.ui.text.input.ImeAction.Done,
                                                    ),
                                                    // 回车 = 提交 + 收键盘；同时抹掉输入法回车补的空格，
                                                    // 否则尾部空格会被写进 DataStore 并让 EIA 鉴权失败
                                                    inputTransformation = KOiLNoWhitespaceInput {
                                                        viewModel.setEiaApiKey(eiaState.text.toString())
                                                        focusManager.clearFocus()
                                                    },
                                                    onKeyboardAction = {
                                                        viewModel.setEiaApiKey(eiaState.text.toString())
                                                        focusManager.clearFocus()
                                                    },
                                                    outputTransformation = if (showKey) null else KOiLPasswordMask,
                                                    trailingIcon = {
                                                        IconButton(onClick = { showKey = !showKey }) {
                                                            Icon(
                                                                imageVector = if (showKey) KOiLIcons.Hide else KOiLIcons.Show,
                                                                // 读屏标签随当前状态切换：明文态读出「隐藏密码」，密文态读出「显示密码」
                                                                contentDescription = stringResource(
                                                                    if (showKey) R.string.koil_a11y_hide_secret else R.string.koil_a11y_show_secret,
                                                                ),
                                                                tint = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.6f),
                                                                modifier = Modifier.size(18.dp),
                                                            )
                                                        }
                                                    },
                                                )
                                                Spacer(Modifier.height(13.dp))
                                            }
                                        }
                                    },
                                )
                            })
                        }
                        // 卡面不再贴「同步來源：…」原始快照串：
                        // 那串是代码里硬拼的中文键（锚点:/今日价:，还带「（date 滞后）」这类内部标记），
                        // 繁中/英文界面上既不可读也无法本地化；同一信息在「診斷與同步」页已按源拆行并带徽章。
                    },
                )
            }

            item {
                // —— 崩溃日志状态：首帧与每次打开弹窗都刷新（导出/清空后重开也拿到最新值） ——
                LaunchedEffect(showCrashDialog) {
                    crashLogText = withContext(Dispatchers.IO) { CrashReporter.readLogs(crashContext) }
                    crashCount = CrashReporter.countEntries(crashLogText)
                    crashEntries = withContext(Dispatchers.IO) { CrashReporter.readEntries(crashContext) }
                    crashIndex = 0
                }

                // ===== 资料与同步 =====
                // 入口按「加油记录 / 完整备份 / 油价历史」三组配对，
                // 不分组的话 6 行长得一模一样，用户得逐个读副标题才知道谁跟谁是一对。
                SmallTitle(
                    text = stringResource(R.string.koil_set_section_data),
                    insideMargin = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            // ===== 资料与同步：导出入口 / 云同步开关 / 云同步面板 =====
            groupedCardItems(
                keyPrefix = "settings_data",
                outerBottomPadding = 12.dp,
                items = buildList {
                    add(CardItem("dataIo") {
                        SettingRow(
                            title = stringResource(R.string.koil_set_data_io_title),
                            subtitle = stringResource(R.string.koil_set_data_io_sub),
                            value = "",
                            onClick = { showDataIoDialog.value = true },
                            holdDownState = showDataIoDialog.value,
                        )
                    })
                    add(CardItem("webDav") {
                        SettingRow(
                            title = stringResource(R.string.koil_sync_cloud_config_title),
                            subtitle = stringResource(R.string.koil_sync_cloud_config_sub),
                            value = "",
                            onClick = { showWebDavDialog.value = true },
                            holdDownState = showWebDavDialog.value,
                            // 状态徽章常显在这一行：未配置灰、可用蓝。
                            // 配置尚未从存储读回前不渲染，否则首帧会闪一下「未配置」
                            endContent = if (syncUi.loaded) ({
                                SyncStatusBadge(healthy = syncUi.verified, configured = syncUi.configured)
                            }) else null,
                        )
                    })
                    if (syncUi.loaded) {
                        add(CardItem("syncSwitch") {
                            SettingSwitchRow(
                                title = stringResource(R.string.koil_sync_switch),
                                subtitle = stringResource(R.string.koil_sync_switch_sub),
                                checked = syncUi.enabled,
                                onCheckedChange = { on ->
                                    // 不再把默认值当草稿传下去：有效配置由 SyncConfig 在数据层兜底，
                                    // 默认值永不落盘。开关只负责「开 / 关 + 触发一次同步」。
                                    //
                                    // 未配置时打开 = 开关亮了却什么都不发生（旧版最被诟病的那种静默）：
                                    // 开关是受控组件（checked = syncUi.enabled），这里不调就是直接回弹。
                                    // 关闭方向永远放行——包括「开了但密码解不开」时让用户能关掉。
                                    when {
                                        !on -> syncVm.setEnabled(false)      // 关闭方向永远放行
                                        // 没配过：把这次点击当成「去配置」
                                        !syncUi.configured -> showWebDavDialog.value = true
                                        // 配过但没验证过（没测过 / 改过配置 / 上次失败）：先测再开
                                        !syncUi.verified -> syncVm.testAndEnable()
                                        // 状态已知可用：直接开
                                        else -> syncVm.setEnabled(true)
                                    }
                                },
                                trailingContent = null,
                                titleTrailing = null,
                            )
                        })
                    }
                    // 只在开关打开时露出：配置入口已经是独立的一行「雲端配置」，
                    // 未配置时再摆两个必然失败的按钮 + 一行红字只会吓人，不再需要它兜底
                    if (syncUi.enabled) {
                        add(CardItem("syncPanel") {
                            SyncPanelBody()
                        })
                    }
                },
            )

            // ===== 关于与支持（完整分区）=====
            // 版本、更新检查、诊断集中到一处；组底距走 groupedCardItems 的 outerBottomPadding。
            aboutSection(
                crashCount = crashCount,
                onOpenCrashLog = { showCrashDialog = true },
                onOpenAbout = onOpenAbout,
                crashDialogOpen = showCrashDialog,
            )
        }

        // WebDAV 配置弹窗挂在页面级：同步面板可能因为开关关闭而整块不渲染，
        // 弹窗若跟着面板走，开关一关「WebDAV」行就点不出任何东西。
        if (showWebDavDialog.value) {
            WebDavConfigDialog(
                tappedOnField = tappedOnField,
                onDismiss = { showWebDavDialog.value = false },
            )
        }

        if (showDataIoDialog.value) {
            // 和编辑卡/补录卡同一形态：底部弹层、左上圆叉关、标题居中，
            // 行节点仍铺满面板宽（insideMargin 为 0），高亮横向满宽由面板自己裁角。
            KOiLFormSheet(
                show = true,
                onDismissRequest = { showDataIoDialog.value = false },
                // 标题与入口行同名，让弹层自己说清「这是哪几个动作」，
                // 内容里就不再重复顶一个大标题。
                title = stringResource(R.string.koil_set_data_io_title),
            ) {
                // 行内边距 24/12：横向 24 是文字缩进、行节点仍然铺满面板宽，
                // 所以高亮满宽；纵向 12 撑出的行高让 5 条选项排满一屏又不互相黏住。
                val rowMargin = PaddingValues(horizontal = 24.dp, vertical = 12.dp)
                // —— CSV 段：人可读、Excel 能开 ——
                DataIoDialogItem(
                    insideMargin = rowMargin,
                    icon = KOiLIcons.Forward,
                    title = stringResource(R.string.koil_set_export_records),
                    onClick = {
                        showDataIoDialog.value = false
                        viewModel.exportCsv()
                    },
                )
                DataIoDialogItem(
                    dividerAbove = true,
                    insideMargin = rowMargin,
                    icon = KOiLIcons.Import,
                    title = stringResource(R.string.koil_set_import_records),
                    onClick = {
                        showDataIoDialog.value = false
                        importLauncher.launch(arrayOf("text/csv", "*/*"))
                    },
                )
                DataIoDialogItem(
                    dividerAbove = true,
                    insideMargin = rowMargin,
                    icon = KOiLIcons.Forward,
                    title = stringResource(R.string.koil_set_export_price_history),
                    onClick = {
                        showDataIoDialog.value = false
                        viewModel.exportOilPriceHistory()
                    },
                )

                // —— JSON 段：整包、只有本 App 能恢复 ——
                DataIoDialogItem(
                    dividerAbove = true,
                    insideMargin = rowMargin,
                    icon = KOiLIcons.Backup,
                    title = stringResource(R.string.koil_set_backup),
                    onClick = {
                        showDataIoDialog.value = false
                        viewModel.exportBackup()
                    },
                )
                DataIoDialogItem(
                    dividerAbove = true,
                    insideMargin = rowMargin,
                    icon = KOiLIcons.MoveFile,
                    title = stringResource(R.string.koil_set_restore),
                    onClick = {
                        showDataIoDialog.value = false
                        backupLauncher.launch(arrayOf("application/json", "*/*"))
                    },
                )
                // 取消：横向 24、顶部 12。弹层也能点外部、下拉或返回关闭，
                // 这里是给「一项都不想选」一个明确的出口。
                GlassDialogTextButton(
                    text = stringResource(R.string.koil_common_cancel),
                    onClick = { showDataIoDialog.value = false },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp, start = 24.dp, end = 24.dp),
                )
            }
        }

        if (showCrashDialog) {
            // 崩溃日志改用 GlassBottomSheet（与补录、同步冲突等其余弹层同一个壳）：
            // 正文自己限高滚动，操作条常驻底部，不用滚过整段堆栈才够到「清空 / 匯出」。
            KOiLFormSheet(
                show = true,
                onDismissRequest = { showCrashDialog = false },
                title = stringResource(R.string.koil_set_crash_log),
                bottomAction = {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(KOiLSpace.RowGap),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (crashLogText.isNotBlank()) {
                            GlassDialogButton(
                                onClick = {
                                    crashScope.launch {
                                        CrashReporter.clear(crashContext)
                                        crashLogText = ""
                                        crashCount = 0
                                        crashEntries = emptyList()
                                        crashIndex = 0
                                        crashSnackbar(crashClearedText)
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
                                crashScope.launch {
                                    val ok = withContext(Dispatchers.IO) { CrashReporter.exportToDownloads(crashContext) }
                                    crashSnackbar(if (ok) crashExportOkText else crashExportFailText)
                                }
                            },
                            modifier = Modifier.weight(1f),
                            enabled = crashLogText.isNotBlank(),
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
                    if (crashLogText.isBlank() || crashEntries.isEmpty()) {
                        Text(
                            text = stringResource(R.string.koil_set_crash_none),
                            fontSize = KOiLType.Body,
                            color = MiuixTheme.colorScheme.onBackgroundVariant,
                        )
                    } else {
                        // 一次只显示一条崩溃（新→旧），页内翻页；正文自己限高滚动
                        val current = crashEntries.getOrNull(crashIndex.coerceIn(0, crashEntries.lastIndex))
                            ?: crashLogText
                        val entryScroll = rememberScrollState()
                        LaunchedEffect(crashIndex) { entryScroll.scrollTo(0) }
                        Text(
                            // plurals 只能用 pluralStringResource：stringResource 只认 R.string，
                            // 传 R.plurals 会直接 lint Error（ResourceType）
                            text = pluralStringResource(
                                R.plurals.koil_set_crash_count,
                                crashEntries.size,
                                crashEntries.size,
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
                                lineHeight = KOiLLineHeight.Line14,
                                color = MiuixTheme.colorScheme.onBackgroundVariant,
                            )
                        }
                        // 翻页行：‹ 较早 · x / y · 较新 ›（列表新→旧，左箭头指向更早）
                        if (crashEntries.size > 1) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                IconButton(
                                    onClick = { crashIndex = (crashIndex + 1).coerceAtMost(crashEntries.lastIndex) },
                                    enabled = crashIndex < crashEntries.lastIndex,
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
                                        crashIndex + 1,
                                        crashEntries.size,
                                    ),
                                    fontSize = KOiLType.BodySmall,
                                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                )
                                IconButton(
                                    onClick = { crashIndex = (crashIndex - 1).coerceAtLeast(0) },
                                    enabled = crashIndex > 0,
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

        // 导出/备份/更新结果提示：全局 Snackbar 短暂提醒（自动消失，不用常驻卡片）
        val exportNotice by viewModel.exportMessage.collectAsStateWithLifecycle()
        val exportSnackbar = rememberSnackbar(
            duration = SnackbarDuration.Long,
            withDismissAction = true,
        )
        val exportText = exportNotice.key?.let { formatNotice(it, exportNotice.args) }
        LaunchedEffect(exportNotice) {
            if (exportText != null) {
                exportSnackbar(exportText)
                viewModel.clearExportMessage()
            }
        }
    }

    // 省份选择弹窗

    // 导入预览弹窗由 MainScreen 的根宿主渲染、在页面录制层之外，
    // 采样源直接沿用外层的整页 backdrop，这里不需要再补 CompositionLocal。
    ImportPreviewDialog(viewModel)
}

// ===== 组件 =====
// ===== 关于区 =====

/** 检查入口统一收在 data.update.UpdateChecker（冷启动静默检查与手动检查共用一条通道） */

/**
 * 「上次检查」相对时间（刚刚 / 12 分钟前 / 3 小时前 / 2 天前）。
 * 从未查过（0）或时钟倒挂时返回 null，调用方回落到默认副标题。
 */

/**
 * 「关于与支持」一块（崩溃日志 / 关于 KOiL 两行连排），直接产出 lazy item 的
 * LazyListScope 扩展；组底距统一走 groupedCardItems 的 outerBottomPadding，不再手写 CardSegment。
 */
fun LazyListScope.aboutSection(
    crashCount: Int,
    onOpenCrashLog: () -> Unit,
    onOpenAbout: () -> Unit,
    /** 崩溃日志弹窗是否正开在这一行上：开着时该行保持按下高亮，点的是哪一行不会断线 */
    crashDialogOpen: Boolean = false,
) {
    item {
        SmallTitle(
            // 「关于」二字留给行标题（关于 KOiL），分组名改成「其他」，
            // 否则屏幕上会出现「关于」→「关于 KOiL」两级同名
            text = stringResource(R.string.koil_set_other),
            insideMargin = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        )
    }
    groupedCardItems(
        keyPrefix = "about_app",
        outerBottomPadding = 12.dp,
        items = listOf(
            // 崩溃日志并入「其它」，排在「关于 KOiL」之上；原「诊断」分组撤销
            CardItem("crashLog") {
                SettingRow(
                    title = stringResource(R.string.koil_set_crash_log),
                    subtitle = stringResource(R.string.koil_set_crash_log_sub),
                    value = if (crashCount > 0) pluralStringResource(R.plurals.koil_set_crash_count, crashCount, crashCount) else "",
                    onClick = onOpenCrashLog,
                    holdDownState = crashDialogOpen,
                )
            },
            CardItem("about") {
                // 红点只看「有没有新版本」，不受「系统通知」开关影响：
                // 红点要一直亮到装上最新版为止 —— 装成功后版本号不再比本机新，红点自然灭。
                val updateChecker = remember {
                    org.koin.core.context.GlobalContext.get()
                        .get<UpdateChecker>()
                }
                val target by updateChecker.updateTarget()
                    .collectAsStateWithLifecycle(initialValue = null)
                // 后台静默检查失败是完全无声的：不弹、不亮红点，Gitee 长期不可用时用户只会觉得
                // 「永远没有新版本」。这里借右侧文字位提示一句；任意一次检查成功即清零，不需要已读机制。
                val lastFailedAt by updateChecker.lastFailedAt()
                    .collectAsStateWithLifecycle(initialValue = 0L)
                SettingRow(
                    // 标题是「关于 KOiL」，副标题仍是当前版本号（不因有新版本而变化）
                    title = stringResource(R.string.koil_set_about_koil),
                    subtitle = stringResource(R.string.koil_set_about_version, com.llpop.koil.BuildConfig.VERSION_NAME, com.llpop.koil.BuildConfig.VERSION_CODE),
                    value = if (lastFailedAt > 0) {
                        stringResource(R.string.koil_set_update_check_failed)
                    } else {
                        ""
                    },
                    onClick = onOpenAbout,
                    badgeDot = com.llpop.koil.data.update.shouldBadgeUpdate(
                        target?.tag.orEmpty(),
                        com.llpop.koil.BuildConfig.VERSION_NAME,
                    ),
                )
            },
        ),
    )
}

/**
 * 跳系统通知设置（通知开关/提示行共用）。
 * 加固要点：
 * 1. NEW_TASK——context 非 Activity（如 application context）时 startActivity 否则抛异常（被 runCatching
 *    静默吞掉导致"点开关没反应"）；
 * 2. resolveActivity 预检——部分 ROM 对 ACTION_APP_NOTIFICATION_SETTINGS 无处理者（ActivityNotFoundException），
 *    失败 fallback 到应用信息页（所有 ROM 必有）；
 * 3. 不静默吞异常——仍异常则 fallback 应用信息页，保证有可感知的跳转结果。
 */
internal fun openNotificationSettings(context: Context) {
    val pkg = context.packageName
    val target = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        .putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
    if (target.resolveActivity(context.packageManager) != null) {
        context.startActivity(target)
        return
    }
    // fallback：应用信息页（通知开关在 App 详情里）
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .setData(android.net.Uri.fromParts("package", pkg, null))
        )
    }
}
