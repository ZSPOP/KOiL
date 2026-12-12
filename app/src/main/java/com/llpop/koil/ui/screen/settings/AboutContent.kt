package com.llpop.koil.ui.screen.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import kotlinx.coroutines.delay
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.llpop.koil.BuildConfig
import com.llpop.koil.R
import com.llpop.koil.ui.component.KOiLGlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import com.llpop.koil.ui.component.pageScrollModifiers
import com.llpop.koil.ui.component.pageContentPadding
import com.llpop.koil.ui.component.LocalPageBackdrop
import com.llpop.koil.ui.component.blur.rememberBlurEnabled
import com.llpop.koil.ui.component.effect.BgEffectBackground
import com.llpop.koil.ui.theme.LocalKOiLDarkTheme
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.ui.platform.LocalContext
import com.llpop.koil.data.update.AboutCapsuleState
import com.llpop.koil.data.update.AboutUpdateStatus
import com.llpop.koil.data.update.ApkUpdater
import com.llpop.koil.data.update.RefreshOutcome
import com.llpop.koil.data.update.UpdateChecker
import com.llpop.koil.data.update.UpdateDownloadState
import com.llpop.koil.data.update.UpdateNotifier
import com.llpop.koil.data.update.UpdateTarget
import com.llpop.koil.data.update.resolveCapsuleState
import com.llpop.koil.data.update.showsReadySlot
import com.llpop.koil.data.update.formatReleaseDate
import com.llpop.koil.data.update.isNewerRelease
import com.llpop.koil.data.update.normalizeVersion
import com.llpop.koil.ui.component.KoilAboutInfoCard
import com.llpop.koil.ui.component.KoilAboutUpdateButton
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurBlendMode
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.theme.KOiLLineHeight
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

