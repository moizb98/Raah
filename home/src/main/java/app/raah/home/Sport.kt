package app.raah.home

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.location.Location
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * Times a run from standing still to 60, 80 and 100 km/h from GPS readings. GPS gives a speed only about once a
 * second, so the moments of moving off and of passing each speed are worked out between two readings.
 */
class RunTimer {
    enum class Phase { MOVING, READY, RUNNING, DONE, LOST }

    var phase = Phase.MOVING; private set
    /** When the car moved off. A first estimate, improved by the second reading of the run. */
    var startMs = 0.0; private set
    /** Milliseconds for each target of this run, or of the last one while standing. */
    val times = LinkedHashMap<Int, Long>()
    /** Usual time between readings, or null when not known yet. */
    var gapMs: Double? = null; private set

    private var lastV = 0.0
    private var lastT = -1L
    private var firstV = 0.0
    private var firstT = -1L
    private var stillT = 0L
    private var peak = 0.0

    /** Takes one reading and returns the targets that were reached with it. */
    fun reading(speedMs: Double, atMs: Long, accuracyM: Double): List<Int> {
        // Poor readings are left out. If they go on, the gap ends the run.
        if (accuracyM > 50 || speedMs < 0 || speedMs > 90) return emptyList()
        if (lastT >= 0 && atMs <= lastT) return emptyList()
        val v = speedMs * 3.6
        // Some units send the last reading again between two new ones. The same speed twice says nothing new.
        if (lastT >= 0 && v == lastV && v >= STANDING_KMH) return emptyList()
        val gap = atMs - lastT
        val fresh = lastT >= 0 && gap <= MAX_GAP_MS
        val pv = lastV
        val pt = lastT
        lastV = v
        lastT = atMs
        if (fresh) { if (v >= STANDING_KMH && pv >= STANDING_KMH) gapMs = gapMs?.let { it * 0.8 + gap * 0.2 } ?: gap.toDouble() }
        else if (phase == Phase.RUNNING) phase = Phase.LOST
        else if (phase == Phase.READY) phase = Phase.MOVING

        if (v < STANDING_KMH) { phase = Phase.READY; return emptyList() }
        // No road car gains this much. It is a GPS error. Readings can come in close pairs, hence the half second.
        if (fresh && (v - pv) * 1000 / maxOf(gap, 500) > MAX_GAIN) { if (phase == Phase.RUNNING || phase == Phase.READY) phase = Phase.LOST; return emptyList() }
        if (phase == Phase.READY) {
            times.clear()
            phase = Phase.RUNNING
            // A standstill just before this may be a repeated old reading, so up to a second is allowed for.
            stillT = minOf(pt, atMs - 1000); firstV = v; firstT = atMs; peak = v
            startMs = (pt + atMs) / 2.0
            return emptyList()
        }
        if (phase != Phase.RUNNING) return emptyList()
        if (pt == firstT) {
            // Follow the speed line back to zero. It is not taken further back than the standstill.
            val gain = (v - firstV) / (atMs - firstT)
            startMs = if (gain > 0) (firstT - firstV / gain).coerceIn(stillT.toDouble(), firstT.toDouble()) else stillT.toDouble()
        }
        val reached = TARGETS.filter { it !in times && pv < it && v >= it }
        reached.forEach { times[it] = (pt + gap * (it - pv) / (v - pv) - startMs).roundToLong() }
        peak = maxOf(peak, v)
        if (times.size == TARGETS.size || v < peak - 8 || atMs - startMs > 60_000) phase = Phase.DONE
        return reached
    }

    companion object {
        val TARGETS = listOf(60, 80, 100)
        private const val MAX_GAP_MS = 2500L
        private const val MAX_GAIN = 40
    }
}

fun secondsText(ms: Long): String = String.format(Locale.US, "%.1f s", ms / 1000.0)

/** What to expect of the times. Half the time between two readings, and never better than 0.3 seconds. */
fun errorText(gapMs: Double?): String =
    if (gapMs == null) "Times come from GPS and can be wrong by half a second or more."
    else String.format(Locale.US, "GPS gives a speed every %.1f s here, so a time can be wrong by %.1f s or more.", gapMs / 1000, maxOf(0.3, gapMs / 2000))

object Best {
    private fun key(target: Int) = "sport.best.$target"
    fun get(c: Context, target: Int): Long? = Store.get(c, key(target))?.toLongOrNull()
    /** Saves [ms] if it is the fastest so far. */
    fun offer(c: Context, target: Int, ms: Long): Boolean {
        if (ms >= (get(c, target) ?: Long.MAX_VALUE)) return false
        Store.put(c, key(target) to ms.toString())
        return true
    }
    fun clear(c: Context) = Store.put(c, *RunTimer.TARGETS.map { key(it) to null }.toTypedArray())
}

