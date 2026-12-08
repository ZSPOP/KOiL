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
 * 桌面小组件：本月油费 + 当前 92# 价格 + 「记一笔」。
 *
 * 三点取舍：
 * ① 只读本月实付合计与 92# 单价——和首页双栏、月报同一口径（actualAmount / PriceLookup），
 *    不在小组件里另算一套，避免数字对不上；
 * ② 数据在 [provideGlance] 里现查一次，不做实时订阅：桌面不参与 App 生命周期，
 *    订阅会把进程一直留在后台占资源；
 * ③ 点击行为分两层：整卡打开 App 首页，右下按钮直接走「记一笔」（与长按图标快捷方式同一个 action）。
 */
class MonthSpendWidget : GlanceAppWidget() {

    /** 固定尺寸：内容就三行，跟随宿主的 min 尺寸渲染一次即可，不按 cell 变体分支 */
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
        // 未知油号在 PriceLookup 里统一回落 92#，这里直接给定 92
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
    /** 本月还没记账时为 null，界面显示占位文案而不是「¥0.00」 */
    val totalText: String?,
    /** 价格库还没灌到本省数据时为 null */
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

/** 桌面宿主注册入口：系统按 res/xml/month_spend_widget_info.xml 拉起。 */
class MonthSpendWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MonthSpendWidget()
}

/**
 * 小组件主数字字号。
 *
 * 不进 [com.llpop.koil.ui.theme.KOiLType]：小组件是 RemoteViews 里的独立版面，
 * 字号要按桌面格子的实际高度定，和 App 内字阶不是同一套约束。
 */
private val WidgetTotalSize = 26.sp
