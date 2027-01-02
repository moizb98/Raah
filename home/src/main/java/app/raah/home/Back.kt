package app.raah.home

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Work that may have to wait. The car log of 2 January showed the unit's storage answering after 6 seconds and its
 * system after 25. Android closes a home screen that waits that long, and then asks for the home app again.
 * So the screen never waits itself: writing goes to one thread, questions to Android to another, each in order.
 */
class Back(name: String) {
    private val line = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, name).apply { isDaemon = true } }

    fun run(job: () -> Unit) {
        if (inline) return job()
        line.execute { try { job() } catch (e: Exception) { android.util.Log.w("Raah", "in the background", e) } }
    }

    fun later(ms: Long, job: () -> Unit) {
        if (inline) { Handler(Looper.getMainLooper()).postDelayed(job, ms); return }
        line.schedule({ try { job() } catch (e: Exception) { android.util.Log.w("Raah", "in the background", e) } }, ms, TimeUnit.MILLISECONDS)
    }

    /** Waits for everything asked before, but never longer than [ms]. Only where nothing is on the screen that could freeze. */
    fun settle(ms: Long): Boolean {
        if (inline) return true
        val done = CountDownLatch(1)
        run { done.countDown() }
        return done.await(ms, TimeUnit.MILLISECONDS)
    }

    /** The answer of [job] if it comes within [ms], otherwise [late]. The job itself is always finished. */
    fun <T> within(ms: Long, late: T, job: () -> T): T {
        if (inline) return job()
        val f = line.submit(job)
        return try { f.get(ms, TimeUnit.MILLISECONDS) } catch (_: TimeoutException) { late }
    }

    companion object {
        /** For the tests, where everything happens at once and in order. */
        @Volatile var inline = false
        val disk = Back("saving")
        val ask = Back("asking")
    }
}

/**
 * An answer from Android that is kept, and asked again in the background when it is older than [every] ms. Only the very
 * first time does anyone wait for it, and then half a second at most. Until an answer comes, it is [unknown].
 */
class Kept<T>(private val unknown: T, private val every: Long = 2000, private val read: () -> T) {
    private class Answer<T>(val value: T)
    @Volatile private var known: Answer<T>? = null
    @Volatile private var at = 0L
    @Volatile private var asking = false
    @Volatile private var waited = false

    fun get(): T {
        if (Back.inline) return read()
        if (!asking && (known == null || SystemClock.uptimeMillis() - at > every)) {
            asking = true
            Back.ask.run { try { known = Answer(read()); at = SystemClock.uptimeMillis() } finally { asking = false } }
            if (known == null && !waited && !stuck) { waited = true; if (!Back.ask.settle(500)) { stuck = true; Back.ask.run { stuck = false } } }
        }
        return known.let { if (it == null) unknown else it.value }
    }

    /** One half second of waiting is enough for all of them together. */
    private companion object { @Volatile var stuck = false }

    /** Asks without waiting, so that the answer is there when a screen needs it. */
    fun soon() { waited = true; if (!Back.inline) { at = 0; get() } }
    /** After the owner has changed something, the next answer is a new one. */
    fun forget() { known = null; waited = false }
}
