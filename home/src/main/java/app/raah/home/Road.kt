package app.raah.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Light on the road. Dusk covers the minutes around sunset and around sunrise. */
enum class Sky(val dashes: Int, val posts: Int, val haze: Int, val ink: Int, val inkSoft: Int) {
    DAY(0xFFE8E8E2.toInt(), 0xFF787C7E.toInt(), 0xFFA0B2C4.toInt(), 0xFF0E1C28.toInt(), 0xFF263846.toInt()),
    DUSK(0xFFD6B4A0.toInt(), 0xFF563E36.toInt(), 0xFFB07058.toInt(), 0xFF301810.toInt(), 0xFF543024.toInt()),
    NIGHT(0xFF96948C.toInt(), 0xFF141517.toInt(), 0xFF0D1018.toInt(), 0xFFF0F4F8.toInt(), 0xFFB0BCCA.toInt());

    companion object {
        private const val EDGE = 35 * 60_000L

        fun now(mode: NightMode, now: Long, lat: Double, lon: Double, headlights: Boolean): Sky {
            if (mode == NightMode.DAY) return DAY
            if (mode == NightMode.NIGHT) return NIGHT
            val sun = sunTimes(now, lat, lon)
            if (sun != null && (abs(now - sun.rise) < EDGE || abs(now - sun.set) < EDGE)) return DUSK
            return if (isNight(mode, now, lat, lon, headlights)) NIGHT else DAY
        }
    }
}

/**
 * The camera that the road pictures were made with. Everything that moves is placed with it, in metres:
 * x along the road, y to the left, z up. The whole scene is 1280 x 720 picture points.
 */
object RoadCamera {
    const val WIDE = 1280f
    const val HIGH = 720f
    private const val F = 1667.172
    private const val CX = -9.545317
    private const val CY = 4.162107
    private const val CZ = 1.255063
    private val cw = cos(-0.424728)
    private val sw = sin(-0.424728)
    private val cp = cos(0.042703)
    private val sp = sin(0.042703)

    /** The road bends gently away. */
    fun bend(x: Double) = if (x <= 4) 0.0 else if (x < 420) -0.0007 * (x - 4) * (x - 4) else -0.0007 * 416 * 416 - 0.0014 * 416 * (x - 420)

    /** Writes the picture position into [out] and returns the distance from the camera. */
    fun place(x: Double, y: Double, z: Double, out: FloatArray, at: Int = 0): Double {
        val a = x - CX
        val b = y + bend(x) - CY
        val c = z - CZ
        val h = a * cw + b * sw
        val d = h * cp - c * sp
        out[at] = (915 + F * (a * sw - b * cw) / d).toFloat()
        out[at + 1] = (418 - F * (h * sp + c * cp) / d).toFloat()
        return d
    }

    fun size(metres: Double, distance: Double) = (metres * F / distance).toFloat()
}

/**
 * The song as light along one edge of the road: a bright line on the ground with waves standing on it. It follows play,
 * pause and the mood, not the beat, because most units do not let an app hear the music.
 *
 * Everything that depends on the camera is worked out once, for narrow upright slices of the picture, so that each new
 * picture only stretches one small bitmap many times.
 */
class Wave private constructor(private val seed: Float, private val tall: Float, line: Wave.() -> Int) {
    private val n: Int
    private val sx = FloatArray(MOST)
    private val sy = FloatArray(MOST)
    /** Pixels for one metre, and the place along the road. */
    private val metre = FloatArray(MOST)
    private val along = FloatArray(MOST)
    /** Waves that look equally wide near and far, otherwise the near ones are too wide to be seen as waves. */
    private val phase = FloatArray(MOST)
    private val crest = FloatArray(MOST)
    private val box = RectF()

    init { n = line() }

