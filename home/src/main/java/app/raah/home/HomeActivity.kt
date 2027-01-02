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
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import kotlin.math.sin
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** The home screen. */
class HomeActivity : Activity() {
    private lateinit var ui: Ui
    private val handler = Handler(Looper.getMainLooper())
    private var builtFor = ""
    private var ticks = 0
    private var builtLite = true

    // The full screen: the capsule's parts. Split-screen has plain cards with these texts instead.
    private var deck: Deck? = null
    private var stage: Stage? = null
    private var cockpit: CockpitView? = null
    private var bays: Map<Part, Bay> = emptyMap()
    private var gallery: Gallery? = null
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
        // The manifest switches the graphics chip off for this screen. With Lite mode off, movement is smoother with it.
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
        Drive.askAgain()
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
        if (gallery != null) return closeGallery()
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
        val full = cfg.screenWidthDp >= 900 && cfg.screenHeightDp >= 560
        // The glass is dark by day and by night, so only the plain cards follow the time of day.
        val key = "${if (full) Store.accent(this).key else look.toString()} ${cfg.screenWidthDp}x${cfg.screenHeightDp} ${Store.choices(this)} ${Apps.all(this).hashCode()}"
        if (key == builtFor) return
        builtFor = key
        ui = Ui(this, if (full) Look(true, Store.accent(this).colour(true)) else look)
        deck = null; stage = null; cockpit = null; bays = emptyMap(); gallery = null; art = null; bar = null
        val bars = if (full) BARS else look.back
        window.statusBarColor = bars
        window.navigationBarColor = bars
        window.decorView.systemUiVisibility = if (look.night || full) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        setContentView(if (full) glass() else build(cfg.screenWidthDp, cfg.screenHeightDp))
        refresh()
        // Once after the start, like the needles in many cars.
        if (fresh && full && Moving.allowed) stage?.post { cockpit?.greet(); bays.values.forEach { (it.piece as? SpeedGauge)?.greet() } }
        fresh = false
    }

    // ------------------------------------------------------------ building the screen

    private var fresh = true

    private val actions = object : Deck.Actions {
        override fun sport() { if (!Drive.allowed(this@HomeActivity)) settings(SetupActivity.PERMISSIONS) else SportActivity.open(this@HomeActivity) }
        override fun drives(page: Int) = this@HomeActivity.drives(page)
        override fun directions() = this@HomeActivity.directions()
        override fun map() = startActivity(Intent(this@HomeActivity, MapActivity::class.java))
        override fun music() = openMusic()
        override fun playPause() { this@HomeActivity.playPause() }
        override fun playing() = wanted ?: (Music.song(this@HomeActivity)?.playing ?: false)
        override fun swipe(part: Part, step: Int) {
            val now = bays.getValue(part).widget
            put(part, Widget.next(now, step, other(part)), step)
        }
        override fun choose(part: Part) {
            if (Drive.moving()) toast("Swipe to change it. The list opens when the car stands still.") else openGallery(part)
        }
    }

    /** What the other round part shows, if it can be seen. The wide map lies over the right one. */
    private fun other(part: Part): Widget? = when (part) {
        Part.LEFT -> bays.getValue(Part.RIGHT).takeIf { it.visibility == View.VISIBLE }?.widget
        Part.RIGHT -> bays.getValue(Part.LEFT).widget
        Part.MIDDLE -> null
    }

    /** The glass capsule with its three parts, and the row of buttons below it. */
    private fun glass(): View {
        val a = this
        val d = Deck(a, Store.accent(a).colour(true), Store.lite(a), actions)
        val keys = Keys.all(a)
        val s = Stage(a)
        deck = d; stage = s; led = false
        cockpit = CockpitView(a, d.accent, keys.map { Keys.colour(a, it.light) }, d.lite).also { s.fill(it) }
        bays = Part.values().associateWith { Bay(d, it) }
        s.put(bays.getValue(Part.LEFT), 82, 112, 442, 472)
        s.put(bays.getValue(Part.RIGHT), 838, 112, 1198, 472)
        s.put(bays.getValue(Part.MIDDLE), 478, 88, 802, 498)
        var left = Store.widget(a, Part.LEFT)
        val right = Store.widget(a, Part.RIGHT)
        if (left == right) left = Widget.next(left, 1, null)
        for ((p, w) in listOf(Part.LEFT to left, Part.RIGHT to right, Part.MIDDLE to Store.widget(a, Part.MIDDLE))) bays.getValue(p).show(w, Gauge.make(w, d))
        settle()
        keys.forEachIndexed { i, k -> CockpitView.keyBox(i, keys.size).let { s.put(key(i, k), it.left.toInt(), it.top.toInt(), it.right.toInt(), it.bottom.toInt()) } }
        return s
    }

    private fun key(i: Int, k: Key) = ui.column().apply {
        gravity = Gravity.CENTER
        background = ui.touch(Color.TRANSPARENT, 20)
        addView(Keys.icon(this@HomeActivity, k), LinearLayout.LayoutParams(ui.dp(46), ui.dp(46)))
        addView(ui.oneLine(ui.text(Keys.label(this@HomeActivity, k), 18f)).apply { typeface = Type.glass; includeFontPadding = false; gravity = Gravity.CENTER; setPadding(ui.dp(4), ui.dp(8), ui.dp(4), 0) })
        setOnClickListener { press(i, k) }
        setOnLongClickListener { KeysActivity.open(this@HomeActivity, i); true }
    }

    private fun press(i: Int, k: Key) = when (k.id) {
        Keys.DIRECTIONS -> directions()
        Keys.MAP -> actions.map()
        Keys.MUSIC -> openMusic()
        Keys.DRIVES -> drives(TripsActivity.DRIVE)
        Keys.SPORT -> actions.sport()
        Keys.SETTINGS -> settings(SetupActivity.NAME)
        Keys.APPS -> startActivity(Intent(this, AppsActivity::class.java))
        else -> Keys.app(this, k)?.let { open(it) } ?: KeysActivity.open(this, i)
    }

    /** Shows [w] in [part] and remembers it. */
    private fun put(part: Part, w: Widget, step: Int) {
        val d = deck ?: return
        // The right part may be hidden below the wide map. If the left one takes its widget, the two change places.
        val right = bays.getValue(Part.RIGHT); val left = bays.getValue(Part.LEFT).widget
        if (part == Part.LEFT && w == right.widget && left != w) { Store.putWidget(this, Part.RIGHT, left); right.show(left, Gauge.make(left, d), 0) }
        if (w != Widget.TURN) Store.putWidget(this, part, w)
        // The wide map covers the right part, so that one can only come back with a narrow middle.
        val wider = part == Part.MIDDLE && (w == Widget.WIDE || bays.getValue(part).widget == Widget.WIDE)
        bays.getValue(part).show(w, Gauge.make(w, d), if (wider) 0 else step)
        settle()
        refresh()
    }

    /** The middle part is as wide as what it shows, and only one place has a play button. */
    private fun settle() {
        val middle = bays.getValue(Part.MIDDLE); val right = bays.getValue(Part.RIGHT)
        val wide = middle.widget == Widget.WIDE
        (middle.layoutParams as Stage.Spot).apply { l = if (wide) 452f else 478f; r = if (wide) 1222f else 802f }
        right.visibility = if (wide) View.GONE else View.VISIBLE
        middle.requestLayout()
        (middle.piece as? SongPanel)?.ownPlay = bays.getValue(Part.LEFT).widget != Widget.MUSIC && right.widget != Widget.MUSIC
    }

    private var led = false
    /**
     * While Raah leads the way, the next turn takes the middle and the map the right, unless the wide map already shows
     * both. Nothing of this is saved, and afterwards the owner's own widgets are back. Swiping works all the time.
     */
    private fun lead() {
        val d = deck ?: return
        if (Guide.active == led) return
        led = Guide.active
        closeGallery()
        fun show(part: Part, w: Widget) = bays.getValue(part).let { if (it.widget != w) it.show(w, Gauge.make(w, d), 0) }
        val left = bays.getValue(Part.LEFT).widget; val middle = bays.getValue(Part.MIDDLE).widget; val right = bays.getValue(Part.RIGHT).widget
        if (led) { if (middle != Widget.WIDE) { show(Part.MIDDLE, Widget.TURN); if (left != Widget.MAP) show(Part.RIGHT, Widget.MAP) } }
        else {
            if (middle == Widget.TURN) show(Part.MIDDLE, Store.widget(this, Part.MIDDLE))
            val own = Store.widget(this, Part.RIGHT)
            if (right == Widget.MAP && own != left) show(Part.RIGHT, own)
        }
        settle()
    }

    private fun openGallery(part: Part) {
        val d = deck ?: return
        closeGallery()
        val bay = bays.getValue(part)
        gallery = Gallery(d, part, bay.widget, other(part), { Gauge.make(it, d) }) { w -> closeGallery(); if (w != null && w != bay.widget) put(part, w, 0) }.also { stage?.put(it, 60, 92, 1220, 492) }
    }

    private fun closeGallery() { gallery?.let { stage?.removeView(it) }; gallery = null }

    private fun drives(page: Int) = startActivity(Intent(this, TripsActivity::class.java).putExtra(TripsActivity.PAGE, page))

    private fun LinearLayout.tripTaps() {
        setOnClickListener { drives(TripsActivity.DRIVE) }
        setOnLongClickListener {
            Drive.newTrip(this@HomeActivity)
            refresh()
            toast("New drive started")
            true
        }
    }

    private fun directions() {
        startActivity(Intent(this, MapActivity::class.java).putExtra(MapActivity.SEARCH, !Guide.active))
    }

    /** Split-screen has no room for the capsule: plain cards with speed, trip, music and directions. */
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
            addView(dock(if (wide >= 900) Apps.SHORTCUTS else if (wide >= 600) 3 else 1), LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(92)).apply { topMargin = ui.dp(12) })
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

    /** The live map opens the full map. Directions opens it with the search, or with the way while there is one. */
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

    private fun dock(slots: Int) = ui.line().apply {
        fun add(v: View) = addView(v, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { leftMargin = if (childCount == 0) 0 else ui.dp(10) })
        fun key(label: String, icon: View) = ui.column().apply {
            gravity = Gravity.CENTER
            background = ui.touch(ui.look.card)
            addView(icon, LinearLayout.LayoutParams(ui.dp(42), ui.dp(42)))
            addView(ui.oneLine(ui.text(label, 16f)).apply { gravity = Gravity.CENTER; setPadding(ui.dp(4), ui.dp(4), ui.dp(4), 0) })
        }
        Apps.shortcuts(this@HomeActivity).take(slots).forEach { a -> add(key(a.label, ImageView(this@HomeActivity).apply { setImageDrawable(Apps.icon(this@HomeActivity, a)) }).apply { setOnClickListener { open(a) } }) }
        add(key("All apps", GlyphView(this@HomeActivity, Glyph.GRID, ui.look.accent)).apply { setOnClickListener { startActivity(Intent(this@HomeActivity, AppsActivity::class.java)) } })
        add(key("Raah settings", GlyphView(this@HomeActivity, Glyph.SLIDERS, ui.look.accent)).apply { setOnClickListener { settings(SetupActivity.NAME) } })
    }

    // ------------------------------------------------------------ live values

    private fun set(t: TextView?, s: String) { if (t != null && t.text.toString() != s) t.text = s }

    private fun refresh() {
        if (wanted != null && (Music.song(this)?.playing == wanted || ticks - wantedAt > 7)) wanted = null
        if (stage != null) {
            lead()
            cockpit?.show(Drive.speed()?.let { matched(it, Store.speedMatch(this)) })
            bays.values.forEach { if (it.visibility == View.VISIBLE) it.piece.refresh() }
            return
        }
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
        val card = TripCard.now(this)
        set(tripTitle, card.title)
        set(tripKm, card.distance)
        set(tripTime, card.time)
        set(tripNote, card.note)

        val h = Drive.heading()
        needle.angle = h ?: 0f
        needle.alpha = if (h == null) 0.45f else 1f
        set(heading, if (Guide.active) Guide.says(this) else (if (h != null) "Heading ${compass(h)}. " else "") + "Tap to choose a place")

        refreshMusic()
    }

    private fun refreshMusic() {
        val s = Music.song(this)
        val playing = s?.playing ?: false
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
        art?.visibility = if (s?.art != null) View.VISIBLE else View.GONE
        if (s?.art != null) art?.setImageBitmap(s.art)
        bar?.show(s?.positionMs, s?.lengthMs, s?.canSeek ?: false)
    }

    private fun playPause() {
        val want = !(wanted ?: (Music.song(this)?.playing ?: false))
        wanted = want
        wantedAt = ticks
        Music.setPlaying(this, want)
        refresh()
    }

    private fun openMusic() {
        if (!Music.hasAccess(this)) return settings(SetupActivity.PERMISSIONS)
        startActivity(Intent(this, MusicActivity::class.java))
    }

    private fun open(a: AppEntry) { if (!Apps.open(this, a)) toast("${a.label} could not be opened") }
    private fun settings(page: Int) = startActivity(Intent(this, SetupActivity::class.java).putExtra(SetupActivity.PAGE, page))
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    companion object {
        private val BARS = Color.rgb(20, 22, 26)
    }
}

