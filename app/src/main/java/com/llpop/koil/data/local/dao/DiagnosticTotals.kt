package com.llpop.koil.data.local.dao

/**
 * Column projection of [KOiLRecordDao.diagnosticTotals]: counts and bounds only, never a record.
 */
data class DiagnosticTotals(
    val count: Int,
    val earliest: String?,
    val latest: String?,
    val months: Int,
)
