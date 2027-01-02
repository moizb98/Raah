package app.raah.home

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.min

/** The music screen: a cassette with the song on it, in the light of the lamps along a night road. */
class MusicActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var ui: Ui
    private lateinit var tape: CassetteView
    private lateinit var lights: RoadLights
    private lateinit var road: RoadView
    private lateinit var title: TextView
    private lateinit var artist: TextView
    private lateinit var bar: ProgressView
    private lateinit var playKey: GlyphView
    private lateinit var head: TextView
    private lateinit var moodNote: TextView
    private lateinit var calm: TextView
    private lateinit var energetic: TextView
    private lateinit var judge: TextView
    private val ear by lazy { Ear(this) { refresh() } }
    private var hearing = ""
    private var wanted: Boolean? = null
    private var wantedAt = 0
    private var ticks = 0
    private var size = ""

    private val tick = object : Runnable {
        override fun run() { ticks++; if (ticks % 3 == 0) Look.dim(this@MusicActivity, Look.now(this@MusicActivity).night); refresh(); handler.postDelayed(this, 1000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); build() }
    override fun onConfigurationChanged(newConfig: Configuration) { super.onConfigurationChanged(newConfig); build() }
    override fun onStart() { super.onStart(); hearing = ""; handler.removeCallbacks(tick); handler.post(tick) }
    override fun onStop() { handler.removeCallbacks(tick); ear.stop(); super.onStop() }

    private fun build() {
        val cfg = resources.configuration
        if (size == "${cfg.screenWidthDp}x${cfg.screenHeightDp}") return
        size = "${cfg.screenWidthDp}x${cfg.screenHeightDp}"
        // Always dark, by day as well: the lamps need the night. The screen itself is still dimmed after sunset.
        ui = Ui(this, Look(true, Store.accent(this).colour(true)))
        Look.dim(this, Look.now(this).night)
        window.statusBarColor = Color.rgb(8, 11, 15); window.navigationBarColor = Color.rgb(8, 11, 15)
        val lite = Store.lite(this)
        tape = CassetteView(this, Store.accent(this).colour(false), lite)
        road = RoadView(this, Sky.NIGHT, false, "", lite).apply { floorLight = true; lamps = false }
        lights = RoadLights(this, lite, road) { tape.lamp = it }
        title = ui.text("", 40f).apply { typeface = Type.signBold; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        artist = ui.oneLine(ui.text("", 30f, Color.rgb(214, 224, 232))).apply { typeface = Type.sign }
        bar = ProgressView(this, ui.look, true) { Music.seek(this, it) }
        fun key(g: Glyph, label: String, tap: () -> Unit) = GlyphView(this, g, if (g == Glyph.PLAY) ui.look.onAccent else ui.look.text).apply {
            background = ui.touch(if (g == Glyph.PLAY) ui.look.accent else Color.argb(225, 35, 49, 60), 45)
            contentDescription = label
            setOnClickListener { tap() }
        }
        playKey = key(Glyph.PLAY, "Play") { playPause() }
        val keys = ui.line().apply {
            listOf(key(Glyph.PREVIOUS, "Previous song") { Music.previous(this@MusicActivity) } to 1f, playKey to 1.4f, key(Glyph.NEXT, "Next song") { Music.next(this@MusicActivity) } to 1f)
                .forEachIndexed { i, (v, w) -> addView(v, LinearLayout.LayoutParams(0, ui.dp(90), w).apply { leftMargin = if (i == 0) 0 else ui.dp(14) }) }
        }
        calm = ui.button(Mood.CALM.label) { choose(Mood.CALM) }
        energetic = ui.button(Mood.ENERGETIC.label) { choose(Mood.ENERGETIC) }
        judge = ui.button("Let Raah judge") { allowEar() }
        val moods = ui.line().apply { for ((i, v) in listOf(calm, energetic, judge).withIndex()) addView(v, LinearLayout.LayoutParams(0, WRAP_CONTENT, if (i == 2) 1.3f else 1f).apply { leftMargin = if (i == 0) 0 else ui.dp(10) }) }
        moodNote = ui.text("", 20f, Color.rgb(206, 216, 224)).apply { maxLines = 2; gravity = Gravity.BOTTOM }
        head = ui.oneLine(ui.text("", 40f)).apply { typeface = Type.sign; gravity = Gravity.CENTER }
        val home = ui.button("Home") { finish() }
        val player = Apps.role(this, Apps.MUSIC)
        val app = ui.button(if (player == null) "Choose a music app" else "Open ${player.label}") {
            if (player == null) startActivity(Intent(this, SetupActivity::class.java).putExtra(SetupActivity.PAGE, SetupActivity.APPS))
            else if (!Apps.open(this, player)) Toast.makeText(this, "${player.label} could not be opened", Toast.LENGTH_LONG).show()
        }
        val board = Board(this)
        board.fill(road)
        board.fill(lights)
        if (cfg.screenWidthDp >= 900 && cfg.screenHeightDp >= 560) {
            board.put(home, 36, 28, 166, 96)
            board.put(app, 980, 28, 1244, 96)
            board.put(head, 190, 28, 956, 96)
            board.put(tape, 36, 124, 716, 557)
            board.put(ui.column().apply { gravity = Gravity.BOTTOM; addView(title); addView(artist) }, 772, 130, 1244, 300)
            board.put(bar, 772, 316, 1244, 356)
            board.put(keys, 772, 376, 1244, 466)
            board.put(moodNote, 772, 516, 1244, 566)
            board.put(moods, 772, 574, 1244, 650)
        } else board.fill(ui.column().apply {
            setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10))
            fun row(v: View, top: Int = 8, h: Int = WRAP_CONTENT, w: Int = MATCH_PARENT) = addView(v, LinearLayout.LayoutParams(w, h).apply { topMargin = ui.dp(top); gravity = Gravity.CENTER_HORIZONTAL })
            title.maxLines = 1; title.textSize = 28f; artist.textSize = 21f
            row(ui.line().apply { addView(home); addView(View(this@MusicActivity), LinearLayout.LayoutParams(0, 1, 1f)); addView(app) }, 0)
            row(tape, 8, WRAP_CONTENT, ui.dp(min(340, cfg.screenHeightDp - 440)))
            row(title); row(artist, 0); row(bar, 2, ui.dp(30)); row(keys, 4); row(moods, 12); row(moodNote, 4)
        })
        setContentView(board)
        refresh()
    }

    private fun set(t: TextView, s: String) { if (t.text.toString() != s) t.text = s }

    private fun refresh() {
        ear.check()
        val s = Music.song(this)
        val playing = s?.playing ?: false
        if (wanted != null && (playing == wanted || ticks - wantedAt > 7)) wanted = null
        playKey.glyph = if (wanted ?: playing) Glyph.PAUSE else Glyph.PLAY
        playKey.contentDescription = if (wanted ?: playing) "Pause" else "Play"
        val name = s?.title ?: if (!Music.hasAccess(this)) "Song details are not allowed" else if (playing) "Music is playing" else "No music playing"
        set(title, name); set(artist, s?.artist ?: if (s?.title == null && playing) "Song details not available" else "")
        // The time, and the speed while it is known.
        val time = java.text.SimpleDateFormat(if (android.text.format.DateFormat.is24HourFormat(this)) "HH:mm" else "h:mm", java.util.Locale.ENGLISH).format(java.util.Date())
        val match = Store.speedMatch(this)
        set(head, time + (Drive.speed()?.let { "      ${matched(it, match)} km/h" + if (match == 0) "" else "  (GPS ${if (match > 0) "+" else ""}$match%)" } ?: ""))
        set(tape.title, s?.title ?: ""); set(tape.artist, s?.artist ?: "")
        tape.contentDescription = "Cassette"
        bar.show(s?.positionMs, s?.lengthMs, s?.canSeek ?: false)
        tape.show(playing, s?.positionMs, s?.lengthMs)

        val known = Moods.of(this, s?.title, s?.artist)
        val mood = known?.mood ?: Mood.CALM
        tape.mood = mood
        lights.show(mood, playing)
        road.music(playing, if (Drive.moving()) Mood.CALM else mood, ui.look.accent)
        // Only when it changes: a new background every second would keep the screen busy for nothing.
        if (calm.isSelected != (known?.mood == Mood.CALM) || energetic.isSelected != (known?.mood == Mood.ENERGETIC)) {
            ui.choose(calm, known?.mood == Mood.CALM)
            ui.choose(energetic, known?.mood == Mood.ENERGETIC)
        }
        judge.visibility = if (ear.state == Ear.State.NOT_ALLOWED) View.VISIBLE else View.GONE
        // Each song is judged once. A mood that the owner chose is never changed.
        val song = "${s?.title}|${s?.artist}"
        if (playing && s?.title != null && known == null && Ear.allowed(this)) {
            if (hearing != song) { hearing = song; ear.start { Moods.save(this, s.title, s.artist, it, false); refresh() } }
        } else if (hearing.isNotEmpty() && hearing != song) { hearing = ""; ear.stop() }
        set(moodNote, when {
            s?.title == null -> "The mood follows the song. Play one to choose."
            known?.chosen == true -> "You chose this mood. Raah remembers it for this song."
            known != null -> "Raah's guess from the sound. Tap the other one if it is wrong."
            ear.state == Ear.State.NOT_ALLOWED -> "Choose how this song feels. Raah remembers it."
            ear.state == Ear.State.LISTENING && playing -> "Raah is listening to the song."
            ear.state == Ear.State.LISTENING -> "Choose how this song feels. Raah remembers it."
            else -> "This unit does not let Raah hear the music. Choose the mood yourself."
        })
    }

    private fun choose(m: Mood) {
        val s = Music.song(this)
        val t = s?.title ?: return Toast.makeText(this, "Play a song first", Toast.LENGTH_LONG).show()
        Moods.save(this, t, s.artist, m, true)
        ear.stop()
        refresh()
    }

    private fun allowEar() {
        Toast.makeText(this, "Android asks for the microphone. Raah only uses it to hear the unit's own music.", Toast.LENGTH_LONG).show()
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        Ear.askAgain()
        hearing = ""
        refresh()
    }

    private fun playPause() {
        val want = !(wanted ?: (Music.song(this)?.playing ?: false))
        wanted = want; wantedAt = ticks
        Music.setPlaying(this, want)
        refresh()
    }
}

