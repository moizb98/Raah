package app.raah.home

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice as EngineVoice
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * Speaks the owner's own welcome. The unit's speech app reads the words once into a small file, without internet,
 * and the welcome plays that file. So the speech app does not have to wake up in time when the key turns.
 */
object Voice {
    enum class State { READY, WORKING, NOT_MADE, NOT_AVAILABLE }

    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var turn = 0

    fun file(c: Context) = File(c.filesDir, "voice.pcm")

    fun state(c: Context): State {
        val words = Store.welcomeText(c)
        return when {
            Store.get(c, "voice.for") == words && file(c).length() > 100 -> State.READY
            engine != null -> State.WORKING
            Store.get(c, "voice.failed") == words -> State.NOT_AVAILABLE
            else -> State.NOT_MADE
        }
    }

    /** Makes the file if the words changed. [done] runs on the main thread, whatever the outcome. */
    fun prepare(c: Context, again: Boolean = false, done: () -> Unit = {}) {
        val app = c.applicationContext
        val now = state(app)
        if (now == State.READY || (now == State.NOT_AVAILABLE && !again)) return done()
        val words = Store.welcomeText(app)
        val mine = ++turn
        close()
        fun end(ok: Boolean, why: String = "") = main.post {
            if (mine != turn) return@post
            turn++
            close()
            if (ok) Store.put(app, "voice.for" to words, "voice.failed" to null) else { Store.put(app, "voice.failed" to words, "voice.why" to why); Journal.add(app, "Spoken welcome not made: $why") }
            done()
        }
        try {
            var tts: TextToSpeech? = null
            tts = TextToSpeech(app) { status ->
                // The answer may come before the line above has finished.
                main.post {
                    val t = tts
                    if (mine != turn || t == null) return@post
                    if (status != TextToSpeech.SUCCESS) return@post end(false, "no speech app answered").let { }
                    try { speak(app, t, words) { ok, why -> end(ok, why) } } catch (e: Exception) { end(false, e.javaClass.simpleName) }
                }
            }
            engine = tts
            main.postDelayed({ if (mine == turn) end(false, "no answer in time") }, 20_000)
        } catch (e: Exception) {
            end(false, e.javaClass.simpleName)
        }
    }

    private fun close() { try { engine?.shutdown() } catch (_: Exception) { }; engine = null }

    /** An English voice that is on the unit itself. Voices that need internet are never used. */
    private fun pick(t: TextToSpeech): EngineVoice? = t.voices.orEmpty()
        .filter { it.locale.language == "en" && !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
        .sortedWith(compareByDescending<EngineVoice> { it.quality }.thenBy { listOf("GB", "US").indexOf(it.locale.country).let { i -> if (i < 0) 9 else i } }.thenBy { it.name })
        .firstOrNull()

    private fun speak(c: Context, t: TextToSpeech, words: String, end: (Boolean, String) -> Unit) {
        val voice = pick(t)
        if (voice != null) t.voice = voice
        else if (t.setLanguage(Locale.US) < TextToSpeech.LANG_AVAILABLE) return end(false, "no English voice on the unit")
        t.setSpeechRate(0.95f)
        val wav = File(c.cacheDir, "voice.wav")
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) {
                try {
                    val (rate, pcm) = readWav(wav.readBytes()) ?: return end(false, "unknown sound format")
                    if (pcm.size < rate / 5) return end(false, "the voice was empty")
                    evenOut(pcm, rate)
                    val tmp = File(c.filesDir, "voice.tmp")
                    val bytes = ByteBuffer.allocate(pcm.size * 2)
                    bytes.asShortBuffer().put(pcm)
                    java.io.FileOutputStream(tmp).use { f -> DataOutputStream(f).let { it.writeInt(rate); it.write(bytes.array()); it.flush() }; f.fd.sync() }
                    end(tmp.renameTo(file(c)), "could not be saved")
                } catch (e: Exception) {
                    end(false, e.javaClass.simpleName)
                } finally {
                    wav.delete()
                }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) = end(false, "the speech app gave up")
            override fun onError(id: String?, code: Int) = end(false, "speech error $code")
        })
        if (t.synthesizeToFile(words, Bundle(), wav, "welcome") != TextToSpeech.SUCCESS) end(false, "the speech app refused")
    }

    /** The spoken words as sound, if they are wanted and fit the present text. */
    fun sound(c: Context, always: Boolean = false): Pair<Int, ShortArray>? {
        if ((!always && !Store.speakWelcome(c)) || state(c) != State.READY) return null
        return try {
            DataInputStream(file(c).inputStream().buffered()).use {
                val rate = it.readInt()
                val bytes = it.readBytes()
                rate to ShortArray(bytes.size / 2).also { s -> ByteBuffer.wrap(bytes).asShortBuffer().get(s) }
            }
        } catch (_: Exception) {
            null
        }
    }

    /** How long the words take, in milliseconds. Zero when nothing will be spoken. */
    fun length(c: Context): Int = try {
        // Four bytes for the rate, then two for each moment of sound.
        if (!Store.speakWelcome(c) || state(c) != State.READY) 0
        else DataInputStream(file(c).inputStream()).use { (((file(c).length() - 4) / 2) * 1000 / it.readInt()).toInt() }
    } catch (_: Exception) {
        0
    }
}

