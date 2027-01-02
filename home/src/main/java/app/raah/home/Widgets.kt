package app.raah.home

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.text.format.DateFormat
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// The widgets in the capsule of the home screen. Each draws in points from its own middle, so that it looks the same in
// the capsule and small in the list of widgets. What does not change is painted once into a picture.

val AMBER = Color.rgb(255, 177, 61)
val GREEN = Color.rgb(79, 224, 176)
val RED = Color.rgb(255, 106, 88)
val VIOLET = Color.rgb(140, 123, 255)
private val ROSE = Color.rgb(255, 122, 168)
private val TRACK = Color.rgb(26, 37, 51)

/** Letters, lines and fills for the glass. */
class Pen {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.FILTER_BITMAP_FLAG)
    fun fill(colour: Int): Paint = p.apply { shader = null; maskFilter = null; style = Paint.Style.FILL; color = colour }
    fun line(colour: Int, width: Float, cap: Paint.Cap = Paint.Cap.ROUND): Paint = fill(colour).apply { style = Paint.Style.STROKE; strokeWidth = width; strokeCap = cap; strokeJoin = Paint.Join.ROUND }

    /** Long texts get smaller, down to three quarters, and are then cut short. */
    fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, colour: Int = Color.WHITE, face: Typeface = Type.glass, align: Paint.Align = Paint.Align.CENTER, room: Float = 0f) {
        fill(colour); p.typeface = face; p.textAlign = align; p.textSize = size
        var t = s
        if (room > 0) {
            val w = p.measureText(t)
            if (w > room) p.textSize = size * (room / w).coerceAtLeast(0.75f)
            if (p.measureText(t) > room) { while (t.length > 1 && p.measureText("$t…") > room) t = t.dropLast(1); t = t.trimEnd() + "…" }
        }
        c.drawText(t, x, y, p)
    }

    fun width(s: String, size: Float, face: Typeface): Float { p.typeface = face; p.textSize = size; return p.measureText(s) }

    companion object { val SOFT = Color.rgb(160, 176, 198) }
}

/** An arc of light. It is painted once in full, with its glow, and then uncovered as far as needed. */
class Ring(private val r: Float, private val start: Float, private val sweep: Float, private val colour: Int, private val width: Float) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT; strokeWidth = WIDE }
    private val box = RectF(-r, -r, r, r)
    private var scale = 0f

    private fun paint(s: Float) {
        scale = s
        val half = r + WIDE / 2 + 2
        val b = Bitmap.createBitmap((half * 2 * s).toInt().coerceAtLeast(1), (half * 2 * s).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.scale(s, s); c.translate(half, half)
        val q = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = colour }
        for ((w, a, blur) in listOf(Triple(width * 4, 50, 11f), Triple(width * 2, 150, 4f))) { q.strokeWidth = w; q.alpha = a; q.maskFilter = BlurMaskFilter(blur * s.coerceAtLeast(0.3f), BlurMaskFilter.Blur.NORMAL); c.drawArc(box, start, sweep, false, q) }
        q.maskFilter = null; q.strokeWidth = width; q.color = CockpitView.mix(colour, Color.WHITE, 0.72f); c.drawArc(box, start, sweep, false, q)
        p.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setScale(1 / s, 1 / s); postTranslate(-half, -half) }) }
    }

    /** [share] from 0 to 1. [s] is how many pixels one point has. */
    fun draw(c: Canvas, share: Float, s: Float) {
        if (share <= 0.002f) return
        if (scale != s) paint(s)
        // A little beyond both ends, where the rounded ends and the glow are.
        val extra = if (sweep >= 360) 0f else 3f
        c.drawArc(box, start - extra, sweep * share.coerceAtMost(1f) + extra + if (share >= 1) extra else 0f, false, p)
    }

    private companion object { const val WIDE = 34f }
}

/** A widget that is drawn here: a face that is painted once, and live values on it. */
abstract class Gauge(protected val deck: Deck, private val wide: Float, private val high: Float) : View(deck.a), Piece {
    protected val pen = Pen()
    protected val s get() = width / wide
    private var face: Bitmap? = null
    private var shown: Any? = null

    /** The values that are on the screen, in a form that can be compared. */
    protected abstract fun read(): Any
    /** What never or seldom changes. */
    protected open fun face(c: Canvas) = Unit
    protected abstract fun live(c: Canvas)
    override fun tap(x: Float, y: Float) = Unit

    override fun refresh() { val n = read(); if (n != shown) { shown = n; changed() } }
    protected open fun changed() = invalidate()
    protected fun newFace() { face = null; invalidate() }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) { face = null }

    override fun onDraw(c: Canvas) {
        if (shown == null) shown = read()
        val f = face ?: Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888).also { val k = Canvas(it); centre(k); face(k); face = it }
        c.drawBitmap(f, 0f, 0f, null)
        c.save(); centre(c); live(c); c.restore()
    }

    private fun centre(c: Canvas) { c.translate(width / 2f, height / 2f); c.scale(s, s) }

    /** Around the whole drawing, for what is left of the widget's own corner. */
    protected fun part(l: Float, t: Float, r: Float, b: Float) {
        @Suppress("DEPRECATION")
        invalidate((width / 2f + l * s).toInt(), (height / 2f + t * s).toInt(), (width / 2f + r * s).toInt() + 1, (height / 2f + b * s).toInt() + 1)
    }

    protected fun picture(c: Canvas, id: Int, half: Float) { c.drawBitmap(picture(context, id), null, RectF(-half, -half, half, half), pen.fill(Color.WHITE)) }

    companion object {
        const val ROUND = 360f
        const val MIDDLE_WIDE = 324f
        const val MIDDLE_HIGH = 410f
        fun x(r: Float, deg: Float) = (r * cos(deg * PI / 180)).toFloat()
        fun y(r: Float, deg: Float) = (r * sin(deg * PI / 180)).toFloat()
        fun clock(c: Context, at: Long): String = SimpleDateFormat(if (DateFormat.is24HourFormat(c)) "HH:mm" else "h:mm", Locale.ENGLISH).format(Date(at))

        fun make(w: Widget, deck: Deck): View = when (w) {
            Widget.SPEED -> SpeedGauge(deck); Widget.MAP -> GlassMap(deck, false); Widget.COMPASS -> CompassGauge(deck); Widget.FUEL -> FuelGauge(deck)
            Widget.SUN -> SunGauge(deck); Widget.SERVICE -> ServiceGauge(deck); Widget.MUSIC -> MusicGauge(deck)
            Widget.SONG -> SongPanel(deck); Widget.GRAPH -> DrivePanel(deck); Widget.SUNPATH -> SunPanel(deck); Widget.WIDE -> GlassMap(deck, true); Widget.TURN -> TurnPanel(deck)
        }
    }
}

// ---------------------------------------------------------------- speed

/** The speed dial. A mark shows the speed of the chime. Below the number: the drive, or the bell while it matters. */
class SpeedGauge(deck: Deck) : Gauge(deck, ROUND, ROUND) {
    private data class Now(val kmh: Int?, val match: Int, val note: String, val limit: Int, val muted: Boolean, val card: TripCard, val urgent: Boolean, val sign: Int?)
    private var v = value()
    private var at = 0f
    private var sweep = -1f
    private val ring = Ring(171f, FROM, SWEEP, deck.accent, 3.2f)
    private val bell = Path()
    private val motion = Motion(this, deck.lite) { dt ->
        if (sweep >= 0) { sweep += dt / 1.5f; if (sweep >= 1) sweep = -1f }
        val goal = if (sweep >= 0) maxOf(target, TOP * sin(sweep * PI).toFloat()) else target
        at += (goal - at) * min(1f, dt * if (sweep >= 0) 14f else 6f)
        if (abs(goal - at) < 0.15f && sweep < 0) at = goal
        at != goal || sweep >= 0
    }
    private val target get() = (v.kmh ?: 0).coerceIn(0, TOP).toFloat()

