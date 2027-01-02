package app.raah.home

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewOutlineProvider
import java.io.FileInputStream
import java.nio.channels.FileChannel
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** The map inside the app. It is read in place, never copied, so it takes no extra storage and little memory. */
object Maps {
    const val CREDIT = "© OpenStreetMap contributors, Overture Maps"
    private var file: MapFile? = null
    private var tried = false
    private val tiles = object : android.util.LruCache<Long, Tile>(1_000_000) {
        override fun sizeOf(key: Long, value: Tile) = value.weight
    }

    /** One thread does all map work, so the screen never waits for it. */
    val worker = Executors.newSingleThreadExecutor { r -> Thread({
        // Below the screen. From 10 on, Android leaves a thread a twentieth of the processor, and the roads would come too late.
        android.os.Process.setThreadPriority(4); r.run()
    }, "map") }

    /** True once the map turned out to be unreadable. */
    @Volatile var missing = false; private set

    /** Null if the map cannot be read; the screens then say so. Only on the map thread, because it waits for the storage. */
    @Synchronized fun file(c: Context): MapFile? {
        if (!tried) {
            tried = true
            file = try {
                c.applicationContext.assets.openFd("pakistan.map").use { a ->
                    FileInputStream(a.fileDescriptor).use { MapFile(it.channel.map(FileChannel.MapMode.READ_ONLY, a.startOffset, a.length)) }
                }
            } catch (e: Exception) {
                Log.w("RaahMap", "no map", e)
                null
            }
            missing = file == null
        }
        return file
    }

    internal fun tile(f: MapFile, level: Int, x: Int, y: Int): Tile {
        val key = (level.toLong() shl 48) or (x.toLong() shl 24) or y.toLong()
        return tiles[key] ?: Tile(f.shapes(level, x, y)).also { tiles.put(key, it) }
    }

    private var pictures = 0
    private var slowest = 0L
    /** For the car log: how long this unit needs for one picture of the roads. Noted once for each start, after ten of them. */
    internal fun took(c: Context, ms: Long, zoom: Double) {
        if (zoom < 12.4) return
        slowest = max(slowest, ms)
        if (++pictures == 10) Journal.add(c, "Map: 10 pictures painted, the slowest in $slowest ms")
    }

    private var near: Pair<Long, List<Shape>>? = null

    /** All roads of one tile of the closest level. The last tile is kept, because a car stays in it for minutes. Only on the map thread. */
    internal fun roads(f: MapFile, x: Int, y: Int): List<Shape> {
        val key = (x.toLong() shl 32) or y.toLong()
        return (near?.takeIf { it.first == key } ?: (key to f.shapes(2, x, y).filter { it.kind <= Kind.SERVICE }).also { near = it }).second
    }

    /** The name or number of the road at [s], or null. Only on the map thread. */
    fun roadAt(f: MapFile, s: Spot): String? {
        val size = (WORLD shr f.tileZoom(2)).toDouble()
        val x = floor(s.x / size).toInt(); val y = floor(s.y / size).toInt()
        val metre = 4096 / size * (100 / s.metresTo(Spot(s.x + 100, s.y)))
        val px = (s.x / size - x) * 4096; val py = (s.y / size - y) * 4096
        // Within 25 metres. Of two roads side by side, the larger one is the likelier.
        var best = 25.0
        var name: String? = null
        for (r in roads(f, x, y)) {
            if (r.kind > Kind.STREET || r.link || (r.name ?: r.ref) == null) continue
            val a = r.rings[0]
            for (i in 2 until a.size step 2) {
                val dx = (a[i] - a[i - 2]).toDouble(); val dy = (a[i + 1] - a[i - 1]).toDouble()
                val t = (((px - a[i - 2]) * dx + (py - a[i - 1]) * dy) / (dx * dx + dy * dy).coerceAtLeast(1e-6)).coerceIn(0.0, 1.0)
                val d = hypot(a[i - 2] + t * dx - px, a[i - 1] + t * dy - py) / metre + r.kind
                if (d < best) { best = d; name = r.name ?: r.ref }
            }
        }
        return name
    }

    fun forget() = tiles.evictAll()
}

class Label(val kind: Int, val text: String, val ref: Boolean, val x: Float, val y: Float, val angle: Float, val length: Float, val size: Int = 0)

/** One tile made ready for drawing. Weight counts points, at roughly 10 bytes each. */
internal class Tile(shapes: List<Shape>) {
    val paths = arrayOfNulls<Path>(Kind.COUNT)
    val links = arrayOfNulls<Path>(Kind.COUNT)
    val labels = ArrayList<Label>()
    val weight: Int

