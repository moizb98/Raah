package app.raah.probe

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** Plain building blocks: large, high contrast, every button at least 64 dp tall. */
class Ui(private val a: Activity) {
    companion object {
        val BACK = Color.BLACK
        val CARD = Color.rgb(22, 27, 32)
        val TEXT = Color.WHITE
        val SOFT = Color.rgb(190, 200, 208)
        val ACCENT = Color.rgb(255, 194, 75)
        val BUTTON = Color.rgb(48, 58, 68)
    }

    fun dp(v: Int) = (v * a.resources.displayMetrics.density).roundToInt()

    fun column() = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }

    fun text(s: String, size: Float = 18f, color: Int = TEXT, bold: Boolean = false) = TextView(a).apply {
        text = s
        textSize = size
        setTextColor(color)
        setLineSpacing(0f, 1.15f)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun shape(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(10).toFloat()
    }

    fun paint(b: Button, chosen: Boolean) {
        b.background = RippleDrawable(ColorStateList.valueOf(Color.GRAY), shape(if (chosen) ACCENT else BUTTON), null)
        b.setTextColor(if (chosen) Color.BLACK else TEXT)
    }

    fun button(label: String, onTap: (View) -> Unit) = Button(a).apply {
        text = label
        isAllCaps = false
        textSize = 18f
        minHeight = dp(64)
        minimumHeight = dp(64)
        minWidth = dp(64)
        setPadding(dp(14), dp(6), dp(14), dp(6))
        stateListAnimator = null
        paint(this, false)
        setOnClickListener(onTap)
    }

    /** Buttons side by side with equal widths, starting a new row after [perRow]. */
    fun row(vararg views: View, perRow: Int = 3): LinearLayout = column().apply {
        views.toList().chunked(perRow).forEach { group ->
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                group.forEach { v ->
                    addView(v, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
                }
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    fun card(title: String): LinearLayout = column().apply {
        background = shape(CARD)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        addView(text(title, 23f, ACCENT, bold = true))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(0, 0, 0, dp(12)) }
    }

    /** A question for the tester. The answer is saved the moment it is tapped. */
    fun question(q: Question): LinearLayout = column().apply {
        setPadding(0, dp(10), 0, 0)
        addView(text(q.text, 19f, bold = true))
        val buttons = ArrayList<Button>()
        fun show() {
            val now = Store.get(a, "q.${q.id}")
            buttons.forEach { paint(it, it.text == now) }
        }
        q.options.forEach { o ->
            buttons.add(button(o) {
                // Tapping the chosen answer again clears it.
                Store.put(a, "q.${q.id}", if (Store.get(a, "q.${q.id}") == o) null else o)
                show()
            })
        }
        addView(row(*buttons.toTypedArray(), perRow = 4))
        show()
    }
}
