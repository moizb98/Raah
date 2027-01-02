package app.raah.probe

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.SystemClock

/** Says that a song is playing, without any sound. The simulated unit has no Bluetooth music. */
class TestSongService : Service() {
    private var session: MediaSession? = null

    override fun onBind(i: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("song", "Test song", NotificationManager.IMPORTANCE_MIN))
        startForeground(9, Notification.Builder(this, "song").setSmallIcon(android.R.drawable.ic_media_play).build())
        session = MediaSession(this, "test song").apply {
            setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "Test song").putString(MediaMetadata.METADATA_KEY_ARTIST, "Raah Test")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, 3_600_000).build())
            setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0, 1f, SystemClock.elapsedRealtime()).setActions(PlaybackState.ACTION_PLAY_PAUSE).build())
            isActive = true
        }
    }

    override fun onDestroy() { session?.release(); super.onDestroy() }
}
