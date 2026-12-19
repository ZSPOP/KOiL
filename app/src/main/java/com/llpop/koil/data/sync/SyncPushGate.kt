package com.llpop.koil.data.sync

/**
 * Whether the periodic worker may push on this run.
 *
 * It is a top-level function because the Worker itself needs a WorkManager environment and cannot run in a JVM unit test,
 * while "may this run push" is the only decision here that can be wrong — and the cost of getting it wrong is visible:
 * pushing before the user has chosen on the reconciliation panel overwrites the cloud, and pushing on a corrupt cloud
 * spins a request every cycle that can never succeed.
 *
 * Every parameter is read from storage by the caller, so this function stays free of Android types.
 *
 * @param configured the sync target is complete and the master switch is on ([CloudSyncManager.isConfigured] already folds both in)
 * @param firstPairDone the user has settled the first pairing on the panel; until then an automatic push would merge and write back
 *        both sides before anyone chose, retiring the three panel options
 * @param lastStatus the stored status key; [CloudSyncManager.STATUS_FAIL_CORRUPT] means the cloud file cannot be read, so a push can
 *        only fail again — the user has to decide on the panel first
 * @param lastPushAt epoch millis of the last push (0 = never), used for the same rate gate the change trigger obeys
 * @param now epoch millis at the moment the worker starts
 */
internal fun shouldWorkerPush(
    configured: Boolean,
    firstPairDone: Boolean,
    lastStatus: String,
    lastPushAt: Long,
    now: Long,
): Boolean {
    if (!configured || !firstPairDone) return false
    if (lastStatus == CloudSyncManager.STATUS_FAIL_CORRUPT) return false
    // Reuses the change trigger's gate rather than a second interval constant: one throttle, one place to change it
    return CloudSyncManager.pushWaitMs(lastPushAt, now) <= 0L
}
