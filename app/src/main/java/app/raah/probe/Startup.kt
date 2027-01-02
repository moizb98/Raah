package app.raah.probe

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock

/** Test 3: which events arrive when the key is turned, and when. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        // Other apps can call this receiver too, so accept only the events it was made for.
        if (action !in EXPECTED) return
        Store.log(context, "BOOT", "Event ${short(action)}")
        if (action != Intent.ACTION_LOCKED_BOOT_COMPLETED) HomeProbe.check(context)
        if (StartupService.isOn(context)) StartupService.start(context)
    }

    companion object {
        private val EXPECTED = setOf(
            Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON", "com.htc.intent.action.QUICKBOOT_POWERON",
        )

        fun short(a: String) = a.removePrefix("android.intent.action.")
    }
}

/**
 * Runs only while the start-up test is switched on. Some events reach only a running app, so it stays
 * alive, notes them, and writes "still alive" every 10 seconds to show when the power was cut.
 */
class StartupService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val beat = object : Runnable {
        override fun run() {
            Store.heartbeat(this@StartupService)
            handler.postDelayed(this, 10_000)
        }
    }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // Sticky battery state is delivered immediately and says nothing about the key.
            if (isInitialStickyBroadcast) return
            Store.log(context, "BOOT", "Event ${BootReceiver.short(intent.action ?: return)}")
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> screenWasOff = true
                Intent.ACTION_SCREEN_ON -> if (screenWasOff) {
                    screenWasOff = false
                    SoundProbe.chimeAfter(context, "the screen came back", SystemClock.elapsedRealtime())
                }
            }
        }
    }
    private var screenWasOff = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("startup", "Start-up test", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        startForeground(
            1,
            Notification.Builder(this, "startup")
                .setSmallIcon(android.R.drawable.ic_menu_recent_history)
                .setContentTitle("Raah Test: start-up test is on")
                .setContentText("Tap to open. Switch it off there when finished.")
                .setContentIntent(open).build(),
        )

        val boot = Store.bootCount(this)
        Store.lastAlive(this)?.let { (b, at, wall) ->
            if (b != boot.toString()) {
                Store.log(this, "BOOT", "New power-on. Before that the unit was last alive at $wall, ${secs(at.toLongOrNull() ?: 0)} into its previous run")
            }
        }
        Store.log(this, "BOOT", "Start-up test running")

        registerReceiver(receiver, IntentFilter().apply { ACTIONS.forEach { addAction(it) } })
        beat.run()

        // Without a boot number, judge a new power-on by how recent it is.
        val newPowerOn = if (boot >= 0) Store.get(this, "startup.chimedBoot") != boot.toString() else SystemClock.elapsedRealtime() < 120_000
        if (newPowerOn) {
            Store.put(this, "startup.chimedBoot", boot.toString())
            SoundProbe.chimeAfter(this, "power-on", 0)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() {
        handler.removeCallbacks(beat)
        unregisterReceiver(receiver)
        super.onDestroy()
    }

    companion object {
        private val ACTIONS = listOf(
            Intent.ACTION_SCREEN_ON, Intent.ACTION_SCREEN_OFF, Intent.ACTION_USER_PRESENT, Intent.ACTION_SHUTDOWN,
            Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED,
            Intent.ACTION_DREAMING_STARTED, Intent.ACTION_DREAMING_STOPPED,
            // Guesses: names some Chinese head units are said to use for the ignition key.
            // This unit may use none of them. Listening for them is harmless.
            "com.fyt.boot.ACCON", "com.fyt.boot.ACCOFF", "com.glsx.boot.ACCON", "com.glsx.boot.ACCOFF",
            "android.intent.action.ACTION_MT_COMMAND_SLEEP_IN", "android.intent.action.ACTION_MT_COMMAND_SLEEP_OUT",
        )

        fun isOn(c: Context) = Store.get(c, "startup.on") == "1"

        fun start(c: Context) {
            try {
                c.startForegroundService(Intent(c, StartupService::class.java))
            } catch (e: Exception) {
                Store.log(c, "BOOT", "Could not start the start-up test: ${e.javaClass.simpleName}")
            }
        }

        fun setOn(c: Context, on: Boolean) {
            Store.put(c, "startup.on", if (on) "1" else null)
            if (on) {
                // The chime belongs to power-on, so do not play it at the moment the test is switched on.
                Store.put(c, "startup.chimedBoot", Store.bootCount(c).toString())
                start(c)
            } else {
                c.stopService(Intent(c, StartupService::class.java))
                Store.log(c, "BOOT", "Start-up test switched off")
            }
        }

        private fun bootEvents(c: Context) = Store.events(c).filter { it.tag == "BOOT" || it.tag == "HOME" || it.tag == "SOUND" || it.tag == "OPEN" }

        fun describe(c: Context): String {
            val boots = splitBoots(bootEvents(c))
            val out = arrayListOf(
                "Start-up test: " + if (isOn(c)) "ON" else "off",
                "Result: " + startupConclusion(boots),
                "Unit's own count of starts: " + Store.bootCount(c).let { if (it < 0) "Not available" else "$it" },
                "Clock on the unit now: ${Store.now()}",
            )
            for (b in boots.takeLast(3)) {
                out.add("Power-on (start number ${b.first().boot}), time since power-on:")
                b.filter { it.tag == "BOOT" || it.text.startsWith("Start-up chime") }.take(8)
                    .forEach { out.add("   +${secs(it.elapsedMs)}  ${it.text}") }
            }
            return out.joinToString("\n")
        }
    }
}
