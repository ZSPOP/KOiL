package com.llpop.koil.domain.logic

/**
 * Trend-chart sampling (pure functions, unit-test friendly).
 *
 * When there are more records than [maxPoints], points are taken at even intervals and the **last record is kept explicitly**:
 * `derived[(i * step).toInt()]` never reaches the tail, so the trend chart would stop at the second-to-last point,
 * which contradicts the "keep both ends" policy.
 */
object TrendSampler {

    /**
     * @param items Data already sorted in ascending time order
     * @param maxPoints Maximum number of points kept (at least 2, so both ends are reachable)
     */
    fun <T> sample(items: List<T>, maxPoints: Int): List<T> {
        require(maxPoints >= 2) { "maxPoints must be >= 2" }
        if (items.size <= maxPoints) return items

        val step = (items.size - 1).toDouble() / (maxPoints - 1)
        // LinkedHashSet de-duplicates while preserving order: extreme parameters could make truncation produce duplicate indices
        val indices = LinkedHashSet<Int>(maxPoints)
        for (i in 0 until maxPoints - 1) {
            indices.add((i * step).toInt().coerceIn(0, items.size - 1))
        }
        indices.add(items.size - 1)
        return indices.map { items[it] }
    }
}
