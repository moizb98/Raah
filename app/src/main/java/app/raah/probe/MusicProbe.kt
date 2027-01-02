package app.raah.probe

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.view.KeyEvent

/** Exists only so Android lets us read media sessions. It deliberately does nothing with notifications. */
class MediaAccessService : NotificationListenerService() {
    override fun onListenerConnected() {
        Store.log(this, "MUSIC", "Notification access connected")
    }
}

/** Test 4: what other apps tell us about the music that is playing. */
object MusicProbe {
    private fun component(c: Context) = ComponentName(c, MediaAccessService::class.java)

    fun hasAccess(c: Context): Boolean {
        val list = Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners") ?: return false
        return list.split(":").any { ComponentName.unflattenFromString(it) == component(c) }
    }

    /** Different ways to reach the permission screen, because some units hide the normal one. */
    fun accessScreens(c: Context): List<Intent> {
        val list = ArrayList<Intent>()
        list.add(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        if (Build.VERSION.SDK_INT >= 30) {
            list.add(
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component(c).flattenToString()),
            )
        }
        list.add(Intent().setClassName("com.android.settings", "com.android.settings.Settings\$NotificationAccessSettingsActivity"))
        return list
    }

    /** Null means Android refused, which is different from an empty list. */
    fun sessions(c: Context): List<MediaController>? {
        if (!hasAccess(c)) return null
        return try {
            c.getSystemService(MediaSessionManager::class.java)?.getActiveSessions(component(c))
        } catch (_: Exception) {
            null
        }
    }

    fun audioManager(c: Context): AudioManager = c.getSystemService(AudioManager::class.java)

    fun soundActive(c: Context): Boolean = audioManager(c).isMusicActive

    /** Works without any permission: the same as pressing a button on a headset. */
    fun mediaKey(c: Context, code: Int) {
        val am = audioManager(c)
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    /** Short text used to tell whether a control had any effect. */
    fun snapshot(c: Context): String {
        val m = sessions(c)?.firstOrNull() ?: return "sound active: ${soundActive(c)}"
        return "${stateName(m.playbackState?.state)}, \"${title(m) ?: "no title"}\", at ${clock(positionNow(m))}"
    }

    private fun title(m: MediaController) = m.metadata?.let {
        it.getString(MediaMetadata.METADATA_KEY_TITLE) ?: it.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
    }?.takeIf { it.isNotBlank() }

    fun positionNow(m: MediaController): Long {
        val s = m.playbackState ?: return -1
        if (s.position < 0) return -1
        if (s.state != PlaybackState.STATE_PLAYING || s.lastPositionUpdateTime <= 0) return s.position
        return s.position + ((SystemClock.elapsedRealtime() - s.lastPositionUpdateTime) * s.playbackSpeed).toLong()
    }

    private fun stateName(s: Int?) = when (s) {
        null -> "state not available"
        PlaybackState.STATE_PLAYING -> "playing"
        PlaybackState.STATE_PAUSED -> "paused"
        PlaybackState.STATE_STOPPED -> "stopped"
        PlaybackState.STATE_NONE -> "none"
        PlaybackState.STATE_BUFFERING -> "buffering"
        PlaybackState.STATE_ERROR -> "error"
        else -> "state $s"
    }

    private fun controls(s: PlaybackState?): String {
        val a = s?.actions ?: return "Not available"
        val names = listOf(
            PlaybackState.ACTION_PLAY to "play",
            PlaybackState.ACTION_PAUSE to "pause",
            PlaybackState.ACTION_PLAY_PAUSE to "play/pause",
            PlaybackState.ACTION_SKIP_TO_NEXT to "next",
            PlaybackState.ACTION_SKIP_TO_PREVIOUS to "previous",
            PlaybackState.ACTION_SEEK_TO to "seek",
        ).filter { a and it.first != 0L }.map { it.second }
        val seek = if (a and PlaybackState.ACTION_SEEK_TO == 0L) " (seek: No)" else " (seek: Yes)"
        return names.joinToString().ifEmpty { "none declared" } + seek
    }

    private fun art(md: MediaMetadata?): String {
        if (md == null) return "Not available"
        for (k in listOf(MediaMetadata.METADATA_KEY_ALBUM_ART, MediaMetadata.METADATA_KEY_ART, MediaMetadata.METADATA_KEY_DISPLAY_ICON)) {
            md.getBitmap(k)?.let { return "Yes, ${it.width} x ${it.height}" }
        }
        for (k in listOf(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_ART_URI, MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)) {
            if (!md.getString(k).isNullOrBlank()) return "As a link only"
        }
        return "Not available"
    }

    fun describe(c: Context): String {
        val out = ArrayList<String>()
        out.add("Notification access granted: " + if (hasAccess(c)) "Yes" else "No")
        out.add("Permission screen: " + (Store.get(c, "music.screen") ?: "not opened yet"))
        out.add("Android reports sound playing now: " + if (soundActive(c)) "Yes" else "No")
        out.add("Last button test: " + (Store.get(c, "music.control") ?: "not tested yet"))
        val list = sessions(c)
        when {
            list == null -> out.add("Media sessions: Not available (needs Notification access)")
            list.isEmpty() -> out.add("Media sessions: none active now")
            else -> list.forEachIndexed { i, m -> out.add(describeSession(c, i + 1, m)) }
        }
        return out.joinToString("\n")
    }

    /** Kept separately so the report still shows the best music details even if nothing is playing when it is saved. */
    fun rememberBest(c: Context) {
        val list = sessions(c)?.filter { it.metadata != null } ?: return
        if (list.isEmpty()) return
        for (m in list) {
            val stable = "${m.packageName}|${title(m) != null}|${art(m.metadata)}|${controls(m.playbackState)}"
            if (Store.get(c, "music.seenKey.${m.packageName}") != stable) {
                Store.put(c, "music.seenKey.${m.packageName}", stable)
                Store.put(c, "music.seen.${m.packageName}", describeSession(c, 0, m))
                Store.put(c, "music.seenApps", ((Store.get(c, "music.seenApps") ?: "").split(",") + m.packageName).filter { it.isNotEmpty() }.distinct().joinToString(","))
            }
        }
    }

    fun remembered(c: Context): String =
        (Store.get(c, "music.seenApps") ?: "").split(",").filter { it.isNotEmpty() }
            .mapNotNull { Store.get(c, "music.seen.$it") }.joinToString("\n").ifEmpty { "None seen" }

    private fun describeSession(c: Context, n: Int, m: MediaController): String {
        val md = m.metadata
        val na = "Not available"
        val artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
        val duration = md?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0 }
        val head = if (n > 0) "Session $n" else "Seen earlier"
        return listOf(
            "$head: ${Apps.labelOf(c, m.packageName)} (${m.packageName}), ${stateName(m.playbackState?.state)}",
            "   Title: ${title(m) ?: na}",
            "   Artist: ${artist ?: na}",
            "   Cover art: ${art(md)}",
            "   Length: ${duration?.let { clock(it) } ?: na}   Position: ${clock(positionNow(m))}",
            "   Controls: ${controls(m.playbackState)}",
        ).joinToString("\n")
    }

    /** Uses whichever session is first in Android's order (normally the one playing). */
    fun seekForward(c: Context): String {
        val m = sessions(c)?.firstOrNull() ?: return "no media session"
        val pos = positionNow(m)
        if (pos < 0) return "position not available"
        m.transportControls.seekTo(pos + 10_000)
        return "sent"
    }

}
