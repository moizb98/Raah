package app.raah.home

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** The home screen. */
class HomeActivity : Activity() {
    private lateinit var ui: Ui
    private val handler = Handler(Looper.getMainLooper())
    private var builtFor = ""
    private var ticks = 0

    private lateinit var clock: TextView
    private lateinit var date: TextView
    private lateinit var hello: TextView
    private lateinit var speed: TextView
    private lateinit var speedNote: TextView
    private lateinit var chime: ChimeKey
    private lateinit var tripKm: TextView
    private lateinit var tripTime: TextView
    private lateinit var tripTitle: TextView
    private lateinit var tripNote: TextView
    private lateinit var title: TextView
    private lateinit var artist: TextView
    private lateinit var art: ImageView
    private lateinit var bar: ProgressView
    private lateinit var playKey: GlyphView
    private lateinit var needle: GlyphView
    private lateinit var heading: TextView
    private var car: CarView? = null
    /** What the owner last asked for, shown until the unit confirms it. */
    private var wanted: Boolean? = null
    private var wantedAt = 0

    private val tick = object : Runnable {
        override fun run() {
            ticks++
            if (ticks % 3 == 0) rebuildIfChanged()
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Guard.starting(this)
        handler.postDelayed({ Guard.fine(this) }, 5000)
        Drive.load(this)
        rebuildIfChanged()
    }

    override fun onStart() {
        super.onStart()
        if (!Store.setupDone(this)) {
            startActivity(Intent(this, SetupActivity::class.java))
            return
        }
        DriveService.start(this)
        Drive.listen(this)
        Apps.refresh(this)
        builtFor = ""
        rebuildIfChanged()
        handler.removeCallbacks(tick)
        handler.post(tick)
        Starter.homeShown(this)
    }

    override fun onStop() {
        handler.removeCallbacks(tick)
        super.onStop()
    }

    /** This is the home screen, so Back has nowhere to go. */
    @Deprecated("Deprecated in Java")
    @Suppress("MissingSuperCall")
    override fun onBackPressed() {
        @Suppress("DEPRECATION")
        if (!HomeChoice.isDefault(this)) super.onBackPressed()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        rebuildIfChanged()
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
        setContentView(build(cfg.screenWidthDp, cfg.screenHeightDp))
        refresh()
    }

    // ------------------------------------------------------------ building the screen

    private fun build(wide: Int, high: Int): View {
        // In split-screen there is no room for everything: the car goes first, then speed and directions.
        val showCar = wide >= 900
        val showAll = high >= 480
        val right = ui.column()
        if (showAll) right.addView(speedRow(), LinearLayout.LayoutParams(MATCH_PARENT, 0, 1.05f))
        right.addView(musicCard(), LinearLayout.LayoutParams(MATCH_PARENT, 0, 1.25f).apply { topMargin = if (showAll) ui.dp(12) else 0 })
        val map = mapCard()
        if (showAll) right.addView(map, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = ui.dp(12) })
        val middle = ui.line().apply {
            val stage = stage()
            if (showCar) addView(stage, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { rightMargin = ui.dp(12) })
            addView(right, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        }
        return ui.column().apply {
            setBackgroundColor(ui.look.back)
            setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
            addView(middle, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(dock(if (wide >= 900) Apps.SHORTCUTS else if (wide >= 600) 3 else 1), LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(92)).apply { topMargin = ui.dp(12) })
        }
    }

    private fun card() = ui.column().apply {
        background = ui.shape(ui.look.card)
        setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(12))
        gravity = Gravity.CENTER_VERTICAL
    }

    /** The car with the clock in its sky. */
    private fun stage(): View = FrameLayout(this).apply {
        car = CarView(this@HomeActivity, ui.look)
        addView(car, MATCH_PARENT, MATCH_PARENT)
        addView(ui.column().apply {
            setPadding(ui.dp(26), ui.dp(14), ui.dp(26), 0)
            clock = ui.text("", 84f).apply { typeface = Ui.NUMBERS; includeFontPadding = false }
            date = ui.text("", 22f)
            hello = ui.oneLine(ui.text("", 20f, ui.look.soft))
            addView(clock)
            addView(date)
            addView(hello)
        })
        contentDescription = "Your car. Opens Raah settings."
        setOnClickListener { settings(SetupActivity.CAR) }
    }

