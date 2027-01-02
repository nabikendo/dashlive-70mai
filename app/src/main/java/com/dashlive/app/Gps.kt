package com.dashlive.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.util.Log

/** O GPS do aparelho: liga, desliga, pede a permissão na primeira vez e entrega cada posição em [onFix]. */
internal class Gps(private val a: Activity, private val onFix: (Fix) -> Unit) {
    /** [kmh] já sem o ruído de parado (ver [GpsSpeed]); [bearing] em graus, só andando: parado, o GPS inventa direção. */
    class Fix(val lat: Double, val lon: Double, val kmh: Float?, val bearing: Float?)

    private val lm by lazy { a.getSystemService(LocationManager::class.java) }
    private val allowed: Boolean
        get() = a.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    private var lastAt = 0L
    var on = false
        private set

    /** Ligado, mas sem posição nova há 4 s (túnel, garagem). */
    val lost: Boolean get() = on && SystemClock.elapsedRealtime() - lastAt > 4000

    private val listener = object : LocationListener {
        override fun onLocationChanged(loc: Location) {
            lastAt = SystemClock.elapsedRealtime()
            val kmh = if (!loc.hasSpeed()) null else GpsSpeed.kmh(
                loc.speed,
                if (loc.hasSpeedAccuracy()) loc.speedAccuracyMetersPerSecond else null,
                if (loc.hasAccuracy()) loc.accuracy else null,
            )
            onFix(Fix(loc.latitude, loc.longitude, kmh, if (loc.hasBearing() && loc.speed > 1.5f) loc.bearing else null))
        }
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    @SuppressLint("MissingPermission") // [allowed] confere
    fun start() {
        if (on) return
        if (!allowed) {
            a.requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQUEST)
            return
        }
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, listener, Looper.getMainLooper())
            on = true
        } catch (e: Exception) {
            Log.w("DashLive", "GPS indisponível: ${e.message}")
        }
    }

    fun stop() {
        if (on) runCatching { lm.removeUpdates(listener) }
        on = false
    }

    /** Última posição que o Android conhece, sem ligar o GPS. */
    @SuppressLint("MissingPermission") // [allowed] confere
    fun lastKnown(): Pair<Double, Double>? = if (!allowed) null else runCatching {
        (lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER))
            ?.let { it.latitude to it.longitude }
    }.getOrNull()

    companion object { const val REQUEST = 42 }
}
