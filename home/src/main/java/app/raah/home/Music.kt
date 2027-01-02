package app.raah.home

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.view.KeyEvent
import kotlin.math.abs
import kotlin.math.roundToInt

/** Exists only so Android lets us read media sessions. It deliberately does nothing with notifications. */
class MediaAccessService : NotificationListenerService()

/** What the music card shows. A null field means the unit does not provide it, so the card leaves it out. */
data class Song(
    val title: String?, val artist: String?, val art: Bitmap?,
    val playing: Boolean, val lengthMs: Long?, val positionMs: Long?, val canSeek: Boolean,
)

data class SessionInfo(val pkg: String, val playing: Boolean, val hasTitle: Boolean)

/**
 * Which media session to follow. This unit also has an empty session (com.hcn.bluetoothservice), and in the
 * car test some play/pause presses did nothing, possibly because Android sent them there. So: first one that is
 * playing with a title, then Bluetooth, then any with a title.
 */
fun pickSession(all: List<SessionInfo>): Int {
    val rules = listOf<(SessionInfo) -> Boolean>(
        { it.playing && it.hasTitle }, { it.pkg == "com.android.bluetooth" }, { it.hasTitle }, { it.playing },
    )
    for (r in rules) all.indexOfFirst(r).let { if (it >= 0) return it }
    return -1
}

/** One way to change the volume. [AGAIN] is the same as the first, but asks the unit to show its own volume bar. */
enum class Way(val label: String) {
    SET("media volume"), AGAIN("media volume with the unit's bar"), STEP("volume steps"), PLAYER("the music app's own volume");
    fun next() = values()[(ordinal + 1) % values().size]
}

/**
 * Changes the volume and checks whether the unit followed. In the car the unit still told the old volume right after a
 * change, or did not change at all, so Raah waits before it judges, and then tries the next way with the same wish.
 */
class Loudness(private val most: Int, private val read: (Way) -> Int, private val later: (Long, () -> Unit) -> Unit, private val ask: (Way, want: Int, from: Int) -> Unit, private val tell: (String) -> Unit) {
    /** The way that worked, or the one being tried. */
    var way = Way.SET; private set
    /** True once the unit has followed, false once every way has failed, null while nobody knows. */
    var works: Boolean? = null; private set
    /** True until the unit has had its time to answer. */
    val busy get() = want >= 0
    private var start = 0
    private var want = -1
    private var turn = 0
    private var failed = 0

    fun to(level: Int) {
        // While the unit has not answered the last wish, the new one counts from that, not from what the unit says.
        val from = if (busy) want else read(way).also { start = it; failed = 0 }
        val n = careful(level.coerceIn(0, most))
        if (n == from) return
        send(n, from)
    }

    /**
     * Two steps at most while a way is only being tried, however far the finger turns. A unit that changed the sound
     * without saying so, or a music app with a volume of its own, must not become loud by it.
     */
    private fun careful(n: Int) = if (failed > 0 && (way == Way.STEP || way == Way.PLAYER)) n.coerceIn((start - 2).coerceAtLeast(0), (start + 2).coerceAtMost(most)) else n

    private fun send(n: Int, from: Int) {
        want = n
        ask(way, n, from)
        val mine = ++turn
        later(WAIT) { if (mine == turn) judge() }
    }

    private fun judge() {
        val now = read(way)
        if (now != start) { works = true; tell("Volume ring works with ${way.label}: $start to $now of $most"); want = -1; return }
        if (want == start) { want = -1; return }
        tell("Volume ring: no change with ${way.label}, still $now of $most, wanted $want")
        way = way.next()
        if (++failed == Way.values().size) { works = false; want = -1; return }
        start = read(way)
        send(careful(want), start)
    }

    companion object { const val WAIT = 1000L }
}

