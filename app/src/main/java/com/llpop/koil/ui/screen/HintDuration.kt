package com.llpop.koil.ui.screen

/**
 * How long a result notice stays on screen. The rule is about consequence, not about which feature raised it:
 *
 * - **Long (10s, with the × button)**: failures (the user must read what went wrong before it is gone) and successes
 *   carrying a number or a path worth reading (rows restored / exported, first-upload count).
 * - **Short (4s)**: everything else — plain confirmations and no-op results ("nothing new", "saved, connection fine"),
 *   where the page already shows the outcome and the hint is only an acknowledgement.
 *
 * The rule lives in one place so a whole feature cannot be 10s regardless of outcome, which is how the oil-price
 * refresh used to stay 10s even for "nothing new".
 */
internal fun noticeNeedsLongRead(key: String): Boolean {
    val k = key.substringBefore(':')
    // Failures: the user has to know why nothing happened
    if (k in FAILURES) return true
    // Successes carrying a number or a path worth reading
    return k in INFORMATIVE_SUCCESSES
}

private val FAILURES = setOf(
    "pdb_update_failed", "export_failed", "parse_failed", "cannot_read", "file_empty",
    "missing_columns", "missing_columns_encoding", "import_failed",
    "restore_failed", "backup_failed", "backup_corrupt", "restore_corrupt",
    "config_test_failed", "sync_auth_disabled",
    "reconcile_failed", "reconcile_stale_retry", "local_backup_broken", "reconcile_stale",
    "forecast_failed",
)

private val INFORMATIVE_SUCCESSES = setOf(
    "pdb_update_ok", "forecast_updated", "records_exported", "import_done", "restore_done", "backup_done",
    "first_upload",
)
