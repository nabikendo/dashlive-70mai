package com.dashlive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EgoSpeedTest {
    private fun filled(ms: Long = 4000, kmh: (Long) -> Float?) = EgoSpeed().apply { for (t in 0..ms step 80) add(t, kmh(t)) }

    @Test fun remembersTheSpeedOfWhenTheImageWasMade() {
        val e = filled { it / 100f } // +10 km/h por segundo
        assertEquals(40f, e.at(4000)!!, 0.1f)
        assertEquals(30f, e.at(3000)!!, 1f)
    }

    @Test fun beforeTheFirstSampleUsesTheOldestOne() {
        val e = EgoSpeed().apply { add(5000, 50f) }
        assertEquals(50f, e.at(4000)!!, 0.01f)
        assertNull(EgoSpeed().at(0))
    }

    @Test fun unknownSpeedStaysUnknown() {
        val e = filled { if (it < 2000) 50f else null }
        assertNull(e.at(4000))
        assertEquals(50f, e.at(1500)!!, 0.01f)
    }

    @Test fun noticesThatYouAreAlreadySlowingDown() {
        assertTrue(filled { 60f - it / 1000f * 3.6f * 2f }.slowing(4000))  // 2 m/s²
        assertFalse(filled { 60f }.slowing(4000))
        assertFalse(filled { 40f + it / 200f }.slowing(4000))              // acelerando
        assertFalse(filled { 60f - it / 1000f }.slowing(4000))             // 0,3 m/s²: só tirou um pouco o pé
    }

    @Test fun notEnoughHistoryIsNotSlowing() {
        assertFalse(filled(500) { 60f - it / 20f }.slowing(500))
    }
}
