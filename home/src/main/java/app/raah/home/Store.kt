package app.raah.home

import android.content.Context
import android.content.SharedPreferences
import java.io.File

/**
 * All settings. Written to disk at once, because the unit may lose power without warning.
 * Nothing here ever holds a position.
 */
object Store {
    private fun prefs(c: Context): SharedPreferences = c.applicationContext.getSharedPreferences("raah", Context.MODE_PRIVATE)

    fun get(c: Context, key: String): String? = prefs(c).getString(key, null)
    fun get(c: Context, key: String, fallback: String): String = prefs(c).getString(key, null) ?: fallback

    /** commit() rather than apply(): it returns only when the value is on disk. */
    fun put(c: Context, vararg pairs: Pair<String, String?>) {
        val e = prefs(c).edit()
        pairs.forEach { (k, v) -> e.putString(k, v) }
        e.commit()
    }

    fun on(c: Context, key: String, fallback: Boolean) = get(c, key)?.let { it == "1" } ?: fallback
    fun putOn(c: Context, key: String, value: Boolean) = put(c, key to if (value) "1" else "0")
    fun int(c: Context, key: String, fallback: Int) = get(c, key)?.toIntOrNull() ?: fallback

    // ---- the settings themselves
    fun setupDone(c: Context) = on(c, "setup.done", false)
    fun name(c: Context) = get(c, "name", "Moiz")
    fun plate(c: Context) = get(c, "plate", "")
    fun body(c: Context) = CarBody.byKey(get(c, "car.body"))
    fun paint(c: Context) = int(c, "car.paint", 0).coerceIn(CarPaints.indices)
    fun rim(c: Context) = int(c, "car.rim", 0).coerceIn(0, CarArt.RIMS.size - 1)
    fun photo(c: Context): File? = photoFile(c).takeIf { on(c, "car.photo", false) && it.exists() }
    fun photoFile(c: Context) = File(c.filesDir, "car.png")
    fun accent(c: Context) = Accent.byKey(get(c, "accent"))
    fun nightMode(c: Context) = NightMode.values().find { it.name == get(c, "night") } ?: NightMode.AUTO
    fun headlightSwitch(c: Context) = on(c, "night.headlights", true)
    /** Off unless chosen. With it, moving things are drawn half as often and nothing slides in. */
    /** On unless the owner wants moving scenery, or Raah was closed unexpectedly (see Guard). */
    fun lite(c: Context) = on(c, "lite", true)
    /** Everything the owner can choose that shows on the home screen. Values that Raah itself keeps are left out. */
    fun choices(c: Context): Int = prefs(c).all.filterKeys { k -> OWN.none { k.startsWith(it) } }.hashCode() * 31 + photoFile(c).lastModified().hashCode()
    private val OWN = listOf("mark", "trip.", "guard.", "boot.", "voice.", "sound", "welcome", "sport", "best", "brightness", "chime", "fuel.", "service", "setup.", "autostart", "speed.match", "cockpit.")
    /** What a part of the home screen's capsule shows. */
    fun widget(c: Context, part: Part) = Widget.values().find { it.key == get(c, "cockpit.${part.key}") && it.round == part.round } ?: part.first
    fun putWidget(c: Context, part: Part, w: Widget) = put(c, "cockpit.${part.key}" to w.key)
    /** The owner's own Yaris on the road. A drawing or a photo can take its place. */
    fun yaris(c: Context) = on(c, "car.mine", true) && photo(c) == null
    fun welcome(c: Context) = on(c, "welcome", true)
    fun welcomeAfter(c: Context) = int(c, "welcome.after", 0)
    /** What the welcome says and shows. */
    fun welcomeText(c: Context) = get(c, "welcome.text")?.takeIf { it.isNotBlank() } ?: "Welcome, ${name(c)}"
    fun speakWelcome(c: Context) = on(c, "welcome.speak", true)
    fun dua(c: Context) = on(c, "welcome.dua", true)
    /** "chime", "own" or "off". */
    fun sound(c: Context) = get(c, "sound", "chime")
    fun soundFile(c: Context) = File(c.filesDir, "sound.pcm")
    /** "off", "music" or "headunit". */
    fun autoStart(c: Context) = get(c, "autostart", "off")

    private fun decimal(c: Context, key: String) = get(c, key)?.toDoubleOrNull() ?: 0.0
    fun trip(c: Context) = Trip(
        decimal(c, "trip.m"), decimal(c, "trip.s"), decimal(c, "trip.slow"),
        get(c, "trip.start")?.toLongOrNull() ?: 0, get(c, "trip.end")?.toLongOrNull() ?: 0,
    )
    fun curve(c: Context) = Curve.decode(get(c, "trip.curve"))
    fun saveTrip(c: Context, t: Trip, curve: Curve) = put(
        c, "trip.curve" to curve.encode(), "trip.m" to t.metres.toString(), "trip.s" to t.seconds.toString(), "trip.slow" to t.slow.toString(),
        "trip.start" to t.start.toString(), "trip.end" to t.end.toString(),
    )
    fun mark(c: Context) = Mark.decode(get(c, "mark"))
    fun speedMatch(c: Context) = int(c, "speed.match", 0).coerceIn(-10, 15)
    /** Seconds to wait before the welcome sound. Some units stay silent for a moment after the key. */
    fun soundDelay(c: Context) = int(c, "sound.delay", 0).coerceIn(0, 10)
    fun dimAtNight(c: Context) = on(c, "night.dim", true)
}
