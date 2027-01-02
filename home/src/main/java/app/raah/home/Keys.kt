package app.raah.home

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast

/** One button below the capsule: what it opens, and the colour of its light. */
data class Key(val id: String, val light: Int)

/** The owner's own row of buttons. Saved as soon as anything changes. */
object Keys {
    const val DIRECTIONS = "@directions"
    const val MAP = "@map"
    const val MUSIC = "@music"
    const val DRIVES = "@drives"
    const val SPORT = "@sport"
    const val SETTINGS = "@settings"
    const val APPS = "@apps"
    /** What Raah itself offers. All apps is not among them, because it is always there. */
    val OWN = listOf(DIRECTIONS to "Directions", MAP to "Map", MUSIC to "Music screen", DRIVES to "Drives and fuel", SPORT to "Sport", SETTINGS to "Raah settings")
    val COUNTS = listOf(4, 6, 8)
    val LIGHTS = listOf("Theme", "Violet", "Amber", "Green", "Red", "White")

    fun colour(c: Context, light: Int): Int = when (light) { 1 -> VIOLET; 2 -> AMBER; 3 -> GREEN; 4 -> RED; 5 -> Color.rgb(226, 234, 244); else -> Store.accent(c).colour(true) }

    fun count(c: Context) = Store.int(c, "keys.count", 0).takeIf { it in COUNTS } ?: if (Apps.shortcuts(c).size > 3 && Store.get(c, "shortcuts") != null) 8 else 6

    /** Exactly as many as chosen, always with All apps among them, so that every app and the original home stay in reach. */
    fun all(c: Context): List<Key> {
        val n = count(c)
        val saved = Store.get(c, "keys")?.split("\n")?.mapNotNull { l -> l.split("|").let { if (it.size == 2) Key(it[0], it[1].toIntOrNull() ?: 0) else null } }
        val usual = usual(c, n)
        if (saved == null) return usual
        val list = ArrayList(saved.distinctBy { it.id })
        // The same buttons stay when there is room for fewer or more.
        while (list.size > n) list.removeAt(list.indexOfLast { it.id != APPS })
        for (k in usual + OWN.map { Key(it.first, 0) }) if (list.size < n && list.none { it.id == k.id }) list.add(list.indexOfLast { it.id == APPS }.takeIf { it == list.size - 1 && it >= 0 } ?: list.size, k)
        if (list.none { it.id == APPS }) list[list.size - 1] = Key(APPS, 0)
        return list
    }

    private fun usual(c: Context, n: Int): List<Key> {
        val music = Apps.role(c, Apps.MUSIC)?.id
        val first = if (n == 4) listOf(DIRECTIONS) else listOf(DIRECTIONS, MAP)
        val list = (first + Apps.shortcuts(c).map { it.id }.take(n - 1 - first.size)).distinct()
        val more = listOf(DRIVES, SETTINGS, SPORT, MUSIC, MAP).filter { it !in list }
        return ((list + more).take(n - 1) + APPS).map { Key(it, if (it == music) 1 else 0) }
    }

    fun save(c: Context, all: List<Key>, count: Int = count(c)) = Store.put(c, "keys.count" to count.toString(), "keys" to all.joinToString("\n") { "${it.id}|${it.light}" })

    /** The app behind a button, or null for Raah's own and for an app that is gone. */
    fun app(c: Context, k: Key): AppEntry? = if (k.id.startsWith("@")) null else Apps.all(c).find { it.id == k.id }
    fun label(c: Context, k: Key): String = if (k.id == APPS) "All apps" else OWN.find { it.first == k.id }?.second ?: app(c, k)?.label ?: "Choose an app"

    /** Our own line icon where we know what it is for, so that the row looks like one. Other apps keep their icon. */
    fun icon(a: Activity, k: Key): View {
        val app = app(a, k)
        val own = when {
            k.id == DIRECTIONS -> Glyph.NEEDLE; k.id == MAP -> Glyph.PIN; k.id == MUSIC -> Glyph.NOTE; k.id == DRIVES -> Glyph.ROAD
            k.id == SPORT -> Glyph.WHEEL; k.id == SETTINGS -> Glyph.SLIDERS; k.id == APPS -> Glyph.GRID
            app == null -> Glyph.GRID
            app == Apps.role(a, Apps.MUSIC) -> Glyph.NOTE
            app == Apps.role(a, Apps.HEADUNIT) -> Glyph.CAR
            app.pkg == "com.hcn.autoradio" -> Glyph.RADIO
            app.pkg == "com.hcn.autosetting" -> Glyph.WHEEL
            app.pkg == "com.android.settings" -> Glyph.GEAR
            else -> null
        }
        return if (own != null) GlyphView(a, own, Color.WHITE).apply { if (own == Glyph.NEEDLE) angle = 45f } else ImageView(a).apply { setImageDrawable(Apps.icon(a, app!!)) }
    }
}

