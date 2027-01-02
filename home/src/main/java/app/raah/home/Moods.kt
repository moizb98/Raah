package app.raah.home

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.audiofx.Visualizer
import android.os.Handler
import android.os.Looper
import kotlin.math.sqrt

/** Remembers how a song feels. The owner's choice always wins; Raah's own guess is kept apart. */
object Moods {
    private const val MOST = 600
    /** Choices of this drive, which count before they are on the storage. */
    private val fresh = java.util.concurrent.ConcurrentHashMap<String, String>()
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("moods", Context.MODE_PRIVATE)
    private fun key(title: String, artist: String?) = "${title.trim().lowercase()}|${artist.orEmpty().trim().lowercase()}"

    data class Known(val mood: Mood, val chosen: Boolean)

    fun of(c: Context, title: String?, artist: String?): Known? {
        val k = key(title ?: return null, artist)
        val v = fresh[k] ?: prefs(c).getString(k, null) ?: return null
        return Known(if (v.startsWith("e")) Mood.ENERGETIC else Mood.CALM, v.endsWith("!"))
    }

    fun save(c: Context, title: String, artist: String?, mood: Mood, chosen: Boolean) {
        if (!chosen && of(c, title, artist)?.chosen == true) return
        val value = (if (mood == Mood.ENERGETIC) "e" else "c") + if (chosen) "!" else ""
        fresh[key(title, artist)] = value
        val app = c.applicationContext
        Back.disk.run { write(app, key(title, artist), value) }
    }

    private fun write(c: Context, key: String, value: String) {
        val p = prefs(c)
        val e = p.edit()
        // Old songs make room. Which ones go is not important: a tap sets them again.
        if (p.all.size >= MOST) p.all.keys.take(MOST / 4).forEach { e.remove(it) }
        e.putString(key, value).commit()
    }
}

/**
 * Judges a song from short samples of sound. Strong, frequent beats and a bright sound count as energetic.
 * It is only a guess, and the screen says so.
 */
class MoodGuess {
    private var heard = 0
    private var beats = 0
    private var bright = 0.0
    private var level = 0.0
    private var seconds = 0.0
    private var gap = 1.0

    /** [wave] is 8-bit sound around 128, [dt] the seconds since the last sample. Returns false for silence. */
    fun add(wave: ByteArray, rate: Int, dt: Double): Boolean {
        var sum = 0.0
        var crossings = 0
        var last = 0
        for (b in wave) {
            val v = (b.toInt() and 0xFF) - 128
            sum += v * v
            if (v != 0) { if (last != 0 && (v > 0) != (last > 0)) crossings++; last = v }
        }
        val loud = sqrt(sum / wave.size)
        if (loud < 2) return false
        heard++
        seconds += dt
        gap += dt
        bright += crossings * rate / (2.0 * wave.size)
        if (level > 0 && loud > level * 1.32 && gap > 0.18) { beats++; gap = 0.0 }
        level = if (level == 0.0) loud else level * 0.86 + loud * 0.14
        return true
    }

    /** Null until about ten seconds of music were heard. */
    fun result(): Mood? {
        if (seconds < 10 || heard < 60) return null
        val score = beats / seconds / 1.7 + bright / heard / 2600
        return if (score > 1.25) Mood.ENERGETIC else Mood.CALM
    }
}

/**
 * Listens to the sound that the unit plays itself, never to a microphone. Android still asks for the microphone
 * permission for this. Many units play Bluetooth music outside Android; then nothing is heard and Raah says so.
 */
class Ear(private val c: Context, private val changed: () -> Unit) {
    enum class State { NOT_ALLOWED, LISTENING, NOTHING_HEARD, NOT_AVAILABLE }

    var state = if (allowed(c)) State.LISTENING else State.NOT_ALLOWED; private set
    private val main = Handler(Looper.getMainLooper())
    private var tool: Visualizer? = null
    private var guess = MoodGuess()
    private var silent = 0.0
    private var last = 0L

    /** The permission may have been given since. */
    fun check() { if (state == State.NOT_ALLOWED && allowed(c)) state = State.LISTENING }

    fun start(onMood: (Mood) -> Unit) {
        stop()
        if (!allowed(c)) return set(State.NOT_ALLOWED)
        guess = MoodGuess(); silent = 0.0; last = 0L
        try {
            val v = Visualizer(0)
            tool = v
            v.enabled = false
            v.captureSize = 1024.coerceIn(Visualizer.getCaptureSizeRange()[0], Visualizer.getCaptureSizeRange()[1])
            v.scalingMode = Visualizer.SCALING_MODE_NORMALIZED
            v.setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                override fun onFftDataCapture(v: Visualizer?, d: ByteArray?, r: Int) = Unit
                override fun onWaveFormDataCapture(v: Visualizer?, d: ByteArray?, r: Int) {
                    val wave = d ?: return
                    val now = System.nanoTime()
                    val dt = if (last == 0L) 0.05 else ((now - last) / 1e9).coerceIn(0.0, 0.5)
                    last = now
                    if (guess.add(wave, r / 1000, dt)) silent = 0.0 else silent += dt
                    val m = guess.result()
                    main.post {
                        if (tool == null) return@post
                        if (m != null) { stop(); onMood(m) } else set(if (silent > 6) State.NOTHING_HEARD else State.LISTENING)
                    }
                }
            }, minOf(Visualizer.getMaxCaptureRate(), 20_000), true, false)
            v.enabled = true
            set(State.LISTENING)
        } catch (_: Throwable) {
            // Some units leave this part of Android out.
            stop()
            set(State.NOT_AVAILABLE)
        }
    }

    fun stop() { try { tool?.enabled = false; tool?.release() } catch (_: Exception) { }; tool = null }
    private fun set(s: State) { if (s != state) { state = s; changed() } }

    companion object {
        private lateinit var app: Context
        /** The music screen asks every second, and once the unit's system took 21 seconds to answer this. So the screen never waits for it. */
        private val given = Kept(false) { app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED }
        fun allowed(c: Context): Boolean { app = c.applicationContext; return given.get() }
        /** After the owner has answered Android's question. */
        fun askAgain() = given.forget()
    }
}
