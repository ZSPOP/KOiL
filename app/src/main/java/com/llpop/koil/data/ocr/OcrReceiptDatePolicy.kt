package com.llpop.koil.data.ocr

import java.time.LocalDate

internal enum class OcrReceiptDateKind {
    TODAY,
    PAST,
    FUTURE,
    UNKNOWN,
}

internal fun classifyReceiptDate(value: String?, today: LocalDate): OcrReceiptDateKind {
    if (value.isNullOrBlank()) return OcrReceiptDateKind.UNKNOWN
    val date = runCatching { LocalDate.parse(value) }.getOrNull()
        ?: return OcrReceiptDateKind.UNKNOWN
    return when {
        date.isEqual(today) -> OcrReceiptDateKind.TODAY
        date.isBefore(today) -> OcrReceiptDateKind.PAST
        else -> OcrReceiptDateKind.FUTURE
    }
}
