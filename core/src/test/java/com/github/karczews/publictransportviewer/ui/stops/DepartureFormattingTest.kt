package com.github.karczews.publictransportviewer.ui.stops

import androidx.compose.ui.graphics.Color
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * Characterization tests for the pure per-row formatting helpers used by `DepartureRow`.
 *
 * These pin the arithmetic only. They do not (and cannot, without an injectable-clock composable harness) pin the
 * `remember` keys or the `LazyColumn` `contentType` values; those are verified by inspection only (detekt has no
 * `contentType` rule, and its remember rules target state factories/`movableContentOf`, not these keys).
 */
class DepartureFormattingTest {

    private val noon = 12 * 3600

    private var defaultLocale: Locale? = null

    @Before
    fun setUp() {
        defaultLocale = Locale.getDefault()
        // String.format localizes digits under e.g. ar-EG; pin ASCII digits for these assertions.
        Locale.setDefault(Locale.ROOT)
    }

    @After
    fun tearDown() {
        defaultLocale?.let { Locale.setDefault(it) }
    }

    @Test
    fun minutesAway_atDepartureTime_isZero() {
        assertEquals(0, computeMinutesAway(noon, delaySeconds = 0, nowSeconds = noon))
    }

    @Test
    fun minutesAway_tenMinutesAhead_isTen() {
        assertEquals(10, computeMinutesAway(noon + 600, delaySeconds = 0, nowSeconds = noon))
    }

    @Test
    fun minutesAway_includesDelay() {
        assertEquals(15, computeMinutesAway(noon + 600, delaySeconds = 300, nowSeconds = noon))
    }

    @Test
    fun minutesAway_pastDeparture_isCoercedToZero() {
        assertEquals(0, computeMinutesAway(noon - 600, delaySeconds = 0, nowSeconds = noon))
        assertEquals(0, computeMinutesAway(noon + 60, delaySeconds = -300, nowSeconds = noon))
    }

    @Test
    fun minutesAway_advancingNow_reducesValue() {
        val scheduled = noon + 600
        assertEquals(10, computeMinutesAway(scheduled, delaySeconds = 0, nowSeconds = noon))
        assertEquals(5, computeMinutesAway(scheduled, delaySeconds = 0, nowSeconds = noon + 300))
    }

    @Test
    fun formatScheduledTime_formatsZeroPadded() {
        assertEquals("00:00", formatScheduledTime(0))
        assertEquals("01:01", formatScheduledTime(3661))
        assertEquals("23:59", formatScheduledTime(23 * 3600 + 59 * 60))
    }

    @Test
    fun formatScheduledTime_wrapsPast24Hours() {
        assertEquals("01:01", formatScheduledTime(24 * 3600 + 3661))
    }

    @Test
    fun parseRouteColor_nullOrBlank_isDefault() {
        val default = Color(0xFF455A64)
        assertEquals(default, parseRouteColor(null))
        assertEquals(default, parseRouteColor(""))
        assertEquals(default, parseRouteColor("   "))
    }
}
