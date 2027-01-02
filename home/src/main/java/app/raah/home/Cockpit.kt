package app.raah.home

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// The home screen: a glass capsule set in metal, in three parts that each show a widget, above a row of keys.
// Everything is placed on a drawing of 1280 x 720 points. The metal and glass are pictures made with Blender
// (tools/look/cockpit). They are painted once into one finished picture, and only what changes is drawn again.

/** What a part of the capsule can show. [key] is saved, so it must not change. */
enum class Widget(val key: String, val label: String, val round: Boolean) {
    SPEED("speed", "Speed", true), MAP("map", "Map", true), COMPASS("compass", "Compass", true), FUEL("fuel", "Fuel", true),
    SUN("sun", "Sun", true), SERVICE("service", "Service", true), MUSIC("music", "Music", true),
    SONG("song", "Clock and song", false), GRAPH("graph", "This drive", false), SUNPATH("sunpath", "Sun path", false), WIDE("wide", "Wide map", false),
    /** Only while Raah leads the way. It comes and goes by itself, and is never saved. */
    TURN("turn", "Next turn", false);

    companion object {
        /** The next widget for [part] in the direction [step], leaving out the one that the other round part shows. */
        fun next(now: Widget, step: Int, other: Widget?): Widget {
            val all = values().filter { it.round == now.round && (it == now || it != other) && (it != TURN || Guide.active) }
            return all[(all.indexOf(now) + step).mod(all.size)]
        }
    }
}

enum class Part(val key: String, val round: Boolean, val first: Widget) {
    LEFT("left", true, Widget.SPEED), MIDDLE("middle", false, Widget.SONG), RIGHT("right", true, Widget.MUSIC)
}

/** Something a part can show: it reads its own values, and says them in words for Android's screen reader and the tests. */
interface Piece {
    /** Called once a second. Draws again only if something changed. */
    fun refresh()
    fun says(): String
    /** [x] and [y] in points from the middle of the widget. Returns false where nothing can be tapped. */
    fun tap(x: Float, y: Float)
    /** True if a finger that lands here turns something, instead of changing the widget. [turn] then follows it. */
    fun holds(x: Float, y: Float) = false
    fun turn(x: Float, y: Float, lastX: Float, lastY: Float) = Unit
}

/** What the widgets need from the home screen. */
class Deck(val a: Activity, val accent: Int, val lite: Boolean, val act: Actions) {
    interface Actions {
        fun sport(); fun drives(page: Int); fun directions(); fun map(); fun music(); fun playPause()
        /** The owner's last wish, shown until the unit confirms it. */
        fun playing(): Boolean
        fun swipe(part: Part, step: Int); fun choose(part: Part)
    }
}

/** Places its children on the drawing, and keeps capsule and keys in sight when the unit's own bars take some height. */
class Stage(c: Context) : ViewGroup(c) {
    class Spot(var l: Float, var t: Float, var r: Float, var b: Float) : LayoutParams(MATCH_PARENT, MATCH_PARENT)

    fun put(v: View, l: Int, t: Int, r: Int, b: Int) = addView(v, Spot(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat()))
    fun fill(v: View) = addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h))
        val f = Fit(measuredWidth, measuredHeight)
        for (i in 0 until childCount) {
            val p = getChildAt(i).layoutParams as? Spot
            fun exact(x: Float) = MeasureSpec.makeMeasureSpec(x.roundToInt(), MeasureSpec.EXACTLY)
            if (p == null) getChildAt(i).measure(exact(measuredWidth.toFloat()), exact(measuredHeight.toFloat())) else getChildAt(i).measure(exact((p.r - p.l) * f.s), exact((p.b - p.t) * f.s))
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val f = Fit(width, height)
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            val p = v.layoutParams as? Spot
            val x = if (p == null) 0 else (f.x + p.l * f.s).roundToInt(); val y = if (p == null) 0 else (f.y + p.t * f.s).roundToInt()
            v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
        }
    }

    /** How the drawing lies on the screen: its size and its top left corner. */
    class Fit(w: Int, h: Int) {
        val s = min(w / WIDE, h / (BOTTOM - TOP))
        val x = (w - WIDE * s) / 2
        val y = h / 2f - (TOP + BOTTOM) / 2 * s
    }

    companion object {
        const val WIDE = 1280f
        /** The part of the drawing that must stay in sight: from just above the capsule to just below the keys. */
        const val TOP = 46f
        const val BOTTOM = 696f
    }
}