/** Reads a plain 16-bit WAV file, which every Android speech app writes, as one channel. Null when it is something else. */
fun readWav(b: ByteArray): Pair<Int, ShortArray>? {
    if (b.size < 44 || String(b, 0, 4, Charsets.US_ASCII) != "RIFF" || String(b, 8, 4, Charsets.US_ASCII) != "WAVE") return null
    val d = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
    var at = 12
    var rate = 0
    var channels = 0
    while (at + 8 <= b.size) {
        val name = String(b, at, 4, Charsets.US_ASCII)
        // Some speech apps leave the size empty while writing, so never trust it beyond the end of the file.
        val said = d.getInt(at + 4)
        val size = if (said < 0 || at + 8L + said > b.size || (said == 0 && name == "data")) b.size - at - 8 else said
        if (name == "fmt ") {
            if (size < 16 || d.getShort(at + 8).toInt() != 1 || d.getShort(at + 22).toInt() != 16) return null
            channels = d.getShort(at + 10).toInt(); rate = d.getInt(at + 12)
        } else if (name == "data") {
            if (rate !in 4000..96_000 || channels !in 1..2) return null
            val n = size / 2 / channels
            return rate to ShortArray(n) { i -> var s = 0; for (k in 0 until channels) s += d.getShort(at + 8 + (i * channels + k) * 2); (s / channels).toShort() }
        }
        at += 8 + size + (size and 1)
    }
    return null
}

/** Lays [over] on top of [under], starting [at] seconds in. Both end up at the rate of [under], which is made softer below the words. */
fun mix(under: Pair<Int, ShortArray>, over: Pair<Int, ShortArray>, at: Double): Pair<Int, ShortArray> {
    val (rate, a) = under
    val (rateB, b) = over
    val start = (at * rate).toInt()
    val lengthB = (b.size.toLong() * rate / rateB).toInt()
    val out = ShortArray(maxOf(a.size, start + lengthB))
    for (i in out.indices) {
        val j = i - start
        var v = if (i < a.size) a[i].toDouble() else 0.0
        if (j in 0 until lengthB) {
            val p = j.toDouble() * rateB / rate
            val k = p.toInt().coerceAtMost(b.size - 1)
            val next = b[minOf(k + 1, b.size - 1)]
            v = v * 0.45 + b[k] + (next - b[k]) * (p - k)
        }
        out[i] = v.toInt().coerceIn(-32767, 32767).toShort()
    }
    return rate to out
}