    init {
        var points = 20
        for (s in shapes) {
            val first = s.rings[0]
            if (s.kind in Kind.CITY..Kind.HOSPITAL) {
                labels.add(Label(s.kind, s.name ?: "", false, first[0].toFloat(), first[1].toFloat(), 0f, 0f, s.ref?.toIntOrNull() ?: 0))
                points += 8
                continue
            }
            val set = if (s.link) links else paths
            val p = set[s.kind] ?: Path().also { set[s.kind] = it }
            for (r in s.rings) {
                p.moveTo(r[0].toFloat(), r[1].toFloat())
                for (i in 2 until r.size step 2) p.lineTo(r[i].toFloat(), r[i + 1].toFloat())
                if (s.kind == Kind.WATER || s.kind == Kind.PARK) p.close()
                points += r.size / 2
            }
            if (!s.link && s.kind <= Kind.STREET) {
                if (s.ref != null) middle(s, first, s.ref, true)
                if (s.name != null) middle(s, first, s.name, false)
            }
        }
        for (k in listOf(Kind.WATER, Kind.PARK)) paths[k]?.fillType = Path.FillType.EVEN_ODD
        weight = points
    }

    /** Puts the name at the middle of the line, along the direction that the road has there. */
    private fun middle(s: Shape, a: IntArray, text: String, ref: Boolean) {
        var all = 0f
        for (i in 2 until a.size step 2) all += hypot((a[i] - a[i - 2]).toFloat(), (a[i + 1] - a[i - 1]).toFloat())
        var left = all / 2
        for (i in 2 until a.size step 2) {
            val dx = (a[i] - a[i - 2]).toFloat()
            val dy = (a[i + 1] - a[i - 1]).toFloat()
            val l = hypot(dx, dy)
            if (l >= left && l > 0) {
                val x = a[i - 2] + dx * left / l
                val y = a[i - 1] + dy * left / l
                // Only names whose place is inside this tile, or the neighbour would draw them again.
                if (x in 0f..4096f && y in 0f..4096f) labels.add(Label(s.kind, text, ref, x, y, atan2(dy, dx), all))
                return
            }
            left -= l
        }
    }
}

/** Our own map colours, a dark set and a light set. */
class MapColours(night: Boolean, private val glass: Boolean = false) {
    /** On the home screen's glass the same dark map is deeper and bluer. */
    private fun dark(r: Int, g: Int, b: Int): Int = if (!glass) Color.rgb(r, g, b) else Color.rgb((r * 1.05 - 8).toInt().coerceIn(0, 255), (g * 1.15 - 5).toInt().coerceIn(0, 255), (b * 1.55 - 5).toInt().coerceIn(0, 255))
    val land = if (night) dark(17, 25, 32) else Color.rgb(233, 234, 228)
    val water = if (night) dark(22, 52, 74) else Color.rgb(160, 199, 219)
    val park = if (night) dark(22, 43, 38) else Color.rgb(203, 221, 190)
    val rail = if (night) dark(66, 74, 84) else Color.rgb(160, 160, 160)
    val street = if (night) dark(44, 57, 68) else Color.rgb(255, 255, 255)
    val minor = if (night) dark(56, 71, 84) else Color.rgb(255, 255, 255)
    val middle = if (night) dark(83, 102, 118) else Color.rgb(255, 255, 255)
    val main = if (night) dark(132, 151, 166) else Color.rgb(250, 221, 150)
    val motorway = if (night) dark(224, 178, 104) else Color.rgb(226, 148, 66)
    val edge = if (night) dark(9, 15, 20) else Color.rgb(178, 180, 172)
    val text = if (night) dark(232, 238, 242) else Color.rgb(28, 36, 42)
    val soft = if (night) dark(163, 180, 190) else Color.rgb(74, 86, 94)
    val sign = Color.rgb(0, 92, 66)
    /** The route: a blue that no road on the map has. */
    val way = if (night) Color.rgb(79, 168, 255) else Color.rgb(24, 112, 224)
    val edgeOfWay = if (night) Color.rgb(6, 16, 28) else Color.WHITE
    val fuel = Color.rgb(214, 120, 30)
    val hospital = Color.rgb(200, 52, 60)
}

/** Where the map looks: the world point at the middle, the zoom, and how far it is turned (degrees). */
data class Camera(val at: Spot, val zoom: Double, val turn: Float) {
    /** Pixels for one world unit. */
    fun scale(density: Float) = 256.0 * 2.0.pow(zoom) * density / WORLD
}

/** Draws a camera's view into a bitmap. Runs on the map thread only. */
internal class Painter(private val file: MapFile, private val look: Look, private val density: Float, glass: Boolean) {
    private val col = MapColours(look.night, glass)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val words = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { textAlign = Paint.Align.CENTER }
    private class Near(val tile: Tile, val x: Double, val y: Double, val size: Double)

