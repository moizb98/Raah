package app.raah.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// How directions look: the arrow of a turn, the middle of the capsule, and the banner on the full map.

val WAY = Color.rgb(79, 168, 255)

/** What to write below the distance: the road after the turn, or the turn itself where the road has no name. */
fun Step.title(): String = when (turn) {
    Turn.ROUNDABOUT -> (Step.ORDER.getOrElse(exit - 1) { "${exit}th" } + " exit").let { if (onto == null) it else "$it, $onto" }
    else -> onto ?: words
}

fun Step.then() = "Then ${words.replaceFirstChar { it.lowercase() }}".replace("then you have arrived", "then you arrive", true) + (onto?.let { ", $it" } ?: "")

/** Draws the sign of a turn around the middle ([x], [y]), [size] points high. */
class TurnSign {
    private val way = Path()

    fun draw(c: Canvas, pen: Pen, s: Step, x: Float, y: Float, size: Float) {
        c.save(); c.translate(x, y); c.scale(size / 26, size / 26)
        val side = if (s.turn in LEFTS) -1 else 1
        when (s.turn) {
            Turn.ARRIVE -> {
                way.reset(); way.moveTo(0f, 12f); way.cubicTo(-3f, 6f, -8f, 2f, -8f, -4f); way.cubicTo(-8f, -15f, 8f, -15f, 8f, -4f); way.cubicTo(8f, 2f, 3f, 6f, 0f, 12f); way.close()
                c.drawPath(way, pen.fill(WAY)); c.drawCircle(0f, -4f, 3.2f, pen.fill(Color.WHITE))
            }
            Turn.UTURN -> {
                // Traffic keeps to the left here, so a U-turn goes round to the right.
                way.reset(); way.moveTo(-6f, 11f); way.lineTo(-6f, -3f); way.cubicTo(-6f, -13f, 7f, -13f, 7f, -3f); way.lineTo(7f, 2f)
                c.drawPath(way, pen.line(WAY, 3.9f)); head(c, pen, 7f, 1f, 180f)
            }
            Turn.ROUNDABOUT -> {
                val a = s.angle.toFloat().coerceIn(-150f, 170f)
                c.drawCircle(0f, 0f, 5.6f, pen.line(Color.argb(90, 160, 190, 225), 3f))
                // In from below, and clockwise round to the exit.
                c.drawLine(0f, 12f, 0f, 5.6f, pen.line(WAY, 3.6f))
                c.drawArc(RING, 90f, 180f + a, false, pen.line(WAY, 3.6f))
                val dx = sin(a * PI / 180).toFloat(); val dy = -cos(a * PI / 180).toFloat()
                c.drawLine(dx * 5.6f, dy * 5.6f, dx * 8f, dy * 8f, pen.line(WAY, 3.6f)); head(c, pen, dx * 7.2f, dy * 7.2f, a)
            }
            else -> {
                val a = side * when (s.turn) {
                    Turn.LEFT, Turn.RIGHT -> if (kotlin.math.abs(s.angle) > 120) 130f else 90f
                    Turn.BEAR_LEFT, Turn.BEAR_RIGHT -> 45f
                    else -> 32f
                }
                val dx = sin(a * PI / 180).toFloat(); val dy = -cos(a * PI / 180).toFloat()
                c.translate(-dx * 4.5f, 0f)
                // Where the road forks, the other way is there too, but dim.
                if (s.turn !in PLAIN) c.drawLine(0f, 2f, 0f, -10f, pen.line(Color.argb(90, 160, 190, 225), 3.9f))
                way.reset(); way.moveTo(0f, 11f); way.lineTo(0f, 2f); way.quadTo(0f, -2f, dx * 4, dy * 4 - 2); way.lineTo(dx * 8, dy * 8 - 2)
                c.drawPath(way, pen.line(WAY, 3.9f)); head(c, pen, dx * 7, dy * 7 - 2, a)
            }
        }
        c.restore()
    }

    private fun head(c: Canvas, pen: Pen, x: Float, y: Float, turn: Float) {
        c.save(); c.translate(x, y); c.rotate(turn)
        way.reset(); way.moveTo(0f, -7.5f); way.lineTo(6.4f, 0.5f); way.lineTo(-6.4f, 0.5f); way.close()
        c.drawPath(way, pen.fill(WAY)); c.restore()
    }

    private companion object {
        val RING = RectF(-5.6f, -5.6f, 5.6f, 5.6f)
        val LEFTS = setOf(Turn.LEFT, Turn.BEAR_LEFT, Turn.KEEP_LEFT, Turn.EXIT_LEFT)
        val PLAIN = setOf(Turn.LEFT, Turn.RIGHT, Turn.BEAR_LEFT, Turn.BEAR_RIGHT)
    }
}

