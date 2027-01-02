package app.raah.home

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.SystemClock
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

/** The recorded phrases for directions, in the order of tools/voice/voice.py. Street names are not in it. */
object Talk {
    private const val RATE = 16000
    private const val ARRIVED = 15
    private const val WILL_ARRIVE = 20
    private const val NEW_ROUTE = 21
    private const val STARTED = 22
    private const val NEAREST = 23
    private const val ROUNDABOUT = 24
    private val FAR = mapOf(200 to 16, 500 to 17, 1000 to 18, 2000 to 19)
    private val line = Executors.newSingleThreadExecutor { r -> Thread(r, "talk").apply { isDaemon = true } }
    /** Read when directions start, so that a slow storage cannot make a turn late. Only on the talk thread. */
    private var sound: ByteBuffer? = null
    private var noted = false
    /** For the tests: the phrases asked for. */
    internal val asked = ArrayList<List<Int>>()

    fun on(c: Context) = Store.on(c, "guide.voice", true)

    /** The phrases for a step that is [far] metres away, or 0 for now. */
    fun clips(s: Step, far: Int): List<Int> {
        val what = when (s.turn) { Turn.ROUNDABOUT -> if (s.exit in 1..6) 8 + s.exit else ROUNDABOUT; Turn.ARRIVE -> if (far == 0) ARRIVED else WILL_ARRIVE; else -> s.turn.ordinal }
        return listOfNotNull(FAR[far], what)
    }

    fun turn(c: Context, s: Step, far: Int) = say(c, clips(s, far))
    fun arrived(c: Context, there: Boolean) = say(c, listOf(if (there) ARRIVED else NEAREST))
    fun newRoute(c: Context) = say(c, listOf(NEW_ROUTE))
    fun started(c: Context) = say(c, listOf(STARTED))

    fun ready(c: Context) { val app = c.applicationContext; line.execute { load(app) } }
    fun rest() = line.execute { sound = null }

    private fun load(c: Context): ByteBuffer? = sound ?: try {
        ByteBuffer.wrap(c.assets.open("turns.pcm").use { it.readBytes() }).order(ByteOrder.LITTLE_ENDIAN).also { sound = it }
    } catch (_: Exception) { null }

    private fun say(c: Context, clips: List<Int>) {
        if (!on(c)) return
        asked.add(clips)
        if (asked.size > 50) asked.removeAt(0)
        val app = c.applicationContext
        val at = SystemClock.elapsedRealtime()
        // Words that had to wait are about a turn that is over.
        line.execute { if (SystemClock.elapsedRealtime() - at < 3500) play(app, clips) }
    }

    /** The samples of [clips], one after the other. */
    internal fun samples(b: ByteBuffer, clips: List<Int>): ShortArray {
        fun start(i: Int) = b.getInt(12 + 4 * i)
        val out = ShortArray(clips.sumOf { (start(it + 1) - start(it)) / 2 })
        var n = 0
        for (i in clips) for (p in start(i) until start(i + 1) step 2) out[n++] = b.getShort(p)
        return out
    }

    private fun play(c: Context, clips: List<Int>) {
        val b = load(c) ?: return Journal.add(c, "Directions voice not available")
        val am = c.getSystemService(AudioManager::class.java)
        val how = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(how).build()
        var track: AudioTrack? = null
        try {
            val pcm = samples(b, clips)
            track = AudioTrack.Builder().setAudioAttributes(how)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size * 2).build()
            track.write(pcm, 0, pcm.size)
            am.requestAudioFocus(focus)
            track.play()
            Thread.sleep(pcm.size * 1000L / RATE + 200)
            if (track.playbackHeadPosition == 0) Journal.add(c, "Directions voice made no sound")
            else if (!noted) { noted = true; Journal.add(c, "Directions voice played") }
        } catch (_: Exception) {
            Journal.add(c, "Directions voice failed")
        } finally {
            track?.release()
            am.abandonAudioFocusRequest(focus)
        }
    }
}
