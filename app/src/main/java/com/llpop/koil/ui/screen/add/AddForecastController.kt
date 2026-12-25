package com.llpop.koil.ui.screen.add

import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.oil.CrudeOilEstimate
import com.llpop.koil.data.oil.CrudeOilEstimator
import com.llpop.koil.data.oil.ForecastRefreshPolicy
import com.llpop.koil.data.oil.ForecastSnapshot
import com.llpop.koil.data.oil.FuelGrades
import com.llpop.koil.data.oil.KOiLUsdCnyRateRepository
import com.llpop.koil.data.oil.SingleDayReason
import com.llpop.koil.data.oil.SourceCodes
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.util.AppClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicInteger

/**
 * The forecast card's data lifecycle: the EIA / Tencent estimate, its snapshot placeholder and the manual refresh.
 *
 * Split out of [AddViewModel] because the estimate is the only part of the entry page that talks to the network, keeps
 * its own throttle, and answers the user with a notice. The view model still owns the entry form; this owns "what the
 * magnitude currently is".
 *
 * The card's fields live in [AddUiState] rather than in a flow of their own, because the screen reads one state; the
 * controller therefore writes into the same state flow the view model owns, the same way [PriceDbStatusEngine] writes
 * its notices back into the view model's channel.
 */
internal class AddForecastController(
    private val priceDao: KOiLPriceDao,
    private val settings: AppSettings,
    private val estimator: CrudeOilEstimator,
    private val fxRepository: KOiLUsdCnyRateRepository,
    private val state: MutableStateFlow<AddUiState>,
    /** The day the price lookup is anchored on; a lambda because the entry page can stay open across midnight */
    private val today: () -> String,
    private val scope: CoroutineScope,
) {

    /** Estimate period refresh interval (8h, aligned with the price sync throttle) */
    private val OIL_ESTIMATE_REFRESH_MS = 8L * 60 * 60 * 1000

    /** Minimum refresh interval for the forecast magnitude: writes of the adjustment window frequently trigger loadPriceAdjustInfo, avoid hitting the EIA API every time */
    private val FORECAST_MIN_INTERVAL_MS = 10L * 60 * 1000

    /** One automatic retry for a missing exchange rate: the one failure that fixes itself once a source answers again */
    private val FX_RETRY_DELAY_MS = 60L * 1000

    /** Bounded so an offline device does not poll forever; the repository's own refresh and [onFxRefreshed] cover the rest */
    private val FX_RETRY_LIMIT = 2

    /** Time of the last successful estimate (0 = never succeeded); failures are not recorded so the next trigger can retry at once */
    private var lastForecastAt = 0L

    /**
     * Serialises the estimate itself: the eight-hour cycle, a finished price-DB check, an FX snapshot landing, a return to
     * the foreground and a manual tap can all arrive within the same second. Without the gate each of them passes the
     * throttle check before any of them sets it, and a cold start fires two identical requests.
     */
    private val refreshGate = Mutex()

    /** The first foreground resume is the cold start itself, already covered by the cycle's first run; only later resumes refresh */
    private var resumedOnce = false

    private var fxRetryJob: Job? = null

    /** Retries left for the current FX outage; refilled by every successful estimate */
    private var fxRetriesLeft = FX_RETRY_LIMIT

    private val busyRefreshCount = AtomicInteger(0)

    private val _refreshing = MutableStateFlow(false)

    /** True while a manual refresh or an EIA source switch is fetching: the top bar action spins until it lands */
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    private var sourceSwitchJob: Job? = null

    private fun beginRefreshBusy() {
        _refreshing.value = busyRefreshCount.incrementAndGet() > 0
    }

    private fun endRefreshBusy() {
        _refreshing.value = busyRefreshCount.decrementAndGet() > 0
    }

    private val _notice = MutableSharedFlow<ForecastRefreshOutcome>(extraBufferCapacity = 1)

    /**
     * Result of the last **manual** refresh, for the page's notice. Automatic triggers (day rollover, FX arriving, opening
     * the page) do not publish here: they are not something the user asked for, so they must not answer back.
     * A SharedFlow rather than a state field: two identical results in a row ("nothing new", twice) are two events.
     */
    val notice: SharedFlow<ForecastRefreshOutcome> = _notice.asSharedFlow()

    /**
     * Manual refresh entry (the home page's refresh action in the top bar).
     *
     * Lifts the 10-minute throttle **and** drops the EIA series cache: an explicit tap means "go and ask now", while both
     * of those guards exist only to keep automatic triggers from re-requesting data that cannot have changed.
     *
     * Silently ignored while [refreshing]: the one in flight may be a source switch, and queueing a second force refresh
     * behind it would only repeat the same request. This asymmetry is deliberate — a source switch itself does not check
     * the busy flag, because rapid toggles cancel the previous switch job and the mutex serialises the overlap.
     *
     * Publishes the outcome to [notice]: a tap that changes nothing and a tap that failed look identical on the
     * card, and the difference is exactly what the user needs to know.
     */
    fun refreshNow() {
        if (_refreshing.value) return
        lastForecastAt = 0L
        estimator.invalidateEiaCache()
        beginRefreshBusy()
        scope.launch {
            try {
                _notice.tryEmit(refresh(force = true))
            } finally {
                endRefreshBusy()
            }
        }
    }

    /**
     * The EIA source switch changed in Settings.
     *
     * The throttle is bypassed because the selected source changed, but the EIA series cache is retained: EIA data is
     * T+1 and the one-hour cache (plus failure reuse) is still valid for a pure on/off toggle. A stale data day is
     * handled by the freshness retry inside [refresh] itself. Rapid toggles cancel the previous switch computation so
     * only the latest selected source is allowed to settle.
     */
    fun onEiaSourceChanged() {
        sourceSwitchJob?.cancel()
        sourceSwitchJob = scope.launch {
            beginRefreshBusy()
            try {
                refresh(force = true)
            } finally {
                endRefreshBusy()
            }
        }
    }

    /**
     * A background FX refresh came back: lift the 10-minute throttle so a rate change reaches the forecast immediately,
     * then recompute once. Called by the view model from its own subscription, so the collection starts where it used to.
     */
    suspend fun onFxRefreshed() {
        lastForecastAt = 0L
        refresh()
    }

    /**
     * The 8h periodic refresh: after a crude overnight change the home page does not keep an old estimate.
     *
     * The first estimate runs immediately rather than after the first delay: the moment the entry page opens is exactly
     * when the card would otherwise show whatever the last session left behind. The series cache is dropped for that
     * first run, so the cold start is answered by the network instead of by a sequence cached in the previous session.
     */
    suspend fun runPeriodicRefreshLoop() {
        // Cache only, not the throttle: on a real cold start the throttle is already empty, and resetting it here would
        // turn the price-library subscription that fires at the same moment into a second identical request.
        estimator.invalidateEiaCache()
        refresh()
        while (true) {
            delay(OIL_ESTIMATE_REFRESH_MS)
            refresh()
        }
    }

    /**
     * The entry page came back to the foreground: recompute once so a magnitude that went stale while the app was in the
     * background does not greet the user. Ordinary throttling applies — a resume within ten minutes of a real request
     * reuses that answer instead of asking again.
     */
    fun onResumed() {
        if (ForecastRefreshPolicy.shouldSkipResume(resumedOnce)) {
            resumedOnce = true
            return
        }
        scope.launch { refresh() }
    }

    /**
     * Cold-start placeholder: write the last successful forecast snapshot into the UI first, and [refresh] overwrites it with the new value in the background.
     * Only snapshots within [FORECAST_SNAPSHOT_MAX_AGE_MS] are accepted; an existing value is not overwritten (so a freshly computed result is not flushed away).
     * The per-litre equivalent is converted on the spot at the current grade, so the snapshot only stores "yuan / tonne" and a grade switch cannot miscompute.
     */
    suspend fun applySnapshot() {
        // Fast path: with a value already there, do not read disk
        if (state.value.forecastAmount != null) return
        val (raw, at) = settings.forecastSnapshotOnce()
        val snap = ForecastSnapshot.decode(raw, at) ?: return
        state.update {
            // The emptiness check is repeated inside update: the network may already have come back and written a result while reading disk,
            // so it skips atomically here, avoiding flushing a freshly computed value with an old snapshot
            if (it.forecastAmount != null) {
                it
            } else {
                it.copy(
                    forecastAmount = snap.amountPerTon,
                    forecastSource = snap.sourceLabel,
                    forecastDataDate = snap.dataDate,
                    forecastReleaseDate = snap.sourceReleaseDate,
                    forecastSampleDays = snap.sampleDays,
                    // The snapshot carries a real magnitude, so the "collecting data" state must not survive beside it
                    forecastCollectingDays = null,
                    perLiterEquivalent = perLiterPerTon(snap.amountPerTon, it.oilGrade),
                    // FX freshness is not persisted: display first assumes "not stale" and the background refresh updates it from the real snapshot
                    forecastFxMissing = false,
                    forecastFxStale = false,
                    // The snapshot remembers when it was taken, so "last fetched 12-21 13:26" is truthful on a cold start
                    // too, and a snapshot is by definition already a kept value rather than a fresh answer
                    forecastStale = false,
                    forecastStaleAt = at,
                    // "Degraded" and "window empty" are not persisted: both describe why this answer came from the
                    // single-day source, which the next refresh re-reads from the switch and the calendar. A snapshot
                    // therefore shows the value and its date, nothing it cannot back up.
                    forecastWindowEmpty = false,
                    forecastDegraded = false,
                )
            }
        }
    }

    /**
     * Refresh the forecast magnitude (EIA window magnitude estimate / Tencent single-day direction reference) + equivalent yuan / litre.
     * The equivalent converts at the current grade's density — 92/95/98 gasoline 0.76 → 1316 litres / tonne; 0# diesel 0.83 → 1205 litres / tonne;
     * the source is written to forecastSource, and the UI labels "estimate" / "single-day reference" by source.
     */
    suspend fun refresh(force: Boolean = false): ForecastRefreshOutcome =
        refreshGate.withLock { refreshLocked(force) }

    private suspend fun refreshLocked(force: Boolean): ForecastRefreshOutcome {
        val p = priceDao.getLatestPrice(state.value.province, FuelGrades.GAS92, today())
            ?: return ForecastRefreshOutcome.Failed
        // Throttle: priceDbNextAdjustment / library rows / day rollover all trigger this method; only one real network request within 10 minutes;
        // the data itself refreshes on an 8h period, so there is no need to hit the EIA API repeatedly for it.
        // Only a successfully obtained estimate occupies the window: one network failure should not swallow the retry chance too.
        val now = AppClock.millis()
        if (!force && lastForecastAt != 0L && now - lastForecastAt < FORECAST_MIN_INTERVAL_MS) {
            return ForecastRefreshOutcome.Unchanged
        }
        // Read the switch before the request, not after: the estimate that comes back was produced under this value, and
        // asking afterwards would let a toggle flipped while the request is in flight mislabel the answer
        val eiaEnabled = settings.eiaEnabled.first()
        // Null means the answer was older than the one on screen even after a cache-flushed retry: that answer is late,
        // not new, so it must not touch the card. Occupying the throttle keeps it from being requested again at once.
        val outcome = freshOutcome() ?: run {
            lastForecastAt = now
            return ForecastRefreshOutcome.Unchanged
        }
        val success = outcome as? CrudeOilEstimator.EstimateOutcome.Success
        val estimate = success?.estimate
        if (estimate != null) {
            lastForecastAt = now
            fxRetriesLeft = FX_RETRY_LIMIT
            // The rate came back: a retry still waiting in the wings would only fire a second refresh into the throttle
            cancelFxRetry()
        }
        val forecastAmount = estimate?.amountPerTon
        val perLiterEquivalent = forecastAmount?.let { perLiterPerTon(it, state.value.oilGrade) }
        if (estimate != null) {
            // Persist: the next cold start uses this snapshot as a placeholder and overwrites it when the network returns (same basis, just keeping the last result)
            persistSnapshot(estimate)
        }
        // The stale judgement uses "the snapshot this forecast actually relied on" (returned by estimateDetailed with Success),
        // not re-reading currentSnapshot afterwards: a cache hit in rateFor triggers a background refresh, and if that refresh completes before the re-read,
        // the re-read would misjudge the old value as new data
        val previousDataDate = state.value.forecastDataDate
        val previousSource = state.value.forecastSource
        // A momentary failure keeps the magnitude already on screen (see keepsLastForecast): the card then says when that
        // value was taken instead of going blank, which is indistinguishable from "this province has no data at all"
        val keep = keepsLastForecast(state.value.forecastAmount, outcome)
        state.value = when {
            estimate != null -> state.value.copy(
                forecastAmount = forecastAmount,
                forecastSource = estimate.sourceLabel,
                forecastDataDate = estimate.dataDate,
                forecastReleaseDate = estimate.sourceReleaseDate,
                forecastSampleDays = estimate.sampleDays,
                perLiterEquivalent = perLiterEquivalent,
                forecastFxMissing = false,
                forecastCollectingDays = null,
                forecastStale = false,
                forecastStaleAt = now,
                forecastFxStale = fxRepository.isStale(success.fxSnapshot),
                // Why the single-day source answered, when EIA is on: an empty round and an unreachable source print
                // different things, and the card must not report the first as the second
                forecastWindowEmpty = estimate.singleDayReason == SingleDayReason.WINDOW_EMPTY,
                forecastDegraded = eiaEnabled && estimate.sourceLabel == SourceCodes.TENCENT,
            )
            // Nothing new and nothing to clear: only the marker changes, every displayed field stays exactly as it was
            keep -> state.value.copy(
                forecastFxMissing = false,
                forecastCollectingDays = null,
                forecastStale = true,
            )
            else -> state.value.copy(
                forecastAmount = null,
                forecastSource = null,
                forecastDataDate = null,
                forecastReleaseDate = null,
                forecastSampleDays = null,
                perLiterEquivalent = null,
                forecastFxMissing = outcome is CrudeOilEstimator.EstimateOutcome.FxUnavailable,
                // Nothing comparable exists at all; an empty current round is answered by the single-day source instead,
                // so this is no longer "the window is still filling up"
                forecastCollectingDays = (outcome as? CrudeOilEstimator.EstimateOutcome.Accumulating)?.tradingDays,
                forecastStale = false,
                forecastStaleAt = 0L,
                forecastFxStale = false,
                forecastWindowEmpty = false,
                forecastDegraded = false,
            )
        }
        // Checked before the classification: Accumulating carries no estimate by design, so falling through would report a
        // failure for the ordinary case of "the window is still filling up". Everything else — including the single-day
        // path, whose live value has no date to compare — is decided by forecastRefreshOutcome, which owns that table.
        if (outcome is CrudeOilEstimator.EstimateOutcome.Accumulating) {
            return ForecastRefreshOutcome.Collecting(outcome.tradingDays)
        }
        // A missing rate is the one failure that fixes itself: the repository keeps asking its sources, and [onFxRefreshed]
        // recomputes when one answers. The retry covers the case where that callback never comes, so the card does not sit
        // on "fetching FX" until some unrelated trigger happens to fire.
        if (outcome is CrudeOilEstimator.EstimateOutcome.FxUnavailable) scheduleFxRetry()
        return forecastRefreshOutcome(estimate, eiaEnabled, previousSource, previousDataDate)
    }

    /**
     * Retries an FX-missing estimate a bounded number of times. Deliberately not a loop: the repository refreshes its own
     * snapshot and calls [onFxRefreshed] when a rate finally arrives, so this only covers the case where it never does.
     */
    private fun scheduleFxRetry() {
        if (!ForecastRefreshPolicy.mayRetryFx(fxRetriesLeft)) return
        fxRetriesLeft--
        fxRetryJob?.cancel()
        fxRetryJob = scope.launch {
            delay(FX_RETRY_DELAY_MS)
            refresh()
        }
    }

    /**
     * Drops a retry that is still waiting, so a recovered rate does not schedule a pointless second refresh.
     *
     * A retry that is itself running this refresh must not cancel its own coroutine halfway through the state writes,
     * so in that case only the reference is cleared. Identity is compared rather than "is the job active", because the
     * caller is the only place that can tell the difference.
     */
    private suspend fun cancelFxRetry() {
        val job = fxRetryJob ?: return
        fxRetryJob = null
        if (job === currentCoroutineContext()[Job]) return
        job.cancel()
    }

    /**
     * The network answer, with the stale-series retry folded in.
     *
     * The estimator serves a one-hour in-memory cache and keeps the last good series for a day when a re-fetch fails, so
     * a recompute can be answered with fewer days than the card already shows. That is a cache artifact, not new
     * information: the cache is dropped and the series requested once more before the answer is decided to be old.
     *
     * @return null when even that retry is older than the magnitude on screen — the caller keeps the current value.
     */
    private suspend fun freshOutcome(): CrudeOilEstimator.EstimateOutcome? {
        var outcome = estimateOnce()
        if (verdictFirst(outcome) == ForecastRefreshPolicy.Verdict.Refetch) {
            estimator.invalidateEiaCache()
            outcome = estimateOnce()
            if (verdictRetry(outcome) == ForecastRefreshPolicy.Verdict.Discard) return null
        }
        return outcome
    }

    private suspend fun estimateOnce(): CrudeOilEstimator.EstimateOutcome =
        try {
            estimator.estimateDetailed()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            CrudeOilEstimator.EstimateOutcome.Unavailable
        }

    private fun verdictFirst(outcome: CrudeOilEstimator.EstimateOutcome): ForecastRefreshPolicy.Verdict =
        ForecastRefreshPolicy.firstVerdict(sampleOf(outcome), onScreenSample())

    private fun verdictRetry(outcome: CrudeOilEstimator.EstimateOutcome): ForecastRefreshPolicy.Verdict =
        ForecastRefreshPolicy.retryVerdict(sampleOf(outcome), onScreenSample())

    private fun sampleOf(outcome: CrudeOilEstimator.EstimateOutcome): ForecastRefreshPolicy.Sample =
        ForecastRefreshPolicy.Sample.of((outcome as? CrudeOilEstimator.EstimateOutcome.Success)?.estimate)

    private fun onScreenSample(): ForecastRefreshPolicy.Sample =
        ForecastRefreshPolicy.Sample(state.value.forecastDataDate)

    /**
     * Writes the snapshot unless the stored one already carries a newer data day. Without this guard one regressed
     * answer would poison every following cold start until the next successful fetch overwrote it.
     */
    private suspend fun persistSnapshot(estimate: CrudeOilEstimate) {
        val (raw, at) = settings.forecastSnapshotOnce()
        val stored = ForecastSnapshot.decode(raw, at)
        val candidate = ForecastRefreshPolicy.Sample(estimate.dataDate)
        val storedSample = stored?.let { ForecastRefreshPolicy.Sample(it.dataDate) }
        if (!ForecastRefreshPolicy.mayPersist(candidate, storedSample)) return
        settings.setForecastSnapshot(ForecastSnapshot.encode(estimate))
    }
}
