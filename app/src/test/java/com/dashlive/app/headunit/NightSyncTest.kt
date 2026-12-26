package com.dashlive.app.headunit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NightSyncTest {

    @Test fun sendsOnlyOnChange() {
        val n = NightSync()
        assertEquals("day", n.update(enabled = true, connected = true, night = false))
        assertNull(n.update(enabled = true, connected = true, night = false))
        assertEquals("night", n.update(enabled = true, connected = true, night = true))
        assertNull(n.update(enabled = true, connected = true, night = true))
    }

    @Test fun offOrDisconnectedNeverSends() {
        val n = NightSync()
        assertNull(n.update(enabled = false, connected = true, night = true))
        assertNull(n.update(enabled = true, connected = false, night = true))
        assertNull(n.release())
    }

    @Test fun givesControlBackOnce() {
        for (end in listOf<(NightSync) -> String?>(
            { it.release() },
            { it.update(enabled = false, connected = true, night = true) },
            { it.update(enabled = true, connected = false, night = true) },
        )) {
            val n = NightSync()
            n.update(enabled = true, connected = true, night = true)
            assertEquals("auto", end(n))
            assertNull(end(n))
            assertEquals("volta a mandar ao reconectar", "night", n.update(enabled = true, connected = true, night = true))
        }
    }

    @Test fun headlightsCountOnlyWithLowSun() {
        assertTrue(NightSync.isNight(day = false, headlights = false, sunDeg = -20.0))
        assertTrue("fim de tarde com farol", NightSync.isNight(day = true, headlights = true, sunDeg = 4.0))
        assertFalse("fim de tarde sem farol", NightSync.isNight(day = true, headlights = false, sunDeg = 4.0))
        assertFalse("rodovia ao meio-dia com farol", NightSync.isNight(day = true, headlights = true, sunDeg = 60.0))
        assertFalse(NightSync.isNight(day = true, headlights = true, sunDeg = null))
    }
}
