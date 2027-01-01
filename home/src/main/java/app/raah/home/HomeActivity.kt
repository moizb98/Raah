package app.raah.home

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import kotlin.math.sin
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
    private var builtLite = true

    // Some of these are only on the full screen and some only in split-screen.
    private var clock: TextView? = null
    private var date: TextView? = null
    private var hello: TextView? = null
    private var road: RoadView? = null
    private var dial: DialView? = null
    private var tape: CassetteView? = null
    private var art: ImageView? = null
    private var bar: ProgressView? = null
    private lateinit var speed: TextView
    private lateinit var speedNote: TextView
    private lateinit var chime: ChimeKey
    private lateinit var tripKm: TextView
    private lateinit var tripTime: TextView
    private lateinit var tripTitle: TextView
    private lateinit var tripNote: TextView
    private lateinit var title: TextView
    private lateinit var artist: TextView
    private lateinit var playKey: GlyphView
    private lateinit var needle: GlyphView
    private lateinit var heading: TextView
    /** The things that slide in when the home screen appears after the key was turned. */
    private var entering: List<Pair<View, Int>> = emptyList()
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
        // The manifest switches the graphics chip off for this screen. Only moving scenery needs it.
        if (!Store.lite(this)) window.setFlags(android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED, android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
        builtLite = Store.lite(this)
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
        // Whether the graphics chip is used can only be chosen when a screen is made.
        if (Store.lite(this) != builtLite) return recreate()
        Guard.shown(this, true)
        DriveService.start(this)
        Drive.listen(this)
        // The screen from before is shown at once. It is built again only if something on it changed.
        rebuildIfChanged()
        Apps.look(this) { if (!isDestroyed) rebuildIfChanged() }
        handler.removeCallbacks(tick)
        handler.post(tick)
        Starter.homeShown(this)
        // Once the start is over, so that it does not slow anything down. The words are usually made already.
        handler.postDelayed(speech, 8000)
    }

    private val speech = Runnable { if (Store.welcome(this) && Store.speakWelcome(this)) Voice.prepare(this) }

    override fun onStop() {
        handler.removeCallbacks(tick)
        handler.removeCallbacks(speech)
        Guard.shown(this, false)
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
        val sky = Look.sky(this)
        val key = "$look $sky ${cfg.screenWidthDp}x${cfg.screenHeightDp} ${Store.choices(this)} ${Apps.all(this).hashCode()}"
        if (key == builtFor) return
        builtFor = key
        ui = Ui(this, look)
        clock = null; date = null; hello = null; road = null; dial = null; tape = null; art = null; bar = null
        entering = emptyList()
        val full = cfg.screenWidthDp >= 900 && cfg.screenHeightDp >= 560
        val bars = if (full) BARS.getValue(sky) else look.back
        window.statusBarColor = bars
        window.navigationBarColor = bars
        window.decorView.systemUiVisibility = if (look.night || (full && sky == Sky.NIGHT)) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        setContentView(if (full) scene(sky) else build(cfg.screenWidthDp, cfg.screenHeightDp))
        refresh()
        if (fresh && full && !Store.lite(this) && Moving.allowed) enter()
        fresh = false
    }

    // ------------------------------------------------------------ building the screen

    private var fresh = true

    /** One road picture fills the screen, and everything stands in it: no boxes, only things. */
    private fun scene(sky: Sky): View {
        val a = this
        val lite = Store.lite(a)
        val night = Look(true, Store.accent(a).colour(true))
        val dark = Ui(a, night)
        val board = Board(a)
        fun words(size: Float, colour: Int, face: android.graphics.Typeface = Type.sign) = ui.oneLine(ui.text("", size, colour)).apply { typeface = face; includeFontPadding = false }

        val yaris = Store.yaris(a)
        road = RoadView(a, sky, yaris, Store.plate(a), lite).also { board.fill(it) }
        val car: View = if (yaris) View(a) else CarView(a, ui.look).apply { carShare = 0.9f }
        car.contentDescription = "Your car. Opens its settings."
        car.setOnClickListener { settings(SetupActivity.CAR) }
        if (yaris) board.put(car, 690, 310, 1180, 590) else board.put(car, 690, 322, 1246, 600)

        val time = ui.column().apply {
            clock = words(112f, sky.ink, Type.thin)
            date = words(28f, sky.ink)
            hello = words(22f, sky.inkSoft)
            addView(clock); addView(date); addView(hello)
            (date!!.layoutParams as LinearLayout.LayoutParams).bottomMargin = ui.dp(4)
        }
        board.put(time, 36, 22, 420, 220)

        // The music: a small cassette, the song, and its time as a little road.
        val cassette = CassetteView(a, Store.accent(a).colour(false), lite, if (sky == Sky.NIGHT) Color.rgb(200, 203, 210) else Color.WHITE, small = true)
        tape = cassette
        val panel = View(a).apply { background = ui.touch(GLASS, 22); setOnClickListener { openMusic() }; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        board.put(panel, 214, 426, 682, 592)
        cassette.setOnClickListener { openMusic() }
        board.put(cassette, 226, 449, 390, 554)
        title = words(23f, Color.WHITE, Type.signBold); artist = words(21f, night.soft)
        val song = ui.column().apply { addView(title); addView(artist); isClickable = false }
        board.put(song, 402, 436, 680, 495)
        bar = ProgressView(a, night, true) { Music.seek(a, it) }
        board.put(bar!!, 402, 493, 672, 519)
        fun key(g: Glyph, label: String, tap: () -> Unit) = GlyphView(a, g, if (g == Glyph.PLAY) night.onAccent else Color.WHITE).apply {
            background = ui.touch(if (g == Glyph.PLAY) night.accent else Color.argb(40, 255, 255, 255), 34)
            contentDescription = label
            setOnClickListener { tap() }
        }
        val before = key(Glyph.PREVIOUS, "Previous song") { Music.previous(a) }
        playKey = key(Glyph.PLAY, "Play") { playPause() }
        val after = key(Glyph.NEXT, "Next song") { Music.next(a) }
        board.put(before, 402, 520, 480, 586); board.put(playKey, 488, 520, 586, 586); board.put(after, 594, 520, 672, 586)

        // The motorway sign: the live map, and Directions below it.
        val sign = View(a).apply { background = SignPanel(sky) }
        board.put(sign, 850, 18, 1254, 304)
        road!!.sign = floatArrayOf(900f, 1204f, 300f)
        val map = MapCardView(a, ui.look, 8)
        board.put(map, 862, 30, 1242, 216)
        val way = ui.line().apply {
            background = ui.touch(Color.TRANSPARENT, 8)
            setPadding(ui.dp(8), 0, ui.dp(8), 0)
            needle = GlyphView(a, Glyph.NEEDLE, Color.WHITE)
            addView(needle, LinearLayout.LayoutParams(ui.dp(50), ui.dp(50)).apply { rightMargin = ui.dp(12) })
            heading = words(20f, Color.rgb(206, 222, 240))
            addView(ui.column().apply { addView(words(32f, Color.WHITE, Type.signBold).apply { text = "Directions" }); addView(heading) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            setOnClickListener { directions() }
        }
        board.put(way, 862, 222, 1242, 294)

        // The speed stands in the sky: a large number with an open scale around it.
        val face = FrameLayout(a).apply {
            dial = DialView(a, Store.accent(a).colour(sky == Sky.NIGHT), lite, sky.ink)
            addView(dial, MATCH_PARENT, MATCH_PARENT)
            speed = words(118f, sky.ink).apply { gravity = Gravity.CENTER }
            addView(speed, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(48) })
            addView(words(21f, sky.ink).apply { text = "km/h"; gravity = Gravity.CENTER }, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(170) })
            speedNote = words(16f, sky.inkSoft).apply { gravity = Gravity.CENTER }
            addView(speedNote, FrameLayout.LayoutParams(ui.dp(180), WRAP_CONTENT, Gravity.CENTER_HORIZONTAL).apply { topMargin = ui.dp(194) })
            setOnClickListener { if (!Drive.allowed(a)) settings(SetupActivity.PERMISSIONS) else SportActivity.open(a) }
            chime = ChimeKey(a, night)
            addView(chime, FrameLayout.LayoutParams(ui.dp(88), ui.dp(70), Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM))
        }
        board.put(face, 426, 18, 726, 308)

        // The milestone at the roadside, with the trip painted on it.
        val stone = if (sky == Sky.NIGHT) Color.rgb(28, 28, 30) else Color.rgb(34, 32, 30)
        val trip = ui.column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            tripTitle = words(23f, stone, Type.signBold)
            tripKm = words(46f, stone, Type.signBold)
            tripTime = words(25f, stone)
            tripNote = words(20f, stone).apply { maxLines = 2; gravity = Gravity.CENTER }
            addView(tripTitle, LinearLayout.LayoutParams(WRAP_CONTENT, ui.dp(28)).apply { topMargin = ui.dp(38) })
            addView(tripKm, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = ui.dp(20) })
            addView(tripTime, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = ui.dp(6) })
            addView(tripNote, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = ui.dp(8) })
            setPadding(ui.dp(6), 0, ui.dp(6), 0)
            tripTaps()
        }
        board.put(trip, 16, 342, 184, 590)

        val dock = dock(Apps.SHORTCUTS, true).apply { background = ui.shape(GLASS, 20); setPadding(ui.dp(6), ui.dp(5), ui.dp(6), ui.dp(5)) }
        board.put(dock, 16, 614, 1264, 702)

        entering = listOf(time to UP, face to UP, panel to LEFT, cassette to LEFT, song to LEFT, bar!! to LEFT, before to LEFT, playKey to LEFT, after to LEFT, trip to STAY, dock to DOWN)
        return board
    }

    /** The cards come in one after the other, and the needle sweeps once around the dial, as in many cars at the start. */
    private fun enter() {
        entering.forEachIndexed { i, (v, from) ->
            v.alpha = 0f
            when (from) { UP -> v.translationY = -ui.dp(150).toFloat(); DOWN -> v.translationY = ui.dp(110).toFloat(); LEFT -> v.translationX = -ui.dp(240).toFloat() }
            v.animate().alpha(1f).translationX(0f).translationY(0f).setStartDelay(150L + i * 70).setDuration(620).setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
        }
    }

    private fun LinearLayout.tripTaps() {
        setOnClickListener { startActivity(Intent(this@HomeActivity, TripsActivity::class.java)) }
        setOnLongClickListener {
            Drive.newTrip(this@HomeActivity)
            refresh()
            toast("New drive started")
            true
        }
    }

    private fun directions() {
        val a = Apps.role(this, Apps.NAVIGATION)
        if (a == null) settings(SetupActivity.APPS) else open(a)
    }

    /** Split-screen has no room for the road: plain cards with speed, trip, music and directions. */
    private fun build(wide: Int, high: Int): View {
        val showAll = high >= 480
        val right = ui.column()
        val speed = speedRow()
        if (showAll) right.addView(speed, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1.05f))
        right.addView(musicCard(), LinearLayout.LayoutParams(MATCH_PARENT, 0, 1.25f).apply { topMargin = if (showAll) ui.dp(12) else 0 })
        val map = mapCard()
        if (showAll) right.addView(map, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = ui.dp(12) })
        return ui.column().apply {
            setBackgroundColor(ui.look.back)
            setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
            addView(right, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(dock(if (wide >= 900) Apps.SHORTCUTS else if (wide >= 600) 3 else 1, false), LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(92)).apply { topMargin = ui.dp(12) })
        }
    }

    private fun card() = ui.column().apply {
        background = ui.shape(ui.look.card)
        setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(12))
        gravity = Gravity.CENTER_VERTICAL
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
            tripTaps()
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
            setOnClickListener { directions() }
        }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { leftMargin = ui.dp(12) })
    }

    private fun dock(slots: Int, glass: Boolean) = ui.line().apply {
        val accent = if (glass) Store.accent(this@HomeActivity).colour(true) else ui.look.accent
        fun add(v: View) = addView(v, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { leftMargin = if (childCount == 0) 0 else ui.dp(10) })
        fun key(label: String, icon: View) = ui.column().apply {
            gravity = Gravity.CENTER
            background = ui.touch(if (glass) Color.TRANSPARENT else ui.look.card)
            addView(icon, LinearLayout.LayoutParams(ui.dp(42), ui.dp(42)))
            addView(ui.oneLine(ui.text(label, 16f, if (glass) Color.WHITE else ui.look.text)).apply { gravity = Gravity.CENTER; setPadding(ui.dp(4), ui.dp(4), ui.dp(4), 0) })
        }
        Apps.shortcuts(this@HomeActivity).take(slots).forEach { a ->
            
            // Our own line icons where we know what an app is for, in one style with the rest. Other apps keep theirs.
            val own = if (!glass) null else when {
                a == Apps.role(this@HomeActivity, Apps.MUSIC) -> Glyph.NOTE
                a == Apps.role(this@HomeActivity, Apps.HEADUNIT) -> Glyph.CAR
                a.pkg == "com.hcn.autoradio" -> Glyph.RADIO
                a.pkg == "com.hcn.autosetting" -> Glyph.WHEEL
                a.pkg == "com.android.settings" -> Glyph.GEAR
                else -> null
            }
            add(key(a.label, if (own != null) GlyphView(this@HomeActivity, own, Color.WHITE) else ImageView(this@HomeActivity).apply { setImageDrawable(Apps.icon(this@HomeActivity, a)) }).apply { setOnClickListener { open(a) } })
        }
        add(key("All apps", GlyphView(this@HomeActivity, Glyph.GRID, accent)).apply { setOnClickListener { startActivity(Intent(this@HomeActivity, AppsActivity::class.java)) } })
        add(key("Raah settings", GlyphView(this@HomeActivity, Glyph.SLIDERS, accent)).apply { setOnClickListener { settings(SetupActivity.NAME) } })
    }

    // ------------------------------------------------------------ live values

    private fun set(t: TextView?, s: String) { if (t != null && t.text.toString() != s) t.text = s }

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
            else -> Drive.waiting()
        })
        chime.refresh()
        road?.drive(v)
        dial?.show(v?.let { matched(it, match) }, Chime.limit(this))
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
            set(artist, if (playing) "Song details not available" else "Tap for the music screen")
        } else {
            set(title, s.title)
            set(artist, s.artist ?: "")
        }
        tape?.let { set(it.title, s?.title ?: ""); set(it.artist, s?.artist ?: "") }
        art?.visibility = if (s?.art != null) View.VISIBLE else View.GONE
        if (s?.art != null) art?.setImageBitmap(s.art)
        // The little road on the full home screen only shows the time; the music screen is where a song can be dragged.
        bar?.show(s?.positionMs, s?.lengthMs, road == null && s?.canSeek ?: false)
        tape?.show(playing, s?.positionMs, s?.lengthMs)
        tape?.contentDescription = "Music. ${title.text}. Opens the music screen."
        val mood = Moods.of(this, s?.title, s?.artist)?.mood ?: Mood.CALM
        tape?.mood = mood
        // On the move the waves keep to their slow pace.
        road?.let { it.music(playing, if (Drive.moving()) Mood.CALM else mood, Store.accent(this).colour(true)) }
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
        startActivity(Intent(this, MusicActivity::class.java))
    }

    private fun open(a: AppEntry) { if (!Apps.open(this, a)) toast("${a.label} could not be opened") }
    private fun settings(page: Int) = startActivity(Intent(this, SetupActivity::class.java).putExtra(SetupActivity.PAGE, page))
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    companion object {
        private val GLASS = Color.argb(200, 13, 19, 25)
        private val BARS = mapOf(Sky.DAY to Color.rgb(188, 207, 226), Sky.DUSK to Color.rgb(226, 214, 204), Sky.NIGHT to Color.rgb(24, 38, 58))
        private const val STAY = 0
        private const val UP = 1
        private const val DOWN = 2
        private const val LEFT = 3
    }
}

