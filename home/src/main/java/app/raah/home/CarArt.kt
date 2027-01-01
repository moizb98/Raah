package app.raah.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

data class CarPaint(val label: String, val colour: Int)

val CarPaints = listOf(
    CarPaint("Pearl", 0xFFE9ECEC.toInt()), CarPaint("Silver", 0xFFA9B4BA.toInt()),
    CarPaint("Graphite", 0xFF59646C.toInt()), CarPaint("Black", 0xFF262D32.toInt()),
    CarPaint("Red", 0xFFB6303A.toInt()), CarPaint("Maroon", 0xFF6E2433.toInt()),
    CarPaint("Blue", 0xFF2C64A8.toInt()), CarPaint("Teal", 0xFF1F7F88.toInt()),
    CarPaint("Green", 0xFF3D6B4B.toInt()), CarPaint("Sand", 0xFFBDA67E.toInt()),
    CarPaint("Orange", 0xFFD9742B.toInt()), CarPaint("Yellow", 0xFFE0B93A.toInt()),
)

/**
 * Twelve generic body types, described only by proportions in centimetres. They follow no real model.
 * x runs from the rear bumper (0) to the front bumper ([length]); heights are above the road.
 */
enum class CarBody(
    val key: String, val label: String,
    val length: Float, val height: Float, val clear: Float, val wheel: Float, val rear: Float, val front: Float,
    val nose: Float, val cowlX: Float, val cowl: Float, val roofFront: Float, val roofRear: Float,
    val glassX: Float, val deck: Float, val tail: Float, val pillars: List<Float>,
    val cladding: Boolean = false, val rails: Boolean = false, val spare: Boolean = false, val bed: Boolean = false,
    /** Width of the solid panel behind the last window. */
    val quarter: Float = 14f,
) {
    SMALL_HATCH("small_hatch", "Small hatchback", 358f, 150f, 20f, 28f, 60f, 298f, 80f, 276f, 99f, 208f, 62f, 14f, 100f, 94f, listOf(162f)),
    HATCH("hatch", "Hatchback", 400f, 149f, 20f, 31f, 72f, 326f, 82f, 302f, 99f, 222f, 84f, 20f, 104f, 98f, listOf(172f)),
    COMPACT_SEDAN("compact_sedan", "Compact sedan", 428f, 148f, 20f, 31f, 90f, 343f, 82f, 322f, 98f, 246f, 138f, 62f, 105f, 101f, listOf(197f)),
    SEDAN("sedan", "Sedan", 464f, 145f, 19f, 33f, 98f, 370f, 80f, 348f, 97f, 266f, 154f, 66f, 104f, 100f, listOf(214f)),
    EXECUTIVE("executive", "Executive sedan", 502f, 147f, 19f, 36f, 110f, 404f, 84f, 372f, 100f, 288f, 176f, 74f, 107f, 103f, listOf(232f)),
    CROSSOVER("crossover", "Crossover", 432f, 162f, 28f, 35f, 84f, 346f, 94f, 326f, 111f, 246f, 84f, 20f, 117f, 108f, listOf(188f), cladding = true),
    SUV("suv", "SUV", 472f, 174f, 30f, 38f, 96f, 380f, 102f, 354f, 118f, 282f, 50f, 14f, 122f, 112f, listOf(226f, 128f), cladding = true, rails = true),
    OFFROADER("offroader", "Large off-roader", 482f, 192f, 40f, 43f, 100f, 388f, 118f, 350f, 128f, 316f, 20f, 6f, 130f, 122f, listOf(246f, 148f), cladding = true, rails = true, spare = true),
    PICKUP("pickup", "Pickup", 530f, 182f, 38f, 41f, 118f, 430f, 108f, 400f, 124f, 334f, 226f, 204f, 122f, 118f, listOf(292f), cladding = true, bed = true, quarter = 8f),
    MPV("mpv", "MPV", 452f, 172f, 21f, 33f, 88f, 366f, 88f, 384f, 106f, 284f, 44f, 10f, 112f, 104f, listOf(238f, 128f)),
    KEI_VAN("kei_van", "Kei van", 340f, 188f, 21f, 27f, 56f, 274f, 92f, 322f, 106f, 276f, 12f, 4f, 108f, 102f, listOf(208f, 116f), quarter = 10f),
    COUPE("coupe", "Coupe", 448f, 131f, 15f, 34f, 88f, 362f, 74f, 330f, 90f, 236f, 172f, 46f, 99f, 97f, listOf(172f), quarter = 30f);

    companion object {
        fun byKey(k: String?) = values().find { it.key == k } ?: COMPACT_SEDAN
    }
}