    private fun value(): Now {
        val a = deck.a
        val match = Store.speedMatch(a)
        return Now(Drive.speed()?.let { matched(it, match) }, match, when {
            !Drive.allowed(a) -> "Tap to allow location"
            !Drive.hasGps(a) -> "GPS not available"
            !Drive.isOn(a) -> "Location is switched off"
            else -> Drive.waiting()
        }, Chime.limitNow(a), Chime.muted(a), TripCard.now(a), urgent(Services.all(a)) != null, if (RoadLimit.shown(a)) RoadLimit.now(a) else null)
    }

    override fun read(): Any = value()
    override fun changed() {
        val n = value()
        val other = n.limit != v.limit || n.muted != v.muted
        v = n
        if (other) newFace()
        if (at != target) { if (Moving.allowed) motion.wake() else at = target }
        invalidate()
    }

    /** The needle may have been stopped half-way, when another app came over Raah. */
    override fun refresh() { super.refresh(); if (at != target) motion.wake() }
    fun greet() { sweep = 0f; motion.wake() }

    private val over get() = v.limit > 0 && (v.kmh ?: 0) > v.limit
    /** The bell takes the trip's place only above the limit. A muted chime has a grey mark. */
    private val bellShown get() = over

    override fun face(c: Canvas) {
        picture(c, R.drawable.cockpit_dial, 180f)
        c.drawArc(-171f, -171f, 171f, 171f, FROM, SWEEP, false, pen.line(Color.argb(40, 255, 255, 255), 2f))
        for (n in 0..TOP step 40) if (v.limit == 0 || abs(n - v.limit) > 13) angle(n.toFloat()).let { pen.text(c, "$n", x(123f, it), y(123f, it) + 6, 17f, Color.rgb(185, 199, 218)) }
        if (v.limit > 0) {
            val a = angle(v.limit.toFloat()); val mark = if (v.muted) Pen.SOFT else AMBER
            c.save(); c.rotate(a + 90)
            bell.reset(); bell.moveTo(0f, -168f); bell.lineTo(-9f, -183f); bell.lineTo(9f, -183f); bell.close(); c.drawPath(bell, pen.fill(mark)); c.restore()
            pen.text(c, "${v.limit}", x(123f, a), y(123f, a) + 6, 18f, mark, Type.glassBold)
        }
    }

    override fun live(c: Canvas) {
        ring.draw(c, at / TOP, s)
        if (v.kmh != null || sweep >= 0) {
            c.save(); c.rotate(angle(at))
            c.drawLine(114f, 0f, 165f, 0f, pen.line(Color.argb(70, 255, 75, 62), 13f))
            c.drawLine(114f, 0f, 165f, 0f, pen.line(RED, 5f)); c.restore()
        }
        val k = v.kmh
        if (k != null) {
            pen.text(c, "$k", 0f, 28f, 104f, if (over) AMBER else Color.WHITE)
            pen.text(c, if (v.match == 0) "km/h" else "km/h, GPS ${if (v.match > 0) "+" else ""}${v.match}%", 0f, 60f, if (v.match == 0) 22f else 17f, Pen.SOFT)
        } else {
            pen.text(c, "–", 0f, 14f, 90f, Pen.SOFT)
            val w = lines(v.note)
            w.forEachIndexed { i, t -> pen.text(c, t, 0f, 46f + i * 21, 18f, Color.WHITE) }
        }
        v.sign?.let {
            // The limit of the road, as on its signs.
            c.drawCircle(0f, -79f, 27f, pen.fill(Color.rgb(226, 228, 232))); c.drawCircle(0f, -79f, 24f, pen.line(Color.rgb(205, 32, 38), 6f))
            pen.text(c, "$it", 0f, if (it > 99) -72.5f else -70.5f, if (it > 99) 19f else 25f, Color.rgb(12, 14, 18), Type.glassBold)
        }
        if (bellShown) {
            c.save(); c.translate(0f, 122f)
            val col = if (v.muted) Pen.SOFT else AMBER
            bell.reset(); bell.moveTo(-14f, 9f); bell.cubicTo(-7f, 4f, -13f, -14f, 0f, -15f); bell.cubicTo(13f, -14f, 7f, 4f, 14f, 9f); bell.close()
            c.drawPath(bell, pen.fill(col)); c.drawCircle(0f, 12f, 3.4f, pen.fill(col))
            if (v.muted) { c.drawLine(-15f, -14f, 15f, 14f, pen.line(Color.BLACK, 7f)); c.drawLine(-15f, -14f, 15f, 14f, pen.line(col, 3f)) }
            c.restore()
            pen.text(c, if (v.muted) "Muted" else "Tap to mute", 0f, 155f, 16f, Pen.SOFT, room = 88f)
        } else {
            pen.text(c, v.card.distance, 0f, 131f, 21f, Color.WHITE, Type.glassBold)
            pen.text(c, if (v.urgent) v.card.note else v.card.time, 0f, 153f, 17f, if (v.urgent) AMBER else Pen.SOFT, room = 104f)
        }
    }

    override fun tap(x: Float, y: Float) {
        if (y > 88 && bellShown) { Chime.mute(deck.a, !v.muted); refresh() }
        else if (v.sign != null && y < -44 && abs(x) < 48) RoadsActivity.open(deck.a)
        else if (y > 88) deck.act.drives(if (v.urgent) TripsActivity.SERVICE else TripsActivity.DRIVE)
        else deck.act.sport()
    }

    override fun says(): String {
        val n = value()
        val chime = if (n.limit == 0) "" else " Chime at ${n.limit}${if (n.muted) ", muted" else ""}."
        return (n.kmh?.let { "Speed $it km/h" + if (n.match == 0) "." else ", GPS ${if (n.match > 0) "+" else ""}${n.match}%." } ?: "Speed not known. ${n.note}.") + (n.sign?.let { " Road limit $it." } ?: "") + chime + " ${n.card.title} ${n.card.distance}, ${n.card.time}. ${n.card.note}."
    }

    companion object {
        private const val TOP = 160
        private const val FROM = 135f
        private const val SWEEP = 270f
        private fun angle(kmh: Float) = FROM + SWEEP * kmh / TOP

        /** Cuts a short message into at most two lines of similar length. */
        fun lines(s: String): List<String> {
            if (s.length < 17) return listOf(s)
            val cut = s.indices.filter { s[it] == ' ' }.minByOrNull { abs(it - s.length / 2) } ?: return listOf(s)
            return listOf(s.substring(0, cut), s.substring(cut + 1))
        }
    }
}

// ---------------------------------------------------------------- music

/** The colour of the music follows the mood of the song. */
private fun musicColour(c: Context, s: Song?) = if (Moods.of(c, s?.title, s?.artist)?.mood == Mood.ENERGETIC) ROSE else VIOLET

/** Two colours for each song, always the same for the same song. */
private val INKS = listOf(0xFF8C7BFF to 0xFF35C8FF, 0xFFFF6FA5 to 0xFFFFB13D, 0xFF35E0C0 to 0xFF4FA8FF, 0xFFB05CFF to 0xFFFF6F8E, 0xFFFF8A4C to 0xFFE0489C, 0xFF59D0FF to 0xFF9C6BFF, 0xFFFFC24A to 0xFF49D69B)