enum class Glyph { PLAY, PAUSE, NEXT, PREVIOUS, NEEDLE, GRID, SLIDERS, NOTE, CAR, RADIO, WHEEL, GEAR, PIN, ROAD }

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
            Glyph.PIN -> {
                path.moveTo(0f, s * 0.95f); path.cubicTo(-s * 0.3f, s * 0.5f, -s * 0.72f, s * 0.15f, -s * 0.72f, -s * 0.25f)
                path.cubicTo(-s * 0.72f, -s * 1.2f, s * 0.72f, -s * 1.2f, s * 0.72f, -s * 0.25f); path.cubicTo(s * 0.72f, s * 0.15f, s * 0.3f, s * 0.5f, 0f, s * 0.95f); path.close()
                draw(c, s); c.drawCircle(0f, -s * 0.26f, s * 0.22f, line)
            }
            Glyph.ROAD -> {
                path.moveTo(-s * 0.3f, -s * 0.85f); path.lineTo(-s * 0.85f, s * 0.85f); path.moveTo(s * 0.3f, -s * 0.85f); path.lineTo(s * 0.85f, s * 0.85f)
                path.moveTo(0f, -s * 0.8f); path.lineTo(0f, -s * 0.5f); path.moveTo(0f, -s * 0.15f); path.lineTo(0f, s * 0.2f); path.moveTo(0f, s * 0.5f); path.lineTo(0f, s * 0.85f)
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