/** Draws the cars from simple shapes. No pictures are stored, so a car costs almost no memory. */
object CarArt {
    val RIMS = listOf("Five spoke", "Ten spoke", "Turbine", "Steel cover")

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

    private class Shape(b: CarBody) {
        val body = outline(b)
        val glass = windows(b)
    }

    private val shapes = HashMap<CarBody, Shape>()

    /** A closed outline through points (x, height, corner radius). */
    private fun rounded(vararg p: FloatArray): Path {
        val path = Path()
        val n = p.size
        for (i in 0 until n) {
            val a = p[(i + n - 1) % n]; val b = p[i]; val c = p[(i + 1) % n]
            val la = hypot(a[0] - b[0], a[1] - b[1]); val lc = hypot(c[0] - b[0], c[1] - b[1])
            val r = min(b[2], min(la, lc) * 0.5f)
            val x1 = b[0] + (a[0] - b[0]) * r / la; val y1 = b[1] + (a[1] - b[1]) * r / la
            val x2 = b[0] + (c[0] - b[0]) * r / lc; val y2 = b[1] + (c[1] - b[1]) * r / lc
            if (i == 0) path.moveTo(x1, -y1) else path.lineTo(x1, -y1)
            path.quadTo(b[0], -b[1], x2, -y2)
        }
        path.close()
        return path
    }

    private fun p(x: Float, h: Float, r: Float) = floatArrayOf(x, h, r)

    private fun outline(b: CarBody): Path {
        val l = b.length
        val boxy = b == CarBody.OFFROADER || b == CarBody.KEI_VAN || b == CarBody.PICKUP
        val soft = if (boxy) 16f else 46f
        val mid = (b.roofFront + b.roofRear) / 2
        val pts = ArrayList<FloatArray>()
        pts.add(p(10f, b.clear, 8f))
        pts.add(p(1f, b.clear + 16, 12f))
        pts.add(p(3f, b.tail - 16, 20f))
        if (b.bed) {
            pts.add(p(1f, b.deck, 5f))
            pts.add(p(b.glassX, b.deck, 3f))
        } else {
            pts.add(p(if (b.glassX > 30) 7f else 4f, b.tail, 12f))
            pts.add(p(b.glassX, b.deck, if (b.glassX > 30) 26f else 14f))
        }
        pts.add(p(b.roofRear, b.height - 5, soft))
        pts.add(p(mid, b.height, 80f))
        pts.add(p(b.roofFront, b.height - 4, soft))
        pts.add(p(b.cowlX, b.cowl, 24f))
        pts.add(p(l - if (b == CarBody.KEI_VAN) 7f else 36f, b.nose + if (boxy) 5f else 3f, if (boxy) 12f else 40f))
        pts.add(p(l - 3, b.nose - 12, 14f))
        pts.add(p(l, b.clear + 22, 14f))
        pts.add(p(l - 9, b.clear, 9f))
        return rounded(*pts.toTypedArray())
    }

