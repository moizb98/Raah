package app.raah.home

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.storage.StorageManager
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import kotlin.concurrent.thread

/** A simple file browser with large rows, because cheap units often lack Android's own file picker. */
class PickerActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var list: LinearLayout
    private lateinit var place: TextView
    private val photo get() = intent.getStringExtra(KIND) == PHOTO
    private var here: File? = null
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this, Look.now(this))
        Look.dim(this, ui.look.night)
        window.statusBarColor = ui.look.back
        window.navigationBarColor = ui.look.back
        list = ui.column()
        place = ui.oneLine(ui.text("", 24f, bold = true))
        setContentView(ui.column().apply {
            setBackgroundColor(ui.look.back)
            setPadding(ui.dp(14), ui.dp(12), ui.dp(14), 0)
            addView(ui.line().apply {
                addView(ui.button("Back") { up() }, LinearLayout.LayoutParams(ui.dp(130), WRAP_CONTENT))
                addView(place, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = ui.dp(20) })
                addView(ui.button("Android's file picker") { system() })
            })
            addView(ScrollView(this@PickerActivity).apply { addView(list) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = ui.dp(12) })
        })
        show(null)
    }

    /** Internal storage, plus any USB stick or memory card that Android shows us. */
    private fun roots(): List<Pair<String, File>> {
        val found = LinkedHashMap<String, File>()
        @Suppress("DEPRECATION")
        found[Environment.getExternalStorageDirectory().path] = Environment.getExternalStorageDirectory()
        for (v in getSystemService(StorageManager::class.java).storageVolumes) {
            // The path of a volume is public only from Android 11; before that the same value has another name.
            val f = try { v.javaClass.getMethod("getPathFile").invoke(v) as? File } catch (_: Exception) { null }
            if (f != null) found[f.path] = f
        }
        getExternalFilesDirs(null).filterNotNull().forEach { d -> File(d.path.substringBefore("/Android/")).let { found[it.path] = it } }
        for (base in listOf("/storage", "/mnt")) {
            File(base).listFiles()?.filter { it.isDirectory && it.name !in setOf("emulated", "self", "runtime", "user") }?.forEach { found[it.path] = it }
        }
        return found.values.filter { it.listFiles() != null }.mapIndexed { i, f -> (if (i == 0) "Internal storage" else "USB or card: ${f.name}") to f }
    }

    private fun show(dir: File?) {
        here = dir
        place.text = dir?.name ?: if (photo) "Choose a car photo" else "Choose a sound"
        list.removeAllViews()
        fun row(label: String, accent: Boolean, tap: () -> Unit) = list.addView(ui.button(label) { if (!busy) tap() }.apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            if (accent) setTextColor(ui.look.accent)
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = ui.dp(8) })
        if (dir == null) {
            val r = roots()
            r.forEach { (n, f) -> row(n, true) { show(f) } }
            if (r.isEmpty()) list.addView(ui.text("No storage can be read. Allow Storage under Permissions, or use Android's file picker."))
            else if (r.size == 1) list.addView(ui.text("If you plugged in a USB stick and it is not listed, copy the file to internal storage with the unit's file manager.", 18f, ui.look.soft))
            return
        }
        val types = if (photo) PICTURES else SOUNDS
        val all = (dir.listFiles() ?: emptyArray()).filter { !it.name.startsWith(".") && (it.isDirectory || it.extension.lowercase() in types) }
            .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
        all.take(300).forEach { f -> row(if (f.isDirectory) "${f.name}  ›" else f.name, f.isDirectory) { if (f.isDirectory) show(f) else use(f) } }
        if (all.isEmpty()) list.addView(ui.text(if (photo) "No pictures here." else "No sounds here.", 20f, ui.look.soft))
    }

    private fun up() {
        if (busy) return
        val d = here
        if (d == null) finish() else if (roots().any { it.second.path == d.path }) show(null) else show(d.parentFile)
    }

    @Deprecated("Deprecated in Java")
    @Suppress("MissingSuperCall")
    override fun onBackPressed() = up()

    private fun use(f: File, temporary: Boolean = false) {
        busy = true
        place.text = "Copying…"
        thread(name = "import") {
            val problem = if (photo) Import.photo(this, f.path) else Import.sound(this, f.path)
            if (temporary) f.delete()
            runOnUiThread {
                busy = false
                if (problem == null) { setResult(RESULT_OK); finish() } else place.text = problem
            }
        }
    }

    private fun system() {
        if (busy) return
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType(if (photo) "image/*" else "audio/*").addCategory(Intent.CATEGORY_OPENABLE), 1)
        } catch (_: Exception) {
            place.text = "This unit has no file picker of its own."
        }
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri: Uri = data?.data ?: return
        busy = true
        place.text = "Copying…"
        thread(name = "fetch") {
            val tmp = File(cacheDir, "picked")
            val ok = try { contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }; true } catch (_: Exception) { false }
            runOnUiThread { if (ok) use(tmp, true) else { busy = false; place.text = "This file could not be opened." } }
        }
    }

    companion object {
        const val KIND = "kind"
        const val PHOTO = "photo"
        const val SOUND = "sound"
        private val PICTURES = setOf("jpg", "jpeg", "png", "webp")
        private val SOUNDS = setOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac", "amr", "3gp")
    }
}
