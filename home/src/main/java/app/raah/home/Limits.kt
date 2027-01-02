package app.raah.home

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.location.Location
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot

// ---------------------------------------------------------------- which road (no Android here, so that it can be tested alone)

/** A road, or the part of it with one limit. [limit] is what the map says in km/h, 0 when it says nothing. [small] is a street or less. */
data class OnRoad(val name: String?, val limit: Int, val small: Boolean = false)

/** A road near the car. A lower [score] is likelier: metres away, and a little more for small roads. */
class Candidate(val road: OnRoad, val score: Double)

/** The roads within 25 m of [s] that run the way the car is going, the likeliest first. [x] and [y] are the tile of [s]. */
fun roadsAt(shapes: List<Shape>, size: Double, x: Int, y: Int, s: Spot, heading: Float): List<Candidate> {
    val metre = 4096 / size * (100 / s.metresTo(Spot(s.x + 100, s.y)))
    val px = (s.x / size - x) * 4096; val py = (s.y / size - y) * 4096
    val reach = REACH * metre
    val best = HashMap<OnRoad, Double>()
    for (r in shapes) {
        val a = r.rings[0]
        val extra = r.kind * 1.5 + if (r.link) 4 else 0
        for (i in 2 until a.size step 2) {
            val ax = a[i - 2]; val ay = a[i - 1]; val bx = a[i]; val by = a[i + 1]
            // Nearly every piece ends here, so this costs little even in the middle of Lahore.
            if (minOf(ax, bx) > px + reach || maxOf(ax, bx) < px - reach || minOf(ay, by) > py + reach || maxOf(ay, by) < py - reach) continue
            val dx = (bx - ax).toDouble(); val dy = (by - ay).toDouble()
            val t = (((px - ax) * dx + (py - ay) * dy) / (dx * dx + dy * dy).coerceAtLeast(1e-6)).coerceIn(0.0, 1.0)
            val d = hypot(ax + t * dx - px, ay + t * dy - py) / metre
            if (d > REACH) continue
            // North is up, so the direction of a line is measured from there. Either way along it counts.
            val off = abs((Math.toDegrees(atan2(dx, -dy)) - heading).mod(180.0)).let { minOf(it, 180 - it) }
            if (off > 30) continue
            val road = OnRoad(r.name ?: r.ref, r.limit, r.kind >= Kind.MINOR)
            val score = d + extra
            if (score < (best[road] ?: Double.MAX_VALUE)) best[road] = score
        }
    }
    return best.map { Candidate(it.key, it.value) }.sortedBy { it.score }
}
private const val REACH = 25.0

/**
 * Settles on a road. Where two roads with different limits lie too close to tell apart, such as a flyover or a service
 * road, it stays on the road it was on, or says nothing. A change counts only after three readings in a row agree.
 */
class RoadKeeper {
    var road: OnRoad? = null; private set
    private var next: OnRoad? = null
    private var times = 0

    fun reading(near: List<Candidate>): OnRoad? {
        val best = near.firstOrNull()
        val close = near.filter { it.score < best!!.score + TOO_CLOSE }
        val pick = when {
            best == null -> null
            close.all { it.road.limit == best.road.limit } -> best.road
            else -> road?.takeIf { r -> close.any { it.road == r } }
        }
        if (pick == road) { times = 0; next = null; return road }
        if (pick == next && times > 0) times++ else { next = pick; times = 1 }
        if (times >= 3) { road = pick; times = 0; next = null }
        return road
    }

    fun forget() { road = null; next = null; times = 0 }

    private companion object { const val TOO_CLOSE = 6.0 }
}

/**
 * A limit that the owner set, for one road where the map says [map]. 0 means no sign. Many towns have a Mall Road, so
 * it counts only in its own area: a square of about 65 km and the ones around it. Every housing scheme has a Street 5,
 * so for small roads the square is about 4 km.
 */
data class OwnLimit(val name: String, val map: Int, val cx: Int, val cy: Int, val kmh: Int) {
    fun fits(r: OnRoad, x: Int, y: Int) = r.name == name && r.limit == map && abs(x - cx) <= 1 && abs(y - cy) <= 1
    companion object {
        /** The numbers of the two sizes never meet: in Pakistan the large squares are below 512 and the small ones above 3000. */
        fun area(v: Double, small: Boolean) = (v / (WORLD shr if (small) 13 else 9)).toInt()
        fun encode(all: List<OwnLimit>) = all.joinToString("\n") { "${it.map}|${it.cx}|${it.cy}|${it.kmh}|${it.name}" }
        fun decode(s: String?): List<OwnLimit> = s.orEmpty().lines().mapNotNull { l ->
            val p = l.split('|', limit = 5); val n = p.take(4).map { it.toIntOrNull() }
            if (p.size < 5 || null in n) null else OwnLimit(p[4], n[0]!!, n[1]!!, n[2]!!, n[3]!!)
        }
    }
}

