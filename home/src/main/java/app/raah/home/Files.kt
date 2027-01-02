package app.raah.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.SystemClock
import android.media.ExifInterface
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/** Copies the owner's photo and sound into Raah's own storage, so the USB stick is not needed afterwards. */
object Import {
    private const val MAX_SIDE = 900
    private const val MAX_SECONDS = 20

    /** Written beside the old file and then swapped, so that a power cut cannot leave half a file. */
    private fun swapIn(target: File, write: (FileOutputStream) -> Unit) {
        val tmp = File(target.path + ".tmp")
        FileOutputStream(tmp).use { write(it); it.flush(); it.fd.sync() }
        if (!tmp.renameTo(target)) throw java.io.IOException("rename failed")
    }

    /** Returns null when it worked, otherwise a plain explanation. */
    fun photo(c: Context, path: String): String? = try {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, size)
        if (size.outWidth <= 0) "This file could not be read as a picture." else {
            val o = BitmapFactory.Options()
            o.inSampleSize = 1
            while (maxOf(size.outWidth, size.outHeight) / (o.inSampleSize * 2) >= MAX_SIDE) o.inSampleSize *= 2
            val raw = BitmapFactory.decodeFile(path, o)
            if (raw == null) "This file could not be read as a picture." else {
                val k = min(1f, MAX_SIDE / maxOf(raw.width, raw.height).toFloat())
                val m = Matrix().apply { postScale(k, k); postRotate(turned(path)) }
                val small = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
                swapIn(Store.photoFile(c)) { small.compress(if (small.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, it) }
                Store.putOn(c, "car.photo", true)
                null
            }
        }
    } catch (_: Exception) {
        "This picture could not be copied."
    } catch (_: OutOfMemoryError) {
        "This picture is too large for the unit."
    }

    private fun turned(path: String): Float = try {
        when (ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> 0f }
    } catch (_: Exception) {
        0f
    }

    fun sound(c: Context, path: String): String? = try {
        val (rate, pcm) = decode(path)
        if (pcm.size < rate / 10) "This sound is empty." else {
            evenOut(pcm, rate)
            val bytes = ByteBuffer.allocate(pcm.size * 2)
            bytes.asShortBuffer().put(pcm)
            swapIn(Store.soundFile(c)) { f -> DataOutputStream(f).let { it.writeInt(rate); it.write(bytes.array()); it.flush() } }
            Store.put(c, "sound" to "own")
            null
        }
    } catch (_: Exception) {
        "This file could not be read as a sound."
    } catch (_: OutOfMemoryError) {
        "This sound is too large for the unit."
    }

