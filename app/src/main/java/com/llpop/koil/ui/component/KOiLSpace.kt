package com.llpop.koil.ui.component

import androidx.compose.ui.unit.dp

/**
 * The site-wide spacing scale: only quantities with the same meaning across files, no names invented for isolated numbers.
 *
 * The test: a value earns a name only when two or more files give it the same role.
 * Where only one site uses it (say a 3dp stroke margin for one icon), a literal number reads clearer on the spot;
 * inventing `Space.Hairline` just swaps a number for a codename and costs an extra hop when reading.
 *
 * Page-level margins are **not** here: [pageContentPadding] and `LocalAppPageInsets` already
 * supply them (horizontal and top safe areas decided in one place), and pages no longer attach margins themselves.
 */
object KOiLSpace {

    /** Between elements on one line: icon and text, two small buttons, or a label and its tag */
    val RowGap = 8.dp

    /** Between blocks inside one group: a heading and its section, two passages inside a card, the button row at a sheet's bottom */
    val GroupGap = 12.dp

    /** Left/right content padding inside a card (the card's own corner radius and shadow come from the component library; this layer only makes room for content) */
    val CardInset = 16.dp

    /** Left/right padding between sheet content and the sheet's edge, also the horizontal room for dividers and the bottom button row */
    val SheetInset = 16.dp

    /** Optical downward correction for 17sp metric numerals against the top caption rhythm. */
    val MetricValueOpticalDrop = 1.4.dp
}
