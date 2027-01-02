package app.raah.home

import android.app.Activity
import android.app.Application
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log

/** Decides what happens when the key is turned: after a full start, and after waking from sleep. */
object Starter {
    private fun boot(c: Context) = Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, -1).toString()
    private fun handled(c: Context) = Store.get(c, "boot.handled") == boot(c)

    private fun mark(c: Context, screenOff: Boolean) = Store.put(
        c, "mark" to Mark(boot(c), System.currentTimeMillis(), SystemClock.elapsedRealtime(), SystemClock.uptimeMillis(), screenOff).encode(),
    )

    /** Notes that the unit is on. First looks whether it slept, which also works if Raah was closed meanwhile. */
    fun alive(c: Context) {
        if (!handled(c)) return
        // With the screen dark the key is still off, whatever woke the unit for a moment.
        if (!c.getSystemService(PowerManager::class.java).isInteractive) return
        val last = Store.mark(c)
        val off = carWasOff(last, boot(c), SystemClock.elapsedRealtime(), SystemClock.uptimeMillis())
        val minutes = minutesOff(last, boot(c), System.currentTimeMillis(), SystemClock.elapsedRealtime())
        mark(c, false)
        if (off) {
            Journal.add(c, "Key on again after about ${minutes ?: "?"} min" + if (last?.screenOff == true) "" else " (slept without a screen-off message)")
            begin(c, minutes, HomeChoice.isDefault(c), false)
        }
    }

    fun setupFinished(c: Context) {
        Store.put(c, "boot.handled" to boot(c))
        mark(c, false)
    }

    /** Called whenever the home screen appears. After a full start it greets; otherwise it checks for a missed wake. */
    fun homeShown(c: Context) {
        if (!Store.setupDone(c)) return
        if (handled(c)) return alive(c)
        val off = minutesOff(Store.mark(c), boot(c), System.currentTimeMillis(), SystemClock.elapsedRealtime())
        Store.put(c, "boot.handled" to boot(c))
        mark(c, false)
        Journal.add(c, "Full start, off for about ${off ?: "?"} min")
        // Opened by hand long after the start: this is not the key being turned.
        val fresh = HomeChoice.isDefault(c) || SystemClock.elapsedRealtime() < 180_000
        begin(c, off, fresh, fresh)
    }

    fun slept(c: Context) {
        Journal.add(c, "Screen off")
        AutoPlay.cancel()
        if (handled(c)) mark(c, true)
    }

    private fun begin(c: Context, off: Long?, greet: Boolean, openAlways: Boolean) {
        if (newTripDue(off)) Drive.newTrip(c, true)
        if (!greet) return Journal.add(c, "No welcome: Raah is not the home screen")
        AutoPlay.keyOn(c)
        if (welcomeDue(Store.welcome(c), Store.welcomeAfter(c), off)) WelcomeActivity.play(c)
        else {
            Journal.add(c, if (Store.welcome(c)) "No welcome: off for less than ${Store.welcomeAfter(c)} min" else "No welcome: switched off")
            if (openAlways || !Store.welcome(c)) Apps.autoStart(c)
        }
    }
}

/** Raah as the home app. It is offered only after the owner asks, and can always be taken back. */
object HomeChoice {
    private fun alias(c: Context) = ComponentName(c.packageName, "app.raah.home.HomeAlias")
    fun intent(): Intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun offered(c: Context) = c.packageManager.getComponentEnabledSetting(alias(c)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    fun offer(c: Context, on: Boolean) {
        if (on) Guard.reset(c)
        c.packageManager.setComponentEnabledSetting(
            alias(c),
            if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
    }

    fun isDefault(c: Context) =
        c.packageManager.resolveActivity(intent(), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == c.packageName

    /** The unit's other home screens. Settings registers an emergency one, and Raah Test is no use here. */
    fun others(c: Context): List<AppEntry> = c.packageManager.queryIntentActivities(intent(), 0)
        .filter { it.activityInfo.packageName != c.packageName && it.activityInfo.packageName != "app.raah.probe" && !it.activityInfo.name.contains("FallbackHome") }
        .map { AppEntry(it.loadLabel(c.packageManager).toString(), it.activityInfo.packageName, it.activityInfo.name) }

    fun open(c: Context, a: AppEntry): Boolean = Apps.tryStart(c, intent().setClassName(a.pkg, a.activity))

    /** Screens where the owner can choose the home app, best first. */
    fun screens(c: Context): List<Intent> {
        val list = ArrayList<Intent>()
        if (Build.VERSION.SDK_INT >= 29) {
            val rm = c.getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME) && !rm.isRoleHeld(RoleManager.ROLE_HOME)) list.add(rm.createRequestRoleIntent(RoleManager.ROLE_HOME))
        }
        list.add(Intent(Settings.ACTION_HOME_SETTINGS))
        // With no default chosen, pressing Home makes Android ask.
        list.add(intent())
        return list
    }
}

/**
 * Safety net. If Raah crashes, or three times in a row fails to finish starting while it is the home app,
 * it takes itself out of the way, so that the unit's own home screen always comes back.
 */
object Guard {
    private const val MAX_UNFINISHED = 3
    private const val MAX_CLOSED = 3