    /** [t] runs on with the music and [power] goes from 0, a resting line, to 1. */
    fun draw(c: Canvas, light: Bitmap, paint: Paint, line: Paint, t: Float, power: Float, strength: Float) {
        for (i in 1 until n) {
            val x = along[i]; val u = phase[i]
            val far = (1 - (x - 90) / 170).coerceIn(0f, 1f)
            // Low in front, so that no wave stands under the car.
            val low = ((x + 4f) / 3.5f).coerceIn(0.08f, 1f)
            val wave = (0.8f + 0.5f * sin(u * 0.35f - t * 3.1f + seed) * sin(u * 0.13f + t * 1.7f + seed * 2) + 0.25f * sin(u * 0.9f - t * 5f)) / 1.5f
            val high = (0.05f + tall * power * low * wave) * metre[i]
            val left = min(sx[i - 1], sx[i]); val right = max(sx[i - 1], sx[i])
            // A wide faint veil, and a shorter bright one in it.
            paint.alpha = (strength * far * 150 * (0.35f + 0.65f * power)).toInt()
            box.set(left, sy[i] - high, right, sy[i]); c.drawBitmap(light, null, box, paint)
            paint.alpha = (strength * far * 235 * (0.35f + 0.65f * power)).toInt()
            box.set(left, sy[i] - high * 0.5f, right, sy[i]); c.drawBitmap(light, null, box, paint)
            // The same light on the road surface.
            if (high > 14) {
                paint.alpha = (strength * far * 80 * power).toInt()
                box.set(left, sy[i] + high * 0.55f, right, sy[i]); c.drawBitmap(light, null, box, paint)
            }
            line.alpha = (strength * far * (110 + 145 * power)).toInt().coerceAtMost(255)
            line.strokeWidth = (0.07f * metre[i]).coerceIn(1.5f, 9f)
            c.drawLine(sx[i - 1], sy[i - 1], sx[i], sy[i], line)
            // The top of the wave, so that it reads as one.
            crest[i] = sy[i] - high * 0.8f
            if (i > 1 && power > 0) {
                line.alpha = (strength * far * 170 * power * low).toInt()
                line.strokeWidth = (0.02f * metre[i]).coerceIn(1.2f, 3.5f)
                c.drawLine(sx[i - 1], crest[i - 1], sx[i], crest[i], line)
            }
        }
    }

    companion object {
        private const val MOST = 340
        private const val SLICE = 7f

        /** Along the road, [y] metres beside the car. */
        fun road(y: Double, seed: Float, tall: Float) = Wave(seed, tall) {
            val p = FloatArray(2)
            var x = -9.0
            var count = 0
            while (x < 260 && count < MOST) {
                val d = RoadCamera.place(x, y, 0.0, p)
                if (d > 1.5 && p[0] > -20 && p[0] < RoadCamera.WIDE + 20 && p[1] < RoadCamera.HIGH + 160 && (count == 0 || abs(p[0] - sx[count - 1]) >= SLICE)) {
                    sx[count] = p[0]; sy[count] = p[1]; metre[count] = RoadCamera.size(1.0, d); along[count] = x.toFloat(); phase[count] = (34 * ln(1 + (x + 9) / 4)).toFloat(); count++
                }
                x += if (x < 12) 0.01 else 0.05
            }
            count
        }

        /** Straight across the picture at [y], in front of everything on the road. */
        fun floor(y: Float, seed: Float, tall: Float) = Wave(seed, tall) {
            val count = (RoadCamera.WIDE / SLICE).toInt() + 4
            for (i in 0 until count) { sx[i] = (i - 1) * SLICE; sy[i] = y; metre[i] = 100f; along[i] = 50f; phase[i] = i * SLICE * 0.084f }
            count
        }
    }
}

/** A lamp a little out of focus: a bright middle, an even disc as a lens makes it, and a wide faint glow. */
fun disc(): Bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).also {
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.shader = RadialGradient(64f, 64f, 64f, intArrayOf(0xFFFFFFFF.toInt(), 0xE0FFFFFF.toInt(), 0xB0FFFFFF.toInt(), 0x40FFFFFF, 0x12FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.12f, 0.24f, 0.30f, 0.6f, 1f), Shader.TileMode.CLAMP)
    Canvas(it).drawCircle(64f, 64f, 64f, p)
}

