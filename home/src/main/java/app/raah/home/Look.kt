package app.raah.home

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** Our own accent colours. Each has a lighter shade for night and a deeper one that stays readable by day. */
enum class Accent(val key: String, val label: String, private val night: Int, private val day: Int) {
    FEROZA("feroza", "Teal", 0xFF45D0C4.toInt(), 0xFF00756D.toInt()),
    ZAFRAN("zafran", "Amber", 0xFFF7B23B.toInt(), 0xFF8F5A00.toInt()),
    ANAR("anar", "Coral", 0xFFFF7A7F.toInt(), 0xFFB3243A.toInt()),
    NEEM("neem", "Green", 0xFF9AD45F.toInt(), 0xFF3F7112.toInt()),
    NEELA("neela", "Blue", 0xFF4FA8FF.toInt(), 0xFF1F57B8.toInt()),
    CHANDI("chandi", "Silver", 0xFFD5DEE6.toInt(), 0xFF44525E.toInt());

    fun colour(night: Boolean) = if (night) this.night else this.day

    companion object {
        fun byKey(k: String?) = values().find { it.key == k } ?: NEELA
    }
}

/** The colours in use at this moment. */
data class Look(val night: Boolean, val accent: Int) {
    val back = if (night) Color.rgb(9, 15, 20) else Color.rgb(222, 228, 230)
    val card = if (night) Color.rgb(20, 30, 38) else Color.rgb(246, 248, 248)
    val raised = if (night) Color.rgb(35, 49, 60) else Color.rgb(207, 215, 219)
    val text = if (night) Color.rgb(240, 245, 247) else Color.rgb(16, 26, 33)
    val soft = if (night) Color.rgb(163, 180, 190) else Color.rgb(70, 86, 96)
    val onAccent = if (night) Color.rgb(8, 16, 20) else Color.WHITE
    val road = if (night) Color.rgb(14, 22, 28) else Color.rgb(196, 204, 208)
    val skyTop = if (night) Color.rgb(12, 22, 31) else Color.rgb(203, 219, 226)
    val skyLow = if (night) Color.rgb(28, 46, 57) else Color.rgb(240, 241, 236)

    companion object {
        // Lahore. Used for sunset until GPS gives a position, which is used in memory only and never saved.
        private const val LAT = 31.52
        private const val LON = 74.36

        fun brightness(c: Context) = try {
            Settings.System.getInt(c.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        } catch (_: Exception) {
            -1
        }

        fun headlights(c: Context): Boolean {
            if (!Store.headlightSwitch(c)) return false
            val now = brightness(c)
            val usual = Store.int(c, "brightness.usual", 0)
            if (now > usual) Store.put(c, "brightness.usual" to now.toString())
            return headlightsOn(now, maxOf(now, usual))
        }

        /** The level this unit itself uses with the headlights on, measured in the car: 76 of 255. */
        private const val NIGHT_LEVEL = 76

        /**
         * Dims Raah's own screen at night if the unit has not done so. It only ever makes the screen darker, and
         * only while Raah is in front: other apps and the unit's setting are not touched.
         */
        fun dim(a: Activity, night: Boolean) {
            val want = if (night && Store.dimAtNight(a) && brightness(a) > NIGHT_LEVEL) NIGHT_LEVEL / 255f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            val p = a.window.attributes
            if (p.screenBrightness != want) { p.screenBrightness = want; a.window.attributes = p }
        }

        /** The light outside, for the road on the home screen. */
        fun sky(c: Context): Sky {
            val at = Drive.location
            return Sky.now(Store.nightMode(c), System.currentTimeMillis(), at?.latitude ?: LAT, at?.longitude ?: LON, headlights(c))
        }

        fun now(c: Context): Look {
            val at = Drive.location
            val n = isNight(Store.nightMode(c), System.currentTimeMillis(), at?.latitude ?: LAT, at?.longitude ?: LON, headlights(c))
            return Look(n, Store.accent(c).colour(n))
        }
    }
}

/**
 * Raah's own letters. Saira is the face of the home screen. Barlow was drawn after road signs and number plates, and Amiri Quran is made for Quranic text.
 * All are free to include (SIL Open Font License, see assets/fonts-licence.txt).
 */
object Type {
    var sign: Typeface = Typeface.DEFAULT; private set
    var signBold: Typeface = Typeface.DEFAULT_BOLD; private set
    /** Large, quiet figures: the clock. */
    var thin: Typeface = Typeface.DEFAULT; private set
    var body: Typeface = Typeface.DEFAULT; private set
    var medium: Typeface = Typeface.DEFAULT_BOLD; private set

    /** The letters on the home screen's glass. */
    var glass: Typeface = Typeface.DEFAULT; private set
    var glassLight: Typeface = Typeface.DEFAULT; private set
    var glassBold: Typeface = Typeface.DEFAULT_BOLD; private set

    fun load(c: Context) = try {
        glass = c.resources.getFont(R.font.saira_medium)
        glassLight = c.resources.getFont(R.font.saira_light)
        glassBold = c.resources.getFont(R.font.saira_semibold)
        sign = c.resources.getFont(R.font.barlow_condensed_medium)
        signBold = c.resources.getFont(R.font.barlow_condensed_semibold)
        thin = c.resources.getFont(R.font.barlow_condensed_light)
        body = c.resources.getFont(R.font.barlow_regular)
        medium = c.resources.getFont(R.font.barlow_medium)
    } catch (_: Exception) {
        // The unit's own letters then stay in use.
    }
}

/** Plain building blocks: large, high contrast, every button at least 64 dp tall. */
class Ui(private val a: Activity, val look: Look) {
    fun dp(v: Int) = (v * a.resources.displayMetrics.density).roundToInt()

    fun column() = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    fun line() = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

    fun text(s: String, size: Float = 20f, color: Int = look.text, bold: Boolean = false) = TextView(a).apply {
        text = s
        textSize = size
        setTextColor(color)
        typeface = if (bold) MEDIUM else Type.body
    }

    fun oneLine(t: TextView) = t.apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }

    fun shape(color: Int, radius: Int = 18) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    fun touch(color: Int, radius: Int = 18) =
        RippleDrawable(ColorStateList.valueOf(Color.argb(70, 128, 140, 150)), shape(color, radius), shape(Color.WHITE, radius))

    fun button(label: String, chosen: Boolean = false, onTap: () -> Unit) = TextView(a).apply {
        text = label
        textSize = 20f
        gravity = Gravity.CENTER
        typeface = MEDIUM
        minHeight = dp(68)
        minWidth = dp(68)
        setPadding(dp(18), dp(8), dp(18), dp(8))
        isClickable = true
        isFocusable = true
        choose(this, chosen)
        setOnClickListener { onTap() }
    }

    fun choose(b: TextView, chosen: Boolean) {
        b.background = touch(if (chosen) look.accent else look.raised)
        b.setTextColor(if (chosen) look.onAccent else look.text)
        b.isSelected = chosen
    }

    /** Views side by side with equal widths, starting a new row after [perRow]. */
    fun grid(views: List<View>, perRow: Int, gap: Int = 10): LinearLayout = column().apply {
        views.chunked(perRow).forEach { group ->
            val row = line().apply { gravity = Gravity.TOP }
            for (i in 0 until perRow) {
                row.addView(group.getOrNull(i) ?: View(a), LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply {
                    setMargins(if (i == 0) 0 else dp(gap), 0, 0, dp(gap))
                })
            }
            addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    companion object {
        val MEDIUM get() = Type.medium
        val NUMBERS get() = Type.sign
    }
}
