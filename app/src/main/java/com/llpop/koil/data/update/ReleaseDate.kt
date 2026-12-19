package com.llpop.koil.data.update

/**
 * Converts the compile-time ISO date (`2026-11-15`) into the display string on the About page.
 *
 * English (and every non-Chinese locale) keeps the language-neutral ISO form (`2026-11-15`).
 * Chinese locales read the date in their own order (year, month, day, each followed by its unit character) with
 * **no zero padding** on month and day: the numeric ISO form only pads to keep the column from jittering,
 * while the Chinese form is prose and padding reads as a machine timestamp.
 *
 * A parse failure returns the input **unchanged**: the About page is static information, so showing a raw ISO string
 * is better than a blank on that line (if a hardcoded value changes format and nobody updates the parser, the worst case is ugliness, not an empty gap).
 */
fun formatReleaseDate(iso: String, chinese: Boolean = false): String {
    val parts = iso.split("-")
    if (parts.size != 3) return iso
    val year = parts[0].toIntOrNull() ?: return iso
    val month = parts[1].toIntOrNull() ?: return iso
    val day = parts[2].toIntOrNull() ?: return iso
    if (month !in 1..12 || day !in 1..31) return iso
    // The Chinese form is prose: unpadded numbers, in year-month-day order
    if (chinese) return "%d\u5E74%d\u6708%d\u65E5".format(year, month, day)
    // ISO form: identical in every language, so the About page cannot disagree with itself after a locale switch
    return "%d-%02d-%02d".format(year, month, day)
}