/** One tree or bush: where it stands in the repeating stretch of road, and how large it grows. */
class Plant(val x: Double, val y: Double, val kind: Int, val height: Double)

/** The repeating stretch. Planted once from a fixed start, so the road always looks the same. */
fun planting(length: Double = Planting.LENGTH): List<Plant> {
    val r = java.util.Random(3)
    fun u(a: Double, b: Double) = a + (b - a) * r.nextDouble()
    val list = ArrayList<Plant>()
    var x = 0.0
    while (x < length) {
        val y = doubleArrayOf(5.9, 7.0, 8.5, -16.0, -17.5, -20.0)[r.nextInt(6)] + u(-0.5, 0.5)
        list.add(Plant(x + u(0.0, 5.0), y, Planting.SHRUB, 2.4 * u(0.5, 1.05)))
        x += 7
    }
    x = 0.0
    while (x < length) {
        list.add(Plant(x + u(0.0, 16.0), u(13.0, 30.0), if (r.nextInt(3) == 0) Planting.BROAD else Planting.ROUND, u(6.3, 9.9)))
        list.add(Plant(x + u(0.0, 16.0), u(-34.0, -22.0), r.nextInt(2), u(6.3, 9.9)))
        x += 27
    }
    return list.sortedBy { it.x }
}

object Planting {
    const val LENGTH = 520.0
    const val BROAD = 0
    const val ROUND = 1
    const val SHRUB = 2
    /** How tall the whole picture of each kind is, in metres. */
    val FULL = doubleArrayOf(11.0, 9.5, 2.4)
}

/** Pictures in use are shared between screens, so that none is read twice. */
private val inUse = HashMap<Int, java.lang.ref.WeakReference<Bitmap>>()

fun picture(c: Context, id: Int, smaller: Int = 1): Bitmap = inUse[id * 4 + smaller]?.get()
    ?: BitmapFactory.decodeResource(c.resources, id, BitmapFactory.Options().apply { inScaled = false; inSampleSize = smaller })
        .also { inUse[id * 4 + smaller] = java.lang.ref.WeakReference(it) }

/** Text painted on something that is seen at an angle, such as a number plate. */
class Plate(private val corners: FloatArray, private val ground: Int, private val ink: Int, face: Typeface) {
    private val turn = Matrix().apply { setPolyToPoly(floatArrayOf(0f, 0f, 370f, 0f, 370f, 116f, 0f, 116f), 0, corners, 0, 4) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val words = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = face; isLinearText = true }

    fun draw(c: Canvas, text: String, alpha: Int = 255) {
        if (text.isEmpty() || alpha <= 0) return
        c.save()
        c.concat(turn)
        fill.color = ground; fill.alpha = alpha
        c.drawRoundRect(0f, 0f, 370f, 116f, 10f, 10f, fill)
        words.color = ink; words.alpha = alpha
        words.textSize = 100f
        words.textScaleX = min(1.15f, 326f / words.measureText(text).coerceAtLeast(1f) * words.textScaleX)
        c.drawText(text, 185f, 92f, words)
        c.restore()
        words.textScaleX = 1f
    }
}

/**
 * The living road: still pictures of sky, hills and tarmac, with the lane marks, posts, trees and the car's
 * wheels moved by plain calculation. It moves only at the speed that GPS reports, and rests when the car stands.
 */
