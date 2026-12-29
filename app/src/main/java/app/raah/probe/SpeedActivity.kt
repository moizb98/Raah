package app.raah.probe

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import android.view.Choreographer
import android.view.View
import android.view.WindowManager
import kotlin.math.cos
import kotlin.math.sin

/** Test 8: ten seconds of a simple 2D car, measuring every frame. Tap to stop early. */
class SpeedActivity : Activity(), Choreographer.FrameCallback {
    private lateinit var view: CarView
    private val times = ArrayList<Long>(1500)
    private var startNs = 0L
    private var running = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        view = CarView(this)
        view.setOnClickListener { finish() }
        setContentView(view)
    }

    override fun onResume() {
        super.onResume()
        times.clear()
        startNs = 0
        running = true
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onPause() {
        running = false
        Choreographer.getInstance().removeFrameCallback(this)
        super.onPause()
    }

    override fun doFrame(now: Long) {
        if (!running) return
        if (startNs == 0L) startNs = now
        val t = (now - startNs) / 1e9
        // The first half second includes opening the screen, so it is not counted.
        if (t > 0.5) times.add(now)
        if (t >= 10.5) {
            running = false
            @Suppress("DEPRECATION")
            val hz = DeviceProbe.display(this).refreshRate.toDouble()
            val r = frameStats(times, hz)
            val text = if (r == null) "Could not be measured" else r.describe() + " (screen runs at ${f1(hz)} Hz)"
            Store.put(this, "speed.result", text)
            Store.log(this, "SPEED", text)
            finish()
            return
        }
        view.seconds = t.toFloat()
        view.invalidate()
        Choreographer.getInstance().postFrameCallback(this)
    }
}

/** An original, generic small hatchback drawn from simple shapes. Units: the car is 400 wide. */
class CarView(context: Context) : View(context) {
    var seconds = 0f

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val beam = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(398f, 0f, 640f, 0f, Color.argb(150, 255, 236, 180), Color.TRANSPARENT, Shader.TileMode.CLAMP)
    }
    private val body = Path().apply {
        moveTo(8f, 112f)
        cubicTo(2f, 84f, 10f, 62f, 30f, 56f)
        cubicTo(52f, 20f, 84f, 4f, 132f, 2f)
        cubicTo(196f, 0f, 228f, 14f, 272f, 52f)
        cubicTo(330f, 56f, 380f, 64f, 394f, 86f)
        quadTo(402f, 100f, 396f, 116f)
        lineTo(12f, 118f)
        close()
    }
    private val glass = Path().apply {
        moveTo(58f, 52f)
        cubicTo(74f, 26f, 98f, 16f, 134f, 15f)
        cubicTo(188f, 14f, 214f, 26f, 246f, 53f)
        close()
    }
    private val lightCone = Path().apply {
        moveTo(392f, 84f)
        lineTo(640f, 60f)
        lineTo(640f, 146f)
        lineTo(392f, 98f)
        close()
    }
    private val lamp = RectF(372f, 74f, 394f, 86f)
    private val tail = RectF(9f, 68f, 24f, 90f)

    override fun onDraw(c: Canvas) {
        c.drawColor(Color.rgb(8, 12, 17))
        val k = width / 760f
        c.save()
        c.translate(width * 0.13f, height * 0.5f - 70f * k)
        c.scale(k, k)

        // Road, with dashes moving towards the back of the car
        fill.color = Color.rgb(26, 32, 38)
        c.drawRect(-200f, 142f, 760f, 200f, fill)
        fill.color = Color.rgb(196, 204, 210)
        val shift = (seconds * 420f) % 110f
        for (i in -2..8) c.drawRect(i * 110f - shift, 166f, i * 110f - shift + 60f, 172f, fill)

        c.save()
        c.translate(0f, sin(seconds * 9f) * 1.2f)
        c.drawPath(lightCone, beam)
        fill.color = Color.rgb(31, 122, 140)
        c.drawPath(body, fill)
        fill.color = Color.rgb(16, 26, 34)
        c.drawPath(glass, fill)
        line.color = Color.rgb(31, 122, 140)
        line.strokeWidth = 8f
        c.drawLine(152f, 12f, 156f, 54f, line)
        line.color = Color.rgb(18, 80, 94)
        line.strokeWidth = 2.5f
        c.drawLine(156f, 56f, 160f, 112f, line)
        c.drawLine(172f, 70f, 192f, 70f, line)
        fill.color = Color.rgb(255, 240, 200)
        c.drawRoundRect(lamp, 5f, 5f, fill)
        fill.color = Color.rgb(214, 48, 48)
        c.drawRoundRect(tail, 4f, 4f, fill)
        c.restore()

        wheel(c, 88f)
        wheel(c, 316f)
        c.restore()
    }

    private fun wheel(c: Canvas, x: Float) {
        fill.color = Color.rgb(10, 10, 12)
        c.drawCircle(x, 114f, 33f, fill)
        fill.color = Color.rgb(168, 178, 186)
        c.drawCircle(x, 114f, 20f, fill)
        line.color = Color.rgb(40, 46, 52)
        line.strokeWidth = 4f
        for (i in 0 until 5) {
            val a = seconds * 13f + i * 1.2566f
            c.drawLine(x, 114f, x + cos(a) * 18f, 114f + sin(a) * 18f, line)
        }
    }
}
