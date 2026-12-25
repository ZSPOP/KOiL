# KOiL Home Screen Widget

For maintainers. Records the widget's implementation basis and why it is "not found" on HyperOS — that problem was debugged once, so it is written down to avoid starting over.

## Implementation

- Widget: Glance 1.2.0, `widget/MonthSpendWidget` + `MonthSpendWidgetReceiver`
- Layout: Glance Compose inside `widget/MonthSpendWidget`; widget definition `res/xml/month_spend_widget_info.xml` (minWidth 300dp, targetCell 4x2). `res/layout/koil_widget_preview.xml` is only the picker preview (`previewLayout`): a static XML that repeats the real elements so fonts and dark mode match on device. It differs in one way -- a weighted `Space` pins the button to the card bottom, while the real composition keeps it at the right end of the amount row
- Display: the month label (`Fuel cost · M`) and the 92# price on the top row; the amount on the next row with the "Log" button at its right end, which jumps straight to the add page with `ACTION_ADD_RECORD`. There is no per-record date or amount on the widget
- Data basis matches the pages: `recordDao.sumActual(thisMonth)`, `PriceLookup.referencePrice(...)`
- Refresh: no Flow subscription. `updateAll` is called once on launch and once after every record insert/update/delete; members are snapshots, not live streams
- Colours: two sets, `values/colors.xml` and `values-night/colors.xml`, read through the public `ColorProvider(Color(context.getColor(...)))`

## The entry on HyperOS

HyperOS splits home-screen cards into two entries:

| Entry | Inclusion rule |
|---|---|
| "Android widgets" | Native AppWidget, no review, appears once installed |
| "MIUI widgets" | Requires Xiaomi-side review; unreviewed third-party cards are not listed |

So KOiL's widget **only ever appears under "Android widgets"**. This is not a missing registration, it is decided by the review status.

## The pitfall: do not add the `miuiWidget` flag

At one point `miuiWidget` / `miuiWidgetVersion` were added to the receiver in `AndroidManifest.xml` to get the card into "MIUI widgets". The result was that **it disappeared from both entries**: the system treated it as a MIUI card awaiting review, the review status was not passed, so the native entry stopped listing it too.

Conclusion: keep it a plain Glance AppWidget with no MIUI flags. Using the "MIUI widgets" entry requires going through Xiaomi's review process separately and is unrelated to this.
