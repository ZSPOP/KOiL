package com.llpop.koil.data.local.entity

import androidx.room.Entity

/**
 * The local price database (replacing the server-side oil_price_db / koil_price_history)
 * Queries by province + grade + date, for price deviation and display.
 * A pre-set snapshot plus optional updates from public sources (off by default).
 */
@Entity(
    tableName = "koil_prices",
    primaryKeys = ["province", "grade", "effectiveDate"],
)
data class KOiLPriceEntity(
    val province: String,           // province key
    val grade: String,              // fuel grade key
    val effectiveDate: String,      // yyyy-MM-dd (effective date = window day + 1 day)
    val price: Double,              // CNY/L (a stranded window = holding price = the previous window's price)
    val source: String?,            // source URL
    val isVerified: Boolean,        // officially verified
    val isStranded: Boolean = false, // true = stranded window (the window day arrived but the price did not change, not an adjustment)
)