/**
 * Lamps, tail lights and oncoming lights of the night road behind the cassette, a little out of focus. They and the
 * road move with the mood of the song, not with the car, and rest when the music does.
 */
class RoadLights(c: Context, private val lite: Boolean, private val road: RoadView, private val passing: (Float) -> Unit) : View(c) {
    private val disc = disc()
    private val light = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val shade = Paint()
    private val mast = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(26, 29, 35) }
    private val box = RectF()
    private val p = FloatArray(4)
    private var mood = Mood.CALM
    private var playing = false
    private var pace = 0f
    private var travelled = 20.0
    private fun tint(c: Int) = PorterDuffColorFilter(c, PorterDuff.Mode.MULTIPLY)
    private val lamp = tint(Color.rgb(255, 196, 120))
    private val white = tint(Color.rgb(212, 226, 255))
    private val red = tint(Color.rgb(255, 48, 32))
    private val motion = Motion(this, lite) { dt ->
        // While the car drives, nothing here may catch the eye: always the slow pace, and no light across the cassette.
        val driving = Drive.moving()
        val want = if (!playing) 0f else if (driving) 6f else if (mood == Mood.CALM) 11f else 27f
        pace += (want - pace) * min(1f, dt * 1.2f)
        if (!playing && pace < 0.1f) pace = 0f
        roll(pace * dt)
        passing(if (pace > 0 && !driving) ((travelled % GAP) / GAP * 1.5).toFloat() else -1f)
        pace > 0
    }

    fun show(m: Mood, play: Boolean) {
        if (m == mood && play == playing) { if (play && !lite) motion.wake(); return }
        mood = m; playing = play
        invalidate(); if (!lite) motion.wake()
    }

    fun roll(metres: Float) { travelled += metres; road.roll(metres.toDouble()); invalidate() }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (shade.shader == null) shade.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(0x66000000, 0x38000000, 0x70000000), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        val s = maxOf(w / RoadCamera.WIDE, h / RoadCamera.HIGH)
        c.save()
        c.translate((w - RoadCamera.WIDE * s) * if (w < 900) 0.9f else 0.5f, (h - RoadCamera.HIGH * s) / 2)
        c.scale(s, s)
        // Oncoming cars beyond the barrier, tail lights ahead in our lanes, then the lamps on both sides.
        row(c, 61.0, 6, 1.8, -15.5, 0.9, 0.42, white, false)
        row(c, 74.0, 4, 0.3, -3.2, 0.75, 0.24, red, false)
        row(c, 74.0, 4, 0.3, -4.5, 0.75, 0.24, red, false)
        row(c, GAP, 9, 1.0, -10.9, 7.4, 0.85, if (mood == Mood.CALM) lamp else white, true)
        row(c, GAP, 9, 1.0, 5.6, 7.4, 0.85, lamp, true)
        c.restore()
        c.drawRect(0f, 0f, w, h, shade)
    }

    /** One row of equal lights, [gap] metres apart. [speed] is compared with our own. */
    private fun row(c: Canvas, gap: Double, n: Int, speed: Double, y: Double, z: Double, size: Double, colour: PorterDuffColorFilter, masts: Boolean) {
        light.colorFilter = colour
        val first = gap - (travelled * speed).mod(gap)
        for (i in n - 1 downTo 0) {
            val x = first + i * gap - 8
            val d = RoadCamera.place(x, y, z, p)
            if (d < 3) continue
            if (masts) { RoadCamera.place(x, y, 0.3, p, 2); mast.strokeWidth = RoadCamera.size(0.16, d).coerceAtLeast(1f); c.drawLine(p[0], p[1], p[2], p[3], mast) }
            val r = RoadCamera.size(size, d) * 1.6f + 9
            // Soft at the far end.
            light.alpha = (225 * min(1.0, (n * gap - 8 - x) / (gap * 1.5)) * if (playing || pace > 0) 1.0 else 0.6).toInt().coerceIn(0, 255)
            box.set(p[0] - r, p[1] - r, p[0] + r, p[1] + r)
            c.drawBitmap(disc, null, box, light)
        }
    }

    private companion object { const val GAP = 42.0 }
}
