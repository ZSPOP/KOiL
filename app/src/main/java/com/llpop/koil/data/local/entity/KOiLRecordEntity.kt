package com.llpop.koil.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * The fuel-record table (matching the web koil_record, with unified KOiL naming)
 * Only the 11 base fields are stored; derived fields (distance/oilConsumption/priceDeviation and so on)
 * are computed by the algorithm at query time and never persisted.
 */
@Entity(
    tableName = "koil_record",
    indices = [
        Index(value = ["reoilDate", "mileage"], unique = true),
        Index("reoilDate"),
    ]
)
data class KOiLRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val reoilDate: String,          // yyyy-MM-dd
    val mileage: Double,            // odometer reading for this fill, km
    val oilAmount: Double,          // fuel volume, L
    val payableAmount: Double,      // payable amount, CNY
    val actualAmount: Double,       // amount actually paid, CNY
    val oilPrice: Double?,          // fuel price, CNY/L
    val oilGrade: String?,          // grade 92/95/98/0
    val province: String?,          // province
    val source: String?,            // entry_page / backfill_modal
    /**
     * Full-tank flag: "the tank is full after this fill" (the nozzle clicked off), independent of how much was added —
     * 25L can be a full tank (topping 40L up to the click) and 60L may not be full.
     * Consumption is settled only over "full tank → full tank" intervals (see DerivedCalculator's anchor state machine).
     * The column exists from table creation with DEFAULT 1 (default basis: a record counts as a full tank).
     */
    @ColumnInfo(defaultValue = "1") val isFullTank: Boolean = true,
)
