package com.llpop.koil.data.oil

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Parsing and merging of the EIA "WPSR spot price table" JSON endpoint (pure functions, no network, no state, easy to unit-test).
 *
 * Why this class exists: the same EIA Brent spot data is published through two channels whose **rhythms are out of sync**.
 * - `api.eia.gov/v2/petroleum/pri/spt` (what the app used): measured frozen at 2026-11-03;
 * - `www.eia.gov/petroleum/prices/data/12_series/D/PET_PRI_SPT_S1_D.json` (the WPSR page's own XHR):
 *   already at 2026-11-06 at the same moment, published every workday.
 *
 * Both channels use series `RBRTE` and USD/bbl, **no definitional gap** — v2 is simply slower.
 * So this class does two things only: parse the latest 6 trading days and overlay them by date on top of the v2 history.
 *
 * No forward-fill: a closed EIA session should have no record; repeating an old close would artificially flatten volatility.
 */
internal object KOiLEiaSpotTableParser {

    /** Page-internal endpoint: about 2 KB, application/json, no key, no WAF (measured 200 on a direct call) */
    const val URL = "https://www.eia.gov/petroleum/prices/data/12_series/D/PET_PRI_SPT_S1_D.json"

    private const val SERIES_KEY = "RBRTE"

    /** Fixed description columns before the price columns: indent class name, display name, year range */
    private const val DESC_COLUMNS = 3

    /** thead is `MM/dd/yy`; two-digit years count from 2000 (this EIA series starts in 1987 and cannot collide with 19xx) */
    private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM/dd/yy", Locale.US)

    /** The top-level `release_date` is `M/d/yyyy`, month and day unpadded (measured `11/9/2026`, not `11/09/2026`) */
    private val RELEASE_DATE_FORMAT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("M/d/yyyy", Locale.US)

    /**
     * Incremental data plus the official release date.
     *
     * [releaseDate] is the date EIA **published this batch**, not the "data through" date — the two often differ by a few days:
     * the batch published on 11-09 ends at 11-06. Reporting them separately lets the UI say "through 11-06 · source published 11-09"
     * so users can tell "the source is this slow" from "the app is stuck".
     */
    data class EiaSpotTable(
        val points: List<Pair<String, Double>>,
        val releaseDate: String? = null,
    )

    /**
     * Parses the JSON. Any structural anomaly returns an empty table — no exceptions, no misaligned data:
     * a misaligned date-price pair would quietly corrupt the forecast, far worse than adding no data.
     */
    fun parse(body: String): List<Pair<String, Double>> = parseWithMeta(body).points

    /**
     * Same as [parse] but also returns the official release date.
     *
     * The release date is nulled when it fails any of three checks — only that field is dropped, never the data:
     * 1. the field is missing / not a valid `M/d/yyyy`;
     * 2. not a single price point parsed (there is no "batch" for the date to refer to);
     * 3. the release date precedes the last data day (a release cannot predate its data; if it does, the field's meaning has changed
     *    and showing it verbatim would present an unknown as a specific date).
     */
    fun parseWithMeta(body: String): EiaSpotTable {
        val root = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject
            ?: return EiaSpotTable(emptyList())
        val thead = (root["thead"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.content }
            .orEmpty()
        if (thead.isEmpty()) return EiaSpotTable(emptyList())

        // Rows are found by key, not by array index: once EIA reorders tbody rows (grouped by section) an index would take the WTI row
        val row = (root["tbody"] as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            ?.firstNotNullOfOrNull { (it["data"] as? JsonObject)?.get(SERIES_KEY) as? JsonArray }
            ?: return EiaSpotTable(emptyList())

        // The leading DESC_COLUMNS entries are fixed [indent class name, display name, year range] and prices follow,
        // so the number of price columns must equal thead's.
        // Structure is judged on "shape", never on "values" — that was the previous version's bug:
        // it used "the last N entries all parse" to judge alignment, so a single `n/a` among 6 days
        // dropped the whole RBRTE row as misaligned and the app stayed on the old date — worse than not fixing it (missing one day ≠ losing everything).
        if (row.size != DESC_COLUMNS + thead.size) return EiaSpotTable(emptyList())
        // Description columns must never be prices. If even "indent_0 / Brent - Europe / 1987 - 2026" turned numeric,
        // the column order has changed, positional reads are bound to misalign, and the whole row is dropped
        val descIsText = row.subList(0, DESC_COLUMNS).none { cell ->
            (cell as? JsonPrimitive)?.content?.toDoubleOrNull() != null
        }
        if (!descIsText) return EiaSpotTable(emptyList())
        val values = row.subList(DESC_COLUMNS, row.size)

        val points = thead.indices
            .mapNotNull { i ->
                val date = runCatching { LocalDate.parse(thead[i].trim(), DATE_FORMAT).toString() }
                    .getOrNull() ?: return@mapNotNull null
                // Empty string / non-numeric / non-finite / ≤0 skips only that day, never the whole row: one missing day must not invalidate the increment
                val value = (values[i] as? JsonPrimitive)?.content?.toDoubleOrNull()
                    ?: return@mapNotNull null
                if (!value.isFinite() || value <= 0) null else date to value
            }
            .distinctBy { it.first }
            .sortedBy { it.first }

        return EiaSpotTable(points, releaseDateOf(root, points))
    }

    /** Reads the top-level `release_date`, validates it against the three invariants above and returns null when violated */
    private fun releaseDateOf(
        root: JsonObject,
        points: List<Pair<String, Double>>,
    ): String? {
        val raw = (root["release_date"] as? JsonPrimitive)?.content?.trim().orEmpty()
        val released = runCatching { LocalDate.parse(raw, RELEASE_DATE_FORMAT).toString() }
            .getOrNull() ?: return null
        return resolveReleaseDate(released, points)
    }

    /**
     * Validates the release date against the **final point set**: a release cannot precede the last day of that set, otherwise null.
     *
     * Why validate again when [parseWithMeta] already did: there it checks the increment table's **own** `points`,
     * while the caller attaches the release date to the merged "v2 history + increment" set. If v2 is newer
     * (increment ends 11-06, v2 already at 11-10, `release_date` is 11-09), the increment's self-check passes
     * but the merge would show the contradictory "through 11-10 · source published 11-09".
     * The invariant belongs to the final result, not to an intermediate one, so it must be checked again after merging.
     *
     * Precondition: [points] is ascending by date (guaranteed by both [merge] and [parseWithMeta]).
     */
    fun resolveReleaseDate(
        releaseDate: String?,
        points: List<Pair<String, Double>>,
    ): String? {
        if (releaseDate.isNullOrBlank() || points.isEmpty()) return null
        val released = runCatching { LocalDate.parse(releaseDate).toString() }.getOrNull()
            ?: return null
        return released.takeIf { it >= points.last().first }
    }

    /**
     * Overlays the increment onto the history by date.
     *
     * It overwrites only the days the JSON carries and **never rewrites v2's full history**: when EIA revises old values,
     * backtests (reading a fixed CSV) and production would quietly diverge, and the more is overwritten the harder the difference is to explain.
     * Dates present in the increment but missing from v2 are appended — that is exactly why this channel exists.
     */
    fun merge(
        base: List<Pair<String, Double>>,
        overrides: List<Pair<String, Double>>,
    ): List<Pair<String, Double>> {
        if (overrides.isEmpty()) return base.sortedBy { it.first }
        val byDate = LinkedHashMap<String, Double>(base.size + overrides.size)
        base.forEach { byDate[it.first] = it.second }
        overrides.forEach { byDate[it.first] = it.second }
        return byDate.entries.sortedBy { it.key }.map { it.key to it.value }
    }
}
