package com.dashlive.app.headunit

import org.junit.Assert.assertEquals
import org.junit.Test

class HeadUnitInfoTest {
    @Test fun whichVersionsShareNavigation() {
        fun shares(v: String, f: String = "github") = HeadUnitLink.Info(v, f).sharesNavigation
        assertEquals(true, shares("4.1.0"))
        assertEquals(true, shares("4.2.2-debug"))
        assertEquals(true, shares("5"))
        assertEquals(false, shares("4.0.9"))
        assertEquals(false, shares("3.9.0"))
        assertEquals(false, shares(""))
        assertEquals("a da Play Store nunca envia", false, shares("4.2.2", "playstore"))
    }
}
