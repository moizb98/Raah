package app.raah.home

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** First setup, one step at a time. Afterwards the same pages are Raah's settings. Every tap is saved at once. */
class SetupActivity : Activity() {
    private lateinit var ui: Ui
    private var page = 0
    private var first = false

    private val pages get() = listOf("Your name", "Your car", "Theme", "Welcome", "Your apps", "Permissions", "Home screen") + if (first) emptyList() else listOf("Speed", "Car log")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        first = !Store.setupDone(this)
        page = savedInstanceState?.getInt(PAGE) ?: if (first) Store.int(this, "setup.page", 0) else intent.getIntExtra(PAGE, 0)
        page = page.coerceIn(pages.indices)
        show()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putInt(PAGE, page)
    }

    /** Coming back from a permission screen or the file browser: show the new state. */
    override fun onRestart() { super.onRestart(); show() }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION", "MissingSuperCall")
    override fun onBackPressed() {
        // Without setup the home screen would only open this page again, so on the first page Back leaves Raah.
        if (first) { if (page > 0) go(page - 1) else moveTaskToBack(true) } else super.onBackPressed()
    }

    private fun go(p: Int) {
        page = p
        if (first) Store.put(this, "setup.page" to p.toString())
        show()
    }

    private fun finishSetup() {
        Store.putOn(this, "setup.done", true)
        Starter.setupFinished(this)
        Drive.newTrip(this)
        finish()
    }

    private fun show() {
        ui = Ui(this, Look.now(this))
        Look.dim(this, ui.look.night)
        window.statusBarColor = ui.look.back
        window.navigationBarColor = ui.look.back
        val narrow = resources.configuration.screenWidthDp < 800
        val rail = ui.column().apply {
            addView(ui.text(if (first) "Set up Raah" else "Raah settings", 26f, bold = true).apply { setPadding(ui.dp(8), ui.dp(6), 0, ui.dp(12)) })
            pages.forEachIndexed { i, name ->
                addView(ui.button(if (first) "${i + 1}.  $name" else name, i == page) { go(i) }.apply { gravity = Gravity.CENTER_VERTICAL or Gravity.START; if (i != page) background = ui.touch(ui.look.card) },
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = ui.dp(8) })
            }
        }
        val content = ui.column().apply { setPadding(0, 0, 0, ui.dp(16)) }
        when (page) {
            NAME -> namePage(content); CAR -> carPage(content); THEME -> themePage(content); WELCOME -> welcomePage(content)
            APPS -> appsPage(content); PERMISSIONS -> permissionsPage(content); HOME -> homePage(content)
            SPEED -> speedPage(content); else -> logPage(content)
        }
        val foot = ui.line().apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            fun add(b: View) = addView(b, LinearLayout.LayoutParams(ui.dp(190), WRAP_CONTENT).apply { leftMargin = ui.dp(10) })
            if (first && page > 0) add(ui.button("Back") { go(page - 1) })
            if (first && page < pages.size - 1) add(ui.button("Next", true) { go(page + 1) })
            if (!first || page == pages.size - 1) add(ui.button("Done", true) { if (first) finishSetup() else finish() })
        }
        val main = ui.column().apply {
            addView(ScrollView(this@SetupActivity).apply { addView(content, MATCH_PARENT, WRAP_CONTENT) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(foot, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(10) })
        }
        setContentView(ui.line().apply {
            setBackgroundColor(ui.look.back)
            setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
            if (!narrow) addView(ScrollView(this@SetupActivity).apply {
                addView(rail, MATCH_PARENT, WRAP_CONTENT)
                // Keep the chosen page visible in the list.
                post { scrollTo(0, (rail.getChildAt(page + 1).bottom - height).coerceAtLeast(0)) }
            }, LinearLayout.LayoutParams(ui.dp(270), MATCH_PARENT).apply { rightMargin = ui.dp(24) })
            addView(main, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        })
    }

    // ------------------------------------------------------------ pages

    private fun LinearLayout.head(s: String, note: String? = null) {
        addView(ui.text(s, 24f, bold = true).apply { setPadding(0, ui.dp(if (childCount == 0) 6 else 16), 0, ui.dp(if (note == null) 10 else 2)) })
        if (note != null) addView(ui.text(note, 18f, ui.look.soft).apply { setPadding(0, 0, 0, ui.dp(10)) })
    }

    /** A row of choices. Saves and redraws the page on each tap. */
    private fun LinearLayout.choices(options: List<Pair<String, String>>, now: String, perRow: Int, save: (String) -> Unit) =
        addView(ui.grid(options.map { (key, label) -> ui.button(label, key == now) { save(key); keepScroll() } }, perRow))

    private fun LinearLayout.switch(label: String, key: String, fallback: Boolean) {
        val on = Store.on(this@SetupActivity, key, fallback)
        addView(ui.grid(listOf(ui.button("$label: ${if (on) "On" else "Off"}", on) { Store.putOn(this@SetupActivity, key, !on); keepScroll() }), 1))
    }

    private fun LinearLayout.typed(hint: String, now: String, max: Int, capitals: Boolean, sentence: Boolean = false, save: (String) -> Unit) {
        // No typing while the car moves.
        if (Drive.moving()) { addView(ui.text("You can change this when the car is standing still.", 20f, ui.look.soft)); return }
        addView(EditText(this@SetupActivity).apply {
            setText(now)
            this.hint = hint
            textSize = 26f
            setTextColor(ui.look.text)
            setHintTextColor(ui.look.soft)
            background = ui.shape(ui.look.card)
            setPadding(ui.dp(18), ui.dp(10), ui.dp(18), ui.dp(10))
            isSingleLine = true
            // After isSingleLine, which would otherwise reset it.
            minHeight = ui.dp(68)
            minimumHeight = ui.dp(68)
            filters = arrayOf(InputFilter.LengthFilter(max))
            inputType = InputType.TYPE_CLASS_TEXT or if (capitals) InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS else if (sentence) InputType.TYPE_TEXT_FLAG_CAP_SENTENCES else InputType.TYPE_TEXT_FLAG_CAP_WORDS
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: Editable) = save(s.toString())
            })
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = ui.dp(8) })
    }

    private fun namePage(c: LinearLayout) = with(c) {
        head("What should Raah call you?", "It appears in the welcome.")
        typed("Your name", Store.name(this@SetupActivity), 20, false) { s -> cleanName(s).let { if (it.isNotEmpty()) Store.put(this@SetupActivity, "name" to it) } }
    }

    private fun carPage(c: LinearLayout) = with(c) {
        val a = this@SetupActivity
        val yaris = Store.yaris(a)
        val preview = CarView(a, ui.look)
        addView(FrameLayout(a), LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(270)))
        val stage = getChildAt(0) as FrameLayout
        addView(ui.text("Your car appears in the welcome.", 18f, ui.look.soft).apply { setPadding(0, ui.dp(8), 0, 0) })
        fun showCar() { stage.removeAllViews(); preview.reload(); stage.addView(if (yaris) RoadView(a, Look.sky(a), true, Store.plate(a), true) else preview, MATCH_PARENT, MATCH_PARENT) }
        showCar()
        val mine = Store.photo(a) != null
        head("Picture")
        addView(ui.grid(listOf(
            ui.button("My Yaris", yaris) { Store.put(a, "car.photo" to "0", "car.mine" to "1"); keepScroll() },
            ui.button("Drawing", !mine && !yaris) { Store.put(a, "car.photo" to "0", "car.mine" to "0"); keepScroll() },
            ui.button(if (Store.photoFile(a).exists()) "My photo" else "Use my own photo", mine) {
                if (Store.photoFile(a).exists() && !mine) { Store.putOn(a, "car.photo", true); keepScroll() } else pick(PickerActivity.PHOTO)
            },
        ), 3))
        if (mine) addView(ui.text("Tap My photo again to choose another one.", 18f, ui.look.soft))
        if (!mine && !yaris) {
            head("Body type")
            choices(CarBody.values().map { it.key to it.label }, Store.body(a).key, 3) { Store.put(a, "car.body" to it) }
            head("Paint")
            addView(ui.grid(CarPaints.mapIndexed { i, p ->
                ui.button(p.label) { Store.put(a, "car.paint" to i.toString()); keepScroll() }.apply {
                    val light = Color.red(p.colour) * 0.3 + Color.green(p.colour) * 0.59 + Color.blue(p.colour) * 0.11 > 135
                    background = ui.touch(p.colour)
                    setTextColor(if (light) Color.BLACK else Color.WHITE)
                    if (i == Store.paint(a)) text = "✓ ${p.label}"
                }
            }, 4))
            head("Wheels")
            choices(CarArt.RIMS.mapIndexed { i, r -> i.toString() to r }, Store.rim(a).toString(), 4) { Store.put(a, "car.rim" to it) }
        }
        head("Number plate", "Leave it empty to hide the plate.")
        typed("For example ABC 123", Store.plate(a), 10, true) { Store.put(a, "plate" to cleanPlate(it)); showCar() }
    }

    private fun themePage(c: LinearLayout) = with(c) {
        val a = this@SetupActivity
        head("Colour")
        addView(ui.grid(Accent.values().map { x ->
            ui.button((if (x == Store.accent(a)) "✓ " else "") + x.label) { Store.put(a, "accent" to x.key); keepScroll() }.apply {
                background = ui.touch(x.colour(ui.look.night))
                setTextColor(ui.look.onAccent)
            }
        }, 3))
        head("Day and night", "Automatic changes at local sunset and sunrise. It works without internet.")
        choices(listOf("AUTO" to "Automatic", "DAY" to "Always day", "NIGHT" to "Always night"), Store.nightMode(a).name, 3) { Store.put(a, "night" to it) }
        head("Headlights", "In automatic, also use the night colours when your headlights dim the screen.")
        switch("Follow headlights", "night.headlights", true)
        head("Dim at night", "Darkens Raah's own screens after sunset or with the headlights, if the unit has not dimmed already.")
        switch("Dim at night", "night.dim", true)
        head("Lite mode", "Movement in small steps, which is the lightest for the unit. Switch it off for smoother needles and waves. If Raah closes by itself, it switches Lite mode on again.")
        switch("Lite mode", "lite", true)
    }

    private fun welcomePage(c: LinearLayout) = with(c) {
        val a = this@SetupActivity
        head("Welcome animation", "Plays when you start the car: the lights come on, then your words. Tap it to skip.")
        switch("Welcome", "welcome", true)
        if (Store.welcome(a)) {
            head("Your words", "Shown in the welcome. Leave it empty for \"Welcome, ${Store.name(a)}\".")
            typed("Welcome, ${Store.name(a)}", Store.get(a, "welcome.text", ""), 80, false, sentence = true) { Store.put(a, "welcome.text" to cleanWords(it)) }
            val speak = Store.speakWelcome(a)
            addView(ui.grid(listOf(
                ui.button("Say the words aloud: ${if (speak) "On" else "Off"}", speak) { Store.putOn(a, "welcome.speak", !speak); keepScroll() },
                ui.button("Hear the words") { hearWords() },
            ), 2))
            if (speak) addView(ui.text(when (Voice.state(a)) {
                Voice.State.READY -> "The voice is ready. It is stored on the unit and needs no internet."
                Voice.State.WORKING -> "Making the voice now."
                Voice.State.NOT_MADE -> "Tap Hear the words to make the voice."
                Voice.State.NOT_AVAILABLE -> "This unit could not make a voice (${Store.get(a, "voice.why", "reason not known")}). It needs a speech app with an English voice. Or record the words on your phone and use them below as My sound."
            }, 18f, ui.look.soft))
            if (speak && Voice.state(a) == Voice.State.NOT_AVAILABLE) addView(ui.button("Open the unit's speech settings") {
                if (!Apps.tryStart(a, Intent("com.android.settings.TTS_SETTINGS"))) toast("This unit has no speech settings")
            }, LinearLayout.LayoutParams(ui.dp(420), WRAP_CONTENT))
            head("Travel dua", "Shown for 4 seconds after the welcome, in Arabic and English, without sound.")
            switch("Travel dua", "welcome.dua", true)
            head("When to play it")
            choices(listOf("0" to "Every time", "10" to "After 10 minutes off", "60" to "After 1 hour off", "240" to "After 4 hours off"), Store.welcomeAfter(a).toString(), 2) { Store.put(a, "welcome.after" to it) }
            head("Sound", "Your own sound can be up to 20 seconds. Raah evens out its loudness.")
            val now = Store.sound(a)
            val has = Store.soundFile(a).exists()
            addView(ui.grid(listOf(
                ui.button("Raah's chime", now == "chime") { Store.put(a, "sound" to "chime"); keepScroll() },
                ui.button(if (has) "My sound" else "Use my own sound", now == "own") { if (has && now != "own") { Store.put(a, "sound" to "own"); keepScroll() } else pick(PickerActivity.SOUND) },
                ui.button("No sound", now == "off") { Sound.stop(); Store.put(a, "sound" to "off"); keepScroll() },
            ), 3))
            if (now == "own") addView(ui.text("Tap My sound again to choose another one.", 18f, ui.look.soft))
            addView(ui.grid(listOf(ui.button("Hear the sound") { Sound.play(a) }, ui.button("Show the welcome now") { startActivity(Intent(a, WelcomeActivity::class.java).putExtra(WelcomeActivity.PREVIEW, true)) }), 2))
        }
        if (Store.welcome(a) && (Store.sound(a) != "off" || Store.speakWelcome(a))) {
            head("Start of the sound", "If you miss the sound after a long stop, let it start a little later.")
            choices(listOf("0" to "Right away", "3" to "3 seconds later", "6" to "6 seconds later"), Store.soundDelay(a).toString(), 3) { Store.put(a, "sound.delay" to it) }
        }
        head("Then start the music", "Five seconds after the welcome, Raah asks the phone's music to play. If the phone is not connected yet, it keeps asking for two minutes. It leaves the radio and other apps alone if it can hear them.")
        switch("Music starts by itself", "autoplay", true)
        head("Then open an app", "Raah can open an app by itself once the car has started.")
        choices(listOf("off" to "Stay on Raah", Apps.MUSIC to (Apps.role(a, Apps.MUSIC)?.label ?: "Music app"), Apps.HEADUNIT to (Apps.role(a, Apps.HEADUNIT)?.label ?: "Map app")), Store.autoStart(a), 3) { Store.put(a, "autostart" to it) }
    }

    private fun appsPage(c: LinearLayout) = with(c) {
        val a = this@SetupActivity
        val all = Apps.refresh(a)
        fun role(title: String, note: String, key: String) {
            head(title, note)
            val now = Apps.role(a, key)
            addView(ui.button(now?.let { "${it.label}  (change)" } ?: "Choose an app", now != null) { choose(title, all) { Store.put(a, "app.$key" to it.id) } }, LinearLayout.LayoutParams(ui.dp(420), WRAP_CONTENT))
        }
        role("Bluetooth music app", "Opens when you tap the song.", Apps.MUSIC)
        role("Second map app", "Raah gives directions itself, without internet. This app is offered next to Go, for live traffic.", Apps.NAVIGATION)
        role("Android Auto app", "Has its own button, and can open by itself after the welcome.", Apps.HEADUNIT)
        head("Buttons on the home screen", "${Keys.count(a)} now. On the home screen you can also hold a button to change it.")
        addView(ui.button("Choose the buttons") { KeysActivity.open(a) }, LinearLayout.LayoutParams(ui.dp(420), WRAP_CONTENT))
    }

    private fun permissionsPage(c: LinearLayout) = with(c) {
        val a = this@SetupActivity
        fun item(title: String, why: String, ok: Boolean, tap: () -> Unit) {
            head(title, why)
            addView(ui.button(if (ok) "✓ Allowed" else "Allow", !ok) { if (!ok) tap() }, LinearLayout.LayoutParams(ui.dp(260), WRAP_CONTENT))
        }
        item("Location", "For speed, trip and sunset. Your position is never saved, and Raah has no internet access.", Drive.allowed(a)) { ask(Manifest.permission.ACCESS_FINE_LOCATION) }
        item("Song details", "Android calls this Notification access. Raah reads only what is playing, never your notifications.", Music.hasAccess(a)) {
            if (Music.accessScreens(a).none { Apps.tryStart(a, it) }) toast("This unit hides that screen")
        }
        item("Storage", "Only needed to use your own photo or sound.", stored()) { ask(Manifest.permission.READ_EXTERNAL_STORAGE) }
        if (!Drive.isOn(a)) {
            head("GPS is off", "Switch Location on in the unit's settings to see your speed.")
            addView(ui.button("Open location settings") { Apps.tryStart(a, Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }, LinearLayout.LayoutParams(ui.dp(320), WRAP_CONTENT))
        }
    }

    private fun homePage(c: LinearLayout) = with(c) {
        val a = this@SetupActivity
        val offered = HomeChoice.offered(a)
        head("Use Raah as the home screen", "Your original home screen stays installed. It is always in All apps, and you can switch back here.")
        Guard.message(a)?.let { addView(ui.text("Raah stepped aside after a problem: $it", 18f, ui.look.accent).apply { setPadding(0, 0, 0, ui.dp(10)) }) }
        if (HomeChoice.isDefault(a)) {
            addView(ui.text("✓ Raah is your home screen.", 22f).apply { setPadding(0, 0, 0, ui.dp(10)) })
        } else {
            addView(ui.button("Make Raah the home screen", true) {
                HomeChoice.offer(a, true)
                chooseHome()
            }, LinearLayout.LayoutParams(ui.dp(420), WRAP_CONTENT))
            addView(ui.text("On the next screen choose Raah, then Always if Android asks.", 18f, ui.look.soft).apply { setPadding(0, ui.dp(8), 0, 0) })
        }
        if (offered) addView(ui.button("Put the original home screen back") {
            HomeChoice.offer(a, false)
            toast("Raah is no longer the home screen")
            show()
        }, LinearLayout.LayoutParams(ui.dp(420), WRAP_CONTENT).apply { topMargin = ui.dp(12) })
        if (first) addView(ui.text("You can skip this and try Raah as a normal app first.", 18f, ui.look.soft).apply { setPadding(0, ui.dp(16), 0, 0) })
    }

    private fun speedPage(c: LinearLayout) = with(c) {
        val a = this@SetupActivity
        val limit = Chime.limit(a)
        head("Speed chime", if (limit == 0) "Choose a speed. Raah chimes once when you go above it." else "Chimes once above $limit km/h, and again only after you have slowed to ${limit - ChimeGate.REARM}. It also works while another app is open.")
        addView(ui.grid(
            listOf(0, 40, 50, 60, 70, 80, 90, 100, 110, 120).map { ui.button(if (it == 0) "Off" else "$it", it == limit) { Chime.setLimit(a, it); keepScroll() } } +
                if (limit == 0) emptyList() else listOf(ui.button("5 less") { Chime.setLimit(a, limit - 5); keepScroll() }, ui.button("5 more") { Chime.setLimit(a, limit + 5); keepScroll() }),
            4,
        ))
        switch("Follow the road's limit where it is known", "chime.follow", false)
        if (limit > 0 || Chime.follows(a)) {
            val muted = Chime.muted(a)
            addView(ui.grid(listOf(ui.button(if (muted) "Muted. Tap to unmute" else "Mute the chime", muted) { Chime.mute(a, !muted); keepScroll() }, ui.button("Hear the chime") { Chime.play(a) }), 2))
        }
        addView(ui.text("You set the speed yourself. If the chime follows the road, the road's limit counts instead. Your own speed counts where the road's limit is not known.", 18f, ui.look.soft))
        head("Road speed limits", "The speed dial shows a small sign where the map knows the limit, and nothing where it does not. Most motorways are known, most roads in Lahore are not. Some are old. The sign on the road always counts.")
        switch("Show the road's limit", "limit.show", true)
        addView(ui.grid(listOf(ui.button("Set or correct a road") { RoadsActivity.open(a) }), 1))
        head("Match your speedometer", "GPS measures your true speed. Most cars show a little more than that. Compare both at a steady speed, with a passenger reading, then choose what fits. Distance and trip stay as GPS measures them.")
        choices(listOf(-5, 0, 3, 5, 8, 10, 12, 15).map { it.toString() to if (it == 0) "GPS only" else "${if (it > 0) "+" else ""}$it%" }, Store.speedMatch(a).toString(), 4) { Store.put(a, "speed.match" to it) }
        val m = Store.speedMatch(a)
        if (m != 0) addView(ui.text("A GPS speed of 80 is shown as ${matched(80, m)}. The home screen always says that the speed is adjusted.", 18f, ui.look.soft))
    }

    private fun logPage(c: LinearLayout) = with(c) {
        val a = this@SetupActivity
        head("Car log", "What the unit did, newest first. If something goes wrong, photograph this page. It has no positions, speeds or songs.")
        addView(ui.text("Unit brightness now: ${Look.brightness(a)}, brightest seen: ${Store.int(a, "brightness.usual", 0)}", 18f).apply { setPadding(0, 0, 0, ui.dp(8)) })
        findVolume(this)
        val lines = Journal.read(a)
        addView(ui.text(if (lines.isEmpty()) "Nothing noted yet." else lines.joinToString("\n"), 17f))
    }

    /** This unit ignores Android's volume, so Raah looks on the unit itself for the way that works. */
    private fun findVolume(c: LinearLayout) = with(c) {
        val a = this@SetupActivity
        head("Find the unit's volume control", "Only while parked. Raah looks for about a minute, then asks you to change the volume with the unit's own buttons, knob or slider. It only looks and listens, and changes nothing.")
        if (Finder.running) {
            val step = ui.text(Finder.step, 24f, ui.look.accent, bold = true)
            addView(step)
            step.post(object : Runnable {
                override fun run() {
                    if (!step.isAttachedToWindow) return
                    if (!Finder.running) return keepScroll()
                    if (step.text.toString() != Finder.step) step.text = Finder.step; step.postDelayed(this, 500)
                }
            })
        } else {
            addView(ui.button("Start looking", true) {
                when {
                    Drive.moving() -> toast("Please do this when the car is standing still")
                    android.os.Build.VERSION.SDK_INT < 29 && checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED -> {
                        toast("Allow storage, then press Start looking again"); ask(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    }
                    else -> { Finder.start(a); keepScroll() }
                }
            }, LinearLayout.LayoutParams(ui.dp(420), WRAP_CONTENT))
            if (Finder.result.isNotEmpty()) addView(ui.text(Finder.result.joinToString("\n"), 17f).apply { setPadding(0, ui.dp(10), 0, 0) })
        }
        head("Notes")
    }

    // ------------------------------------------------------------ actions

    private fun chooseHome() {
        for (i in HomeChoice.screens(this)) {
            try {
                // The role screen on newer Android works only when a result is expected.
                @Suppress("DEPRECATION")
                startActivityForResult(i.apply { flags = 0 }, 2)
                return
            } catch (_: Exception) {
            }
        }
        toast("Press the unit's Home button and choose Raah")
    }

    private fun choose(title: String, all: List<AppEntry>, save: (AppEntry) -> Unit) {
        android.app.AlertDialog.Builder(this, if (ui.look.night) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle(title)
            .setAdapter(object : android.widget.ArrayAdapter<String>(this, 0, all.map { it.label }) {
                @SuppressLint("ViewHolder")
                override fun getView(p: Int, old: View?, parent: android.view.ViewGroup): View =
                    (old as? TextView ?: ui.text("", 22f)).apply { text = getItem(p); minHeight = ui.dp(64); gravity = Gravity.CENTER_VERTICAL; setPadding(ui.dp(24), 0, ui.dp(24), 0) }
            }) { _, i -> save(all[i]); show() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Redraws the page without jumping back to the top. */
    private fun keepScroll() {
        fun scroll(v: View): ScrollView? = when {
            v is ScrollView -> v
            v is android.view.ViewGroup -> (v.childCount - 1 downTo 0).firstNotNullOfOrNull { scroll(v.getChildAt(it)) }
            else -> null
        }
        val root = findViewById<View>(android.R.id.content)
        val y = scroll(root)?.scrollY ?: 0
        show()
        root.post { scroll(root)?.scrollTo(0, y) }
    }

    private fun stored() = checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    private fun ask(p: String) = requestPermissions(arrayOf(p), 3)

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        Drive.askAgain()
        // After "don't ask again" Android shows nothing, so open the app's own page in the settings instead.
        if (results.firstOrNull() == PackageManager.PERMISSION_DENIED && !shouldShowRequestPermissionRationale(permissions[0])) {
            Apps.tryStart(this, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null)))
        }
        show()
    }

    /** Makes the voice if the words changed, then plays only the words. */
    private fun hearWords() {
        val before = Voice.state(this)
        if (before != Voice.State.READY) toast("Making the voice")
        Voice.prepare(this, again = true) {
            if (isDestroyed) return@prepare
            val ok = Voice.state(this) == Voice.State.READY
            if (ok) Sound.say(this) else toast("This unit could not make a voice")
            if (before != Voice.state(this) && page == WELCOME) keepScroll()
        }
    }

    private fun pick(kind: String) {
        if (!stored()) { ask(Manifest.permission.READ_EXTERNAL_STORAGE); return }
        startActivity(Intent(this, PickerActivity::class.java).putExtra(PickerActivity.KIND, kind))
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    companion object {
        const val PAGE = "page"
        const val NAME = 0
        const val CAR = 1
        const val THEME = 2
        const val WELCOME = 3
        const val APPS = 4
        const val PERMISSIONS = 5
        const val HOME = 6
        const val SPEED = 7
        const val LOG = 8
    }
}
