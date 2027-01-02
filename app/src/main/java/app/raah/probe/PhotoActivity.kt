package app.raah.probe

import android.app.Activity
import android.os.Bundle
import android.text.Layout
import android.text.StaticLayout
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/** The report in large text, one screen at a time, so that each page can be photographed. */
class PhotoActivity : Activity() {
    private lateinit var body: TextView
    private lateinit var where: TextView
    private var report = ""
    private var pages: List<String> = emptyList()
    private var page = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        page = savedInstanceState?.getInt("page") ?: 0
        val ui = Ui(this)
        report = Report.build(this)
        body = ui.text("", 22f).apply { setPadding(ui.dp(18), ui.dp(10), ui.dp(18), ui.dp(4)) }
        where = ui.text("", 20f, Ui.ACCENT, bold = true).apply { gravity = Gravity.CENTER }
        val saved = intent.getStringExtra("saved")
        setContentView(ui.column().apply {
            setBackgroundColor(Ui.BACK)
            if (saved != null) addView(ui.text(saved, 18f, Ui.ACCENT).apply { setPadding(ui.dp(18), ui.dp(6), ui.dp(18), 0) })
            addView(body, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(ui.row(ui.button("Close") { finish() }, ui.button("Previous") { go(-1) }, where, ui.button("Next") { go(1) }, perRow = 4))
        })
        body.addOnLayoutChangeListener { _: View, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) body.post { paginate() }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("page", page)
    }

    /** Cuts at real line ends after wrapping, so no line is hidden or split between two photos. */
    private fun paginate() {
        val width = body.width - body.paddingLeft - body.paddingRight
        val height = body.height - body.paddingTop - body.paddingBottom
        if (width <= 0 || height <= 0) return
        val l = StaticLayout.Builder.obtain(report, 0, report.length, body.paint, width)
            .setLineSpacing(body.lineSpacingExtra, body.lineSpacingMultiplier)
            .setIncludePad(body.includeFontPadding)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setBreakStrategy(body.breakStrategy)
            .setHyphenationFrequency(body.hyphenationFrequency)
            .build()
        val out = ArrayList<String>()
        var first = 0
        while (first < l.lineCount) {
            var last = first
            while (last + 1 < l.lineCount && l.getLineBottom(last + 1) - l.getLineTop(first) <= height - body.paint.descent()) last++
            out.add(report.substring(l.getLineStart(first), l.getLineEnd(last)).trimEnd('\n'))
            first = last + 1
        }
        pages = out
        go(0)
    }

    private fun go(step: Int) {
        if (pages.isEmpty()) return
        page = (page + step).coerceIn(0, pages.size - 1)
        body.text = pages[page]
        where.text = getString(R.string.page_of, page + 1, pages.size)
    }
}