class RoadView(c: Context, val sky: Sky, private val yaris: Boolean, private val plateText: String, private val lite: Boolean) : View(c) {
    private val moving = !lite
    /**
     * The whole scene as one finished picture, painted once without the graphics chip. In the car the moving scene, with
     * its many small pieces, made the unit slow. Showing one picture is the lightest thing a screen can do.
     */
    private var still: Bitmap? = null
    private val road = picture(c, when (sky) { Sky.DAY -> R.drawable.road_day; Sky.DUSK -> R.drawable.road_dusk; Sky.NIGHT -> R.drawable.road_night })
    private val trees = when (sky) {
        Sky.DAY -> intArrayOf(R.drawable.tree_broad_day, R.drawable.tree_round_day, R.drawable.tree_shrub_day)
        Sky.DUSK -> intArrayOf(R.drawable.tree_broad_dusk, R.drawable.tree_round_dusk, R.drawable.tree_shrub_dusk)
        Sky.NIGHT -> intArrayOf(R.drawable.tree_broad_night, R.drawable.tree_round_night, R.drawable.tree_shrub_night)
    }.map { picture(c, it).apply { setHasMipMap(true) } }
    private val stone = picture(c, when (sky) { Sky.DAY -> R.drawable.stone_day; Sky.DUSK -> R.drawable.stone_dusk; Sky.NIGHT -> R.drawable.stone_night })
    private val car = if (yaris) picture(c, when (sky) { Sky.DAY -> R.drawable.yaris_day; Sky.DUSK -> R.drawable.yaris_dusk; Sky.NIGHT -> R.drawable.yaris_night }) else null
    private val wheels = if (yaris) picture(c, when (sky) { Sky.DAY -> R.drawable.wheels_day; Sky.DUSK -> R.drawable.wheels_dusk; Sky.NIGHT -> R.drawable.wheels_night }) else null
    private val plate = Plate(PLATE, when (sky) { Sky.DAY -> Color.rgb(226, 227, 224); Sky.DUSK -> Color.rgb(205, 178, 160); Sky.NIGHT -> Color.rgb(142, 144, 146) }, Color.rgb(18, 19, 22), Type.sign)

    /** Without the milestone in split-screen, where the trip has its own place. */
    var milestone = true
    /** The two posts of the home screen's sign: left, right and where they begin. They end behind the barrier and the car. */
    var sign: FloatArray? = null
    private val plants = planting()
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val tree = Paint(Paint.FILTER_BITMAP_FLAG)
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val wall = Path()
    private val p = FloatArray(8)
    private val box = RectF()
    private val from = Rect()
    /** Haze and darkness in 24 steps of distance, prepared once. */
    private val air = Array(AIR) { i -> haze((i + 0.5) * STEP) }

    /** Metres driven since this view was made. Only its remainder matters. */
    var travelled = 0.0
        private set
    private var pace = 0.0
    private var wanted = 0.0
    /** On the music screen the light lies before the cassette, because the edges of the road are behind it. */
    var floorLight = false
    private val waves by lazy { if (floorLight) listOf(Wave.floor(672f, 0f, 1.25f)) else listOf(Wave.road(LEFT_EDGE, 0f, 1.9f), Wave.road(RIGHT_EDGE, 1.3f, 3.2f)) }
    /** Bright at the foot and gone at the top. */
    private val beam by lazy { Bitmap.createBitmap(1, 64, Bitmap.Config.ARGB_8888).also { for (i in 0..63) it.setPixel(0, i, Color.argb((255 * (i / 63.0).pow(1.6)).toInt(), 255, 255, 255)) } }
    private val beams = Paint(Paint.FILTER_BITMAP_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG)
    private var tune = 0f
    private var power = 0f
    private var playing = false
    private var lively = false
    private val motion = Motion(this, lite) { dt ->
        power += ((if (!playing) 0f else if (lively) 1f else 0.68f) - power) * min(1f, dt * 2.2f)
        if (!playing && power < 0.01f) power = 0f
        // Runs on without an end; the waves are slow sines, so a day of music does no harm to them.
        tune += dt * if (lively) 0.9f else 0.5f
        pace += (wanted - pace) * min(1.0, dt * 1.4)
        if (wanted == 0.0 && pace < 0.05) pace = 0.0
        travelled += pace * dt
        pace > 0 || playing || power > 0
    }