    fun draw(b: Bitmap, cam: Camera, route: Route? = null, from: Double = 0.0) {
        val c = Canvas(b)
        c.drawColor(col.land)
        val s = cam.scale(density)
        val level = if (cam.zoom < 8.6) 0 else if (cam.zoom < 12.4) 1 else 2
        val size = (WORLD shr file.tileZoom(level)).toDouble()
        val a = Math.toRadians(cam.turn.toDouble())
        // Half the width and height of the area that the turned bitmap covers.
        val hw = (abs(cos(a)) * b.width + abs(sin(a)) * b.height) / 2 / s
        val hh = (abs(sin(a)) * b.width + abs(cos(a)) * b.height) / 2 / s
        val seen = ArrayList<Near>()
        for (y in floor((cam.at.y - hh) / size).toInt()..floor((cam.at.y + hh) / size).toInt()) {
            for (x in floor((cam.at.x - hw) / size).toInt()..floor((cam.at.x + hw) / size).toInt()) {
                if (x < 0 || y < 0) continue
                seen.add(Near(Maps.tile(file, level, x, y), x * size - cam.at.x, y * size - cam.at.y, size))
            }
        }
        val k = (size / 4096 * s).toFloat()
        fun each(draw: (Tile) -> Unit) {
            for (n in seen) {
                c.save()
                c.translate(b.width / 2f, b.height / 2f)
                c.rotate(cam.turn)
                c.translate((n.x * s).toFloat(), (n.y * s).toFloat())
                c.scale(k, k)
                if (n.tile.paths[Kind.WATER] != null || n.tile.paths[Kind.PARK] != null) c.clipRect(-1f, -1f, 4097f, 4097f)
                draw(n.tile)
                c.restore()
            }
        }
        val z = cam.zoom
        fun stroke(colour: Int, dp: Double) { line.color = colour; line.strokeWidth = (dp * density / k).toFloat() }
        each { t ->
            t.paths[Kind.PARK]?.let { fill.color = col.park; c.drawPath(it, fill) }
            t.paths[Kind.WATER]?.let {
                fill.color = col.water
                c.drawPath(it, fill)
                // The sea comes in pieces. A thin line of its own colour hides the joins from far away.
                if (z < 9) { stroke(col.water, 1.0); c.drawPath(it, line) }
            }
            if (z > 7) t.paths[Kind.RIVER]?.let { stroke(col.water, if (z < 9) 1.0 else 2.2); c.drawPath(it, line) }
            if (z > 10) t.paths[Kind.CANAL]?.let { stroke(col.water, if (z < 13) 1.0 else 2.4); c.drawPath(it, line) }
            if (z > 9.5) t.paths[Kind.RAIL]?.let { stroke(col.rail, 1.4); c.drawPath(it, line) }
        }
        // Roads grow with the zoom. Every road's dark edge is drawn before any road, so that crossings join.
        for (kind in Kind.SERVICE downTo Kind.MOTORWAY) {
            val w = width(kind, z)
            if (w <= 0) continue
            val edge = z > 12.4 && (kind <= Kind.SECONDARY || (!look.night && z > 14.5))
            if (edge) each { t ->
                stroke(col.edge, w + 2.2); t.paths[kind]?.let { c.drawPath(it, line) }
                stroke(col.edge, w * 0.62 + 2.2); t.links[kind]?.let { c.drawPath(it, line) }
            }
            val colour = when (kind) {
                Kind.MOTORWAY -> col.motorway
                Kind.TRUNK, Kind.PRIMARY -> col.main
                Kind.SECONDARY, Kind.TERTIARY -> col.middle
                Kind.MINOR -> col.minor
                else -> col.street
            }
            each { t ->
                stroke(colour, w); t.paths[kind]?.let { c.drawPath(it, line) }
                stroke(colour, w * 0.62); t.links[kind]?.let { c.drawPath(it, line) }
            }
        }
        route?.let { way(c, b, cam, s, it, from) }
        labels(c, b, seen, cam, s, a, k)
    }

    /** The way to go, and a dot at every turn. What lies behind the car, or outside the picture, is left out. */
    private fun way(c: Canvas, b: Bitmap, cam: Camera, s: Double, r: Route, from: Double) {
        val p = r.points
        val reach = hypot(b.width.toDouble(), b.height.toDouble()) / 2 + 30 * density
        fun x(i: Int) = ((p[2 * i] - cam.at.x) * s).toFloat()
        fun y(i: Int) = ((p[2 * i + 1] - cam.at.y) * s).toFloat()
        val line = Path()
        var lx = Float.NaN; var ly = 0f; var open = false
        var i = r.reached.binarySearch(from - 30).let { if (it < 0) -it - 2 else it }.coerceIn(0, r.size - 1)
        while (i < r.size) {
            val nx = x(i); val ny = y(i)
            // From far away many points fall on one pixel.
            if (!lx.isNaN() && i < r.size - 1 && abs(nx - lx) + abs(ny - ly) < 2 * density) { i++; continue }
            val near = !lx.isNaN() && max(lx, nx) > -reach && min(lx, nx) < reach && max(ly, ny) > -reach && min(ly, ny) < reach
            if (near) { if (!open) line.moveTo(lx, ly); line.lineTo(nx, ny) }
            open = near; lx = nx; ly = ny; i++
        }
        val w = (if (cam.zoom > 13) 10f else 6f) * density
        c.save()
        c.translate(b.width / 2f, b.height / 2f); c.rotate(cam.turn)
        this.line.color = col.edgeOfWay; this.line.strokeWidth = w + 5 * density; c.drawPath(line, this.line)
        this.line.color = col.way; this.line.strokeWidth = w; c.drawPath(line, this.line)
        if (cam.zoom > 13.5) for (t in r.steps) if (t.at > from && t.turn != Turn.ARRIVE) {
            val n = r.reached.binarySearch(t.at).let { if (it < 0) -it - 1 else it }.coerceAtMost(r.size - 1)
            if (abs(x(n)) > reach || abs(y(n)) > reach) continue
            fill.color = col.edgeOfWay; c.drawCircle(x(n), y(n), 8 * density, fill)
            fill.color = Color.WHITE; c.drawCircle(x(n), y(n), 6 * density, fill)
        }
        c.restore()
    }