/** What is on the screen about the way, in a form that can be compared, so that nothing is drawn twice. */
data class TurnNow(val step: Step?, val distance: String, val title: String, val foot: String, val then: String, val note: String) {
    companion object {
        fun read(c: Context): TurnNow {
            val a = Guide.ahead()
            val note = Guide.note(c)
            val name = Guide.goal?.name ?: ""
            if (a == null || note.isNotEmpty()) return TurnNow(null, "", name, a?.let { "${timeLeft(it.seconds)} · ${turnDistance(it.left)}" } ?: "", "", note)
            return TurnNow(a.step, turnDistance(a.metres), if (a.step.turn == Turn.ARRIVE) name else a.step.title(), "${timeLeft(a.seconds)} · ${turnDistance(a.left)}", a.then?.then() ?: "", "")
        }
    }
}

/** The middle of the capsule while Raah leads the way. */
class TurnPanel(deck: Deck) : Gauge(deck, MIDDLE_WIDE, MIDDLE_HIGH) {
    private var v = TurnNow.read(deck.a)
    private val sign = TurnSign()
    override fun read(): Any = TurnNow.read(deck.a)
    override fun changed() { v = TurnNow.read(deck.a); invalidate() }

    override fun live(c: Canvas) {
        val step = v.step
        if (step == null) {
            val words = SpeedGauge.lines(v.note)
            words.forEachIndexed { i, t -> pen.text(c, t, 0f, -30f + i * 38, 32f, Color.WHITE, Type.glassBold, room = 300f) }
            pen.text(c, v.title, 0f, 62f, 24f, Pen.SOFT, room = 300f)
            if (v.foot.isNotEmpty()) pen.text(c, v.foot, 0f, 109f, 23f, Color.rgb(213, 226, 245), Type.glassBold)
            return
        }
        sign.draw(c, pen, step, 0f, -128f, 106f)
        pen.text(c, v.distance, 0f, -1f, 76f, Color.WHITE, Type.glassBold, room = 310f)
        pen.text(c, v.title, 0f, 43f, 30f, Color.WHITE, room = 310f)
        c.drawLine(-120f, 71f, 120f, 71f, pen.line(Color.argb(36, 255, 255, 255), 1.5f))
        pen.text(c, v.foot, 0f, 109f, 23f, Color.rgb(213, 226, 245), Type.glassBold)
        if (v.then.isNotEmpty()) pen.text(c, v.then, 0f, 143f, 20f, Pen.SOFT, room = 310f)
    }

    override fun tap(x: Float, y: Float) = deck.act.map()
    override fun says() = Guide.says(deck.a) + " Opens the full map."
}

/** The next turn on a dark plate: on the wide map of the home screen, and on the full map. 262 x 112 points. */
class TurnPlate {
    private val pen = Pen()
    private val sign = TurnSign()
    private val box = RectF(0f, 0f, WIDE, HIGH)

    fun draw(c: Canvas, v: TurnNow) {
        c.drawRoundRect(box, 26f, 26f, pen.fill(Color.argb(237, 5, 8, 13)))
        val step = v.step
        if (step == null) {
            pen.text(c, v.note, WIDE / 2, 50f, 22f, Color.WHITE, Type.glassBold, room = 236f)
            pen.text(c, v.title, WIDE / 2, 82f, 19f, Pen.SOFT, room = 236f)
            return
        }
        sign.draw(c, pen, step, 48f, 56f, 66f)
        pen.text(c, v.distance, 94f, 52f, 42f, Color.WHITE, Type.glassBold, android.graphics.Paint.Align.LEFT, 156f)
        pen.text(c, v.title, 94f, 86f, 23f, Color.rgb(213, 226, 245), align = android.graphics.Paint.Align.LEFT, room = 156f)
    }

    companion object { const val WIDE = 262f; const val HIGH = 112f }
}

/** The plate as a view of its own, for the full map. */
class TurnBanner(c: Context) : View(c) {
    private val plate = TurnPlate()
    private var v = TurnNow.read(c)
    fun refresh() { val n = TurnNow.read(context); if (n != v) { v = n; contentDescription = Guide.says(context); invalidate() } }
    override fun onDraw(c: Canvas) { c.scale(width / TurnPlate.WIDE, height / TurnPlate.HIGH); plate.draw(c, v) }
}

/** "End" needs a second tap, because nobody can go looking for the place again while driving. */
class EndTaps(private val changed: () -> Unit) {
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val forget = Runnable { armed = false; changed() }
    var armed = false; private set
    val label get() = if (armed) "Tap again" else "End"
    fun tap(c: Context) {
        main.removeCallbacks(forget)
        if (armed) { armed = false; Guide.end(c) } else { armed = true; main.postDelayed(forget, 4000) }
        changed()
    }
}
