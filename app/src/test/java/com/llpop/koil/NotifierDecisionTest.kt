package com.llpop.koil.data.oil

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The three notification de-duplication decisions (pure functions).
 *
 * Getting any of these wrong shows up only after a full day on a real device: either the same window pops up repeatedly,
 * or that one reminder never pops at all. They live in JVM unit tests that run every combination, with no dependency on the notification channel or DataStore.
 */
class NotifierDecisionTest {

    // ---- Price-effective notifications ----

    @Test
    fun `the first enable only anchors and sends nothing`() {
        // an empty lastNotified = never notified; the first round only records the current effective day
        assertFalse(shouldNotifyPriceChange(lastNotified = "", newestDate = "2026-11-17", priceChanged = true))
    }

    @Test
    fun `an unchanged effective day does not notify again`() {
        assertFalse(
            shouldNotifyPriceChange(
                lastNotified = "2026-11-17",
                newestDate = "2026-11-17",
                priceChanged = true,
            )
        )
    }

    @Test
    fun `it notifies only when the effective day changed and the price really changed`() {
        assertTrue(
            shouldNotifyPriceChange(
                lastNotified = "2026-11-10",
                newestDate = "2026-11-17",
                priceChanged = true,
            )
        )
    }

    @Test
    fun `a stranded window (held price stored the same day) does not misfire`() {
        // the window day arrived but the price did not change: the effective day refreshed while the price stayed 8.00, and "adjustment to ¥8.00" must not be sent
        assertFalse(
            shouldNotifyPriceChange(
                lastNotified = "2026-11-10",
                newestDate = "2026-11-17",
                priceChanged = false,
            )
        )
    }

    @Test
    fun `the first enable sends nothing even when the price changed`() {
        // regression: "first time" and "a new adjustment exists" were once two independent checks, so a fresh install popped an "fuel price adjustment" notification
        assertFalse(shouldNotifyPriceChange("", "2026-11-17", priceChanged = true))
    }

    // ---- The day before the window day ----

    @Test
    fun `it reminds only when the next window is exactly tomorrow`() {
        assertTrue(shouldRemindWindowTomorrow("2026-11-18", "2026-11-18", reminded = ""))
    }

    @Test
    fun `a window further in the future is not reminded early`() {
        assertFalse(shouldRemindWindowTomorrow("2026-11-25", "2026-11-18", reminded = ""))
    }

    @Test
    fun `the same window is reminded only once`() {
        assertFalse(shouldRemindWindowTomorrow("2026-11-18", "2026-11-18", reminded = "2026-11-18"))
    }

    @Test
    fun `no reminder when there is no next window`() {
        assertFalse(shouldRemindWindowTomorrow("", "2026-11-18", reminded = ""))
    }

    @Test
    fun `an expired window is not taken as tomorrow`() {
        // when the calendar holds only past dates, firstOrNull { it >= today } may return a stale value after today,
        // but it must never equal a day other than tomorrow
        assertFalse(shouldRemindWindowTomorrow("2026-11-10", "2026-11-18", reminded = ""))
    }

    // ---- On the window day itself ----

    @Test
    fun `it reminds only when today is the window day and there was no reminder yet`() {
        assertTrue(shouldRemindWindowToday(listOf("2026-11-17", "2026-12-01"), "2026-11-17", ""))
    }

    @Test
    fun `already reminded today does not repeat`() {
        assertFalse(shouldRemindWindowToday(listOf("2026-11-17"), "2026-11-17", "2026-11-17"))
    }

    @Test
    fun `no reminder when today is not the window day`() {
        assertFalse(shouldRemindWindowToday(listOf("2026-11-18"), "2026-11-17", ""))
    }

    @Test
    fun `no reminder when the calendar is empty`() {
        assertFalse(shouldRemindWindowToday(emptyList(), "2026-11-17", ""))
    }
}
