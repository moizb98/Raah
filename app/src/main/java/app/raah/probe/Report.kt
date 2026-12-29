package app.raah.probe

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Question(val id: String, val text: String, val options: List<String>)

object Questions {
    private val YN = listOf("Yes", "No", "Not sure")
    val coldBoot = Question("boot.screen", "When you turned the key on, what did you see?", listOf("Start-up logo", "Screen came straight back", "Not sure"))
    val chime = Question("boot.chime", "Did you hear the start-up chime?", YN)
    val access = Question("music.access", "Did a permission screen with \"Raah Test\" in its list open?", YN)
    val controls = Question("music.controls", "Did the play, next and previous buttons on this screen control your music?", listOf("Yes", "Some did", "No", "Not sure"))
    val bgHome = Question("bg.home", "After you left the music app, did the music keep playing?", listOf("Yes", "Stopped at once", "Stopped later", "Not sure"))
    val bgSplit = Question("bg.split", "With split-screen, did music keep playing?", listOf("Yes", "No", "No split-screen", "Not tested"))
    val bgPip = Question("bg.pip", "With the small floating window, did music keep playing?", listOf("Yes", "No", "No window appeared", "Not tested"))
    val camera = Question("home.camera", "With Raah Test as home, did the reverse camera still appear?", listOf("Yes", "No", "No camera", "Not tested"))
    val soundA = Question("sound.a", "Sound A: what did the music do?", listOf("Kept playing", "Went quieter", "Stopped", "I heard no sound"))
    val soundB = Question("sound.b", "Sound B: what did the music do?", listOf("Kept playing", "Went quieter", "Stopped", "I heard no sound"))
    val soundC = Question("sound.c", "Sound C: what did the music do?", listOf("Kept playing", "Went quieter", "Stopped", "I heard no sound"))
    val smooth = Question("speed.look", "Did the car animation look smooth?", listOf("Yes", "A little jerky", "Very jerky"))
    val lights = Question("light.dim", "Did the screen dim when the headlights came on?", YN)

    val all = listOf(coldBoot, chime, access, controls, bgHome, bgSplit, bgPip, camera, soundA, soundB, soundC, smooth, lights)
}

/** The sections are the same text on the test screen and in the report, so the two can never disagree. */
object Report {
    fun speed(c: Context) = "Animation: ${Store.get(c, "speed.result") ?: "Not tested yet"}\nMemory used by Raah Test: ${DeviceProbe.memoryUsed()}"

    fun background(c: Context) = Apps.windowSupport(c) +
        "\nLast time you left the music app: " + (Store.get(c, "bg.result") ?: "Not tested yet") +
        "\nSplit-screen seen: " + (Store.get(c, "bg.splitSeen") ?: "No") +
        "\nSmall floating window seen: " + (Store.get(c, "bg.pipSeen") ?: "No")

    fun build(c: Context): String {
        val answers = Questions.all.joinToString("\n") { "${it.text}\n   > ${Store.get(c, "q.${it.id}") ?: "Not answered"}" }
        return listOf(
            "RAAH TEST REPORT\n${Store.now()}   app version ${BuildConfig.VERSION_NAME}",
            "MY ANSWERS\n$answers",
            "1. DEVICE\n" + DeviceProbe.describe(c),
            "2. HOME APP\n" + HomeProbe.describe(c),
            "3. START-UP\n" + StartupService.describe(c),
            "4. MUSIC\n" + MusicProbe.describe(c) + "\nMusic details seen during testing:\n" + MusicProbe.remembered(c),
            "5. MUSIC IN THE BACKGROUND\n" + background(c),
            "6. GPS\n" + GpsProbe.describe(c),
            "7. SOUND\n" + SoundProbe.describe(c),
            "8. SPEED\n" + speed(c),
            "9. APP OPENING\n" + Apps.describe(c),
            "10. LIGHT SIGNAL\n" + LightProbe.describe(c),
            "ALL APPS\n" + Apps.fullList(c),
            "EVENT LOG (newest 150)\n" + Store.events(c).takeLast(150).joinToString("\n") { it.pretty() },
        ).joinToString("\n\n") + "\n\nEND OF REPORT\n"
    }

    fun fileName() = "raah-test-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".txt"

    /** Saves to the unit's Download folder. Returns where the file is, in plain words. Throws if it cannot. */
    fun save(c: Context, text: String): String {
        val name = fileName()
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Raah")
            }
            val uri = c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: error("no Download folder")
            (c.contentResolver.openOutputStream(uri) ?: error("cannot write")).use { it.write(text.toByteArray()) }
            return "Download / Raah / $name"
        }
        val dir = c.getExternalFilesDir(null) ?: error("no storage")
        File(dir, name).writeText(text)
        return "$dir/$name"
    }
}