/**
 * Raah's own artwork for a song, because Bluetooth sends no cover: fine waves of light around a middle, like the sound
 * itself seen from above. The song's name decides its shape and colours, so each song has its own picture.
 */
fun songArt(name: String, lively: Boolean, size: Int): Bitmap {
    val r = java.util.Random(name.trim().lowercase().hashCode() * 31L + 7)
    val (a, z) = INKS[r.nextInt(INKS.size)].let { it.first.toInt() to it.second.toInt() }
    val b = Bitmap.createBitmap(size.coerceAtLeast(1), size.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    val c = Canvas(b); c.translate(size / 2f, size / 2f); c.scale(size / 320f, size / 320f)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    val night = Color.rgb(6, 9, 16)
    p.shader = RadialGradient(0f, 0f, 160f, intArrayOf(CockpitView.mix(night, a, 0.5f), CockpitView.mix(night, z, 0.26f), night), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
    c.drawCircle(0f, 0f, 159f, p)
    p.shader = null; p.style = Paint.Style.STROKE
    val n = if (lively) intArrayOf(5 + r.nextInt(3), 9 + r.nextInt(5)) else intArrayOf(2 + r.nextInt(3), 5 + r.nextInt(3))
    val f = FloatArray(4) { r.nextFloat() * 6.28f }
    val twist = (0.035f + r.nextFloat() * 0.05f) * if (r.nextBoolean()) 1 else -1
    val way = Path()
    val lines = 34
    for (i in 0 until lines) {
        val u = i / (lines - 1f)
        // The waves are strongest half-way out, and calm at the middle and at the edge.
        val high = sin(u * PI).toFloat() * (if (lively) 15f else 19f)
        way.reset()
        for (k in 0..180) {
            val t = (k * 2 * PI / 180).toFloat()
            val q = 52 + u * 98 + high * (0.62f * sin(n[0] * t + f[0] + i * twist * 2) + 0.38f * sin(n[1] * t + f[1] - i * twist * 3))
            val x = q * cos(t); val y = q * sin(t)
            if (k == 0) way.moveTo(x, y) else way.lineTo(x, y)
        }
        way.close()
        p.color = CockpitView.mix(CockpitView.mix(a, z, u), Color.WHITE, if (i % 6 == 0) 0.45f else 0.1f)
        p.alpha = (if (i % 6 == 0) 235 else 130) - (u * 50).toInt()
        p.strokeWidth = if (i % 6 == 0) 2f else 1.15f
        c.drawPath(way, p)
    }
    return b
}

/** The song's picture in a circle: a real cover if the unit has one, otherwise Raah's own artwork. */
private class Artwork {
    private var of: Any? = null
    private val at = Matrix()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var size = 1

    fun draw(c: Canvas, x: Float, y: Float, r: Float, turn: Float, name: String, lively: Boolean, cover: Bitmap?, s: Float) {
        val px = (r * 2 * s).roundToInt().coerceAtLeast(1)
        val key = listOf(name, lively, cover, px)
        if (key != of) {
            of = key
            val b = cover ?: songArt(name, lively, px)
            size = min(b.width, b.height)
            at.setTranslate(-b.width / 2f, -b.height / 2f)
            paint.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        val k = r * 2 / size
        c.save(); c.translate(x, y); if (cover == null) c.rotate(turn); c.scale(k, k)
        paint.shader.setLocalMatrix(at)
        c.drawCircle(0f, 0f, r / k, paint)
        c.restore()
    }
}

private data class Play(val playing: Boolean, val share: Float?, val colour: Int, val name: String, val lively: Boolean, val cover: Bitmap?) {
    companion object {
        /** [steps] decides how far the song must go on before its ring is drawn again. */
        fun read(deck: Deck, steps: Int): Play {
            val s = Music.song(deck.a)
            val p = s?.positionMs; val l = s?.lengthMs
            return Play(deck.act.playing(), if (p != null && l != null && l > 0) (p * steps / l).coerceIn(0, steps.toLong()) / steps.toFloat() else null, musicColour(deck.a, s),
                s?.title?.let { "$it ${s.artist ?: ""}" } ?: "Raah", Moods.of(deck.a, s?.title, s?.artist)?.mood == Mood.ENERGETIC, s?.art)
        }
    }
}

private fun playSign(c: Canvas, pen: Pen, playing: Boolean, k: Float) {
    val p = pen.fill(Color.WHITE)
    if (playing) { c.drawRoundRect(-15 * k, -19 * k, -5 * k, 19 * k, 2.5f * k, 2.5f * k, p); c.drawRoundRect(5 * k, -19 * k, 15 * k, 19 * k, 2.5f * k, 2.5f * k, p) }
    else c.drawPath(Path().apply { moveTo(-12 * k, -20 * k); lineTo(21 * k, 0f); lineTo(-12 * k, 20 * k); close() }, p)
}

/**
 * All of the music in one: the artwork of the song, which turns slowly while it plays, inside a metal ring that sets the
 * volume. A tap on the artwork plays or pauses, and the thin light around it is the song's time.
 *
 * The ring follows the finger around, so that a touch alone never makes it loud. Where the finger lands decides what it
 * does: on the ring it turns the volume, on the artwork it taps, swipes to another widget or holds for the list.
 */
class MusicGauge(deck: Deck) : Gauge(deck, ROUND, ROUND) {
    private data class Now(val play: Play, val level: Int, val most: Int, val available: Boolean)
    private var v = value()
    private var time = Ring(ART + 5, -90f, 360f, v.play.colour, 2.8f)
    private val loud = Ring(167f, FROM, SWEEP, deck.accent, 3.4f)
    private val art = Artwork()
    private var angle = 0f
    private var power = 0f
    /** Where the finger has turned the ring, between the unit's whole steps. */
    private var held: Float? = null
    private var refused = false
    /** The number stays until the unit has answered. If it did nothing, that is said for two seconds. */
    private val rest: Runnable = object : Runnable {
        override fun run() {
            refresh(); invalidate()
            if (Volume.busy) { postDelayed(this, 200); return }
            if (!Volume.available && !refused) { refused = true; postDelayed(this, 2000); return }
            held = null; refused = false; refresh(); invalidate()
        }
    }
    /** What the finger asks for while the unit has yet to answer, otherwise what the unit says. */
    private fun shown() = held?.takeIf { Volume.busy } ?: v.level.toFloat()
    private val beat = Beat(this, deck.lite) { dt ->
        power += ((if (v.play.playing) 1f else 0f) - power) * min(1f, dt * 2f)
        if (!v.play.playing && power < 0.02f) power = 0f
        angle = (angle + dt * power * if (v.play.lively && !Drive.moving()) 14f else 8f).mod(360f)
        part(-ART - 1, -ART - 1, ART + 1, ART + 1)
        v.play.playing || power > 0
    }

    private fun value() = Now(Play.read(deck, 720), Volume.now(deck.a), Volume.most(deck.a), Volume.available || Volume.busy)
    override fun read(): Any = value()
    override fun changed() { val n = value(); if (n.play.colour != v.play.colour) time = Ring(ART + 5, -90f, 360f, n.play.colour, 2.8f); v = n; invalidate() }
    override fun refresh() { super.refresh(); Volume.spy(deck.a); if (v.play.playing || power > 0) beat.go() }

    override fun face(c: Canvas) {
        c.drawArc(-167f, -167f, 167f, 167f, FROM, SWEEP, false, pen.line(Color.argb(40, 255, 255, 255), 2.5f))
        picture(c, R.drawable.cockpit_knob, 160f)
        c.drawCircle(0f, 0f, ART + 10, pen.fill(Color.rgb(4, 6, 10)))
        c.drawCircle(0f, 0f, ART + 5, pen.line(Color.argb(50, 255, 255, 255), 2f))
    }

    override fun live(c: Canvas) {
        val share = shown() / v.most
        if (v.available) {
            loud.draw(c, share, s)
            c.save(); c.rotate(FROM + SWEEP * share)
            c.drawLine(120f, 0f, 141f, 0f, pen.line(Color.rgb(16, 20, 27), 11f)); c.drawLine(120f, 0f, 141f, 0f, pen.line(deck.accent and 0x99FFFFFF.toInt(), 10f)); c.drawLine(120f, 0f, 141f, 0f, pen.line(Color.WHITE, 4f))
            c.restore()
        }
        art.draw(c, 0f, 0f, ART, angle, v.play.name, v.play.lively, v.play.cover, s)
        v.play.share?.let { time.draw(c, it, s) }
        c.drawCircle(0f, 0f, 41f, pen.fill(Color.argb(228, 6, 9, 15)))
        c.drawCircle(0f, 0f, 41f, pen.line(Color.argb(70, 255, 255, 255), 1.5f))
        if (held == null) playSign(c, pen, v.play.playing, 1f)
        else if (v.available) pen.text(c, "${shown().roundToInt()}", 0f, 16f, 44f, Color.WHITE, Type.glassBold)
        else { pen.text(c, "Not", 0f, -3f, 16f); pen.text(c, "available", 0f, 15f, 16f) }
    }

    override fun holds(x: Float, y: Float) = x * x + y * y > (ART + 4) * (ART + 4)

    override fun turn(x: Float, y: Float, lastX: Float, lastY: Float) {
        // Through the middle a small movement would be a large turn.
        if (x * x + y * y < 45 * 45 || lastX * lastX + lastY * lastY < 45 * 45) return
        val by = (Math.toDegrees(kotlin.math.atan2(y, x).toDouble() - kotlin.math.atan2(lastY, lastX)).toFloat() + 540f).mod(360f) - 180f
        val to = ((held ?: v.level.toFloat()) + by / SWEEP * v.most).coerceIn(0f, v.most.toFloat())
        held = to
        refused = false
        Volume.set(deck.a, to.roundToInt())
        v = value()
        removeCallbacks(rest); postDelayed(rest, 1200)
        invalidate()
    }

    override fun tap(x: Float, y: Float) { if (!holds(x, y)) { deck.act.playPause(); refresh() } }
    override fun says() = (if (deck.act.playing()) "Pause" else "Play") + ". " + value().let { if (it.available) "Volume ${it.level} of ${it.most}." else "Volume not available." }

    private companion object { const val FROM = 135f; const val SWEEP = 270f; const val ART = 100f }
}

/**
 * Slow movement for as long as [step] returns true: six pictures a second in Lite mode. Without the graphics chip most of
 * the cost is the same for every picture, however little moves in it, so all parts move in the same one.
 */
class Beat(private val view: View, private val lite: Boolean, private val step: (Float) -> Boolean) : Runnable {
    private var last = 0L
    private var running = false

    fun go() {
        if (running || !Moving.allowed || !seen()) return
        running = true; last = SystemClock.uptimeMillis(); view.postDelayed(this, wait())
    }

    /** In Lite mode all parts wait for the same moment. */
    private fun wait(): Long {
        if (!lite) return 33
        val left = STEP - SystemClock.uptimeMillis() % STEP
        return if (left < STEP / 4) left + STEP else left
    }
    /** Another app that opens takes the focus away, and then everything rests. */
    private fun seen() = view.isAttachedToWindow && view.hasWindowFocus() && view.isShown

    override fun run() {
        running = false
        if (!seen()) return
        val now = SystemClock.uptimeMillis()
        val more = step(((now - last) / 1000f).coerceIn(0f, 0.25f)); last = now
        if (more) { running = true; view.postDelayed(this, wait()) }
    }

    private companion object { const val STEP = 166L }
}

/** The clock, the date and the song, with waves of light that move while it plays. */
class SongPanel(deck: Deck) : Gauge(deck, MIDDLE_WIDE, MIDDLE_HIGH) {
    private data class Now(val clock: String, val date: String, val title: String, val artist: String, val playing: Boolean, val colour: Int, val lively: Boolean)
    private var v = value()
    private var t = 0f
    private var power = 0f
    private var pressed = 0
    private val wave = Path()
    private var ink: Shader? = null
    /** One narrow strip is enough for the waves. */
    private val beat = Beat(this, deck.lite) { dt ->
        t += dt * if (v.lively) 1.6f else 0.9f
        power += ((if (v.playing) 1f else 0f) - power) * min(1f, dt * 2.5f)
        if (!v.playing && power < 0.02f) power = 0f
        part(-160f, WAVE - 22, 160f, WAVE + 22)
        v.playing || power > 0
    }

    /** Whether play or pause is missing elsewhere, because neither side shows the music. */
    var ownPlay = false
        set(x) { if (field != x) { field = x; invalidate() } }

    private fun value(): Now {
        val a = deck.a
        val s = Music.song(a)
        val now = System.currentTimeMillis()
        val (title, artist) = when {
            !Music.hasAccess(a) -> "Music" to "Tap to allow song details"
            s?.title == null -> if (s?.playing == true) "Music is playing" to "Song details not available" else "No music playing" to "Tap for the music screen"
            else -> s.title to (s.artist ?: "")
        }
        return Now(clock(a, now), SimpleDateFormat("EEEE, d MMMM", Locale.ENGLISH).format(Date(now)), title, artist, deck.act.playing(), musicColour(a, s), !Drive.moving() && Moods.of(a, s?.title, s?.artist)?.mood == Mood.ENERGETIC)
    }

    override fun read(): Any = value()
    override fun changed() {
        val n = value()
        if (n.colour != v.colour) { ink = null; newFace() }
        v = n
        if (!Moving.allowed) power = if (n.playing) 1f else 0f
        invalidate()
    }
    override fun refresh() { super.refresh(); if (v.playing || power > 0) beat.go() }

    override fun face(c: Canvas) {
        c.save(); c.scale(1f, 0.58f)
        c.drawCircle(0f, 90f, 160f, pen.fill(Color.WHITE).apply { shader = RadialGradient(0f, 90f, 160f, intArrayOf(v.colour and 0x66FFFFFF, deck.accent and 0x1EFFFFFF, deck.accent and 0xFFFFFF), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP) })
        c.restore()
    }

    override fun live(c: Canvas) {
        // Words are left out where only the waves are drawn again.
        if (!c.quickReject(-162f, -205f, 162f, WAVE - 25, Canvas.EdgeType.AA)) {
            pen.text(c, v.clock, 0f, -117f, 88f, Color.WHITE, Type.glassLight)
            pen.text(c, v.date, 0f, -80f, 23f, Pen.SOFT)
            // A long title takes two lines.
            val two = if (pen.width(v.title, 29f, Type.glassBold) > 310) SpeedGauge.lines(v.title) else listOf(v.title)
            if (two.size == 1) pen.text(c, v.title, 0f, 14f, 36f, Color.WHITE, Type.glassBold, room = 310f)
            else two.forEachIndexed { i, t -> pen.text(c, t, 0f, -18f + i * 33, 28f, Color.WHITE, Type.glassBold, room = 310f) }
            pen.text(c, v.artist, 0f, 48f, 24f, Pen.SOFT, room = 300f)
            if (pressed != 0) c.drawCircle((pressed - 2) * 74f, 104f, 34f, pen.fill(Color.argb(50, 255, 255, 255)))
            skip(c, -74f, -1f); skip(c, 74f, 1f)
            if (ownPlay) { c.save(); c.translate(0f, 104f); playSign(c, pen, v.playing, 0.9f); c.restore() }
        }
        if (ink == null) ink = LinearGradient(-155f, 0f, 155f, 0f, intArrayOf(deck.accent and 0xFFFFFF, deck.accent, v.colour, v.colour and 0xFFFFFF), floatArrayOf(0f, 0.3f, 0.7f, 1f), Shader.TileMode.CLAMP)
        for (k in 0..2) {
            wave.reset()
            for (i in 0..38) {
                val x = -152f + i * 8
                val e = sin((x + 152) / 304 * PI).toFloat().coerceAtLeast(0f).pow(1.5f)
                val y = WAVE + e * power * 17 * sin(x * 0.03f * (1 + k * 0.35f) + t * (3 + k) + k * 2)
                if (i == 0) wave.moveTo(x, y) else wave.lineTo(x, y)
            }
            c.drawPath(wave, pen.line(Color.WHITE, 2.6f - k * 0.5f).apply { shader = ink; alpha = 235 - k * 75 })
            if (power == 0f) break
        }
    }

    private fun skip(c: Canvas, x: Float, way: Float) {
        c.save(); c.translate(x, 104f); c.scale(way, 1f)
        wave.reset(); wave.moveTo(-13f, -16f); wave.lineTo(11f, 0f); wave.lineTo(-13f, 16f); wave.close()
        c.drawPath(wave, pen.fill(Color.WHITE)); c.drawRoundRect(13f, -16f, 17f, 16f, 1.5f, 1.5f, pen.fill(Color.WHITE))
        c.restore()
    }

    override fun tap(x: Float, y: Float) {
        if (y in 62f..146f) {
            pressed = if (x < (if (ownPlay) -37 else 0)) 1 else if (ownPlay && x < 37) 2 else 3
            when (pressed) { 1 -> Music.previous(deck.a); 2 -> deck.act.playPause(); else -> Music.next(deck.a) }
            invalidate(); postDelayed({ pressed = 0; invalidate() }, 160)
        } else deck.act.music()
    }

    override fun says() = value().let { "${it.clock}, ${it.date}. Music: ${it.title}${if (it.artist.isEmpty()) "" else ", ${it.artist}"}." }

    private companion object { const val WAVE = 166f }
}

// ---------------------------------------------------------------- map

/** The live map without its own ground or corners: it is cut to the shape of the glass. */
@SuppressLint("ViewConstructor")
class GlassMap(private val deck: Deck, private val wide: Boolean) : RoadMapView(deck.a, Look(true, deck.accent), false, true), Piece {
    private val pen = Pen()
    private val shape = Path()
    private val cut = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var shaderOf: Bitmap? = null
    private var shader: BitmapShader? = null
    private var shade: Bitmap? = null
    private val arrow = Path()
    private var road: String? = null
    private var asked: Spot? = null
    private var looking = false
    private val hand = android.os.Handler(android.os.Looper.getMainLooper())
    private val k get() = width / if (wide) WIDE else Gauge.ROUND
    private var shownNote: String? = ""
    /** The way, while Raah leads: the next turn, what is left, and "End" in the place of Directions. Only on the wide map. */
    private var turn: TurnNow? = null
    private val plate = TurnPlate()
    private val end = EndTaps { shade = null; invalidate() }

    init { carHeight = if (wide) 0.68f else 0.64f; smooth = true; pause = if (deck.lite) 400 else 50; tilt = 8f }
    override val filled get() = true

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        super.onSizeChanged(w, h, oldW, oldH)
        shape.reset()
        // The same curve as the edge of the glass on the right, and the curve of the left dial on the left.
        if (wide) { shape.moveTo(30f, 4f); shape.lineTo(565f, 4f); shape.arcTo(365f, 4f, 765f, 404f, -90f, 180f, false); shape.lineTo(30f, 404f); shape.quadTo(-20f, 204f, 30f, 4f); shape.close() }
        else shape.addCircle(180f, 180f, 168f, Path.Direction.CW)
        shape.transform(Matrix().apply { setScale(k, k) })
        shade = null
    }

    override fun ground(c: Canvas, colour: Int) = c.drawPath(shape, pen.fill(colour))

    override fun paste(c: Canvas, b: Bitmap, at: Matrix) {
        if (b !== shaderOf) { shaderOf = b; shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        shader!!.setLocalMatrix(at)
        // Set again each time: a hardware canvas remembers the shader as it was.
        cut.shader = null; cut.shader = shader; cut.isFilterBitmap = blit.isFilterBitmap
        c.drawPath(shape, cut)
    }

    override fun drawCar(c: Canvas, x: Float, y: Float) {
        c.drawCircle(x, y, 27 * k, pen.fill(deck.accent and 0x38FFFFFF))
        super.drawCar(c, x, y)
    }

    private fun note(): String? = if (!available) "Map not available" else if (!Drive.allowed(deck.a) && !hasPosition) "Location not allowed" else if (hasPosition && !old()) null else "Waiting for GPS"

    /** In a tunnel, or just after waking, the last place is not where the car is now. */
    private fun old() = Drive.location?.let { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos > 10_000_000_000L } ?: true

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val b = shade ?: Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888).also { paintShade(Canvas(it)); shade = it }
        c.drawBitmap(b, 0f, 0f, null)
        c.save(); c.scale(k, k)
        if (!wide) {
            val turn = camera.turn
            for ((i, n) in listOf("N", "E", "S", "W").withIndex()) {
                val a = i * 90 - 90 + turn
                val px = 180 + Gauge.x(151f, a); val py = 180 + Gauge.y(151f, a)
                // The credit keeps its place at the bottom.
                if (py > 300) continue
                c.drawCircle(px, py, 14f, pen.fill(Color.argb(215, 5, 8, 13))); pen.text(c, n, px, py + 6.5f, 18f, if (i == 0) RED else Pen.SOFT, Type.glassBold)
            }
        }
        val name = road
        val mx = if (wide) WIDE * 0.5f else 180f; val my = if (wide) 352f else 300f
        turn?.let {
            c.save(); c.translate(48f, 20f); plate.draw(c, it); c.restore()
            if (it.foot.isNotEmpty()) { c.drawRoundRect(48f, 326f, 310f, 372f, 23f, 23f, pen.fill(Color.argb(237, 5, 8, 13))); pen.text(c, it.foot, 179f, 357f, 23f, Color.WHITE, Type.glassBold, room = 236f) }
        }
        if (name != null && turn == null && note() == null) {
            val room = if (wide) 300f else 170f
            val w = min(room, pen.width(name, 19f, Type.glass)) / 2 + 16
            c.drawRoundRect(mx - w, my - 17, mx + w, my + 17, 17f, 17f, pen.fill(Color.argb(222, 5, 8, 13)))
            pen.text(c, name, mx, my + 7, 19f, Color.WHITE, room = room)
        }
        if (turn == null) note()?.let {
            val y = if (wide) 200f else 186f; val w = pen.width(it, 21f, Type.glass) / 2 + 16
            c.drawRoundRect(mx - w, y - 26, mx + w, y + 12, 19f, 19f, pen.fill(Color.argb(222, 5, 8, 13))); pen.text(c, it, mx, y, 21f)
        }
        c.restore()
    }

    /** The map sinks into darkness at its edge. On it: the credit, and Directions on the wide map. */
    private fun paintShade(c: Canvas) {
        c.scale(k, k)
        if (!wide) {
            val p = pen.fill(Color.WHITE)
            p.shader = RadialGradient(180f, 180f, 169f, intArrayOf(0x0003060B, 0x0003060B, 0xF003060B.toInt()), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(180f, 180f, 169f, p)
            pen.text(c, "© OpenStreetMap", 180f, 335f, 12f, Color.rgb(190, 203, 220))
            return
        }
        val p = pen.fill(Color.WHITE)
        p.shader = LinearGradient(0f, 0f, 160f, 0f, 0xFF03060B.toInt(), 0x0003060B, Shader.TileMode.CLAMP)
        c.save(); c.scale(1 / k, 1 / k); val edge = Path(shape); c.restore()
        edge.transform(Matrix().apply { setScale(1 / k, 1 / k) }); c.drawPath(edge, p)
        if (Guide.active) {
            c.drawRoundRect(END, 32f, 32f, pen.fill(Color.argb(237, 5, 8, 13))); c.drawRoundRect(END, 32f, 32f, pen.line(if (end.armed) AMBER else Color.rgb(58, 74, 96), 1.5f))
            pen.text(c, end.label, END.centerX(), END.centerY() + 8, 24f, Color.WHITE, Type.glassBold, room = 104f)
        } else {
            c.drawRoundRect(DIRECTIONS, 32f, 32f, pen.fill(deck.accent))
            arrow.reset(); arrow.moveTo(556f, 54f); arrow.lineTo(530f, 65f); arrow.lineTo(541f, 69f); arrow.lineTo(545f, 80f); arrow.close()
            c.drawPath(arrow, pen.fill(Color.rgb(6, 16, 28)))
            pen.text(c, "Directions", 620f, 75f, 23f, Color.rgb(6, 16, 28), Type.glassBold)
        }
        c.drawRoundRect(WIDE * 0.5f - 142, 382f, WIDE * 0.5f + 142, 402f, 8f, 8f, pen.fill(Color.argb(200, 5, 8, 13)))
        pen.text(c, Maps.CREDIT, WIDE * 0.5f, 396f, 12.5f, Color.rgb(190, 203, 220))
    }

    /** The position redraws the map by itself. Here only the road's name is looked up, on the map's own thread. */
    override fun refresh() {
        if (wide) { val t = if (Guide.active) TurnNow.read(deck.a) else null; if (t != turn) { if ((t == null) != (turn == null)) shade = null; turn = t; invalidate() } }
        val n = note()
        if (n != shownNote) { shownNote = n; invalidate() }
        val l = Drive.location ?: return
        val at = Spot.of(l.latitude, l.longitude)
        // One question at a time: on a slow storage they would pile up in front of the painting.
        if (looking || asked?.let { it.metresTo(at) < 15 } == true) return
        asked = at
        looking = true
        val app = context.applicationContext
        Maps.worker.execute {
            val name = try { Maps.file(app)?.let { Maps.roadAt(it, at) } } catch (_: Exception) { null }
            hand.post { looking = false; if (name != road) { road = name; invalidate() } }
        }
    }

    override fun says() = "Map. " + (if (wide && Guide.active) Guide.says(deck.a) + " " else "") + (note() ?: road ?: "") + " Opens the full map."
    override fun tap(x: Float, y: Float) { if (wide && Guide.active && END.contains(x + WIDE / 2, y + 204)) { end.tap(deck.a); refresh() } else if (wide && !Guide.active && DIRECTIONS.contains(x + WIDE / 2, y + 204)) deck.act.directions() else deck.act.map() }

    companion object {
        /** The wide map reaches from the left dial to the right end of the glass. */
        const val WIDE = 770f
        private val END = RectF(588f, 36f, 704f, 100f)
        private val DIRECTIONS = RectF(508f, 34f, 688f, 98f)
    }
}

// ---------------------------------------------------------------- compass

class CompassGauge(deck: Deck) : Gauge(deck, ROUND, ROUND) {
    private data class Now(val heading: Int?, val live: Boolean)
    private var v = value()
    private var at = (v.heading ?: 0).toFloat()
    private var card: Bitmap? = null
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val needle = Path().apply { moveTo(0f, -170f); lineTo(-10f, -184f); lineTo(10f, -184f); close() }
    private val motion = Motion(this, deck.lite) { dt ->
        val goal = (v.heading ?: 0).toFloat()
        val off = (goal - at + 540f).mod(360f) - 180f
        at = if (abs(off) < 0.5f) goal else (at + off * min(1f, dt * 5)).mod(360f)
        at != goal
    }

    private fun value() = Drive.heading().let { h -> Now((h ?: Drive.lastHeading)?.let { ((it / 2).roundToInt() * 2).mod(360) }, h != null) }
    override fun read(): Any = value()
    override fun changed() { v = value(); if (Moving.allowed) motion.wake() else at = (v.heading ?: 0).toFloat(); invalidate() }
    override fun refresh() { super.refresh(); if (at != (v.heading ?: 0).toFloat()) motion.wake() }
    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) { super.onSizeChanged(w, h, oldW, oldH); card = null }

    /** The turning card, painted once. */
    private fun paintCard() = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888).also {
        val c = Canvas(it); c.translate(width / 2f, height / 2f); c.scale(s, s)
        for (i in 0 until 72) { c.save(); c.rotate(i * 5f); val big = i % 6 == 0; c.drawLine(0f, -164f, 0f, if (big) -147f else -155f, pen.line(Color.argb(if (big) 255 else 140, 201, 214, 232), if (big) 2.6f else 1.5f, Paint.Cap.BUTT)); c.restore() }
        for (i in 0 until 12) { c.save(); c.rotate(i * 30f); if (i % 3 == 0) pen.text(c, "NESW"[i / 3].toString(), 0f, -112f, 32f, if (i == 0) RED else Color.WHITE, Type.glassBold) else pen.text(c, "${i * 30}", 0f, -122f, 16f, Pen.SOFT); c.restore() }
    }

    override fun live(c: Canvas) {
        val b = card ?: paintCard().also { card = it }
        c.save(); c.rotate(-at); c.scale(1 / s, 1 / s); smooth.alpha = if (v.heading == null) 90 else 255; c.drawBitmap(b, -width / 2f, -height / 2f, smooth); c.restore()
        c.drawPath(needle, pen.fill(RED)); c.drawLine(0f, -166f, 0f, -142f, pen.line(RED, 4f))
        val h = v.heading
        if (h == null) { pen.text(c, "Drive a little", 0f, -4f, 24f); pen.text(c, "to see the direction", 0f, 26f, 18f, Pen.SOFT) } else {
            pen.text(c, "$h°", 4f, 12f, 62f, if (v.live) Color.WHITE else Pen.SOFT)
            pen.text(c, compassWord(h.toFloat()), 0f, 46f, 23f, Pen.SOFT)
            if (!v.live) pen.text(c, "before you stopped", 0f, 70f, 15f, Pen.SOFT)
        }
    }

    override fun tap(x: Float, y: Float) = deck.act.directions()
    override fun says() = value().let { if (it.heading == null) "Compass. Drive a little to see the direction." else "Compass. ${compassWord(it.heading.toFloat())}, ${it.heading} degrees." + if (it.live) "" else " Before you stopped." }
}

