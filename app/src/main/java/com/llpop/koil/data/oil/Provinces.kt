package com.llpop.koil.data.oil

import androidx.annotation.StringRes
import com.llpop.koil.R

/**
 * Province storage codes for the 31 provincial-level regions (HK, Macao and Taiwan excluded).
 *
 * A code, not a name, is what the database, DataStore and exported files carry: `GD` for Guangdong. The Chinese short name only
 * survives in [apiName], because the price endpoints take it verbatim (`chart-data.php?province=\u5E7F\u4E1C`) and return it in payloads.
 * Keep that table byte-exact: one wrong character makes that province's price permanently unfindable, with no error raised.
 */
object Provinces {

    /** Canonical order, also the picker order. Do not reorder: CSV import maps by name, the picker by index. */
    val ALL: List<String> = listOf(
        "GD", "BJ", "SH", "JS", "ZJ", "SD", "SC", "HB", "HN",
        "HA", "HE", "FJ", "AH", "JX", "LN", "SN", "YN", "GX",
        "CQ", "TJ", "SX", "GZ", "HL", "JL", "GS", "NM",
        "XJ", "HI", "NX", "QH", "XZ",
    )

    private val SET = ALL.toSet()

    /** Storage code -> Chinese short name. API contract, never translated. */
    private val API_NAME: Map<String, String> = mapOf(
        "GD" to "\u5E7F\u4E1C", "BJ" to "\u5317\u4EAC", "SH" to "\u4E0A\u6D77", "JS" to "\u6C5F\u82CF", "ZJ" to "\u6D59\u6C5F",
        "SD" to "\u5C71\u4E1C", "SC" to "\u56DB\u5DDD", "HB" to "\u6E56\u5317", "HN" to "\u6E56\u5357", "HA" to "\u6CB3\u5357",
        "HE" to "\u6CB3\u5317", "FJ" to "\u798F\u5EFA", "AH" to "\u5B89\u5FBD", "JX" to "\u6C5F\u897F", "LN" to "\u8FBD\u5B81",
        "SN" to "\u9655\u897F", "YN" to "\u4E91\u5357", "GX" to "\u5E7F\u897F", "CQ" to "\u91CD\u5E86", "TJ" to "\u5929\u6D25",
        "SX" to "\u5C71\u897F", "GZ" to "\u8D35\u5DDE", "HL" to "\u9ED1\u9F99\u6C5F", "JL" to "\u5409\u6797", "GS" to "\u7518\u8083",
        "NM" to "\u5185\u8499\u53E4", "XJ" to "\u65B0\u7586", "HI" to "\u6D77\u5357", "NX" to "\u5B81\u590F", "QH" to "\u9752\u6D77",
        "XZ" to "\u897F\u85CF",
    )

    /** Storage code -> display name resource. */
    @StringRes
    fun labelRes(code: String): Int = when (code) {
        "GD" -> R.string.koil_province_gd
        "BJ" -> R.string.koil_province_bj
        "SH" -> R.string.koil_province_sh
        "JS" -> R.string.koil_province_js
        "ZJ" -> R.string.koil_province_zj
        "SD" -> R.string.koil_province_sd
        "SC" -> R.string.koil_province_sc
        "HB" -> R.string.koil_province_hb
        "HN" -> R.string.koil_province_hn
        "HA" -> R.string.koil_province_ha
        "HE" -> R.string.koil_province_he
        "FJ" -> R.string.koil_province_fj
        "AH" -> R.string.koil_province_ah
        "JX" -> R.string.koil_province_jx
        "LN" -> R.string.koil_province_ln
        "SN" -> R.string.koil_province_sn
        "YN" -> R.string.koil_province_yn
        "GX" -> R.string.koil_province_gx
        "CQ" -> R.string.koil_province_cq
        "TJ" -> R.string.koil_province_tj
        "SX" -> R.string.koil_province_sx
        "GZ" -> R.string.koil_province_gz
        "HL" -> R.string.koil_province_hl
        "JL" -> R.string.koil_province_jl
        "GS" -> R.string.koil_province_gs
        "NM" -> R.string.koil_province_nm
        "XJ" -> R.string.koil_province_xj
        "HI" -> R.string.koil_province_hi
        "NX" -> R.string.koil_province_nx
        "QH" -> R.string.koil_province_qh
        "XZ" -> R.string.koil_province_xz
        else -> R.string.koil_province_unknown
    }

    /**
     * Storage code -> the Chinese short name the endpoints expect.
     *
     * A code outside [ALL] falls back to Guangdong on purpose: a price request with an unknown province used to fail
     * silently, and one wrong row about Guangdong is far easier to notice than a blank library. If a province's price
     * ever looks permanently identical to Guangdong's, this fallback is the first suspect - validate with [isValid]
     * before calling here.
     */
    fun apiName(code: String): String = API_NAME[code] ?: API_NAME.getValue("GD")

    /** Whether a value is a supported storage code (location / import validation). */
    fun isValid(code: String?): Boolean = code != null && code in SET

    /** Chinese short name -> storage code. Used by payload parsing and legacy import normalisation. */
    fun fromApiName(name: String?): String? {
        val n = name?.trim().orEmpty()
        if (n.isEmpty()) return null
        API_NAME.entries.firstOrNull { it.value == n }?.let { return it.key }
        // Legacy: a value already in code form passes straight through
        return n.takeIf { it in SET }
    }

    /** Legacy rows, DataStore values and old CSV/backup files carry Chinese names; normalise them to codes on read. */
    fun normalize(raw: String?): String? = fromApiName(raw)
}
