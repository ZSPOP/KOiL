package com.llpop.koil.ui.screen.settings

import com.llpop.koil.data.oil.EiaProbe
import com.llpop.koil.data.oil.EiaProbeStatus
import com.llpop.koil.data.oil.OilPriceNetwork
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.util.AppClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The EIA crude-estimate source (key, on/off switch, last probe record, on-demand test) as one collaborator.
 *
 * Split out of [SettingsViewModel] for the same reason as [SettingsCsvTransfer]: the view model was carrying
 * three unrelated clusters, and this one owns six flows plus a probe round trip. The view model keeps thin
 * delegations so the screen-facing API does not move.
 */
class SettingsEiaController(
    private val settings: AppSettings,
    /** Only for "save and test": the settings page probes EIA once on demand, never on a timer. */
    private val network: OilPriceNetwork,
    private val scope: CoroutineScope,
) {

    // EIA API key (the crude-estimate primary source config, built in by default; the user may change it, empty disables EIA estimation)
    private val _eiaApiKey = MutableStateFlow("")
    val eiaApiKey: StateFlow<String> = _eiaApiKey.asStateFlow()

    // EIA crude-estimate source switch (on = use EIA; off = go straight to Tencent, the field is shown for editing)
    private val _eiaEnabled = MutableStateFlow(true)
    val eiaEnabled: StateFlow<Boolean> = _eiaEnabled.asStateFlow()

    // EIA config load completion flag (the EIA switch is not rendered before the first value, eliminating the "on→off / off→on" flash)
    private val _eiaLoaded = MutableStateFlow(false)
    val eiaLoaded: StateFlow<Boolean> = _eiaLoaded.asStateFlow()

    // Last recorded EIA outcome (written passively by every forecast refresh), so the row can say "connected" / "refused"
    private val _eiaProbe = MutableStateFlow<EiaProbe?>(null)
    val eiaProbe: StateFlow<EiaProbe?> = _eiaProbe.asStateFlow()

    // Last time EIA really returned a series; kept apart from the probe so one failure does not erase the good timestamp
    private val _eiaLastSuccess = MutableStateFlow<EiaProbe?>(null)
    val eiaLastSuccess: StateFlow<EiaProbe?> = _eiaLastSuccess.asStateFlow()

    // "Save and test" is in flight: the button shows progress and ignores further taps
    private val _eiaTesting = MutableStateFlow(false)
    val eiaTesting: StateFlow<Boolean> = _eiaTesting.asStateFlow()

    // Result of the last on-demand test, as a plain token ("ok" / "rejected" / "failed" / "nokey") the screen translates
    private val _eiaTestResult = MutableStateFlow("")
    val eiaTestResult: StateFlow<String> = _eiaTestResult.asStateFlow()

    init {
        // EIA status is refreshed by the estimator in the background, so the row must follow storage rather than read it
        // once on open: otherwise the capsule would keep showing yesterday's verdict until the page is re-entered.
        // Declared here, below the two flows, because a property initialised earlier would still be null when an
        // init block above it ran.
        scope.launch {
            settings.eiaProbe.collect { raw -> _eiaProbe.value = EiaProbe.decode(raw) }
        }
        scope.launch {
            settings.eiaLastSuccess.collect { raw -> _eiaLastSuccess.value = EiaProbe.decode(raw) }
        }
    }

    /** Read the EIA config's initial values (key + enable switch, built-in key / on by default) */
    fun load() {
        scope.launch {
            _eiaApiKey.value = settings.eiaApiKey.first()
            _eiaEnabled.value = settings.eiaEnabled.first()
            _eiaProbe.value = EiaProbe.decode(settings.eiaProbe.first())
            _eiaLastSuccess.value = EiaProbe.decode(settings.eiaLastSuccess.first())
            _eiaLoaded.value = true
        }
    }

    /** Drops the previous test result when the dialog opens, so an old verdict does not read as this round's answer. */
    fun clearTestResult() {
        _eiaTestResult.value = ""
    }

    /**
     * Persists the switch and [key], then probes EIA once.
     *
     * The key comes in as a parameter instead of being read back from the flow. Reading it made the call order load
     * bearing: the caller had to set the key first and test second, or the probe judged the previous key while the
     * screen reported the new one. A signature cannot be called in the wrong order.
     *
     * On demand only: a periodic probe is what the edge protection reacts to, so the passive record taken during a
     * normal forecast refresh is the everyday source of truth, and this exists for the moment the user wants an answer now.
     */
    fun saveAndTest(key: String) {
        if (_eiaTesting.value) return
        val trimmed = key.trim()
        _eiaApiKey.value = trimmed
        scope.launch {
            _eiaTesting.value = true
            _eiaTestResult.value = ""
            // Saved first: the button says "save and test", so the test must judge the value being kept, not a draft
            settings.setEiaApiKey(trimmed)
            settings.setEiaEnabled(_eiaEnabled.value)
            if (trimmed.isBlank()) {
                _eiaTestResult.value = "nokey"
                _eiaTesting.value = false
                return@launch
            }
            val series = try {
                network.fetchEiaBrentDaily(trimmed, length = 30)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val status = when {
                series != null && series.points.isNotEmpty() -> EiaProbeStatus.OK
                // The request itself succeeded but brought nothing usable: that is the edge refusing us, not a dead network
                network.lastEiaStatus == EiaProbeStatus.OK -> EiaProbeStatus.REJECTED
                else -> network.lastEiaStatus
            }
            // The test only learns "reachable, and the series ends at date X" — it does not compute a window, so the
            // trading-day count is carried over from the previous successful run rather than blanked out. That count is a
            // property of the price window, not of this request, so a key change must not erase it. If the series has
            // moved on to a newer date the old count is stale and is dropped, leaving just the date.
            val previous = EiaProbe.decode(settings.eiaLastSuccess.first())
            val newDate = series?.points?.lastOrNull()?.first
            val probe = EiaProbe(
                status = status,
                atMillis = AppClock.millis(),
                dataDate = newDate,
                sampleDays = previous?.sampleDays?.takeIf { previous.dataDate == newDate },
            )
            settings.setEiaProbe(probe.encode())
            if (status == EiaProbeStatus.OK) settings.setEiaLastSuccess(probe.encode())
            // A key that starts working must repaint the forecast at once: the card would otherwise stay on the
            // Tencent fallback until the eight-hour cycle, even though the page just said "connected".
            if (status == EiaProbeStatus.OK) settings.setEiaProbeSucceededAt(probe.atMillis)
            _eiaProbe.value = probe
            if (status == EiaProbeStatus.OK) _eiaLastSuccess.value = probe
            _eiaTestResult.value = when (status) {
                EiaProbeStatus.OK -> "ok"
                EiaProbeStatus.REJECTED -> "rejected"
                EiaProbeStatus.FAILED -> "failed"
            }
            _eiaTesting.value = false
        }
    }

    /** Toggle the EIA crude-estimate source (on = EIA, off = Tencent) */
    fun setEnabled(enabled: Boolean) {
        _eiaEnabled.value = enabled
        scope.launch { settings.setEiaEnabled(enabled) }
    }
}
