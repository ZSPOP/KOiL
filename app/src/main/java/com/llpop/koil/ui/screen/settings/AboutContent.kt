package com.llpop.koil.ui.screen.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.llpop.koil.BuildConfig
import com.llpop.koil.data.update.AboutCapsuleState
import com.llpop.koil.data.update.AboutUpdateStatus
import com.llpop.koil.data.update.ApkUpdater
import com.llpop.koil.data.update.formatReleaseDate
import com.llpop.koil.data.update.isNewerRelease
import com.llpop.koil.data.update.normalizeVersion
import com.llpop.koil.data.update.RefreshOutcome
import com.llpop.koil.data.update.resolveCapsuleState
import com.llpop.koil.data.update.showsReadySlot
import com.llpop.koil.data.update.UpdateChecker
import com.llpop.koil.data.update.UpdateDownloadState
import com.llpop.koil.data.update.UpdateFailure
import com.llpop.koil.data.update.UpdateNotifier
import com.llpop.koil.data.update.UpdateTarget
import com.llpop.koil.R
import com.llpop.koil.ui.component.blur.rememberBlurEnabled
import com.llpop.koil.ui.component.effect.BgEffectBackground
import com.llpop.koil.ui.component.KoilAboutInfoCard
import com.llpop.koil.ui.component.KoilAboutUpdateButton
import com.llpop.koil.ui.component.KOiLGlassDialog
import com.llpop.koil.ui.component.LocalAppLocale
import com.llpop.koil.ui.component.LocalPageBackdrop
import com.llpop.koil.ui.component.pageContentPadding
import com.llpop.koil.ui.component.pageScrollModifiers
import com.llpop.koil.ui.theme.KOiLLineHeight
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.theme.LocalKOiLDarkTheme
import com.llpop.koil.util.bestEffort
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurBlendMode
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme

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
    // The About page's date row follows the language chosen inside the app, not the system locale:
    // English keeps the ISO form; Chinese reads as year/month/day with unit characters and unpadded numbers
    val appLocale = LocalAppLocale.current

    // —— Update state: valid only within this run (a cold start returns to Idle) ——
    val updateChecker = remember { GlobalContext.get().get<UpdateChecker>() }
    val apkUpdater = remember { GlobalContext.get().get<ApkUpdater>() }
    val updateNotifier = remember { GlobalContext.get().get<UpdateNotifier>() }
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<AboutUpdateStatus>(AboutUpdateStatus.Idle) }
    // A download-side failure "the direct link is not ready yet, and a re-check did not get it either": the version really exists, so the capsule must not vanish
    var downloadFailed by remember { mutableStateOf(false) }
    // Request in flight: blocks double taps (the auto check on entering plus the user tapping the "app version" row immediately would become two real requests)
    var isChecking by remember { mutableStateOf(false) }
    val downloadState by apkUpdater.state.collectAsStateWithLifecycle()
    // The status cell under the version now carries exactly one caption: the download facts live in the capsule itself (fill + percentage),
    // so this row only states "new version available" / "cancel download" / "download failed", plus the check conclusions.
    // Cancel sits here rather than on the capsule: a capsule tap means pause, and a destructive action must not share that gesture.
    val storedTarget by updateChecker.updateTarget().collectAsStateWithLifecycle(initialValue = null)

    // Install permission: tapping "install latest" without "install unknown apps" enabled → the system jumps to the permission page,
    // and once the user grants it and returns to this page (ON_RESUME) the flow resumes automatically, no second tap needed
    val context = LocalContext.current
    LifecycleResumeEffect(Unit) {
        // The user may have deleted the package in a file manager, or the system cleaned external storage: correct it with the disk facts first,
        // otherwise the page keeps saying "installer ready" and tapping "install latest" does nothing.
        apkUpdater.verifyReady()
        val tag = (status as? AboutUpdateStatus.Newer)?.tag
        // Install tapped and interrupted by the "install unknown apps" permission page: once granted, the install resumes automatically, no second tap.
        // No longer relying on the Failed state — a missing grant is already classified as "flow interrupted", not a download / install failure.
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
            outcome.target.altUrl,
        )
        RefreshOutcome.Latest -> AboutUpdateStatus.Latest
        RefreshOutcome.Failed -> AboutUpdateStatus.Failed
    }

    /**
     * Shared by the manual check and the check on entering: one real request, and the "newer version detected" fact
     * is also handed to ApkUpdater (old-package cleanup happens there; disk contents are managed only by it).
     */
    suspend fun runCheck(): AboutUpdateStatus {
        val next = applyOutcome(updateChecker.refresh())
        // The manual check is as much a "new version found" outlet as the one on entering: the notification must not hang only on the background path throttled
        // to 45 minutes, or the capsule / red dot say a new version exists while the notification shade has none.
        // The same notifyIfNeeded is used, with its own tag dedup and "system notifications" master switch check, so it never becomes two.
        if (next is AboutUpdateStatus.Newer) {
            runCatching { updateNotifier.notifyIfNeeded(UpdateTarget(next.tag, next.apkUrl)) }
                .onFailure { android.util.Log.w("KOiL", "notify on manual check failed: ${it.message}") }
        }
        // The old package is **not** dropped here: deletion is deferred until "the new package really lands" (ApkUpdater downloads to a temp file
        // and atomically replaces it only after verification). Otherwise "one downloaded but not installed → another new version 2.5 → download fails" loses both.
        return next
    }

    /**
     * The manual check uses refresh(): it is itself a real request (the 45-minute throttle only exists in checkIfDue).
     *
     * [isChecking] blocks double taps: the auto check on entering plus the user tapping the "app version" row immediately would become two real requests;
     * the same for fast page switching. The old version blocked it with a Checking state; the same semantics are kept here.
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
                // There used to be no try/finally: any exception left isChecking permanently true,
                // after which tapping the hero area (check) and the auto check on entering both returned silently on the first line, looking like "tapping does nothing".
                android.util.Log.w("KOiL", "manual update check failed: ${e.message}")
                status = AboutUpdateStatus.Failed
            } finally {
                isChecking = false
            }
        }
    }

    // Check once automatically on entering the about page: this page is the only place that can start a check, so entering should give the conclusion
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

    // A version already found by the silent cold-start check: raise the capsule from the stored value first, no need to wait for this request
    LaunchedEffect(storedTarget) {
        val target = storedTarget ?: return@LaunchedEffect
        if (status == AboutUpdateStatus.Idle && isNewerRelease(target.tag, BuildConfig.VERSION_NAME)) {
            status = AboutUpdateStatus.Newer(
                target.tag,
                normalizeVersion(target.tag),
                target.apkUrl,
                target.altUrl,
            )
        }
    }

    /** Tap the capsule: download if the direct link is ready; with an empty direct link (mirror window: attachments not fully uploaded) re-check in place first, then download */
    fun downloadOrRecheck() {
        val target = (status as? AboutUpdateStatus.Newer) ?: return
        if (target.apkUrl.isNotBlank()) {
            downloadFailed = false
            apkUpdater.download(target.tag, target.apkUrl, target.altUrl)
            return
        }
        scope.launch {
            val next = applyOutcome(updateChecker.refresh())
            status = next
            val target = next as? AboutUpdateStatus.Newer
            val url = target?.apkUrl.orEmpty()
            if (target != null && url.isNotBlank()) {
                downloadFailed = false
                apkUpdater.download(target.tag, url, target.altUrl)
            } else {
                // The re-check still gets nothing: only then is "download failed" not misleading (the network is fine, the mirror just has not caught up)
                downloadFailed = true
            }
        }
    }

    /**
     * Capsule tap while paused: continue from the bytes on disk.
     *
     * Nothing extra is done here on purpose. A resume used to fan out into "check again → learn the alternate link → continue there",
     * and that is where the capsule froze: the check took seconds, the alternate served at a crawl, and later taps were swallowed by
     * the still-running job. Now the tap is one call: the same source either honours the range (continues) or restarts at once.
     */
    fun resumeDownload() {
        val newer = status as? AboutUpdateStatus.Newer
        val target = storedTarget?.takeIf { newer != null && it.tag == newer.tag } ?: run {
            downloadOrRecheck()
            return
        }
        apkUpdater.resume(target.tag, target.apkUrl)
    }

    // The hero area is "logo → version → status row → capsule slot", all inside the hero and fading out with it.
    // The in-section ratios follow the reference image: the status area is a fixed 26dp (6dp gap + 20dp line height, occupied with or without text, so the capsule does not jump);
    // status area to capsule slot and slot to the card both take 50dp, the slot exactly one capsule high (52dp).
    // Progress lives **inside the capsule** (fill + percentage), so no row below the status line is reserved for it:
    // 50 / 52 / 50 are symmetric around the capsule and the hero height is identical in every state.
    val statusGapTop = 6.dp
    val statusAreaHeight = 26.dp
    // Status area bottom to capsule slot top: the same 50dp as "slot bottom → info card", the capsule block equidistant above and below.
    val statusToCapsule = 50.dp
    // The slot is exactly one capsule high. Download progress has moved to the status row, so the slot no longer reserves room for it.
    val capsuleSlotHeight = 52.dp
    val heroToCard = 126.dp

    val backdrop = rememberLayerBackdrop()

    val isDark = LocalKOiLDarkTheme.current
    val blurEnabled by rememberBlurEnabled()
    val effectBackground = isRuntimeShaderSupported() && blurEnabled

    // The official AboutPage uses its own separate parameter set, deliberately not wired into KOiLGlassSpec:
    // radius 150f (DstIn cut-out of the hero icon and title) / Overlay_Thin_Light (dark) · Pured_Regular_Light (light)
    // / brightness 0 · contrast 1 · saturation 1, matching example/shared/.../AboutPage.kt item by item.
    // The open-source card now uses the official GlassCard (no self-sampling, only a translucent fill), so this set no longer serves it.
    // Wiring it into the site-wide spec would turn it into the BlurDemo set (radius halved, tint shifted, brightness / contrast / saturation stacked),
    // i.e. turning the "official about page" into a "demo panel", so it stays as is.
    // It now serves only one place: the hero's DstIn(150f) — that uses glass as a mask to cut out the icon, not as a glass surface, so it is not a missing item.
    // The update capsule has moved to the site-wide primitive (puredThinGlass material + site-wide stroke), no separate tint any more.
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

    // Each section's fade progress is computed inside graphicsLayer, all read points land in the draw phase
    val versionCodeProgress = { ((scrollProgress() - 0.05f) / 0.15f).coerceIn(0f, 1f) }
    val iconProgress = { ((scrollProgress() - 0.35f) / 0.15f).coerceIn(0f, 1f) }
    // The capsule has its own earlier curve: only the heroToCard gap separates it from the info card.
    // Following the logo's 0.35→0.5 curve, the capsule would still be fully opaque when the card presses on it, becoming
    // "a capsule dangling over the card"; this curve is fully closed at p ≈ 0.11, dissolved before the card touches it.
    val capsuleProgress = { ((scrollProgress() - 0.02f) / 0.09f).coerceIn(0f, 1f) }

    // Under the logo: this device's version; with a new version, "→ new version" is appended.
    // Once a size is known it rides on the same line ("1.0.1 → 1.0.2 | 4.3 / 8.2 MB"), because the second line is reserved for the one caption:
    // while downloading it is "downloaded / total" so the capsule's percentage has a denominator on screen; before that only the package's total,
    // and with no total (no Content-Length, or not yet measured) the version pair alone.
    val newerVersion = (status as? AboutUpdateStatus.Newer)?.version
    val newerTagValue = (status as? AboutUpdateStatus.Newer)?.tag
    val downloadSample = when (val d = downloadState) {
        is UpdateDownloadState.Downloading -> DownloadSample(d.percent, d.received, d.total)
        is UpdateDownloadState.Paused -> DownloadSample(d.percent, d.received, d.total)
        else -> null
    }
    // The landed package's size comes from the file itself: a cold start has no transfer sample, and the file is the only honest source
    val readyMb: String? = apkUpdater.readyPackageBytes()
        ?.takeIf { showsReadySlot(newerTagValue, apkUpdater.readyTagSnapshot) }
        ?.let { "%.1f".format(java.util.Locale.ROOT, it / 1048576f) }
    val heroVersionLabel = if (newerVersion != null) {
        val sized = when {
            downloadSample != null && downloadSample.percent >= 0 ->
                stringResource(
                    R.string.koil_about_version_pair,
                    BuildConfig.VERSION_NAME,
                    newerVersion,
                    downloadSample.receivedMb(),
                    downloadSample.totalMb(),
                )
            downloadSample != null -> null
            readyMb != null -> stringResource(
                R.string.koil_about_version_size,
                BuildConfig.VERSION_NAME,
                newerVersion,
                readyMb,
            )
            else -> null
        }
        sized ?: stringResource(R.string.koil_about_version_arrow, BuildConfig.VERSION_NAME, newerVersion)
    } else {
        stringResource(R.string.koil_about_version_plain, BuildConfig.VERSION_NAME)
    }
    // The status caption has two sources with different lifetimes:
    //   • the download facts (new version available / cancel download / download failed) stay as long as the capsule shows that state;
    //   • the check conclusions (checking… / up to date / check failed) fade out 5 s after the verdict, since they answer "that one check just now".
    // "Checking" must show immediately: the stretch from entering the page to the result coming back used to be blank, and the user would think the tap did nothing.
    val checkingLabel = stringResource(R.string.koil_about_status_checking)
    val latestLabel = stringResource(R.string.koil_about_status_latest)
    val failedLabel = stringResource(R.string.koil_about_status_failed)
    val newerLabel = stringResource(R.string.koil_about_status_newer)
    val cancelLabel = stringResource(R.string.koil_about_action_cancel_download)
    // One boolean could not say why: a signature mismatch ("this package is not from our keystore, the system will refuse it"),
    // a missing install grant, an installer that will not launch and a full disk all landed on "download failed", which sends the user
    // looking at the network when nothing is wrong with it. Each reason names its own cause; an unknown one keeps the old text.
    val downloadFailedLabel = when ((downloadState as? UpdateDownloadState.Failed)?.reason) {
        UpdateFailure.SIGNATURE -> stringResource(R.string.koil_about_fail_signature)
        UpdateFailure.NO_PERMISSION -> stringResource(R.string.koil_about_fail_permission)
        UpdateFailure.LAUNCH -> stringResource(R.string.koil_about_fail_launch)
        UpdateFailure.NO_SPACE -> stringResource(R.string.koil_about_fail_no_space)
        else -> stringResource(R.string.koil_about_action_failed)
    }
    val capsuleNow = resolveCapsuleState(
        status = status,
        downloadState = downloadState,
        readyTag = apkUpdater.readyTagSnapshot,
        extraFailed = downloadFailed,
    )
    val downloadCaption = when (capsuleNow) {
        // Cancel is the only tappable caption: pausing lives on the capsule, and one gesture must not carry two meanings
        AboutCapsuleState.Downloading -> cancelLabel
        AboutCapsuleState.Failed -> downloadFailedLabel
        AboutCapsuleState.Newer -> newerLabel
        else -> null
    }
    val pendingStatusLabel = when {
        downloadCaption != null -> null
        isChecking -> checkingLabel
        status == AboutUpdateStatus.Latest -> latestLabel
        status == AboutUpdateStatus.Failed -> failedLabel
        else -> null
    }
    // Text and alpha are stored separately: during the fade the text is still there and is removed by alpha; setting null outright would flash
    var shownStatusLabel by remember { mutableStateOf<String?>(null) }
    val statusAlpha = remember { Animatable(0f) }
    LaunchedEffect(pendingStatusLabel, isChecking) {
        if (pendingStatusLabel == null) {
            statusAlpha.animateTo(0f, tween(200))
            shownStatusLabel = null
        } else {
            shownStatusLabel = pendingStatusLabel
            statusAlpha.animateTo(1f, tween(200))
            // Checking does not start the hold countdown: it is itself an intermediate state replaced by the next result
            if (!isChecking) {
                delay(5_000)
                statusAlpha.animateTo(0f, tween(400))
                shownStatusLabel = null
            }
        }
    }
    // The caption actually drawn: a download fact outranks a fading check conclusion (they never coexist, but the order keeps the two paths exclusive)
    val heroStatusLabel = downloadCaption ?: shownStatusLabel
    val heroStatusAlpha: () -> Float = if (downloadCaption != null) {
        // Download facts are steady states: no fade in or out, they change with the capsule
        { 1f }
    } else {
        { statusAlpha.value }
    }

    // The horizontal padding uses the same basis as the three first-level pages: pageContentPadding merges LocalAppPageInsets.contentInsets
    // (including the side-rail overlayStart on a wide screen) into start. This page used to hand-patch LocalTopBarStartInset, the only page
    // not going through it — once the side rail expands the content stopped at 0dp and got pressed by the panel; while on the top bar
    // AdaptiveTopAppBar already consumes the same contentInsets through appPageTopBarInsets, so patching again
    // would double-push along with the top bar. Unified to pageContentPadding, both take it once.
    val scrollPadding = pageContentPadding(innerPadding)
    val logoPadding = PaddingValues(
        top = scrollPadding.calculateTopPadding() + 40.dp,
        start = scrollPadding.calculateStartPadding(layoutDirection),
        end = scrollPadding.calculateEndPadding(layoutDirection),
    )

    // The logo is fully transparent at progress 0.5 (alpha = (progress - 0.35) / 0.15); after that the hero no longer takes clicks:
    // it sits on top, and continuing to take them would let an "invisible area" eat the card's taps.
    // The threshold must follow the fade completion point; writing 1f would leave half a screen of ghost clickable area.
    // computedStateOf keeps the structural-equality strategy: read points are invalidated only when the result crosses the threshold, not every scrolling frame.
    val heroInteractive by remember { computedStateOf { scrollProgress() < 0.5f } }

    // Once the capsule has faded (p ≈ 0.11) it is no longer composed: a ghost button would let an invisible capsule eat the taps of the card sliding up
    val capsuleVisible by remember { computedStateOf { scrollProgress() < 0.11f } }

    // Hero placeholder height: the same source as the list's logoSpacer Spacer height, computed once.
    // logoHeightDp is measured by onSizeChanged as the whole Column height, already including the capsule slot (52dp), so it must not be added again.
    val heroSpacerHeight = logoHeightDp +
        logoPadding.calculateTopPadding() - scrollPadding.calculateTopPadding() + heroToCard

    // Tail fill for the list: no longer a free full screen of blank at the bottom (the former fillParentMaxHeight filled a whole screen).
    // It fills the "Box(Spacer, Column)" height, and a Box takes the children's maximum rather than the sum, so the Spacer can only fill
    // "content bottom to viewport bottom" = viewport − info card − this item's content height; all three are needed.
    // Without subtracting the content height, the Spacer would stretch the tail item to "viewport − info card" and leave a blank after the content
    // ; when the content already exceeds the available height the fill becomes 0, left to the list's normal scrolling.
    var viewportHeightDp by remember { mutableStateOf(0.dp) }
    var infoItemHeightDp by remember { mutableStateOf(0.dp) }
    var aboutContentHeightDp by remember { mutableStateOf(0.dp) }
    // Do not fill before the content height is measured, avoiding a full screen of blank on the first frame that then shrinks (filled after the first frame, the scroll sits at the top, the user sees no jump)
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
                // Viewport height = LazyColumn's real height (the Scaffold content area), the tail fill is computed from it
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
                // The hero's placeholder: the hero and the list are sibling nodes of the same Box and must overlap exactly,
                // otherwise the card presses on the capsule, or a seam appears between them. This only reserves space and takes no clicks (the hero handles those itself).
                // Height = hero content height + hero top padding + capsule to card. Two traps:
                // 1) onSizeChanged sits inside padding and measures the whole Column content, so logoHeightDp already includes
                //    logo + version + status area + status area to capsule + the capsule itself — statusToCapsule
                //    and the capsule height must not be added here, one extra adds a whole blank block (once 114dp extra);
                // 2) the hero starts from the page top, this item from after contentPadding, the difference being scrollPadding.top, which must be offset.
                Spacer(
                    Modifier
                        .fillMaxWidth()
                        .height(heroSpacerHeight)
                        // The check-for-update tap lands here: the hero is a sibling above the list, so once it mounts pointerInput
                        // it takes hits exclusively and eats the list's scrolling entirely (with a short wide-screen viewport the hero covers most of the screen,
                        // showing as "cannot swipe, any swipe starts an update check"). So the list's first item takes the click and scrolling uses the native pipeline.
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
                        // onSizeChanged sits outside padding, so what is measured is this item's real footprint (including the bottom gap)
                        .onSizeChanged { infoItemHeightDp = with(density) { it.height.toDp() } }
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                ) {
                    KoilAboutInfoCard(
                        versionName = BuildConfig.VERSION_NAME,
                        versionCode = BuildConfig.VERSION_CODE,
                        releaseDate = formatReleaseDate(
                            BuildConfig.KOIL_RELEASE_DATE,
                            chinese = appLocale?.language == "zh",
                        ),
                        // The "app version" row checks in place when tapped, no navigation
                        onCheck = { check() },
                    )
                }
            }

            item(key = "about") {
                Box {
                    // Tail fill: only the difference needed for "viewport + heroSpacer" (≈ screen height − info card − this item's content),
                    // no more fillParentMaxHeight free screen. A Box's height takes the larger of the two, so what is filled here is
                    // the part where "the content does not fill one viewport": no full blank screen at the bottom (see the tailFillHeight comment).
                    Spacer(Modifier.height(tailFillHeight))
                    Column(
                        modifier = Modifier
                            // Measure this item's content height (including padding bottom and the systemBars spacer), fed into the fill formula
                            .onSizeChanged { aboutContentHeightDp = with(density) { it.height.toDp() } }
                            .padding(bottom = 12.dp),
                    ) {
                        // The statement is its own card, above "open source": the open-source card is full of English project names,
                        // appending Chinese terms / privacy to its tail would break the continuity; split, both cards are uniform.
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
                        // The official GlassCard: no self-sampling, only a translucent fill (official comment:
                        // "The card does not sample or blur the backdrop itself"),
                        // the underlying effect shows straight through); the hand-written textureBlur and colors override are both withdrawn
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
                                    onClick = { bestEffort { uriHandler.openUri(url) } },
                                )
                            }
                        }

                        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.systemBars))
                    }
                }
            }
        }
        if (sheet.isNotEmpty()) {
            // The about page has only one native Scaffold and no page-level backdrop scope,
            // so the backdrop recorded on this page is supplied explicitly here, only then does the dialog get glass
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
        // The hero is placed after the list: drawing and hit-testing are on top, so the capsule really looks embedded in the hero and can be tapped.
        // Once the scroll fade completes it also stops taking clicks, and the cards tap and scroll as usual.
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
            statusLabel = heroStatusLabel,
            statusAlpha = heroStatusAlpha,
            // Only "cancel download" is an action; every other caption is a fact and stays inert
            statusLabelClick = if (capsuleNow == AboutCapsuleState.Downloading) {
                { apkUpdater.cancel() }
            } else null,
            statusGapTop = statusGapTop,
            statusAreaHeight = statusAreaHeight,
            statusToCapsule = statusToCapsule,
            capsuleSlotHeight = capsuleSlotHeight,
            // Same source as the capsule's own render condition: non-Hidden means "this block will show".
            // Writing status is Newer alone relies on the cross-file invariant "status is no longer Newer in the failed state", which is easy to break silently.
            hasCapsule = capsuleNow != AboutCapsuleState.Hidden,
            capsule = {
                KoilAboutUpdateButton(
                    status = status,
                    downloadState = downloadState,
                    // Use ApkUpdater's snapshot rather than deriving from state: in the failed state there is no tag in state,
                    // but the package on disk may still be usable (downloaded, not installed)
                    readyTag = apkUpdater.readyTagSnapshot,
                    extraFailed = downloadFailed,
                    onDownload = { downloadOrRecheck() },
                    onPause = { apkUpdater.pause() },
                    // Resume needs the same snapshot the download used (tag + link + the other source's link), never two separate reads
                    onResume = { resumeDownload() },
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

/** Hero: icon 100dp (source image 250dp) + name 35sp Bold + version 14sp, fading out with scrolling */