    init {
        // The line along the top of the right-hand barrier. Plants behind it are hidden below this line.
        RoadCamera.place(-4.5, BARRIER, 0.88, p)
        wall.moveTo(1400f, -10f)
        wall.lineTo(1400f, p[1])
        for (x in doubleArrayOf(-4.5, -3.0, -1.0, 1.0)) { RoadCamera.place(x, BARRIER, 0.88, p); wall.lineTo(p[0], p[1]) }
        for (x in 4..400 step 4) { RoadCamera.place(x.toDouble(), BARRIER, 0.88, p); wall.lineTo(p[0], p[1]) }
        wall.lineTo(0f, p[1]); wall.lineTo(0f, -10f); wall.close()
        contentDescription = "Your car on the road"
    }

    private fun haze(distance: Double): PorterDuffColorFilter {
        val f = 1 - exp(-distance / 420)
        val b = if (sky == Sky.NIGHT) max(0.12, min(0.55, 9 / distance)) else 1.0
        val a = 1 - (1 - f) * b
        fun part(v: Int) = (v * f * b / a).toInt().coerceIn(0, 255)
        return PorterDuffColorFilter(Color.argb((a * 255).toInt(), part(Color.red(sky.haze)), part(Color.green(sky.haze)), part(Color.blue(sky.haze))), PorterDuff.Mode.SRC_ATOP)
    }

    /** The speed in km/h as GPS gave it, or null when it is not known. The road then rolls to a stop. */
    fun drive(kmh: Int?) {
        if (!moving) return
        wanted = (kmh ?: 0) / 3.6
        if (wanted > 0) motion.wake()
    }

    // ---------------------------------------------------- lamps and stars

