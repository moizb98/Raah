package app.raah.home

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
        if (handled(c)) mark(c, true)
    }

    private fun begin(c: Context, off: Long?, greet: Boolean, openAlways: Boolean) {
        Parking.stopped(c, off)
        if (newTripDue(off)) Drive.newTrip(c, true)
        if (!greet) return Journal.add(c, "No welcome: Raah is not the home screen")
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

    fun install(c: Context) {
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val at = error.stackTrace.firstOrNull { it.className.startsWith("app.raah") }
                stepAside(c, "${error.javaClass.simpleName} at ${at?.fileName}:${at?.lineNumber}")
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

    fun fine(c: Context) { if (Store.get(c, "guard.unfinished") != null) Store.put(c, "guard.unfinished" to null) }
    fun reset(c: Context) = Store.put(c, "guard.unfinished" to null, "guard.message" to null)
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

class RaahApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Guard.install(this)
    }
}
