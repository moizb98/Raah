package app.raah.home

import android.content.Context
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.io.FileInputStream
import java.nio.channels.FileChannel
import java.util.concurrent.Executors

/**
 * Takes the owner to a place, without internet. It follows the car behind every screen and app, and the widgets only
 * read from it. Everything here belongs to the screen's thread, except finding the way, which has a thread of its own.
 */
object Guide {
    class Goal(val name: String, val context: String, val at: Spot)
    enum class State { OFF, WAITING, FINDING, ON, NO_WAY, ARRIVED }

    /** What the widgets show. */
    class Ahead(val step: Step, val metres: Double, val then: Step?, val left: Double, val seconds: Double)

    private const val KEY = "guide.goal"
    /** A place this close to the road counts as reached, in metres. */
    const val NEAR = 150.0
    private const val FRESH_NS = 10_000_000_000L
    /** After this long without the car, the drive is another one. */
    private const val FORGET_MS = 6 * 3600_000L

    var goal: Goal? = null; private set
    var state = State.OFF; private set
    /** Also read by the map's thread, which draws it. */
    @Volatile var route: Route? = null; private set
    @Volatile var at = 0.0; private set
    /** The car has left the route, and the next one is not there yet. */
    var searching = false; private set
    val active get() = state != State.OFF
    val on get() = state == State.ON

    private var follower: Follower? = null
    private var voice = Announcer()
    private var finding = false
    private var notBefore = 0L
    private var newRouteSaid = 0L
    private var savedAt = 0L
    private var resumed = false
    private var arrivedAt = 0L
    private var usedAt = 0L
    /** How far the place is from the end of the road. */
    private var gap = 0.0
    private val main = Handler(Looper.getMainLooper())

    // ---- the road file

    /** For the tests, which need the answer at once. */
    internal var inline = false
    private val worker = Executors.newSingleThreadExecutor { r -> Thread({ Process.setThreadPriority(4); r.run() }, "route") }
    private var ways: Ways? = null
    private fun work(job: () -> Unit) { if (inline) job() else worker.execute(job) }
    private fun back(job: () -> Unit) { if (inline) job() else main.post(job) }

    /** Read in place, as the map is. Only on the route thread. Tried again the next time if it fails. */
    private fun ways(c: Context): Ways? = ways ?: try {
        c.assets.openFd("roads.map").use { a -> FileInputStream(a.fileDescriptor).use { Ways(it.channel.map(FileChannel.MapMode.READ_ONLY, a.startOffset, a.length)) } }.also { ways = it }
    } catch (e: Exception) { Log.w("RaahGuide", "no road file", e); null }

    private var slowest = 0L
    private fun find(c: Context, from: Spot, heading: Float?, to: Spot, done: (Route?) -> Unit) {
        val app = c.applicationContext
        work {
            val t = SystemClock.elapsedRealtime()
            val r = try { ways(app)?.let { Route.find(it, from, heading, to) } } catch (e: Exception) { Log.w("RaahGuide", "no route", e); null } catch (_: OutOfMemoryError) { null }
            val ms = SystemClock.elapsedRealtime() - t
            // For the car log: how long this unit needs. Never where to.
            if (ms > slowest) { slowest = ms; if (ms > 100) Journal.add(app, "Directions: a route took $ms ms") }
            back { done(r) }
        }
    }

    /** The way from the car to a place that is only being looked at. Null if there is none, or the car's place is not known. */
    fun preview(c: Context, to: Spot, done: (Route?) -> Unit) { val l = Drive.location ?: return done(null); find(c, Spot.of(l.latitude, l.longitude), Drive.heading(), to, done) }

    // ---- start and end

    fun start(c: Context, g: Goal) {
        begin(g)
        save(c)
        Talk.started(c)
        Journal.add(c, "Directions started")
        fresh()?.let { look(c, it) }
    }

    private fun begin(g: Goal) {
        goal = g; state = State.WAITING; route = null; at = 0.0; follower = null; voice = Announcer()
        searching = false; finding = false; notBefore = 0; resumed = false
    }

    fun end(c: Context) {
        if (!active) return
        clear(c, State.OFF)
        Journal.add(c, "Directions ended")
    }

    private fun clear(c: Context, to: State) {
        state = to; route = null; follower = null; searching = false; finding = false
        if (to == State.OFF) goal = null
        Store.put(c, KEY to null)
        Talk.rest()
    }

    /** Only the place to go to is saved, never where the car is. */
    private fun save(c: Context) {
        val g = goal ?: return
        savedAt = SystemClock.elapsedRealtime()
        Store.put(c, KEY to listOf(g.at.x.toLong(), g.at.y.toLong(), System.currentTimeMillis(), g.name.replace('\t', ' '), g.context.replace('\t', ' ')).joinToString("\t"))
    }

    /** After the unit lost its power on the way, such as at a petrol station. */
    fun resume(c: Context, now: Long = System.currentTimeMillis()) {
        if (active) return
        val p = Store.get(c, KEY)?.split("\t") ?: return
        val g = try { Goal(p[3], p[4], Spot(p[0].toDouble(), p[1].toDouble())) } catch (_: Exception) { null }
        if (g == null || now - (p[2].toLongOrNull() ?: 0) !in -FORGET_MS..FORGET_MS) { Store.put(c, KEY to null); return }
        begin(g)
        resumed = true
    }