    /** Decodes the first 20 seconds to one channel. */
    private fun decode(path: String): Pair<Int, ShortArray> {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(path)
            val track = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
            ex.selectTrack(track)
            val format = ex.getTrackFormat(track)
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var out = ShortArray(rate * MAX_SECONDS)
            var n = 0
            var sent = false
            val info = MediaCodec.BufferInfo()
            val giveUp = System.nanoTime() + 60_000_000_000
            while (n < out.size && System.nanoTime() < giveUp) {
                if (!sent) codec.dequeueInputBuffer(10_000).let { i ->
                    if (i >= 0) {
                        val size = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (size < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); sent = true }
                        else { codec.queueInputBuffer(i, 0, size, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = codec.outputFormat
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    val r = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    // The real rate can differ from the file's label; nothing has been decoded yet at this point.
                    if (r != rate && n == 0) { rate = r; out = ShortArray(rate * MAX_SECONDS) }
                } else if (o >= 0) {
                    val s = codec.getOutputBuffer(o)!!.apply { position(info.offset); limit(info.offset + info.size) }.order(ByteOrder.nativeOrder()).asShortBuffer()
                    while (s.remaining() >= channels && n < out.size) {
                        var sum = 0
                        repeat(channels) { sum += s.get() }
                        out[n++] = (sum / channels).toShort()
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            return rate to out.copyOf(n)
        } finally {
            try { codec?.stop() } catch (_: Exception) { }
            codec?.release()
            ex.release()
        }
    }
}

/** The welcome sound. It plays over music without asking the music to stop, as the car test showed it can. */
object Sound {
    private const val RATE = 44100
    /** When the words start, in seconds after the chime. */
    const val VOICE_AT = 1.5
    @Volatile private var turn = 0

    /** Our own chime, calculated here: a low note, then three soft rising ones. No sound file is used. */
    fun chime(): ShortArray {
        val notes = listOf(0.0 to 146.83, 0.18 to 293.66, 0.42 to 440.0, 0.70 to 659.26)
        val out = DoubleArray((RATE * 2.6).toInt())
        for ((at, freq) in notes) {
            val start = (at * RATE).toInt()
            for (i in start until out.size) {
                val t = (i - start) / RATE.toDouble()
                out[i] += min(t / 0.03, 1.0) * exp(-2.1 * t) * (sin(2 * PI * freq * t) + 0.25 * sin(4 * PI * freq * t))
            }
        }
        val pcm = ShortArray(out.size) { (out[it] * 0.2 * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort() }
        evenOut(pcm, RATE)
        return pcm
    }

    private fun own(c: Context): Pair<Int, ShortArray>? = try {
        DataInputStream(Store.soundFile(c).inputStream().buffered()).use {
            val rate = it.readInt()
            val bytes = it.readBytes()
            rate to ShortArray(bytes.size / 2).also { s -> ByteBuffer.wrap(bytes).asShortBuffer().get(s) }
        }
    } catch (_: Exception) {
        null
    }

    fun stop() { turn++ }

    private val sounding = java.util.concurrent.atomic.AtomicInteger()
    /** From the moment the sound is asked for until its end. */
    val busy get() = sounding.get() > 0

    private fun volume(c: Context) = c.getSystemService(AudioManager::class.java).let { "${it.getStreamVolume(AudioManager.STREAM_MUSIC)} of ${it.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}" }

    /** [wait] is in seconds. */
    fun play(c: Context, wait: Int = 0) {
        val app = c.applicationContext
        val kind = Store.sound(app)
        val mine = ++turn
        val voice = Voice.sound(app)
        if (kind == "off" && voice == null) return
        sounding.incrementAndGet()
        thread(name = "welcome-sound") { try { welcome(app, kind, voice, mine, wait) } finally { sounding.decrementAndGet() } }
    }

    private fun welcome(app: Context, kind: String, voice: Pair<Int, ShortArray>?, mine: Int, wait: Int) {
        val first = if (kind == "off") null else (if (kind == "own") own(app) else null) ?: (RATE to chime())
        // The words start soon after the sound, which is made softer below them.
        val (rate, pcm) = if (first == null) voice!! else if (voice == null) first else mix(first, voice, VOICE_AT)
        Thread.sleep(wait * 1000L)
        // Right after a full start the sound system may not be ready, so try for a few seconds.
        val h = Hearing(app)
        for (attempt in 1..12) {
            if (turn != mine) return Journal.add(app, "Welcome sound skipped")
            if (playOnce(rate, pcm, mine, h)) return Journal.add(app, (if (turn == mine) "Welcome sound played" else "Welcome sound skipped by a touch") + " (try $attempt, music volume ${volume(app)}${h.story()})")
            Thread.sleep(500)
        }
        Journal.add(app, "Welcome sound failed 12 times")
    }

    /** Only the words, for the settings page. */
    fun say(c: Context) {
        val app = c.applicationContext
        val mine = ++turn
        thread(name = "welcome-words") { Voice.sound(app, always = true)?.let { (rate, pcm) -> playOnce(rate, pcm, mine) } }
    }

    /** Another app, usually the reverse camera, came in front of the welcome. The sound goes on. */
    fun covered() { coveredAt = SystemClock.uptimeMillis() }
    @Volatile private var coveredAt = 0L

    /**
     * How far the sound has come, and what the unit did to it meanwhile. Units may mute the music or stop all sound when
     * the reverse camera opens. Raah cannot hear that, so it notes what the unit says.
     */
    private class Hearing(c: Context) {
        private val am = c.getSystemService(AudioManager::class.java)
        private val began = SystemClock.uptimeMillis()
        private val events = ArrayList<String>()
        private var loud = level()
        private var looked = 0L
        /** The moment of the sound that was played last, so that a broken sound goes on from there. */
        var at = 0
        private var moved = began
        private var still = false

        private fun level() = if (am.isStreamMute(AudioManager.STREAM_MUSIC)) 0 else am.getStreamVolume(AudioManager.STREAM_MUSIC)
        private fun note(s: String) { if (events.size < 6) events.add("after ${(SystemClock.uptimeMillis() - began) / 1000} s $s") }

        /** False if the sound has stood still for so long that it makes no sense to go on. */
        fun look(head: Int): Boolean {
            val now = SystemClock.uptimeMillis()
            if (head != at) { if (still) { still = false; note("the sound went on") }; at = head; moved = now }
            else if (now - moved > 1000 && !still) { still = true; note("the unit held the sound") }
            if (now - looked > 300) {
                looked = now
                val l = level()
                if (l != loud) { note(if (l == 0) "the unit muted the music" else "the unit set the volume from $loud to $l"); loud = l }
            }
            return now - moved < 30_000
        }

        fun broken() { note("the sound broke off"); moved = SystemClock.uptimeMillis() }
        fun story() = (if (coveredAt >= began) listOf("another app in front after ${(coveredAt - began) / 1000} s") else emptyList()).plus(events).joinToString("") { ", $it" }
    }

    /** Plays from where [h] has come to. False if the sound system failed and it makes sense to try again. */
    private fun playOnce(rate: Int, pcm: ShortArray, mine: Int, h: Hearing? = null): Boolean {
        var t: AudioTrack? = null
        try {
            val from = h?.at ?: 0
            t = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), rate / 2))
                .build()
            t.play()
            var i = from
            val began = System.nanoTime()
            while (i < pcm.size && turn == mine) {
                // Without waiting, so that a sound system that accepts data but never plays it is noticed.
                val n = t.write(pcm, i, min(rate / 10, pcm.size - i), AudioTrack.WRITE_NON_BLOCKING)
                if (n < 0) { h?.broken(); return false }
                i += n
                val head = t.playbackHeadPosition
                if (head == 0 && System.nanoTime() - began > 2_000_000_000) return false
                if (h != null && !h.look(from + head)) return true
                if (n == 0) Thread.sleep(20)
            }
            if (turn == mine) { t.stop(); Thread.sleep(400) } else { t.pause(); t.flush() }
            return true
        } catch (_: Exception) {
            return false
        } finally {
            t?.release()
        }
    }
}
