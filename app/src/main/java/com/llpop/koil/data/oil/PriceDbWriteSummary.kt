package com.llpop.koil.data.oil

import org.json.JSONArray
import org.json.JSONObject

/**
 * Granular write breakdown stored with each sync-history entry.
 *
 * Counts are grouped by the final effect of one run:
 * - [added]: rows that did not exist before the run and were inserted as real adjustments or verified records.
 * - [fixed]: existing stranded/wrong rows deleted and rebuilt as real adjustments.
 * - [holding]: new stranded holding rows inserted for a no-change round.
 */
data class PriceDbWriteSummary(
    val added: Int = 0,
    val fixed: Int = 0,
    val holding: Int = 0,
    val failedProvinces: List<PriceDbFailedProvince> = emptyList(),
    val byProvince: List<PriceDbProvinceBreakdown> = emptyList(),
    val byGrade: List<PriceDbGradeBreakdown> = emptyList(),
) {
    val total: Int get() = added + fixed + holding

    fun toJson(): JSONObject = JSONObject()
        .put("added", added)
        .put("fixed", fixed)
        .put("holding", holding)
        .put(
            "failedProvinces",
            JSONArray().apply {
                failedProvinces.forEach { failure ->
                    put(
                        JSONObject()
                            .put("province", failure.province)
                            .put("reason", failure.reason),
                    )
                }
            },
        )
        .put(
            "byProvince",
            JSONArray().apply {
                byProvince.forEach { item ->
                    put(
                        JSONObject()
                            .put("province", item.province)
                            .put("added", item.added)
                            .put("fixed", item.fixed)
                            .put("holding", item.holding),
                    )
                }
            },
        )
        .put(
            "byGrade",
            JSONArray().apply {
                byGrade.forEach { item ->
                    put(
                        JSONObject()
                            .put("grade", item.grade)
                            .put("added", item.added)
                            .put("fixed", item.fixed)
                            .put("holding", item.holding),
                    )
                }
            },
        )

    companion object {
        /** Parses a persisted breakdown; null means the entry predates granular history details. */
        fun fromJson(raw: JSONObject?): PriceDbWriteSummary? {
            if (raw == null) return null
            val failures = buildList {
                val arr = raw.optJSONArray("failedProvinces") ?: return@buildList
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val province = item.optString("province")
                    val reason = item.optString("reason")
                    if (province.isNotBlank()) add(PriceDbFailedProvince(province, reason))
                }
            }
            val provinces = buildList {
                val arr = raw.optJSONArray("byProvince") ?: return@buildList
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val province = item.optString("province")
                    if (province.isBlank()) continue
                    add(
                        PriceDbProvinceBreakdown(
                            province = province,
                            added = item.optInt("added"),
                            fixed = item.optInt("fixed"),
                            holding = item.optInt("holding"),
                        ),
                    )
                }
            }
            val grades = buildList {
                val arr = raw.optJSONArray("byGrade") ?: return@buildList
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val grade = item.optString("grade")
                    if (grade.isBlank()) continue
                    add(
                        PriceDbGradeBreakdown(
                            grade = grade,
                            added = item.optInt("added"),
                            fixed = item.optInt("fixed"),
                            holding = item.optInt("holding"),
                        ),
                    )
                }
            }
            return PriceDbWriteSummary(
                added = raw.optInt("added"),
                fixed = raw.optInt("fixed"),
                holding = raw.optInt("holding"),
                failedProvinces = failures,
                byProvince = provinces,
                byGrade = grades,
            )
        }
    }
}

data class PriceDbFailedProvince(
    val province: String,
    val reason: String,
)

data class PriceDbProvinceBreakdown(
    val province: String,
    val added: Int = 0,
    val fixed: Int = 0,
    val holding: Int = 0,
)

data class PriceDbGradeBreakdown(
    val grade: String,
    val added: Int = 0,
    val fixed: Int = 0,
    val holding: Int = 0,
)

/** Stable failure-reason codes stored in history; the UI owns their localized labels. */
object PriceDbWriteFailureReason {
    const val EMPTY_SOURCE = "empty_source"
    const val EXCEPTION = "exception"
}
