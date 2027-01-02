package com.dashlive.app

import android.content.Context
import android.content.SharedPreferences

/**
 * Última posição do GPS, para o dia/noite automático e para baixar o mapa da cidade. Fica num arquivo à
 * parte ("local"), que não entra no backup do Google (ver `res/xml/data_extraction_rules.xml`).
 */
internal class LastPosition(ctx: Context) {
    private val p: SharedPreferences = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private var savedAt: Long? = null

    init {
        // até a 1.14.0 ficava junto com os ajustes: muda de lugar
        val old = ctx.getSharedPreferences("dashlive", Context.MODE_PRIVATE)
        if (old.contains("lastLat") || old.contains("lastLon")) {
            val lat = old.getFloat("lastLat", Float.NaN); val lon = old.getFloat("lastLon", Float.NaN)
            if (get() == null && !lat.isNaN() && !lon.isNaN()) put(lat, lon)
            old.edit().remove("lastLat").remove("lastLon").apply()
        }
    }

    /** Latitude e longitude, ou null se o GPS nunca achou a posição. */
    fun get(): Pair<Double, Double>? {
        val lat = p.getFloat("lastLat", Float.NaN); val lon = p.getFloat("lastLon", Float.NaN)
        return if (lat.isNaN() || lon.isNaN()) null else lat.toDouble() to lon.toDouble()
    }

    /** Guarda no máximo uma vez por minuto ([nowMs] = relógio do aparelho ligado). */
    fun save(lat: Double, lon: Double, nowMs: Long) {
        val at = savedAt
        if (at != null && nowMs - at < 60_000) return
        savedAt = nowMs
        put(lat.toFloat(), lon.toFloat())
    }

    private fun put(lat: Float, lon: Float) = p.edit().putFloat("lastLat", lat).putFloat("lastLon", lon).apply()

    companion object {
        const val FILE = "local"
    }
}
