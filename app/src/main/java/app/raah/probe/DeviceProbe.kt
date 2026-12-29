package app.raah.probe

import android.app.ActivityManager
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Debug
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Display
import kotlin.math.roundToInt

/** Test 1: what the unit really is. */
object DeviceProbe {
    private fun gb(b: Long) = f1(b / 1e9) + " GB"

    @Suppress("DEPRECATION")
    fun display(c: Context): Display = c.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)

    @Suppress("DEPRECATION")
    private fun refresh(c: Context) = display(c).refreshRate

    /** Cheap units sometimes claim a newer Android than they run, so look for a class that arrived in Android 11. */
    private fun versionLooksReal(): String {
        val has30 = try {
            Class.forName("android.view.WindowInsetsController")
            true
        } catch (_: ClassNotFoundException) {
            false
        }
        return when {
            has30 && Build.VERSION.SDK_INT >= 30 -> "Yes, Android 11 parts are present"
            !has30 && Build.VERSION.SDK_INT < 30 -> "Yes"
            else -> "NO, the claimed version and the real parts do not match"
        }
    }

    @Suppress("DEPRECATION")
    fun describe(c: Context): String {
        val mem = ActivityManager.MemoryInfo()
        val am = c.getSystemService(ActivityManager::class.java)
        am.getMemoryInfo(mem)
        val disk = StatFs(Environment.getDataDirectory().path)
        val real = DisplayMetrics().also { display(c).getRealMetrics(it) }
        val usable = c.resources.displayMetrics
        return listOf(
            "Model: ${Build.MANUFACTURER} ${Build.MODEL} (device ${Build.DEVICE}, board ${Build.BOARD}, chip ${Build.HARDWARE})",
            "Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), security patch ${Build.VERSION.SECURITY_PATCH}",
            "Version looks genuine: ${versionLooksReal()}",
            "Firmware: ${Build.DISPLAY}",
            "Screen: ${real.widthPixels} x ${real.heightPixels} pixels, density ${real.densityDpi} dpi, " +
                "${(real.widthPixels / real.density).roundToInt()} x ${(real.heightPixels / real.density).roundToInt()} dp, ${f1(refresh(c).toDouble())} Hz",
            "Space for apps: ${usable.widthPixels} x ${usable.heightPixels} pixels, text scale ${c.resources.configuration.fontScale}",
            "RAM: ${gb(mem.totalMem)} total, ${gb(mem.availMem)} free, marked as low-memory device: ${if (am.isLowRamDevice) "Yes" else "No"}",
            "Storage: ${gb(disk.totalBytes)} total, ${gb(disk.availableBytes)} free",
            "Processor: ${if (Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()) "64-bit" else "32-bit"} system, this app runs as " +
                "${if (Process.is64Bit()) "64-bit" else "32-bit"}, ${Runtime.getRuntime().availableProcessors()} cores, ${Build.SUPPORTED_ABIS.joinToString()}",
        ).joinToString("\n")
    }

    fun memoryUsed(): String {
        val m = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
        return "${m.totalPss / 1024} MB"
    }
}

/** Test 10: does anything on the unit change when the headlights are switched on? */
object LightProbe : SensorEventListener {
    private var lux: Float? = null

    private fun sensor(c: Context) = c.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_LIGHT)

    fun listen(c: Context) {
        sensor(c)?.let { c.getSystemService(SensorManager::class.java).registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
    }

    fun unlisten(c: Context) {
        c.getSystemService(SensorManager::class.java)?.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        lux = event.values.firstOrNull()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    fun mode(c: Context): String = when (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) {
        Configuration.UI_MODE_NIGHT_YES -> "night"
        Configuration.UI_MODE_NIGHT_NO -> "day"
        else -> "not set"
    }

    private fun setting(c: Context) = when (c.getSystemService(UiModeManager::class.java)?.nightMode) {
        UiModeManager.MODE_NIGHT_YES -> "always night"
        UiModeManager.MODE_NIGHT_NO -> "always day"
        UiModeManager.MODE_NIGHT_AUTO -> "automatic"
        UiModeManager.MODE_NIGHT_CUSTOM -> "by schedule"
        else -> "Not available"
    }

    fun brightness(c: Context): String = try {
        Settings.System.getInt(c.contentResolver, Settings.System.SCREEN_BRIGHTNESS).toString()
    } catch (_: Exception) {
        "Not available"
    }

    /** The values that a headlight signal might change. */
    fun signal(c: Context) = "mode ${mode(c)}, setting ${setting(c)}, brightness ${brightness(c)}"

    fun describe(c: Context): String = listOf(
        "Android mode now: ${mode(c)} (setting: ${setting(c)})",
        "Screen brightness setting now: ${brightness(c)}",
        "Light sensor: " + if (sensor(c) == null) "Not available" else (lux?.let { "${it.roundToInt()} lux" } ?: "present, no reading yet"),
        "Headlight test: " + (Store.get(c, "light.result") ?: "Not tested yet"),
    ).joinToString("\n")
}