// ---------------------------------------------------------------- the limit where the car is

/**
 * The limit of the road the car is on: the owner's own, or the map's. Nothing is shown where neither is known. All
 * looking up happens on the map's thread. The roads driven stay in memory only; a limit that the owner sets is saved
 * with the road's name and its area.
 */
object RoadLimit {
    /** A road of this drive, with the area it is in. */
    data class Driven(val road: OnRoad, val cx: Int, val cy: Int)

    private val keeper = RoadKeeper()
    private val hand = Handler(Looper.getMainLooper())
    private var here: Driven? = null
    private var at = 0L
    private var asked = 0L
    private var looking = false
    /** Where the car was some metres ago, for units whose GPS tells no direction. */
    private var behind: Location? = null
    private val roads = ArrayList<Driven>()
    private var saved: String? = null
    private var own = emptyList<OwnLimit>()

    fun shown(c: Context) = Store.on(c, "limit.show", true)

    private fun own(c: Context): List<OwnLimit> {
        val s = Store.get(c, "limit.own")
        if (s != saved) { saved = s; own = OwnLimit.decode(s) }
        return own
    }
    fun ownFor(c: Context, d: Driven): OwnLimit? = own(c).find { it.fits(d.road, d.cx, d.cy) }

    /** In km/h, or null when it is not known, or when GPS has been silent for ten seconds. */
    fun now(c: Context): Int? {
        val h = here ?: return null
        if (SystemClock.elapsedRealtime() - at > 10_000) return null
        return (ownFor(c, h)?.kmh ?: h.road.limit).takeIf { it > 0 }
    }

    /** The last roads of this drive, newest first, and then the other roads that the owner has set. */
    fun list(c: Context): List<Driven> = roads + own(c).filter { o -> roads.none { o.fits(it.road, it.cx, it.cy) } }.map { Driven(OnRoad(it.name, it.map, it.cx > 512), it.cx, it.cy) }

    /** [kmh] null goes back to what the map says. */
    fun set(c: Context, d: Driven, kmh: Int?) {
        val name = d.road.name ?: return
        val rest = own(c).filter { !it.fits(d.road, d.cx, d.cy) }
        val all = if (kmh == null) rest else (rest + OwnLimit(name, d.road.limit, d.cx, d.cy, kmh)).takeLast(300)
        Store.put(c, "limit.own" to OwnLimit.encode(all))
    }

    /** Every GPS reading, on the main thread. It only hands the question over, once a second and one at a time. */
    fun reading(c: Context, l: Location) {
        if (!shown(c) && !Chime.follows(c)) { here = null; return }
        val t = SystemClock.elapsedRealtime()
        // While the car stands or GPS is vague, the road stays as it was. Direction means nothing then.
        if (l.speed < 2.5f) { if (here != null && t - at < 10_000) at = t; return }
        val b = behind
        val gone = b?.distanceTo(l) ?: 0f
        if (b == null || gone > 10) behind = l
        val heading = if (l.hasBearing()) l.bearing else if (b != null && gone > 10 && gone < 200) b.bearingTo(l) else return
        if (!l.hasAccuracy() || l.accuracy > 25 || looking || t - asked < 900) return
        asked = t; looking = true
        val s = Spot.of(l.latitude, l.longitude); val app = c.applicationContext
        // After a tunnel or a sleep the car may be elsewhere.
        val fresh = t - at > 10_000
        Maps.worker.execute {
            val road = try {
                if (fresh) keeper.forget()
                Maps.file(app)?.let { f ->
                    val size = (WORLD shr f.tileZoom(2)).toDouble()
                    val x = floor(s.x / size).toInt(); val y = floor(s.y / size).toInt()
                    keeper.reading(roadsAt(Maps.roads(f, x, y), size, x, y, s, heading))
                }
            } catch (_: Exception) { null }
            hand.post { looking = false; at = t; arrived(road?.let { Driven(it, OwnLimit.area(s.x, it.small), OwnLimit.area(s.y, it.small)) }) }
        }
    }