// ---------------------------------------------------------------- fuel and service

/** What this drive costs in petrol, from the owner's own price and km per litre. */
class FuelGauge(deck: Deck) : Gauge(deck, ROUND, ROUND) {
    private data class Now(val title: String, val cost: Int?, val kmpl: Double?, val measured: Boolean, val price: Double?)
    private var v = value()
    private val use = Ring(150f, FROM, SWEEP, GREEN, 5f)
    private val paid = Ring(126f, FROM, SWEEP, AMBER, 3.6f)

    private fun value(): Now {
        val a = deck.a
        val last = if (Drive.justStarted) History.last(a) else null
        return Now(if (last != null) "Last drive" else "This drive", (last ?: History.current(a)).cost?.roundToInt(), Fuel.kmPerLitre(a), Fuel.measured(a) != null, Fuel.price(a))
    }

    override fun read(): Any = value()
    override fun changed() { v = value(); newFace() }

    /** The inner arc is full at this many rupees. */
    private fun full(cost: Int) = listOf(100, 250, 500, 1000, 2500, 5000, 10_000).firstOrNull { cost <= it } ?: 25_000

    override fun face(c: Canvas) {
        c.drawArc(-150f, -150f, 150f, 150f, FROM, SWEEP, false, pen.line(TRACK, 11f)); c.drawArc(-126f, -126f, 126f, 126f, FROM, SWEEP, false, pen.line(TRACK, 7f))
        v.kmpl?.let { use.draw(c, (it / BEST).toFloat(), s) }
        v.cost?.let { paid.draw(c, it / full(it).toFloat(), s) }
    }