    private fun width(kind: Int, z: Double): Double {
        val from = doubleArrayOf(0.0, 0.0, 5.0, 6.5, 8.6, 9.6, 12.4, 13.4, 15.0)[kind]
        if (z < from) return 0.0
        val full = doubleArrayOf(0.0, 9.0, 8.5, 8.0, 7.0, 6.0, 4.8, 4.0, 2.5)[kind]
        // Reaches its full width at zoom 15.5 and keeps growing slowly when closer.
        return max(0.9, full * 2.0.pow((min(z, 17.5) - 15.5) * if (z > 15.5) 0.6 else 0.36))
    }

    private class Put(val l: Label, val x: Float, val y: Float, val rank: Double)

    private fun labels(c: Canvas, b: Bitmap, seen: List<Near>, cam: Camera, s: Double, a: Double, k: Float) {
        val z = cam.zoom
        val list = ArrayList<Put>()
        for (n in seen) for (l in n.tile.labels) {
            val rank = when (l.kind) {
                Kind.CITY -> if (z < 6.6 && l.size < 4) continue else 0.9 - l.size * 0.1
                Kind.TOWN -> if (z < 7.5) continue else 1.9 - l.size * 0.1
                Kind.SUBURB -> if (z < 12.4) continue else 3.0
                Kind.VILLAGE -> if (z < 12.4) continue else 6.0
                Kind.FUEL, Kind.HOSPITAL -> if (z < 14.2) continue else 5.0
                else -> {
                    if (l.ref) { if (z < 8 || l.length * k < 50 * density) continue else 2.0 + l.kind * 0.1 }
                    else if (z < 12.4 || (l.kind > Kind.SECONDARY && z < 14) || (l.kind > Kind.TERTIARY && z < 15.3)) continue
                    else 4.0 + l.kind * 0.3
                }
            }
            val wx = (n.x + l.x * n.size / 4096) * s
            val wy = (n.y + l.y * n.size / 4096) * s
            val x = (b.width / 2 + wx * cos(a) - wy * sin(a)).toFloat()
            val y = (b.height / 2 + wx * sin(a) + wy * cos(a)).toFloat()
            if (x in 0f..b.width.toFloat() && y in 0f..b.height.toFloat()) list.add(Put(l, x, y, rank - min(0.09, l.length * k / 20_000.0)))
        }
        list.sortWith(compareBy({ it.rank }, { it.l.text }))
        val taken = ArrayList<RectF>()
        fun free(r: RectF): Boolean {
            if (taken.any { RectF.intersects(it, r) }) return false
            taken.add(r)
            return true
        }
        val names = HashMap<String, MutableList<Put>>()
        for (p in list) {
            if (taken.size > 90) break
            val l = p.l
            // The same road is cut into many pieces; its name is not repeated close by.
            val road = l.kind <= Kind.STREET
            if (road && names[l.text]?.any { hypot(it.x - p.x, it.y - p.y) < (if (l.ref) 260 else 320) * density } == true) continue
            val shown = when {
                l.kind == Kind.FUEL || l.kind == Kind.HOSPITAL -> dot(c, p, z, ::free)
                l.ref -> sign(c, p, ::free)
                road -> along(c, p, a, k, ::free)
                else -> town(c, p, z, ::free)
            }
            if (shown && road) names.getOrPut(l.text) { ArrayList() }.add(p)
        }
    }

    private fun write(c: Canvas, t: String, x: Float, y: Float, colour: Int) {
        words.style = Paint.Style.STROKE
        words.strokeWidth = 4 * density
        words.strokeJoin = Paint.Join.ROUND
        words.color = col.land
        c.drawText(t, x, y, words)
        words.style = Paint.Style.FILL
        words.color = colour
        c.drawText(t, x, y, words)
    }

    private fun town(c: Canvas, p: Put, z: Double, free: (RectF) -> Boolean): Boolean {
        val big = p.l.kind == Kind.CITY
        words.typeface = if (p.l.kind == Kind.VILLAGE) android.graphics.Typeface.DEFAULT else Ui.MEDIUM
        words.textSize = density * (if (big) 21f else if (p.l.kind == Kind.TOWN) 18f else 16f)
        val w = words.measureText(p.l.text) / 2 + 8 * density
        if (!free(RectF(p.x - w, p.y - 14 * density, p.x + w, p.y + 12 * density))) return false
        write(c, p.l.text, p.x, p.y + 6 * density, if (big || p.l.kind == Kind.TOWN) col.text else col.soft)
        return true
    }

