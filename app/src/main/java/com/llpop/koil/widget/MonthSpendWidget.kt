package com.llpop.koil.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.llpop.koil.MainActivity
import com.llpop.koil.R
import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.oil.PriceLookup
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.util.AppClock
import kotlinx.coroutines.flow.first
import org.koin.core.context.GlobalContext
import com.llpop.koil.ui.theme.KOiLType

/**
 * Home screen widget: this month's fuel cost + the current 92# price + the "Log" button.
 *
 * Three trade-offs:
 * (1) it reads only this month's actual amount and the 92# unit price -- the same basis as the home page pair and the monthly report (actualAmount / PriceLookup),
 *     so it never computes a second set of numbers inside the widget and cannot disagree;
 * (2) data is queried once inside [provideGlance], with no live subscription: the home screen is outside the app lifecycle,
 *     and a subscription would keep the process in the background burning resources;
 * (3) taps work on two levels: the whole card opens the app's home page, and the "Log" button at the right end of the amount row goes straight to the add page (the same action as the "Log fill-up" shortcut).
 */
class MonthSpendWidget : GlanceAppWidget() {

    /** Fixed size: the content is three rows, so rendering once at the host's min size is enough, with no cell-variant branching */
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = loadSnapshot(context)
        provideContent { WidgetContent(context, snapshot) }
    }

    private suspend fun loadSnapshot(context: Context): WidgetSnapshot {
        val koin = GlobalContext.get()
        val recordDao = koin.get<KOiLRecordDao>()
        val priceDao = koin.get<KOiLPriceDao>()
        val settings = koin.get<AppSettings>()

        val today = AppClock.today()
        val start = today.withDayOfMonth(1).toString()
        val end = today.plusMonths(1).withDayOfMonth(1).toString()
        val monthTotal = runCatching { recordDao.sumActual(start, end) }.getOrNull()
        val province = runCatching { settings.defaultProvince.first() }.getOrNull().orEmpty()
        // An unknown grade falls back to 92# inside PriceLookup; 92 is passed directly here
        val price = runCatching {
            PriceLookup.referencePrice(priceDao, province, "92", today.toString())
        }.getOrNull()

        return WidgetSnapshot(
            monthLabel = context.getString(R.string.koil_widget_month_label, today.monthValue),
            totalText = widgetTotalText(monthTotal),
            priceText = widgetPriceText(price),
        )
    }
}

private data class WidgetSnapshot(
    val monthLabel: String,
    /** Null while nothing is recorded this month, so the UI shows placeholder copy instead of "¥0.00" */
    val totalText: String?,
    /** Null while the price database has no data for this province */
    val priceText: String?,
)

@Composable
private fun WidgetContent(context: Context, snapshot: WidgetSnapshot) {
    val openApp = actionStartActivity(
        Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
    )
    val addRecord = actionStartActivity(
        Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            action = MainActivity.ACTION_ADD_RECORD
        },
    )
    val primary = ColorProvider(Color(context.getColor(R.color.koil_widget_text)))
    val secondary = ColorProvider(Color(context.getColor(R.color.koil_widget_text_secondary)))
    val accent = ColorProvider(Color(context.getColor(R.color.koil_widget_accent)))
    val onAccent = ColorProvider(Color(context.getColor(R.color.koil_widget_on_accent)))

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(ColorProvider(Color(context.getColor(R.color.koil_widget_background))))
            .cornerRadius(22.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .clickable(openApp),
    ) {
        Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = snapshot.monthLabel,
                style = TextStyle(color = secondary, fontSize = KOiLType.BodySmall, fontWeight = FontWeight.Medium),
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            Text(
                text = snapshot.priceText ?: context.getString(R.string.koil_widget_price_none),
                style = TextStyle(color = secondary, fontSize = KOiLType.BodySmall, fontWeight = FontWeight.Medium),
            )
        }
        Spacer(modifier = GlanceModifier.size(6.dp))
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = snapshot.totalText ?: context.getString(R.string.koil_widget_total_none),
                style = TextStyle(
                    color = if (snapshot.totalText != null) primary else secondary,
                    fontSize = if (snapshot.totalText != null) WidgetTotalSize else KOiLType.Subtitle,
                    fontWeight = FontWeight.Bold,
                ),
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            Box(
                modifier = GlanceModifier
                    .background(accent)
                    .cornerRadius(12.dp)
                    .padding(horizontal = 12.dp, vertical = 7.dp)
                    .clickable(addRecord),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = context.getString(R.string.koil_widget_add),
                    style = TextStyle(color = onAccent, fontSize = KOiLType.BodySmall, fontWeight = FontWeight.Medium),
                )
            }
        }
    }
}

/** Home-screen host entry: the system launches it through res/xml/month_spend_widget_info.xml. */
class MonthSpendWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MonthSpendWidget()
}

/**
 * Widget main-number font size.
 *
 * Not in [com.llpop.koil.ui.theme.KOiLType]: the widget is a standalone layout in RemoteViews,
 * and its size follows the real height of the home-screen cell, which is not the same constraint as the in-app type scale.
 */
private val WidgetTotalSize = 26.sp