    private fun arrived(d: Driven?) {
        here = d
        if (d?.road?.name == null) return
        val known = roads.indexOfFirst { it.road == d.road }
        if (known == 0) return
        if (known > 0) roads.removeAt(known)
        roads.add(0, d)
        if (roads.size > 10) roads.removeAt(10)
    }

    /** For the tests, which share one process. */
    internal fun forget() { here = null; at = 0; asked = 0; looking = false; behind = null; roads.clear() }
}

// ---------------------------------------------------------------- setting a road's limit

/** The last roads of this drive. The owner sets or corrects their limits here, only while the car stands. */
class RoadsActivity : Activity() {
    private var chosen: RoadLimit.Driven? = null
    private var list: ScrollView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        chosen = RoadLimit.list(this).firstOrNull()
        show()
    }

    private fun set(d: RoadLimit.Driven, kmh: Int?) {
        if (Drive.moving()) Toast.makeText(this, WAIT, Toast.LENGTH_LONG).show() else { RoadLimit.set(this, d, kmh); show() }
    }

    private fun show() {
        val look = Look.now(this)
        val ui = Ui(this, look)
        Look.dim(this, look.night)
        window.statusBarColor = look.back; window.navigationBarColor = look.back
        val narrow = resources.configuration.screenWidthDp < 900
        val all = RoadLimit.list(this)
        val now = chosen?.takeIf { it in all } ?: all.firstOrNull()
        chosen = now
        fun map(d: RoadLimit.Driven) = if (d.road.limit > 0) "map says ${d.road.limit}" else "not in the map"
        val body = ui.column().apply {
            addView(ui.text("The sign on the road always counts. Limits in the map come from volunteers, and some are old or missing. ${Maps.CREDIT}.", 18f, look.soft).apply { setPadding(0, 0, 0, ui.dp(12)) })
            if (now == null) {
                addView(ui.text("No roads yet. Drive a little, stop, and come back here. Your last ten roads then appear in this list.", 22f))
                return@apply
            }
            addView(ui.grid(all.map { d ->
                val own = RoadLimit.ownFor(this@RoadsActivity, d)
                val says = if (own == null) map(d) else "yours: ${if (own.kmh == 0) "no sign" else own.kmh}"
                ui.button("${d.road.name}, $says", d == now) { chosen = d; show() }
            }, if (narrow) 1 else 2))
            val own = RoadLimit.ownFor(this@RoadsActivity, now)
            addView(ui.text("Limit on ${now.road.name}", 24f, bold = true).apply { setPadding(0, ui.dp(8), 0, ui.dp(2)) })
            addView(ui.text((if (now.road.small) "It counts within a few kilometres, because many streets share a name." else "It counts for this road in this area, wherever the map says the same as here."), 18f, look.soft).apply { setPadding(0, 0, 0, ui.dp(10)) })
            addView(ui.grid(VALUES.map { v -> ui.button("$v", own?.kmh == v) { set(now, v) } }, if (narrow) 4 else 6))
            addView(ui.grid(listOf(
                ui.button(if (now.road.limit > 0) "As in the map: ${now.road.limit}" else "As in the map: not known", own == null) { set(now, null) },
                ui.button("No sign on this road", own?.kmh == 0) { set(now, 0) },
            ), if (narrow) 1 else 2))
        }
        val y = list?.scrollY ?: 0
        val scroll = ScrollView(this).apply { addView(body, MATCH_PARENT, WRAP_CONTENT); post { scrollTo(0, y) } }
        list = scroll
        setContentView(ui.column().apply {
            setBackgroundColor(look.back)
            setPadding(ui.dp(14), ui.dp(12), ui.dp(14), 0)
            addView(ui.line().apply {
                addView(ui.button("Done", true) { finish() }, LinearLayout.LayoutParams(ui.dp(130), WRAP_CONTENT))
                addView(ui.oneLine(ui.text("Road speed limits", 28f, bold = true)), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = ui.dp(20) })
            })
            addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = ui.dp(12) })
        })
    }

    companion object {
        private val VALUES = listOf(20, 30, 40, 50, 60, 70, 80, 90, 100, 110, 120)
        private const val WAIT = "You can set a road's limit when the car stands still"
        fun open(a: Activity) {
            if (Drive.moving()) Toast.makeText(a, WAIT, Toast.LENGTH_LONG).show()
            else a.startActivity(Intent(a, RoadsActivity::class.java))
        }
    }
}