/** Large GPS speed and the run timers. They run only while this screen is open. */
class SportActivity : Activity() {
    private class Row(val time: TextView, val best: TextView)

    private lateinit var ui: Ui
    private lateinit var dial: SpeedDial
    private lateinit var status: TextView
    private lateinit var error: TextView
    private lateinit var chime: ChimeKey
    private val rows = LinkedHashMap<Int, Row>()
    private val handler = Handler(Looper.getMainLooper())
    private var builtFor = ""
    private var run = RunTimer()
    private val newBest = HashSet<Int>()

    private val onReading: (Location) -> Unit = { l ->
        val before = run.phase
        val reached = run.reading(l.speed.toDouble(), l.elapsedRealtimeNanos / 1_000_000, if (l.hasAccuracy()) l.accuracy.toDouble() else 99.0)
        if (run.phase == RunTimer.Phase.RUNNING && before != RunTimer.Phase.RUNNING) newBest.clear()
        reached.forEach { if (Best.offer(this, it, run.times.getValue(it))) newBest.add(it) }
        refresh()
    }

    private val tick = object : Runnable {
        override fun run() {
            rebuildIfChanged()
            refresh()
            // Tenths are only worth drawing while the clock runs.
            handler.postDelayed(this, if (run.phase == RunTimer.Phase.RUNNING) 100 else 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        rebuildIfChanged()
    }

    override fun onStart() {
        super.onStart()
        run = RunTimer()
        newBest.clear()
        Drive.listen(this)
        Drive.watchers.add(onReading)
        handler.post(tick)
    }

    override fun onStop() {
        handler.removeCallbacks(tick)
        Drive.watchers.remove(onReading)
        super.onStop()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        rebuildIfChanged()
        refresh()
    }

    private fun rebuildIfChanged() {
        val look = Look.now(this)
        Look.dim(this, look.night)
        val cfg = resources.configuration
        val key = "$look ${cfg.screenWidthDp}x${cfg.screenHeightDp}"
        if (key == builtFor) return
        builtFor = key
        ui = Ui(this, look)
        window.statusBarColor = look.back
        window.navigationBarColor = look.back
        window.decorView.systemUiVisibility = if (look.night) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        setContentView(build(cfg.screenWidthDp >= 900))
    }

    private fun build(wide: Boolean): View {
        val look = ui.look
        chime = ChimeKey(this, look)
        val top = ui.line().apply {
            addView(ui.button("Back") { finish() }, LinearLayout.LayoutParams(ui.dp(120), ui.dp(76)))
            addView(ui.column().apply {
                addView(ui.text("Sport", 26f, bold = true))
                addView(ui.oneLine(ui.text("Closed road or track only", 20f, look.accent, bold = true)))
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = ui.dp(20) })
            addView(chime)
        }
        dial = SpeedDial(this, look)
        val side = ui.column()
        status = ui.text("", 22f).apply { gravity = Gravity.CENTER_VERTICAL; maxLines = 2 }
        side.addView(status, LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(60)))
        rows.clear()
        RunTimer.TARGETS.forEach { t ->
            val time = ui.text("", if (wide) 52f else 34f).apply { typeface = Ui.NUMBERS; includeFontPadding = false; gravity = Gravity.END }
            val best = ui.text("", 20f, look.soft)
            side.addView(ui.line().apply {
                background = ui.shape(look.card)
                setPadding(ui.dp(22), ui.dp(6), ui.dp(22), ui.dp(6))
                // In split-screen the rows are low, so the best time goes beside the name instead of under it.
                addView((if (wide) ui.column() else ui.line()).apply {
                    addView(ui.text("0 to $t km/h", 24f, bold = true))
                    addView(best.apply { if (!wide) setPadding(ui.dp(24), 0, 0, 0) })
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                // A fixed width, so that the running clock does not lay out the screen ten times a second.
                addView(time, LinearLayout.LayoutParams(ui.dp(if (wide) 190 else 130), WRAP_CONTENT))
            }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { bottomMargin = ui.dp(10) })
            rows[t] = Row(time, best)
        }
        error = ui.text("", 17f, look.soft)
        side.addView(ui.line().apply {
            addView(error, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = ui.dp(14) })
            addView(ui.button("Hold to clear best") { }.apply {
                setOnLongClickListener { Best.clear(this@SportActivity); newBest.clear(); refresh(); true }
            })
        })
        val main = (if (wide) ui.line() else ui.column()).apply {
            if (wide) {
                addView(dial, LinearLayout.LayoutParams(0, MATCH_PARENT, 1.1f).apply { rightMargin = ui.dp(18) })
                addView(side, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
            } else {
                addView(dial, LinearLayout.LayoutParams(MATCH_PARENT, 0, 0.75f))
                addView(side, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            }
        }
        return ui.column().apply {
            setBackgroundColor(look.back)
            setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
            addView(top, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(main, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = ui.dp(8) })
        }
    }

    private fun set(t: TextView, s: String) { if (t.text.toString() != s) t.text = s }

    private fun refresh() {
        val v = Drive.speed()
        // The true GPS speed, because the timers use it too. The home screen may show a matched one.
        dial.show(v, if (Store.speedMatch(this) == 0) "GPS speed" else "GPS speed, not matched")
        set(status, when {
            !Drive.allowed(this) -> "Location is not allowed. Allow it in Raah settings, Permissions."
            !Drive.hasGps(this) -> "GPS is not available on this unit"
            !Drive.isOn(this) -> "Location is switched off"
            v == null -> "Waiting for GPS"
            else -> when (run.phase) {
                RunTimer.Phase.MOVING -> "Stop the car to get ready"
                RunTimer.Phase.READY -> "Ready. The clock starts when you move off."
                RunTimer.Phase.RUNNING -> "Timing"
                RunTimer.Phase.DONE -> "Run finished. Stop the car to go again."
                RunTimer.Phase.LOST -> "GPS was unsteady, so this run does not count. Stop the car to go again."
            }
        })
        val running = run.phase == RunTimer.Phase.RUNNING && v != null
        rows.forEach { (t, row) ->
            val done = run.times[t]
            set(row.time, when {
                done != null -> secondsText(done)
                running -> secondsText((SystemClock.elapsedRealtime() - run.startMs).toLong().coerceAtLeast(0))
                else -> "–"
            })
            row.time.setTextColor(if (done != null) ui.look.accent else if (running) ui.look.text else ui.look.soft)
            set(row.best, Best.get(this, t)?.let { (if (t in newBest) "New best " else "Best ") + secondsText(it) } ?: "No best time yet")
        }
        set(error, errorText(run.gapMs))
        chime.refresh()
    }

    companion object {
        fun open(a: Activity) = a.startActivity(Intent(a, SportActivity::class.java))
    }
}

/** A very large speed inside an arc from 0 to 180, with longer marks at the three timed speeds. */
class SpeedDial(c: Context, private val look: Look) : View(c) {
    private var speed: Int? = null
    private var note = ""
    private var drawn = 0f
    private val smooth = !Store.lite(c)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    fun show(kmh: Int?, text: String) {
        if (kmh == speed && text == note) return
        speed = kmh; note = text
        contentDescription = if (kmh == null) "No speed" else "$kmh km/h, $text"
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val want = (speed ?: 0).coerceIn(0, TOP).toFloat()
        drawn = if (smooth && kotlin.math.abs(want - drawn) > 0.3f) drawn + (want - drawn) * 0.15f else want
        // The arc is open below, so it is less tall than wide.
        val r = min(width / 2f, height / 1.56f) * 0.94f
        val x = width / 2f
        val y = (height - r * 1.5f) / 2 + r
        val w = r * 0.085f
        line.strokeWidth = w
        line.strokeCap = Paint.Cap.BUTT
        line.color = look.raised
        c.drawArc(x - r + w, y - r + w, x + r - w, y + r - w, FROM, SWEEP, false, line)
        line.color = look.accent
        c.drawArc(x - r + w, y - r + w, x + r - w, y + r - w, FROM, SWEEP * drawn / TOP, false, line)
        ink.typeface = Ui.MEDIUM
        ink.textSize = r * 0.085f
        for (k in 0..TOP step 20) {
            val a = Math.toRadians((FROM + SWEEP * k / TOP).toDouble())
            val timed = k in RunTimer.TARGETS
            val outer = r - w * 1.7f
            val inner = outer - r * if (timed) 0.07f else 0.035f
            line.strokeWidth = r * if (timed) 0.016f else 0.009f
            line.color = if (timed) look.accent else look.soft
            c.drawLine(x + cos(a).toFloat() * outer, y + sin(a).toFloat() * outer, x + cos(a).toFloat() * inner, y + sin(a).toFloat() * inner, line)
            val at = r * 0.69f
            ink.color = if (timed) look.text else look.soft
            c.drawText("$k", x + cos(a).toFloat() * at, y + sin(a).toFloat() * at + ink.textSize * 0.35f, ink)
        }
        ink.color = look.text
        ink.typeface = Ui.NUMBERS
        ink.textSize = r * 0.62f
        c.drawText(speed?.toString() ?: "–", x, y + r * 0.2f, ink)
        ink.typeface = Ui.MEDIUM
        ink.textSize = r * 0.1f
        ink.color = look.soft
        c.drawText("km/h", x, y + r * 0.34f, ink)
        ink.textSize = maxOf(r * 0.065f, 16 * resources.displayMetrics.scaledDensity)
        c.drawText(note, x, y + r * 0.5f, ink)
        if (drawn != want) postInvalidateOnAnimation()
    }

    private companion object { const val TOP = 180; const val FROM = 150f; const val SWEEP = 240f }
}