/** The finished picture of metal and glass, and the light around the capsule that grows with the speed. */
@SuppressLint("ViewConstructor")
class CockpitView(c: Context, private val accent: Int, private val keys: List<Int>, private val lite: Boolean) : View(c) {
    private var ground: Bitmap? = null
    private var light: Bitmap? = null
    private var lightTop = 0
    private var fit = Stage.Fit(1, 1)
    private var target = 0f
    private var at = 0f
    private var drawnAt = 0f
    private var sweep = -1f
    private val box = RectF()
    private val spark = Paint(Paint.FILTER_BITMAP_FLAG)
    private val sparkle by lazy {
        Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).also {
            Canvas(it).drawCircle(32f, 32f, 32f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(32f, 32f, 32f, intArrayOf(Color.WHITE, accent and 0xA0FFFFFF.toInt(), accent and 0x00FFFFFF), floatArrayOf(0f, 0.3f, 1f), Shader.TileMode.CLAMP) })
        }
    }
    private val motion = Motion(this, lite, ::step) { dt ->
        if (sweep >= 0) { sweep += dt / 1.5f; if (sweep >= 1) sweep = -1f }
        val goal = if (sweep >= 0) max(target, sin(sweep * PI).toFloat()) else target
        at += (goal - at) * min(1f, dt * if (sweep >= 0) 14f else 4f)
        if (abs(goal - at) < 0.002f && sweep < 0) at = goal
        at != goal || sweep >= 0
    }

    /** [kmh] is null while the speed is not known: the light then goes out. */
    fun show(kmh: Int?) {
        val t = ((kmh ?: 0) / FULL).coerceIn(0f, 1f)
        if (t == target && at == t) return
        target = t
        motion.wake()
        if (!Moving.allowed) { at = t; invalidate() }
    }

    /** Once around after the start, like the needles in many cars. */
    fun greet() { sweep = 0f; motion.wake() }

    /** Only the strips at the two ends of the light change, so only they are drawn again. */
    private fun step() {
        if (abs(at - drawnAt) * LENGTH < 2 && at != target) return
        val a = min(at, drawnAt) * LENGTH; val b = max(at, drawnAt) * LENGTH
        var l = 640f; var t = 720f; var r = 0f; var d = a
        var high = 0f
        while (true) {
            val (x, y) = along(d)
            l = min(l, x); r = max(r, x); t = min(t, y); high = max(high, y)
            if (d >= b) break
            d = min(b, d + 20)
        }
        drawnAt = at
        strip(l - 46, t - 46, r + 46, high + 46); strip(1280 - r - 46, t - 46, 1280 - l + 46, high + 46)
    }

    @Suppress("DEPRECATION")
    private fun strip(l: Float, t: Float, r: Float, b: Float) =
        invalidate((fit.x + l * fit.s).toInt(), (fit.y + t * fit.s).toInt(), (fit.x + r * fit.s).toInt() + 1, (fit.y + b * fit.s).toInt() + 1)

    /** The point [d] along the left half of the edge, which starts at the bottom in the middle. */
    private fun along(d: Float): Pair<Float, Float> = when {
        d < FLAT -> 640 - d to MID + ROUND
        d < FLAT + CAP -> ((d - FLAT) / ROUND).let { a -> 640 - FLAT - ROUND * sin(a) to MID + ROUND * cos(a) }
        else -> 640 - FLAT + (d - FLAT - CAP) to MID - ROUND
    }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) { ground = null; light = null }

    private fun paintGround() {
        fit = Stage.Fit(width, height)
        val m = Matrix().apply { setScale(fit.s, fit.s); postTranslate(fit.x, fit.y) }
        val b = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.FILTER_BITMAP_FLAG)
        // Where the unit's screen is wider or taller than the drawing, its edge is carried on.
        p.shader = BitmapShader(picture(context, R.drawable.cockpit), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(m) }
        c.drawPaint(p)
        if (keys.size != 6) {
            p.shader = BitmapShader(picture(context, if (keys.size == 4) R.drawable.cockpit_keys4 else R.drawable.cockpit_keys8), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                .apply { setLocalMatrix(Matrix().apply { setTranslate(0f, STRIP); postConcat(m) }) }
            c.drawRect(0f, fit.y + STRIP * fit.s, width.toFloat(), height.toFloat(), p)
        }
        p.shader = null
        c.concat(m)
        // The light inside each key, in its own colour.
        keys.forEachIndexed { i, colour ->
            val r = keyBox(i, keys.size)
            c.save(); c.translate(r.centerX(), r.centerY() - 10); c.scale(min(1f, r.width() / 190), 0.6f)
            c.drawCircle(0f, 0f, 86f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(0f, 0f, 86f, colour and 0x5CFFFFFF, colour and 0x00FFFFFF, Shader.TileMode.CLAMP) })
            c.restore()
        }
        b.setHasAlpha(false)
        ground = b
    }

    private fun paintLight() {
        lightTop = (fit.y + (MID - ROUND - 50) * fit.s).toInt()
        val b = Bitmap.createBitmap(width.coerceAtLeast(1), ((ROUND * 2 + 100) * fit.s).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.translate(fit.x, fit.y - lightTop); c.scale(fit.s, fit.s)
        box.set(640 - FLAT - ROUND, MID - ROUND, 640 + FLAT + ROUND, MID + ROUND)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        for ((w, a, blur) in listOf(Triple(26f, 77, 24f), Triple(9f, 204, 7f))) { p.strokeWidth = w; p.color = accent; p.alpha = a; p.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL); c.drawRoundRect(box, ROUND, ROUND, p) }
        p.maskFilter = null; p.strokeWidth = 3.2f; p.color = mix(accent, Color.WHITE, 0.85f); c.drawRoundRect(box, ROUND, ROUND, p)
        light = b
    }

    override fun onDraw(c: Canvas) {
        if (ground == null) paintGround()
        c.drawBitmap(ground!!, 0f, 0f, null)
        val d = at * LENGTH
        if (d < 4) return
        if (light == null) paintLight()
        // The light is one finished picture of the whole edge, uncovered as far as it has grown. Its end fades out.
        uncover(c, 0f, if (at >= 0.999f) LENGTH else d - FADE * 5, 255)
        if (at < 0.999f) for (i in 0..4) uncover(c, d - FADE * (5 - i), d - FADE * (4 - i), 230 - i * 50)
        if (at < 0.999f) {
            val (x, y) = along(d)
            for (px in floatArrayOf(x, 1280 - x)) { val cx = fit.x + px * fit.s; val cy = fit.y + y * fit.s; val r = 22 * fit.s; box.set(cx - r, cy - r, cx + r, cy + r); c.drawBitmap(sparkle, null, box, spark) }
        }
    }

    /** The stretch of the edge from [a] to [b]: upright pieces at the bottom and the top, level ones at the side. */
    private fun uncover(c: Canvas, a: Float, b: Float, alpha: Int) {
        if (b <= 0 || b <= a) return
        veil.alpha = alpha
        val one = FLAT + CAP / 4; val two = FLAT + CAP * 3 / 4
        fun both(l: Float, t: Float, r: Float, b: Float) { bit(c, l, t, r, b); bit(c, 1280 - r, t, 1280 - l, b) }
        val corner = along(one).first
        if (a < one) both(along(min(b, one)).first, MID, along(max(a, 0f)).first, 560f)
        if (b > one && a < two) both(0f, along(min(b, two)).second, corner, if (a <= one) 560f else along(a).second)
        if (b > two) both(if (a <= two) 0f else along(a).first, 0f, along(b).first, if (a <= two) along(two).second else MID)
        if (b > two && a <= two) both(corner, along(two).second, along(b).first, MID)
    }

    private val veil = Paint(Paint.FILTER_BITMAP_FLAG)
    private val from = android.graphics.Rect()
    private fun bit(c: Canvas, l: Float, t: Float, r: Float, b: Float) {
        val pic = light ?: return
        from.set((fit.x + l * fit.s).roundToInt().coerceIn(0, width), (fit.y + t * fit.s).roundToInt().coerceIn(lightTop, lightTop + pic.height), (fit.x + r * fit.s).roundToInt().coerceIn(0, width), (fit.y + b * fit.s).roundToInt().coerceIn(lightTop, lightTop + pic.height))
        // The outermost pieces reach the edge of the screen.
        if (l <= 0) from.left = 0
        if (r >= 1280) from.right = width
        if (from.isEmpty) return
        box.set(from)
        from.offset(0, -lightTop)
        c.drawBitmap(pic, from, box, veil)
    }

    companion object {
        /** The speed at which the light meets at the top. */
        const val FULL = 120f
        private const val MID = 292f
        private const val ROUND = 213f
        private const val FLAT = 380f
        private const val CAP = (PI * 213).toFloat()
        private const val LENGTH = FLAT + CAP + FLAT
        private const val STRIP = 552f
        private const val FADE = 9f

        fun mix(a: Int, b: Int, t: Float) = Color.rgb((Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(), (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(), (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt())

        /** Where the key [i] of [n] lies on the drawing. The renders use the same numbers. */
        fun keyBox(i: Int, n: Int): RectF {
            val (step, wide) = when (n) { 4 -> 300.67f to 286f; 8 -> 149.7f to 140f; else -> 200.4f to 186f }
            return RectF(46 + i * step, 574f, 46 + i * step + wide, 690f)
        }
    }
}

/** One part of the capsule. It holds a widget, and turns taps, swipes and holding into actions. */
@SuppressLint("ViewConstructor")
class Bay(private val deck: Deck, val part: Part) : ViewGroup(deck.a) {
    private var now: View? = null
    private var old: View? = null
    private var share = 1f
    private var way = 1
    private var run: android.animation.ValueAnimator? = null
    private val edge = Path()
    val piece get() = now as Piece
    var widget = Widget.SPEED; private set

    /** [step] is the side the new widget comes from, or 0 to show it at once. */
    fun show(w: Widget, v: View, step: Int = 0) {
        run?.cancel()
        old?.let(::removeView); old = now
        widget = w; now = v; way = step
        addView(v)
        if (step == 0 || !Moving.allowed) { old?.let(::removeView); old = null; share = 1f; return }
        share = 0f
        run = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 280
            interpolator = android.view.animation.DecelerateInterpolator(1.8f)
            addUpdateListener { share = it.animatedValue as Float; slide() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { share = 1f; slide(); old?.let(::removeView); old = null }
            })
            start()
        }
    }

    private fun slide() {
        now?.translationX = (1 - share) * way * width
        old?.translationX = -share * way * width
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h))
        for (i in 0 until childCount) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { for (i in 0 until childCount) getChildAt(i).layout(0, 0, width, height) }

    override fun dispatchDraw(c: Canvas) {
        if (old == null) return super.dispatchDraw(c)
        // Only while sliding: the widgets pass behind the metal ring.
        c.save()
        if (part.round) { edge.reset(); edge.addCircle(width / 2f, height / 2f, width / 2f * 0.95f, Path.Direction.CW); c.clipPath(edge) } else c.clipRect(0, 0, width, height)
        super.dispatchDraw(c)
        c.restore()
    }

    private var pulled = 0f
    private var turning = false
    private val touch = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean { pulled = 0f; turning = piece.holds(px(e.x), py(e.y)); return true }
        override fun onSingleTapUp(e: MotionEvent): Boolean { press(e.x, e.y); return true }
        override fun onLongPress(e: MotionEvent) { if (abs(pulled) < 1 && !turning) { performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); deck.act.choose(part) } }
        override fun onScroll(first: MotionEvent?, e: MotionEvent, dx: Float, dy: Float): Boolean {
            if (turning) { piece.turn(px(e.x), py(e.y), px(e.x + dx), py(e.y + dy)); return true }
            if (pulled.isNaN()) return true
            pulled += dx
            // One change for each swipe, however long it is.
            if (abs(pulled) > 56 * resources.displayMetrics.density) { val s = if (pulled > 0) 1 else -1; pulled = Float.NaN; deck.act.swipe(part, s) }
            return true
        }
    })

    /** From pixels to points, seen from the middle of the widget. */
    private val s get() = Stage.Fit((parent as View).width, (parent as View).height).s
    private fun px(x: Float) = (x - width / 2f) / s
    private fun py(y: Float) = (y - height / 2f) / s

    private fun press(x: Float, y: Float) {
        playSoundEffect(android.view.SoundEffectConstants.CLICK)
        piece.tap(px(x), py(y))
    }

    init { isClickable = true; isFocusable = true }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean { touch.onTouchEvent(e); return true }
    override fun performClick(): Boolean { piece.tap(0f, 0f); return true }
    /** In words, worked out only when something asks, such as a screen reader. */
    fun says() = if (now == null) "" else piece.says()
    override fun onInitializeAccessibilityNodeInfo(info: android.view.accessibility.AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(info); info.contentDescription = says() }
    override fun onInterceptTouchEvent(e: MotionEvent) = true
}