/** A plain motorway sign: a blue board with a white line along its edge. */
class SignPanel(sky: Sky) : android.graphics.drawable.Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blue = when (sky) { Sky.DAY -> Color.rgb(20, 74, 140); Sky.DUSK -> Color.rgb(34, 64, 112); Sky.NIGHT -> Color.rgb(16, 52, 100) }
    private val edge = if (sky == Sky.NIGHT) Color.rgb(196, 204, 214) else Color.rgb(238, 241, 244)
    override fun draw(c: Canvas) {
        val b = bounds
        p.style = Paint.Style.FILL
        p.color = Color.rgb(112, 118, 124); c.drawRoundRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), 18f, 18f, p)
        p.color = blue; c.drawRoundRect(b.left + 2f, b.top + 2f, b.right - 2f, b.bottom - 2f, 16f, 16f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 3f; p.color = edge
        c.drawRoundRect(b.left + 7.5f, b.top + 7.5f, b.right - 7.5f, b.bottom - 7.5f, 12f, 12f, p)
    }
    override fun setAlpha(a: Int) = Unit
    override fun setColorFilter(f: android.graphics.ColorFilter?) = Unit
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}

enum class Glyph { PLAY, PAUSE, NEXT, PREVIOUS, NEEDLE, GRID, SLIDERS, NOTE, CAR, RADIO, WHEEL, GEAR }