    private fun speedRow() = ui.line().apply {
        addView(card().apply {
            val row = ui.line().apply { gravity = Gravity.BOTTOM }
            speed = ui.text("", 82f).apply { typeface = Ui.NUMBERS; includeFontPadding = false }
            row.addView(speed)
            row.addView(ui.text("km/h", 20f, ui.look.soft).apply { setPadding(ui.dp(10), 0, 0, ui.dp(12)) })
            row.addView(View(this@HomeActivity), LinearLayout.LayoutParams(0, 1, 1f))
            chime = ChimeKey(this@HomeActivity, ui.look)
            row.addView(chime)
            addView(row)
            speedNote = ui.oneLine(ui.text("", 17f, ui.look.soft))
            addView(speedNote)
            background = ui.touch(ui.look.card)
            setOnClickListener { if (!Drive.allowed(this@HomeActivity)) settings(SetupActivity.PERMISSIONS) else SportActivity.open(this@HomeActivity) }
        }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        addView(card().apply {
            tripKm = ui.text("", 34f).apply { typeface = Ui.NUMBERS }
            tripTime = ui.text("", 20f)
            tripTitle = ui.oneLine(ui.text("", 17f, ui.look.soft))
            tripNote = ui.oneLine(ui.text("", 17f, ui.look.accent))
            addView(tripTitle)
            addView(tripKm)
            addView(tripTime)
            addView(tripNote)
            background = ui.touch(ui.look.card)
            setOnClickListener { startActivity(Intent(this@HomeActivity, TripsActivity::class.java)) }
            setOnLongClickListener {
                Drive.newTrip(this@HomeActivity)
                refresh()
                toast("New drive started")
                true
            }
        }, LinearLayout.LayoutParams(0, MATCH_PARENT, 0.82f).apply { leftMargin = ui.dp(12) })
    }

    private fun musicCard() = card().apply {
        val top = ui.line()
        art = ImageView(this@HomeActivity).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = ui.shape(ui.look.raised, 12); clipToOutline = true }
        top.addView(art, LinearLayout.LayoutParams(ui.dp(72), ui.dp(72)).apply { rightMargin = ui.dp(16) })
        title = ui.oneLine(ui.text("", 25f, bold = true))
        artist = ui.oneLine(ui.text("", 19f, ui.look.soft))
        top.addView(ui.column().apply { addView(title); addView(artist) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        top.minimumHeight = ui.dp(64)
        top.setOnClickListener { openMusic() }
        addView(top)
        bar = ProgressView(this@HomeActivity, ui.look) { Music.seek(this@HomeActivity, it) }
        addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(30)))
        val keys = ui.line()
        fun key(g: Glyph, label: String, main: Boolean, tap: () -> Unit) = GlyphView(this@HomeActivity, g, if (main) ui.look.onAccent else ui.look.text).apply {
            background = ui.touch(if (main) ui.look.accent else ui.look.raised)
            contentDescription = label
            setOnClickListener { tap() }
        }
        playKey = key(Glyph.PLAY, "Play", true) { playPause() }
        listOf(
            key(Glyph.PREVIOUS, "Previous song", false) { Music.previous(this@HomeActivity) } to 1f, playKey to 1.5f,
            key(Glyph.NEXT, "Next song", false) { Music.next(this@HomeActivity) } to 1f,
        ).forEachIndexed { i, (v, w) -> keys.addView(v, LinearLayout.LayoutParams(0, ui.dp(68), w).apply { leftMargin = if (i == 0) 0 else ui.dp(10) }) }
        addView(keys)
    }

