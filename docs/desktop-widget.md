# KOiL Home Screen Widget

For maintainers. Records the widget's implementation basis and why it is "not found" on HyperOS — that problem was debugged once, so it is written down to avoid starting over.

## Implementation

- Widget: Glance 1.2.0, `widget/MonthSpendWidget` + `MonthSpendWidgetReceiver`
- Layout: `res/layout/month_spend_widget.xml`, info definition `res/xml/month_spend_widget_info.xml` (minWidth 300dp)
- Display: this month's amount paid, the 92# reference price, and the date and amount of the latest fill-up; the "Record one" button at the bottom right jumps straight to the add page with `ACTION_ADD_RECORD`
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
