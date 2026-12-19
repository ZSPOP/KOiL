package com.llpop.koil.data.oil

import androidx.annotation.StringRes
import com.llpop.koil.R

/**
 * Price-source codes stored in the database and compared in logic.
 *
 * The payloads and the price pages speak Chinese labels ("\u817E\u8BAF"); storage and comparisons use the codes below.
 * Display text comes from [labelRes]; never branch on a label.
 */
object SourceCodes {

    const val TENCENT = "tencent"
    const val XXAPI = "xxapi"
    const val RUSEO = "ruseo"
    const val YOUJIA = "youjia"
    const val ABAPI = "abapi"
    const val NDRC = "ndrc"
    const val EIA = "eia"
    const val NONE = "none"

    /** Legacy Chinese source markers seen in stored rows and old backups. */
    private val LEGACY: Map<String, String> = mapOf(
        "\u817E\u8BAF" to TENCENT,
    )

    @StringRes
    fun labelRes(code: String): Int = when (code) {
        TENCENT -> R.string.koil_source_tencent
        XXAPI -> R.string.koil_source_xxapi
        RUSEO -> R.string.koil_source_ruseo
        YOUJIA -> R.string.koil_source_youjia
        ABAPI -> R.string.koil_source_abapi
        NDRC -> R.string.koil_source_ndrc
        EIA -> R.string.koil_source_eia
        else -> R.string.koil_source_unknown
    }

    /** Normalise a stored or legacy source marker to a code; unknown values pass through unchanged. */
    fun normalize(raw: String?): String? {
        val v = raw?.trim().orEmpty()
        if (v.isEmpty()) return null
        return LEGACY[v] ?: v
    }
}