/** The unit's media volume. */
object Volume {
    private val told = HashSet<String>()
    /** Used only in the background, because each look at the volume is a question to the unit's system. */
    @Volatile private var loud: Loudness? = null
    private var app: Context? = null
    /** The newest wish that has not been passed on, or -1. A finger on the ring wishes much faster than a unit answers. */
    private val wish = java.util.concurrent.atomic.AtomicInteger(-1)
    @Volatile private var level = -1
    private val most = Kept(15, 3_600_000) { am(app!!).getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    private val look = Kept(0, 1000) { read(app!!, loud?.takeIf { it.works == true }?.way ?: Way.SET) }
    private val spy = Kept(Unit, 5000) { watch(app!!) }
    private fun am(c: Context) = c.getSystemService(AudioManager::class.java)
    fun most(c: Context): Int { app = c.applicationContext; return most.get() }
    fun now(c: Context): Int { app = c.applicationContext; return look.get().let { if (level >= 0) level else it } }
    /** False only after every way has been tried. The next turn of the ring tries them again. */
    val available get() = loud?.works != false
    val busy get() = wish.get() >= 0 || loud?.busy == true
    /** See [watch]. */
    fun spy(c: Context) { app = c.applicationContext; if (!watched) spy.get() }

    /** The music app can have a volume apart from the media volume. It is counted in the same steps here. */
    private fun read(c: Context, way: Way) = ((if (way == Way.PLAYER) Music.loudness(c)?.let { (it * most(c)).roundToInt() } else null) ?: am(c).getStreamVolume(AudioManager.STREAM_MUSIC)).also { level = it }

    fun set(c: Context, level: Int) {
        val a = c.applicationContext; app = a
        if (wish.getAndSet(level) < 0) Back.ask.run { try { do { val w = wish.get(); pass(a, w) } while (!wish.compareAndSet(w, -1)) } catch (e: Exception) { wish.set(-1); tell(a, "Volume ring: ${e.javaClass.simpleName}") } }
    }

    private fun pass(a: Context, level: Int) {
        val l = loud ?: Loudness(most(a), { read(a, it) }, { ms, run -> Back.ask.later(ms, run) }, { way, want, from -> ask(a, way, want, from) }, { tell(a, it) }).also {
            loud = it
            tell(a, "Volume: ${read(a, Way.SET)} of ${most(a)}, fixed: ${if (am(a).isVolumeFixed) "yes" else "no"}, music app: ${Music.aboutLoudness(a)}")
            tell(a, "Volume of everything: ${all(a).joinToString()}")
        }
        l.to(level)
    }

    /** Every kind of sound that Android knows, by its number, because units differ in which one is the whole unit's. 3 is the media. */
    private fun all(c: Context) = (0..10).map { n -> try { "$n: ${am(c).getStreamVolume(n)} of ${am(c).getStreamMaxVolume(n)}" } catch (_: Exception) { "$n: none" } }
    /** For [Finder], which runs on a thread of its own. */
    fun everything(c: Context) = all(c).joinToString()
    private var seen: List<String>? = null
    private var watched = false

    /** Notes once which volume moves when the unit's own knob or another app changes it. That one is the whole unit's. */
    private fun watch(c: Context) {
        if (watched || busy) { seen = null; return }
        val now = all(c); val before = seen; seen = now
        if (before == null || before == now) return
        watched = true
        Journal.add(c, "Volume changed outside Raah: " + now.indices.filter { now[it] != before[it] }.joinToString { "${before[it]} to ${now[it]}" })
    }

    private fun ask(c: Context, way: Way, want: Int, from: Int) {
        try {
            when (way) {
                Way.SET -> am(c).setStreamVolume(AudioManager.STREAM_MUSIC, want, 0)
                Way.AGAIN -> am(c).setStreamVolume(AudioManager.STREAM_MUSIC, want, AudioManager.FLAG_SHOW_UI)
                Way.STEP -> repeat(abs(want - from)) { am(c).adjustSuggestedStreamVolume(if (want > from) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, AudioManager.STREAM_MUSIC, 0) }
                Way.PLAYER -> Music.loudness(c, want.toFloat() / most(c))
            }
        } catch (e: Exception) { tell(c, "Volume ring: ${way.label} refused, ${e.javaClass.simpleName}") }
    }

    /** Each kind of line once for each start of Raah, so that turning the ring cannot fill the car log. */
    private fun tell(c: Context, s: String) { if (told.add(s.filter { !it.isDigit() })) Journal.add(c, s) }
    /** For the tests, which share one unit. */
    fun forget() { loud = null; told.clear(); seen = null; watched = false; level = -1; wish.set(-1) }
}

/** The step of a player with [most] steps for this share of its volume, at least one away from [now] if it must change. */
fun playerStep(now: Int, most: Int, share: Float): Int {
    val wish = share * most
    val step = wish.roundToInt()
    return if (step != now || abs(wish - now) < 0.01f) step else (if (wish > now) now + 1 else now - 1).coerceIn(0, most)
}

object Music {
    private val handler = Handler(Looper.getMainLooper())
    private var app: Context? = null
    /** What the unit last said. Asked once a second while a screen shows it, never by the screen itself. */
    private val heard = Kept<Heard?>(null, 950) { hear(app!!) }
    private class Heard(val song: Song, val position: PlaybackState?)

    private fun component(c: Context) = ComponentName(c, MediaAccessService::class.java)

    fun hasAccess(c: Context): Boolean {
        val list = Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners") ?: return false
        return list.split(":").any { ComponentName.unflattenFromString(it) == component(c) }
    }

    fun accessScreens(c: Context): List<Intent> {
        val list = arrayListOf(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        if (Build.VERSION.SDK_INT >= 30) {
            list.add(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component(c).flattenToString()))
        }
        list.add(Intent().setClassName("com.android.settings", "com.android.settings.Settings\$NotificationAccessSettingsActivity"))
        return list
    }

    /** Three questions or more to the unit's system, and once it took 25 seconds to answer. Only in the background. */
    private fun session(c: Context): MediaController? {
        if (!hasAccess(c)) return null
        val all = try {
            c.getSystemService(MediaSessionManager::class.java)?.getActiveSessions(component(c)) ?: return null
        } catch (_: Exception) {
            return null
        }
        return all.getOrNull(pickSession(all.map { SessionInfo(it.packageName, playing(it), title(it.metadata) != null) }))
    }

