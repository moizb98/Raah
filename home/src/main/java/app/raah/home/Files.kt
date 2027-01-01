package app.raah.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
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

    private fun volume(c: Context) = c.getSystemService(AudioManager::class.java).let { "${it.getStreamVolume(AudioManager.STREAM_MUSIC)} of ${it.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}" }

    /** [wait] is in seconds. */
    fun play(c: Context, wait: Int = 0) {
        val app = c.applicationContext
        val kind = Store.sound(app)
        val mine = ++turn
        val voice = Voice.sound(app)
        if (kind == "off" && voice == null) return
        thread(name = "welcome-sound") {
            val first = if (kind == "off") null else (if (kind == "own") own(app) else null) ?: (RATE to chime())
            // Raah's chime is short and soft enough to speak over. The owner's own sound is heard first.
            val (rate, pcm) = if (first == null) voice!! else if (voice == null) first else mix(first, voice, if (kind == "own") first.second.size / first.first.toDouble() else VOICE_AT)
            Thread.sleep(wait * 1000L)
            // Right after a full start the sound system may not be ready, so try for a few seconds.
            for (attempt in 1..12) {
                if (turn != mine) return@thread Journal.add(app, "Welcome sound skipped")
                if (playOnce(rate, pcm, mine)) return@thread Journal.add(app, "Welcome sound played (try $attempt, music volume ${volume(app)})")
                Thread.sleep(500)
            }
            Journal.add(app, "Welcome sound failed 12 times")
        }
    }

    /** Only the words, for the settings page. */
    fun say(c: Context) {
        val app = c.applicationContext
        val mine = ++turn
        thread(name = "welcome-words") { Voice.sound(app, always = true)?.let { (rate, pcm) -> playOnce(rate, pcm, mine) } }
    }

    private fun playOnce(rate: Int, pcm: ShortArray, mine: Int): Boolean {
        var t: AudioTrack? = null
        try {
            t = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), rate / 2))
                .build()
            t.play()
            var i = 0
            val began = System.nanoTime()
            while (i < pcm.size && turn == mine) {
                // Without waiting, so that a sound system that accepts data but never plays it is noticed.
                val n = t.write(pcm, i, min(rate / 10, pcm.size - i), AudioTrack.WRITE_NON_BLOCKING)
                if (n < 0) return false
                i += n
                if (t.playbackHeadPosition == 0 && System.nanoTime() - began > 2_000_000_000) return false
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
