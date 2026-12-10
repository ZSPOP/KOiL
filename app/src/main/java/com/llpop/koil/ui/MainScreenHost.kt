package com.llpop.koil.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.util.LocaleManager
import java.util.Locale

/** 宿主语言覆盖的产物：目标 locale、替换用的 Configuration、覆盖后的 Context、补回的 owner。 */
internal class HostLocalization(
    val locale: Locale,
    val overrideConfig: Configuration,
    val localizedContext: Context,
    val resultRegistryOwner: ActivityResultRegistryOwner,
)

/**
 * 运行时语言切换：按所选 Language 覆盖 Configuration + LocalContext，
 * 使 stringResource 立即按目标 locale 取资源（无需重启 Activity）。
 *
 * 「跟随系统」时取窗口当前配置里的 locale，而不是 Locale.getDefault()：
 * 系统语言变化（清单已声明 locale|layoutDirection 不重建 Activity）时前者一定是最新值，
 * 后者依赖框架更新进程默认 Locale，时序上可能慢一拍。同时把它作为 remember key，
 * 否则系统语言变了、language 仍是 SYSTEM，remember 命中旧值 → 界面停在上一种语言。
 */
@Composable
internal fun rememberHostLocalization(
    language: AppSettings.Language,
    baseConfig: Configuration = LocalConfiguration.current,
    baseContext: Context = LocalContext.current,
): HostLocalization {
    val systemLocales = baseConfig.locales
    val locale = remember(language, systemLocales) {
        if (language == AppSettings.Language.SYSTEM) systemLocales[0]
        else LocaleManager.resolve(language)
    }
    val overrideConfig = remember(locale, baseConfig) {
        Configuration(baseConfig).apply { setLocale(locale) }
    }
    val localizedContext = remember(overrideConfig, baseContext) {
        baseContext.createConfigurationContext(overrideConfig)
    }
    // 覆盖 LocalContext 后，activity-compose 1.9.3 的
    // LocalActivityResultRegistryOwner 兜底解析（沿 LocalContext.base 链查找
    // ActivityResultRegistryOwner）会因 createConfigurationContext 的 wrapper
    // 链不含 Activity 而失败，导致首页定位权限 launcher 抛
    // No ActivityResultRegistryOwner。故从原始 baseContext 解析出 owner 显式补回。
    val registryOwner = remember(baseContext) {
        var cur: Context? = baseContext
        while (cur is ContextWrapper && cur !is ActivityResultRegistryOwner) {
            cur = cur.baseContext
        }
        cur as? ActivityResultRegistryOwner
    }
    check(registryOwner != null) { "KOiL: 无法从 baseContext 解析 ActivityResultRegistryOwner" }
    return HostLocalization(locale, overrideConfig, localizedContext, registryOwner)
}

/**
 * 切到别的 App / 回桌面时主动清焦点。
 * 系统在窗口重新拿到焦点时会把焦点还给 ComposeView 上最后聚焦的那个节点 —— 首页录入卡的
 * 输入框正好就是它，于是回到 App 会「白弹一次键盘」；更糟的是首页那个
 * 「键盘可见 && 首页输入框有焦点 → formBringIntoView」的副作用会顺着 Pager 的滚动链
 * 把整页拽回首页，看起来像「自动跳到首页并把光标放进输入框」。
 * force = true 连 focus 组一起清，避免有节点残留可被系统恢复。
 */
@Composable
internal fun ClearInputFocusOnWindowBlur() {
    val windowInfo = LocalWindowInfo.current
    val focusManager = LocalFocusManager.current
    LaunchedEffect(windowInfo) {
        snapshotFlow { windowInfo.isWindowFocused }
            .collect { isFocused -> if (!isFocused) focusManager.clearFocus(force = true) }
    }
}