    fun install(c: Context) {
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val at = error.stackTrace.firstOrNull { it.className.startsWith("app.raah") }
                stepAside(c, "${error.javaClass.simpleName} at ${at?.fileName}:${at?.lineNumber}")
                // Raah ends here, so what was just noted must reach the storage first.
                if (Thread.currentThread().name != "saving") Back.disk.settle(2000)
            } catch (_: Throwable) {
                // Nothing here may stop Android from closing the app normally.
            }
            next?.uncaughtException(thread, error)
        }
    }

    /** Counts openings that never finish, which also catches freezes and sudden kills. */
    fun starting(c: Context) {
        if (!HomeChoice.offered(c)) return
        val n = Store.int(c, "guard.unfinished", 0) + 1
        Store.put(c, "guard.unfinished" to n.toString())
        if (n >= MAX_UNFINISHED) stepAside(c, "Raah did not finish starting $n times in a row")
    }

    // ---- closings that leave no error message: a fault in the graphics driver, or Android giving up on a frozen screen

    private fun flag(c: Context) = java.io.File(c.filesDir, "on-screen")
    private fun now(c: Context) = "${Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, -1)} ${c.packageManager.getPackageInfo(c.packageName, 0).lastUpdateTime}"

    /** A small file that exists only while the home screen is shown. */
    fun shown(c: Context, on: Boolean) {
        val app = c.applicationContext
        Back.disk.run { try { if (on) flag(app).writeText(now(app)) else flag(app).delete() } catch (_: Exception) { } }
    }

    /**
     * Called when Raah starts. If the file is still there, the last Raah ended in front of the owner. It then goes back to
     * Lite mode, and after the third time the unit's own home screen takes over.
     */
    fun lookBack(c: Context) {
        val f = flag(c)
        val last = try { if (f.exists()) f.readText() else return } catch (_: Exception) { return }
        f.delete()
        // After a power cut or an update this is normal.
        if (last != now(c)) return
        // Only closings within a day of each other count together.
        val at = System.currentTimeMillis()
        val n = if (at - (Store.get(c, "guard.closedAt")?.toLongOrNull() ?: 0) < 86_400_000) Store.int(c, "guard.closed", 0) + 1 else 1
        Journal.add(c, "Raah was closed while it was on the screen ($n). Lite mode was ${if (Store.lite(c)) "on" else "off, now on"}")
        Store.put(c, "guard.closed" to n.toString(), "guard.closedAt" to at.toString(), "lite" to "1")
        if (n >= MAX_CLOSED) { Store.put(c, "guard.closed" to null); stepAside(c, "Raah was closed unexpectedly $n times") }
    }

    fun fine(c: Context) { if (Store.get(c, "guard.unfinished") != null) Store.put(c, "guard.unfinished" to null) }
    fun reset(c: Context) = Store.put(c, "guard.unfinished" to null, "guard.message" to null, "guard.closed" to null)
    fun message(c: Context) = Store.get(c, "guard.message")

    private fun stepAside(c: Context, why: String) {
        Store.put(c, "guard.unfinished" to null)
        if (!HomeChoice.offered(c)) return
        Store.put(c, "guard.message" to why)
        HomeChoice.offer(c, false)
        Journal.add(c, "Raah stepped aside: $why")
        Log.w("Raah", "Stepped aside as home app: $why")
    }
}

/** Notes in the car log when any of Raah's screens does not answer for three seconds, and where it was busy. */
object Watch {
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    @Volatile private var turn = 0

    /** Watches while one of Raah's screens is shown, whichever it is. */
    fun install(app: Application) = app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
        private var shown = 0
        override fun onActivityStarted(a: Activity) { if (shown++ == 0) on(app, true) }
        override fun onActivityStopped(a: Activity) { if (--shown == 0) on(app, false) }
        override fun onActivityCreated(a: Activity, b: android.os.Bundle?) {}
        override fun onActivityResumed(a: Activity) {}
        override fun onActivityPaused(a: Activity) {}
        override fun onActivitySaveInstanceState(a: Activity, b: android.os.Bundle) {}
        override fun onActivityDestroyed(a: Activity) {}
    })

    private fun on(c: Context, on: Boolean) {
        val mine = ++turn
        if (Back.inline) return
        if (!on) return
        val app = c.applicationContext
        Thread({
            var noted = 0
            while (mine == turn && noted < 5) {
                val answer = java.util.concurrent.CountDownLatch(1)
                main.post { answer.countDown() }
                val from = SystemClock.uptimeMillis()
                if (!answer.await(3, java.util.concurrent.TimeUnit.SECONDS) && mine == turn) {
                    val busy = android.os.Looper.getMainLooper().thread.stackTrace
                    val at = busy.firstOrNull { it.className.startsWith("app.raah") }
                    // Below the names that every question to the unit's system has in common is the one that says what was asked.
                    val asked = busy.filter { f -> listOf("Binder", "Proxy", "MessageQueue").none { it in f.className } && f.className.startsWith("android") }.take(3).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}" }
                    // Noted at once, because Android may close Raah before it answers again.
                    val note = "Raah does not answer, busy ${if (at != null) "at ${at.fileName}:${at.lineNumber} ${at.methodName}" else "in Android itself"}, $asked"
                    Journal.add(app, note)
                    // The car log cannot be saved while the storage itself is what stands still.
                    Log.w("Raah", note + busy.take(12).joinToString("") { " < ${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" })
                    answer.await()
                    noted++
                    Journal.add(app, "Raah answers again after ${(SystemClock.uptimeMillis() - from) / 1000} s")
                }
                Thread.sleep(2000)
            }
        }, "watch").apply { isDaemon = true }.start()
    }
}

class RaahApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Guard.install(this)
        Watch.install(this)
        Guard.lookBack(this)
        Type.load(this)
        Music.soon(this)
    }
}