@Composable
internal fun AboutContent(
    innerPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    lazyListState: LazyListState,
    scrollProgress: () -> Float,
    overlayBackdrop: Backdrop?,
) {
    val layoutDirection = LocalLayoutDirection.current
    val density = LocalDensity.current
    val uriHandler = LocalUriHandler.current

    // —— 更新状态：只在本次运行内有效（冷启动回到 Idle）——
    val updateChecker = remember { GlobalContext.get().get<UpdateChecker>() }
    val apkUpdater = remember { GlobalContext.get().get<ApkUpdater>() }
    val updateNotifier = remember { GlobalContext.get().get<UpdateNotifier>() }
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<AboutUpdateStatus>(AboutUpdateStatus.Idle) }
    // 「直链还没就绪、重查一次也没拿到」的下载侧失败：版本确实存在，胶囊不能消失
    var downloadFailed by remember { mutableStateOf(false) }
    // 请求在途：挡连点（进页自动查 + 用户立刻点「应用版本」行会变成两次真请求）
    var isChecking by remember { mutableStateOf(false) }
    val downloadState by apkUpdater.state.collectAsStateWithLifecycle()
    // 状态行这一格三态：
    //   下载中   → 细条按真实百分比走 + 下面一行「45% (3.4MB/6.4MB)」
    //   刚下完   → 条走满 + 「100% (6.4MB/6.4MB)」定格 1.5 秒（ApkUpdater 按 1% 步进发状态，
    //              最后一格常停在 99%，不补这一下就永远看不到「走完」）
    //   待安装   → 换成一句话「安装包已就绪 · 6.4MB」，不含进度条
    // 为什么待安装不留满格条：进度条表达的是「正在走的过程」，下好一周后冷启动还看到同一条满格条，
    // 读起来就是「卡在 100%」。稳态该用结论，不该用过程。
    var statusSlot by remember { mutableStateOf<StatusSlot?>(null) }
    val statusSlotAlpha = remember { Animatable(0f) }
    // 「当前新版」的 tag 必须进 key：Ready 由 ApkUpdater 在下载完成时发，Newer 由进页那次
    // check 回来才有，两条线不同步。只把 downloadState 当 key 时，冷启动/重进关于页会命中
    // 「Ready 先到、status 还是 Idle」——守卫判成不匹配直接淡出，之后 status 变成 Newer
    // 又不会重启这个 effect，「安装包已就绪」就再也不出现。
    val newerTag = (status as? AboutUpdateStatus.Newer)?.tag
    LaunchedEffect(downloadState, newerTag) {
        when (val d = downloadState) {
            is UpdateDownloadState.Downloading -> {
                statusSlot = StatusSlot.Progress(
                    DownloadSample(d.percent, d.received, d.total, finished = false)
                )
                statusSlotAlpha.animateTo(1f, tween(180))
            }
            is UpdateDownloadState.Ready -> {
                // Ready 只在「这份包就是当前新版」时才有意义：盘上留着旧版包、界面已经提示有新版本时，
                // 说「安装包已就绪」会让人以为能直接装（胶囊其实写着「有新版本」）
                if (!showsReadySlot(newerTag, apkUpdater.readyTagSnapshot)) {
                    statusSlotAlpha.animateTo(0f, tween(250))
                    statusSlot = null
                    return@LaunchedEffect
                }
                // 本次刚下完：先把条补满定格 1.5 秒，让「走完」这件事被看见
                (statusSlot as? StatusSlot.Progress)?.let {
                    statusSlot = StatusSlot.Progress(it.sample.copy(finished = true))
                    delay(1500)
                }
                statusSlot = StatusSlot.Ready(
                    sizeMb = apkUpdater.readyPackageBytes()?.let { "%.1f".format(java.util.Locale.ROOT, it / 1048576f) }
                )
                statusSlotAlpha.animateTo(1f, tween(200))
            }
            // 失败 / 取消 / 回 Idle：包不在盘上、或说的不是当前新版，才淡出。
            // 包还在（例如拉起安装器失败、或刚点安装去系统授权页）就保留结论——
            // 这条状态说的是磁盘上的事实，不该被一次流程中断擦掉。
            else -> if (showsReadySlot(newerTag, apkUpdater.readyTagSnapshot)) {
                statusSlot = StatusSlot.Ready(
                    sizeMb = apkUpdater.readyPackageBytes()
                        ?.let { "%.1f".format(java.util.Locale.ROOT, it / 1048576f) }
                )
                statusSlotAlpha.animateTo(1f, tween(200))
            } else if (statusSlot != null) {
                statusSlotAlpha.animateTo(0f, tween(250))
                statusSlot = null
            }
        }
    }
    val storedTarget by updateChecker.updateTarget().collectAsStateWithLifecycle(initialValue = null)

    // 安装授权：点「安装最新版」时未开「安装未知应用」→ 系统跳到授权页，
    // 用户授权完回到本页（ON_RESUME）就自动续上，不用再点一次
    val context = LocalContext.current
    LifecycleResumeEffect(Unit) {
        // 用户可能在文件管理器里把包删了、或系统清理了外部存储：先用磁盘事实校正一遍，
        // 否则页面会一直写着「安装包已就绪」，点「安装最新版」又毫无反应。
        apkUpdater.verifyReady()
        val tag = (status as? AboutUpdateStatus.Newer)?.tag
        // 点过安装、被「安装未知应用」授权页打断：拿到授权就自动续装，不用再点一次。
        // 不再依赖 Failed 状态——缺授权已经被判定为「流程中断」，不是下载/安装失败。
        if (tag != null &&
            apkUpdater.pendingPermission.value &&
            context.packageManager.canRequestPackageInstalls()
        ) {
            apkUpdater.installReady(tag)
        }
        onPauseOrDispose { }
    }

    fun applyOutcome(outcome: RefreshOutcome): AboutUpdateStatus = when (outcome) {
        is RefreshOutcome.Newer -> AboutUpdateStatus.Newer(
            outcome.target.tag,
            normalizeVersion(outcome.target.tag),
            outcome.target.apkUrl,
        )
        RefreshOutcome.Latest -> AboutUpdateStatus.Latest
        RefreshOutcome.Failed -> AboutUpdateStatus.Failed
    }

    /**
     * 手动检查与进页检查共用：真实请求一次，并把「检测到更新的版本」这件事
     * 顺手落到 ApkUpdater（旧包的清理在那里做，磁盘内容只由它管）。
     */
    suspend fun runCheck(): AboutUpdateStatus {
        val next = applyOutcome(updateChecker.refresh())
        // 手动检查与进页检查同样是「发现新版本」的出口：通知不能只挂在后台那条受 45 分钟
        // 节流约束的路上，否则会出现「胶囊/红点已经在说有新版，通知栏却一条都没有」。
        // 走同一个 notifyIfNeeded，自带 tag 去重与「系统通知」总开关判断，不会变成两条。
        if (next is AboutUpdateStatus.Newer) {
            runCatching { updateNotifier.notifyIfNeeded(UpdateTarget(next.tag, next.apkUrl)) }
                .onFailure { android.util.Log.w("KOiL", "notify on manual check failed: ${it.message}") }
        }
        // 这里**不再**丢掉旧包：删除的时机推到「新包真正落地」（ApkUpdater 用临时文件下载、
        // 校验通过才原子替换）。否则「下好一版还没装 → 又出了新版.2.5 → 下载失败」会两空。
        return next
    }

    /**
     * 手动检查走 refresh()：它本身就是一次真实请求（45 分钟节流只在 checkIfDue 里）。
     *
     * [isChecking] 挡连点：进页自动查 + 用户立刻点「应用版本」行，会变成两次真请求；
     * 快速来回切页同理。旧版靠一个 Checking 状态挡住，这里保留同样的语义。
     */
    fun check() {
        if (isChecking) return
        scope.launch {
            isChecking = true
            downloadFailed = false
            try {
                status = runCheck()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // 以前这里没有 try/finally：任意一次异常都会让 isChecking 永久停在 true，
                // 之后点 hero 区（检查）与进页自动检查都会在第一行静默 return，表现得「点了没反应」。
                android.util.Log.w("KOiL", "manual update check failed: ${e.message}")
                status = AboutUpdateStatus.Failed
            } finally {
                isChecking = false
            }
        }
    }

    // 进关于页自动查一次：这一页是唯一能发起检查的地方，进来就该给结论
    LaunchedEffect(Unit) {
        isChecking = true
        try {
            status = runCheck()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("KOiL", "auto update check failed: ${e.message}")
            status = AboutUpdateStatus.Failed
        } finally {
            isChecking = false
        }
    }

    // 冷启动静默检查已经发现的版本：先用库里的值把胶囊撑起来，不用等这次请求回来
    LaunchedEffect(storedTarget) {
        val target = storedTarget ?: return@LaunchedEffect
        if (status == AboutUpdateStatus.Idle && isNewerRelease(target.tag, BuildConfig.VERSION_NAME)) {
            status = AboutUpdateStatus.Newer(
                target.tag,
                normalizeVersion(target.tag),
                target.apkUrl,
            )
        }
    }

    /** 点胶囊：直链就绪就下；空直链（镜像窗口：附件还没传完）先就地重查一次，拿到才下 */
    fun downloadOrRecheck() {
        val target = (status as? AboutUpdateStatus.Newer) ?: return
        if (target.apkUrl.isNotBlank()) {
            downloadFailed = false
            apkUpdater.download(target.tag, target.apkUrl)
            return
        }
        scope.launch {
            val next = applyOutcome(updateChecker.refresh())
            status = next
            val target = next as? AboutUpdateStatus.Newer
            val url = target?.apkUrl.orEmpty()
            if (target != null && url.isNotBlank()) {
                downloadFailed = false
                apkUpdater.download(target.tag, url)
            } else {
                // 重查还是拿不到：这时候报「下载失败」才不算误导（网络没问题，只是镜像还没同步完）
                downloadFailed = true
            }
        }
    }

    // hero 区是「logo → 版本号 → 状态行 → 胶囊槽位」，都在 hero 内部、跟 hero 一起淡出。
    // 段内比例沿用参考图口径：状态区固定 26dp（6dp 间距 + 20dp 行高，有没有文案都占位，胶囊不跳）；
    // 状态区到胶囊槽位、槽位到卡片都取 50dp，槽位正好一个胶囊高（52dp）。
    // 下载进度显示在**状态行**里（替掉「正在检查… / 已是最新版本」那行），所以槽位不再为进度预留
    // 37dp —— 50 / 52 / 50 三段围着胶囊对称，下载前后 hero 高度都不变。
    val statusGapTop = 6.dp
    val statusAreaHeight = 26.dp
    // 状态区底到胶囊槽位顶：与「槽位底 → 信息卡」取同一个 50dp，胶囊整块上下等距。
    val statusToCapsule = 50.dp
    // 槽位就是一个胶囊的高度。下载进度已挪到状态行，槽位不再需要为它预留空间。
    val capsuleSlotHeight = 52.dp
    val heroToCard = 126.dp

    val backdrop = rememberLayerBackdrop()

    val isDark = LocalKOiLDarkTheme.current
    val blurEnabled by rememberBlurEnabled()
    val effectBackground = isRuntimeShaderSupported() && blurEnabled

    // 官方 AboutPage 是成套的另一组参数，故意不接入 KOiLGlassSpec：
    // 半径 150f（hero 图标与标题的 DstIn 挖空）/ Overlay_Thin_Light（暗）· Pured_Regular_Light（亮）
    // / brightness 0 · contrast 1 · saturation 1，与 example/shared/.../AboutPage.kt 逐项一致。
    // 开源卡已改用官方 GlassCard（不自采样、只铺半透明填充），本组混色不再服务它。
    // 接进全站 spec 会变成 BlurDemo 那套（半径减半、混色换档、叠加亮度对比度饱和度），
    // 等于把「官方关于页」改成「demo 面板」，因此这里保持原样。
    // 现在只服务一处：hero 的 DstIn(150f) —— 那是把玻璃当蒙版挖空图标，不是玻璃面，不算漏项。
    // 更新胶囊已改走全站原语（puredThinGlass 材质 + 全站描边），不再单独传混色。
    val logoBlend = remember(isDark) {
        if (isDark) {
            listOf(
                BlendColorEntry(Color(0xe6a1a1a1.toInt()), BlurBlendMode.ColorDodge),
                BlendColorEntry(Color(0x4de6e6e6), BlurBlendMode.LinearLight),
                BlendColorEntry(Color(0xff1af500.toInt()), BlurBlendMode.Lab),
            )
        } else {
            listOf(
                BlendColorEntry(Color(0xcc4a4a4a.toInt()), BlurBlendMode.ColorBurn),
                BlendColorEntry(Color(0xff4f4f4f.toInt()), BlurBlendMode.LinearLight),
                BlendColorEntry(Color(0xff1af200.toInt()), BlurBlendMode.Lab),
            )
        }
    }

    var logoHeightDp by remember { mutableStateOf(300.dp) }
    var sheet by remember { mutableStateOf("") }

    // 各段淡出进度在 graphicsLayer 内计算，读点全部落在绘制阶段
    val versionCodeProgress = { ((scrollProgress() - 0.05f) / 0.15f).coerceIn(0f, 1f) }
    val iconProgress = { ((scrollProgress() - 0.35f) / 0.15f).coerceIn(0f, 1f) }
    // 胶囊单独一条更早的曲线：它和信息卡之间只有 heroToCard 这一段间距。
    // 照 logo 那条 0.35→0.5 的曲线，卡片压上来时胶囊还完全不透明，就会变成
    // 「悬在卡片上的胶囊」；这条曲线在 p ≈ 0.11 处收干净，卡片碰到之前已经化掉。
    val capsuleProgress = { ((scrollProgress() - 0.02f) / 0.09f).coerceIn(0f, 1f) }

    // logo 下方：本机版本；有新版本时追加「→ 新版本」
    val newerVersion = (status as? AboutUpdateStatus.Newer)?.version
    val heroVersionLabel = if (newerVersion != null) {
        stringResource(R.string.koil_about_version_arrow, BuildConfig.VERSION_NAME, newerVersion)
    } else {
        stringResource(R.string.koil_about_version_plain, BuildConfig.VERSION_NAME)
    }
    // 状态文字三态：检查中即时出现、出结论后停 5 秒再淡出、发现新版本时让位给版本号箭头。
    // 「检查中」必须立刻显示：从进页到结果回来这段原本是空白，用户会以为点了没反应。
    val checkingLabel = stringResource(R.string.koil_about_status_checking)
    val latestLabel = stringResource(R.string.koil_about_status_latest)
    val failedLabel = stringResource(R.string.koil_about_status_failed)
    val pendingStatusLabel = when {
        isChecking -> checkingLabel
        status == AboutUpdateStatus.Latest -> latestLabel
        status == AboutUpdateStatus.Failed -> failedLabel
        else -> null
    }
    // 文案与 alpha 分开存：淡出期间文案仍在，靠 alpha 收掉，硬置 null 会闪一下
    var shownStatusLabel by remember { mutableStateOf<String?>(null) }
    val statusAlpha = remember { Animatable(0f) }
    LaunchedEffect(pendingStatusLabel, isChecking) {
        if (pendingStatusLabel == null) {
            statusAlpha.animateTo(0f, tween(200))
            shownStatusLabel = null
        } else {
            shownStatusLabel = pendingStatusLabel
            statusAlpha.animateTo(1f, tween(200))
            // 检查中不进入停留倒计时：它本身是个会被下一次结果替换的中间态
            if (!isChecking) {
                delay(5_000)
                statusAlpha.animateTo(0f, tween(400))
                shownStatusLabel = null
            }
        }
    }

    // 横向内距与三个一级页同一口径：pageContentPadding 把 LocalAppPageInsets.contentInsets
    // （宽屏含侧栏 overlayStart）并进 start。本页此前手工补 LocalTopBarStartInset，是唯一
    // 不走这口的页面 —— 侧栏一展开，内容就停在 0dp 被面板压住；而顶栏那边
    // AdaptiveTopAppBar 已经用 appPageTopBarInsets 消费了同一份 contentInsets，手工再补一次
    // 还会和顶栏一起双推。统一到 pageContentPadding 后两处都只取一次。
    val scrollPadding = pageContentPadding(innerPadding)
    val logoPadding = PaddingValues(
        top = scrollPadding.calculateTopPadding() + 40.dp,
        start = scrollPadding.calculateStartPadding(layoutDirection),
        end = scrollPadding.calculateEndPadding(layoutDirection),
    )

    // logo 在 progress 到 0.5 时完全透明（alpha = (progress - 0.35) / 0.15），此后 hero 不再接收点击：
    // 它压在上层，继续接收等于让一块「看不见的区域」吃掉卡片的点击。
    // 阈值必须跟着淡出完成点走，写 1f 会留出半屏幽灵可点区。
    // computedStateOf 继续沿用结构相等策略：只在结果跨阈值时让读点失效，不会跟着每一帧滚动重组。
    val heroInteractive by remember { computedStateOf { scrollProgress() < 0.5f } }

    // 胶囊淡完（p ≈ 0.11）就不再组合：ghost 按钮会让一块看不见的胶囊吃掉滑上来的卡片点击
    val capsuleVisible by remember { computedStateOf { scrollProgress() < 0.11f } }

    // hero 占位高度：与列表里 logoSpacer 的 Spacer 高度同源，只算一次。
    // logoHeightDp 由 onSizeChanged 量的是 Column 全高，已含胶囊槽（52dp），这里不能再补一次。
    val heroSpacerHeight = logoHeightDp +
        logoPadding.calculateTopPadding() - scrollPadding.calculateTopPadding() + heroToCard

    // 列表尾部补量：滚到底时不再白给一整屏空白（原先的 fillParentMaxHeight 会撑满一屏）。
    // 补的是「Box(Spacer, Column)」的高度，Box 取子级最大而非相加，所以 Spacer 只能补
    // 「内容底到视口底」的差值 = 视口 − 信息卡 − 本项内容高，三项缺一不可。
    // 少减内容高，Spacer 会把尾项撑到「视口 − 信息卡」那么高，内容之后就是一段空白
    // ；内容已高过可用高度时补量取 0，交给列表正常滚动。
    var viewportHeightDp by remember { mutableStateOf(0.dp) }
    var infoItemHeightDp by remember { mutableStateOf(0.dp) }
    var aboutContentHeightDp by remember { mutableStateOf(0.dp) }
    // 未测到内容高度前先不补，避免首帧白占一整屏再回缩（首帧后补上，滚动停在顶部，用户看不到跳动）
    val tailFillHeight = if (infoItemHeightDp <= 0.dp || aboutContentHeightDp <= 0.dp) {
        0.dp
    } else {
        (viewportHeightDp - infoItemHeightDp - aboutContentHeightDp).coerceAtLeast(0.dp)
    }

    BgEffectBackground(
        dynamicBackground = effectBackground,
        modifier = Modifier.fillMaxSize(),
        bgModifier = Modifier.layerBackdrop(backdrop),
        isFullSize = true,
        effectBackground = effectBackground,
        alpha = { 1f - scrollProgress() },
    ) {
        LazyColumn(
            state = lazyListState,
            modifier = Modifier
                .fillMaxSize()
                // 视口高 = LazyColumn 的实际高度（Scaffold 内容区），尾部补量按它算
                .onSizeChanged { viewportHeightDp = with(density) { it.height.toDp() } }
                .pageScrollModifiers(
                    enableScrollEndHaptic = true,
                    showTopAppBar = true,
                    topAppBarScrollBehavior = scrollBehavior,
                ),
            overscrollEffect = null,
            contentPadding = PaddingValues(
                top = scrollPadding.calculateTopPadding(),
                start = scrollPadding.calculateStartPadding(layoutDirection),
                end = scrollPadding.calculateEndPadding(layoutDirection),
            ),
        ) {
            item(key = "logoSpacer") {
                // hero 的占位：hero 与列表是同一个 Box 的兄弟节点，两者必须严格重合，
                // 否则卡片会压到胶囊上、或者中间留一条缝。这里只做占位、不接点击（点击由 hero 自己接）。
                // 高度 = hero 内容高 + hero 顶部内边距 + 胶囊到卡片。两个易错点：
                // 1) onSizeChanged 挂在 padding 之内、量的是 Column 全部内容，所以 logoHeightDp 已经含
                //    logo + 版本号 + 状态区 + 状态区到胶囊 + 胶囊本身 —— 这里不能再补 statusToCapsule
                //    和胶囊高度，补一次就多出一整段空白（曾多出 114dp）；
                // 2) hero 从页面顶端起算，而这一项从 contentPadding 之后起算，两者差 scrollPadding.top，必须抵掉。
                Spacer(
                    Modifier
                        .fillMaxWidth()
                        .height(heroSpacerHeight)
                        // 检查更新的点击落在这里：hero 是列表之上的兄弟节点，它一旦挂 pointerInput
                        // 就会独占命中、把列表的滚动整个吃掉（宽屏视口矮时 hero 覆盖大半个屏幕，
                        // 表现成「划不动、一划就检查更新」）。改成由列表第一项接点击，滚动走原生管线。
                        .clickable(
                            enabled = heroInteractive,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { check() },
                        ),
                )
            }


            item(key = "updateInfo") {
                Box(
                    modifier = Modifier
                        // onSizeChanged 放在 padding 外，量到的才是这一项的真实占位（含底距）
                        .onSizeChanged { infoItemHeightDp = with(density) { it.height.toDp() } }
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                ) {
                    KoilAboutInfoCard(
                        versionName = BuildConfig.VERSION_NAME,
                        versionCode = BuildConfig.VERSION_CODE,
                        releaseDate = formatReleaseDate(BuildConfig.KOIL_RELEASE_DATE),
                        // 「应用版本」行点了就地检查，不跳转
                        onCheck = { check() },
                    )
                }
            }

            item(key = "about") {
                Box {
                    // 尾部补量：只补到「视口 + heroSpacer」所需的差值（≈ 屏高 − 信息卡 − 本项内容），
                    // 不再用 fillParentMaxHeight 白给一整屏。Box 高度取两者较大值，所以这里补的是
                    // 「内容不够一屏视口」的那一段：滚到底时不再空出一整屏（补量见 tailFillHeight 注释）。
                    Spacer(Modifier.height(tailFillHeight))
                    Column(
                        modifier = Modifier
                            // 量本项内容高（含 padding bottom 与 systemBars spacer），喂给补量公式
                            .onSizeChanged { aboutContentHeightDp = with(density) { it.height.toDp() } }
                            .padding(bottom = 12.dp),
                    ) {
                        // 声明独立成卡、排在「开源项目」之上：开源卡里全是英文项目名，
                        // 中文的条款/隐私接在其尾部会断层；拆开后两卡各自统一。
                        GlassCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp)
                                .padding(bottom = 12.dp),
                        ) {
                            ArrowPreference(
                                title = stringResource(R.string.koil_set_about_terms),
                                onClick = { sheet = "terms" },
                                holdDownState = sheet == "terms",
                            )
                            ArrowPreference(
                                title = stringResource(R.string.koil_set_about_privacy),
                                onClick = { sheet = "privacy" },
                                holdDownState = sheet == "privacy",
                            )
                        }

                        SmallTitle(text = stringResource(R.string.koil_about_open_source))
                        // 官方 GlassCard：不自采样、只画半透明填充（官方注释
                        // "The card does not sample or blur the backdrop itself"），
                        // 底层动效直接透出来；手写 textureBlur 与 colors 覆盖一并撤掉
                        GlassCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp)
                                .padding(bottom = 12.dp),
                        ) {
                            val ossProjects = remember {
                                listOf(
                                    "KOiL" to "https://github.com/ZSPOP/KOiL",
                                    "Miuix" to "https://github.com/compose-miuix-ui/miuix",
                                    "AndroidX" to "https://github.com/androidx/androidx",
                                    "Kotlin" to "https://github.com/JetBrains/kotlin",
                                    "Ktor" to "https://github.com/ktorio/ktor",
                                    "Koin" to "https://github.com/InsertKoinIO/koin",
                                )
                            }
                            ossProjects.forEach { (name, url) ->
                                ArrowPreference(
                                    title = name,
                                    summary = url.removePrefix("https://"),
                                    onClick = { runCatching { uriHandler.openUri(url) } },
                                )
                            }
                        }

                        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.systemBars))
                    }
                }
            }
        }
        if (sheet.isNotEmpty()) {
            // 关于页只有一个原生 Scaffold，没有页面级 backdrop 作用域，
            // 这里用本页录制的 backdrop 显式补上，弹窗才有玻璃
            CompositionLocalProvider(LocalPageBackdrop provides (overlayBackdrop ?: backdrop)) {
            val titleRes = if (sheet == "terms") R.string.koil_set_about_terms
            else R.string.koil_set_about_privacy
            val bodyRes = if (sheet == "terms") R.string.koil_set_about_terms_body
            else R.string.koil_set_about_privacy_body
            KOiLGlassDialog(
                show = true,
                onDismissRequest = { sheet = "" },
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
                        onClick = { sheet = "" },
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
        // hero 放在列表之后：绘制与命中都在上层，胶囊才像真的嵌在 hero 里、点得到。
        // 滚动淡出到底后同时停止接收点击，卡片照常点、照常滚。
        AboutHero(
            logoPadding = logoPadding,
            layoutDirection = layoutDirection,
            density = density,
            blurEnabled = blurEnabled,
            backdrop = backdrop,
            logoBlend = logoBlend,
            iconProgress = iconProgress,
            capsuleProgress = capsuleProgress,
            capsuleVisible = capsuleVisible,
            versionCodeProgress = versionCodeProgress,
            versionLabel = heroVersionLabel,
            statusLabel = shownStatusLabel,
            statusAlpha = { statusAlpha.value },
            statusGapTop = statusGapTop,
            statusAreaHeight = statusAreaHeight,
            statusToCapsule = statusToCapsule,
            capsuleSlotHeight = capsuleSlotHeight,
            downloadSlot = statusSlot,
            downloadSlotAlpha = { statusSlotAlpha.value },
            // 与胶囊自身的渲染条件同源：非 Hidden 就等于「这一块会显示」。
            // 单写 status is Newer 靠的是「失败态下 status 不再是 Newer」这条跨文件不变量，改起来容易静默破坏。
            hasCapsule = resolveCapsuleState(
                status = status,
                downloadState = downloadState,
                readyTag = apkUpdater.readyTagSnapshot,
                extraFailed = downloadFailed,
            ) != AboutCapsuleState.Hidden,
            capsule = {
                KoilAboutUpdateButton(
                    status = status,
                    downloadState = downloadState,
                    // 用 ApkUpdater 的快照而不是从 state 推：失败态下 state 里没有 tag，
                    // 但盘上的包可能仍然可用（下完没装成）
                    readyTag = apkUpdater.readyTagSnapshot,
                    extraFailed = downloadFailed,
                    onDownload = { downloadOrRecheck() },
                    onCancel = { apkUpdater.cancel() },
                    onInstall = {
                        (status as? AboutUpdateStatus.Newer)?.let { apkUpdater.installReady(it.tag) }
                    },
                    onRetry = {
                        downloadFailed = false
                        downloadOrRecheck()
                    },
                    blurBackdrop = if (blurEnabled) backdrop else null,
                )
            },
            interactive = heroInteractive,
            onMeasured = { logoHeightDp = it },
        )

    }
}

/** Hero：图标 100dp（原图 250dp）+ 名称 35sp Bold + 版本 14sp，随滚动淡出 */
