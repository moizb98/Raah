package app.raah.home

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.max

/**
 * The welcome: in the dark the headlights come on, light runs along the car, and the owner's words appear and are
 * spoken. Then the travel dua, in silence. A tap skips it. A timer closes it even if drawing stalls, so it can
 * never stay in the way.
 */
class WelcomeActivity : Activity(), Choreographer.FrameCallback {
    private var yaris: NightCar? = null
    private var car: CarView? = null
    private lateinit var words: TextView
    private lateinit var dua: View
    private val handler = Handler(Looper.getMainLooper())
    private var began = 0L
    private var ended = false
    private val ease = DecelerateInterpolator(1.6f)
    /** When the words make room for the dua, and when everything is over. */
    private var wordsEnd = WORDS
    private var length = WORDS

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        val preview = intent.getBooleanExtra(PREVIEW, false)
        val wait = if (preview) 0 else Store.soundDelay(this)
        val spoken = Voice.length(this)
        // The words stay until they have been spoken, within reason.
        if (spoken > 0) wordsEnd = max(WORDS, wait * 1000 + (Sound.VOICE_AT * 1000).toInt() + spoken + 500).coerceAtMost(LONGEST)
        length = wordsEnd + if (Store.dua(this)) DUA else 0
        // Always the night look: the car comes out of the dark.
        val look = Look(true, Store.accent(this).colour(true))
        val ui = Ui(this, look)
        val mine = Store.yaris(this)
        val wide = resources.configuration.screenWidthDp >= 900
        words = ui.text(Store.welcomeText(this), 76f).apply {
            typeface = Type.sign
            gravity = if (mine && wide) Gravity.CENTER_VERTICAL or Gravity.START else Gravity.CENTER
            maxLines = 4
            alpha = 0f
            setAutoSizeTextTypeUniformWithConfiguration(30, if (wide) 76 else 46, 2, TypedValue.COMPLEX_UNIT_SP)
        }
        dua = ui.column().apply {
            gravity = Gravity.CENTER
            alpha = 0f
            setPadding(ui.dp(60), 0, ui.dp(60), 0)
            addView(ui.text(DUA_ARABIC, if (wide) 46f else 30f).apply {
                gravity = Gravity.CENTER
                textDirection = View.TEXT_DIRECTION_RTL
                typeface = try { resources.getFont(R.font.amiri_quran) } catch (_: Exception) { Typeface.DEFAULT }
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(ui.text(DUA_ENGLISH, if (wide) 27f else 20f, Color.rgb(206, 214, 222)).apply { gravity = Gravity.CENTER; typeface = Type.body; setLineSpacing(0f, 1.15f) },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(18) })
        }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            if (mine) {
                yaris = NightCar(this@WelcomeActivity, Store.plate(this@WelcomeActivity)).also { addView(it, MATCH_PARENT, MATCH_PARENT) }
                if (wide) addView(words, FrameLayout.LayoutParams(ui.dp(450), ui.dp(330), Gravity.START or Gravity.CENTER_VERTICAL).apply { leftMargin = ui.dp(56); bottomMargin = ui.dp(40) })
                else addView(words, FrameLayout.LayoutParams(MATCH_PARENT, ui.dp(140), Gravity.TOP).apply { topMargin = ui.dp(30) })
            } else {
                car = CarView(this@WelcomeActivity, look, rounded = false).apply { carShare = 0.66f; reveal = 0f; lightsOn = 0f }.also { addView(it, MATCH_PARENT, MATCH_PARENT) }
                addView(words, FrameLayout.LayoutParams(MATCH_PARENT, ui.dp(150), Gravity.TOP).apply { topMargin = ui.dp(40) })
            }
            addView(dua, MATCH_PARENT, MATCH_PARENT)
            contentDescription = "Welcome. Tap to skip."
            setOnClickListener { Sound.stop(); end() }
        })
        began = SystemClock.uptimeMillis()
        handler.postDelayed({ end() }, length + 400L)
        Choreographer.getInstance().postFrameCallback(this)
        if (savedInstanceState == null) {
            if (!preview) Journal.add(this, "Welcome shown")
            Sound.play(this, wait)
        }
    }

    override fun doFrame(now: Long) {
        if (ended) return
        show((SystemClock.uptimeMillis() - began).toInt())
        if (SystemClock.uptimeMillis() - began >= length) end() else Choreographer.getInstance().postFrameCallback(this)
    }

    /** Draws the moment [ms] after the start. */
    fun show(ms: Int) {
        fun part(from: Int, to: Int) = ((ms - from) / (to - from).toFloat()).coerceIn(0f, 1f)
        val away = if (length > wordsEnd) part(wordsEnd - 300, wordsEnd + 400) else 0f
        yaris?.apply {
            // The lamps catch, dip for a moment and then stay, as halogen lamps do.
            lamps = (if (ms < 420) part(250, 330) * 0.75f else if (ms < 560) 0.35f else 0.35f + 0.65f * part(560, 820)) * (1 - 0.86f * away)
            edge = ease.getInterpolation(part(800, 2000)) * (1 - 0.8f * away)
            paint = ease.getInterpolation(part(1400, 3000)) * (1 - 0.92f * away)
            invalidate()
        }
        car?.apply { lightsOn = part(200, 550); reveal = ease.getInterpolation(part(700, 2100)); alpha = 1 - 0.85f * away; invalidate() }
        words.alpha = part(1500, 2200) * (1 - part(wordsEnd - 300, wordsEnd + 50).let { if (length > wordsEnd) it else 0f })
        dua.alpha = if (length > wordsEnd) part(wordsEnd + 100, wordsEnd + 600) * (1 - part(length - 350, length - 20)) else 0f
    }

    /** The moment at which the dua can be read best. For the tests. */
    val duaAt get() = (wordsEnd + length) / 2

    private fun end() {
        if (ended) return
        ended = true; open = false
        handler.removeCallbacksAndMessages(null)
        if (!intent.getBooleanExtra(PREVIEW, false)) Apps.autoStart(this)
        finish()
        overridePendingTransition(0, android.R.anim.fade_out)
    }

    @Deprecated("Deprecated in Java")
    @Suppress("MissingSuperCall")
    override fun onBackPressed() { Sound.stop(); end() }

    /** Another app, such as the reverse camera, came to the front. Leave without opening anything. The sound plays to its end. */
    override fun onStop() {
        super.onStop()
        if (!ended) { Sound.covered(); ended = true; open = false; handler.removeCallbacksAndMessages(null); finish() }
    }

    companion object {
        /** In milliseconds: the least time for the words, the most when they are spoken, and the time for the dua. */
        const val WORDS = 4200
        const val LONGEST = 12_000
        const val DUA = 4200
        const val PREVIEW = "preview"
        /** Quran 43:13-14. Text and meaning compared with quran.com on 2027-01-01. Do not retype: copy it exactly. */
        const val DUA_ARABIC = "سُبْحَـٰنَ ٱلَّذِى سَخَّرَ لَنَا هَـٰذَا وَمَا كُنَّا لَهُۥ مُقْرِنِينَ وَإِنَّآ إِلَىٰ رَبِّنَا لَمُنقَلِبُونَ"
        const val DUA_ENGLISH = "Glory be to the One Who has subjected these for us, for we could have never done so on our own. And surely to our Lord we will all return."
        /** From the moment the welcome is asked for until it is over. */
        var open = false; internal set
        fun play(c: Context) { open = Apps.tryStart(c, Intent(c, WelcomeActivity::class.java)); if (!open) Journal.add(c, "Welcome could not open") }
    }
}