    /** The live map opens the full map. Directions opens the owner's navigation app. */
    private fun mapCard() = ui.line().apply {
        addView(MapCardView(this@HomeActivity, ui.look), LinearLayout.LayoutParams(0, MATCH_PARENT, 1.25f))
        addView(card().apply {
            background = ui.touch(ui.look.card)
            addView(ui.line().apply {
                needle = GlyphView(this@HomeActivity, Glyph.NEEDLE, ui.look.accent)
                addView(needle, LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)).apply { rightMargin = ui.dp(10) })
                addView(ui.oneLine(ui.text("Directions", 23f, bold = true)), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            })
            heading = ui.text("", 17f, ui.look.soft).apply { maxLines = 2 }
            addView(heading)
            setOnClickListener {
                val a = Apps.role(this@HomeActivity, Apps.NAVIGATION)
                if (a == null) settings(SetupActivity.APPS) else open(a)
            }
        }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { leftMargin = ui.dp(12) })
    }

    private fun dock(slots: Int) = ui.line().apply {
        fun add(v: View) = addView(v, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { leftMargin = if (childCount == 0) 0 else ui.dp(10) })
        fun key(label: String, icon: View) = ui.column().apply {
            gravity = Gravity.CENTER
            background = ui.touch(ui.look.card)
            addView(icon, LinearLayout.LayoutParams(ui.dp(42), ui.dp(42)))
            addView(ui.oneLine(ui.text(label, 16f)).apply { gravity = Gravity.CENTER; setPadding(ui.dp(4), ui.dp(4), ui.dp(4), 0) })
        }
        Apps.shortcuts(this@HomeActivity).take(slots).forEach { a ->
            add(key(a.label, ImageView(this@HomeActivity).apply { setImageDrawable(Apps.icon(this@HomeActivity, a)) }).apply { setOnClickListener { open(a) } })
        }
        add(key("All apps", GlyphView(this@HomeActivity, Glyph.GRID, ui.look.accent)).apply { setOnClickListener { startActivity(Intent(this@HomeActivity, AppsActivity::class.java)) } })
        add(key("Raah settings", GlyphView(this@HomeActivity, Glyph.SLIDERS, ui.look.accent)).apply { setOnClickListener { settings(SetupActivity.NAME) } })
    }

    // ------------------------------------------------------------ live values

    private fun set(t: TextView, s: String) { if (t.text.toString() != s) t.text = s }

    private fun refresh() {
        val now = Date()
        set(clock, SimpleDateFormat(if (DateFormat.is24HourFormat(this)) "HH:mm" else "h:mm", Locale.ENGLISH).format(now))
        set(date, SimpleDateFormat("EEEE, d MMMM", Locale.ENGLISH).format(now))
        set(hello, "${greeting(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))}, ${Store.name(this)}")

        val v = Drive.speed()
        val match = Store.speedMatch(this)
        set(speed, v?.let { matched(it, match).toString() } ?: "–")
        set(speedNote, when {
            v != null -> if (match == 0) "GPS speed. Tap for Sport" else "GPS ${if (match > 0) "+" else ""}$match%. Tap for Sport"
            !Drive.allowed(this) -> "Tap to allow location"
            !Drive.hasGps(this) -> "GPS not available"
            !Drive.isOn(this) -> "Location is switched off"
            else -> "Waiting for GPS"
        })
        chime.refresh()
        val card = TripCard.now(this)
        set(tripTitle, card.title)
        set(tripKm, card.distance)
        set(tripTime, card.time)
        set(tripNote, card.note)

        val h = Drive.heading()
        needle.angle = h ?: 0f
        needle.alpha = if (h == null) 0.45f else 1f
        val unit = Apps.role(this, Apps.NAVIGATION)
        set(heading, (if (h != null) "Heading ${compass(h)}. " else "") + if (unit == null) "Tap to choose your map app" else "Opens ${unit.label}")

        refreshMusic()
    }

    private fun refreshMusic() {
        val s = Music.song(this)
        val playing = s?.playing ?: false
        if (wanted != null && (playing == wanted || ticks - wantedAt > 7)) wanted = null
        playKey.glyph = if (wanted ?: playing) Glyph.PAUSE else Glyph.PLAY
        playKey.contentDescription = if (wanted ?: playing) "Pause" else "Play"
        if (!Music.hasAccess(this)) {
            set(title, "Music")
            set(artist, "Tap to allow song details")
        } else if (s?.title == null) {
            set(title, if (playing) "Music is playing" else "No music playing")
            set(artist, if (playing) "Song details not available" else "Tap to open your music app")
        } else {
            set(title, s.title)
            set(artist, s.artist ?: "")
        }
        art.visibility = if (s?.art != null) View.VISIBLE else View.GONE
        if (s?.art != null) art.setImageBitmap(s.art)
        bar.show(s?.positionMs, s?.lengthMs, s?.canSeek ?: false)
    }

    private fun playPause() {
        val want = !(wanted ?: (Music.song(this)?.playing ?: false))
        wanted = want
        wantedAt = ticks
        Music.setPlaying(this, want)
        refreshMusic()
    }

    private fun openMusic() {
        if (!Music.hasAccess(this)) return settings(SetupActivity.PERMISSIONS)
        val a = Apps.role(this, Apps.MUSIC)
        if (a == null) settings(SetupActivity.APPS) else open(a)
    }

    private fun open(a: AppEntry) { if (!Apps.open(this, a)) toast("${a.label} could not be opened") }
    private fun settings(page: Int) = startActivity(Intent(this, SetupActivity::class.java).putExtra(SetupActivity.PAGE, page))
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}

