package app.raah.probe

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/** Test 7: can a short sound play over music, and how soon after power-on does sound work? */
object SoundProbe {
    private const val RATE = 44100

    enum class Mode(val key: String, val label: String, val usage: Int, val duck: Boolean) {
        PLAIN("plain", "Sound A: just play", AudioAttributes.USAGE_MEDIA, false),
        DUCK("duck", "Sound B: ask music to go quieter", AudioAttributes.USAGE_MEDIA, true),
        GUIDE("guide", "Sound C: like a navigation voice", AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE, true),
    }

    /** Our own chime, calculated here: three soft rising notes. No sound file is used. */
    private fun chime(): ShortArray {
        val notes = doubleArrayOf(293.66, 440.0, 587.33)
        val out = DoubleArray((RATE * 1.8).toInt())
        notes.forEachIndexed { n, freq ->
            val start = (n * 0.22 * RATE).toInt()
            for (i in start until out.size) {
                val t = (i - start) / RATE.toDouble()
                val env = min(t / 0.02, 1.0) * exp(-2.6 * t)
                out[i] += env * (sin(2 * PI * freq * t) + 0.3 * sin(4 * PI * freq * t))
            }
        }
        // Fade the very end, so that it does not click.
        return ShortArray(out.size) { i ->
            val fade = min((out.size - i) / (0.1 * RATE), 1.0)
            (out[i] * fade * 0.28 * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    /** Plays the chime once. Returns the time since power-on when sound really began moving, or null if it did not. */
    private fun play(attrs: AudioAttributes): Long? {
        val data = chime()
        var track: AudioTrack? = null
        try {
            track = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(
                    AudioFormat.Builder().setSampleRate(RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(data.size * 2)
                .build()
            track.write(data, 0, data.size)
            track.play()
            val deadline = SystemClock.elapsedRealtime() + 1500
            while (track.playbackHeadPosition == 0) {
                if (SystemClock.elapsedRealtime() > deadline) return null
                Thread.sleep(10)
            }
            val began = SystemClock.elapsedRealtime()
            Thread.sleep(2000)
            return began
        } catch (_: Exception) {
            return null
        } finally {
            try {
                track?.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun attributes(usage: Int) = AudioAttributes.Builder()
        .setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()

    fun overMusic(c: Context, mode: Mode, done: (String) -> Unit) {
        val app = c.applicationContext
        thread(name = "chime") {
            val am = MusicProbe.audioManager(app)
            val attrs = attributes(mode.usage)
            val before = am.isMusicActive
            var focus = "not asked"
            var request: AudioFocusRequest? = null
            if (mode.duck) {
                request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(attrs)
                    .setOnAudioFocusChangeListener({ }, Handler(Looper.getMainLooper()))
                    .build()
                focus = if (am.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) "granted" else "refused"
            }
            val began = play(attrs)
            request?.let { am.abandonAudioFocusRequest(it) }
            Thread.sleep(1500)
            val text = "sound played: ${if (began != null) "Yes" else "No"}, focus $focus, " +
                "Android reported music before: ${yn(before)}, after: ${yn(am.isMusicActive)}"
            Store.put(app, "sound.${mode.key}", text)
            Store.log(app, "SOUND", "${mode.label}: $text")
            Handler(Looper.getMainLooper()).post { done(text) }
        }
    }

    /**
     * Used by the start-up test after a power-on or a wake from sleep: keeps trying until sound works,
     * for up to a minute. [fromMs] is the moment the delay is counted from.
     */
    fun chimeAfter(c: Context, what: String, fromMs: Long) {
        val app = c.applicationContext ?: c
        thread(name = "start-chime") {
            val giveUp = SystemClock.elapsedRealtime() + 60_000
            var tries = 0
            var result = "No sound in the first minute after $what"
            while (SystemClock.elapsedRealtime() < giveUp) {
                tries++
                val began = play(attributes(AudioAttributes.USAGE_MEDIA))
                if (began != null) {
                    result = "${secs(began - fromMs)} after $what (try $tries)"
                    break
                }
                Thread.sleep(500)
            }
            Store.put(app, "sound.boot", result)
            Store.log(app, "SOUND", "Start-up chime: $result")
        }
    }

    private fun yn(b: Boolean) = if (b) "Yes" else "No"

    fun describe(c: Context): String {
        val am = MusicProbe.audioManager(c)
        val s = AudioManager.STREAM_MUSIC
        val lines = Mode.values().map { "${it.label}. ${Store.get(c, "sound.${it.key}") ?: "Not tested yet"}" }
        return (lines + "Android music volume: ${am.getStreamVolume(s)} of ${am.getStreamMaxVolume(s)}" +
            "Start-up chime: ${Store.get(c, "sound.boot") ?: "Not tested yet (part of the start-up test)"}").joinToString("\n")
    }
}
