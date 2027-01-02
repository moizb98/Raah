package app.raah.home

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Everything about driving: this drive and the last one, earlier drives, fuel and service. */
class TripsActivity : Activity() {
    private lateinit var ui: Ui
    private val handler = Handler(Looper.getMainLooper())
    private var page = DRIVE
    /** The service whose settings are open. */
    private var service: Service? = null
    /** The button that waits for a second tap. */
    private var armed: String? = null
    private var message: String? = null
    private var wasMoving = false
    /** Texts that change while the page is open. */
    private val live = ArrayList<Pair<TextView, () -> String>>()

    // The fill being typed. Kept here so that redrawing the page loses nothing.
    private var adding = false
    private var day = ""
    private var litres = ""
    private var price = ""
    private var odometer = ""
    private var full = true

    private val tick = object : Runnable {
        override fun run() {
            if (Look.now(this@TripsActivity) != ui.look || (page == FUEL && Drive.moving() != wasMoving)) redraw()
            live.forEach { (view, text) -> text().let { if (view.text.toString() != it) view.text = it } }
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = (savedInstanceState ?: intent.extras)?.getInt(PAGE, DRIVE) ?: DRIVE
        show()
    }

    override fun onStart() { super.onStart(); Drive.listen(this); handler.post(tick) }
    override fun onStop() { handler.removeCallbacks(tick); super.onStop() }
    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt(PAGE, page) }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION", "MissingSuperCall")
    override fun onBackPressed() { if (service != null || adding) { service = null; adding = false; go(page) } else super.onBackPressed() }

    private fun go(p: Int) {
        page = p
        service = null
        adding = false
        armed = null
        message = null
        show()
    }

    // ------------------------------------------------------------ the frame