enum class Glyph { PLAY, PAUSE, NEXT, PREVIOUS, NEEDLE, GRID, SLIDERS }

/** Our own simple icons. */
class GlyphView(c: android.content.Context, glyph: Glyph, colour: Int) : View(c) {
    var glyph = glyph
        set(v) { if (field != v) { field = v; invalidate() } }
    var angle = 0f
        set(v) { if (field != v) { field = v; invalidate() } }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colour }
    private val path = Path()

    override fun onDraw(c: Canvas) {
        val s = minOf(width, height) * if (glyph == Glyph.NEEDLE || isClickable.not()) 0.46f else 0.23f
        c.save()
        c.translate(width / 2f, height / 2f)
        path.reset()
        when (glyph) {
            Glyph.PLAY -> { path.moveTo(-s * 0.75f, -s); path.lineTo(s, 0f); path.lineTo(-s * 0.75f, s); path.close(); c.drawPath(path, fill) }
            Glyph.PAUSE -> { c.drawRoundRect(-s * 0.8f, -s, -s * 0.22f, s, s * 0.15f, s * 0.15f, fill); c.drawRoundRect(s * 0.22f, -s, s * 0.8f, s, s * 0.15f, s * 0.15f, fill) }
            Glyph.NEXT, Glyph.PREVIOUS -> {
                if (glyph == Glyph.PREVIOUS) c.scale(-1f, 1f)
                path.moveTo(-s, -s * 0.85f); path.lineTo(s * 0.5f, 0f); path.lineTo(-s, s * 0.85f); path.close()
                c.drawPath(path, fill)
                c.drawRoundRect(s * 0.6f, -s * 0.85f, s * 0.95f, s * 0.85f, s * 0.1f, s * 0.1f, fill)
            }
            Glyph.NEEDLE -> { c.rotate(angle); path.moveTo(0f, -s); path.lineTo(s * 0.66f, s * 0.8f); path.lineTo(0f, s * 0.42f); path.lineTo(-s * 0.66f, s * 0.8f); path.close(); c.drawPath(path, fill) }
            Glyph.GRID -> for (i in -1..1) for (j in -1..1) c.drawCircle(i * s * 0.68f, j * s * 0.68f, s * 0.22f, fill)
            Glyph.SLIDERS -> for (i in -1..1) {
                val y = i * s * 0.66f
                c.drawRoundRect(-s * 0.9f, y - s * 0.07f, s * 0.9f, y + s * 0.07f, s * 0.07f, s * 0.07f, fill)
                c.drawCircle(if (i == 0) s * 0.38f else -s * 0.36f, y, s * 0.24f, fill)
            }
        }
        c.restore()
    }
}

/** Song progress. It can be dragged only if the music app really supports it, which Bluetooth on this unit does not. */
class ProgressView(c: android.content.Context, private val look: Look, private val onSeek: (Long) -> Unit) : View(c) {
    private var at: Long? = null
    private var length: Long? = null
    private var canSeek = false
    private val d = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 15 * resources.displayMetrics.scaledDensity; color = look.soft }

    fun show(position: Long?, total: Long?, seek: Boolean) {
        if (at == position && length == total && canSeek == seek) return
        at = position; length = total; canSeek = seek
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val a = at ?: return
        val l = length ?: return
        val y = height / 2f
        val left = small.measureText("00:00") + 10 * d
        val right = width - left
        c.drawText(clockText(a), 0f, y + 5 * d, small)
        clockText(l).let { c.drawText(it, width - small.measureText(it), y + 5 * d, small) }
        val x = left + (right - left) * (a / l.toFloat()).coerceIn(0f, 1f)
        fill.color = look.raised
        c.drawRoundRect(left, y - 3 * d, right, y + 3 * d, 3 * d, 3 * d, fill)
        fill.color = look.accent
        c.drawRoundRect(left, y - 3 * d, x, y + 3 * d, 3 * d, 3 * d, fill)
        if (canSeek) c.drawCircle(x, y, 9 * d, fill)
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val l = length
        if (!canSeek || l == null) return false
        val left = small.measureText("00:00") + 10 * d
        at = (((e.x - left) / (width - 2 * left)).coerceIn(0f, 1f) * l).toLong()
        invalidate()
        if (e.action == MotionEvent.ACTION_UP) onSeek(at!!)
        return true
    }
}