    private val lampLight by lazy { disc() }
    private val glow by lazy { Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) } }
    private val warm = PorterDuffColorFilter(Color.rgb(255, 200, 128), PorterDuff.Mode.MULTIPLY)
    /** On the music screen other lights take their place. */
    var lamps = sky != Sky.DAY
    private val stars by lazy { val r = java.util.Random(11); FloatArray(160) { if (it % 2 == 0) r.nextFloat() * RoadCamera.WIDE else r.nextFloat().let { y -> y * y * 215 } } }

    private fun lamps(c: Canvas) {
        if (sky == Sky.NIGHT) {
            mark.style = Paint.Style.STROKE; mark.strokeCap = Paint.Cap.ROUND; mark.color = Color.rgb(214, 226, 240)
            mark.alpha = 150; mark.strokeWidth = 1.6f; c.drawPoints(stars, 0, 110, mark)
            mark.alpha = 215; mark.strokeWidth = 2.6f; c.drawPoints(stars, 110, 50, mark)
            mark.strokeCap = Paint.Cap.BUTT
        }
        if (!lamps) return
        glow.colorFilter = warm
        val k = if (sky == Sky.NIGHT) 1f else 0.5f
        for (i in 6 downTo 0) for (left in SIDES) {
            val x = LAMP_GAP - travelled.mod(LAMP_GAP) + i * LAMP_GAP
            val y = if (left) 5.4 else -10.9
            val d = RoadCamera.place(x, y, 0.3, p)
            if (d < 9) continue
            RoadCamera.place(x, y, 7.6, p, 2)
            // Soft at the far end, where new lamps come into sight.
            val a = k * min(1.0, (7 * LAMP_GAP - x) / 60).toFloat()
            mark.style = Paint.Style.STROKE; mark.color = sky.posts; mark.alpha = (255 * min(1f, a * 2)).toInt()
            mark.strokeWidth = RoadCamera.size(0.14, d).coerceAtLeast(1f)
            c.drawLine(p[0], p[1], p[2], p[3], mark)
            RoadCamera.place(x, y + if (left) -1.5 else 1.5, 7.9, p, 4)
            c.drawLine(p[2], p[3], p[4], p[5], mark)
            // The pool of light on the road, then the lamp.
            RoadCamera.place(x, y + if (left) -2.6 else 2.6, 0.0, p, 6)
            val w = RoadCamera.size(5.2, d); val h = w * 0.13f
            glow.alpha = (105 * a).toInt(); box.set(p[6] - w, p[7] - h, p[6] + w, p[7] + h); c.drawBitmap(lampLight, null, box, glow)
            val r = RoadCamera.size(0.42, d) * 1.5f + 7
            glow.alpha = (235 * a).toInt(); box.set(p[4] - r, p[5] - r, p[4] + r, p[5] + r); c.drawBitmap(lampLight, null, box, glow)
        }
    }

    /** The song as light along the road, in the owner's [colour]. It sinks to a thin line when the music stops. */
    fun music(play: Boolean, mood: Mood, colour: Int) {
        if (!moving) return
        if (edge.color or OPAQUE != colour or OPAQUE) {
            edge.color = colour
            beams.colorFilter = PorterDuffColorFilter(colour, PorterDuff.Mode.MULTIPLY)
            invalidate()
        }
        lively = mood == Mood.ENERGETIC
        playing = play
        if (play || power > 0) motion.wake()
    }

    /** For the tests: the waves at [t], without a clock. */
    fun sing(t: Float) { tune = t; power = if (!playing) 0f else if (lively) 1f else 0.68f; invalidate() }

    /** For the tests, which have no clock of their own. */
    fun roll(metres: Double) { travelled += metres; invalidate() }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); motion.wake() }
    override fun onWindowVisibilityChanged(v: Int) { super.onWindowVisibilityChanged(v); if (v == VISIBLE) motion.wake() }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) { still = null }

    override fun onDraw(c: Canvas) {
        if (moving) return scene(c)
        val b = still ?: Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888).also { scene(Canvas(it)); it.setHasAlpha(false); still = it }
        c.drawBitmap(b, 0f, 0f, null)
    }

    private fun scene(c: Canvas) {
        val s = max(width / RoadCamera.WIDE, height / RoadCamera.HIGH)
        c.save()
        c.translate((width - RoadCamera.WIDE * s) * if (width < 900) 0.9f else 0.5f, (height - RoadCamera.HIGH * s) / 2)
        c.scale(s, s)
        box.set(0f, 0f, RoadCamera.WIDE, RoadCamera.HIGH)
        c.drawBitmap(road, null, box, smooth)
        dashes(c)
        posts(c)
        if (sky != Sky.DAY) lamps(c)
        plants(c)
        sign?.let { (a, b, top) ->
            mark.style = Paint.Style.FILL
            for (x in floatArrayOf(a, b)) { mark.color = sky.posts; c.drawRect(x - 6, top, x + 6, 366f, mark); mark.color = Color.argb(70, 255, 255, 255); c.drawRect(x - 4, top, x - 1, 366f, mark) }
        }
        if (beams.colorFilter != null) for (w in waves) w.draw(c, beam, beams, edge, tune, power, if (sky == Sky.DAY) 1f else 0.9f)
        if (milestone) c.drawBitmap(stone, 0f, 320f, smooth)
        if (car != null && wheels != null) {
            c.drawBitmap(car, CAR_X, CAR_Y, smooth)
            wheel(c, wheels, 0, 0, 108, 60, 676f, 434f)
            wheel(c, wheels, 0, 108, 132, 70, 814f, 458f)
            plate.draw(c, plateText)
        }
        c.restore()
    }

    private fun wheel(c: Canvas, sheet: Bitmap, left: Int, top: Int, high: Int, wide: Int, x: Float, y: Float) {
        // The cap looks the same after every sixth of a turn. From about 18 km/h the eye sees only a blur.
        val cell = if (pace > 5) 12 else ((travelled / 0.302 * 180 / PI).mod(60.0) / 5).toInt().coerceIn(0, 11)
        from.set(left + cell * 70, top, left + cell * 70 + wide, top + high)
        box.set(x, y, x + wide, y + high)
        c.drawBitmap(sheet, from, box, smooth)
    }

    private fun dashes(c: Canvas) {
        mark.style = Paint.Style.FILL
        val shift = travelled.mod(7.0)
        for (i in 29 downTo -1) for (y in LANES) {
            val x = i * 7 + 4 - shift
            val d = RoadCamera.place(x, y, 0.0, p, 0)
            val near = RoadCamera.place(x, y - 0.13, 0.0, p, 6)
            RoadCamera.place(x + 2.6, y, 0.0, p, 2)
            RoadCamera.place(x + 2.6, y - 0.13, 0.0, p, 4)
            if (d < 0.6 || near < 0.6) continue
            var a = 235 * min(1.0, 30 / d + 0.25)
            if (sky == Sky.NIGHT) a *= max(0.10, min(1.0, 1.25 - d / 42))
            mark.color = sky.dashes
            mark.alpha = a.toInt()
            path.reset()
            path.moveTo(p[0], p[1]); path.lineTo(p[2], p[3]); path.lineTo(p[4], p[5]); path.lineTo(p[6], p[7]); path.close()
            c.drawPath(path, mark)
        }
    }

    private fun posts(c: Canvas) {
        mark.color = sky.posts
        val shift = travelled.mod(4.0)
        for (i in 49 downTo -2) {
            val x = i * 4 - shift
            val d = RoadCamera.place(x, 4.82, 0.0, p, 0)
            if (d < 1) continue
            RoadCamera.place(x, 4.82, 0.5, p, 2)
            mark.strokeWidth = max(1.0, 70 / d).toFloat()
            c.drawLine(p[0], p[1], p[2], p[3], mark)
        }
    }

    /** The right side first, below the top of the barrier, then the left side. Each from far to near. */
    private fun plants(c: Canvas) {
        c.save()
        c.clipPath(wall)
        side(c, true)
        c.restore()
        side(c, false)
    }

    private fun side(c: Canvas, right: Boolean) {
        val here = travelled.mod(Planting.LENGTH)
        // They are sorted by place, so the first one ahead of the car is the nearest and the one before it the farthest.
        val first = plants.indexOfFirst { it.x >= here }.coerceAtLeast(0)
        for (k in plants.size - 1 downTo 0) {
            val t = plants[(first + k) % plants.size]
            if (t.y < 0 != right) continue
            val x = (t.x - here).mod(Planting.LENGTH) - 6
            val d = RoadCamera.place(x, t.y, -0.35, p)
            if (d < 4) continue
            val full = Planting.FULL[t.kind]
            val px = RoadCamera.size(t.height, d)
            if (px < 3 || p[0] + px / 2 < 0 || p[0] - px / 2 > RoadCamera.WIDE) continue
            tree.colorFilter = air[(d / STEP).toInt().coerceIn(0, AIR - 1)]
            // New plants appear softly in the haze at the far end.
            tree.alpha = (255 * min(1.0, (Planting.LENGTH - 10 - x) / 90)).toInt().coerceIn(0, 255)
            val top = p[1] - px * (0.5f + ((full / 2 - 0.1) / full * 0.985).toFloat())
            box.set(p[0] - px / 2, top, p[0] + px / 2, top + px)
            c.drawBitmap(trees[t.kind], null, box, tree)
        }
    }

    companion object {
        private const val BARRIER = -10.55
        private const val LAMP_GAP = 38.0
        private val SIDES = booleanArrayOf(false, true)
        private const val LEFT_EDGE = 1.9
        private const val RIGHT_EDGE = -9.1
        private const val OPAQUE = 0xFF000000.toInt()
        private const val AIR = 24
        private const val STEP = 22.0
        private val LANES = doubleArrayOf(-1.75, -5.4)
        const val CAR_X = 676f
        const val CAR_Y = 284f
        private val PLATE = floatArrayOf(1044.8f, 427.2f, 1109.4f, 425.8f, 1110.6f, 448.8f, 1045.9f, 450.7f)
    }
}