    override fun live(c: Canvas) {
        val cost = v.cost
        if (cost == null) {
            pen.text(c, "Petrol cost", 0f, -14f, 26f, Color.WHITE, Type.glassBold)
            pen.text(c, if (v.price == null) "Tap to add" else "Tap to add your", 0f, 18f, 19f, Pen.SOFT); pen.text(c, if (v.price == null) "your petrol price" else "km per litre", 0f, 42f, 19f, Pen.SOFT)
            return
        }
        pen.text(c, v.title, 0f, -46f, 21f, Pen.SOFT)
        pen.text(c, money(cost.toDouble()), 0f, 12f, 56f, Color.WHITE, Type.glassBold, room = 205f)
        pen.text(c, "of petrol", 0f, 44f, 20f, Pen.SOFT)
        v.kmpl?.let { pen.text(c, String.format(Locale.US, "%.1f km/l", it), 0f, 98f, 25f, GREEN, Type.glassBold) }
        if (v.kmpl != null) pen.text(c, if (v.measured) "measured" else "as you set it", 0f, 124f, 17f, Pen.SOFT)
        pen.text(c, number(full(cost)), x(126f, FROM + SWEEP) + 6, y(126f, FROM + SWEEP) + 26, 14f, AMBER)
    }

    override fun tap(x: Float, y: Float) = deck.act.drives(TripsActivity.FUEL)
    override fun says() = value().let { if (it.cost == null) "Petrol cost. Tap to add your petrol price and km per litre." else "${it.title}: ${money(it.cost.toDouble())} of petrol" + (it.kmpl?.let { k -> ", ${String.format(Locale.US, "%.1f", k)} km per litre." } ?: ".") }

