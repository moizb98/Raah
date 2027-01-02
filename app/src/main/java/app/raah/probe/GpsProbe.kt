package app.raah.probe

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.math.abs

/** Test 6. Only quality figures are kept: the position itself is never shown, logged or saved. */
object GpsProbe : LocationListener {
    private var app: Context? = null
    private var stats = GpsStats()
    private var startedAt = 0L
    private var firstFixMs: Long? = null
    private var satellites = 0
    private var satellitesUsed = 0
    private var clockErrorS: Long? = null
    private var mock = false
    private var lastSaved = 0L
    var running = false; private set

    private val gnss = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            satellites = maxOf(satellites, status.satelliteCount)
            satellitesUsed = maxOf(satellitesUsed, (0 until status.satelliteCount).count { status.usedInFix(it) })
        }
    }

    private fun lm(c: Context) = c.getSystemService(LocationManager::class.java)
    fun hasPermission(c: Context) = c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    fun hasGps(c: Context) = lm(c).allProviders.contains(LocationManager.GPS_PROVIDER)
    fun isOn(c: Context) = hasGps(c) && lm(c).isProviderEnabled(LocationManager.GPS_PROVIDER)

    /** Returns null when started, otherwise the reason it could not. */
    @SuppressLint("MissingPermission")
    fun start(c: Context): String? {
        if (!hasPermission(c)) return "Location permission is not granted"
        if (!hasGps(c)) return "This unit reports no GPS"
        if (!isOn(c)) return "Location is switched off in the unit's settings"
        if (running) return null
        app = c.applicationContext
        stats = GpsStats()
        firstFixMs = null
        satellites = 0
        satellitesUsed = 0
        clockErrorS = null
        mock = false
        startedAt = SystemClock.elapsedRealtime()
        try {
            lm(c).requestLocationUpdates(LocationManager.GPS_PROVIDER, 0L, 0f, this, Looper.getMainLooper())
            lm(c).registerGnssStatusCallback(gnss, Handler(Looper.getMainLooper()))
        } catch (e: Exception) {
            lm(c).removeUpdates(this)
            return "GPS could not start: ${e.javaClass.simpleName}"
        }
        running = true
        Store.log(c, "GPS", "Test started")
        return null
    }

    fun stop(c: Context) {
        if (!running) return
        running = false
        lm(c).removeUpdates(this)
        lm(c).unregisterGnssStatusCallback(gnss)
        save(c)
        Store.log(c, "GPS", "Test stopped. " + live().replace("\n", "; "))
    }

    override fun onLocationChanged(l: Location) {
        val now = SystemClock.elapsedRealtime()
        val c = app ?: return
        @Suppress("DEPRECATION")
        mock = mock || l.isFromMockProvider
        if (firstFixMs == null) {
            firstFixMs = now - startedAt
            clockErrorS = abs(System.currentTimeMillis() - l.time) / 1000
            Store.log(c, "GPS", "First position after ${secs(now - startedAt)}")
        }
        // Time of the position itself, so a busy screen does not distort the update rate.
        stats.add(
            l.elapsedRealtimeNanos / 1_000_000,
            if (l.hasAccuracy()) l.accuracy.toDouble() else null,
            if (l.hasSpeed()) l.speed.toDouble() else null,
            if (l.hasBearing()) l.bearing.toDouble() else null,
        )
        if (now - lastSaved > 5000) save(c)
    }

    // Android 10 and older call these; without them the app would crash there.
    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) = Unit

    private fun save(c: Context) {
        lastSaved = SystemClock.elapsedRealtime()
        Store.put(c, "gps.result", live())
    }

    private fun live(): String {
        val waited = SystemClock.elapsedRealtime() - startedAt
        return listOf(
            "First position: " + (firstFixMs?.let { "${secs(it)} after starting" } ?: "none after ${secs(waited)}"),
            stats.describe(),
            "Satellites: most seen $satellites, most used $satellitesUsed",
            "Unit clock differs from GPS time by: " + (clockErrorS?.let { "$it s" } ?: "Not available"),
        ).joinToString("\n") + if (mock) "\nWarning: the unit marks these positions as simulated" else ""
    }

    fun describe(c: Context): String {
        val head = "GPS present: ${if (hasGps(c)) "Yes" else "No"}   Switched on: ${if (isOn(c)) "Yes" else "No"}   " +
            "Permission: ${if (hasPermission(c)) "Yes" else "No"}   Test: ${if (running) "RUNNING" else "stopped"}"
        return head + "\n" + if (running) live() else Store.get(c, "gps.result") ?: "Not tested yet"
    }
}
