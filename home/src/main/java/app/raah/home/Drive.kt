package app.raah.home

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log

/** Live GPS values and the trip. The position stays in memory and is never saved, shown or logged. */
object Drive : LocationListener {
    /** Used only for sunset. */
    var location: Location? = null; private set
    /** The latest reading that has a speed. Some units send each position twice, once without and once with it. */
    private var reading: Location? = null
    var trip = Trip(); private set
    /** The speeds of this drive, for its graph on the home screen. */
    var curve = Curve(); private set
    private const val TAG = "RaahGps"
    private var loaded = false
    private var listening = false
    private var lastSaved = 0L
    private var saved = Trip()
    private var app: Context? = null
    /** True from the key being turned until the new drive is under way: the home screen then shows the last drive. */
    var justStarted = false; private set

    fun allowed(c: Context): Boolean { if (app == null) app = c.applicationContext; return granted.get() }
    private fun lm(c: Context) = c.getSystemService(LocationManager::class.java)
    private val gps = Kept(true) { lm(app!!).allProviders.contains(LocationManager.GPS_PROVIDER) }
    private val on = Kept(true) { lm(app!!).isProviderEnabled(LocationManager.GPS_PROVIDER) }
    private val granted = Kept(false) { app!!.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED }
    fun hasGps(c: Context): Boolean { if (app == null) app = c.applicationContext; return gps.get() }
    fun isOn(c: Context) = hasGps(c) && on.get()
    /** When the owner comes back from a settings page. */
    fun askAgain() { gps.forget(); on.forget(); granted.forget() }

    fun load(c: Context) {
        app = c.applicationContext
        if (!loaded) { trip = Store.trip(c); curve = Store.curve(c); saved = trip; loaded = true }
    }

    /** Puts the finished drive into the history and starts counting again. */
    fun newTrip(c: Context, byKey: Boolean = false) {
        load(c)
        if (trip.metres > 0) History.add(c, trip)
        trip = Trip()
        saved = trip
        curve = Curve()
        Store.saveTrip(c, trip, curve)
        justStarted = byKey
    }

    @SuppressLint("MissingPermission")
    fun listen(c: Context) {
        load(c)
        if (listening || !allowed(c) || !hasGps(c)) return
        try {
            // As in the car test. Asking for one per second would drop the second half of a double reading.
            lm(c).requestLocationUpdates(LocationManager.GPS_PROVIDER, 0L, 0f, this, Looper.getMainLooper())
            listening = true
            watchSky(c, true)
            trace { "listening" }
        } catch (_: Exception) {
            // Some units switch GPS off completely; the speed card then says so.
        }
    }

    // ---- what GPS is doing while there is no speed yet

    private var satellites = 0
    private var used = 0
    private var since = 0L
    private var told = false
    private val sky = object : android.location.GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(s: android.location.GnssStatus) {
            satellites = (0 until s.satelliteCount).count { s.getCn0DbHz(it) > 0 }
            used = (0 until s.satelliteCount).count { s.usedInFix(it) }
        }
    }

    /** Says what is missing, so that a weak signal is not mistaken for a fault. */
    fun waiting(): String {
        val l = location
        return when {
            l != null && !l.hasSpeed() && age(l) < 5000 -> "GPS found, no speed yet"
            satellites > 0 -> "Waiting for GPS. Sees $satellites"
            else -> "No GPS signal yet"
        }
    }

    /** One line in the car log when GPS works, or after two minutes without it. Never the position. */
    private fun tell(found: Boolean) {
        if (told || since == 0L) return
        val s = (SystemClock.elapsedRealtime() - since) / 1000
        if (!found && s < 120) return
        told = true
        app?.let { Journal.add(it, if (found) "GPS found after $s s, $used satellites" else "No GPS position after $s s. Satellites heard: $satellites") }
    }

    @SuppressLint("MissingPermission")
    private fun watchSky(c: Context, on: Boolean) {
        try {
            if (on) lm(c).registerGnssStatusCallback(sky, Handler(Looper.getMainLooper())) else lm(c).unregisterGnssStatusCallback(sky)
        } catch (_: Exception) {
            // Then only the number of satellites is missing.
        }
        satellites = 0; used = 0; told = false; since = if (on) SystemClock.elapsedRealtime() else 0
    }

    fun pause(c: Context) {
        if (listening) { lm(c).removeUpdates(this); watchSky(c, false) }
        trace { "paused" }
        listening = false
        save(c)
    }

    fun save(c: Context) {
        lastSaved = SystemClock.elapsedRealtime()
        if (loaded && trip != saved) { Store.saveTrip(c, trip, curve); saved = trip }
    }

    fun saveSometimes(c: Context) { tell(false); if (SystemClock.elapsedRealtime() - lastSaved > 25_000) save(c) }

    private fun age(l: Location) = (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000

    /** Fresh speed in km/h, or null when there is none. */
    fun speed(): Int? = reading?.let { shownSpeed(it.speed.toDouble(), age(it)) }

    /** Direction is meaningful only while moving. */
    fun heading(): Float? = reading?.takeIf { it.hasBearing() && (speed() ?: 0) >= 5 }?.bearing

    /** The last direction driven, which stays true while the car stands. */
    var lastHeading: Float? = null; private set

    fun moving() = (speed() ?: 0) >= 5

    /** Told of every reading that has a speed, on the main thread: the speed chime and the Sport screen. */
    val watchers = ArrayList<(Location) -> Unit>()

    /** Silent unless switched on over USB for testing. Never contains the position. */
    private fun trace(text: () -> String) { if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, text()) }

    override fun onLocationChanged(l: Location) {
        // A long silence may have been a stop. Settle that first, so that these readings join the right drive.
        reading?.let { if (l.elapsedRealtimeNanos - it.elapsedRealtimeNanos > 60_000_000_000) app?.let(Starter::alive) }
        val before = reading
        trace { "gap ${before?.let { (l.elapsedRealtimeNanos - it.elapsedRealtimeNanos) / 1_000_000 }} ms, age ${age(l)} ms, speed ${if (l.hasSpeed()) l.speed else null}, accuracy ${l.accuracy}" }
        location = l
        if (!told) tell(true)
        if (!l.hasSpeed()) return
        reading = l
        heading()?.let { lastHeading = it }
        watchers.toList().forEach { it(l) }
        if (before != null) {
            val gap = (l.elapsedRealtimeNanos - before.elapsedRealtimeNanos) / 1_000_000
            trip = trip.plus(l.speed.toDouble(), gap, if (l.hasAccuracy()) l.accuracy.toDouble() else 99.0, goodTime(l.time, System.currentTimeMillis()))
            curve.add(shownSpeed(l.speed.toDouble(), 0)?.toDouble() ?: 0.0, gap / 1000.0)
            if (trip.real) justStarted = false
        }
    }

    // Android 10 and older call these; without them the app would crash there.
    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) = Unit
}

