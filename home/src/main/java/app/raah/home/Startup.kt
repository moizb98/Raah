package app.raah.home

import android.app.Application
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log

/** Decides what happens when the key is turned: after a full start, and after waking from sleep. */
object Starter {
    private var asleep = false

    private fun boot(c: Context) = Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, -1).toString()
    private fun handled(c: Context) = Store.get(c, "boot.handled") == boot(c)

    /** Notes that the unit is on. Waits until this start was handled, because that needs the older time. */
    fun alive(c: Context) {
        if (handled(c)) Store.put(c, "alive" to System.currentTimeMillis().toString())
    }

    fun setupFinished(c: Context) {
        Store.put(c, "boot.handled" to boot(c))
        alive(c)
    }

    /** Called whenever the home screen appears. Does something only the first time after a full start. */
    fun homeShown(c: Context) {
        if (!Store.setupDone(c) || handled(c)) return
        val off = offMinutes(Store.lastAlive(c), System.currentTimeMillis())
        Store.put(c, "boot.handled" to boot(c))
        alive(c)
        // Opened by hand long after the start: this is not the key being turned.
        val fresh = HomeChoice.isDefault(c) || SystemClock.elapsedRealtime() < 180_000
        begin(c, off, fresh, fresh)
    }

    fun slept() { asleep = true }

    fun woke(c: Context) {
        if (!asleep) return
        asleep = false
        val off = offMinutes(Store.lastAlive(c), System.currentTimeMillis())
        alive(c)
        // After a short stop without a welcome, the app that was open simply stays open.
        begin(c, off, HomeChoice.isDefault(c), false)
    }

    private fun begin(c: Context, off: Long?, greet: Boolean, openAlways: Boolean) {
        if (newTripDue(off)) Drive.newTrip(c)
        if (!greet) return
        if (welcomeDue(Store.welcome(c), Store.welcomeAfter(c), off)) WelcomeActivity.play(c)
        else if (openAlways || !Store.welcome(c)) Apps.autoStart(c)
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
        Log.w("Raah", "Stepped aside as home app: $why")
    }
}

class RaahApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Guard.install(this)
    }
}
