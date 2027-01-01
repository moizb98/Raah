package app.raah.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// The things on the home screen: a board that holds them in place on the road picture, the speed dial and the cassette.

/** Places each child at a fixed spot of the 1280 x 720 road picture, scaled the same way as [RoadView]. */
class Board(c: Context) : ViewGroup(c) {
    private class Spot(val l: Float, val t: Float, val r: Float, val b: Float) : LayoutParams(MATCH_PARENT, MATCH_PARENT)

    fun put(v: View, l: Int, t: Int, r: Int, b: Int) = addView(v, Spot(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat()))
    fun fill(v: View) = addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

    private fun scale(w: Int, h: Int) = max(w / RoadCamera.WIDE, h / RoadCamera.HIGH)

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w); val height = MeasureSpec.getSize(h)
        setMeasuredDimension(width, height)
        val s = scale(width, height)
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            val p = v.layoutParams as? Spot
            fun exact(x: Float) = MeasureSpec.makeMeasureSpec(x.roundToInt(), MeasureSpec.EXACTLY)
            if (p == null) v.measure(exact(width.toFloat()), exact(height.toFloat())) else v.measure(exact((p.r - p.l) * s), exact((p.b - p.t) * s))
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val s = scale(width, height)
        val x = (width - RoadCamera.WIDE * s) / 2
        val y = (height - RoadCamera.HIGH * s) / 2
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            val p = v.layoutParams as? Spot
            if (p == null) v.layout(0, 0, width, height)
            else {
                // Bars of the unit can cut the picture at the top and bottom. What stands at the edges then moves inwards.
                val inwards = if (p.b <= 310) max(0f, 4 - (y + 18 * s)) else if (p.t >= 610) min(0f, height - 4 - (y + 702 * s)) else 0f
                val left = (x + p.l * s).roundToInt(); val top = (y + p.t * s + inwards).roundToInt()
                v.layout(left, top, left + v.measuredWidth, top + v.measuredHeight)
            }
        }
    }
}

object Moving {
    /** The tests switch this off: they have no clock of their own, so a picture that always moves would never let them go on. */
    var allowed = true
    private var frame = 0L
    private var odd = false
    private var half = false
    private var seen = 0
    private var noted = false
    private var spent = 0L

    /**
     * True when this picture is left out. Everything that moves leaves out the same ones, so the screen really rests.
     * It is measured all the time, because music costs more than an empty road: a unit that can't keep up gets half the
     * pictures, evenly spaced, which looks calmer than an uneven full rate. What was measured goes into the car log.
     */
    fun skip(c: Context, now: Long, lite: Boolean): Boolean {
        if (now != frame) {
            val gap = now - frame
            frame = now; odd = !odd
            if (!lite && !half && seen < SETTLE + COUNT && gap in 1..100_000_000) {
                seen++
                if (seen > SETTLE) spent += gap
                if (seen == SETTLE + COUNT) {
                    val rate = (COUNT * 1_000_000_000L / spent).toInt()
                    half = rate < 45
                    // Then on to the next part of the drive, without a note unless something changes.
                    seen = SETTLE; spent = 0
                    if (half || !noted) Journal.add(c.applicationContext, "Moving pictures: $rate a second" + if (half) ", so Raah shows half as many" else "")
                    noted = true
                }
            }
        }
        return (lite || half) && odd
    }

    private const val SETTLE = 60
    private const val COUNT = 120
}

/** Runs [step] with the seconds since the last picture for as long as it returns true and the view can be seen. */
class Motion(private val view: View, private val lite: Boolean, private val redraw: () -> Unit = view::invalidate, private val step: (Float) -> Boolean) : Choreographer.FrameCallback, View.OnAttachStateChangeListener {
    private var running = false
    private var last = 0L

    init { view.addOnAttachStateChangeListener(this) }

    /** Without the focus another app is opening over Raah, and then it must have the whole unit to itself. */
    private fun seen() = view.isAttachedToWindow && view.windowVisibility == View.VISIBLE && view.hasWindowFocus()

