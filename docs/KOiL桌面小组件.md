# KOiL 桌面小组件

面向维护者。记录小组件的实现口径，以及 HyperOS 上「为什么找不到」的原因 —— 这个问题排查过一次，写下来省得下次重来。

## 实现

- 组件：Glance 1.2.0，`widget/MonthSpendWidget` + `MonthSpendWidgetReceiver`
- 布局：`res/layout/month_spend_widget.xml`，信息定义 `res/xml/month_spend_widget_info.xml`（minWidth 300dp）
- 展示：本月实付、92# 参考价、最近一次加油的日期与金额，右下「记一笔」直接带 `ACTION_ADD_RECORD` 进新增页
- 数据口径与页面一致：`recordDao.sumActual(本月)`、`PriceLookup.referencePrice(...)`
- 刷新：不订阅 Flow。启动时与每条记录增删改后各调一次 `updateAll`，成员是快照而非实时流
- 配色：`values/colors.xml` 与 `values-night/colors.xml` 两套，用公开的 `ColorProvider(Color(context.getColor(...)))` 取色

## HyperOS 上的入口

HyperOS 把桌面卡片分成两个入口：

| 入口 | 收录条件 |
|---|---|
| 「安卓小部件」 | 原生 AppWidget，免审核，装好即出现 |
| 「MIUI 小部件」 | 需小米侧审核，未过审的第三方卡片不列出 |

所以 KOiL 的小组件**只会在「安卓小部件」里**。这不是漏注册，是审核状态决定的。

## 踩过的坑：不要加 `miuiWidget` 标识

一度在 `AndroidManifest.xml` 的 receiver 上加过 `miuiWidget` / `miuiWidgetVersion`，想让卡片进「MIUI 小部件」。结果是**两个入口都看不到了**：系统认为这是一个待审核的 MIUI 卡片，但审核状态为未通过，于是原生入口也不再列它。

结论：保持纯 Glance AppWidget，不加任何 MIUI 标识。要走「MIUI 小部件」入口，得单独走小米的审核流程，与这里无关。
