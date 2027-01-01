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

/** The unit's media volume. Whether it also governs Bluetooth music differs from unit to unit, so a change is checked. */
object Volume {
    private var told = ""
    /** False while the unit ignores or refuses changes. Each turn of the ring tries again. */
    var works = true; private set
    private fun am(c: Context) = c.getSystemService(AudioManager::class.java)
    fun most(c: Context) = am(c).getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    fun now(c: Context) = am(c).getStreamVolume(AudioManager.STREAM_MUSIC)
    fun available(c: Context) = works && !am(c).isVolumeFixed

    fun set(c: Context, level: Int) {
        val before = now(c)
        val want = level.coerceIn(0, most(c))
        if (want == before || am(c).isVolumeFixed) return
        try { am(c).setStreamVolume(AudioManager.STREAM_MUSIC, want, 0) } catch (_: Exception) { }
        val after = now(c)
        works = after != before
        tell(c, if (works) "Volume knob works: media volume of ${most(c)} steps" else "Volume knob: the unit did not change its volume")
    }

    private fun tell(c: Context, s: String) { if (told != s) { told = s; Journal.add(c, s) } }
}

object Music {
    private val handler = Handler(Looper.getMainLooper())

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
        val m = session(c) ?: return null
        val md = m.metadata
        val s = m.playbackState
        val length = md?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0 }
        return Song(
            title(md), md?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() },
            md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART),
            playing(m), length, position(s)?.let { if (length != null) it.coerceAtMost(length) else it },
            (s?.actions ?: 0L) and PlaybackState.ACTION_SEEK_TO != 0L,
        )
    }

    private fun position(s: PlaybackState?): Long? {
        if (s == null || s.position < 0) return null
        if (s.state != PlaybackState.STATE_PLAYING || s.lastPositionUpdateTime <= 0) return s.position
        return s.position + ((SystemClock.elapsedRealtime() - s.lastPositionUpdateTime) * s.playbackSpeed).toLong()
    }

    /** Sends a clear "play" or "pause", never a toggle, so that asking a second time can do no harm. */
    fun setPlaying(c: Context, want: Boolean) {
        handler.removeCallbacksAndMessages(null)
        val app = c.applicationContext
        sendPlay(app, want)
        // In the car the unit took up to three seconds to report a change.
        if (hasAccess(app)) handler.postDelayed({ session(app)?.let { if (playing(it) != want) sendPlay(app, want) } }, 3500)
    }

    private fun sendPlay(c: Context, want: Boolean) {
        val m = session(c)
        if (m == null) key(c, if (want) KeyEvent.KEYCODE_MEDIA_PLAY else KeyEvent.KEYCODE_MEDIA_PAUSE)
        else if (want) m.transportControls.play() else m.transportControls.pause()
    }

    fun next(c: Context) { session(c)?.transportControls?.skipToNext() ?: key(c, KeyEvent.KEYCODE_MEDIA_NEXT) }
    fun previous(c: Context) { session(c)?.transportControls?.skipToPrevious() ?: key(c, KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
    fun seek(c: Context, ms: Long) { session(c)?.transportControls?.seekTo(ms) }

    /** Works without any permission: the same as pressing a button on a headset. */
    private fun key(c: Context, code: Int) {
        val am = c.getSystemService(AudioManager::class.java)
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }
}
