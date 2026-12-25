package com.llpop.koil.data.oil

/**
 * Machine-readable reasons for a failed price check.
 *
 * The data layer never produces a sentence any more: the cached outcome is rendered on the settings page, so a Chinese or
 * English phrase built down here would surface on every other language unchanged. Exceptions are logged in full at the
 * throw site; only the code travels.
 */
object PriceDbFailure {
    const val NETWORK = "network"
    const val PAYLOAD = "payload"
    const val DATE = "date"
    const val NO_ROW = "no_row"
    const val EXCEPTION = "exception"
    const val UNKNOWN = "unknown"
}