    private fun show() {
        ui = Ui(this, Look.now(this))
        Look.dim(this, ui.look.night)
        window.statusBarColor = ui.look.back
        window.navigationBarColor = ui.look.back
        live.clear()
        wasMoving = Drive.moving()
        val narrow = resources.configuration.screenWidthDp < 800
        val tabs = PAGES.mapIndexed { i, name ->
            ui.button(name, i == page) { go(i) }.apply { if (i != page) background = ui.touch(ui.look.card); if (!narrow) gravity = Gravity.CENTER_VERTICAL or Gravity.START }
        }
        val back = ui.button("Back") { @Suppress("DEPRECATION") onBackPressed() }
        val content = ui.column().apply { setPadding(0, 0, 0, ui.dp(16)) }
        when (page) { HISTORY -> historyPage(content); FUEL -> fuelPage(content); SERVICE -> servicePage(content); else -> drivePage(content) }
        val scroll = ScrollView(this).apply { addView(content, MATCH_PARENT, WRAP_CONTENT) }
        setContentView((if (narrow) ui.column() else ui.line()).apply {
            setBackgroundColor(ui.look.back)
            setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
            if (narrow) {
                addView(ui.grid(tabs, 4))
                addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
                addView(back, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            } else {
                val rail = ui.column().apply {
                    addView(ui.text("Your drives", 26f, bold = true).apply { setPadding(ui.dp(8), ui.dp(6), 0, ui.dp(12)) })
                    tabs.forEach { addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = ui.dp(8) }) }
                    addView(View(this@TripsActivity), LinearLayout.LayoutParams(1, 0, 1f))
                    addView(back, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                }
                addView(rail, LinearLayout.LayoutParams(ui.dp(230), MATCH_PARENT).apply { rightMargin = ui.dp(24) })
                addView(scroll, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
            }
        })
    }

    /** Redraws without jumping back to the top. */
    private fun redraw() {
        fun find(v: View): ScrollView? = if (v is ScrollView) v else (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
        val root = findViewById<View>(android.R.id.content)
        val y = find(root)?.scrollY ?: 0
        show()
        root.post { find(root)?.scrollTo(0, y) }
    }

    // ------------------------------------------------------------ building blocks

    private fun LinearLayout.head(s: String, note: String? = null) {
        addView(ui.text(s, 24f, bold = true).apply { setPadding(0, ui.dp(if (childCount == 0) 6 else 16), 0, ui.dp(if (note == null) 10 else 2)) })
        if (note != null) note(note)
    }

    private fun LinearLayout.note(s: String) = addView(ui.text(s, 18f, ui.look.soft).apply { setPadding(0, 0, 0, ui.dp(10)) })

    private fun LinearLayout.wide(b: View) = addView(b, LinearLayout.LayoutParams(ui.dp(340), WRAP_CONTENT).apply { topMargin = ui.dp(6); bottomMargin = ui.dp(6) })

    private fun tile(label: String, small: String? = null, value: () -> String): View = ui.column().apply {
        background = ui.shape(ui.look.card)
        setPadding(ui.dp(18), ui.dp(12), ui.dp(18), ui.dp(12))
        addView(ui.text(label, 17f, ui.look.soft))
        addView(ui.text(value(), 32f).apply { typeface = Ui.NUMBERS; live.add(this to value) })
        if (small != null) addView(ui.text(small, 17f, ui.look.soft))
    }

    /** A step that cannot be taken back needs a second tap. */
    private fun twice(label: String, key: String, action: () -> Unit) = ui.button(if (armed == key) "Tap again to confirm" else label, armed == key) {
        if (armed == key) { armed = null; action() } else armed = key
        redraw()
    }

    /** [last] closes the keyboard, which otherwise covers the buttons below. */
    private fun number(hint: String, now: String, max: Int, last: Boolean = true, save: (String) -> Unit) = EditText(this).apply {
        setText(now)
        this.hint = hint
        textSize = 24f
        setTextColor(ui.look.text)
        setHintTextColor(ui.look.soft)
        background = ui.shape(ui.look.card)
        setPadding(ui.dp(18), ui.dp(10), ui.dp(18), ui.dp(10))
        isSingleLine = true
        // A remembered price is replaced by typing. Without this, 260 typed after 250 became 250260.
        setSelectAllOnFocus(true)
        minHeight = ui.dp(68)
        minimumHeight = ui.dp(68)
        filters = arrayOf(InputFilter.LengthFilter(max))
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        imeOptions = (if (last) EditorInfo.IME_ACTION_DONE else EditorInfo.IME_ACTION_NEXT) or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable) = save(s.toString())
        })
    }

    private fun labelled(label: String, v: View) = ui.column().apply { addView(ui.text(label, 17f, ui.look.soft)); addView(v, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(4) }) }

    private fun clock(ms: Long) = SimpleDateFormat(if (DateFormat.is24HourFormat(this)) "HH:mm" else "h:mm a", Locale.ENGLISH).format(Date(ms))
    private fun date(ms: Long) = SimpleDateFormat("EEE, d MMM", Locale.ENGLISH).format(Date(ms))
    private fun whenDriven(t: Trip) = if (t.start <= 0 || t.end <= 0) "Date not available" else "${date(t.start)}, ${clock(t.start)} to ${clock(t.end)}"

    // ------------------------------------------------------------ this drive and the last one

    private fun drivePage(c: LinearLayout) = with(c) {
        val a = this@TripsActivity
        val last = History.last(a)
        fun now() {
            head("This drive")
            summary(c) { History.current(a) }
            wide(twice("Start a new drive", "new") { Drive.newTrip(a) })
        }
        fun before() {
            head("Last drive", last?.let { whenDriven(it.trip) } ?: "Your finished drive appears here the next time you start the car.")
            if (last != null) summary(c) { last }
        }
        // Just after the key is turned, the drive that ended is the interesting one.
        if (Drive.justStarted && last != null) { before(); now() } else { now(); before() }
        note("A new drive starts by itself when the car has been off for more than 30 minutes.")
    }

    private fun summary(c: LinearLayout, p: () -> Past) = c.addView(ui.grid(listOf(
        tile("Distance") { "${distanceText(p().trip.metres)} km" },
        tile("Time") { durationText(p().trip.seconds) },
        tile("Average speed") { p().trip.averageKmh?.let { "$it km/h" } ?: "–" },
        // A drive begun before this was measured has no start time either.
        tile("Stuck or waiting", "Under ${CRAWLING_KMH.toInt()} km/h") { p().trip.let { if (it.start > 0 || it.seconds == 0.0) durationText(it.slow) else "Not available" } },
        tile("Fuel", if (p().rate == null) "Set it up under Fuel" else "Estimate") { p().cost?.let { money(it) } ?: "–" },
    ), if (resources.configuration.screenWidthDp < 800) 2 else 3))

    // ------------------------------------------------------------ earlier drives

    private fun historyPage(c: LinearLayout) = with(c) {
        val all = History.all(this@TripsActivity) + History.current(this@TripsActivity)
        val now = goodTime(Drive.location?.time ?: 0, System.currentTimeMillis())
        head("Totals")
        if (now == 0L) note("The unit does not know today's date yet.")
        else addView(ui.grid(listOf(Period.THIS_WEEK to "This week", Period.LAST_WEEK to "Last week", Period.THIS_MONTH to "This month", Period.LAST_MONTH to "Last month").map { (p, label) ->
            val t = total(all, span(p, now, TimeZone.getDefault()))
            val cost = when {
                t.priced == 0 -> ""
                t.priced == t.drives -> "\n${money(t.cost)} fuel"
                else -> "\n${money(t.cost)} fuel, ${t.priced} of ${t.drives} drives"
            }
            tile(label, "${if (t.drives == 1) "1 drive" else "${t.drives} drives"}, ${durationText(t.seconds)}$cost") { "${distanceText(t.metres)} km" }
        }, 2))
        val shown = History.all(this@TripsActivity).filter { it.trip.real }.takeLast(SHOWN).reversed()
        head("Finished drives")
        if (shown.isEmpty()) note("None yet. Drives shorter than 200 m are not listed.")
        shown.forEach { p ->
            addView(ui.line().apply {
                background = ui.shape(ui.look.card)
                setPadding(ui.dp(18), ui.dp(12), ui.dp(18), ui.dp(12))
                addView(ui.column().apply {
                    addView(ui.text(whenDriven(p.trip), 20f))
                    addView(ui.text(listOfNotNull(durationText(p.trip.seconds), p.trip.averageKmh?.let { "average $it km/h" }, p.cost?.let { "${money(it)} fuel" }).joinToString(",  "), 17f, ui.look.soft))
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(ui.text("${distanceText(p.trip.metres)} km", 26f).apply { typeface = Ui.NUMBERS })
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = ui.dp(8) })
        }
        if (shown.size == SHOWN) note("The latest $SHOWN drives. Older ones still count in the totals.")
    }

    // ------------------------------------------------------------ fuel

    private fun fuelPage(c: LinearLayout) = with(c) {
        val a = this@TripsActivity
        if (adding) return fillForm(c)
        val fills = Fuel.fills(a)
        val used = Fuel.measured(a)
        val month = SimpleDateFormat("yyyy-MM", Locale.US)
        val cal = Calendar.getInstance()
        val this_ = month.format(cal.time)
        cal.set(Calendar.DAY_OF_MONTH, 1); cal.add(Calendar.MONTH, -1)
        val last = month.format(cal.time)
        head("Fuel log", if (used == null) "Log every fill. After two full tanks Raah knows your real km per litre." else "Measured from your full tanks. A fill you forget makes the result look better than it is.")
        message?.let { addView(ui.text(it, 20f, ui.look.accent).apply { setPadding(0, 0, 0, ui.dp(10)) }) }
        addView(ui.grid(listOf(
            tile("Km per litre") { used?.let { String.format(Locale.US, "%.1f", it.kmPerLitre) } ?: "–" },
            tile("Cost per km") { used?.let { String.format(Locale.US, "Rs %.1f", it.costPerKm) } ?: "–" },
            tile("This month") { money(spent(fills, this_)) },
            tile("Last month") { money(spent(fills, last)) },
        ), 2))
        addView(ui.grid(listOf(
            ui.button("Add a fill", true) {
                day = DAY.format(Date()); litres = ""; odometer = ""; full = true; message = null
                price = Fuel.price(a)?.let(::plain) ?: ""
                adding = true
                show()
            },
            ui.button("Export as CSV") { export() },
        ), 2))

        head("Cost of your drives", if (used == null) "Type these two once. Your log replaces the km per litre after two full tanks." else "Raah uses the km per litre from your log and the newest petrol price.")
        if (Drive.moving()) note("You can change this when the car is standing still.")
        else addView(ui.grid(listOfNotNull(
            if (used == null) labelled("Km per litre", number("For example 13", Store.get(a, "fuel.kmpl", ""), 5, false) { Store.put(a, "fuel.kmpl" to it) }) else null,
            labelled("Petrol price per litre, Rs", number("Price", Fuel.price(a)?.let(::plain) ?: "", 7) { Store.put(a, "fuel.price" to it) }),
        ), 2))

        if (fills.isNotEmpty()) head("Your fills")
        fills.reversed().take(SHOWN).forEach { f ->
            addView(ui.line().apply {
                background = ui.shape(ui.look.card)
                setPadding(ui.dp(18), ui.dp(8), ui.dp(8), ui.dp(8))
                addView(ui.column().apply {
                    addView(ui.text("${nice(f.day)},  ${plain(f.litres)} litres,  ${money(f.cost)}", 20f))
                    val own = usageAt(fills, f)?.let { String.format(Locale.US, ",  %.1f km per litre", it.kmPerLitre) } ?: ""
                    addView(ui.text("${number(f.odometer)} km,  ${if (f.full) "full tank" else "part fill"}$own", 17f, ui.look.soft))
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(twice("Delete", "fill ${f.odometer}") { if (!Fuel.remove(a, f)) message = "This could not be deleted." })
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = ui.dp(8) })
        }
    }

    private fun fillForm(c: LinearLayout) = with(c) {
        head("Add a fill")
        if (Drive.moving()) return@with note("You can type this when the car is standing still. Nothing you typed is lost.")
        message?.let { addView(ui.text(it, 20f, ui.look.accent).apply { setPadding(0, 0, 0, ui.dp(10)) }) }
        addView(ui.grid(listOf(
            ui.button("Day earlier") { step(-1) },
            ui.text(nice(day), 24f).apply { gravity = Gravity.CENTER },
            ui.button("Day later") { step(1) },
        ), 3))
        addView(ui.grid(listOf(
            labelled("Litres", number("Litres", litres, 6, false) { litres = it }),
            labelled("Price per litre, Rs", number("Price", price, 7, false) { price = it }),
            labelled("Odometer, km", number("Km", odometer, 7) { odometer = it }),
        ), 3))
        addView(ui.grid(listOf(ui.button("Filled to the top", full) { full = true; redraw() }, ui.button("Part fill", !full) { full = false; redraw() }), 2))
        addView(ui.grid(listOf(ui.button("Cancel") { go(FUEL) }, ui.button("Save", true) { saveFill() }), 2))
    }

    private fun saveFill() {
        val l = typedNumber(litres, LITRES)
        val p = typedNumber(price, PRICE)
        val o = typedNumber(odometer, ODOMETER)
        message = when {
            l == null -> "Check the litres"
            p == null -> "Check the price per litre"
            o == null -> "Check the odometer"
            else -> Fill(day, l, p, o.toInt(), full).let { f ->
                fillProblem(Fuel.fills(this), f) ?: if (Fuel.add(this, f)) { adding = false; "Saved: ${money(f.cost)}" } else "This could not be saved. The storage may be full."
            }
        }
        show()
    }

    private fun step(days: Int) {
        val c = Calendar.getInstance()
        c.time = DAY.parse(day) ?: Date()
        c.add(Calendar.DAY_OF_MONTH, days)
        day = DAY.format(c.time)
        redraw()
    }

    private fun nice(d: String) = try { SimpleDateFormat("d MMM yyyy", Locale.ENGLISH).format(DAY.parse(d)!!) } catch (_: Exception) { d }
    private fun plain(d: Double) = String.format(Locale.US, "%.2f", d).trimEnd('0').trimEnd('.')

    private fun export() {
        if (Build.VERSION.SDK_INT < 29 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            return requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        }
        message = Fuel.export(this)?.let { "Saved to $it" } ?: "This could not be exported."
        show()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) export() else { message = "Allow Storage to export the log."; show() }
    }

    // ------------------------------------------------------------ service

    private fun servicePage(c: LinearLayout) = with(c) {
        val a = this@TripsActivity
        service?.let { return serviceForm(c, it) }
        head("Service reminders", "Raah counts only while it is running, so your odometer has the last word.")
        Services.all(a).forEach { d ->
            addView(ui.line().apply {
                background = ui.touch(ui.look.card)
                minimumHeight = ui.dp(84)
                setPadding(ui.dp(18), ui.dp(12), ui.dp(18), ui.dp(12))
                addView(ui.column().apply {
                    addView(ui.text(d.service.label, 22f, bold = true))
                    addView(ui.text(if (d.on) "Every ${number(d.every)} km,  ${number(d.sinceKm)} km since the last time" else "Tap to set a reminder", 17f, ui.look.soft))
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(ui.text(d.text(), 22f, if (d.soon) ui.look.accent else ui.look.text))
                setOnClickListener { service = d.service; show() }
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = ui.dp(10) })
        }
        note("When one is due within 500 km, the trip card on the home screen says so.")
    }

    private fun serviceForm(c: LinearLayout, s: Service) = with(c) {
        val a = this@TripsActivity
        val d = Services.due(a, s)
        head(s.label, "Remind me every … km. Your owner's manual says what is right for your car.")
        addView(ui.grid(INTERVALS.map { km -> ui.button(if (km == 0) "Off" else number(km), km == d.every) { Services.every(a, s, km); redraw() } }, 4))
        if (d.on) {
            head("Km since it was last done", "Set this once from your service record. Raah counts on from there.")
            addView(ui.grid(listOf(
                ui.button("− 1,000") { change(s, -1000) }, ui.button("− 100") { change(s, -100) },
                ui.text(number(d.sinceKm), 28f).apply { gravity = Gravity.CENTER },
                ui.button("+ 100") { change(s, 100) }, ui.button("+ 1,000") { change(s, 1000) },
            ), 5))
            head(d.text())
            wide(twice("It was done today", "done") { Services.since(a, s, 0) })
        }
        wide(ui.button("All reminders") { go(SERVICE) })
    }

    private fun change(s: Service, km: Int) { Services.since(this, s, Services.due(this, s).sinceKm + km); redraw() }

    companion object {
        const val PAGE = "page"
        const val DRIVE = 0
        const val HISTORY = 1
        const val FUEL = 2
        const val SERVICE = 3
        private val PAGES = listOf("Drive", "History", "Fuel", "Service")
        private const val SHOWN = 50
        private val INTERVALS = listOf(0, 5000, 7500, 10000, 15000, 20000, 30000, 40000)
        private val DAY = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    }
}
