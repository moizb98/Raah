package app.raah.home

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast

/** Every app on the unit, with the unit's own home screen always at the top. */
class AppsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ui = Ui(this, Look.now(this))
        Look.dim(this, ui.look.night)
        window.statusBarColor = ui.look.back
        window.navigationBarColor = ui.look.back
        val wide = resources.configuration.screenWidthDp
        val bar = ui.line().apply {
            addView(ui.button("Back") { finish() }, LinearLayout.LayoutParams(ui.dp(130), WRAP_CONTENT))
            addView(ui.oneLine(ui.text("All apps", 28f, bold = true)), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = ui.dp(20) })
            HomeChoice.others(this@AppsActivity).take(2).forEach { h ->
                addView(ui.button(if (h.pkg == "com.android.launcher3") "Original home" else h.label) { if (!HomeChoice.open(this@AppsActivity, h)) failed(h) }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = ui.dp(10) })
            }
            addView(ui.button("Raah settings") { startActivity(android.content.Intent(this@AppsActivity, SetupActivity::class.java)); finish() }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = ui.dp(10) })
        }
        val tiles = Apps.refresh(this).map { a ->
            ui.column().apply {
                gravity = Gravity.CENTER
                background = ui.touch(ui.look.card)
                setPadding(ui.dp(8), ui.dp(14), ui.dp(8), ui.dp(14))
                addView(ImageView(this@AppsActivity).apply { setImageDrawable(Apps.icon(this@AppsActivity, a)) }, LinearLayout.LayoutParams(ui.dp(56), ui.dp(56)))
                addView(ui.oneLine(ui.text(a.label, 18f)).apply { gravity = Gravity.CENTER; setPadding(0, ui.dp(8), 0, 0) })
                setOnClickListener { if (Apps.open(this@AppsActivity, a)) finish() else failed(a) }
            }
        }
        setContentView(ui.column().apply {
            setBackgroundColor(ui.look.back)
            setPadding(ui.dp(14), ui.dp(12), ui.dp(14), 0)
            addView(bar)
            addView(ScrollView(this@AppsActivity).apply {
                addView(ui.grid(tiles as List<View>, (wide / 200).coerceIn(2, 6)), MATCH_PARENT, WRAP_CONTENT)
            }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = ui.dp(12) })
        })
    }

    private fun failed(a: AppEntry) = Toast.makeText(this, "${a.label} could not be opened", Toast.LENGTH_LONG).show()
}