/** Where the owner chooses the buttons: how many, what each opens, its colour and its place. Only while the car stands. */
class KeysActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var keys: MutableList<Key>
    private var at = 0
    private var list: ScrollView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        keys = Keys.all(this).toMutableList()
        at = (savedInstanceState?.getInt(AT) ?: intent.getIntExtra(AT, 0)).coerceIn(keys.indices)
        show()
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt(AT, at) }

    private fun saved() { Keys.save(this, keys); show() }

    private fun show() {
        ui = Ui(this, Look(true, Store.accent(this).colour(true)))
        Look.dim(this, Look.now(this).night)
        window.statusBarColor = ui.look.back; window.navigationBarColor = ui.look.back
        val narrow = resources.configuration.screenWidthDp < 900
        val now = keys[at]
        val top = ui.line().apply {
            addView(ui.button("Done", true) { finish() }, LinearLayout.LayoutParams(ui.dp(if (narrow) 100 else 130), WRAP_CONTENT))
            addView(ui.oneLine(ui.text(if (narrow) "" else "Your buttons", 28f, bold = true)), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = ui.dp(20) })
            for (n in Keys.COUNTS) addView(ui.button("$n buttons", n == keys.size) {
                Keys.save(this@KeysActivity, keys, n); keys = Keys.all(this@KeysActivity).toMutableList(); at = at.coerceAtMost(keys.size - 1); saved()
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = ui.dp(10) })
        }
        val row = ui.line().apply {
            keys.forEachIndexed { i, k ->
                addView(ui.column().apply {
                    gravity = Gravity.CENTER
                    background = ui.touch(if (i == at) CockpitView.mix(ui.look.raised, Keys.colour(context, k.light), 0.35f) else ui.look.card)
                    addView(Keys.icon(this@KeysActivity, k), LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)))
                    addView(ui.oneLine(ui.text(Keys.label(context, k), 16f)).apply { gravity = Gravity.CENTER; setPadding(ui.dp(4), ui.dp(4), ui.dp(4), 0) })
                    addView(View(context).apply { background = ui.shape(Keys.colour(context, k.light), 2) }, LinearLayout.LayoutParams(ui.dp(36), ui.dp(4)).apply { topMargin = ui.dp(6) })
                    contentDescription = "Button ${i + 1}: ${Keys.label(context, k)}"
                    setOnClickListener { at = i; show() }
                }, LinearLayout.LayoutParams(0, ui.dp(108), 1f).apply { leftMargin = if (i == 0) 0 else ui.dp(8) })
            }
        }
        fun move(by: Int) { val to = at + by; if (to in keys.indices) { keys.add(to, keys.removeAt(at)); at = to; saved() } }
        val change = listOf<View>(ui.button("Move left") { move(-1) }, ui.button("Move right") { move(1) }) + Keys.LIGHTS.mapIndexed { i, name ->
            ui.button((if (i == now.light) "✓ " else "") + name) { keys[at] = now.copy(light = i); saved() }.apply { background = ui.touch(Keys.colour(context, i)); setTextColor(ui.look.onAccent) }
        }
        val below = ui.column().apply {
            addView(ui.grid(change, if (narrow) 4 else 8))
            if (now.id == Keys.APPS) addView(ui.text("All apps always stays in the row, so that every app and your original home screen are in reach. You can move it and change its colour.", 20f, ui.look.soft).apply { setPadding(0, ui.dp(10), 0, 0) })
            else {
                addView(ui.text("What it opens", 22f, bold = true).apply { setPadding(0, ui.dp(6), 0, ui.dp(8)) })
                val all = Keys.OWN + Apps.all(context).map { it.id to it.label }
                addView(ui.grid(all.map { (id, label) -> ui.button(label, id == now.id) { take(id) } }, if (narrow) 2 else 5))
            }
        }
        val y = list?.scrollY ?: 0
        val scroll = ScrollView(this).apply { addView(below, MATCH_PARENT, WRAP_CONTENT); post { scrollTo(0, y) } }
        list = scroll
        setContentView(ui.column().apply {
            setBackgroundColor(ui.look.back)
            setPadding(ui.dp(14), ui.dp(12), ui.dp(14), 0)
            addView(top)
            addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(12); bottomMargin = ui.dp(12) })
            addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        })
    }

    /** An app that already has a button changes places with this one. */
    private fun take(id: String) {
        val other = keys.indexOfFirst { it.id == id }
        if (other == at) return
        if (other >= 0) keys[other] = keys[other].copy(id = keys[at].id)
        keys[at] = keys[at].copy(id = id)
        saved()
    }

    companion object {
        const val AT = "at"
        fun open(a: Activity, at: Int = 0) {
            if (Drive.moving()) Toast.makeText(a, "You can change the buttons when the car stands still", Toast.LENGTH_LONG).show()
            else a.startActivity(Intent(a, KeysActivity::class.java).putExtra(AT, at))
        }
    }
}