    private fun windows(b: CarBody): Path {
        val top = b.height - 13
        val low = maxOf(b.cowl, if (b.bed) b.deck else b.deck - 2) + 1
        fun front(h: Float) = b.cowlX + (b.roofFront - b.cowlX) * (h - b.cowl) / (b.height - 4 - b.cowl) - 13
        fun back(h: Float) = b.glassX + (b.roofRear - b.glassX) * (h - b.deck) / (b.height - 5 - b.deck) + b.quarter
        return rounded(
            p(back(low), low, 6f), p(back(top), top, 12f),
            p(front(top), top, 12f), p(front(low), low - 1, 5f),
        )
    }

    private fun mix(a: Int, b: Int, t: Float) = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt(),
    )

    /** Draws the car with its rear bumper at x = 0 and the road at y = 0, one unit per centimetre. */
    fun draw(c: Canvas, b: CarBody, colour: Int, rim: Int, lights: Boolean, turn: Float = 0f) {
        val s = shapes.getOrPut(b) { Shape(b) }
        val l = b.length
        val dark = mix(colour, Color.rgb(6, 10, 14), 0.52f)
        val lightTone = mix(colour, Color.WHITE, 0.24f)
        val trim = Color.rgb(34, 40, 45)

        // Shadow on the road
        fill.color = Color.argb(95, 0, 0, 0)
        c.drawOval(8f, -5f, l - 6, 7f, fill)

        if (b.rails) {
            line.color = trim; line.strokeWidth = 4f
            c.drawLine(b.roofRear + 24, -b.height - 3, b.roofFront - 20, -b.height - 3, line)
            c.drawLine(b.roofRear + 34, -b.height - 3, b.roofRear + 34, -b.height + 3, line)
            c.drawLine(b.roofFront - 30, -b.height - 3, b.roofFront - 30, -b.height + 3, line)
        }
        if (b.spare) {
            fill.color = Color.rgb(20, 23, 26)
            c.drawRoundRect(-17f, -b.clear - 82, 5f, -b.clear - 14, 9f, 9f, fill)
            fill.color = trim
            c.drawRoundRect(-20f, -b.clear - 66, -15f, -b.clear - 30, 3f, 3f, fill)
        }

        fill.color = Color.BLACK

        fill.shader = LinearGradient(0f, -b.height, 0f, -b.clear, intArrayOf(lightTone, colour, dark), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        c.drawPath(s.body, fill)
        fill.shader = null

        c.save()
        c.clipPath(s.body)
        // Light catching the shoulder, and the shaded lower half of the doors
        val shoulder = b.cowl - 9
        fill.color = Color.argb(70, 255, 255, 255)
        c.drawRect(0f, -shoulder - 2.5f, l, -shoulder, fill)
        val crease = b.clear + (b.cowl - b.clear) * 0.42f
        fill.color = Color.argb(34, 0, 0, 0)
        c.drawRect(0f, -crease, l, 0f, fill)
        fill.color = trim
        c.drawRect(0f, -b.clear - if (b.cladding) 15 else 6, l, 0f, fill)
        for (x in floatArrayOf(b.rear, b.front)) {
            if (b.cladding) {
                fill.color = trim
                c.drawCircle(x, -b.wheel, b.wheel + 12, fill)
            }
            fill.color = Color.rgb(8, 10, 12)
            c.drawCircle(x, -b.wheel, b.wheel + 5, fill)
        }
        // Lamps
        val headTop = b.nose - 2
        val headDrop = if (b.cladding) 15f else 12f
        fill.color = if (lights) Color.rgb(255, 246, 214) else Color.rgb(206, 216, 222)
        c.drawPath(rounded(p(l - 38, headTop - 3, 3f), p(l + 4, headTop + 2, 2f), p(l + 4, headTop - headDrop, 2f), p(l - 26, headTop - headDrop + 1, 5f)), fill)
        fill.color = if (lights) Color.rgb(255, 58, 50) else Color.rgb(158, 34, 38)
        if (b.height > 165 && !b.bed) c.drawRoundRect(-4f, -b.tail - 8, 9f, -b.tail + 28, 4f, 4f, fill)
        else c.drawPath(rounded(p(-4f, b.tail - 6, 2f), p(26f, b.tail - 8, 5f), p(17f, b.tail - 21, 5f), p(-4f, b.tail - 23, 2f)), fill)
        c.restore()

        // Windows
        fill.color = Color.BLACK
        fill.shader = LinearGradient(0f, -b.height, 0f, -b.cowl, Color.rgb(58, 78, 90), Color.rgb(18, 27, 34), Shader.TileMode.CLAMP)
        c.drawPath(s.glass, fill)
        fill.shader = null
        c.save()
        c.clipPath(s.glass)
        fill.color = Color.argb(26, 255, 255, 255)
        val g = b.roofFront
        c.drawPath(rounded(p(g - 62, b.cowl - 6, 0.1f), p(g - 22, b.height, 0.1f), p(g + 2, b.height, 0.1f), p(g - 38, b.cowl - 6, 0.1f)), fill)
        b.pillars.forEachIndexed { i, x ->
            if (b == CarBody.COUPE) return@forEachIndexed
            fill.color = if (i == 0) Color.rgb(14, 18, 21) else colour
            c.drawRect(x - 4, -b.height, x + 4, -b.cowl + 12, fill)
        }
        c.restore()

        // Door seams and handles
        val sill = b.clear + if (b.cladding) 17 else 9
        line.color = Color.argb(120, 0, 0, 0); line.strokeWidth = 1.6f
        val doorFront = min(b.cowlX - 14, b.front - b.wheel - 9)
        c.drawLine(doorFront, -b.cowl + 5, doorFront, -sill, line)
        for (x in b.pillars) c.drawLine(x, -b.cowl + 4, x, -sill, line)
        if (b == CarBody.PICKUP) c.drawLine(b.glassX + 2, -b.deck + 3, b.glassX + 2, -sill, line)
        fill.color = mix(colour, Color.BLACK, 0.45f)
        for (x in b.pillars) c.drawRoundRect(x + 7, -shoulder + 5, x + 23, -shoulder + 9, 2f, 2f, fill)

        // Mirror
        fill.color = dark
        c.drawRoundRect(b.cowlX - 36, -b.cowl - 9, b.cowlX - 20, -b.cowl + 3, 5f, 5f, fill)

        wheel(c, b.rear, b.wheel, rim, turn)
        wheel(c, b.front, b.wheel, rim, turn)
    }

    private fun wheel(c: Canvas, x: Float, r: Float, rim: Int, turn: Float) {
        c.save()
        c.translate(x, -r)
        fill.color = Color.rgb(18, 20, 22)
        c.drawCircle(0f, 0f, r, fill)
        val q = r * 0.69f
        fill.color = Color.rgb(50, 57, 62)
        c.drawCircle(0f, 0f, q, fill)
        c.rotate(turn)
        val metal = Color.rgb(196, 204, 209)
        line.color = metal
        when (rim) {
            0 -> { line.strokeWidth = q * 0.25f; spokes(c, 5, q * 0.84f) }
            1 -> { line.strokeWidth = q * 0.11f; spokes(c, 10, q * 0.88f) }
            2 -> {
                fill.color = metal
                for (i in 0 until 7) {
                    c.save(); c.rotate(i * 360f / 7)
                    val blade = Path()
                    blade.moveTo(0f, -q * 0.16f); blade.quadTo(q * 0.6f, -q * 0.34f, q * 0.93f, q * 0.06f)
                    blade.lineTo(q * 0.82f, q * 0.38f); blade.quadTo(q * 0.5f, q * 0.02f, 0f, q * 0.16f); blade.close()
                    c.drawPath(blade, fill); c.restore()
                }
            }
            else -> {
                fill.color = metal
                c.drawCircle(0f, 0f, q * 0.92f, fill)
                fill.color = Color.rgb(74, 83, 89)
                for (i in 0 until 8) { val a = i * 0.7854f; c.drawCircle(cos(a) * q * 0.66f, sin(a) * q * 0.66f, q * 0.11f, fill) }
            }
        }
        line.strokeWidth = q * 0.1f
        c.drawCircle(0f, 0f, q * 0.95f, line)
        fill.color = Color.rgb(112, 122, 128)
        c.drawCircle(0f, 0f, q * 0.2f, fill)
        c.restore()
    }

    private fun spokes(c: Canvas, n: Int, r: Float) {
        for (i in 0 until n) { val a = i * 6.28318f / n; c.drawLine(0f, 0f, cos(a) * r, sin(a) * r, line) }
    }
}

