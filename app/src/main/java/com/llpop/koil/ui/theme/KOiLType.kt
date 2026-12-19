package com.llpop.koil.ui.theme

import androidx.compose.ui.unit.sp

/**
 * Type scale.
 *
 * Before this was gathered, sizes were written inline across a dozen files (`fontSize = N.sp`), the same visual level using different numbers on different pages,
 * and adjusting one step globally meant searching the whole repo. Here **every tier actually in use** is gathered in one place, values 1:1 with the original literals,
 * so the swap is pure moving with zero visual change.
 *
 * Names follow Material's roles (Caption/Body/Title/Headline/Display), but **the tiering is by size**
 * rather than meaning — first make sure "the value exists in one place"; regrouping by meaning (title / body / auxiliary) comes later if really needed,
 * and that step changes the visuals and needs its own evaluation.
 *
 * 12/13/14 are deliberately not merged into one tier: they really are three levels in existing pages (auxiliary text / body /
 * body on the large side), and merging now would change the look immediately.
 */
object KOiLType {
    /** 9.5sp: tiny badge */
    val Micro = 9.5.sp
    /** 10sp: badge / legend */
    val Caption = 10.sp
    /** 11sp: secondary caption */
    val CaptionLarge = 11.sp
    /** 11.5sp: secondary caption (half step, only a few dense lists) */
    val CaptionXLarge = 11.5.sp
    /** 12sp: the main auxiliary text size */
    val BodySmall = 12.sp
    /** 13sp: body */
    val Body = 13.sp
    /** 14sp: body, larger */
    val BodyLarge = 14.sp
    /** 15sp: subheading */
    val Subtitle = 15.sp
    /** 16sp: title */
    val Title = 16.sp
    /** 17sp: title, larger */
    val TitleLarge = 17.sp
    /** 18sp: section title */
    val Headline = 18.sp
    /** 20sp: large numeral */
    val Display = 20.sp
    /** 21sp: large numeral (half step; the home right column's three price tiers use it) */
    val DisplayLarge = 21.sp
    /** 33sp: hero numeral (the home oil-price headline) */
    val Hero = 33.sp
    /** 30sp: section statistic headline (the oil-price library's cheapest month of the year) */
    val DisplayXLarge = 30.sp
    /** 46sp: whole-page headline (the oil-price library's period count for the year) */
    val DisplayXXLarge = 46.sp
    /** 48sp: home oil-price main cell headline (the large cell of the 1+3 grid, 1.6× the 30sp of the four-cell era) */
    val DisplayHero = 48.sp
}

/**
 * Line-height tiers.
 *
 * Deliberately separate from [KOiLType] with no size → line-height mapping: the same size has been paired with different line heights on different pages
 * (`BodySmall` uses four tiers 15/16/17/19, `CaptionLarge` two, 14/15, `Body` 18),
 * so deriving "size → line height" would quietly change the look. These are gathered by **value**, moved 1:1,
 * fixing only "the same number scattered across seven or eight files".
 *
 * The large-numeral tiers (31/32/60) are given by the glyphs' real height; below that `Text` clips the glyph bottom,
 * so measure the glyphs before changing them.
 */
object KOiLLineHeight {
    /** 13sp: line height for the 10sp badge */
    val LineThirteen = 13.sp
    /** 14sp: tight line height for the 11sp secondary caption */
    val LineFourteen = 14.sp
    /** 15sp: line height for 11sp / 12sp secondary captions */
    val LineFifteen = 15.sp
    /** 16sp: line height for the 12sp auxiliary text */
    val LineSixteen = 16.sp
    /** 17sp: line height for the 12sp long text */
    val LineSeventeen = 17.sp
    /** 18sp: line height for the 13sp body (multi-line notes, agreement text) */
    val LineEighteen = 18.sp
    /** 19sp: line height for the 12sp wide line spacing */
    val LineNineteen = 19.sp
    /** 31sp: line height for the 33sp hero numeral */
    val LineThirtyOne = 31.sp
    /** 32sp: line height for the 30sp statistic headline */
    val LineThirtyTwo = 32.sp
    /** 60sp: line height for the 46sp headline (given by the glyph's real height, a step smaller clips the bottom) */
    val LineSixty = 60.sp
    /** 62sp: line height for the 48sp main-cell headline (as above, given by the glyph's real height) */
    val LineSixtyTwo = 62.sp
}
