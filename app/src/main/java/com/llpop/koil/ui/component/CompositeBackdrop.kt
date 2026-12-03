package com.llpop.koil.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Density
import com.llpop.koil.ui.component.blur.LocalBlurEnabled
import top.yukonga.miuix.kmp.blur.Backdrop

/**
 * 标记当前组合位置的 `LocalPageBackdrop` 已经是「合成后的浮层采样源」。
 *
 * 弹层/弹窗内部会把合成结果重新下发成 `LocalPageBackdrop`（内容里的下拉、日历、
 * 玻璃卡片都吃这一份）。若内部再走一次 [rememberOverlayBackdrop]，页面层会被再压一次
 * 权重、壁纸层也会被再叠一遍 —— 结果既偏亮又偏淡。带上这个标记后直接复用已合成的那份。
 */
internal val LocalOverlayBackdropApplied = staticCompositionLocalOf { false }

/**
 * 浮层（下拉/日历面板）的整份采样源：谁提供，浮层就只采这一层，不再自己合成。
 *
 * 唯一提供方是 `ownWallpaper = true` 的页面（页面自己就是一种底色，外层壁纸不在它背后）。
 * 这类页面不靠外层壁纸，自己录了一整层界面（surface 底 + 内容）：浮层挂在根宿主上，
 * 若继续按「页面层 + 壁纸层」合成，页面层取到的是外层整页层，会透出外层壁纸。
 * 由脚手架直接把本页整层交出来，浮层就只采本页：糊得到曲线和卡片，糊不到外层壁纸。
 *
 * 底部弹层 / 弹窗**不**提供这一项：它们的浮层改采 [LocalPageBackdrop]（弹层当下那份
 * 「页面 + 底色」合成层）。合成层覆盖整个窗口，面板越出弹层也不会像整块贴图那样被裁空。
 */
internal val LocalOverlaySampleBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/**
 * 底部弹层的页面层权重。
 *
 * 取官方 `secondaryBackdrop` 的等权 1.0：底色层与页面层同权重合成，玻璃里透出的是
 * 「壁纸 + 页面结构」本身。此前压到 0.5，是担心总览页的大块内容（实心主色按钮、成排小卡）
 * 会被 60dp 高斯摊成整片色块；真机对照 0.5 / 1.0 两版后确认放大到等权依旧分层清楚、
 * 且比压淡版更接近官方 demo，遂回到官方口径，三处浮层（弹层/弹窗/下拉）统一。
 */
internal const val SheetContentAlpha = 1.0f

/**
 * 确认弹窗的页面层权重。
 *
 * 同 [SheetContentAlpha] 走官方等权 1.0。此前压到 0.5 是为避免设置页六张
 * `surfaceContainer` 卡片分组的硬轮廓透出来；真机对照确认等权下卡片的层次自然，
 * 不再需要压权重。
 */
internal const val DialogContentAlpha = 1.0f

/**
 * 下拉面板的页面层权重。
 *
 * 同 [SheetContentAlpha] 走官方等权 1.0，与弹层、弹窗同一口径。
 */
internal const val PopupContentAlpha = 1.0f

/**
 * 浮层采样源：底色层（壁纸/表面色）与页面层合成。结构照官方 example `GlassPage.kt` 的
 * `secondaryBackdrop` —— 自定义 [Backdrop]，在同一个 `drawBackdrop` 里依次画多个录制层，
 * 坐标与残差透传首层。
 *
 * @param base 底色层，全量绘制。
 * @param contentAlpha 页面层叠上去的 alpha。官方两层等权；这里保留该参数仅为对照（0.5 曾是
 *   「压淡页面结构、避免大块内容糊成一片」的取值），当前三处浮层（弹层 / 弹窗 / 下拉）
 *   一律传 1.0，与官方逐位一致。
 */
internal fun compositeBackdrop(
    base: Backdrop,
    content: Backdrop,
    contentAlpha: Float,
): Backdrop = object : Backdrop {
    override val isCoordinatesDependent: Boolean = true
    // 残差对齐取第一个绘制层，与官方 secondaryBackdrop 的口径一致
    override val offsetResidualX: Float get() = base.offsetResidualX
    override val offsetResidualY: Float get() = base.offsetResidualY

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
        downscaleFactor: Float,
    ) {
        with(base) { drawBackdrop(density, coordinates, layerBlock, downscaleFactor) }
        with(content) {
            drawBackdrop(
                density = density,
                coordinates = coordinates,
                layerBlock = {
                    layerBlock?.invoke(this)
                    alpha *= contentAlpha
                },
                downscaleFactor = downscaleFactor,
            )
        }
    }
}

/**
 * 给官方组件自带浮层（如 `GlassDropdownPreference` 的下拉面板）用的页面采样源。
 *
 * 这些组件内部自己挂宿主，不走 [rememberOverlayBackdrop]，所以开关判断要单独给一份：
 * 关闭时返回 null，官方会落到不透明底，不会「开关关了、下拉还糊着」。
 */
@Composable
internal fun rememberPageBackdropForGlass(): Backdrop? = rememberPopupBackdrop()

/**
 * 下拉/浮层用的采样源：与弹层同一套合成，页面层按 [PopupContentAlpha] 叠上去（当前 1.0）。
 */
@Composable
internal fun rememberPopupBackdrop(): Backdrop? = rememberOverlayBackdrop(PopupContentAlpha)

/**
 * 取浮层用的采样源：页面层 + 底色层按 [contentAlpha] 合成。
 *
 * 模糊开关关闭时返回 null —— 与 [rememberBlurBackdrop] 同一口径（「所有 backdrop 传 null」）。
 * 官方浮层在 `backdrop == null` 时由 `glassPanel` 走到 `fallback`：不透明 `containerColor`
 * 面板 + 原样保留的描边与阴影，这是官方唯一存在的「无玻璃」形态（`glassPanel` 不暴露
 * `enabled`，不可能出现「透光但没模糊」的中间态）。
 *
 * 宿主页面没有单独录制壁纸层时（例如关于页用本页自录层），退回页面层本身。
 */
@Composable
internal fun rememberOverlayBackdrop(contentAlpha: Float): Backdrop? {
    if (!LocalBlurEnabled.current) return null
    val page = LocalPageBackdrop.current
    // 先看有没有现成的整份采样源：自带底色的页面给的是本页整层。这一条必须排在
    // 「已在浮层内」的短路之前 —— 否则这类页面里的下拉会先复用到「整页 + 壁纸」的合成，
    // 继续透外层壁纸。
    LocalOverlaySampleBackdrop.current?.let { return it }
    // 已经处在弹层/弹窗内部：LocalPageBackdrop 就是整窗口的合成结果，直接复用，
    // 既避免二次压权重，也避免采到「只在弹层范围内」的层
    if (LocalOverlayBackdropApplied.current) return page
    val wallpaper = LocalWallpaperBackdrop.current
    return when {
        page == null -> wallpaper
        // 只有确实没有底色层时才退回页面层。等权 1.0 也必须合成：官方 secondaryBackdrop
        // 同样把底色层与页面层一起画；页面层本身不含壁纸，单取页面层会丢掉底座
        wallpaper == null -> page
        else -> remember(page, wallpaper, contentAlpha) {
            compositeBackdrop(wallpaper, page, contentAlpha)
        }
    }
}