/** The owner's own photo, already made small when it was chosen. Kept in memory once. */
object Photo {
    private var at = 0L
    private var bitmap: Bitmap? = null

    fun get(c: Context): Bitmap? {
        val f = Store.photo(c) ?: return null
        if (bitmap == null || at != f.lastModified()) {
            at = f.lastModified()
            bitmap = BitmapFactory.decodeFile(f.path)
        }
        return bitmap
    }
}

/**
 * The car on its road. [reveal] runs from 0 (only darkness) to 1 (everything visible) and is used by the
 * welcome; the home screen leaves it at 1. Still pictures are drawn only when something changes.
 */
class CarView(c: Context, private var look: Look, private val rounded: Boolean = true) : View(c) {
    var body = Store.body(c); var paintIndex = Store.paint(c); var rim = Store.rim(c)
    var plate = Store.plate(c)
    var photo: Bitmap? = Photo.get(c)
    var reveal = 1f
    var lightsOn: Float = if (look.night) 1f else 0f
    var turn = 0f
    /** Distance travelled by the road markings, for the moving welcome. */
    var road = 0f
    var carShare = 0.82f
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val letters = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Ui.MEDIUM; textAlign = Paint.Align.CENTER }
    private val box = RectF()
    private val clip = Path()

    fun setLook(l: Look) { look = l; lightsOn = if (l.night) 1f else 0f; invalidate() }

    fun reload() {
        body = Store.body(context); paintIndex = Store.paint(context); rim = Store.rim(context)
        plate = Store.plate(context); photo = Photo.get(context); invalidate()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        c.save()
        if (rounded) {
            clip.reset(); box.set(0f, 0f, w, h)
            val r = 18 * resources.displayMetrics.density
            clip.addRoundRect(box, r, r, Path.Direction.CW); c.clipPath(clip)
        }
        val ground = h * 0.79f
        val horizon = h * 0.6f
        fill.color = Color.BLACK
        fill.shader = LinearGradient(0f, 0f, 0f, horizon, look.skyTop, look.skyLow, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, horizon, fill)
        fill.shader = null
        fill.color = look.road
        c.drawRect(0f, horizon, w, h, fill)
        // Far kerb and the lane markings that give Raah its name
        fill.color = look.raised
        c.drawRect(0f, horizon, w, horizon + h * 0.008f, fill)
        fill.color = look.accent
        val step = w / 5f
        val y = ground + (h - ground) * 0.52f
        for (i in -1..5) {
            val x = i * step - road.mod(step) + step * 0.2f
            c.drawRoundRect(x, y, x + step * 0.5f, y + h * 0.012f, 4f, 4f, fill)
        }

        val pic = photo
        if (pic != null) drawPhoto(c, pic, w, ground) else drawCar(c, w, h, ground)
        if (reveal < 1f) drawDark(c, w, h)
        c.restore()
    }

    private fun drawPhoto(c: Canvas, pic: Bitmap, w: Float, ground: Float) {
        // Without transparency a photo is a rectangle, so it is shown as a framed picture and not as if it stood on the road.
        val k = min(w * 0.86f / pic.width, ground * 0.66f / pic.height)
        val pw = pic.width * k; val ph = pic.height * k
        val bottom = ground + if (pic.hasAlpha()) 0f else -8f
        box.set((w - pw) / 2, bottom - ph, (w + pw) / 2, bottom)
        c.save()
        if (!pic.hasAlpha()) { clip.reset(); clip.addRoundRect(box, 20f, 20f, Path.Direction.CW); c.clipPath(clip) }
        c.drawBitmap(pic, null, box, fill)
        c.restore()
        drawPlate(c, w / 2, ground + (height - ground) * 0.08f, w)
    }

    private fun drawCar(c: Canvas, w: Float, h: Float, ground: Float) {
        // One scale for all bodies, so a kei van really looks smaller than an off-roader.
        val k = min(w * carShare / 500f, h * 0.52f / 195f)
        val left = (w - body.length * k) / 2
        if (lightsOn > 0f) {
            val x = left + (body.length - 6) * k; val y = ground - (body.nose - 8) * k
            // Ends inside the picture, so that the light fades out instead of being cut off.
            val reach = min(250 * k, w - x)
            fill.color = Color.BLACK
            fill.shader = LinearGradient(x, 0f, x + reach, 0f, Color.argb((105 * lightsOn).toInt(), 255, 240, 196), Color.argb(0, 255, 240, 196), Shader.TileMode.CLAMP)
            clip.reset(); clip.moveTo(x, y - 4 * k); clip.lineTo(x + reach, y - 10 * k); clip.lineTo(x + reach, ground + 10 * k); clip.lineTo(x, y + 6 * k); clip.close()
            c.drawPath(clip, fill)
            fill.shader = null
        }
        c.save()
        c.translate(left, ground); c.scale(k, k)
        CarArt.draw(c, body, CarPaints[paintIndex].colour, rim, lightsOn > 0.5f, turn)
        c.restore()
        drawPlate(c, w / 2, ground + (h - ground) * 0.08f, w)
    }

    /** The car is seen from the side, so its number plate is shown on the road in front of it. */
    private fun drawPlate(c: Canvas, x: Float, top: Float, w: Float) {
        if (plate.isEmpty()) return
        val size = min(w, height * 1.15f) * 0.042f
        letters.textSize = size
        letters.letterSpacing = 0.08f
        val half = letters.measureText(plate) / 2 + size * 0.5f
        box.set(x - half, top, x + half, top + size * 1.4f)
        fill.color = Color.rgb(28, 34, 38)
        c.drawRoundRect(box, size * 0.22f, size * 0.22f, fill)
        box.inset(size * 0.07f, size * 0.07f)
        fill.color = Color.rgb(244, 245, 240)
        c.drawRoundRect(box, size * 0.17f, size * 0.17f, fill)
        letters.color = Color.rgb(20, 24, 27)
        c.drawText(plate, x, top + size * 1.06f, letters)
    }

    /** Darkness that a soft edge of light pushes from the front of the car to the back. */
    private fun drawDark(c: Canvas, w: Float, h: Float) {
        val edge = w * (1.25f - reveal * 1.6f)
        val soft = w * 0.35f
        fill.color = Color.BLACK
        fill.shader = LinearGradient(edge, 0f, edge + soft, 0f, Color.BLACK, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, fill)
        fill.shader = null
        if (lightsOn > 0f && photo == null) {
            // The lamps are seen first, before the rest of the car.
            val k = min(w * carShare / 500f, h * 0.52f / 195f)
            val x = (w + body.length * k) / 2 - 16 * k; val y = h * 0.79f - (body.nose - 9) * k
            fill.color = Color.BLACK
            fill.shader = RadialGradient(x, y, 90 * k, Color.argb((210 * lightsOn * (1 - reveal)).toInt(), 255, 244, 208), Color.argb(0, 255, 244, 208), Shader.TileMode.CLAMP)
            c.drawCircle(x, y, 90 * k, fill)
            fill.shader = null
        }
    }
}