/** Our own simple icons. */
class GlyphView(c: android.content.Context, glyph: Glyph, colour: Int) : View(c) {
    var glyph = glyph
        set(v) { if (field != v) { field = v; invalidate() } }
    var angle = 0f
        set(v) { if (field != v) { field = v; invalidate() } }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colour }
    private val path = Path()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colour; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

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
            Glyph.NOTE -> {
                c.drawCircle(-s * 0.5f, s * 0.62f, s * 0.28f, fill); c.drawCircle(s * 0.52f, s * 0.42f, s * 0.28f, fill)
                path.moveTo(-s * 0.26f, s * 0.6f); path.lineTo(-s * 0.26f, -s * 0.66f); path.lineTo(s * 0.76f, -s * 0.88f); path.lineTo(s * 0.76f, s * 0.4f)
                draw(c, s)
            }
            Glyph.CAR -> {
                path.moveTo(-s * 0.95f, s * 0.5f); path.lineTo(-s * 0.95f, s * 0.02f); path.lineTo(-s * 0.66f, -s * 0.1f); path.lineTo(-s * 0.42f, -s * 0.62f); path.lineTo(s * 0.42f, -s * 0.62f)
                path.lineTo(s * 0.66f, -s * 0.1f); path.lineTo(s * 0.95f, s * 0.02f); path.lineTo(s * 0.95f, s * 0.5f); path.close(); path.moveTo(-s * 0.66f, -s * 0.1f); path.lineTo(s * 0.66f, -s * 0.1f)
                draw(c, s); c.drawCircle(-s * 0.56f, s * 0.2f, s * 0.11f, fill); c.drawCircle(s * 0.56f, s * 0.2f, s * 0.11f, fill)
            }
            Glyph.RADIO -> {
                path.addRoundRect(-s * 0.95f, -s * 0.3f, s * 0.95f, s * 0.8f, s * 0.16f, s * 0.16f, Path.Direction.CW); path.addCircle(-s * 0.42f, s * 0.25f, s * 0.25f, Path.Direction.CW)
                path.moveTo(-s * 0.55f, -s * 0.3f); path.lineTo(s * 0.55f, -s * 0.85f); path.moveTo(s * 0.12f, s * 0.1f); path.lineTo(s * 0.62f, s * 0.1f); path.moveTo(s * 0.12f, s * 0.42f); path.lineTo(s * 0.62f, s * 0.42f)
                draw(c, s)
            }
            Glyph.WHEEL -> {
                path.addCircle(0f, 0f, s * 0.88f, Path.Direction.CW); path.addCircle(0f, 0f, s * 0.22f, Path.Direction.CW)
                path.moveTo(-s * 0.22f, 0f); path.lineTo(-s * 0.86f, -s * 0.1f); path.moveTo(s * 0.22f, 0f); path.lineTo(s * 0.86f, -s * 0.1f); path.moveTo(0f, s * 0.22f); path.lineTo(0f, s * 0.88f)
                draw(c, s)
            }
            Glyph.GEAR -> {
                path.addCircle(0f, 0f, s * 0.55f, Path.Direction.CW); path.addCircle(0f, 0f, s * 0.18f, Path.Direction.CW)
                for (i in 0..7) { val a = i * Math.PI / 4; val x = Math.cos(a).toFloat() * s; val y = Math.sin(a).toFloat() * s; path.moveTo(x * 0.6f, y * 0.6f); path.lineTo(x * 0.9f, y * 0.9f) }
                draw(c, s)
            }
            Glyph.GRID -> for (i in -1..1) for (j in -1..1) c.drawCircle(i * s * 0.68f, j * s * 0.68f, s * 0.22f, fill)
            Glyph.SLIDERS -> for (i in -1..1) {
                val y = i * s * 0.66f
                c.drawRoundRect(-s * 0.9f, y - s * 0.07f, s * 0.9f, y + s * 0.07f, s * 0.07f, s * 0.07f, fill)
                c.drawCircle(if (i == 0) s * 0.38f else -s * 0.36f, y, s * 0.24f, fill)
            }
        }
        c.restore()
    }

    private fun draw(c: Canvas, s: Float) { line.strokeWidth = s * 0.15f; c.drawPath(path, line) }
}

