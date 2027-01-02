package app.raah.home

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.location.Location
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Draws the real screens at the head unit's size (Android 9, 1280 x 720) into build/screens and checks them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w1280dp-h696dp-land-mdpi")
class ScreenTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private val out = File("build/screens").apply { mkdirs() }

    companion object { @JvmStatic @org.junit.BeforeClass fun atOnce() { Back.inline = true } }

    @Before fun unit() {
        Moving.allowed = false; WelcomeActivity.open = false; AutoPlay.cancel()
        Guide.inline = true; Guide.end(c)
        // Tests share one process, so forget the position that an earlier test drove to.
        for (f in listOf("location", "reading")) Drive::class.java.getDeclaredField(f).apply { isAccessible = true }.set(null, null)
        listOf("Radio" to "com.hcn.autoradio", "BT Music" to "com.autochips.bluetooth", "Open Headunit" to "com.andrerinas.headunitrevived", "Car Settings" to "com.hcn.autosetting",
            "Settings" to "com.android.settings", "Chrome" to "com.android.chrome", "YouTube" to "com.google.android.youtube", "File Manager" to "com.mediatek.filemanager",
            "Maps" to "com.google.android.apps.maps", "DSP" to "com.hcn.autoeq").forEach { (label, pkg) -> app(label, pkg, Intent.CATEGORY_LAUNCHER) }
        app("Home", "com.android.launcher3", Intent.CATEGORY_HOME)
        Store.put(c, "setup.done" to "1", "plate" to "LEB 123", "night" to "NIGHT")
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    @Before fun noDrives() {
        listOf("drives.csv", "fuel.csv").forEach { File(c.filesDir, it).delete() }
        History.reload(); Fuel.reload()
        Drive.newTrip(c)
        History.reload(); File(c.filesDir, "drives.csv").delete()
    }

    private fun app(label: String, pkg: String, category: String) {
        val name = ComponentName(pkg, "$pkg.Main")
        val pm = shadowOf(c.packageManager)
        pm.addOrUpdateActivity(ActivityInfo().apply {
            packageName = pkg; this.name = name.className; nonLocalizedLabel = label; exported = true
            applicationInfo = ApplicationInfo().apply { packageName = pkg; nonLocalizedLabel = label }
        })
        pm.addIntentFilterForActivity(name, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(category); addCategory(Intent.CATEGORY_DEFAULT) })
    }

    private fun music() {
        Settings.Secure.putString(c.contentResolver, "enabled_notification_listeners", ComponentName(c, MediaAccessService::class.java).flattenToString())
        val s = MediaSession(c, "test")
        val m = s.controller
        shadowOf(m).setPackageName("com.android.bluetooth")
        shadowOf(m).setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "Arz Kiya Hai | Coke Studio Bharat").putString(MediaMetadata.METADATA_KEY_ARTIST, "Anuv Jain").putLong(MediaMetadata.METADATA_KEY_DURATION, 294_000).build())
        shadowOf(m).setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 157_000, 1f).build())
        shadowOf(c.getSystemService(android.media.session.MediaSessionManager::class.java)).addController(m)
    }

    private fun drive() {
        for (i in 0..2) {
            SystemClock.sleep(1000)
            Drive.onLocationChanged(Location("gps").apply { latitude = 31.5; longitude = 74.3; speed = 15.3f; bearing = 48f; accuracy = 7f; elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() })
        }
    }

    /** A page that redrew itself is measured only once the system gets a turn. */
    private fun settle() = shadowOf(android.os.Looper.getMainLooper()).idle()
    private fun shot(a: Activity, name: String): Bitmap { settle(); return shot(a) { name } }
    private fun shot(a: Activity, name: () -> String) = shot(a.findViewById<View>(android.R.id.content), name())
    private fun shot(v: View, name: String): Bitmap {
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return b
    }

    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()

    /** Every control must be at least 64 dp, and no button text may be cut off. */
    private fun check(a: Activity, name: String) {
        settle()
        for (v in all(a.findViewById(android.R.id.content))) {
            if (v.visibility != View.VISIBLE || v.width == 0) continue
            val what = "$name: ${(v as? TextView)?.text ?: v.contentDescription ?: v.javaClass.simpleName}"
            if (v.isClickable || v is EditText) assertTrue("$what is ${v.width}x${v.height}", v.width >= 64 && v.height >= 64)
            if (v is TextView && v.isClickable) {
                assertTrue("$what is cut off", v.layout.height <= v.height - v.paddingTop - v.paddingBottom)
                assertTrue("$what breaks inside a word", (0 until v.layout.lineCount - 1).all { v.text[v.layout.getLineEnd(it) - 1] == ' ' })
            }
        }
    }

    /** Needle and wheels where they belong, as there is no clock here to move them. */
    private fun still(a: Activity) { settle(); all(a.window.decorView).forEach { if (it is RoadView) { it.roll(3.0); it.sing(2f) } } }

    private fun home() = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
    private fun bay(a: Activity, p: Part) = all(a.window.decorView).filterIsInstance<Bay>().single { it.part == p }
    /** Everything that the capsule shows, in words. */
    private fun said(a: Activity) = Part.values().joinToString(" ") { bay(a, it).says() }
    private fun texts(a: Activity) = all(a.findViewById(android.R.id.content)).filterIsInstance<TextView>().map { it.text.toString() }

    @Test fun `home at night with everything available`() {
        music(); drive()
        val a = home(); still(a); mapShot(a, "home-night"); check(a, "home")
        val t = said(a)
        assertTrue(t, "Speed 55 km/h" in t && "Anuv Jain" in t && "Pause" in t)
        assertEquals(listOf("Directions", "Map", "BT Music", "Open Headunit", "Radio", "All apps"), texts(a))
    }

    @Test fun `every widget in every part`() {
        fileDrives(past(200, 31.4), past(3, 14.2)); Store.put(c, "fuel.kmpl" to "15.8", "fuel.price" to "347", "service.oil.every" to "5000"); Services.since(c, Service.OIL, 3160); Chime.setLimit(c, 80)
        music(); for (i in 0..900) gps(55 + 30 * kotlin.math.sin(i / 60.0)); at(31.5102, 74.3441, 4f)
        val rounds = Widget.values().filter { it.round }; val middles = Widget.values().filter { !it.round }
        for ((i, w) in rounds.withIndex()) {
            Store.putWidget(c, Part.LEFT, w); Store.putWidget(c, Part.RIGHT, rounds[(i + 1) % rounds.size]); Store.putWidget(c, Part.MIDDLE, middles[i % middles.size])
            val a = home(); mapShot(a, "glass-${w.key}"); check(a, w.key); assertEquals(w, bay(a, Part.LEFT).widget)
        }
    }

    @Test fun `each song has its own artwork`() {
        val b = Bitmap.createBitmap(1280, 640, Bitmap.Config.ARGB_8888); val k = Canvas(b)
        listOf("Arz Kiya Hai", "Pasoori", "Tu Hai Kahan", "Kahani Suno", "Jhol", "Afreen Afreen", "Raah", "Bikhra").forEachIndexed { i, n -> val t = System.nanoTime(); k.drawBitmap(songArt(n, i % 2 == 1, 320), i % 4 * 320f, i / 4 * 320f, null); println("draw art ${(System.nanoTime() - t) / 1000} us") }
        File(out, "art.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(songArt("Jhol", false, 64).sameAs(songArt(" jhol", false, 64))); assertFalse(songArt("Jhol", false, 64).sameAs(songArt("Pasoori", false, 64)))
    }

    @Test fun `the same widgets with nothing to show`() {
        val rounds = Widget.values().filter { it.round }; val middles = Widget.values().filter { !it.round }
        for (i in 0..3) {
            Store.putWidget(c, Part.LEFT, rounds[i * 2 % 7]); Store.putWidget(c, Part.RIGHT, rounds[(i * 2 + 1) % 7]); Store.putWidget(c, Part.MIDDLE, middles[i])
            mapShot(home(), "glass-empty-$i")
        }
    }

    @Test fun `swiping changes a part and it stays that way`() {
        music(); val a = home(); val act = Bay::class.java.getDeclaredField("deck").apply { isAccessible = true }.get(bay(a, Part.LEFT)) as Deck
        act.act.swipe(Part.RIGHT, 1)
        assertEquals("the speed is on the other side, so it is left out", Widget.MAP, bay(a, Part.RIGHT).widget)
        act.act.swipe(Part.MIDDLE, -1); settle()
        assertEquals(Widget.WIDE, bay(a, Part.MIDDLE).widget); assertEquals("under the wide map", View.GONE, bay(a, Part.RIGHT).visibility)
        mapShot(a, "glass-wide"); check(a, "wide")
        act.act.swipe(Part.MIDDLE, 1); assertEquals(Widget.SONG, bay(a, Part.MIDDLE).widget); assertEquals(View.VISIBLE, bay(a, Part.RIGHT).visibility)
        act.act.choose(Part.LEFT); shot(a, "gallery-round"); check(a, "gallery")
        all(a.window.decorView).first { it.contentDescription == "Sun" }.performClick()
        assertEquals(Widget.SUN, bay(a, Part.LEFT).widget)
        act.act.choose(Part.MIDDLE); shot(a, "gallery-middle"); check(a, "gallery middle"); a.onBackPressed(); assertFalse(a.isFinishing)
        assertTrue(all(a.window.decorView).none { it is Gallery })
        val b = home(); assertEquals(listOf(Widget.SUN, Widget.SONG, Widget.MAP), Part.values().map { bay(b, it).widget })
        drive(); act.act.choose(Part.LEFT); assertTrue("no list while moving", all(a.window.decorView).none { it is Gallery })
    }

    @Test fun `the volume ring follows the finger and never jumps`() {
        music(); val a = home(); val k = bay(a, Part.RIGHT).piece as MusicGauge; Volume.forget()
        val am = c.getSystemService(android.media.AudioManager::class.java); val most = Volume.most(c)
        Volume.set(c, 3); k.refresh(); k.tap(150f, 0f); assertEquals("a touch on the rim changes nothing", 3, Volume.now(c))
        fun turn(from: Int, to: Int) { for (d in from until to) k.turn(Gauge.x(120f, d + 1f), Gauge.y(120f, d + 1f), Gauge.x(120f, d.toFloat()), Gauge.y(120f, d.toFloat())) }
        turn(150, 240); assertEquals("a third of the way round", 3 + most / 3.0, Volume.now(c).toDouble(), 1.0); shot(a, "glass-volume")
        turn(0, 360); assertEquals(most, Volume.now(c)); assertTrue(said(a), "Volume $most of $most" in said(a))
        assertTrue(k.holds(120f, 0f)); assertFalse("on the artwork a finger taps or swipes", k.holds(60f, 60f))
        am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 2, 0); assertTrue("the unit's own buttons are followed", "Volume 2" in said(a))
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1100)); assertFalse("its own change is not noted", Journal.read(c).any { "outside Raah" in it })
        k.refresh(); am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 4, 0); k.refresh(); assertTrue(Journal.read(c).any { "Volume changed outside Raah: 3: " in it })
        Volume.set(c, 5); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1100)); assertFalse(Volume.busy)
        assertTrue(Journal.read(c).any { "Volume ring works with media volume" in it })
    }

    @Test fun `the search for the unit's volume control ends with a list`() {
        shadowOf(c as android.app.Application).grantPermissions(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
        Finder.listen = 2
        fun open() = Robolectric.buildActivity(SetupActivity::class.java, Intent().putExtra("page", 8)).setup().get()
        Store.putOn(c, "setup.done", true); val a = open(); tap(a, "Start looking"); assertTrue(Finder.running); shot(a, "find-volume"); check(a, "find volume")
        val end = System.currentTimeMillis() + 60_000
        while (Finder.running && System.currentTimeMillis() < end) { Thread.sleep(50); android.os.SystemClock.setCurrentTimeMillis(android.os.SystemClock.uptimeMillis() + 50) }
        assertFalse(Finder.running); println("FOUND ${Finder.result}")
        assertTrue(Finder.result.first().startsWith("Volume: ")); assertTrue(Finder.result.last().contains("raah-volume.txt"))
        val b = open(); assertTrue(texts(b).any { "raah-volume.txt" in it }); shot(b, "found-volume"); check(b, "found volume")
    }

    @Test fun `the owner's buttons`() {
        fun open(at: Int) = Robolectric.buildActivity(KeysActivity::class.java, Intent().putExtra(KeysActivity.AT, at)).setup().get()
        assertEquals(6, Keys.all(c).size)
        val a = open(1); shot(a, "keys"); check(a, "keys")
        tap(a, "YouTube"); tap(a, "Amber"); tap(a, "Move left")
        assertEquals("YouTube", Keys.label(c, Keys.all(c)[0])); assertEquals(2, Keys.all(c)[0].light); assertEquals("Directions", Keys.label(c, Keys.all(c)[1]))
        tap(a, "All apps"); // only shows it
        all(a.window.decorView).first { it.contentDescription == "Button 6: All apps" }.performClick(); shot(a, "keys-apps"); check(a, "keys apps")
        tap(a, "8 buttons"); check(a, "8 keys"); assertEquals(8, Keys.all(c).size); assertEquals(Keys.APPS, Keys.all(c)[7].id)
        shot(home(), "glass-8-keys"); tap(a, "4 buttons"); assertEquals(listOf("YouTube", "Directions", "BT Music", "All apps"), Keys.all(c).map { Keys.label(c, it) })
        val h = home(); shot(h, "glass-4-keys"); check(h, "4 keys")
        Store.put(c, "keys" to "gone/app|1"); assertTrue("All apps comes back by itself", Keys.all(c).any { it.id == Keys.APPS })
    }

    @Test @Config(qualifiers = "w640dp-h696dp-land-mdpi") fun `the buttons page in split-screen`() { val a = Robolectric.buildActivity(KeysActivity::class.java).setup().get(); shot(a, "keys-split"); check(a, "keys split") }

    @Test fun `the light grows around the capsule without gaps`() {
        val v = CockpitView(c, Accent.NEELA.colour(true), List(6) { VIOLET }, true)
        v.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(696, View.MeasureSpec.EXACTLY)); v.layout(0, 0, 1280, 696)
        val b = Bitmap.createBitmap(1280, 1400, Bitmap.Config.ARGB_8888); val k = Canvas(b)
        listOf(20, 38, 50, 62, 75, 90, 110, 120).forEachIndexed { i, s -> v.show(s); k.save(); k.translate(i % 2 * 640f, i / 2 * 350f); k.scale(0.5f, 0.5f); v.draw(k); k.restore() }
        File(out, "glass-light.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** The capsule is drawn without the graphics chip, so what one change costs is measured here. */
    @Test fun `what drawing costs`() {
        music(); drive(); val a = home(); val root = a.findViewById<View>(android.R.id.content); settle()
        val b = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888); val k = Canvas(b); root.draw(k)
        fun time(what: String, l: Int, t: Int, r: Int, d: Int) { val from = System.nanoTime(); repeat(50) { k.save(); k.clipRect(l, t, r, d); root.draw(k); k.restore() }; println("draw $what ${(System.nanoTime() - from) / 50_000} us") }
        time("all", 0, 0, root.width, root.height); time("speed", 82, 88, 442, 448); time("waves", 480, 412, 800, 456); time("art", 918, 168, 1118, 368); time("knob", 838, 88, 1198, 448)
    }

    @Test fun `home by day with nothing available says so`() {
        Store.put(c, "night" to "DAY", "accent" to "anar", "car.body" to "suv", "car.paint" to "3", "car.mine" to "0")
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val a = home(); shot(a, "home-day"); check(a, "home day")
        val t = said(a)
        assertTrue(t, "Speed not known. Tap to allow location" in t && "Tap to allow song details" in t)
    }

    @Test fun `the road at day and at dusk, with the Yaris`() {
        for (sky in Sky.values()) {
            val v = RoadView(c, sky, true, "LEB 123", false)
            v.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)); v.layout(0, 0, 1280, 720)
            for (i in 0..2) { shot(v, "road-${sky.name.lowercase()}-$i"); v.roll(1.1) }
            val t = System.nanoTime(); repeat(20) { v.roll(1.0); shot(v, "road-${sky.name.lowercase()}-2") }; println("road $sky ${(System.nanoTime() - t) / 20_000_000} ms with saving")
        }
    }

    @Test @Config(qualifiers = "w1280dp-h648dp-land-mdpi") fun `home below two bars keeps everything in sight`() {
        music(); val a = home(); mapShot(a, "home-bars"); check(a, "bars")
        for (v in all(a.findViewById(android.R.id.content))) if (v.isClickable) { val p = IntArray(2); v.getLocationInWindow(p); val root = a.findViewById<View>(android.R.id.content); val q = IntArray(2); root.getLocationInWindow(q)
            assertTrue("${v.contentDescription} at ${p[1]}", p[1] >= q[1] && p[1] + v.height <= q[1] + root.height) }
    }

    /** An event for other apps every second would keep the head unit busy, and no test tool could read the screen. */
    @Test fun `a resting music screen is quiet`() {
        val a = musicScreen()
        val am = org.robolectric.Shadows.shadowOf(a.getSystemService(android.view.accessibility.AccessibilityManager::class.java))
        am.setEnabled(true); am.setTouchExplorationEnabled(false)
        var layouts = 0
        a.findViewById<View>(android.R.id.content).viewTreeObserver.addOnGlobalLayoutListener { layouts++ }
        org.robolectric.shadows.ShadowLooper.idleMainLooper(5, java.util.concurrent.TimeUnit.SECONDS)
        val sent = am.sentAccessibilityEvents
        assertEquals("$layouts layouts, events $sent", 0, sent.size + layouts)
    }

    @Test fun `a slow unit gets half the pictures`() {
        val skipped = (1..400).count { Moving.skip(c, it * 40_000_000L, false) }
        assertEquals("only after the first 180", 110.0, skipped.toDouble(), 1.0)
        assertTrue(Journal.read(c).toString(), Journal.read(c).any { "Moving pictures: 25 a second, so Raah shows half as many" in it })
    }

    @Test fun `the song is light along the road`() {
        for (sky in Sky.values()) {
            val v = RoadView(c, sky, true, "LEB 123", false)
            v.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)); v.layout(0, 0, 1280, 720)
            v.music(true, Mood.ENERGETIC, Store.accent(c).colour(sky != Sky.DAY)); v.sing(2f)
            shot(v, "waves-${sky.name.lowercase()}")
        }
    }

    private fun musicScreen() = Robolectric.buildActivity(MusicActivity::class.java).setup().get()

    @Test fun `the music screen and the moods it remembers`() {
        music()
        val a = musicScreen()
        all(a.window.decorView).forEach { if (it is RoadLights) it.roll(70f); if (it is RoadView) it.sing(2f); if (it is CassetteView) it.turn(40f) }
        shot(a, "music-calm"); check(a, "music")
        assertTrue(texts(a).toString(), "Anuv Jain" in texts(a) && "Choose how this song feels. Raah remembers it." in texts(a))
        tap(a, "Energetic"); all(a.window.decorView).forEach { if (it is RoadView) it.sing(2f) }; shot(a, "music-energetic"); check(a, "music energetic")
        assertEquals(Moods.Known(Mood.ENERGETIC, true), Moods.of(c, "Arz Kiya Hai | Coke Studio Bharat", "Anuv Jain"))
        Moods.save(c, "Arz Kiya Hai | Coke Studio Bharat", "Anuv Jain", Mood.CALM, false)
        assertEquals("a guess never replaces a choice", Mood.ENERGETIC, Moods.of(c, "arz kiya hai | coke studio bharat", "anuv jain")!!.mood)
    }

    @Test fun `the music screen without a song`() { val a = musicScreen(); shot(a, "music-none"); check(a, "no music"); assertTrue("Song details are not allowed" in texts(a)) }

    @Test @Config(qualifiers = "w640dp-h696dp-land-mdpi") fun `music in split-screen`() { music(); val a = musicScreen(); shot(a, "music-split"); check(a, "music split") }

    @Test @Config(qualifiers = "w640dp-h696dp-land-mdpi") fun `welcome in split-screen`() {
        val a = Robolectric.buildActivity(WelcomeActivity::class.java).setup().get()
        a.show(3600); shot(a, "welcome-split"); a.show(a.duaAt); shot(a, "welcome-split-dua")
    }

    @Test @Config(qualifiers = "w640dp-h696dp-land-mdpi") fun `home in split-screen`() { music(); val a = home(); shot(a, "home-split"); check(a, "split") }

    @Test fun `coming back shows the same home at once and only a change builds it again`() {
        val ctl = Robolectric.buildActivity(HomeActivity::class.java).setup()
        fun root() = ctl.get().findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        fun away() { ctl.pause().stop(); ctl.restart().start().resume() }
        val first = root()
        Drive.newTrip(c); Store.put(c, "trip.m" to "50", "boot.handled" to "9"); away()
        assertSame("nothing the owner sees has changed", first, root())
        Store.put(c, "plate" to "LEC 77"); away()
        assertNotSame(first, root())
    }

    @Test fun `a closing without a message is noticed and calms the home screen`() {
        Store.put(c, "lite" to "0"); HomeChoice.offer(c, true)
        Guard.shown(c, true); Guard.shown(c, false); Guard.lookBack(c)
        assertFalse("leaving the screen is normal", Store.lite(c))
        Guard.shown(c, true); Guard.lookBack(c)
        assertTrue(Store.lite(c)); assertTrue(HomeChoice.offered(c))
        assertTrue(Journal.read(c).any { "closed while it was on the screen (1)" in it })
        repeat(2) { Guard.shown(c, true); Guard.lookBack(c) }
        assertFalse("the unit's own home takes over", HomeChoice.offered(c))
        Guard.shown(c, false)
    }

    @Test fun `GPS says what it is waiting for`() {
        assertEquals("No GPS signal yet", Drive.waiting())
        Drive.onLocationChanged(android.location.Location("gps").apply { latitude = 31.5; longitude = 74.3; elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos() })
        assertEquals("GPS found, no speed yet", Drive.waiting())
    }

    @Test fun `all twelve cars`() {
        val look = Look(true, Accent.FEROZA.colour(true))
        val b = Bitmap.createBitmap(1560, 1180, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        CarBody.values().forEachIndexed { i, body ->
            val v = CarView(c, look).apply { this.body = body; paintIndex = i; rim = i % 4; plate = "" }
            v.measure(View.MeasureSpec.makeMeasureSpec(510, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(285, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, 510, 285)
            cv.save(); cv.translate(i % 3 * 520f + 5, i / 3 * 295f + 5); v.draw(cv); cv.restore()
        }
        File(out, "cars.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `welcome from dark to greeting`() {
        val a = Robolectric.buildActivity(WelcomeActivity::class.java).setup().get()
        val b = Bitmap.createBitmap(1280, 696, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        listOf(0, 340, 700, 1500, 2200, 3600).forEachIndexed { i, ms ->
            a.show(ms)
            val s = shot(a, "welcome-$ms")
            if (ms == 0) assertEquals("starts black", Color.BLACK, s.getPixel(640, 400))
            cv.drawBitmap(s, null, android.graphics.Rect(i % 3 * 427, i / 3 * 232, i % 3 * 427 + 422, i / 3 * 232 + 229), null)
            File(out, "welcome-$ms.png").delete()
        }
        File(out, "welcome.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        a.show(a.duaAt); shot(a, "welcome-dua")
        assertTrue(WelcomeActivity.DUA_ARABIC in texts(a) && "Welcome, Moiz" in texts(a))
        a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0).performClick()
        assertTrue("a tap skips it", a.isFinishing)
    }

    @Test fun `own words in the welcome, and the old car drawing`() {
        Store.put(c, "welcome.text" to "Assalam o Alaikum Moiz, drive safe today", "car.mine" to "0", "welcome.dua" to "0")
        val a = Robolectric.buildActivity(WelcomeActivity::class.java).setup().get()
        a.show(3600); shot(a, "welcome-drawing")
        assertTrue("Assalam o Alaikum Moiz, drive safe today" in texts(a))
        Store.put(c, "car.mine" to "1")
        val b = Robolectric.buildActivity(WelcomeActivity::class.java).setup().get(); b.show(3600); shot(b, "welcome-own")
    }

    @Test fun `every settings page`() {
        Journal.add(c, "Screen off"); Journal.add(c, "Key on again after about 190 min")
        for (p in 0..8) {
            val a = Robolectric.buildActivity(SetupActivity::class.java, Intent().putExtra(SetupActivity.PAGE, p)).setup().get()
            shot(a, "settings-$p"); check(a, "settings $p")
        }
        Chime.setLimit(c, 85)
        val a = Robolectric.buildActivity(SetupActivity::class.java, Intent().putExtra(SetupActivity.PAGE, SetupActivity.SPEED)).setup().get()
        shot(a, "settings-chime"); check(a, "settings chime")
    }

    @Test fun `first setup leads to the home screen and choices are kept`() {
        Store.put(c, "setup.done" to null, "night" to "DAY")
        val a = Robolectric.buildActivity(SetupActivity::class.java).setup().get()
        shot(a, "setup-first")
        fun tap(s: String) = all(a.findViewById(android.R.id.content)).filterIsInstance<TextView>().first { it.text.toString() == s }.performClick()
        all(a.findViewById(android.R.id.content)).filterIsInstance<EditText>().first().setText("Ali")
        tap("Next"); tap("Drawing"); tap("Kei van"); tap("Teal"); tap("Turbine"); tap("Next"); tap("Amber"); repeat(4) { tap("Next") }; tap("Done")
        assertTrue(a.isFinishing); assertTrue(Store.setupDone(c))
        assertEquals("Ali", Store.name(c)); assertEquals(CarBody.KEI_VAN, Store.body(c)); assertEquals("Teal", CarPaints[Store.paint(c)].label)
        assertEquals(2, Store.rim(c)); assertEquals(Accent.ZAFRAN, Store.accent(c))
    }

    @Test fun `all apps with the original home`() {
        val a = Robolectric.buildActivity(AppsActivity::class.java).setup().get()
        shot(a, "apps"); check(a, "apps")
        assertTrue("Original home" in texts(a))
    }

    @Test fun `own photo is copied small and shown`() {
        val big = Bitmap.createBitmap(2400, 1200, Bitmap.Config.ARGB_8888)
        Canvas(big).apply { drawColor(Color.rgb(90, 130, 160)); drawCircle(1200f, 600f, 400f, Paint().apply { color = Color.RED }) }
        val f = File(c.cacheDir, "in.png").apply { outputStream().use { big.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        assertNull(Import.photo(c, f.path))
        assertEquals(900, Photo.get(c)!!.width)
        shot(home(), "home-photo")
        assertNotNull("a text file is refused", Import.photo(c, File(c.cacheDir, "x.jpg").apply { writeText("no") }.path))
        assertNotNull("the earlier photo survives", Store.photo(c))
    }

    @Test fun `first start greets once, and a wake greets only after the chosen time`() {
        val shadow = shadowOf(RuntimeEnvironment.getApplication())
        fun started() = generateSequence { shadow.nextStartedActivity }.any { it.component?.className == WelcomeActivity::class.java.name }
        HomeChoice.offer(c, true)
        Settings.Global.putInt(c.contentResolver, Settings.Global.BOOT_COUNT, 7)
        Starter.homeShown(c); assertTrue("greets after a full start", started())
        Starter.homeShown(c); assertFalse("but only once", started())
        Starter.alive(c); assertFalse("the screen was never off", started())
        Starter.slept(c); Starter.alive(c); assertTrue("greets after the key was off", started())
        Starter.alive(c); assertFalse(started())
        Store.put(c, "welcome.after" to "60"); Starter.slept(c); Starter.alive(c); assertFalse("off for less than an hour", started())
        assertTrue(Journal.read(c).first().contains("less than 60 min"))
    }

    @Test fun `the trip grows while driving and is saved`() {
        Drive.newTrip(c)
        for (i in 0..60) {
            SystemClock.sleep(990)
            // Seen on Android 9: the same position first without a speed, then with it.
            Drive.onLocationChanged(Location("gps").apply { accuracy = 20f; elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() })
            SystemClock.sleep(10)
            Drive.onLocationChanged(Location("gps").apply { speed = 39f; accuracy = 20f; elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() })
        }
        assertEquals(2340.0, Drive.trip.metres, 1.0)
        Drive.onLocationChanged(Location("gps").apply { accuracy = 20f; elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() })
        assertEquals("a reading without speed does not blank the speed", 140, Drive.speed())
        assertTrue("2.3 km" in said(home()))
        Drive.saveSometimes(c)
        assertEquals(Drive.trip, Store.trip(c))
        Drive.newTrip(c)
    }

    private fun gps(kmh: Double, gap: Long = 1000) {
        SystemClock.sleep(gap)
        Drive.onLocationChanged(Location("gps").apply { speed = (kmh / 3.6).toFloat(); accuracy = 6f; elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() })
    }

    @Test fun `the music starts by itself after the welcome, and not against the owner's wish`() {
        music()
        // The sound of an earlier test's welcome runs in real time.
        Sound.stop(); repeat(100) { if (Sound.busy) Thread.sleep(100) }; assertFalse(Sound.busy)
        val m = c.getSystemService(android.media.session.MediaSessionManager::class.java).getActiveSessions(null).single()
        fun state(s: Int) = shadowOf(m).setPlaybackState(PlaybackState.Builder().setState(s, 1000, 1f).build())
        fun pass(s: Long) = shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(s))
        state(PlaybackState.STATE_PAUSED)
        AutoPlay.keyOn(c); pass(4); assertEquals("not asked yet", Music.why)
        pass(4); assertTrue(Music.why, "com.android.bluetooth did not answer" in Music.why)
        state(PlaybackState.STATE_PLAYING); pass(2)
        assertTrue(Journal.read(c).toString(), Journal.read(c).any { "Music started by itself (try 1)" in it })
        state(PlaybackState.STATE_PAUSED); pass(200); assertEquals("paused later by hand, it stays so", 1, Journal.read(c).count { "by itself" in it })
        AutoPlay.keyOn(c); pass(130); assertTrue(Journal.read(c).first(), "did not start by itself after" in Journal.read(c).first())
        val before = Journal.read(c).size
        AutoPlay.keyOn(c); Music.setPlaying(c, false); pass(200); assertEquals("the owner pressed pause", before, Journal.read(c).size)
        Store.putOn(c, "autoplay", false); AutoPlay.keyOn(c); pass(200); assertEquals("switched off", before, Journal.read(c).size)
    }

    @Test fun `Sport times a run and keeps the best`() {
        Best.clear(c)
        val ready = Robolectric.buildActivity(SportActivity::class.java).setup()
        val a = ready.get()
        shot(a, "sport-start"); assertTrue("Waiting for GPS" in texts(a))
        gps(50.0); assertTrue("Stop the car to get ready" in texts(a))
        gps(0.0); gps(0.0); assertTrue(texts(a).toString(), "Ready. The clock starts when you move off." in texts(a))
        for (i in 1..9) gps(i * 8.0)
        shot(a, "sport-run"); check(a, "sport")
        assertTrue(texts(a).toString(), "7.5 s" in texts(a) && "New best 7.5 s" in texts(a) && "Timing" in texts(a))
        for (i in 10..13) gps(i * 8.0)
        assertEquals(7500L, Best.get(c, 60))
        // Taking the picture half-way moves the test's clock by one frame, which the timer rightly counts once or more.
        assertEquals(10000.0, Best.get(c, 80)!!.toDouble(), 60.0); assertEquals(12500.0, Best.get(c, 100)!!.toDouble(), 60.0)
        gps(0.0); gps(0.0); for (i in 1..10) gps(i * 7.0)
        assertEquals("a slower run keeps the best", 7500L, Best.get(c, 60)); assertTrue("Best 7.5 s" in texts(a))
        ready.stop(); assertTrue("nothing runs behind the screen", Drive.watchers.isEmpty())
        Store.put(c, "night" to "DAY"); val day = Robolectric.buildActivity(SportActivity::class.java).setup().get(); shot(day, "sport-day"); check(day, "sport day")
    }

    @Test @Config(qualifiers = "w640dp-h696dp-land-mdpi") fun `Sport in split-screen`() { val a = Robolectric.buildActivity(SportActivity::class.java).setup().get(); gps(62.0); shot(a, "sport-split"); check(a, "sport split") }

    @Test fun `the chime follows the limit and the mute button`() {
        fun at(kmh: Double): Boolean { SystemClock.sleep(1000); return Chime.reading(c, Location("gps").apply { speed = (kmh / 3.6).toFloat(); accuracy = 6f; elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() }) }
        at(99.0); assertFalse("off until a speed is chosen", at(99.0))
        Chime.setLimit(c, 80); Store.put(c, "speed.match" to "10")
        assertFalse(at(72.0)); assertFalse(at(74.0)); assertTrue("74 is shown as 81", at(74.0)); assertFalse(at(90.0))
        gps(74.0)
        val a = home(); shot(a, "home-chime"); check(a, "chime")
        fun bell() = bay(a, Part.LEFT).piece.tap(0f, 130f)
        bell(); assertTrue(Chime.muted(c)); assertTrue(said(a), "Chime at 80, muted" in said(a)); shot(a, "home-muted")
        at(50.0); at(90.0); assertFalse("muted", at(90.0))
        bell(); assertFalse("unmuting above the limit stays quiet", at(90.0))
        at(50.0); at(90.0); assertTrue(at(90.0))
    }

    /** Drives along the M-2, where the map says 120, and lets the map's thread answer. */
    private fun m2(kmh: Double, n: Int): Boolean {
        var chimed = false
        for (i in 0 until n) {
            SystemClock.sleep(1000)
            val l = Location("gps").apply { latitude = 31.6365 + i * 0.0002; longitude = 74.20689; speed = (kmh / 3.6).toFloat(); bearing = 2f; accuracy = 6f; elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() }
            Drive.onLocationChanged(l); RoadLimit.reading(c, l)
            Maps.worker.submit {}.get(); settle()
            chimed = Chime.reading(c, l) || chimed
        }
        return chimed
    }

    @Test fun `the road's limit is shown, can be corrected when parked, and the chime can follow it`() {
        RoadLimit.forget(); Chime.setLimit(c, 80)
        assertTrue("the owner's own 80", m2(100.0, 5)); assertEquals(120, RoadLimit.now(c))
        var a = home(); shot(a, "home-limit"); check(a, "limit"); assertTrue(said(a), "Road limit 120." in said(a))
        // Following the road: 100 is fine where 120 is allowed, and nothing chimes at once after a change.
        Store.putOn(c, "chime.follow", true); assertFalse(m2(100.0, 4)); assertEquals(120, Chime.limitNow(c))
        RoadsActivity.open(a); assertNotEquals(RoadsActivity::class.java.name, shadowOf(a).nextStartedActivity?.component?.className)
        val p = Robolectric.buildActivity(RoadsActivity::class.java).setup().get()
        fun press(s: String) = all(p.findViewById(android.R.id.content)).filterIsInstance<TextView>().first { it.text.toString() == s }.performClick()
        press("90"); assertEquals("not while moving", 120, RoadLimit.now(c))
        SystemClock.sleep(1000); m2(0.0, 2); shot(p, "roads"); check(p, "roads"); press("90"); shot(p, "roads-own"); check(p, "roads own")
        assertEquals(90, RoadLimit.now(c))
        assertFalse("time to slow down first", m2(100.0, 4)); assertTrue(m2(100.0, 5))
        m2(0.0, 2); press("No sign on this road"); assertNull(RoadLimit.now(c)); assertEquals("then the owner's own", 80, Chime.limitNow(c))
        press("As in the map: 120"); assertEquals(120, RoadLimit.now(c))
        SystemClock.sleep(11_000); assertNull("GPS is gone", RoadLimit.now(c))
        a = home(); assertFalse("Road limit" in said(a))
        RoadLimit.forget(); val e = Robolectric.buildActivity(RoadsActivity::class.java).setup().get(); shot(e, "roads-none"); check(e, "no roads")
    }

    @Test @Config(qualifiers = "w640dp-h696dp-land-mdpi") fun `road limits in split-screen`() { RoadLimit.forget(); m2(100.0, 5); val a = Robolectric.buildActivity(RoadsActivity::class.java).setup().get(); shot(a, "roads-split"); check(a, "roads split") }

    @Test fun `Raah dims itself at night only when the unit has not`() {
        fun level(unit: Int, night: String, dim: String = "1"): Float {
            Settings.System.putInt(c.contentResolver, Settings.System.SCREEN_BRIGHTNESS, unit)
            Store.put(c, "night" to night, "night.dim" to dim)
            return home().window.attributes.screenBrightness
        }
        assertEquals(76 / 255f, level(255, "NIGHT"), 0.001f)
        assertEquals("already dimmed by the unit", -1f, level(60, "NIGHT"), 0f)
        assertEquals(-1f, level(255, "DAY"), 0f); assertEquals(-1f, level(255, "NIGHT", "0"), 0f)
    }

    /** Lets the map thread finish, then draws again. */
    private fun settleMap() = repeat(4) { shadowOf(android.os.Looper.getMainLooper()).idle(); Maps.worker.submit {}.get(); shadowOf(android.os.Looper.getMainLooper()).idle() }
    private fun at(lat: Double, lon: Double, turn: Float) = Drive.onLocationChanged(Location("gps").apply { latitude = lat; longitude = lon; speed = 15.3f; bearing = turn; accuracy = 7f; elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() })
    private fun mapShot(a: Activity, name: String): Bitmap { repeat(3) { shot(a, name); settleMap() }; return shot(a, name) }

    @Test fun `the moving map never asks for more and more redraws`() {
        Store.putWidget(c, Part.MIDDLE, Widget.WIDE); val a = home()
        val map = all(a.findViewById(android.R.id.content)).filterIsInstance<GlassMap>().first()
        val canvas = Canvas(Bitmap.createBitmap(map.width, map.height, Bitmap.Config.ARGB_8888)); var before = 0
        for (i in 0..12) {
            at(31.51 + i * 0.00014, 74.3441, 0f)
            // Other moving parts make the map draw too.
            repeat(10) { map.draw(canvas); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100)) }
            if (i == 2) before = map.drawn
        }
        assertTrue("${map.drawn - before} steps in 10 seconds", map.drawn - before in 5..30)
    }

    @Test fun `the map, its search and a place sent to Google Maps`() {
        at(31.5102, 74.3441, 48f)
        val a = Robolectric.buildActivity(MapActivity::class.java).setup().get()
        mapShot(a, "map-night"); check(a, "map")
        assertTrue("55 km/h" in texts(a)); assertTrue(Maps.CREDIT in texts(a))
        fun button(s: String) = all(a.findViewById(android.R.id.content)).filterIsInstance<TextView>().first { it.text.toString() == s }
        button("Search places").performClick()
        val field = all(a.findViewById(android.R.id.content)).filterIsInstance<EditText>().first()
        assertFalse("no typing while moving", field.isEnabled)
        button("Petrol").performClick(); mapShot(a, "map-petrol"); check(a, "petrol")
        SystemClock.sleep(20_000)
        a.onBackPressed(); button("Search places").performClick()
        assertTrue("typing when stopped", field.isEnabled)
        field.setText("badshahi mosque"); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300)); mapShot(a, "map-search"); check(a, "search")
        val first = all(a.findViewById(android.R.id.content)).filterIsInstance<TextView>().first { it.text.startsWith("Badshahi") }
        ((first.parent as View).parent as View).performClick()
        mapShot(a, "map-chosen"); check(a, "chosen")
        assertTrue(Recent.list(c).single().name.startsWith("Badshahi"))
        assertTrue("${texts(a)}", texts(a).any { "without traffic" in it }); button("Maps").performClick()
        val sent = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertEquals("com.google.android.apps.maps", sent.`package`)
        assertTrue(sent.dataString, sent.dataString!!.startsWith("google.navigation:q=31.5"))
    }

    private fun near(r: Route, metres: Double): Triple<Double, Double, Float> {
        val i = (1 until r.size).first { r.reached[it] >= metres || it == r.size - 1 }
        val t = ((metres - r.reached[i - 1]) / (r.reached[i] - r.reached[i - 1]).coerceAtLeast(0.01)).coerceIn(0.0, 1.0)
        val x = r.points[2 * i - 2] + (r.points[2 * i] - r.points[2 * i - 2]) * t; val y = r.points[2 * i - 1] + (r.points[2 * i + 1] - r.points[2 * i - 1]) * t
        val lat = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * y / WORLD)))); val lon = x / WORLD * 360 - 180
        return Triple(lat, lon, Math.toDegrees(Math.atan2((r.points[2 * i] - r.points[2 * i - 2]).toDouble(), -(r.points[2 * i + 1] - r.points[2 * i - 1]).toDouble())).toFloat())
    }

    @Test fun `directions from the search to the door, shown in the widgets`() {
        music(); at(31.5102, 74.3441, 48f); Store.put(c, "guide.goal" to null)
        // As the service does it, which these tests do not run.
        val watch: (Location) -> Unit = { Guide.reading(c, it) }; Drive.watchers.add(watch)
        val m = Robolectric.buildActivity(MapActivity::class.java).setup().get(); settle()
        val fort = MapFile.Place(-1, "Badshahi Mosque", "Lahore", 23, Spot.of(31.5880, 74.3107)); Recent.add(c, fort)
        tap(m, "Search places"); ((all(m.window.decorView).filterIsInstance<TextView>().first { it.text.toString() == "Badshahi Mosque" && it.isShown }.parent as View).parent as View).performClick()
        mapShot(m, "guide-chosen"); check(m, "chosen with its way")
        tap(m, "Go"); assertTrue(m.isFinishing); assertTrue(Guide.on); assertEquals(listOf(22), Talk.asked.last())
        val whole = Guide.route!!
        val a = home(); mapShot(a, "guide-home"); check(a, "guiding")
        assertEquals(Widget.TURN, bay(a, Part.MIDDLE).widget); assertEquals(Widget.MAP, bay(a, Part.RIGHT).widget)
        // A driver who takes every turn.
        fun drive(r: Route, from: Int, to: Int) { for (d in from until to step 14) { SystemClock.sleep(1000); near(r, d.toDouble()).let { (x, y, h) -> at(x, y, h) } } }
        val n = (1 until whole.steps.size - 1).first { whole.steps[it].at - whole.steps[it - 1].at > 600 && whole.steps[it].turn in listOf(Turn.LEFT, Turn.RIGHT) }; val first = whole.steps[n].at.toInt()
        drive(whole, 0, first - 180); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2)); mapShot(a, "guide-turn")
        val said = said(a); assertTrue(said, whole.steps[n].words in said && "Badshahi Mosque" in said)
        assertTrue("${Talk.asked}", Talk.asked.last().size == 2)
        // The owner swipes the song back. That is theirs to keep.
        a.let { bay(it, Part.MIDDLE) }.let { b -> assertEquals(Widget.TURN, b.widget) }
        Store.putWidget(c, Part.MIDDLE, Widget.WIDE); val w = home(); mapShot(w, "guide-wide"); check(w, "guiding, wide map"); assertEquals(Widget.WIDE, bay(w, Part.MIDDLE).widget)
        val full = Robolectric.buildActivity(MapActivity::class.java).setup().get(); mapShot(full, "guide-map"); check(full, "guiding, full map")
        tap(full, "Voice is on"); assertFalse(Talk.on(c)); tap(full, "Voice is off"); assertTrue(Talk.on(c))
        // Past the turn, straight on.
        val (x, y, h) = near(whole, first - 20.0); val dx = Math.sin(Math.toRadians(h.toDouble())); val dy = Math.cos(Math.toRadians(h.toDouble()))
        for (i in 1..30) { if (Guide.route !== whole) break; SystemClock.sleep(1000); at(x + dy * i * 14 / 111_000, y + dx * i * 14 / 94_600, h) }
        assertNotSame("a new way after a missed turn", whole, Guide.route); assertTrue(Guide.on); assertTrue("${Talk.asked}", listOf(21) in Talk.asked)
        // Power cut, and on again.
        val goal = Store.get(c, "guide.goal")!!; Guide.end(c); assertNull(Store.get(c, "guide.goal")); Store.put(c, "guide.goal" to goal)
        Guide.resume(c, System.currentTimeMillis() + 7 * 3600_000L); assertFalse("not the next morning", Guide.active)
        Store.put(c, "guide.goal" to goal); Guide.resume(c); assertEquals(Guide.State.WAITING, Guide.state)
        SystemClock.sleep(1000); at(31.5102, 74.3441, 48f); assertTrue(Guide.on)
        val again = Guide.route!!; drive(again, 0, again.metres.toInt() + 14)
        assertEquals(Guide.State.ARRIVED, Guide.state); assertEquals(listOf(15), Talk.asked.last()); assertNull(Store.get(c, "guide.goal"))
        Store.putWidget(c, Part.MIDDLE, Widget.SONG); val b = home(); mapShot(b, "guide-arrived"); SystemClock.sleep(31_000); at(31.5880, 74.3107, 0f)
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        assertFalse(Guide.active); assertEquals(Widget.SONG, bay(b, Part.MIDDLE).widget); assertEquals(Widget.MUSIC, bay(b, Part.RIGHT).widget)
        Drive.watchers.remove(watch)
    }

    @Test fun `End needs two taps, and there is no way over the sea`() {
        Store.putWidget(c, Part.MIDDLE, Widget.WIDE); at(31.5102, 74.3441, 48f)
        Guide.start(c, Guide.Goal("Sea", "", Spot.of(22.0, 64.0))); assertEquals(Guide.State.NO_WAY, Guide.state); val a = home(); mapShot(a, "guide-no-way"); check(a, "no way")
        fun end() = bay(a, Part.MIDDLE).piece.tap(646f - 385, 68f - 204)
        end(); assertTrue(Guide.active); mapShot(a, "guide-end"); end(); assertFalse(Guide.active)
    }

    @Test fun `standing beside the road finds nothing new, and a place without a road is not called reached`() {
        at(31.5102, 74.3441, 48f); Guide.start(c, Guide.Goal("Field", "", Spot.of(31.5880, 74.3107))); val r = Guide.route!!
        fun stand(lat: Double, lon: Double, acc: Float = 7f) { SystemClock.sleep(1000); Guide.reading(c, Location("gps").apply { latitude = lat; longitude = lon; speed = 0f; accuracy = acc; elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() }) }
        repeat(40) { stand(31.5120, 74.3400) }; assertSame(r, Guide.route); assertEquals("", Guide.note(c))
        repeat(12) { stand(31.5120, 74.3400, 90f) }; assertEquals("Waiting for GPS", Guide.note(c))
        at(31.5102, 74.3441, 48f)
        // In the Cholistan desert, far from any road.
        val dune = (0..60).map { Spot.of(28.60, 71.5 + it * 0.02) }.first { Guide.start(c, Guide.Goal("Dune", "", it)); Guide.on && Guide.route!!.end.metresTo(it) > 300 }
        val way = Guide.route!!; near(way, way.metres).let { (x, y, _) -> stand(x, y); repeat(3) { stand(x, y) } }
        // The car jumped there, so a new way may have been found first.
        Guide.route?.let { near(it, it.metres).let { (x, y, _) -> repeat(3) { stand(x, y) } } }
        assertEquals(Guide.State.ARRIVED, Guide.state); assertTrue(Guide.note(c), "Nearest road" in Guide.note(c)); assertEquals(listOf(23), Talk.asked.last()); assertEquals("Dune", Guide.goal?.name); assertTrue(dune.metresTo(way.end) > 300)
    }

    @Test fun `every phrase is in the recording`() {
        val b = java.nio.ByteBuffer.wrap(File("src/main/assets/turns.pcm").readBytes()).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (t in Turn.values()) for (far in listOf(0, 200, 500, 1000, 2000)) { val n = Talk.samples(b, Talk.clips(Step(t, 0.0, null, 0, 2), far)); assertTrue("$t $far", n.size in 8000..80_000 && n.any { kotlin.math.abs(it.toInt()) > 20_000 }) }
        assertEquals(25, b.getInt(8)); assertEquals(listOf(24), Talk.clips(Step(Turn.ROUNDABOUT, 0.0, null, 0, 7), 0))
    }

    @Test fun `the map by day and from far away, and without GPS`() {
        Store.put(c, "night" to "DAY")
        val a = Robolectric.buildActivity(MapActivity::class.java).setup().get()
        mapShot(a, "map-country"); assertTrue("Waiting for GPS" in texts(a) || "Location is switched off" in texts(a))
        val m = all(a.findViewById(android.R.id.content)).filterIsInstance<RoadMapView>().first()
        for ((n, z) in listOf("day-15" to 15.3, "day-12" to 12.0, "day-9" to 9.3, "day-17" to 17.0)) { m.show(Spot.of(31.5102, 74.3441), z); val t = System.nanoTime(); mapShot(a, "map-$n"); println("$n ${(System.nanoTime() - t) / 1_000_000} ms") }
    }

    @Test fun `a place link is written the way each app reads it`() {
        val p = Spot.of(31.5102, 74.3441)
        assertEquals(listOf("google.navigation:q=31.510200,74.344100&mode=d", "geo:31.510200,74.344100?q=31.510200,74.344100(Kalma%20Chowk%20%20A%20%26%20B)"), Navigate.links("com.google.android.apps.maps", p, "Kalma Chowk (A & B)"))
        assertEquals(1, Navigate.links("app.organicmaps", p, "x").size)
    }

    @Test fun `three unfinished starts hand the home screen back`() {
        HomeChoice.offer(c, true)
        repeat(2) { Guard.starting(c) }; assertTrue(HomeChoice.offered(c))
        Guard.fine(c); repeat(2) { Guard.starting(c) }; assertTrue(HomeChoice.offered(c))
        Guard.starting(c); assertFalse(HomeChoice.offered(c)); assertNotNull(Guard.message(c))
    }

    // ---------------------------------------------------------------- drives, fuel and service

    private fun trips(page: Int) = Robolectric.buildActivity(TripsActivity::class.java, Intent().putExtra(TripsActivity.PAGE, page)).setup().get()
    private fun tap(a: Activity, s: String) = all(a.findViewById(android.R.id.content)).filterIsInstance<TextView>().first { it.text.toString() == s }.performClick()
    private fun past(hoursAgo: Int, km: Double, rate: Double? = 19.2) = System.currentTimeMillis().let { now ->
        Past(Trip(km * 1000, km * 110, km * 30, now - hoursAgo * 3_600_000L - (km * 110_000).toLong(), now - hoursAgo * 3_600_000L), rate)
    }
    private fun fileDrives(vararg p: Past) { File(c.filesDir, "drives.csv").writeText(p.joinToString("") { it.encode() + "\n" }); History.reload() }

    @Test fun `every drives page, full and empty`() {
        for (p in 0..3) { val a = trips(p); shot(a, "trips-empty-$p"); check(a, "trips empty $p") }
        fileDrives(past(200, 31.4, null), past(50, 8.3), past(26, 12.9), past(3, 14.2))
        Store.put(c, "fuel.kmpl" to "13", "fuel.price" to "250", "service.oil.every" to "5000")
        Services.since(c, Service.OIL, 4680)
        drive()
        for (p in 0..3) { val a = trips(p); shot(a, "trips-$p"); check(a, "trips $p") }
        assertTrue("fuel cannot be typed while moving", all(trips(2).findViewById(android.R.id.content)).none { it is EditText })
        assertTrue("the service is on the home card", "Oil in 320 km" in said(home()))
        val s = trips(3); tap(s, "Service"); all(s.findViewById(android.R.id.content)).first { it is ViewGroup && it.isClickable }.performClick()
        shot(s, "trips-service"); check(s, "service")
        tap(s, "It was done today"); assertEquals("one tap is not enough", 4680, Services.due(c, Service.OIL).sinceKm)
        tap(s, "Tap again to confirm"); assertEquals(0, Services.due(c, Service.OIL).sinceKm)
        tap(s, "+ 1,000"); assertEquals(1000, Services.due(c, Service.OIL).sinceKm)
    }

    @Test @Config(qualifiers = "w640dp-h696dp-land-mdpi") fun `drives in split-screen`() {
        fileDrives(past(3, 14.2)); for (p in 0..3) { val a = trips(p); shot(a, "trips-split-$p"); check(a, "trips split $p") }
    }

    @Test fun `a finished drive is filed, and shown first after the next start`() {
        Settings.Global.putInt(c.contentResolver, Settings.Global.BOOT_COUNT, 9)
        Starter.setupFinished(c)
        for (i in 0..20) { SystemClock.sleep(1000); Drive.onLocationChanged(Location("gps").apply { speed = 20f; accuracy = 7f; time = 1_798_800_000_000 + i * 1000; elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() }) }
        Starter.slept(c)
        SystemClock.sleep(31 * 60_000)
        // GPS answers before anything else has noticed the key: this must not join the old drive.
        for (i in 0..2) { SystemClock.sleep(1000); Drive.onLocationChanged(Location("gps").apply { speed = 10f; accuracy = 7f; time = 1_798_802_000_000 + i * 1000; elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() }) }
        val last = History.last(c)!!
        assertEquals(400.0, last.trip.metres, 1.0); assertEquals(1_798_800_020_000, last.trip.end); assertEquals(20.0, Drive.trip.metres, 1.0)
        assertTrue("Last drive" in said(home())); shot(trips(0), "trips-after-start")
        History.reload(); assertEquals("it is on the disk", 400.0, History.last(c)!!.trip.metres, 1.0)
        for (i in 0..20) { SystemClock.sleep(1000); Drive.onLocationChanged(Location("gps").apply { speed = 20f; accuracy = 7f; elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() }) }
        assertTrue("This drive" in said(home()))
        assertEquals(840.0, History.metres(c), 2.0)
    }

    @Test fun `fuel is typed, checked, saved and exported`() {
        fun type(a: Activity, vararg v: String) = all(a.findViewById(android.R.id.content)).filterIsInstance<EditText>().forEachIndexed { i, e -> e.setText(v[i]) }
        val a = trips(2)
        tap(a, "Add a fill"); shot(a, "trips-fill"); check(a, "fill")
        type(a, "35", "250.5", ""); tap(a, "Save"); assertTrue("Check the odometer" in texts(a))
        type(a, "35", "250.5", "10000"); tap(a, "Save"); assertEquals(1, Fuel.fills(c).size)
        tap(a, "Add a fill"); type(a, "30", "260", "9000"); tap(a, "Save"); assertEquals("below the last one on a later day is refused only by date", 2, Fuel.fills(c).size)
        tap(a, "Delete"); tap(a, "Tap again to confirm"); assertEquals(1, Fuel.fills(c).size)
        Fuel.fills(c).forEach { Fuel.remove(c, it) }
        Fuel.add(c, Fill("2026-12-20", 35.0, 250.5, 10_000, true)); Fuel.add(c, Fill("2026-12-30", 30.0, 260.0, 10_420, true))
        assertEquals(260.0, Fuel.price(c)!!, 0.0)
        Fuel.reload(); assertEquals(14.0, Fuel.measured(c)!!.kmPerLitre, 0.01); assertEquals(260 / 14.0, Fuel.rate(c)!!, 0.01)
        val b = trips(2); shot(b, "trips-fuel-log"); check(b, "fuel log"); assertTrue("14.0" in texts(b))
        assertNotNull(Fuel.export(c))
    }
}