    private companion object { const val FROM = 140f; const val SWEEP = 260f; /** The outer arc is full at this many km per litre. */ const val BEST = 25.0 }
}

/** The service that is due next. */
class ServiceGauge(deck: Deck) : Gauge(deck, ROUND, ROUND) {
    private var v = value()
    private fun value(): Due? = Services.all(deck.a).filter { it.on }.minByOrNull { it.left }
    override fun read(): Any = value() ?: 0
    override fun changed() { v = value(); newFace() }

    override fun face(c: Canvas) {
        val d = v
        val on = if (d == null) 0 else (d.left.coerceAtLeast(0) * 40f / d.every).roundToInt()
        val colour = if (d?.soon == true) AMBER else deck.accent
        for (i in 0 until 40) { c.save(); c.rotate(i * 9f); c.drawLine(0f, -160f, 0f, -140f, pen.line(if (d?.now == true) RED else if (i < on) colour else Color.rgb(34, 46, 62), 7f)); c.restore() }
    }

    override fun live(c: Canvas) {
        val d = v
        if (d == null) { pen.text(c, "Service", 0f, -14f, 28f, Color.WHITE, Type.glassBold); pen.text(c, "Tap to set", 0f, 18f, 19f, Pen.SOFT); pen.text(c, "a reminder", 0f, 42f, 19f, Pen.SOFT); return }
        val what = when (d.service) { Service.OIL -> "Oil change"; Service.TYRES -> "Tyre rotation"; Service.AIR -> "Air filter"; Service.CABIN -> "AC filter" }
        pen.text(c, if (d.now) what else "$what in", 0f, -38f, 21f, Pen.SOFT)
        pen.text(c, if (d.left == 0) "Due" else number(abs(d.left)), 0f, 20f, 58f, if (d.now) RED else Color.WHITE, Type.glassBold, room = 220f)
        pen.text(c, if (d.left < 0) "km over" else if (d.left == 0) "now" else "km", 0f, 54f, 22f, Pen.SOFT)
    }

