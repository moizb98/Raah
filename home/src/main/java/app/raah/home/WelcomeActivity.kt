package app.raah.home

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.TextView

/**
 * The welcome, 3.6 seconds: the headlights come on in the dark, light runs along the car, then the greeting.
 * A tap skips it. A timer closes it even if drawing stalls, so it can never stay in the way.
 */
class WelcomeActivity : Activity(), Choreographer.FrameCallback {
    private lateinit var car: CarView
    private lateinit var words: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var began = 0L
    private var ended = false
    private var lite = true
    private val ease = DecelerateInterpolator(1.6f)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        lite = Store.lite(this)
        // Always the night look: the car comes out of the dark.
        val look = Look(true, Store.accent(this).colour(true))
        car = CarView(this, look, rounded = false).apply { carShare = 0.66f; reveal = 0f; lightsOn = 0f }
        words = Ui(this, look).text("Welcome, ${Store.name(this)}", 46f).apply {
            typeface = Ui.NUMBERS
            gravity = Gravity.CENTER
            alpha = 0f
        }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(car, MATCH_PARENT, MATCH_PARENT)
            val top = (64 * resources.displayMetrics.density).toInt()
            addView(words, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP).apply { topMargin = top })
            contentDescription = "Welcome. Tap to skip."
            setOnClickListener { Sound.stop(); end() }
        })
        began = SystemClock.uptimeMillis()
        handler.postDelayed({ end() }, LENGTH + 400L)
        Choreographer.getInstance().postFrameCallback(this)
        if (savedInstanceState == null) {
            val preview = intent.getBooleanExtra(PREVIEW, false)
            if (!preview) Journal.add(this, "Welcome shown")
            Sound.play(this, if (preview) 0 else Store.soundDelay(this))
        }
    }

    override fun doFrame(now: Long) {
        if (ended) return
        show((SystemClock.uptimeMillis() - began).toInt())
        if (SystemClock.uptimeMillis() - began >= LENGTH) end() else Choreographer.getInstance().postFrameCallback(this)
    }

    /** Draws the moment [ms] after the start. */
    fun show(ms: Int) {
        fun part(from: Int, to: Int) = ((ms - from) / (to - from).toFloat()).coerceIn(0f, 1f)
        car.lightsOn = part(200, 550)
        car.reveal = ease.getInterpolation(part(700, 2100))
        if (!lite) {
            // The full version also drives the last bit of road and comes to rest.
            val travelled = ease.getInterpolation(part(0, 2600)) * 900f
            car.road = travelled
            car.turn = travelled * 0.9f
        }
        car.invalidate()
        words.alpha = part(1500, 2200)
    }

    private fun end() {
        if (ended) return
        ended = true
        handler.removeCallbacksAndMessages(null)
        if (!intent.getBooleanExtra(PREVIEW, false)) Apps.autoStart(this)
        finish()
        overridePendingTransition(0, 0)
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION", "MissingSuperCall")
    override fun onBackPressed() { Sound.stop(); end() }

    /** Another app, such as the reverse camera, came to the front. Leave without opening anything. */
    override fun onStop() {
        super.onStop()
        if (!ended) { ended = true; handler.removeCallbacksAndMessages(null); finish() }
    }

    companion object {
        const val LENGTH = 3600
        const val PREVIEW = "preview"
        fun play(c: Context) { if (!Apps.tryStart(c, Intent(c, WelcomeActivity::class.java))) Journal.add(c, "Welcome could not open") }
    }
}
