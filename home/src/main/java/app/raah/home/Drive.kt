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

/** Live GPS values and the trip. The position is never logged, and only [Parking] may keep it. */
object Drive : LocationListener {
    /** Used for sunset and for the parking spot. */
    var location: Location? = null; private set
    /** The latest reading that has a speed. Some units send each position twice, once without and once with it. */
    private var reading: Location? = null
    var trip = Trip(); private set
    private const val TAG = "RaahGps"
    private var loaded = false
    private var listening = false
    private var lastSaved = 0L
    private var saved = Trip()
    private var app: Context? = null
    /** Seconds the car has been standing, to save the spot once at each stop. */
    private var stood = 0.0
    /** True from the key being turned until the new drive is under way: the home screen then shows the last drive. */
    var justStarted = false; private set

    fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    private fun lm(c: Context) = c.getSystemService(LocationManager::class.java)
    fun hasGps(c: Context) = lm(c).allProviders.contains(LocationManager.GPS_PROVIDER)
    fun isOn(c: Context) = hasGps(c) && lm(c).isProviderEnabled(LocationManager.GPS_PROVIDER)

    fun load(c: Context) {
        app = c.applicationContext
        if (!loaded) { trip = Store.trip(c); saved = trip; loaded = true }
    }

    /** Puts the finished drive into the history and starts counting again. */
    fun newTrip(c: Context, byKey: Boolean = false) {
        load(c)
        if (trip.metres > 0) History.add(c, trip)
        trip = Trip()
        saved = trip
        Store.saveTrip(c, trip)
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
            trace { "listening" }
        } catch (_: Exception) {
            // Some units switch GPS off completely; the speed card then says so.
        }
    }

    fun pause(c: Context) {
        if (listening) lm(c).removeUpdates(this)
        trace { "paused" }
        listening = false
        save(c)
    }

    fun save(c: Context) {
        lastSaved = SystemClock.elapsedRealtime()
        if (loaded && trip != saved) { Store.saveTrip(c, trip, *Parking.toSave(c, location)); saved = trip }
    }

    fun saveSometimes(c: Context) { if (SystemClock.elapsedRealtime() - lastSaved > 10_000) save(c) }

    private fun age(l: Location) = (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000

    /** Fresh speed in km/h, or null when there is none. */
    fun speed(): Int? = reading?.let { shownSpeed(it.speed.toDouble(), age(it)) }

    /** Direction is meaningful only while moving. */
    fun heading(): Float? = reading?.takeIf { it.hasBearing() && (speed() ?: 0) >= 5 }?.bearing

    fun moving() = (speed() ?: 0) >= 5

    /** Silent unless switched on over USB for testing. Never contains the position. */
    private fun trace(text: () -> String) { if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, text()) }

    override fun onLocationChanged(l: Location) {
        // A long silence may have been a stop. Settle that first, so that these readings join the right drive.
        reading?.let { if (l.elapsedRealtimeNanos - it.elapsedRealtimeNanos > 60_000_000_000) app?.let(Starter::alive) }
        val before = reading
        trace { "gap ${before?.let { (l.elapsedRealtimeNanos - it.elapsedRealtimeNanos) / 1_000_000 }} ms, age ${age(l)} ms, speed ${if (l.hasSpeed()) l.speed else null}, accuracy ${l.accuracy}" }
        location = l
        if (!l.hasSpeed()) return
        reading = l
        if (before != null) {
            val gap = (l.elapsedRealtimeNanos - before.elapsedRealtimeNanos) / 1_000_000
            trip = trip.plus(l.speed.toDouble(), gap, if (l.hasAccuracy()) l.accuracy.toDouble() else 99.0, goodTime(l.time, System.currentTimeMillis()))
            if (trip.real) justStarted = false
            // The power may go at any moment after the car stops, so the spot is saved as soon as it stands still.
            val was = stood
            stood = if (l.speed * 3.6 < STANDING_KMH) stood + gap / 1000.0 else 0.0
            if (was < 3 && stood >= 3) app?.let(::save)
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
            Starter.alive(this@DriveService)
            handler.postDelayed(this, 15_000)
        }
    }
    private val key = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    handler.removeCallbacks(beat)
                    Drive.pause(c)
                    Starter.slept(c)
                }
                Intent.ACTION_SCREEN_ON -> {
                    Journal.add(c, "Screen on")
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
        beat.run()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() {
        handler.removeCallbacks(beat)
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