    private fun playing(m: MediaController) = m.playbackState?.state == PlaybackState.STATE_PLAYING

    private fun title(m: MediaMetadata?) = (m?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: m?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE))?.takeIf { it.isNotBlank() }

    fun song(c: Context): Song? {
        app = c.applicationContext
        val h = heard.get() ?: return null
        // The song goes on while nobody asks.
        return h.song.copy(positionMs = position(h.position)?.let { if (h.song.lengthMs != null) it.coerceAtMost(h.song.lengthMs) else it })
    }

    /** Before the first screen needs it. */
    fun soon(c: Context) { app = c.applicationContext; heard.soon() }

    private var cover: Bitmap? = null

    private fun hear(c: Context): Heard? {
        val m = session(c) ?: return null
        val md = m.metadata
        val s = m.playbackState
        val length = md?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0 }
        // Android hands over a new copy of the picture each time. The old one is kept if it is the same.
        val art = (md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART))?.let { new -> cover?.takeIf { it.sameAs(new) } ?: new }
        cover = art
        return Heard(Song(
            title(md), md?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() },
            art, s?.state == PlaybackState.STATE_PLAYING, length, null, (s?.actions ?: 0L) and PlaybackState.ACTION_SEEK_TO != 0L,
        ), s)
    }

    private fun position(s: PlaybackState?): Long? {
        if (s == null || s.position < 0) return null
        if (s.state != PlaybackState.STATE_PLAYING || s.lastPositionUpdateTime <= 0) return s.position
        return s.position + ((SystemClock.elapsedRealtime() - s.lastPositionUpdateTime) * s.playbackSpeed).toLong()
    }

    /** Sends a clear "play" or "pause", never a toggle, so that asking a second time can do no harm. */
    fun setPlaying(c: Context, want: Boolean) {
        AutoPlay.cancel()
        handler.removeCallbacksAndMessages(null)
        val app = c.applicationContext
        tellPlayer { sendPlay(app, want) }
        // In the car the unit took up to three seconds to report a change.
        if (hasAccess(app)) handler.postDelayed({ tellPlayer { session(app)?.let { if (playing(it) != want) sendPlay(app, want) } } }, 3500)
    }

    /** What kept the music from starting by itself, for the car log. */
    @Volatile var why = "not asked yet"; private set

    /**
     * For the start by itself. It asks only the music app that the unit itself names: a general "play" could wake any
     * other app while the phone is not connected yet. Radio or another app that can be heard is left alone.
     */
    fun askToPlay(c: Context) {
        val app = c.applicationContext
        tellPlayer {
            val m = session(app)
            when {
                m == null -> why = "no music app was ready, perhaps the phone was not connected"
                playing(m) -> Unit
                app.getSystemService(AudioManager::class.java).isMusicActive -> why = "another app was playing"
                else -> { why = "${m.packageName} did not answer, perhaps the phone was not connected"; m.transportControls.play() }
            }
        }
    }

    private fun tellPlayer(job: () -> Unit) { Back.ask.run(job); if (app != null) heard.soon() }

    private fun sendPlay(c: Context, want: Boolean) {
        val m = session(c)
        if (m == null) key(c, if (want) KeyEvent.KEYCODE_MEDIA_PLAY else KeyEvent.KEYCODE_MEDIA_PAUSE)
        else if (want) m.transportControls.play() else m.transportControls.pause()
    }

    /** What the music app says about its own volume, for the car log. */
    fun aboutLoudness(c: Context) = session(c)?.playbackInfo?.let { "${it.currentVolume} of ${it.maxVolume}, ${if (it.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE) "its own" else "the unit's"}" } ?: "not known"
    fun loudness(c: Context) = session(c)?.playbackInfo?.takeIf { it.maxVolume > 0 }?.let { it.currentVolume.toFloat() / it.maxVolume }
    /** A wish smaller than one step of the music app still moves it by one. */
    fun loudness(c: Context, share: Float) { session(c)?.let { m -> m.playbackInfo?.let { m.setVolumeTo(playerStep(it.currentVolume, it.maxVolume, share), 0) } } }

    fun next(c: Context) = c.applicationContext.let { a -> tellPlayer { session(a)?.transportControls?.skipToNext() ?: key(a, KeyEvent.KEYCODE_MEDIA_NEXT) } }
    fun previous(c: Context) = c.applicationContext.let { a -> tellPlayer { session(a)?.transportControls?.skipToPrevious() ?: key(a, KeyEvent.KEYCODE_MEDIA_PREVIOUS) } }
    fun seek(c: Context, ms: Long) = c.applicationContext.let { a -> tellPlayer { session(a)?.transportControls?.seekTo(ms) } }

    /** Works without any permission: the same as pressing a button on a headset. */
    private fun key(c: Context, code: Int) {
        val am = c.getSystemService(AudioManager::class.java)
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }
}
