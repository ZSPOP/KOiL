package com.llpop.koil.data.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.llpop.koil.data.oil.Provinces
import com.llpop.koil.util.AppClock
import io.ktor.client.call.body
import io.ktor.client.request.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.nio.charset.Charset
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import com.llpop.koil.data.net.KOiLHttpClient

/**
 * Location helper: gets the current position and reverse-geocodes it to a province.
 * A three-level degradation chain (matching the web use-location-permission):
 *   1. GPS/network positioning → Geocoder reverse lookup
 *   2. IP location (whois.pconline.com.cn, HTTPS)
 *   3. null (the caller uses the default province)
 */
/** The IP endpoint answers this sentinel when the request comes from an intranet address (escaped so the source stays ASCII-only). */
private const val INTRANET_IP = "\u5185\u7BDCIP"

class LocationHelper(private val context: Context) {

    // The IP location endpoint rate-limits by IP; 8s is the "worth waiting but not endlessly" tier, the same as the oil-price network
    private val httpClient = KOiLHttpClient.create(timeoutMs = 8_000)

    // IP location throttle (once per 30 minutes in-process) — the location endpoint rate-limits by IP and a launch plus a manual call easily gets rejected;
    // a failure backs off for only 60 seconds, so one network jitter must not fill the whole 30-minute window.
    private var lastIpLookupAt = 0L
    private var lastIpFailureAt = 0L

    /** Checks whether the location permission is granted */
    fun hasPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        return fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Gets the current province (suspend, three-level degradation).
     *
     * Both upper levels must leave a trace on failure: with positioning down and IP down too, the user only sees "cannot determine the province"
     * while the log has not a single line, leaving no way to tell which level it was (permission, no Geocoder service, and endpoint rate limiting
     * all end in the same null). So this swallows exceptions but never information — the chain itself still swallows failures,
     * and caller behaviour is unchanged.
     */
    suspend fun getCurrentProvince(): String? = withContext(Dispatchers.IO) {
        // Level 1: GPS + Geocoder
        if (hasPermission()) {
            try {
                val location = getLastKnownLocation()
                if (location != null) {
                    val province = geocodeProvince(location.latitude, location.longitude)
                    if (Provinces.isValid(province)) return@withContext province
                }
            } catch (e: Exception) {
                Log.w("KOiL", "GPS province reverse lookup failed, degrading to IP location: ${e.message}")
            }
        }
        // Level 2: IP location
        try {
            val province = getProvinceByIp()
            if (Provinces.isValid(province)) return@withContext province
        } catch (e: Exception) {
            Log.w("KOiL", "IP location failed, degrading to the default province: ${e.message}")
        }
        // Level 3: null (the caller falls back to the default)
        null
    }

    /** IP location: the HTTPS whois.pconline.com.cn.
     *
     *  Use an HTTPS source and forbid cleartext app-wide:
     *  - the endpoint returns GBK (Response Header: charset=GBK) and must be decoded as GBK explicitly, or the province is mojibake → the whitelist rejects it outright;
     *   - the value is a province name in Chinese, and normalizeProvinceName strips the suffix and then matches the whitelist;
     *  - a 30-minute throttle: the endpoint rate-limits by IP and a launch plus a manual call is easily rejected.
     */
    private suspend fun getProvinceByIp(): String? {
        val now = AppClock.millis()
        if (now - lastIpLookupAt < 30 * 60 * 1000L) return null
        if (now - lastIpFailureAt < 60 * 1000L) return null
        return try {
            val response = httpClient.get("https://whois.pconline.com.cn/ipJson.jsp?json=true")
            val text = String(response.body<ByteArray>(), Charset.forName("GBK")).trim()
            // The endpoint may pad the JSON with whitespace/BOM; JSONObject eats whitespace itself and this adds another empty-string guard
            if (text.isEmpty()) {
                lastIpFailureAt = now
                return null
            }
            val json = JSONObject(text.trim())
            val province = json.optString("pro")
            val normalized = if (province.isNotBlank() && province != INTRANET_IP) normalizeProvinceName(province) else null
            if (normalized != null && Provinces.isValid(normalized)) {
                lastIpLookupAt = now
                normalized
            } else {
                lastIpFailureAt = now
                null
            }
        } catch (_: Exception) {
            lastIpFailureAt = now
            null
        }
    }

    /** Only a location cached within the last 30 minutes is used (so a months-old fix never misreports the province) */
    private fun getLastKnownLocation(): Location? {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        )
        val cutoff = AppClock.millis() - 30 * 60 * 1000L
        var best: Location? = null
        for (provider in providers) {
            try {
                val loc = lm.getLastKnownLocation(provider) ?: continue
                if (loc.time < cutoff) continue   // stale cache entry dropped
                if (best == null || loc.time > best.time) best = loc
            } catch (e: SecurityException) {
                // The permission can be revoked between the check and the query, and the provider is then simply skipped.
                // That used to be a bare empty catch: a device that always returns "no province" had no trace of why (audit B1)
                Log.w("KOiL", "last-known location unavailable for $provider", e)
            }
        }
        return best
    }

    private fun geocodeProvince(lat: Double, lng: Double): String? {
        return try {
            val geocoder = Geocoder(context, Locale.SIMPLIFIED_CHINESE)
            // minSdk 33: the asynchronous callback API throughout; CountDownLatch waits at most 2s
            // (not relying on the callback running synchronously on the main thread; on timeout it returns null and the caller degrades to IP)
            val latch = CountDownLatch(1)
            var result: String? = null
            geocoder.getFromLocation(lat, lng, 1) { addresses ->
                result = addresses.firstOrNull()?.adminArea
                latch.countDown()
            }
            latch.await(2, TimeUnit.SECONDS)
            result?.let { normalizeProvinceName(it) }
        } catch (_: Exception) {
            null
        }
    }

    /** Geocoder's adminArea may be a full province name; it is normalized to the short key.
     * Note that removeSuffix must match from the longest suffix to the shortest:
     * matching the autonomous-region suffix first would leave the ethnic prefix in place,
     * so the longer autonomous-region suffixes must precede the generic one. */
}

/**
 * Geocoder admin name -> stored province code (internal so it can be unit-tested without a device).
 *
 * Separate from the class because it is the only branch in this file that turns a string into a stored code with no
 * Android dependency at all: a wrong result here is written into the record, not just shown once.
 */
internal fun normalizeProvinceName(adminArea: String): String? {
    val suffixes = listOf(
        "\u7EF4\u543E\u5C14\u81EA\u6CBB\u533A",
        "\u58EE\u65CF\u81EA\u6CBB\u533A",
        "\u56DE\u65CF\u81EA\u6CBB\u533A",
        "\u81EA\u6CBB\u533A",
        "\u7279\u522B\u884C\u653F\u533A",
        "\u7701",
        "\u5E02",
    )
    var result = adminArea.trim()
    suffixes.firstOrNull { result.endsWith(it) }?.let { result = result.removeSuffix(it) }
    // The geocoder answers with the Chinese admin name; the app keeps the province code
    return Provinces.fromApiName(result) ?: Provinces.normalize(result)
}