    /** Also call this when the view comes back into sight. */
    fun wake() {
        if (running || !Moving.allowed || !seen()) return
        running = true
        last = SystemClock.uptimeMillis()
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun doFrame(now: Long) {
        if (!seen()) { running = false; return }
        if (!Moving.skip(view.context, now, lite)) {
            val t = SystemClock.uptimeMillis()
            val more = step(((t - last) / 1000f).coerceIn(0f, 0.1f))
            last = t
            redraw()
            if (!more) { running = false; return }
        }
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onViewAttachedToWindow(v: View) = Unit
    override fun onViewDetachedFromWindow(v: View) { Choreographer.getInstance().removeFrameCallback(this); running = false }
}

/**
 * With [open] the dial has no plate: only its scale stands in the sky, in this colour.
 *
 * The round speed dial. The needle moves like a real one, and a mark shows the speed chosen for the chime. */
class DialView(c: Context, private val accent: Int, private val lite: Boolean, private val open: Int = 0) : View(c) {
    private var target = 0f
    private var at = 0f
    private var push = 0f
    private var limit = 0
    private var known = false
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val figures = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Type.sign }
    private val needle = Path()
    private val box = RectF()
    private val motion = Motion(this, lite) { dt ->
        // A light spring, close to how a needle with a little weight behaves.
        push += ((target - at) * 42f - push * 11f) * dt
        at += push * dt
        val rest = abs(target - at) < 0.05f && abs(push) < 0.05f
        if (rest) { at = target; push = 0f }
        !rest
    }

    /** [kmh] is null when the speed is not known: the needle then rests and turns grey. */
    fun show(kmh: Int?, chime: Int) {
        val t = (kmh ?: 0).coerceIn(0, TOP).toFloat()
        // The needle may have been stopped half-way, when another app came over Raah.
        if (t == target && chime == limit && known == (kmh != null)) { if (at != target) motion.wake(); return }
        target = t; limit = chime; known = kmh != null
        if (lite) return settle()
        invalidate()
        motion.wake()
    }

    /** Puts the needle where it belongs at once. Used by the tests. */
    fun settle() { at = target; push = 0f; invalidate() }

    private var rim: Shader? = null
    private var glass: Shader? = null

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        val r = min(w, h) / 2f
        rim = SweepGradient(0f, 0f, intArrayOf(0xFF59616A.toInt(), 0xFF23282D.toInt(), 0xFF8D969E.toInt(), 0xFFD9DEE2.toInt(), 0xFF6B747C.toInt(), 0xFF2B3036.toInt(), 0xFF59616A.toInt()), null)
        glass = LinearGradient(0f, -r, 0f, r, 0xFF10161B.toInt(), 0xFF1B242B.toInt(), Shader.TileMode.CLAMP)
    }

    private fun angle(kmh: Float) = 150f + 240f * kmh / TOP