    override fun tap(x: Float, y: Float) = deck.act.drives(TripsActivity.SERVICE)
    override fun says() = value().let { if (it == null) "Service. Tap to set a reminder." else "${it.service.label}: ${it.text()}." }
}

// ---------------------------------------------------------------- sun

private data class SunNow(val minute: Long, val span: SunSpan?) {
    val now get() = minute * 60_000
    val title get() = if (span!!.day) "Sunset in" else "Sunrise in"
    companion object {
        // Lahore, until GPS gives a position.
        fun read(): SunNow { val now = System.currentTimeMillis(); val at = Drive.location; return SunNow(now / 60_000, sunSpan(now, at?.latitude ?: 31.52, at?.longitude ?: 74.36)?.let { it.copy(from = it.from / 60_000 * 60_000, to = it.to / 60_000 * 60_000) }) }
    }
}

private fun lamp(c: Canvas, pen: Pen, x: Float, y: Float, day: Boolean, r: Float) {
    val glow = if (day) AMBER else Color.rgb(150, 176, 230)
    c.drawCircle(x, y, r * 2.6f, pen.fill(Color.WHITE).apply { shader = RadialGradient(x, y, r * 2.6f, glow and 0xB0FFFFFF.toInt(), glow and 0xFFFFFF, Shader.TileMode.CLAMP) })
    c.drawCircle(x, y, r, pen.fill(if (day) Color.rgb(255, 226, 168) else Color.rgb(226, 234, 250)))
}

/** A clock of the whole day: midnight below, noon above. The gold part is daylight. */
class SunGauge(deck: Deck) : Gauge(deck, ROUND, ROUND) {
    private var v = SunNow.read()
    override fun read(): Any = SunNow.read()
    override fun changed() { v = SunNow.read(); newFace() }

    private fun angle(ms: Long): Float { val c = java.util.Calendar.getInstance().apply { timeInMillis = ms }; return (c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)) / 4f + 90 }

    override fun face(c: Canvas) {
        for (i in 0 until 24) { c.save(); c.rotate(i * 15f); c.drawLine(0f, -118f, 0f, if (i % 6 == 0) -106f else -112f, pen.line(Color.argb(150, 143, 162, 186), 1.6f)); c.restore() }
        val n = v.span ?: return
        val rise = angle(if (n.day) n.from else n.to); val set = angle(if (n.day) n.to else n.from)
        val day = (set - rise).mod(360f)
        c.drawArc(-142f, -142f, 142f, 142f, set + 3, 360 - day - 6, false, pen.line(Color.rgb(43, 58, 120), 9f))
        Ring(142f, rise, day, AMBER, 4f).draw(c, 1f, s)
        angle(v.now).let { lamp(c, pen, x(142f, it), y(142f, it), n.day, 13f) }
    }

    override fun live(c: Canvas) {
        val n = v.span ?: return pen.text(c, "Not available", 0f, 8f, 22f)
        pen.text(c, v.title, 0f, -36f, 21f, Pen.SOFT)
        pen.text(c, leftText(n.to - v.now, true), 0f, 18f, 52f, Color.WHITE, Type.glassBold, room = 190f)
        pen.text(c, "at ${clock(context, n.to)}", 0f, 56f, 22f, if (n.day) AMBER else Color.rgb(170, 190, 235))
    }

    override fun says() = SunNow.read().let { n -> n.span?.let { "${n.title} ${leftText(it.to - n.now)}, at ${clock(context, it.to)}." } ?: "Sun times not available." }
}