    private fun sign(c: Canvas, p: Put, free: (RectF) -> Boolean): Boolean {
        words.typeface = Ui.MEDIUM
        words.textSize = 14 * density
        val w = words.measureText(p.l.text) / 2 + 7 * density
        val r = RectF(p.x - w, p.y - 11 * density, p.x + w, p.y + 11 * density)
        if (!free(r)) return false
        fill.color = col.sign
        c.drawRoundRect(r, 5 * density, 5 * density, fill)
        words.style = Paint.Style.FILL
        words.color = Color.WHITE
        c.drawText(p.l.text, p.x, p.y + 5 * density, words)
        return true
    }

    private fun along(c: Canvas, p: Put, a: Double, k: Float, free: (RectF) -> Boolean): Boolean {
        words.typeface = android.graphics.Typeface.DEFAULT
        words.textSize = 15 * density
        val w = words.measureText(p.l.text)
        if (w > p.l.length * k * 1.15f) return false
        // Never upside down.
        var turn = Math.toDegrees(p.l.angle + a).mod(180.0)
        if (turn > 90) turn -= 180
        val t = Math.toRadians(turn)
        val hw = (abs(cos(t)) * w + abs(sin(t)) * 16 * density).toFloat() / 2
        val hh = (abs(sin(t)) * w + abs(cos(t)) * 16 * density).toFloat() / 2
        if (!free(RectF(p.x - hw, p.y - hh, p.x + hw, p.y + hh))) return false
        c.save()
        c.rotate(turn.toFloat(), p.x, p.y)
        write(c, p.l.text, p.x, p.y + 5 * density, col.soft)
        c.restore()
        return true
    }

    private fun dot(c: Canvas, p: Put, z: Double, free: (RectF) -> Boolean): Boolean {
        val r = 9 * density
        if (!free(RectF(p.x - r, p.y - r, p.x + r, p.y + r))) return false
        val fuel = p.l.kind == Kind.FUEL
        fill.color = if (fuel) col.fuel else col.hospital
        c.drawCircle(p.x, p.y, r, fill)
        fill.color = Color.WHITE
        if (fuel) c.drawCircle(p.x, p.y, r * 0.4f, fill) else {
            c.drawRect(p.x - r * 0.6f, p.y - r * 0.18f, p.x + r * 0.6f, p.y + r * 0.18f, fill)
            c.drawRect(p.x - r * 0.18f, p.y - r * 0.6f, p.x + r * 0.18f, p.y + r * 0.6f, fill)
        }
        if (z > 15) {
            words.typeface = android.graphics.Typeface.DEFAULT
            words.textSize = 14 * density
            val w = words.measureText(p.l.text) / 2
            if (free(RectF(p.x - w, p.y + r + density, p.x + w, p.y + r + 18 * density))) write(c, p.l.text, p.x, p.y + r + 14 * density, col.soft)
        }
        return true
    }
}

/**
 * The moving map. The map thread paints a picture somewhat larger than the view; the screen only shifts and turns that
 * picture, which is cheap. A new one is painted when the car nears the edge of it, turns, or the zoom changes.
 */
@SuppressLint("ClickableViewAccessibility", "ViewConstructor")
open class RoadMapView(c: Context, protected val look: Look, private val touchable: Boolean, private val glass: Boolean = false) : View(c) {
    protected val density = resources.displayMetrics.density
    /** Only on the map thread. */
    private val painter by lazy { Maps.file(c)?.let { Painter(it, look, density, glass) } }
    private val main = Handler(Looper.getMainLooper())
    private class Picture(val bitmap: Bitmap, var camera: Camera, val route: Route?)
    private var front: Picture? = null
    private var spare: Bitmap? = null
    private var painting = false
    private var gone = false

    var camera = Camera(Spot.of(30.3, 69.4), 5.4, 0f); protected set
    var following = true; private set
    /** True: the way ahead is up. False: north is up. */
    var aheadUp = true
        set(v) { field = v; if (!v) camera = camera.copy(turn = 0f); seen = null; step() }
    /** How far down the view the car sits, from 0 to 1. */
    var carHeight = 0.5f
    /** Slides between two positions instead of jumping once a second. */
    var smooth = false
    /** The shortest time between two steps of the slide. */
    protected var pause = 40L
    /** How far the map may turn before it is painted again with its names upright. */
    protected var tilt = 4f
    var pin: Spot? = null
        set(v) { field = v; invalidate() }
    /** A way that is only being looked at. Otherwise the map shows the one that is being driven. */
    var preview: Route? = null
        set(v) { field = v; invalidate() }
    private fun way() = preview ?: Guide.route
    private var autoZoom = START_ZOOM
    var onMoved: () -> Unit = {}
    var onHold: (Spot) -> Unit = {}
    private var everPlaced = false

