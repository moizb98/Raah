package app.raah.probe

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** The one test screen: ten cards, one for each question in Phase 0. */
class MainActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var full: View
    private lateinit var small: View
    private val handler = Handler(Looper.getMainLooper())
    private val live = ArrayList<Pair<TextView, () -> String>>()

    private var opening: String? = null
    private var openingAt = 0L
    private var awayFromMusic = false
    private var lastSignal: String? = null
    private var lightTestEnds = 0L
    private var lightChanges = ArrayList<String>()
    private var reportToExport: String? = null

    private val tick = object : Runnable {
        override fun run() {
            safely("home") { HomeProbe.check(this@MainActivity) }
            safely("music") { MusicProbe.rememberBest(this@MainActivity) }
            safely("lights") { watchLights() }
            refresh()
            keepScreenOnDuringTests()
            handler.postDelayed(this, REFRESH_MS)
        }
    }

    // ------------------------------------------------------------ life cycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Guard.homeStarting(this)
        handler.postDelayed({ Guard.homeIsFine(this) }, 10_000)
        ui = Ui(this)
        full = buildScreen()
        small = ui.text("Raah Test\nsmall window", 16f, Ui.ACCENT, bold = true).apply {
            gravity = Gravity.CENTER
            setBackgroundColor(Ui.CARD)
            visibility = View.GONE
        }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Ui.BACK)
            addView(full)
            addView(small, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        })
        if (savedInstanceState == null) noteHowStarted(intent)
        if (StartupService.isOn(this)) StartupService.start(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        noteHowStarted(intent)
    }

    private fun noteHowStarted(i: Intent) {
        if (i.hasCategory(Intent.CATEGORY_HOME)) {
            Store.log(this, "BOOT", "Raah Test shown as the home screen")
            // Only an opening soon after power-on is the unit's own doing; later it is the Home button.
            if (SystemClock.elapsedRealtime() < 120_000) {
                Store.put(this, "home.startedByUnit", "Yes, ${secs(SystemClock.elapsedRealtime())} after power-on")
            }
        }
    }

    override fun onResume() {
        super.onResume()
        safely("apps") { Apps.refresh(this) }
        safely("light sensor") { LightProbe.listen(this) }
        if (awayFromMusic) returnedFromMusic()
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        LightProbe.unlisten(this)
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        Guard.homeIsFine(this)
        // Never leave GPS running out of sight.
        GpsProbe.stop(this)
        opening?.let {
            val ms = SystemClock.elapsedRealtime() - openingAt
            if (ms < 10_000) {
                Store.put(this, "open.$it", "Yes, in ${secs(ms)}")
                Store.log(this, "OPEN", "$it app opened in ${secs(ms)}")
            }
        }
        opening = null
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (isFinishing) GpsProbe.stop(this)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // As the home screen there is nothing to go back to.
        if (!HomeProbe.isDefault(this)) super.onBackPressed()
    }

    override fun onMultiWindowModeChanged(inMulti: Boolean, newConfig: Configuration) {
        super.onMultiWindowModeChanged(inMulti, newConfig)
        if (inMulti && !isInPictureInPictureMode) Store.put(this, "bg.splitSeen", "Yes")
        Store.log(this, "WINDOW", "Several windows: " + if (inMulti) "on" else "off")
    }

    override fun onPictureInPictureModeChanged(inPip: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(inPip, newConfig)
        full.visibility = if (inPip) View.GONE else View.VISIBLE
        small.visibility = if (inPip) View.VISIBLE else View.GONE
        if (inPip) Store.put(this, "bg.pipSeen", "Yes")
        Store.log(this, "WINDOW", "Small floating window: " + if (inPip) "on" else "off")
    }

    private val failed = HashSet<String>()

    /** One odd answer from the firmware must not crash the app. Each kind of failure is noted once. */
    private fun safely(what: String, action: () -> Unit) {
        try {
            action()
        } catch (e: Exception) {
            if (failed.add(what)) Store.log(this, "PROBLEM", "$what: ${e.javaClass.simpleName} ${e.message?.take(120)}")
        }
    }

    /** Only while a test needs it. Otherwise the unit's own screen and sleep settings apply. */
    private fun keepScreenOnDuringTests() {
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (GpsProbe.running || lightTestEnds != 0L) window.addFlags(flag) else window.clearFlags(flag)
    }

    // ------------------------------------------------------------ screen

    private fun refresh() {
        live.forEach { (view, text) ->
            val new = try {
                text()
            } catch (e: Exception) {
                // One odd firmware answer must not stop the other tests.
                "Not available (${e.javaClass.simpleName})"
            }
            if (view.text.toString() != new) view.text = new
        }
    }

    private fun buildScreen(): View {
        val list = ui.column().apply { setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12)) }

        fun card(title: String, help: String, status: () -> String, vararg more: View) {
            val c = ui.card(title)
            c.addView(ui.text(help, 18f, Ui.SOFT))
            val t = ui.text("", 18f).apply { setPadding(0, ui.dp(8), 0, ui.dp(8)) }
            c.addView(t)
            live.add(t to status)
            more.forEach { c.addView(it) }
            list.addView(c)
        }

        card("1. Device", "Nothing to do here. These facts are read from the unit.", { DeviceProbe.describe(this) })

        card(
            "2. Home app",
            "Tap the first button, then the second and choose Raah Test (\"Always\" if asked). Turn the key off and on, then look here again. The third button puts everything back.",
            { HomeProbe.describe(this) },
            ui.row(
                ui.button("1. Offer Raah Test as home") { HomeProbe.setOffered(this, true); refresh() },
                ui.button("2. Choose the home app") { chooseHome() },
                ui.button("3. Put the unit's own home back") { HomeProbe.setOffered(this, false); refresh(); toast("Raah Test is no longer a home app") },
            ),
            ui.question(Questions.camera),
        )

        card(
            "3. Start-up",
            "Switch the test on, then turn the key off and on three times: after 1 minute, after 10 minutes, and after a night. A short chime should play each time.",
            { StartupService.describe(this) },
            ui.row(
                ui.button("Switch start-up test ON") { StartupService.setOn(this, true); refresh() },
                ui.button("Switch it off") { StartupService.setOn(this, false); refresh() },
                perRow = 2,
            ),
            ui.question(Questions.coldBoot),
            ui.question(Questions.chime),
        )

        card(
            "4. Music",
            "Open the permission screen and allow Raah Test. Start music in your Bluetooth app, come back here, and try the buttons.",
            { MusicProbe.describe(this) },
            ui.row(
                ui.button("Open permission screen") { openAccess(0) },
                ui.button("Try a second way") { openAccess(1) },
                ui.button("Try a third way") { openAccess(2) },
            ),
            ui.question(Questions.access),
            ui.row(
                ui.button("Previous") { control("previous", KeyEvent.KEYCODE_MEDIA_PREVIOUS) },
                ui.button("Play / pause") { control("play/pause", KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) },
                ui.button("Next") { control("next", KeyEvent.KEYCODE_MEDIA_NEXT) },
                ui.button("Jump 10 s ahead") { seek() },
                perRow = 4,
            ),
            ui.question(Questions.controls),
        )

        card(
            "5. Music in the background (most important)",
            "First choose the Bluetooth music app in card 9. Then open it here, start music, press the unit's Home button, and come back to Raah Test. Listen for 30 seconds.",
            { Report.background(this) },
            ui.row(ui.button("Open the music app") { openMusicForBackgroundTest(false) }, perRow = 1),
            ui.question(Questions.bgHome),
            ui.row(
                ui.button("Small window test") { pipTest() },
                ui.button("Split-screen: open music app beside") { openMusicForBackgroundTest(true) },
                perRow = 2,
            ),
            ui.question(Questions.bgPip),
            ui.question(Questions.bgSplit),
        )

        card(
            "6. GPS",
            "Park under open sky and tap Start. Wait up to 5 minutes. For speed and heading, leave it running on this screen, drive normally without touching it, and stop it when parked again. Your position is never saved.",
            { GpsProbe.describe(this) },
            ui.row(
                ui.button("Start GPS test") { startGps() },
                ui.button("Stop") { GpsProbe.stop(this); refresh() },
                ui.button("Location settings") { open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
            ),
        )

        card(
            "7. Sound",
            "Play music first, then tap each sound and answer.",
            { SoundProbe.describe(this) },
            ui.row(*SoundProbe.Mode.values().map { m ->
                ui.button(m.label) { SoundProbe.overMusic(this, m) { if (!isDestroyed) refresh() } }
            }.toTypedArray()),
            ui.question(Questions.soundA),
            ui.question(Questions.soundB),
            ui.question(Questions.soundC),
        )

        card(
            "8. Speed",
            "Plays a 10 second car animation and comes back by itself.",
            { Report.speed(this) },
            ui.row(ui.button("Start animation") { startActivity(Intent(this, SpeedActivity::class.java)) }, perRow = 1),
            ui.question(Questions.smooth),
        )

        card(
            "9. App opening",
            "Tell Raah Test which app is which, then open each one and come back.",
            { Apps.describe(this) },
            ui.row(
                ui.button("Choose Bluetooth music app") { pick("Which one is the Bluetooth music app?") { a -> Apps.choose(this, Apps.MUSIC, a) } },
                ui.button("Choose Open Headunit") { pick("Which one is Open Headunit?") { a -> Apps.choose(this, Apps.HEADUNIT, a) } },
                ui.button("Open Bluetooth music") { openRole(Apps.MUSIC) },
                ui.button("Open Open Headunit") { openRole(Apps.HEADUNIT) },
                perRow = 2,
            ),
            ui.row(ui.button("Show all apps (tap one to open it)") { pick("Tap an app to open it") { a -> open(a.intent()) } }, perRow = 1),
        )

        card(
            "10. Light signal",
            "Tap Start. Within 60 seconds switch the headlights on, wait 10 seconds, and switch them off.",
            { LightProbe.describe(this) + lightCountdown() },
            ui.row(ui.button("Start 60 second headlight test") { startLightTest() }, perRow = 1),
            ui.question(Questions.lights),
        )

        list.addView(ui.row(
            ui.button("Save to USB or another folder") { exportReport() },
            ui.button("Erase all results") { confirmErase() },
            perRow = 2,
        ))

        val bar = ui.row(
            ui.text("Raah Test ${BuildConfig.VERSION_NAME}", 20f, Ui.ACCENT, bold = true).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ui.dp(12), 0, 0, 0) },
            ui.button("Unit's own home") { openStockHome() },
            ui.button("Android settings") { open(Intent(Settings.ACTION_SETTINGS)) },
            ui.button("Save report") { saveReport() }.also { ui.paint(it, true) },
            perRow = 4,
        )
        return ui.column().apply {
            addView(bar)
            addView(ScrollView(this@MainActivity).apply { addView(list) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
    }

    // ------------------------------------------------------------ actions

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    /** Opens another screen or app. Returns false, and says so, when the unit does not have it. */
    private fun open(i: Intent): Boolean = try {
        startActivity(i)
        true
    } catch (e: Exception) {
        toast("The unit could not open this")
        Store.log(this, "OPEN", "Could not open ${i.action ?: i.component?.flattenToShortString()}: ${e.javaClass.simpleName}")
        false
    }

    private fun openStockHome() {
        val homes = HomeProbe.otherHomes(this)
        when (homes.size) {
            0 -> toast("No other home screen found")
            1 -> open(homeIntent(homes[0]))
            else -> choose("Which home screen?", homes) { open(homeIntent(it)) }
        }
    }

    private fun homeIntent(a: AppEntry) = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        .setClassName(a.pkg, a.activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun chooseHome() {
        if (!HomeProbe.offered(this)) {
            toast("Tap button 1 first")
            return
        }
        if (HomeProbe.isDefault(this)) {
            toast("Raah Test is already the home app")
            return
        }
        val role = HomeProbe.roleIntent(this)
        if (role != null) {
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(role, REQUEST_ROLE)
                return
            } catch (_: Exception) {
                Store.log(this, "HOME", "The home app question could not be shown")
            }
        }
        openHomeSettings()
    }

    private fun openHomeSettings() {
        if (!open(Intent(Settings.ACTION_HOME_SETTINGS))) {
            // Last resort: pressing Home makes Android ask which home app to use.
            open(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun openAccess(way: Int) {
        val i = MusicProbe.accessScreens(this).getOrNull(way)
        val result = when {
            i == null -> "way ${way + 1} does not exist on this Android version"
            open(i) -> "way ${way + 1} opened"
            else -> "way ${way + 1} is missing on this unit"
        }
        Store.put(this, "music.screen", result)
        Store.log(this, "MUSIC", "Permission screen: $result")
        refresh()
    }

    private fun control(name: String, key: Int) = tryControl(name) { MusicProbe.mediaKey(this, key); "sent" }

    private fun seek() = tryControl("jump ahead") { MusicProbe.seekForward(this) }

    private fun tryControl(name: String, action: () -> String) {
        val before = MusicProbe.snapshot(this)
        val sent = action()
        handler.postDelayed({
            val text = "$name $sent. Before: $before. After: ${MusicProbe.snapshot(this)}"
            Store.put(this, "music.control", text)
            Store.log(this, "MUSIC", text)
            refresh()
        }, 2000)
    }

    private fun openRole(role: String): Boolean {
        val app = Apps.chosen(this, role)
        if (app == null) {
            toast("Choose the app in card 9 first")
            return false
        }
        return openAs(role, app.intent())
    }

    private fun openAs(role: String, i: Intent): Boolean {
        opening = role
        openingAt = SystemClock.elapsedRealtime()
        if (open(i)) return true
        opening = null
        Store.put(this, "open.$role", "No, the unit refused")
        return false
    }

    private fun openMusicForBackgroundTest(beside: Boolean) {
        if (beside && !isInMultiWindowMode) {
            toast("First put Raah Test in split-screen: press the recent-apps button and hold or tap the Raah Test icon. If there is no such choice, answer \"No split-screen\".")
            return
        }
        val app = Apps.chosen(this, Apps.MUSIC)
        if (app == null) {
            toast("Choose the Bluetooth music app in card 9 first")
            return
        }
        val i = app.intent()
        if (beside) i.addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
        if (openAs(Apps.MUSIC, i)) awayFromMusic = true
    }

    /** Samples for 30 seconds after coming back, because some apps stop only after a delay. */
    private fun returnedFromMusic() {
        awayFromMusic = false
        val began = SystemClock.elapsedRealtime()
        val samples = ArrayList<String>()
        fun sample() {
            val s = (SystemClock.elapsedRealtime() - began) / 1000
            samples.add("$s s: " + if (MusicProbe.soundActive(this)) "sound" else "no sound")
            val text = "after coming back, Android reported " + samples.joinToString()
            Store.put(this, "bg.result", text)
            Store.log(this, "MUSIC", "Background test, $text; ${MusicProbe.snapshot(this)}")
        }
        listOf(500L, 5_000L, 15_000L, 30_000L).forEach { handler.postDelayed({ sample() }, it) }
    }

    @SuppressLint("NewApi")
    private fun pipTest() {
        val app = Apps.chosen(this, Apps.MUSIC)
        if (app == null) {
            toast("Choose the Bluetooth music app in card 9 first")
            return
        }
        val ok = packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) && try {
            enterPictureInPictureMode(PictureInPictureParams.Builder().build())
        } catch (_: Exception) {
            false
        }
        Store.log(this, "WINDOW", "Small window asked for: " + if (ok) "accepted" else "refused")
        if (!ok) {
            toast("This unit does not support small floating windows")
            return
        }
        handler.postDelayed({
            awayFromMusic = true
            open(app.intent())
        }, 1500)
    }

    private fun startGps() {
        if (!GpsProbe.hasPermission(this)) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQUEST_GPS)
            return
        }
        GpsProbe.start(this)?.let { toast(it) }
        refresh()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_GPS) return
        if (GpsProbe.hasPermission(this)) startGps() else toast("GPS cannot be tested without the location permission")
    }

    // ------------------------------------------------------------ headlight test

    private fun startLightTest() {
        lightChanges = ArrayList()
        lastSignal = LightProbe.signal(this)
        lightTestEnds = SystemClock.elapsedRealtime() + 60_000
        Store.log(this, "LIGHT", "Headlight test started: $lastSignal")
        refresh()
    }

    private fun watchLights() {
        val now = LightProbe.signal(this)
        val before = lastSignal
        lastSignal = now
        val testing = lightTestEnds != 0L
        if (before != null && before != now) {
            Store.log(this, "LIGHT", "Changed from [$before] to [$now]")
            if (testing) lightChanges.add("[$before] to [$now]")
        }
        if (testing && SystemClock.elapsedRealtime() >= lightTestEnds) {
            lightTestEnds = 0
            val r = if (lightChanges.isEmpty()) "nothing changed in 60 seconds" else "changed: " + lightChanges.joinToString("; ")
            Store.put(this, "light.result", r)
            Store.log(this, "LIGHT", "Headlight test finished: $r")
        }
    }

    private fun lightCountdown(): String {
        if (lightTestEnds == 0L) return ""
        val left = ((lightTestEnds - SystemClock.elapsedRealtime()) / 1000).coerceAtLeast(0)
        return "\nTEST RUNNING, $left seconds left. Changes so far: ${lightChanges.size}"
    }

    // ------------------------------------------------------------ report

    private fun saveReport() {
        val text = Report.build(this)
        val message = try {
            "Saved in " + Report.save(this, text)
        } catch (e: Exception) {
            Store.log(this, "REPORT", "Saving failed: ${e.message}")
            "The file could NOT be saved (${e.message}). Please photograph these pages."
        }
        startActivity(Intent(this, PhotoActivity::class.java).putExtra("saved", message))
    }

    private fun exportReport() {
        reportToExport = Report.build(this)
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("text/plain").putExtra(Intent.EXTRA_TITLE, Report.fileName())
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQUEST_EXPORT)
        } catch (_: Exception) {
            toast("This unit has no folder chooser. Use Save report instead.")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_EXPORT -> if (resultCode == RESULT_OK) data?.data?.let { writeExport(it) }
            // Some units refuse the question without showing it, so fall back to the settings screen.
            REQUEST_ROLE -> if (!HomeProbe.isDefault(this)) openHomeSettings()
        }
    }

    private fun writeExport(uri: Uri) {
        try {
            val out = contentResolver.openOutputStream(uri) ?: error("cannot write")
            out.use { it.write((reportToExport ?: Report.build(this)).toByteArray()) }
            toast("Report saved")
        } catch (e: Exception) {
            toast("Saving failed: ${e.message}")
        }
    }

    private fun confirmErase() {
        AlertDialog.Builder(this).setTitle("Erase all test results?")
            .setPositiveButton("Erase") { _, _ ->
                GpsProbe.stop(this)
                StartupService.setOn(this, false)
                HomeProbe.setOffered(this, false)
                Store.clear(this)
                recreate()
            }
            .setNegativeButton("Keep", null).show()
    }

    // ------------------------------------------------------------ lists

    private fun pick(title: String, onPick: (AppEntry) -> Unit) = choose(title, Apps.refresh(this)) { onPick(it); refresh() }

    private fun choose(title: String, items: List<AppEntry>, onPick: (AppEntry) -> Unit) {
        val adapter = object : ArrayAdapter<AppEntry>(this, 0, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = convertView as? TextView ?: ui.text("", 20f).apply {
                    minHeight = ui.dp(64)
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(ui.dp(24), ui.dp(4), ui.dp(24), ui.dp(4))
                }
                v.text = items[position].let { "${it.label}\n${it.pkg}" }
                return v
            }
        }
        AlertDialog.Builder(this).setTitle(title)
            .setAdapter(adapter) { _, n -> onPick(items[n]) }
            .setNegativeButton("Cancel", null).show()
    }

    private companion object {
        const val REFRESH_MS = 2000L
        const val REQUEST_GPS = 1
        const val REQUEST_ROLE = 2
        const val REQUEST_EXPORT = 3
    }
}
