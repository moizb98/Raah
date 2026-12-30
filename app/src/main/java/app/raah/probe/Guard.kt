package app.raah.probe

import android.app.Application
import android.content.Context

/**
 * Safety net. If Raah Test crashes, or repeatedly fails to finish starting while it is the home app,
 * it takes itself out of the way, so that the unit's own home screen always comes back.
 */
object Guard {
    private const val MAX_UNFINISHED = 3

    fun install(c: Context) {
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val at = error.stackTrace.firstOrNull { it.className.startsWith("app.raah") }
                Store.log(c, "CRASH", "${error.javaClass.simpleName}: ${error.message?.take(200)} at ${at?.fileName}:${at?.lineNumber}")
                stepAside(c, "Raah Test crashed")
            } catch (_: Throwable) {
                // Nothing here may stop Android from closing the app normally.
            }
            next?.uncaughtException(thread, error)
        }
    }

    /** Counts openings as home that never finish, which also catches freezes and sudden kills. */
    fun homeStarting(c: Context) {
        if (!HomeProbe.offered(c)) return
        val n = (Store.get(c, "guard.unfinished")?.toIntOrNull() ?: 0) + 1
        Store.put(c, "guard.unfinished", n.toString())
        if (n >= MAX_UNFINISHED) stepAside(c, "Raah Test did not finish starting $n times in a row")
    }

    fun homeIsFine(c: Context) {
        if (Store.get(c, "guard.unfinished") != null) Store.put(c, "guard.unfinished", null)
    }

    fun reset(c: Context) {
        Store.put(c, "guard.unfinished", null)
        Store.put(c, "guard.message", null)
    }

    private fun stepAside(c: Context, why: String) {
        val active = HomeProbe.offered(c) || StartupService.isOn(c)
        Store.put(c, "guard.unfinished", null)
        if (!active) return
        Store.put(c, "startup.on", null)
        Store.put(c, "guard.message", why)
        if (HomeProbe.offered(c)) HomeProbe.setOffered(c, false)
        Store.log(c, "GUARD", "$why, so it stopped being the home app and switched the start-up test off")
    }
}

class RaahApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Guard.install(this)
    }
}
