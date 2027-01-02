package app.raah.home

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

/** The full map: where the car is, a search that needs no internet, and directions, by Raah itself or by the owner's navigation app. */
class MapActivity : Activity() {
    private class Chosen(val name: String, val context: String, val at: Spot)

    private lateinit var ui: Ui
    private lateinit var map: RoadMapView
    private lateinit var status: TextView
    private lateinit var back: TextView
    private lateinit var panel: LinearLayout
    private lateinit var field: EditText
    private lateinit var results: LinearLayout
    private lateinit var resultsNote: TextView
    private lateinit var chosenCard: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private var chosen: Chosen? = null
    /** Held only while the search is open, because it takes about 6 MB. Used on the map thread. */
    @Volatile private var places: MapFile.PlaceSearch? = null
    @Volatile private var asked = 0
    private var wasMoving = false

    private val tick = object : Runnable {
        override fun run() {
            if (Look.now(this@MapActivity) != ui.look) { recreate(); return }
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this, Look.now(this))
        Look.dim(this, ui.look.night)
        window.statusBarColor = ui.look.back
        window.navigationBarColor = ui.look.back
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        map = RoadMapView(this, ui.look, true).apply {
            smooth = true
            carHeight = 0.66f
            aheadUp = Store.on(this@MapActivity, "map.aheadUp", true)
            contentDescription = "Map"
            onMoved = { refresh() }
            onHold = { choose(Chosen("Point on the map", "", it), false) }
        }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(ui.look.back)
            addView(map, MATCH_PARENT, MATCH_PARENT)
            addView(buttons(), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(chosenCard(), FrameLayout.LayoutParams(ui.dp(560), WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply { setMargins(ui.dp(14), 0, ui.dp(14), ui.dp(14)) })
            addView(banner(), FrameLayout.LayoutParams(ui.dp(374), ui.dp(160)).apply { setMargins(ui.dp(14), ui.dp(96), 0, 0) })
            addView(guideCard(), FrameLayout.LayoutParams(ui.dp(560), WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply { setMargins(ui.dp(14), 0, ui.dp(14), ui.dp(14)) })
            addView(searchPanel(), FrameLayout.LayoutParams(minOf(ui.dp(640), resources.displayMetrics.widthPixels), MATCH_PARENT))
        })
        savedInstanceState?.getDoubleArray("chosen")?.let { p ->
            choose(Chosen(savedInstanceState.getString("name") ?: "", savedInstanceState.getString("context") ?: "", Spot(p[0], p[1])), false)
        }
        Drive.listen(this)
        if (savedInstanceState == null && intent.getBooleanExtra(SEARCH, false)) map.post { openSearch() }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        chosen?.let { out.putDoubleArray("chosen", doubleArrayOf(it.at.x, it.at.y)); out.putString("name", it.name); out.putString("context", it.context) }
    }

    override fun onStart() { super.onStart(); handler.removeCallbacks(tick); handler.post(tick) }
    override fun onStop() { handler.removeCallbacks(tick); super.onStop() }
    override fun onDestroy() { places = null; Maps.forget(); super.onDestroy() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        @Suppress("DEPRECATION")
        when {
            panel.visibility == View.VISIBLE -> closeSearch()
            chosen != null -> { clearChosen(); map.follow() }
            else -> super.onBackPressed()
        }
    }

    // ------------------------------------------------------------ the map's own buttons

    private fun buttons() = FrameLayout(this).apply {
        val gap = ui.dp(14)
        addView(ui.line().apply {
            addView(ui.button("Back") { finish() }, LinearLayout.LayoutParams(ui.dp(120), ui.dp(68)))
            addView(ui.button("Search places") { openSearch() }, LinearLayout.LayoutParams(ui.dp(250), ui.dp(68)).apply { leftMargin = ui.dp(10) })
            status = ui.text("", 19f).apply { background = ui.shape(ui.look.card, 12); setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8)) }
            addView(status, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = ui.dp(12) })
        }, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(gap, gap, gap, 0) })

        addView(ui.column().apply {
            fun add(label: String, says: String, tap: (TextView) -> Unit): TextView {
                val b = ui.button(label) {}
                b.contentDescription = says
                b.setOnClickListener { tap(b) }
                addView(b, LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(68)).apply { topMargin = ui.dp(10) })
                return b
            }
            add("+", "Zoom in") { map.zoomBy(0.8) }.textSize = 30f
            add("–", "Zoom out") { map.zoomBy(-0.8) }.textSize = 30f
            add(if (map.aheadUp) "Ahead up" else "North up", "Turn the map") {
                map.aheadUp = !map.aheadUp
                Store.putOn(this@MapActivity, "map.aheadUp", map.aheadUp)
                it.text = if (map.aheadUp) "Ahead up" else "North up"
                if (map.following) map.follow()
            }
            back = add("My car", "Back to my car") { if (map.hasPosition) map.follow() else toast(gpsNote()) }
        }, FrameLayout.LayoutParams(ui.dp(140), WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin = gap })

        // The map data's licence asks for this credit on the map itself.
        addView(ui.text(Maps.CREDIT, 14f, ui.look.soft).apply {
            // A large target around a small line of text.
            background = android.graphics.drawable.InsetDrawable(ui.shape(ui.look.card, 6), 0, ui.dp(38), 0, 0)
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
            setPadding(ui.dp(12), 0, ui.dp(12), ui.dp(4))
            minHeight = ui.dp(64)
            setOnClickListener { credits() }
        }, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.END))
    }

    private fun credits() {
        AlertDialog.Builder(this).setTitle("Map data").setMessage(CREDITS).setPositiveButton("Close", null).show()
    }

    private fun gpsNote() = when {
        !Drive.allowed(this) -> "Location is not allowed for Raah"
        !Drive.hasGps(this) -> "GPS not available"
        !Drive.isOn(this) -> "Location is switched off"
        else -> "Waiting for GPS"
    }

    private fun refresh() {
        val note = if (!map.available) "Map not available" else if (!map.hasPosition) gpsNote() else Drive.speed()?.let { "${matched(it, Store.speedMatch(this))} km/h" } ?: gpsNote()
        if (status.text.toString() != note) status.text = note
        ui.choose(back, !map.following)
        val moving = Drive.moving()
        if (moving != wasMoving) { wasMoving = moving; if (panel.visibility == View.VISIBLE) typing() }
        chosen?.let { if (wayFor !== it && Drive.location != null) askWay(it, false); showDistance(it) }
        val leading = Guide.active
        show(banner, leading && chosen == null); show(guideCard, leading && chosen == null)
        if (!leading) return
        banner.refresh()
        val a = Guide.ahead()
        val name = Guide.goal?.name ?: ""
        if (guideName.text.toString() != name) guideName.text = name
        val doing = Guide.note(this)
        val s = if (a == null || doing.isNotEmpty()) doing else "${timeLeft(a.seconds)}, ${turnDistance(a.left)}. There at about ${Guide.arrival(this, a)}, without traffic"
        if (guideNote.text.toString() != s) guideNote.text = s
    }
    private fun show(v: View, on: Boolean) { val to = if (on) View.VISIBLE else View.GONE; if (v.visibility != to) v.visibility = to }

    // ------------------------------------------------------------ on the way

    private lateinit var banner: TurnBanner
    private lateinit var guideCard: LinearLayout
    private lateinit var guideName: TextView
    private lateinit var guideNote: TextView

    private fun banner() = TurnBanner(this).apply { banner = this; visibility = View.GONE }

    private fun guideCard() = ui.column().apply {
        guideCard = this
        visibility = View.GONE
        background = ui.shape(ui.look.card)
        isClickable = true
        setPadding(ui.dp(20), ui.dp(14), ui.dp(20), ui.dp(14))
        guideName = ui.oneLine(ui.text("", 25f, bold = true)); guideNote = ui.oneLine(ui.text("", 18f, ui.look.soft))
        addView(guideName); addView(guideNote)
        addView(ui.line().apply {
            val end = ui.button("End") {}
            lateinit var taps: EndTaps
            taps = EndTaps { end.text = if (taps.armed) END_AGAIN else "End"; refresh() }
            end.setOnClickListener { taps.tap(this@MapActivity) }
            addView(end, LinearLayout.LayoutParams(0, ui.dp(72), 1.3f))
            val voice = ui.button("") {}
            fun say() { voice.text = if (Talk.on(this@MapActivity)) "Voice is on" else "Voice is off"; ui.choose(voice, Talk.on(this@MapActivity)) }
            voice.setOnClickListener { Store.putOn(this@MapActivity, "guide.voice", !Talk.on(this@MapActivity)); say() }
            say()
            addView(voice, LinearLayout.LayoutParams(0, ui.dp(72), 1f).apply { leftMargin = ui.dp(10) })
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(12) })
    }

    /** Raah leads the way from here, and the home screen shows the next turn. */
    private fun go() {
        val p = chosen ?: return
        if (!Drive.allowed(this)) return toast("Allow location for Raah first, in Raah settings, Permissions")
        Guide.start(this, Guide.Goal(p.name, p.context, p.at))
        finish()
    }

    // ------------------------------------------------------------ search

    private fun searchPanel() = ui.column().apply {
        panel = this
        visibility = View.GONE
        setBackgroundColor(ui.look.back)
        setPadding(ui.dp(14), ui.dp(14), ui.dp(14), 0)
        isClickable = true
        field = EditText(this@MapActivity).apply {
            hint = "Town, area, road or place"
            textSize = 22f
            setTextColor(ui.look.text)
            setHintTextColor(ui.look.soft)
            background = ui.shape(ui.look.card)
            setPadding(ui.dp(18), 0, ui.dp(18), 0)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            // Without this, Android covers the whole screen with the text box in landscape and hides the results.
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
            filters = arrayOf(InputFilter.LengthFilter(60))
            setOnEditorActionListener { _, _, _ -> keyboard(false); true }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: Editable?) = look(s.toString())
            })
        }
        addView(ui.line().apply {
            addView(field, LinearLayout.LayoutParams(0, ui.dp(68), 1f))
            addView(ui.button("Close") { closeSearch() }, LinearLayout.LayoutParams(ui.dp(120), ui.dp(68)).apply { leftMargin = ui.dp(10) })
        })
        addView(ui.grid(GROUPS.map { (label, kind) -> ui.button(label) { nearby(label, kind) } }, 4), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(10) })
        resultsNote = ui.text("", 18f, ui.look.soft)
        addView(resultsNote)
        results = ui.column()
        addView(ScrollView(this@MapActivity).apply { addView(results) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = ui.dp(6) })
    }

    private fun openSearch() {
        if (!map.available) return toast("Map not available")
        panel.visibility = View.VISIBLE
        typing()
        look(field.text.toString())
        if (field.isEnabled) { field.requestFocus(); keyboard(true) }
    }

    private fun closeSearch() { keyboard(false); panel.visibility = View.GONE; asked++; places = null }

    /** No typing while the car moves. The groups and the last places stay, because they need one tap. */
    private fun typing() {
        val moving = Drive.moving()
        field.isEnabled = !moving
        field.hint = if (moving) "Typing is off while moving" else "Town, area, road or place"
        if (moving) keyboard(false)
    }

    private fun keyboard(on: Boolean) {
        val k = getSystemService(InputMethodManager::class.java)
        if (on) k.showSoftInput(field, 0) else k.hideSoftInputFromWindow(field.windowToken, 0)
    }

    private fun here() = Drive.location?.let { Spot.of(it.latitude, it.longitude) }

    private fun look(typed: String) {
        if (typed.trim().length < 2) {
            asked++
            val old = Recent.list(this)
            list(old, if (old.isEmpty()) "Type a name, or tap a group to see what is near" else "Last places")
            if (old.isNotEmpty()) results.addView(ui.button("Clear last places") { Recent.clear(this); look("") }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(8) })
            return
        }
        ask(150, "Nothing found for \"${typed.trim()}\"", null) { it.find(typed, here() ?: map.camera.at) }
    }

    private fun nearby(label: String, kind: Int) {
        keyboard(false)
        ask(0, "Nothing found", if (here() != null) "$label near you" else "$label near the middle of the map") { it.nearby(kind, here() ?: map.camera.at) }
    }

    private fun ask(wait: Long, nothing: String, heading: String?, work: (MapFile.PlaceSearch) -> List<MapFile.Place>) {
        val mine = ++asked
        handler.postDelayed({
            if (mine == asked) Maps.worker.execute {
                if (mine == asked) {
                    val found = try {
                        val s = places ?: Maps.file(this)?.search()?.also { places = it }
                        s?.let(work)
                    } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
                    handler.post {
                        if (mine == asked) list(found.orEmpty(), if (found == null) "Search not available" else if (found.isEmpty()) nothing else heading ?: "Best matches")
                    }
                }
            }
        }, wait)
    }

    private fun list(found: List<MapFile.Place>, note: String) {
        resultsNote.text = note
        results.removeAllViews()
        val from = here()
        for (p in found) results.addView(ui.line().apply {
            background = ui.touch(ui.look.card, 14)
            setPadding(ui.dp(18), ui.dp(8), ui.dp(18), ui.dp(8))
            minimumHeight = ui.dp(74)
            addView(ui.column().apply {
                addView(ui.oneLine(ui.text(p.name, 21f, bold = true)))
                addView(ui.oneLine(ui.text(listOf(kindName(p.kind), p.context).filter { it.isNotEmpty() }.joinToString(", "), 17f, ui.look.soft)))
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            if (from != null) addView(ui.text(distance(from.metresTo(p.at)), 19f).apply { setPadding(ui.dp(12), 0, 0, 0) })
            setOnClickListener {
                Recent.add(this@MapActivity, p)
                closeSearch()
                choose(Chosen(p.name, p.context, p.at), true)
            }
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = ui.dp(8) })
    }

    // ------------------------------------------------------------ the chosen place

    private lateinit var chosenName: TextView
    private lateinit var chosenContext: TextView

    private fun chosenCard() = ui.column().apply {
        chosenCard = this
        visibility = View.GONE
        background = ui.shape(ui.look.card)
        isClickable = true
        setPadding(ui.dp(20), ui.dp(14), ui.dp(20), ui.dp(14))
        chosenName = ui.oneLine(ui.text("", 25f, bold = true))
        chosenContext = ui.oneLine(ui.text("", 18f, ui.look.soft))
        addView(chosenName)
        addView(chosenContext)
        addView(ui.line().apply {
            addView(ui.button("Go", true) { go() }, LinearLayout.LayoutParams(0, ui.dp(72), 1.4f))
            // The owner's own app stays there, for live traffic.
            Apps.role(this@MapActivity, Apps.NAVIGATION)?.let { app -> addView(ui.button(app.label) { directions() }, LinearLayout.LayoutParams(0, ui.dp(72), 1f).apply { leftMargin = ui.dp(10) }) }
            addView(ui.button("Close") { clearChosen(); map.follow() }, LinearLayout.LayoutParams(0, ui.dp(72), 1f).apply { leftMargin = ui.dp(10) })
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(12) })
    }

    private fun choose(p: Chosen, go: Boolean) {
        chosen = p; map.preview = null; wayFor = null; wayNote = ""
        map.pin = p.at
        chosenName.text = p.name
        showDistance(p)
        chosenCard.visibility = View.VISIBLE
        if (go) map.show(p.at, 15.0)
        if (Drive.location != null) askWay(p, go)
    }

    private var wayFor: Chosen? = null
    private var wayNote = ""
    /** The real way by road, for its length and time, and its line on the map. */
    private fun askWay(p: Chosen, go: Boolean) {
        wayFor = p
        Guide.preview(this, p.at) { r ->
            if (chosen !== p || isDestroyed) return@preview
            wayNote = if (r == null) "No way by road found" else "${turnDistance(r.metres)}, about ${timeLeft(r.seconds)} without traffic" + r.end.metresTo(p.at).let { if (it > Guide.NEAR) ", then ${turnDistance(it)} without a road" else "" }
            map.preview = r
            if (r != null && go) map.showAll(r)
            showDistance(p)
        }
    }

    private fun showDistance(p: Chosen) {
        val d = wayNote.ifEmpty { here()?.let { "${distance(it.metresTo(p.at))} away in a straight line" } ?: "The way shows when GPS is found" }
        val s = listOfNotNull(d, p.context.ifEmpty { null }).joinToString(". ")
        if (chosenContext.text.toString() != s) chosenContext.text = s
    }

    private fun clearChosen() { chosen = null; map.pin = null; map.preview = null; wayNote = ""; chosenCard.visibility = View.GONE }

    private fun directions() {
        val p = chosen ?: return
        val app = Apps.role(this, Apps.NAVIGATION) ?: return toast("Choose your directions app in Raah settings, Your apps")
        when (Navigate.to(this, app, p.at, p.name)) {
            Navigate.Result.SENT -> Unit
            Navigate.Result.OPENED_ONLY -> toast("${app.label} cannot take a place from Raah. Please search for ${p.name} there.")
            Navigate.Result.FAILED -> toast("${app.label} could not be opened")
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    companion object {
        const val SEARCH = "search"
        private const val END_AGAIN = "Tap again to end"
        private val GROUPS = listOf("Petrol" to 14, "Hospital" to 15, "Food" to 16, "Hotel" to 17, "Mosque" to 20, "Bank" to 18, "Shops" to 19, "Sights" to 23)

        fun kindName(k: Int) = when (k) {
            10 -> "City"; 11 -> "Town"; 12 -> "Village"; 13 -> "Area"; 14 -> "Petrol"; 15 -> "Health"; 16 -> "Food"; 17 -> "Hotel"; 18 -> "Bank"
            19 -> "Shop"; 20 -> "Mosque"; 21 -> "Education"; 22 -> "Travel"; 23 -> "Sight"; 26 -> "Road"; else -> ""
        }

        fun distance(metres: Double): String = when {
            metres < 950 -> "${(metres / 50).toInt() * 50 + 50} m"
            metres < 20_000 -> String.format(Locale.US, "%.1f km", metres / 1000)
            else -> String.format(Locale.US, "%.0f km", metres / 1000)
        }

        private const val CREDITS = "Roads, water and towns: © OpenStreetMap contributors, under the Open Database License (openstreetmap.org/copyright), " +
            "supplied by the Overture Maps Foundation (overturemaps.org).\n\n" +
            "Places: Overture Maps Foundation, with data from Meta, Microsoft and others (CDLA Permissive 2.0), AllThePlaces (CC0) and Foursquare " +
            "(Copyright 2024 Foursquare Labs, Inc., Apache License 2.0).\n\n" +
            "The voice for directions was recorded with SVOX Pico (Apache License 2.0).\n\n" +
            "Changed for Raah: cut to Pakistan, simplified, and names kept in English only. Places can be missing, closed or in the wrong spot."
    }
}

/** The last places chosen from the search, so that they can be picked again without typing. Never the car's own position. */
object Recent {
    private const val KEY = "map.recent"
    private const val MOST = 6

    fun list(c: Context): List<MapFile.Place> = Store.get(c, KEY, "").split("\n").mapNotNull { l ->
        val p = l.split("\t")
        if (p.size < 5) null else try { MapFile.Place(-1, p[3], p[4], p[2].toInt(), Spot(p[0].toDouble(), p[1].toDouble())) } catch (_: NumberFormatException) { null }
    }

    fun add(c: Context, p: MapFile.Place) {
        val all = listOf(p) + list(c).filter { it.name != p.name || it.at.metresTo(p.at) > 100 }
        Store.put(c, KEY to all.take(MOST).joinToString("\n") { "${it.at.x.toLong()}\t${it.at.y.toLong()}\t${it.kind}\t${it.name}\t${it.context}" })
    }

    fun clear(c: Context) = Store.put(c, KEY to null)
}
