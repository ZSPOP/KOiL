package com.llpop.koil.data.oil

/**
 * 「油价多源」快照：DataStore 里存的一行，设置页两颗来源灯和诊断流水都读它。
 *
 * 格式固定为 `锚点:<源> · 今日价:<源>@<yyyy-MM-dd>`；日期可缺省（源不可用时没有日期）。
 * 写入与解析收在同一处：以前解析散在 UI 里用正则猜格式，写入端改一个字就静默失配，
 * 灯和副标题会一起变成"看起来正常其实读不到"。
 */
object OilPriceSourceSnapshot {

    const val KEY_ANCHOR = "锚点"
    const val KEY_LIVE = "今日价"

    /**
     * 上游代号白名单。源名在数据层是给人看的说明串：库里存着「今日油价 youjia.abapi.cn」，
     * 但灯和流水只有位置放一个代号，所以统一收敛到这几个词；认不出来就原样返回。
     * 顺序有意义：`youjia.abapi.cn` 同时命中 youjia 和 abapi，必须 youjia 先。
     */
    private val KNOWN_LABELS = listOf("xxapi", "ruseo", "youjia", "abapi", "ndrc", "eia")

    private const val DATE_SEP = "@"
    private const val CHANNEL_SEP = " · "
    private const val PLACEHOLDER = "—"
    private const val UNAVAILABLE = "不可用"

    /** 单个通道的读法：源代号 + 该源自己的数据日期（可能没有） */
    data class Channel(val name: String?, val date: String?) {
        val isPresent: Boolean get() = name != null

        /** 日期就是今天才算当日价；无日期（不可用）或旧日期都不算 */
        fun freshToday(today: String): Boolean = date != null && date == today
    }

    fun encode(anchor: String?, live: String?, liveDate: String?): String = buildString {
        append(KEY_ANCHOR).append(':').append(shortName(anchor) ?: PLACEHOLDER)
        append(CHANNEL_SEP)
        append(KEY_LIVE).append(':').append(shortName(live) ?: UNAVAILABLE)
        if (!liveDate.isNullOrBlank()) append(DATE_SEP).append(liveDate)
    }

    /**
     * 从快照里取某个通道。历史格式（`今日价:xx（date 滞后）`）没有日期段，
     * 括号里的运维口气也去掉——滞后已由灯和徽章表达，不该再念给用户。
     */
    fun parse(raw: String, key: String): Channel {
        val segment = raw.split("·")
            .map { it.trim() }
            .firstOrNull { it.startsWith(key) }
            ?: return Channel(null, null)
        val payload = segment.substringAfter(":", "").trim()
        val date = payload.substringAfter(DATE_SEP, "").trim().takeIf { it.isNotBlank() }
        val name = shortName(payload.substringBefore(DATE_SEP))
        return Channel(name, date)
    }

    /** 把「今日油价 youjia.abapi.cn」这类说明串收敛成一个代号；认不出就返回清洗后的原文 */
    private fun shortName(raw: String?): String? {
        val name = raw.clean() ?: return null
        return KNOWN_LABELS.firstOrNull { name.contains(it, ignoreCase = true) } ?: name
    }

    /**
     * 去掉源名后面的括号注脚（`（date 滞后）` 这类运维口气），并过滤占位符。
     * 不用正则：原始字符串里的 `$` 会被当成模板起始，反而要再套一层转义，不如直接找括号位置。
     */
    private fun String?.clean(): String? {
        val raw = this?.trim().orEmpty()
        val cut = listOf(raw.indexOf('（'), raw.indexOf('('))
            .filter { it >= 0 }
            .minOrNull()
        val name = (if (cut != null) raw.substring(0, cut) else raw).trim()
        return name.takeIf { it.isNotBlank() && it != PLACEHOLDER && it != UNAVAILABLE }
    }
}