    private var car: Spot? = null
    private var carFrom: Spot? = null
    private var carTo: Spot? = null
    private var carAt = 0L
    private var turnFrom = 0f
    private var turnTo = 0f
    private var direction = 0f
    private var turning = false
    private var seen: android.location.Location? = null
    private val arrow = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    protected val blit = Paint(Paint.FILTER_BITMAP_FLAG)
    private val m = Matrix()

    val available get() = !Maps.missing
    val hasPosition get() = car != null

    private val next = Runnable { waiting = false; drawn++; invalidate() }
    private var waiting = false
    /** For the tests: how many steps the slide has taken. */
    internal var drawn = 0; private set

    private val tick = object : Runnable {
        override fun run() { step(); main.postDelayed(this, 500) }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); gone = false }
    override fun onDetachedFromWindow() { main.removeCallbacks(tick); main.removeCallbacks(next); waiting = false; gone = true; front = null; spare = null; super.onDetachedFromWindow() }
    override fun onWindowVisibilityChanged(v: Int) {
        super.onWindowVisibilityChanged(v)
        main.removeCallbacks(tick)
        if (v == VISIBLE) main.post(tick) else spare = null
    }

    /** Takes over a new position, if there is one. */
    private fun step() {
        if (front?.route !== way()) invalidate()
        Guide.zoom().let { if (it != autoZoom && everPlaced) { autoZoom = it; if (following) { camera = camera.copy(zoom = it); glide(); invalidate() } } }
        val l = Drive.location ?: return
        if (l === seen) return
        seen = l
        val to = Spot.of(l.latitude, l.longitude)
        Drive.heading()?.let { direction = it }
        carFrom = car ?: to
        carTo = to
        carAt = SystemClock.uptimeMillis()
        turnFrom = camera.turn
        // GPS directions sway by a few degrees. The map does not sway with them; the arrow shows them.
        val off = abs((-direction - turnTo + 540f).mod(360f) - 180f)
        if (!aheadUp) turnTo = 0f else if (off > 5) turnTo = -direction
        if (!everPlaced) { everPlaced = true; autoZoom = Guide.zoom(); camera = Camera(to, autoZoom, turnTo); turnFrom = turnTo }
        // A jump, such as the first fix after a tunnel, is not slid over.
        if (!smooth || carFrom!!.metresTo(to) > 200) { carFrom = to; turnFrom = turnTo }
        glide()
        invalidate()
    }

    /** Moves the car, and the map with it, towards the newest position. Returns false when it has arrived. */
    private fun glide(): Boolean {
        val a = carFrom ?: return false
        val b = carTo ?: return false
        val t = if (a == b && turnFrom == turnTo) 1.0 else ((SystemClock.uptimeMillis() - carAt) / 1000.0).coerceIn(0.0, 1.0)
        val now = Spot(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
        car = now
        if (following) {
            val turn = turnFrom + ((turnTo - turnFrom + 540f).mod(360f) - 180f) * min(1.0, t * 1.5).toFloat()
            camera = centred(now, camera.zoom, turn)
        }
        turning = following && turnFrom != turnTo && t * 1.5 < 1
        return t < 1
    }

    /** The camera that puts [at] where the car belongs on the screen. */
    private fun centred(at: Spot, zoom: Double, turn: Float): Camera {
        val cam = Camera(at, zoom, turn)
        return cam.copy(at = world(cam, width / 2f, height * (1 - carHeight)))
    }

    private fun world(cam: Camera, px: Float, py: Float): Spot {
        val s = cam.scale(density)
        val a = Math.toRadians(-cam.turn.toDouble())
        val dx = (px - width / 2f) / s
        val dy = (py - height / 2f) / s
        return Spot(cam.at.x + dx * cos(a) - dy * sin(a), cam.at.y + dx * sin(a) + dy * cos(a))
    }

    private fun screen(s: Spot): FloatArray {
        val k = camera.scale(density)
        val a = Math.toRadians(camera.turn.toDouble())
        val dx = (s.x - camera.at.x) * k
        val dy = (s.y - camera.at.y) * k
        return floatArrayOf((width / 2 + dx * cos(a) - dy * sin(a)).toFloat(), (height / 2 + dx * sin(a) + dy * cos(a)).toFloat())
    }

    fun follow() {
        following = true
        turnFrom = camera.turn
        turnTo = if (aheadUp) -direction else 0f
        if (camera.zoom < 12) camera = camera.copy(zoom = START_ZOOM)
        glide()
        invalidate()
        onMoved()
    }

    /** All of a route, with room around it for the cards. */
    fun showAll(r: Route) {
        val p = r.points
        var l = p[0]; var t = p[1]; var x = l; var y = t
        for (i in p.indices step 2) { l = min(l, p[i]); x = max(x, p[i]); t = min(t, p[i + 1]); y = max(y, p[i + 1]) }
        val fit = min(width * 0.45 / max(1.0, (x - l).toDouble()), height * 0.45 / max(1.0, (y - t).toDouble()))
        show(Spot((l + x) / 2.0, (t + y) / 2.0), (ln(fit * WORLD / 256 / density) / ln(2.0)).coerceIn(5.2, 16.0))
    }
    fun show(at: Spot, zoom: Double) { everPlaced = true; following = false; camera = Camera(at, zoom, 0f); invalidate(); onMoved() }
    fun zoomBy(d: Double) { zoomTo(camera.zoom + d, width / 2f, if (following) height * carHeight else height / 2f) }

    private fun zoomTo(z: Double, px: Float, py: Float) {
        val to = z.coerceIn(5.2, 18.0)
        val hold = world(camera, px, py)
        val next = camera.copy(zoom = to)
        val moved = world(next, px, py)
        camera = next.copy(at = Spot(next.at.x + hold.x - moved.x, next.at.y + hold.y - moved.y))
        invalidate()
    }

    private val moves = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(first: MotionEvent?, e: MotionEvent, dx: Float, dy: Float): Boolean {
            val was = following
            following = false
            everPlaced = true
            camera = camera.copy(at = world(camera, width / 2f + dx, height / 2f + dy))
            invalidate()
            if (was) onMoved()
            return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean { zoomTo(camera.zoom + 1, e.x, e.y); return true }
        override fun onLongPress(e: MotionEvent) { if (!pinch.isInProgress) onHold(world(camera, e.x, e.y)) }
    })
    private val pinch: ScaleGestureDetector = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean { zoomTo(camera.zoom + ln(d.scaleFactor.toDouble()) / ln(2.0), d.focusX, d.focusY); return true }
    })

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!touchable) return super.onTouchEvent(e)
        pinch.onTouchEvent(e)
        if (!pinch.isInProgress) moves.onTouchEvent(e)
        return true
    }

    /** Is the picture still good enough for this camera? */
    private fun stale(p: Picture): Boolean {
        val k = camera.scale(density)
        val off = hypot((camera.at.x - p.camera.at.x) * k, (camera.at.y - p.camera.at.y) * k)
        val spareEdge = (min(p.bitmap.width - width, p.bitmap.height - height) / 2f).coerceAtLeast(1f)
        val turned = abs((camera.turn - p.camera.turn + 540f).mod(360f) - 180f)
        return p.route !== way() || abs(camera.zoom - p.camera.zoom) > 0.02 || turned > (if (turning) tilt else 0.05f) || off > spareEdge * 0.5
    }

    private fun paintIfNeeded() {
        if (!available || painting || gone || width == 0 || height == 0) return
        if (front?.let { !stale(it) } == true) return
        painting = true
        val cam = camera
        val route = way()
        val done = if (preview == null) Guide.at else 0.0
        val room = (min(width, height) * 0.45f).toInt().coerceAtLeast(40)
        val w = width + room
        val h = height + room
        val target = spare?.takeIf { it.width == w && it.height == h }
        spare = null
        val app = context.applicationContext
        Maps.worker.execute {
            val from = SystemClock.uptimeMillis()
            val made = try {
                val ready = painter
                if (ready == null) null else (target ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)).also { ready.draw(it, cam, route, done) }
            } catch (e: Exception) {
                Log.w("RaahMap", "not painted", e)
                null
            } catch (e: OutOfMemoryError) {
                Maps.forget()
                null
            }
            Maps.took(app, SystemClock.uptimeMillis() - from, cam.zoom)
            main.post {
                painting = false
                if (!gone && made != null) {
                    spare = front?.bitmap
                    front = Picture(made, cam, route)
                    invalidate()
                } else if (Maps.missing) invalidate()
            }
        }
    }

    /** Milliseconds until the map has moved by about one pixel. Drawing it more often would show nothing new. */
    private fun pace(): Long {
        val a = carFrom ?: return pause; val b = carTo ?: return pause
        val k = camera.scale(density)
        val shift = hypot(b.x - a.x, b.y - a.y) * k
        // The way ahead is turned within two thirds of a second. At the edge of the view one degree is the longest way.
        val turn = Math.toRadians(abs((turnTo - turnFrom + 540f).mod(360f) - 180f).toDouble()) * 1.5 * max(width, height) / 2
        return (1000 / max(1.0, shift + turn)).toLong().coerceIn(pause, maxOf(pause, 500L))
    }

    private val land = MapColours(look.night, glass).land
    /** Whether [paste] covers all of the ground. */
    protected open val filled = false
    /** The home screen's map has a shape of its own and replaces these three. */
    protected open fun ground(c: Canvas, colour: Int) = c.drawColor(colour)
    protected open fun paste(c: Canvas, b: Bitmap, at: Matrix) = c.drawBitmap(b, at, blit)

    override fun onDraw(c: Canvas) {
        val sliding = smooth && glide()
        paintIfNeeded()
        val p = front
        if (p == null) {
            ground(c, land)
        } else {
            val now = camera.scale(density)
            val a = Math.toRadians(camera.turn.toDouble())
            val dx = (p.camera.at.x - camera.at.x) * now
            val dy = (p.camera.at.y - camera.at.y) * now
            val s = (now / p.camera.scale(density)).toFloat()
            m.setTranslate(-p.bitmap.width / 2f, -p.bitmap.height / 2f)
            m.postScale(s, s)
            m.postRotate(camera.turn - p.camera.turn)
            val x = (width / 2 + dx * cos(a) - dy * sin(a)).toFloat()
            val y = (height / 2 + dx * sin(a) + dy * cos(a)).toFloat()
            // Without the graphics chip, whole pixels of an upright picture are only copied. Anything else is worked out point by point.
            val plain = !c.isHardwareAccelerated && abs(s - 1) < 0.001f && abs(camera.turn - p.camera.turn) < 0.05f
            if (plain) m.setTranslate((x - p.bitmap.width / 2f).roundToInt().toFloat(), (y - p.bitmap.height / 2f).roundToInt().toFloat()) else m.postTranslate(x, y)
            blit.isFilterBitmap = !plain
            if (!filled) ground(c, land)
            paste(c, p.bitmap, m)
        }
        pin?.let { screen(it).let { (x, y) -> drawPin(c, x, y) } }
        car?.let { screen(it).let { (x, y) -> drawCar(c, x, y) } }
        // Only one next step at a time. Each drawing used to ask for one more, also when something else had caused it, and
        // while driving they added up until the unit did nothing but draw the map.
        if (sliding && !waiting) { waiting = true; main.postDelayed(next, pace()) }
    }

    protected open fun drawCar(c: Canvas, x: Float, y: Float) {
        val old = seen?.let { (SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos) > 10_000_000_000L } ?: true
        val r = 15 * density
        c.save()
        c.translate(x, y)
        c.rotate(direction + camera.turn)
        arrow.reset()
        arrow.moveTo(0f, -r); arrow.lineTo(r * 0.78f, r * 0.85f); arrow.lineTo(0f, r * 0.45f); arrow.lineTo(-r * 0.78f, r * 0.85f); arrow.close()
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 5 * density; paint.strokeJoin = Paint.Join.ROUND
        paint.color = if (look.night) Color.rgb(9, 15, 20) else Color.WHITE
        c.drawPath(arrow, paint)
        paint.style = Paint.Style.FILL
        // Grey when GPS has gone quiet, so that an old position does not look like a live one.
        paint.color = if (old) look.soft else if (glass || (look.night && way() != null)) Color.WHITE else look.accent
        c.drawPath(arrow, paint)
        c.restore()
    }

    private fun drawPin(c: Canvas, x: Float, y: Float) {
        val r = 13 * density
        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(226, 62, 72)
        arrow.reset()
        arrow.moveTo(x, y); arrow.lineTo(x - r * 0.88f, y - r * 1.5f); arrow.lineTo(x + r * 0.88f, y - r * 1.5f); arrow.close()
        c.drawPath(arrow, paint)
        c.drawCircle(x, y - r * 2, r, paint)
        paint.color = Color.WHITE
        c.drawCircle(x, y - r * 2, r * 0.4f, paint)
    }

    companion object { const val START_ZOOM = 15.0 }
}