    /** The key was turned off. Whoever parks close by has arrived. */
    fun slept(c: Context) {
        if (state == State.ARRIVED || (on && (route?.metres ?: 0.0) - at < 400)) end(c) else if (active) { save(c); sleptAt = System.currentTimeMillis() }
    }
    private var sleptAt = 0L
    fun woke(c: Context, now: Long = System.currentTimeMillis()) { if (active && sleptAt > 0 && now - sleptAt > FORGET_MS) end(c); sleptAt = 0 }

    // ---- on the way

    private fun fresh() = Drive.location?.takeIf { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos < FRESH_NS }

    /** Every GPS reading that has a speed. */
    fun reading(c: Context, l: Location) { if (active) look(c, l) }

    private fun look(c: Context, l: Location) {
        val g = goal ?: return
        val now = SystemClock.elapsedRealtime()
        if (state == State.ARRIVED) { if (now - arrivedAt > 30_000) { state = State.OFF; goal = null }; return }
        // Too vague to tell one road from another.
        if (l.hasAccuracy() && l.accuracy > 60) return
        val here = Spot.of(l.latitude, l.longitude)
        if (resumed) { resumed = false; if (here.metresTo(g.at) < 400) return clear(c, State.OFF) }
        usedAt = now
        if (now - savedAt > 600_000) save(c)
        val f = follower
        if (f == null) return seek(c, here, g, now)
        val speed = if (l.hasSpeed()) l.speed.toDouble() else 0.0
        if (f.reading(here, Drive.heading(), speed, if (l.hasAccuracy()) l.accuracy.toDouble() else 15.0)) {
            // Parked away from the road, such as at a petrol station, there is nothing to find again.
            if (speed < 1.5) return
            searching = true
            return seek(c, here, g, now)
        }
        searching = false
        at = f.at
        if (f.left < 35 || (f.left < 90 && speed < 1.5)) {
            clear(c, State.ARRIVED)
            arrivedAt = now
            Talk.arrived(c, gap <= NEAR)
            Journal.add(c, "Directions: arrived")
            return
        }
        val (step, _) = f.route.next(f.at)
        val far = voice.due(step, step.at - f.at, speed) ?: return
        if (step.turn != Turn.ARRIVE || far > 0) Talk.turn(c, step, far)
    }

    private fun seek(c: Context, here: Spot, g: Goal, now: Long) {
        if (finding || now < notBefore) return
        finding = true
        if (route == null) state = State.FINDING
        Talk.ready(c)
        find(c, here, Drive.heading(), g.at) { r ->
            // The owner may have ended it, or chosen another place, in the meantime.
            if (goal !== g || state == State.ARRIVED) return@find
            finding = false
            val then = SystemClock.elapsedRealtime()
            notBefore = then + if (r == null) 15_000 else 8_000
            if (r == null) { if (route == null) state = State.NO_WAY; return@find }
            if (searching && then - newRouteSaid > 30_000) { newRouteSaid = then; Talk.newRoute(c) }
            gap = r.end.metresTo(g.at); route = r; at = 0.0; follower = Follower(r); voice = Announcer(); searching = false; state = State.ON
        }
    }

    // ---- for the screens

    fun ahead(): Ahead? {
        val r = route?.takeIf { on } ?: return null
        val (a, b) = r.next(at)
        // Far apart, the second turn is of no use yet.
        return Ahead(a, (a.at - at).coerceAtLeast(0.0), b?.takeIf { it.at - a.at < 400 }, r.metres - at, r.secondsLeft(at))
    }

    /** What is going on while there is no turn to show. */
    fun note(c: Context): String = when (state) {
        State.OFF -> ""
        State.ARRIVED -> if (gap <= NEAR) "You have arrived" else "Nearest road. ${turnDistance(gap)} to go"
        State.NO_WAY -> "No road found to this place"
        State.FINDING -> "Finding the way"
        State.WAITING -> if (!Drive.allowed(c)) "Location not allowed" else if (!Drive.isOn(c)) "Location is off" else "Waiting for GPS"
        State.ON -> if (searching) "Finding a new way" else if (SystemClock.elapsedRealtime() - usedAt > 10_000) "Waiting for GPS" else ""
    }

    /** Closer near a turn, so that the junction can be read. */
    fun zoom(): Double = ahead()?.let { if (it.metres < 260 && it.step.turn != Turn.ARRIVE) 16.4 else null } ?: RoadMapView.START_ZOOM

    /** In words, for the cards, the screen reader and the tests. */
    fun says(c: Context): String {
        val a = ahead()
        val n = note(c)
        if (a == null || n.isNotEmpty()) return "Directions to ${goal?.name ?: ""}. $n."
        return "${if (a.metres < 20) "Now" else "In ${turnDistance(a.metres)}"}: ${a.step.words}${a.step.onto?.let { ", $it" } ?: ""}. ${turnDistance(a.left)}, ${timeLeft(a.seconds)} to ${goal?.name}."
    }

    /** When the car gets there, by the clock of the unit. An estimate without traffic. */
    fun arrival(c: Context, a: Ahead) = Gauge.clock(c, System.currentTimeMillis() + (a.seconds * 1000).toLong())
}