/** All widgets for one part, small and with their real values, in the capsule itself. A tap chooses one. */
@SuppressLint("ViewConstructor")
class Gallery(private val deck: Deck, part: Part, now: Widget, other: Widget?, make: (Widget) -> View, private val pick: (Widget?) -> Unit) : ViewGroup(deck.a) {
    private val all = Widget.values().filter { it.round == part.round && it != Widget.TURN }
    private val minis = all.map { w ->
        object : ViewGroup(deck.a) {
            val wide = w == Widget.WIDE
            val inner = make(w).also { addView(it) }
            override fun onMeasure(w: Int, h: Int) { setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h)); inner.measure(w, MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(w).let { if (part.round) it else if (wide) (it * 408 / GlassMap.WIDE).roundToInt() else (it * 410 / 324f).roundToInt() }, MeasureSpec.EXACTLY)) }
            override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = (if (wide) (height * 0.44f).toInt() - inner.measuredHeight / 2 else 0).let { y -> inner.layout(0, y, inner.measuredWidth, y + inner.measuredHeight) }
            override fun onInterceptTouchEvent(e: MotionEvent) = true
        }.apply {
            isClickable = true
            contentDescription = w.label + if (w == other) ", already on the other side" else ""
            alpha = if (w == other) 0.35f else 1f
            setOnClickListener { if (w != other) pick(w) }
        }
    }
    private val back = Path()
    private val pen = Pen()
    private val box = RectF()
    private val chosen = all.indexOf(now)
    private val round = part.round
    private val close = Runnable { pick(null) }

    init {
        setWillNotDraw(false)
        minis.forEach(::addView)
        contentDescription = "Choose a widget. Tap beside them to close."
        isClickable = true
        setOnClickListener { pick(null) }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (Moving.allowed) postDelayed(close, 15_000) }
    override fun onDetachedFromWindow() { removeCallbacks(close); super.onDetachedFromWindow() }

    /** The middle of the tile [i], on a field of 1160 x 400 points. */
    private fun at(i: Int) = 580 + (i - (all.size - 1) / 2f) * if (round) 144f else 232f
    private val s get() = width / 1160f

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h))
        val wide = (measuredWidth / 1160f * if (round) 140 else 200).roundToInt()
        val high = (measuredHeight / 400f * if (round) 190 else 290).roundToInt()
        minis.forEach { it.measure(MeasureSpec.makeMeasureSpec(wide, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(high, MeasureSpec.EXACTLY)) }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = minis.forEachIndexed { i, v ->
        val x = (at(i) * s - v.measuredWidth / 2).roundToInt(); val y = ((if (round) 106 else 42) * s).roundToInt()
        v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
    }

    override fun onDraw(c: Canvas) {
        c.save(); c.scale(s, s)
        back.reset(); box.set(0f, 0f, 1160f, 400f); back.addRoundRect(box, 200f, 200f, Path.Direction.CW)
        c.drawPath(back, pen.fill(Color.rgb(5, 8, 13)))
        all.forEachIndexed { i, w ->
            val x = at(i); val on = i == chosen
            val line = pen.line(if (on) deck.accent else Color.rgb(44, 56, 71), if (on) 3f else 1.5f)
            if (round) c.drawCircle(x, 176f, 71f, line) else { box.set(x - 104, 38f, x + 104, 300f); c.drawRoundRect(box, 18f, 18f, line) }
            pen.text(c, w.label, x, if (round) 282f else 334f, 21f, Color.WHITE)
        }
        pen.text(c, if (round) "Choose a widget for this side" else "Choose a widget for the middle", 580f, if (round) 62f else 374f, 21f, Pen.SOFT)
        c.restore()
    }
}
