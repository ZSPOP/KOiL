package com.llpop.koil.ui.component

import androidx.compose.ui.unit.dp

/**
 * 全站间距标度：只收「跨文件同义」的那几个量，不给孤立数值造名字。
 *
 * 判断标准：一个数值要在**两个以上**文件里承担同一种角色，才配有一个名字。
 * 只有一处用它的（比如某个图标 3dp 的描边余量），就地写数字更清楚，
 * 硬造 `Space.Hairline` 只是把数字换成代号，读代码时还得多跳一次。
 *
 * 页面级边距**不在这里**：那已经由 [pageContentPadding] 与 `LocalAppPageInsets`
 * 统一给（横向与顶部安全区一处决定），页面不再各自挂边距。
 */
object KOiLSpace {

    /** 同一行内元素之间：图标与文字、两个小按钮、标签之间 */
    val RowGap = 8.dp

    /** 同一组内块与块之间：标题与其区块、卡片内两段内容、弹层底部的按钮区 */
    val GroupGap = 12.dp

    /** 卡片内容的左右内距（卡片自身的圆角与阴影由组件库给，这一层只管内容让位） */
    val CardInset = 16.dp

    /** 弹层内容与弹层边框之间的左右内距，兼分隔线与底部按钮区的横向让位 */
    val SheetInset = 16.dp
}
