package com.llpop.koil.data.oil

import com.llpop.koil.util.AppClock
import java.time.LocalDate

/**
 * Adjustment-window date normalization utilities.
 * The next_adjustment returned by the APIs (apizero / abapi) is not consistent; it may be:
 *   - "1998-10-29" / "2026/10/29" / "2026.10.29"
 *   - a full date with the year, using Chinese year/month/day markers (see the patterns below);
 *   - a month-day without the year, same markers;
 *   - a month-day without the year, e.g. "10-29"
 * Output is always yyyy-MM-dd; unparseable input returns null.
 * Without a year the current year is assumed; if the month is earlier than the current month it is taken as next year, but the **inferred result must fall within ±183 days of today**,
 * beyond which it counts as unparseable — otherwise a cached previous window from the API (e.g. "10-29" received in November) would be pushed to the same date next year.
 */
object OilPriceDateUtil {

    /** Allowed span (days) for a year-less inference. Half a year covers "the next window" and blocks the "pushed to next year" error */
    private const val MAX_INFER_DAYS = 183L

    private val PATTERN_ISO = Regex("""(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})""")
    private val PATTERN_CN_FULL = Regex("""(\d{4})\u5E74(\d{1,2})\u6708(\d{1,2})\u65E5""")
    private val PATTERN_CN_SHORT = Regex("""(\d{1,2})\u6708(\d{1,2})\u65E5""")
    private val PATTERN_MD = Regex("""^(\d{1,2})[-/.](\d{1,2})$""")

    fun normalize(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val s = raw.trim()

        // matchEntire (full match) avoids find's partial match swallowing trailing text such as "1998-10-29 ..." (lenient input)
        // The two branches with a year also go through LocalDate.of: string concatenation alone would write "1998-02-30"/"1998-13-01"
        // straight into settings and the price database, and window inference and statistics would drift with it.
        PATTERN_ISO.matchEntire(s)?.let {
            return validated(
                it.groupValues[1].toIntOrNull() ?: return null,
                it.groupValues[2].toIntOrNull() ?: return null,
                it.groupValues[3].toIntOrNull() ?: return null,
            )
        }
        PATTERN_CN_FULL.matchEntire(s)?.let {
            return validated(
                it.groupValues[1].toIntOrNull() ?: return null,
                it.groupValues[2].toIntOrNull() ?: return null,
                it.groupValues[3].toIntOrNull() ?: return null,
            )
        }
        PATTERN_CN_SHORT.matchEntire(s)?.let {
            val mm = it.groupValues[1].toIntOrNull() ?: return null
            val dd = it.groupValues[2].toIntOrNull() ?: return null
            return withYear(mm, dd)
        }
        PATTERN_MD.matchEntire(s)?.let {
            val mm = it.groupValues[1].toIntOrNull() ?: return null
            val dd = it.groupValues[2].toIntOrNull() ?: return null
            return withYear(mm, dd)
        }
        return null
    }

    /**
     * Date with a year: validate the real date before formatting.
     * LocalDate.of rejects pseudo dates such as 30 February, month 13 or month 0; [LocalDate.toString] pads zeros itself,
     * keeping the output format exactly identical to the year-less branch.
     */
    private fun validated(year: Int, mm: Int, dd: Int): String? =
        runCatching { LocalDate.of(year, mm, dd) }.getOrNull()?.toString()

    /**
     * Adds a year to a year-less date.
     *
     * Inferring purely by "month < current month → next year" would push the API's cached **previous window** (e.g. "10-29" received in November)
     * to the same date next year: the home page would show "next adjustment" a year away, and the next normalize would infer the same wrong value again, never self-healing.
     * So an age gate is added: any result beyond [MAX_INFER_DAYS] is unparseable and the caller degrades to another anchor.
     * LocalDate.of also validates the real date, rejecting pseudo dates such as "2-30" that plain concatenation would let through.
     */
    private fun withYear(mm: Int, dd: Int): String? {
        val now = AppClock.todayIn(CN_ZONE)
        val year = if (mm < now.monthValue) now.year + 1 else now.year
        val candidate = runCatching { LocalDate.of(year, mm, dd) }.getOrNull() ?: return null
        val days = java.time.temporal.ChronoUnit.DAYS.between(now, candidate)
        if (days > MAX_INFER_DAYS || days < -MAX_INFER_DAYS) return null
        return candidate.toString()
    }
}
