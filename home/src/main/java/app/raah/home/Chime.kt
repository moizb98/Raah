package app.raah.home

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.location.Location
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.view.View
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * Decides when to chime: once on passing the limit, and again only after slowing to [REARM] km/h below it.
 * The speed must stay above the limit for a moment, so that one wrong GPS reading does not chime.
 */
class ChimeGate {
    private var limit = 0
    private var armed = true
    private var overSince: Long? = null
    /** The limit that chimed last and has not been slowed down for, and when it last counted. */
    private var told = 0
    private var toldAt = 0L

    /** True when the chime is due. A new limit starts afresh, and the driver gets [grace] ms to slow down to it. */
    fun reading(kmh: Int, limit: Int, atMs: Long, grace: Long = 0): Boolean {
        if (kmh <= told - REARM) told = 0
        // The road may be lost for a moment at an interchange. The same limit then does not chime again.
        if (limit != this.limit) { this.limit = limit; armed = limit != told || atMs - toldAt > 120_000; overSince = if (kmh > limit) atMs + grace else null }
        if (limit <= 0) return false
        if (limit == told) toldAt = atMs
        if (kmh <= limit) {
            overSince = null
            if (kmh <= limit - REARM) armed = true
            return false
        }
        val since = overSince ?: atMs.also { overSince = it }
        if (!armed || atMs - since < HOLD_MS) return false
        armed = false; told = limit; toldAt = atMs
        return true
    }

    companion object {
        const val REARM = 5
        private const val HOLD_MS = 700
    }
}

/** The speed chime. The limit is the owner's own choice. If they want, the road's limit counts instead where it is known. */
object Chime {
    private const val RATE = 44100
    private val gate = ChimeGate()
    private val busy = AtomicBoolean(false)
    private var noted = false

    /** In km/h, 0 when off. It is compared with the speed on the home screen, matched to the speedometer. */
    fun limit(c: Context) = Store.int(c, "chime.limit", 0).let { if (it <= 0) 0 else it.coerceIn(LOWEST, HIGHEST) }
    fun setLimit(c: Context, kmh: Int) = Store.put(c, "chime.limit" to (if (kmh <= 0) 0 else kmh.coerceIn(LOWEST, HIGHEST)).toString())
    fun follows(c: Context) = Store.on(c, "chime.follow", false)
    /** The limit that counts at this moment. */
    fun limitNow(c: Context) = (if (follows(c)) RoadLimit.now(c) else null) ?: limit(c)
    fun muted(c: Context) = Store.on(c, "chime.muted", false)
    fun mute(c: Context, on: Boolean) = Store.putOn(c, "chime.muted", on)

    fun isOver(c: Context): Boolean = limitNow(c).let { l -> l > 0 && (Drive.speed()?.let { matched(it, Store.speedMatch(c)) } ?: 0) > l }

    /** One GPS reading, also while another app is in front. Returns true if the limit was just passed and not muted. */
    fun reading(c: Context, l: Location): Boolean {
        if (!l.hasAccuracy() || l.accuracy > 50) return false
        val kmh = matched(shownSpeed(l.speed.toDouble(), 0) ?: return false, Store.speedMatch(c))
        // Muting keeps the count going, so that unmuting above the limit does not chime at once.
        if (!gate.reading(kmh, limitNow(c), l.elapsedRealtimeNanos / 1_000_000, if (follows(c)) 5000 else 0) || muted(c)) return false
        play(c)
        return true
    }

