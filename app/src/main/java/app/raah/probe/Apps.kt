package app.raah.probe

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.content.pm.PackageManager
import android.os.Build

data class AppEntry(val label: String, val pkg: String, val activity: String, val flags: Int = 0) {
    fun intent(): Intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        .setComponent(ComponentName(pkg, activity))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)

    /** Value of ActivityInfo.FLAG_SUPPORTS_PICTURE_IN_PICTURE, which Android does not publish by name. */
    val supportsPip get() = flags and 0x400000 != 0
}

/** Test 9: list the apps that can be opened, and remember which one is which. */
object Apps {
    const val MUSIC = "music"
    const val HEADUNIT = "headunit"

    @Volatile private var cache: List<AppEntry> = emptyList()

    fun refresh(c: Context): List<AppEntry> {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        cache = c.packageManager.queryIntentActivities(i, 0)
            .filter { it.activityInfo.packageName != c.packageName }
            .map { AppEntry(it.loadLabel(c.packageManager).toString(), it.activityInfo.packageName, it.activityInfo.name, it.activityInfo.flags) }
            .sortedBy { it.label.lowercase() }
        return cache
    }

    fun all(c: Context) = cache.ifEmpty { refresh(c) }

    fun choose(c: Context, role: String, app: AppEntry) {
        Store.put(c, "app.$role", "${app.pkg}/${app.activity}")
        Store.log(c, "APPS", "$role app chosen: ${app.label} (${app.pkg})")
    }

    fun chosen(c: Context, role: String): AppEntry? {
        val saved = Store.get(c, "app.$role") ?: return null
        return all(c).find { "${it.pkg}/${it.activity}" == saved }
    }

    fun labelOf(c: Context, pkg: String): String = try {
        val pm = c.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        pkg
    }

    fun describe(c: Context): String {
        fun line(title: String, role: String): String {
            val a = chosen(c, role) ?: return "$title: not chosen yet"
            return "$title: ${a.label} (${a.pkg}). Opened by Raah: ${Store.get(c, "open.$role") ?: "not tested yet"}"
        }
        return listOf(
            "Apps that can be opened: ${all(c).size}",
            line("Bluetooth music app", MUSIC),
            line("Open Headunit", HEADUNIT),
        ).joinToString("\n")
    }

    fun fullList(c: Context) = all(c).joinToString("\n") { "- ${it.label} (${it.pkg})" }

    /** Test 5 support: what the unit says about showing two apps at once. */
    fun windowSupport(c: Context): String {
        fun flag(name: String): String {
            val id = Resources.getSystem().getIdentifier(name, "bool", "android")
            return if (id == 0) "Not available" else if (Resources.getSystem().getBoolean(id)) "Yes" else "No"
        }
        val pm = c.packageManager
        val musicPip = chosen(c, MUSIC)?.let { if (it.supportsPip) "Yes" else "No" } ?: "choose the app first"
        return listOf(
            "Unit says it supports several windows: " + flag("config_supportsMultiWindow"),
            "Unit says it supports split-screen: " + flag("config_supportsSplitScreenMultiWindow"),
            "Unit says it supports picture-in-picture: " +
                if (pm.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) "Yes" else "No",
            "Unit says it supports free windows: " +
                if (Build.VERSION.SDK_INT >= 24 && pm.hasSystemFeature(PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT)) "Yes" else "No",
            "Music app itself supports picture-in-picture: $musicPip",
        ).joinToString("\n")
    }
}
