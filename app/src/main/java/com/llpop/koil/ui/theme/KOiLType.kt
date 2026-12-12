package com.llpop.koil.ui.theme

import androidx.compose.ui.unit.sp

/**
 * 字号阶（type scale）。
 *
 * 收口前字号散在十余个文件里直写（`fontSize = N.sp`），同一个视觉层级在不同页面各自写数字，
 * 想整体调一档字号得全仓找。这里把**实际用到的每一档**收成一处，值与原字面量 1:1，
 * 所以替换是零视觉变化的纯搬运。
 *
 * 命名按 Material 的角色名（Caption/Body/Title/Headline/Display），但**分档依据是尺寸**
 * 不是语义——先保证「值只有一处」，等以后真要按语义分组（标题/正文/辅助）时再改名字，
 * 那一步会牵动视觉，得单独评估。
 *
 * 刻意没有把 12/13/14 合成一档：它们在现有页面里确实是三种层级（辅助说明 / 正文 /
 * 正文偏大），现在合并会立刻改变观感。
 */
object KOiLType {
    /** 9.5sp：极小角标 */
    val Micro = 9.5.sp
    /** 10sp：角标 / 图例 */
    val Caption = 10.sp
    /** 11sp：次要说明 */
    val CaptionLarge = 11.sp
    /** 11.5sp：次要说明（半档，仅个别密集列表用） */
    val CaptionXLarge = 11.5.sp
    /** 12sp：辅助文案主力 */
    val BodySmall = 12.sp
    /** 13sp：正文 */
    val Body = 13.sp
    /** 14sp：正文偏大 */
    val BodyLarge = 14.sp
    /** 15sp：小标题 */
    val Subtitle = 15.sp
    /** 16sp：标题 */
    val Title = 16.sp
    /** 17sp：标题偏大 */
    val TitleLarge = 17.sp
    /** 18sp：区块标题 */
    val Headline = 18.sp
    /** 20sp：大号数字 */
    val Display = 20.sp
    /** 21sp：大号数字（半档，首页右列三档价格就用它） */
    val DisplayLarge = 21.sp
    /** 33sp：Hero 数字（首页油价主数字） */
    val Hero = 33.sp
    /** 30sp：区块统计主读数（油价库年度较便宜月） */
    val DisplayXLarge = 30.sp
    /** 46sp：整页主读数（油价库「年内期数」） */
    val DisplayXXLarge = 46.sp
    /** 48sp：首页油价主格主读数（1+3 主从宫格的大格，比四格时期的 30sp 大 1.6 倍） */
    val DisplayHero = 48.sp
}

/**
 * 行高档位。
 *
 * 刻意与 [KOiLType] 分开，不按字号建映射：同一个字号在不同页面配过不同行高
 * （`BodySmall` 用 15/16/17/19 四档、`CaptionLarge` 用 14/15 两档、`Body` 用 18），
 * 一旦按「字号 → 行高」推导就会悄悄改掉观感。这里按**值**收口，1:1 搬运，
 * 只解决「同一个数字散在七八个文件里」这件事。
 *
 * 大数字那几档（31/32/60）是按字形实际高度给的，小于它 `Text` 会把字形底裁掉，
 * 改之前先量字形。
 */
object KOiLLineHeight {
    /** 13sp：10sp 角标的行高 */
    val LineThirteen = 13.sp
    /** 14sp：11sp 次要说明的紧凑行高 */
    val LineFourteen = 14.sp
    /** 15sp：11sp / 12sp 次要说明的行高 */
    val LineFifteen = 15.sp
    /** 16sp：12sp 辅助文案的行高 */
    val LineSixteen = 16.sp
    /** 17sp：12sp 长文案的行高 */
    val LineSeventeen = 17.sp
    /** 18sp：13sp 正文的行高（多行说明、协议正文） */
    val LineEighteen = 18.sp
    /** 19sp：12sp 较宽行距的行高 */
    val LineNineteen = 19.sp
    /** 31sp：33sp Hero 数字的行高 */
    val LineThirtyOne = 31.sp
    /** 32sp：30sp 统计主读数的行高 */
    val LineThirtyTwo = 32.sp
    /** 60sp：46sp 主读数的行高（按字形实际高度给，小一档会裁底） */
    val LineSixty = 60.sp
    /** 62sp：48sp 主格主读数的行高（同上，按字形实际高度给） */
    val LineSixtyTwo = 62.sp
}