/** With [road] the line is a gently winding little road and the song drives along it. Song progress. It can be dragged only if the music app really supports it, which Bluetooth on this unit does not. */
class ProgressView(c: android.content.Context, private val look: Look, private val road: Boolean = false, private val onSeek: (Long) -> Unit) : View(c) {
    private var at: Long? = null
    private var length: Long? = null
    private var canSeek = false
    private val d = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = (if (road) 18 else 15) * resources.displayMetrics.scaledDensity; color = look.soft }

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
        if (road) return winding(c, left, right, x, y)
        fill.color = look.raised
        c.drawRoundRect(left, y - 3 * d, right, y + 3 * d, 3 * d, 3 * d, fill)
        fill.color = look.accent
        c.drawRoundRect(left, y - 3 * d, x, y + 3 * d, 3 * d, 3 * d, fill)
        if (canSeek) c.drawCircle(x, y, 9 * d, fill)
    }

    private val way = Path()
    private val asphalt = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private var drawn = 0f

    private fun winding(c: Canvas, left: Float, right: Float, x: Float, y: Float) {
        val wide = (height * 0.24f).coerceIn(5 * d, 11 * d)
        fun at(px: Float) = y - (height - wide * 2.2f) / 2 * sin((px - left) / (right - left) * 3 * Math.PI).toFloat()
        if (drawn != right) { drawn = right; way.reset(); way.moveTo(left, at(left)); for (i in 1..40) { val px = left + (right - left) * i / 40; way.lineTo(px, at(px)) } }
        asphalt.strokeWidth = wide
        asphalt.color = Color.argb(70, 255, 255, 255); c.drawPath(way, asphalt)
        c.save(); c.clipRect(0f, 0f, x, height.toFloat()); asphalt.color = look.accent; c.drawPath(way, asphalt); c.restore()
        fill.color = Color.WHITE; c.drawCircle(x, at(x), wide * 0.95f, fill)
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
