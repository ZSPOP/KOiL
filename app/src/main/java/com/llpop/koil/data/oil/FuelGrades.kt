package com.llpop.koil.data.oil

import androidx.annotation.StringRes
import com.llpop.koil.R

/**
 * Fuel grade storage codes.
 *
 * The database, CSV files and backups carry the code (`92`), never the label (`92\u53F7\u6C7D\u6CB9`): the label is display text and
 * belongs to the resource layer. [apiLabel] is the form the upstream payloads use, kept for parsing and for the API contract.
 * A wrong code makes the grade unfindable without raising any error, so call sites must go through this object only.
 */
object FuelGrades {

    const val GAS92 = "92"
    const val GAS95 = "95"
    const val GAS98 = "98"
    const val DIESEL0 = "0"

    /** Canonical order: the four cells on the price page read in this order. */
    val ALL: List<String> = listOf(GAS92, GAS95, GAS98, DIESEL0)

    private val SET = ALL.toSet()

    /** Code -> upstream label. API contract, never translated. */
    private val API_LABEL: Map<String, String> = mapOf(
        GAS92 to "92\u53F7\u6C7D\u6CB9",
        GAS95 to "95\u53F7\u6C7D\u6CB9",
        GAS98 to "98\u53F7\u6C7D\u6CB9",
        DIESEL0 to "0\u53F7\u67F4\u6CB9",
    )

    @StringRes
    fun labelRes(code: String): Int = when (code) {
        GAS92 -> R.string.koil_grade_92
        GAS95 -> R.string.koil_grade_95
        GAS98 -> R.string.koil_grade_98
        DIESEL0 -> R.string.koil_grade_0
        else -> R.string.koil_grade_unknown
    }

    /**
     * Code -> the shorthand the segmented tab row shows (`92#`).
     *
     * Four equal tabs on a 360dp screen leave room for about four glyphs, so a full label (`92\u53F7\u6C7D\u6CB9` / `92\u7121\u925B\u6C7D\u6CB9`)
     * would be cut to "92..." in every language. The full name stays everywhere else: cards, lists and notifications.
     */
    @StringRes
    fun tabLabelRes(code: String): Int = when (code) {
        GAS92 -> R.string.koil_grade_92_tab
        GAS95 -> R.string.koil_grade_95_tab
        GAS98 -> R.string.koil_grade_98_tab
        DIESEL0 -> R.string.koil_grade_0_tab
        else -> R.string.koil_grade_unknown
    }

    /** Code -> upstream label; unknown codes fall back to 92 so a request never carries a bare code. */
    fun apiLabel(code: String): String = API_LABEL[code] ?: API_LABEL.getValue(GAS92)

    fun isValid(code: String?): Boolean = code != null && code in SET

    /** Upstream label or legacy stored label -> storage code; a value already in code form passes through. */
    fun normalize(raw: String?): String? {
        val v = raw?.trim().orEmpty()
        if (v.isEmpty()) return null
        if (v in SET) return v
        return API_LABEL.entries.firstOrNull { it.value == v }?.key
    }
}