/**
 * Runs while the unit is awake: counts the trip behind other apps and notices the key. When the screen goes
 * off it stops GPS, so that a sleeping car does not lose battery to Raah.
 */
class DriveService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val beat = object : Runnable {
        override fun run() {
            Drive.listen(this@DriveService)
            Drive.saveSometimes(this@DriveService)
            // Whether the screen is on is asked in the background, because the unit's system can take long to answer.
            Back.ask.run { if (getSystemService(android.os.PowerManager::class.java).isInteractive) handler.post { if (!gone) Starter.alive(this@DriveService) } }
            handler.postDelayed(this, 30_000)
        }
    }
    private var gone = false
    private val key = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    handler.removeCallbacks(beat)
                    Drive.pause(c)
                    Guide.slept(c)
                    Starter.slept(c)
                }
                Intent.ACTION_SCREEN_ON -> {
                    Journal.add(c, "Screen on")
                    Guide.woke(c)
                    handler.removeCallbacks(beat)
                    handler.post(beat)
                }
            }
        }
    }

    /** Shows in the car log whether the headlights really change the unit's brightness. */
    private var bright = -1
    private val brightness = object : ContentObserver(handler) {
        override fun onChange(self: Boolean) {
            val now = Look.brightness(this@DriveService)
            if (now == bright) return
            Journal.add(this@DriveService, "Unit brightness $bright to $now")
            bright = now
        }
    }

    private val chime: (Location) -> Unit = { RoadLimit.reading(this, it); Chime.reading(this, it); Guide.reading(this, it) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("drive", "Trip and start-up", NotificationManager.IMPORTANCE_MIN))
        val open = PendingIntent.getActivity(this, 0, Intent(this, HomeActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        startForeground(
            1,
            Notification.Builder(this, "drive")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setContentTitle("Raah is counting your trip")
                .setContentIntent(open).build(),
        )
        registerReceiver(key, IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON) })
        bright = Look.brightness(this)
        contentResolver.registerContentObserver(Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS), false, brightness)
        Journal.add(this, "Raah's background part started, unit brightness $bright")
        Guide.resume(this)
        Drive.watchers.add(chime)
        beat.run()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() {
        gone = true
        handler.removeCallbacks(beat)
        Drive.watchers.remove(chime)
        unregisterReceiver(key)
        contentResolver.unregisterContentObserver(brightness)
        Drive.pause(this)
        super.onDestroy()
    }

    companion object {
        /** Also runs without the location permission, because the welcome needs it to notice the key. */
        fun start(c: Context) {
            if (!Store.setupDone(c)) return
            try {
                c.startForegroundService(Intent(c, DriveService::class.java))
            } catch (_: Exception) {
                // The home screen still works; only the trip stops while other apps are open.
            }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            // On this unit the event was never seen, so nothing depends on it. Only if Raah is the home app.
            if (HomeChoice.isDefault(context)) DriveService.start(context)
        }
    }
}
