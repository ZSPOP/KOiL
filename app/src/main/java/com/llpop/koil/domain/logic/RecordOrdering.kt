package com.llpop.koil.domain.logic

import com.llpop.koil.data.local.entity.KOiLRecordEntity

/**
 * The **single chronological policy** for fuel records: ascending (reoilDate, id).
 *
 * Why the id is mandatory: the DAO's `observeAll()` is `ORDER BY reoilDate DESC, id DESC`,
 * so a plain `sortedBy { reoilDate }` is a stable sort that keeps same-day records in **descending** id order;
 * `DerivedCalculator` uses the previous neighbour in the list to compute the mileage segment, and a reversed order turns two normal same-day refuels
 * into negative mileage (a false "odometer rollback") and drops the consumption of the later record.
 * Several refuels on one day, backfilled records and same-day rows from CSV/backup imports all hit this.
 *
 * Every place that "reads records in chronological order" (overview derivation, CSV export, manual backup, cloud-sync push)
 * must go through here instead of writing its own sortedBy.
 */
fun Iterable<KOiLRecordEntity>.inChronologicalOrder(): List<KOiLRecordEntity> =
    sortedWith(compareBy<KOiLRecordEntity> { it.reoilDate }.thenBy { it.id })