/** The way of the sun from sunrise to sunset, and of the moon through the night. */
class SunPanel(deck: Deck) : Gauge(deck, MIDDLE_WIDE, MIDDLE_HIGH) {
    private var v = SunNow.read()
    private val way = Path()
    override fun read(): Any = SunNow.read()
    override fun changed() { v = SunNow.read(); newFace() }

    private fun px(u: Float) = -140 + 280 * u
    private fun py(u: Float) = 76 - sin(u * PI).toFloat() * 150

    override fun face(c: Canvas) {
        val n = v.span ?: return
        val colour = if (n.day) AMBER else Color.rgb(140, 166, 230)
        val u = n.share(v.now)
        way.reset(); for (i in 0..60) { val q = i / 60f; if (i == 0) way.moveTo(px(q), py(q)) else way.lineTo(px(q), py(q)) }
        c.drawPath(way, pen.line(Color.argb(64, 255, 255, 255), 2f))
        way.reset(); for (i in 0..60) { val q = i / 60f * u; if (i == 0) way.moveTo(px(q), py(q)) else way.lineTo(px(q), py(q)) }
        val p = pen.line(colour, 7f); p.alpha = 150; p.maskFilter = BlurMaskFilter(6 * s, BlurMaskFilter.Blur.NORMAL); c.drawPath(way, p)
        c.drawPath(way, pen.line(CockpitView.mix(colour, Color.WHITE, 0.6f), 3.2f))
        way.lineTo(px(u), 76f); way.lineTo(px(0f), 76f); way.close()
        c.drawPath(way, pen.fill(Color.WHITE).apply { shader = LinearGradient(px(0f), 0f, px(1f), 76f, colour and 0x0DFFFFFF, colour and 0x61FFFFFF, Shader.TileMode.CLAMP) })
        c.drawLine(-156f, 76f, 156f, 76f, pen.line(Color.argb(90, 255, 255, 255), 1.5f))
        lamp(c, pen, px(u), py(u), n.day, 15f)
    }

    override fun live(c: Canvas) {
        val n = v.span ?: return pen.text(c, "Not available", 0f, 0f, 24f)
        pen.text(c, "${v.title} ${leftText(n.to - v.now)}", 0f, -140f, 25f, room = 310f)
        pen.text(c, clock(context, v.now), 0f, 40f, 62f, Color.WHITE, Type.glassLight)
        pen.text(c, clock(context, n.from), -140f, 110f, 22f, align = Paint.Align.LEFT); pen.text(c, clock(context, n.to), 140f, 110f, 22f, align = Paint.Align.RIGHT)
        pen.text(c, SimpleDateFormat("EEEE, d MMMM", Locale.ENGLISH).format(Date(v.now)), 0f, 150f, 22f, Pen.SOFT)
    }

    override fun says() = SunNow.read().let { n -> "${clock(context, n.now)}. " + (n.span?.let { "${n.title} ${leftText(it.to - n.now)}, at ${clock(context, it.to)}." } ?: "Sun times not available.") }
}

// ---------------------------------------------------------------- this drive

/** The speed of the whole drive as a graph, with its distance, time, average and highest speed. */
class DrivePanel(deck: Deck) : Gauge(deck, MIDDLE_WIDE, MIDDLE_HIGH) {
    private data class Now(val card: TripCard, val points: List<Int>, val top: Int, val average: Int?, val start: Long)
    private var v = value()
    private val line = Path()

    private fun value(): Now {
        val a = deck.a
        val match = Store.speedMatch(a)
        val last = if (Drive.justStarted) History.last(a) else null
        val t = (last ?: History.current(a)).trip
        // Only the drive in progress has a graph. The finished ones are in the history with their numbers.
        val curve = if (last == null) Drive.curve else Curve()
        return Now(TripCard.now(a), curve.points.map { matched(it, match) }, matched(curve.top, match), if (t.real && t.seconds > 0) matched((t.metres / t.seconds * 3.6).roundToInt(), match) else null, t.start)
    }

    override fun read(): Any = value()
    override fun changed() { v = value(); newFace() }

    override fun face(c: Canvas) {
        val all = v.points
        val most = (((v.top.coerceAtLeast(40) + 19) / 20) * 20).toFloat()
        fun y(q: Float) = 130 - q / most * 130
        for (i in 0..2) { c.drawLine(-154f, y(most * i / 2), 154f, y(most * i / 2), pen.line(Color.argb(28, 255, 255, 255), 1f)) }
        pen.text(c, "${most.toInt()}", 154f, y(most) - 5, 15f, Pen.SOFT, align = Paint.Align.RIGHT)
        if (all.size < 3) return
        fun x(i: Int) = -154 + 308f * i / (all.size - 1)
        line.reset(); line.moveTo(x(0), y(all[0].toFloat()))
        for (i in 1 until all.size) { val m = (x(i - 1) + x(i)) / 2; line.cubicTo(m, y(all[i - 1].toFloat()), m, y(all[i].toFloat()), x(i), y(all[i].toFloat())) }
        val under = Path(line).apply { lineTo(154f, 130f); lineTo(-154f, 130f); close() }
        c.drawPath(under, pen.fill(Color.WHITE).apply { shader = LinearGradient(0f, 0f, 0f, 130f, deck.accent and 0x8CFFFFFF.toInt(), deck.accent and 0xFFFFFF, Shader.TileMode.CLAMP) })
        val p = pen.line(deck.accent, 8f); p.alpha = 130; p.maskFilter = BlurMaskFilter(6 * s, BlurMaskFilter.Blur.NORMAL); c.drawPath(line, p)
        c.drawPath(line, pen.line(CockpitView.mix(deck.accent, Color.WHITE, 0.8f), 2.8f))
        c.drawCircle(154f, y(all.last().toFloat()), 6f, pen.fill(Color.WHITE))
    }

    override fun live(c: Canvas) {
        pen.text(c, v.card.title, -154f, -158f, 22f, Pen.SOFT, align = Paint.Align.LEFT); pen.text(c, v.card.time, 154f, -158f, 22f, Pen.SOFT, align = Paint.Align.RIGHT)
        pen.text(c, v.card.distance, -154f, -102f, 56f, Color.WHITE, Type.glassBold, Paint.Align.LEFT, 300f)
        v.average?.let { pen.text(c, "Average $it", -154f, -62f, 21f, Pen.SOFT, align = Paint.Align.LEFT) }
        if (v.top > 0) pen.text(c, "Highest ${v.top}", 154f, -62f, 21f, Pen.SOFT, align = Paint.Align.RIGHT)
        if (v.points.size < 3) pen.text(c, "The graph grows as you drive", 0f, 70f, 19f, Pen.SOFT)
        else { if (v.start > 0) pen.text(c, clock(context, v.start), -154f, 158f, 18f, Pen.SOFT, align = Paint.Align.LEFT); pen.text(c, "Now", 154f, 158f, 18f, Pen.SOFT, align = Paint.Align.RIGHT) }
    }

    override fun tap(x: Float, y: Float) = deck.act.drives(TripsActivity.DRIVE)
    override fun says() = value().let { "${it.card.title} ${it.card.distance}, ${it.card.time}. ${it.card.note}." }
}