/** The Yaris in the dark. Three pictures, one for each kind of light, are added up, so each light can come on by itself. */
class NightCar(c: Context, private val plateText: String) : View(c) {
    private val layers = intArrayOf(R.drawable.welcome_lamps, R.drawable.welcome_rim, R.drawable.welcome_key).map { picture(c, it) }
    var lamps = 0f
    var edge = 0f
    var paint = 0f
    private val add = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val plate = Plate(floatArrayOf(623.6f, 405.9f, 722.2f, 411.5f, 722.4f, 445.2f, 624f, 439f), Color.rgb(178, 180, 180), Color.rgb(16, 17, 20), Type.sign)
    private val box = RectF(0f, 0f, 1280f, 720f)

    override fun onDraw(c: Canvas) {
        c.drawColor(Color.BLACK)
        val s = max(width / 1280f, height / 720f)
        c.save()
        // In split-screen the car itself stays in view.
        c.translate((width - 1280 * s) * if (width < 900) 0.72f else 0.5f, (height - 720 * s) / 2)
        c.scale(s, s)
        for ((i, k) in floatArrayOf(lamps, edge, paint).withIndex()) if (k > 0.004f) { add.alpha = (k * 255).toInt(); c.drawBitmap(layers[i], null, box, add) }
        plate.draw(c, plateText, (paint * 255).toInt())
        c.restore()
    }
}
