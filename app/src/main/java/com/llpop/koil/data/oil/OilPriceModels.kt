package com.llpop.koil.data.oil

/**
 * Live fuel-price fetching models (mirrors the Web oil-price.service.ts OilPriceInfo/OilPriceResponse).
 */

/** One fuel-price entry (per grade) */
data class OilPriceInfo(
    val grade: String,          // "92" / "95" / "98" / "0"
    val gradeCode: String,      // storage code, e.g. "92"
    val price: Double,          // CNY/litre
    val updateDate: String,     // yyyy-MM-dd
    val source: String,         // source name
    /**
     * This round's change for this grade (CNY/litre); only the live source (xxapi) provides it, the youjia curve has no such field.
     *
     * With it, "did this round really adjust" is a direct call: `[change] ≈ 0` the day after a window means stranded,
     * otherwise it adjusted. Without it, only "sampled price vs latest database price" can guess,
     * and once the source itself lags (youjia pushes the date to today 1–2 days late while the price does not move),
     * a genuine change is misjudged as stranded (measured: the official price dropped 645 CNY/tonne at 24:00 on 11-12, the site still showed 8.91 on 11-13).
     */
    val change: Double? = null,
)

/** Fetch result for one province (error is non-empty when success=false) */
data class OilPriceResponse(
    val success: Boolean,
    val province: String? = null,
    val updateDate: String? = null,
    val nextAdjustment: String? = null,
    // forecast/nextAdjustDate/direction/confidence were removed together with apizero (the dedicated forecast API is gone);
    // the predicted magnitude always comes from the local EIA/Tencent estimate (CrudeOilEstimator) and window days always from the local window calendar.
    val error: String? = null,
    val data: List<OilPriceInfo> = emptyList(),
    /**
     * Same-day prices for every province nationwide (province short name → 4 grades), filled only by the live source (xxapi); empty for youjia.
     *
     * Why: a nationwide response already carries 31 provinces, and the cross-day correction (`reconcileLatestWindow`) needs per-province alignment with records
     * mistakenly written as "stranded" — using it costs zero extra network requests.
     */
    val siblings: Map<String, List<OilPriceInfo>> = emptyMap(),
)

/** Aggregate result of one check-and-update run (mirrors Web OilPriceDbUpdateResponse) */
data class OilPriceSyncResult(
    val success: Boolean,
    /**
     * This run's verdict (structured).
     *
     * It used to be a hand-built Chinese sentence written straight into DataStore as the "last check result" — the UI never read it,
     * so users only saw a timestamp and no verdict. Structured now: the UI translates it into three languages
     * and persistence stores [PriceDbOutcome.encode].
     */
    val outcome: PriceDbOutcome,
    val newAdjustments: Int = 0,
    val newRecords: Int = 0,
    /** Granular write breakdown for the persistent sync-history detail view. */
    val writeSummary: PriceDbWriteSummary = PriceDbWriteSummary(),
    val latestDate: String? = null,
    val strandedWindowDate: String? = null,
    val nextAdjustment: String? = null,
)

/** Deviation pre-check result (mirrors Web checkPriceDeviation) */
data class DeviationCheckResult(
    val hasDeviation: Boolean,
    val actualUnitPrice: Double,
    val referencePrice: Double? = null,
    val referenceDate: String? = null,
    val deviationPercent: Double? = null,
    val thresholdPercent: Double,
    val pendingAfter: Boolean = false,
    val isLatestVerified: Boolean = false,
)