    override fun onDraw(c: Canvas) {
        val r = min(width, height) / 2f
        c.save()
        c.translate(width / 2f, height / 2f)
        // Soft shadow, metal rim, dark face.
        ink.style = Paint.Style.FILL; ink.shader = null
        if (open == 0) {
        ink.color = Color.argb(60, 0, 0, 0); c.drawCircle(0f, r * 0.02f, r, ink)
        ink.color = Color.BLACK
        ink.shader = rim
        c.drawCircle(0f, 0f, r * 0.985f, ink)
        ink.shader = glass
        c.drawCircle(0f, 0f, r * 0.945f, ink)
        ink.shader = null
        }

        // The part already passed, as a thin coloured line at the edge.
        ink.style = Paint.Style.STROKE; ink.strokeCap = Paint.Cap.BUTT
        box.set(-r * 0.905f, -r * 0.905f, r * 0.905f, r * 0.905f)
        ink.strokeWidth = r * 0.022f
        ink.color = if (open == 0) Color.argb(46, 255, 255, 255) else open and 0x3CFFFFFF; c.drawArc(box, 150f, 240f, false, ink)
        if (known && at > 0.3f) { ink.color = accent; c.drawArc(box, 150f, 240f * at / TOP, false, ink) }

        for (v in 0..TOP step 5) {
            val a = angle(v.toFloat()) * PI / 180
            val main = v % 20 == 0
            val long = if (main) 0.115f else if (v % 10 == 0) 0.075f else 0.045f
            ink.strokeWidth = r * if (main) 0.02f else 0.011f
            ink.color = if (open != 0) (if (main) open else open and 0x8CFFFFFF.toInt()) else if (main) Color.rgb(236, 240, 242) else Color.rgb(132, 144, 153)
            val x = cos(a).toFloat(); val y = sin(a).toFloat()
            c.drawLine(x * r * 0.87f, y * r * 0.87f, x * r * (0.87f - long), y * r * (0.87f - long), ink)
            if (main) { figures.textSize = r * 0.125f; figures.color = if (open != 0) open else Color.rgb(214, 221, 226); c.drawText("$v", x * r * 0.655f, y * r * 0.655f + figures.textSize * 0.36f, figures) }
        }
        if (limit in 1..TOP) {
            c.save(); c.rotate(angle(limit.toFloat()))
            ink.style = Paint.Style.FILL; ink.color = Color.rgb(255, 92, 76)
            needle.reset(); needle.moveTo(r * 0.85f, 0f); needle.lineTo(r * 0.935f, -r * 0.045f); needle.lineTo(r * 0.935f, r * 0.045f); needle.close()
            c.drawPath(needle, ink); c.restore()
        }
        // A short needle that leaves the middle free for the number.
        c.save(); c.rotate(angle(at))
        ink.style = Paint.Style.FILL; ink.color = if (known) accent else Color.rgb(96, 106, 114)
        needle.reset(); needle.moveTo(r * 0.875f, -r * 0.006f); needle.lineTo(r * 0.875f, r * 0.006f); needle.lineTo(r * 0.52f, r * 0.026f); needle.lineTo(r * 0.52f, -r * 0.026f); needle.close()
        c.drawPath(needle, ink)
        c.restore()
        c.restore()
    }

    companion object { const val TOP = 160 }
}

/** How a song feels. It changes the cassette's label and the lights behind it, never the music. */
enum class Mood(val label: String) { CALM("Calm"), ENERGETIC("Energetic") }

/**
 * A music cassette with the song on its label. The reels turn while the music plays. How full each reel is follows
 * the position in the song; without a position both stay half full.
 */
class CassetteView(c: Context, private val accent: Int, private val lite: Boolean, tone: Int = Color.WHITE, small: Boolean = false) : FrameLayout(c) {
    private val shell = picture(c, R.drawable.tape, if (small) 2 else 1)
    private val reel = picture(c, R.drawable.reel, if (small) 2 else 1)
    private val picture = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { if (tone != Color.WHITE) colorFilter = PorterDuffColorFilter(tone, PorterDuff.Mode.MULTIPLY) }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val bright = (Color.red(tone) + Color.green(tone) + Color.blue(tone)) / 765f
    private val window = Path()
    private val paper = Path()
    private val body = Path()
    private val measure = Paint()
    private var paperShade: Shader? = null
    private var sweep: LinearGradient? = null
    private val shift = Matrix()
    private val stripes = Path()
    private val box = RectF()
    private var turnLeft = 0f
    private var turnRight = 0f
    private var share = 0.5f
    private var playing = false
    private var built = 0
    private val big = !small
    /** 0 to 1 while a lamp passes over the cassette, otherwise outside that range. Set by the music screen. */
    var lamp = -1f

    val title = words()
    val artist = words()

    var mood = Mood.CALM
        set(v) { if (field != v) { field = v; invalidate() } }

    private val motion = Motion(this, lite) { dt ->
        // Real tape runs at 4.76 cm a second, so the fuller reel turns more slowly.
        turnLeft = (turnLeft - 4.76f / radius(1 - share) * dt * 57.3f) % 360
        turnRight = (turnRight - 4.76f / radius(share) * dt * 57.3f) % 360
        playing
    }