    /** Two quick high notes, calculated here, unlike the slow rising welcome. */
    fun notes(): ShortArray {
        val out = DoubleArray((RATE * 1.1).toInt())
        for ((at, freq) in listOf(0.0 to 1318.5, 0.17 to 1046.5)) {
            val start = (at * RATE).toInt()
            for (i in start until out.size) {
                val t = (i - start) / RATE.toDouble()
                out[i] += min(t / 0.004, 1.0) * exp(-5.5 * t) * (sin(2 * PI * freq * t) + 0.3 * sin(4 * PI * freq * t))
            }
        }
        return ShortArray(out.size) { (out[it] * 0.3 * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort() }.also { evenOut(it, RATE) }
    }

    /** Plays over the music, which is lowered for a second but does not stop. */
    fun play(c: Context) {
        val app = c.applicationContext
        if (!busy.compareAndSet(false, true)) return
        thread(name = "speed-chime") {
            val am = app.getSystemService(AudioManager::class.java)
            val how = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(how).build()
            var track: AudioTrack? = null
            try {
                val pcm = notes()
                track = AudioTrack.Builder().setAudioAttributes(how)
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size * 2).build()
                track.write(pcm, 0, pcm.size)
                am.requestAudioFocus(focus)
                track.play()
                Thread.sleep(pcm.size * 1000L / RATE + 200)
                // The first one is enough for the car log. More would push out what else happened.
                if (track.playbackHeadPosition == 0) Journal.add(app, "Speed chime made no sound")
                else if (!noted) { noted = true; Journal.add(app, "Speed chime played") }
            } catch (_: Exception) {
                Journal.add(app, "Speed chime failed")
            } finally {
                track?.release()
                am.abandonAudioFocusRequest(focus)
                busy.set(false)
            }
        }
    }

    const val LOWEST = 20
    const val HIGHEST = 160
}

/** Bell button with the limit under it. A tap mutes or unmutes; with no limit set it opens the setting. */
class ChimeKey(private val a: Activity, private val look: Look) : View(a) {
    private val d = resources.displayMetrics.density
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Ui.MEDIUM; strokeCap = Paint.Cap.ROUND }
    private val bell = Path()
    private var limit = -1
    private var muted = false
    private var over = false

    init {
        minimumWidth = (84 * d).toInt()
        minimumHeight = (76 * d).toInt()
        isClickable = true
        isFocusable = true
        setOnClickListener {
            if (Chime.limitNow(a) == 0) a.startActivity(Intent(a, SetupActivity::class.java).putExtra(SetupActivity.PAGE, SetupActivity.SPEED))
            else { Chime.mute(a, !Chime.muted(a)); refresh() }
        }
        refresh()
    }

    /** With a wrap-content size the button keeps its own size instead of filling the space. */
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(resolveSize(suggestedMinimumWidth, w), resolveSize(suggestedMinimumHeight, h))

    /** Call about once a second. */
    fun refresh() {
        val l = Chime.limitNow(a)
        val m = Chime.muted(a)
        val o = Chime.isOver(a)
        if (l == limit && m == muted && o == over) return
        if (limit < 0 || o != over) background = Ui(a, look).touch(if (o) look.accent else look.raised)
        limit = l; muted = m; over = o
        contentDescription = when {
            l == 0 -> "Speed chime is off. Tap to set a limit."
            m -> "Speed chime at $l is muted. Tap to unmute."
            else -> "Speed chime at $l. Tap to mute."
        }
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val quiet = limit == 0 || muted
        ink.color = if (over) look.onAccent else if (quiet) look.soft else look.text
        ink.textSize = 17 * resources.displayMetrics.scaledDensity
        c.drawText(if (limit == 0) "Set limit" else if (muted) "Muted" else "$limit", width / 2f, height - 12 * d, ink)
        val s = 15 * d
        c.save()
        c.translate(width / 2f, 12 * d + s)
        bell.reset()
        bell.moveTo(-s * 0.95f, s * 0.6f)
        bell.cubicTo(-s * 0.45f, s * 0.25f, -s * 0.9f, -s * 0.95f, 0f, -s)
        bell.cubicTo(s * 0.9f, -s * 0.95f, s * 0.45f, s * 0.25f, s * 0.95f, s * 0.6f)
        bell.close()
        ink.style = Paint.Style.FILL
        c.drawPath(bell, ink)
        c.drawCircle(0f, s * 0.8f, s * 0.22f, ink)
        if (quiet) {
            ink.style = Paint.Style.STROKE
            val colour = ink.color
            // A gap in the button's own colour keeps the slash visible on the bell.
            ink.color = if (over) look.accent else look.raised; ink.strokeWidth = 7 * d
            c.drawLine(-s, -s * 0.9f, s, s * 0.9f, ink)
            ink.color = colour; ink.strokeWidth = 3 * d
            c.drawLine(-s, -s * 0.9f, s, s * 0.9f, ink)
            ink.style = Paint.Style.FILL
        }
        c.restore()
    }
}
