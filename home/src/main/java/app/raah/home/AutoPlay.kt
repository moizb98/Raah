package app.raah.home

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** When to ask for the music after the key was turned. No Android here, so that it can be tested alone. */
class PlayPlan(private val start: Long) {
    enum class Act { WAIT, ASK, DONE, GIVE_UP }
    private var quiet: Long? = null
    private var asked: Long? = null
    var tries = 0; private set

    /** [busy] while the welcome is on the screen or can be heard. The phone may connect much later, so it asks again and again. */
    fun step(now: Long, busy: Boolean, playing: Boolean): Act {
        if (playing) return Act.DONE
        // A welcome that never ends must not keep the music away.
        if (busy && quiet == null && now - start < LONGEST_WELCOME) return Act.WAIT
        val q = quiet ?: now.also { quiet = it }
        if (now - q > GIVE_UP) return Act.GIVE_UP
        if (now - q < WAIT || asked?.let { now - it < AGAIN } == true) return Act.WAIT
        asked = now; tries++
        return Act.ASK
    }

    companion object { const val WAIT = 5000L; const val AGAIN = 4000L; const val GIVE_UP = 120_000L; const val LONGEST_WELCOME = 60_000L }
}

/** Starts the music 5 seconds after the welcome, once for each turn of the key. */
object AutoPlay {
    private val hand = Handler(Looper.getMainLooper())
    private var plan: PlayPlan? = null

    fun wanted(c: Context) = Store.on(c, "autoplay", true)

    fun keyOn(c: Context) {
        cancel()
        if (!wanted(c)) return
        val app = c.applicationContext
        val p = PlayPlan(SystemClock.elapsedRealtime()); plan = p
        hand.postDelayed(object : Runnable {
            override fun run() {
                if (plan !== p) return
                when (p.step(SystemClock.elapsedRealtime(), WelcomeActivity.open || Sound.busy, Music.song(app)?.playing == true)) {
                    PlayPlan.Act.DONE -> { plan = null; return Journal.add(app, if (p.tries == 0) "Music was already playing" else "Music started by itself (try ${p.tries})") }
                    PlayPlan.Act.GIVE_UP -> { plan = null; return Journal.add(app, "Music did not start by itself after ${p.tries} tries: ${Music.why}") }
                    PlayPlan.Act.ASK -> if (Music.hasAccess(app)) Music.askToPlay(app) else {
                        // Without the song details Raah cannot see whether it worked, so it asks only once.
                        plan = null; Music.setPlaying(app, true); return Journal.add(app, "Music asked to start, once")
                    }
                    PlayPlan.Act.WAIT -> Unit
                }
                hand.postDelayed(this, 1000)
            }
        }, 1000)
    }

    /** The key was turned off, or the owner chose play or pause themselves. */
    fun cancel() { plan = null; hand.removeCallbacksAndMessages(null) }
}