    init {
        setWillNotDraw(false)
        addView(title); addView(artist)
        // A new song needs its own letter size.
        for (t in listOf(title, artist)) t.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) { t.requestLayout() }
        })
    }

    private fun words() = TextView(context).apply {
        setTextColor(shade(Color.rgb(40, 33, 30)))
        typeface = Type.signBold
        includeFontPadding = false
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun shade(colour: Int) = Color.rgb((Color.red(colour) * bright).toInt(), (Color.green(colour) * bright).toInt(), (Color.blue(colour) * bright).toInt())

    /** The tape on a reel, in centimetres from its middle, when [full] of all the tape is on it. */
    private fun radius(full: Float) = sqrt(HUB * HUB + full * (FULL * FULL - HUB * HUB))

    fun show(playing: Boolean, positionMs: Long?, lengthMs: Long?) {
        val s = if (positionMs != null && lengthMs != null && lengthMs > 0) (positionMs / lengthMs.toFloat()).coerceIn(0f, 1f) else 0.5f
        // In Lite mode the reels stand still, and the tape moves on in small steps.
        if (s != share && (!lite || abs(s - share) > 0.01f)) { share = s; if (lite || !this.playing) invalidate() }
        this.playing = playing
        if (playing && !lite) motion.wake()
    }

    /** For the tests: turns the reels without a clock. */
    fun turn(degrees: Float) { turnLeft = -degrees; turnRight = -degrees; invalidate() }

    private fun x(cm: Float) = (512 + cm * 100) * built / 1024f
    private fun y(cm: Float) = (326 - cm * 100) * built / 1024f

    private fun build() {
        built = width
        val u = width / 1024f * 100
        window.reset(); box.set(x(-3.37f), y(1.48f), x(3.37f), y(-0.92f)); window.addRoundRect(box, 1.19f * u, 1.19f * u, Path.Direction.CW)
        // The paper goes around the frame of the window.
        paper.reset(); paper.fillType = Path.FillType.EVEN_ODD
        box.set(x(-4.42f), y(2.86f), x(4.42f), y(-1.84f)); paper.addRoundRect(box, 0.14f * u, 0.14f * u, Path.Direction.CW)
        box.set(x(-3.52f), y(1.63f), x(3.52f), y(-1.07f)); paper.addRoundRect(box, 1.34f * u, 1.34f * u, Path.Direction.CW)
        paperShade = LinearGradient(0f, y(2.86f), 0f, y(-1.84f), shade(Color.rgb(242, 236, 221)), shade(Color.rgb(226, 217, 198)), Shader.TileMode.CLAMP)
        sweep = LinearGradient(-width * 0.34f, 0f, width * 0.34f, height * 0.35f, intArrayOf(0, Color.rgb(255, 226, 176), 0), null, Shader.TileMode.CLAMP)
        body.reset(); box.set(x(-5.0f), y(3.17f), x(5.0f), y(-3.17f)); body.addRoundRect(box, 0.3f * u, 0.3f * u, Path.Direction.CW)
    }

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        setMeasuredDimension(width, (width * 652f / 1024).roundToInt())
        fun exact(cm: Float) = MeasureSpec.makeMeasureSpec((cm * 100 * width / 1024).roundToInt(), MeasureSpec.EXACTLY)
        fit(title, width, 0.76f, 8.3f); title.measure(exact(8.3f), exact(1.16f))
        fit(artist, width, 0.62f, 5.7f); artist.measure(exact(5.7f), exact(0.74f))
    }

    /** Letters as tall as the label allows. A long title gets smaller, by at most a sixth, and is then cut short. */
    private fun fit(t: TextView, width: Int, cm: Float, room: Float) {
        val want = cm * 100 * width / 1024
        measure.typeface = t.typeface; measure.textSize = want
        val size = want * ((room - 0.3f) * 100 * width / 1024 / measure.measureText(t.text.toString()).coerceAtLeast(1f)).coerceIn(0.84f, 1f)
        if (abs(t.textSize - size) > 0.5f) t.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        build()
        fun at(v: View, cmTop: Float) { val left = (width - v.measuredWidth) / 2; val top = y(cmTop).roundToInt(); v.layout(left, top, left + v.measuredWidth, top + v.measuredHeight) }
        at(title, 2.84f); at(artist, -1.09f)
    }

    override fun onDraw(c: Canvas) {
        if (built == 0) return
        val u = built / 1024f * 100
        // Inside: darkness, the two packs of tape and the hubs.
        c.save()
        c.clipPath(window)
        ink.style = Paint.Style.FILL; ink.shader = null
        c.drawColor(shade(Color.rgb(24, 20, 18)))
        pack(c, -SPREAD, radius(1 - share), u)
        pack(c, SPREAD, radius(share), u)
        hub(c, -SPREAD, turnLeft, u)
        hub(c, SPREAD, turnRight, u)
        // Two reflections in the clear window.
        ink.color = Color.argb((26 * bright).toInt(), 255, 255, 255)
        for ((a, w) in GLASS) {
            stripes.reset(); stripes.moveTo(x(a + 1.2f), y(1.5f)); stripes.lineTo(x(a + 1.2f + w), y(1.5f)); stripes.lineTo(x(a + w), y(-1f)); stripes.lineTo(x(a), y(-1f)); stripes.close()
            c.drawPath(stripes, ink)
        }
        c.restore()
        box.set(0f, 0f, width.toFloat(), height.toFloat())
        c.drawBitmap(shell, null, box, picture)

        // The paper label with its stripes.
        ink.shader = paperShade
        ink.color = Color.BLACK
        c.drawPath(paper, ink)
        ink.shader = null
        c.save()
        c.clipPath(paper)
        ink.color = shade(accent)
        if (mood == Mood.CALM) {
            c.drawRect(x(-4.5f), y(0.62f), x(4.5f), y(0.22f), ink)
            ink.alpha = 110
            c.drawRect(x(-4.5f), y(0.10f), x(4.5f), y(-0.02f), ink)
        } else {
            for (side in SIDES) for (i in 0..3) {
                val a = side * (3.3f + i * 0.36f)
                stripes.reset(); stripes.moveTo(x(a), y(1.66f)); stripes.lineTo(x(a + side * 0.2f), y(1.66f)); stripes.lineTo(x(a + side * 0.95f), y(-1.08f)); stripes.lineTo(x(a + side * 0.75f), y(-1.08f)); stripes.close()
                c.drawPath(stripes, ink)
            }
        }
        c.restore()
        ink.color = shade(Color.rgb(150, 138, 120))
        c.drawRect(x(-4.2f), y(1.72f), x(4.2f), y(1.72f) + max(1f, u * 0.015f), ink)

        if (big && lamp > 0f && lamp < 1f) {
            shift.setTranslate((lamp * 2.2f - 0.6f) * width, 0f)
            sweep?.setLocalMatrix(shift)
            glow.shader = sweep
            glow.alpha = (78 * sin(lamp * PI)).toInt()
            c.drawPath(body, glow)
        }
    }

    private fun pack(c: Canvas, at: Float, r: Float, u: Float) {
        ink.style = Paint.Style.FILL
        ink.color = shade(Color.rgb(58, 40, 32)); c.drawCircle(x(at), y(MID), r * u, ink)
        ink.style = Paint.Style.STROKE; ink.strokeWidth = max(1f, u * 0.012f)
        ink.color = shade(Color.rgb(78, 56, 45))
        var k = HUB + 0.12f
        while (k < r) { c.drawCircle(x(at), y(MID), k * u, ink); k += 0.17f }
        ink.color = shade(Color.rgb(104, 78, 64)); c.drawCircle(x(at), y(MID), r * u, ink)
        ink.style = Paint.Style.FILL
    }

    private fun hub(c: Canvas, at: Float, turn: Float, u: Float) {
        c.save()
        c.translate(x(at), y(MID))
        ink.color = shade(Color.rgb(10, 9, 9)); c.drawCircle(0f, 0f, u * 0.6f, ink)
        c.rotate(turn)
        box.set(-1.2f * u, -1.2f * u, 1.2f * u, 1.2f * u)
        c.drawBitmap(reel, null, box, picture)
        c.restore()
    }

    companion object {
        private const val HUB = 1.06f
        private const val FULL = 2.46f
        /** The reels' distance from the middle of the cassette, and their height above it. */
        private const val SPREAD = 2.125f
        private const val MID = 0.28f
        private val SIDES = floatArrayOf(-1f, 1f)
        private val GLASS = listOf(-2.1f to 0.55f, -1.2f to 0.18f)
    }
}
