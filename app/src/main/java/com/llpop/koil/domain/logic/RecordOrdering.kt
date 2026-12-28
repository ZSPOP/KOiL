package com.llpop.koil.domain.logic

import com.llpop.koil.data.local.entity.KOiLRecordEntity

/**
 * The **single chronological policy** for fuel records: ascending (reoilDate, mileage, id).
 *
 * The date remains the cross-day boundary. Inside one date, mileage is the physical refuel order because the
 * odometer is expected to increase between fills. The id is only a deterministic tie-breaker; the unique index
 * normally prevents two stored rows from sharing the same date and mileage.
 *
 * This also covers out-of-order backfill: a smaller same-day mileage can be inserted after a larger one without
 * making insertion id the derivation order. Imported dirty data with a same-day rollback is ordered by mileage too;
 * cross-day date order is never overridden by mileage.
 *
 * Every place that "reads records in chronological order" (overview derivation, CSV export, manual backup, cloud-sync push)
 * must go through here instead of writing its own sortedBy.
 */
fun Iterable<KOiLRecordEntity>.inChronologicalOrder(): List<KOiLRecordEntity> =
    sortedWith(
        compareBy<KOiLRecordEntity> { it.reoilDate }
            .thenBy { it.mileage }
            .thenBy { it.id },
    )
