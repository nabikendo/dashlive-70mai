package com.dashlive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PadronizacaoTest {

    // ---- taxas de tela: só o que o aparelho reporta ----
    @Test fun offeredDedupesAndSorts() {
        assertEquals(listOf(60, 90, 120), DisplayRates.offered(listOf(120f, 60f, 89.98f, 90f, 60.01f)))
    }

    @Test fun effectiveNeverPromisesMissingRate() {
        assertEquals(90, DisplayRates.effective(listOf(60, 90), wanted = 120, economy = false))
        assertEquals(120, DisplayRates.effective(listOf(60, 90, 120), wanted = 0, economy = false))
        assertEquals(60, DisplayRates.effective(listOf(60, 90, 120), wanted = 90, economy = true))
        assertEquals(60, DisplayRates.effective(listOf(60, 90, 120), wanted = 0, economy = true))
        assertNull(DisplayRates.effective(listOf(60), wanted = 120, economy = false))
    }

    // ---- backup: lista fechada, sem segredos/identificadores ----
    @Test fun backupExcludesSensitiveKeysByConstruction() {
        val json = SettingsBackup.export(
            mapOf(
                "ip" to "192.168.0.1", "custom" to "rtsp://user:pass@x/", "obdAddr" to "AA:BB",
                "lastLat" to -6.85f, "lastLon" to -47.96f,
                "adas_volume" to 42, "economyMode" to true, "roadStyle" to "video",
            )
        )
        for (bad in listOf("192.168", "pass", "AA:BB", "-6.85", "obdAddr", "custom")) {
            assertFalse("backup vazou $bad", json.contains(bad))
        }
        val back = SettingsBackup.import(json)
        assertEquals(42, back["adas_volume"])
        assertEquals(true, back["economyMode"])
        assertEquals("video", back["roadStyle"])
        assertTrue(back.keys.none { it in SettingsBackup.NEVER })
    }

    @Test fun backupImportIgnoresUnknownAndWrongTypes() {
        val json = """{"format":"dashlive-ajustes","version":1,"prefs":{
            "ip":"10.0.0.1","desconhecida":1,"adas_volume":"alto","refreshRate":90,
            "adas_calibration_f_px":512.5,"biometricLock":true}}"""
        val back = SettingsBackup.import(json)
        assertEquals(setOf("refreshRate", "adas_calibration_f_px", "biometricLock"), back.keys)
        assertEquals(512.5f, back["adas_calibration_f_px"])
    }

    @Test fun backupImportRejectsForeignOrNewer() {
        assertThrows(IllegalArgumentException::class.java) { SettingsBackup.import("{}") }
        assertThrows(IllegalArgumentException::class.java) { SettingsBackup.import("não é json") }
        assertThrows(IllegalArgumentException::class.java) {
            SettingsBackup.import("""{"format":"dashlive-ajustes","version":99,"prefs":{"refreshRate":90}}""")
        }
    }

    @Test fun backupKeysNeverOverlapNeverList() {
        assertTrue(SettingsBackup.KEYS.keys.none { it in SettingsBackup.NEVER })
    }

    // ---- busca ----
    @Test fun searchIgnoresAccentsAndCase() {
        assertTrue(SettingsSearch.filter("diagnostico").any { it.id == "diagnostico" })
        assertTrue(SettingsSearch.filter("BIOMETRIA").any { it.id == "biometria" })
        assertTrue(SettingsSearch.filter("mapa offline").any { it.id == "mapas" })
        assertTrue(SettingsSearch.filter("xyzzy").isEmpty())
        assertEquals(SettingsSearch.ENTRIES.size, SettingsSearch.filter("").size)
    }
}