/**
 * The small live map beside another app in split-screen. A tap opens the full map. It redraws only when a new position
 * arrives.
 */
@SuppressLint("ViewConstructor")
class MapCardView(private val a: Activity, look: Look) : RoadMapView(a, look, false) {
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11 * density; color = MapColours(look.night).soft }
    private val message = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 18 * density; color = MapColours(look.night).text; textAlign = Paint.Align.CENTER; typeface = Ui.MEDIUM }
    private val band = Paint().apply { color = MapColours(look.night).land; alpha = 205 }

    init {
        carHeight = 0.62f
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, 18 * density)
        }
        clipToOutline = true
        contentDescription = "Map. Opens the full map and the search."
        setOnClickListener { a.startActivity(Intent(a, MapActivity::class.java)) }
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val note = if (!available) "Map not available" else if (hasPosition) null else if (!Drive.allowed(a)) "Location not allowed" else "Waiting for GPS"
        if (note != null) {
            val w = message.measureText(note) / 2 + 12 * density
            c.drawRoundRect(width / 2f - w, height / 2f - 18 * density, width / 2f + w, height / 2f + 16 * density, 9 * density, 9 * density, band)
            c.drawText(note, width / 2f, height / 2f + 6 * density, message)
        }
        val w = small.measureText(Maps.CREDIT)
        // The credit must always be readable, so on a narrow card it takes the shorter form.
        val credit = if (w + 24 * density < width) Maps.CREDIT else "© OpenStreetMap"
        val cw = small.measureText(credit)
        c.drawRect(width - cw - 20 * density, height - 17 * density, width.toFloat(), height.toFloat(), band)
        c.drawText(credit, width - cw - 12 * density, height - 5 * density, small)
    }
}
