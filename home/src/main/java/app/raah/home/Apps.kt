package app.raah.home

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable

data class AppEntry(val label: String, val pkg: String, val activity: String) {
    val id get() = "$pkg/$activity"
}

object Apps {
    const val MUSIC = "music"
    const val HEADUNIT = "headunit"
    /** The app behind Directions. Open Headunit is not it: Android Auto takes over the whole screen by itself. */
    const val NAVIGATION = "navigation"
    const val SHORTCUTS = 5

    @Volatile private var cache: List<AppEntry> = emptyList()

    fun refresh(c: Context): List<AppEntry> {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        cache = c.packageManager.queryIntentActivities(i, 0)
            .filter { it.activityInfo.packageName != c.packageName }
            .map { AppEntry(it.loadLabel(c.packageManager).toString(), it.activityInfo.packageName, it.activityInfo.name) }
            .distinctBy { it.id }
            .sortedBy { it.label.lowercase() }
        return cache
    }

    /** Looks for new or removed apps without holding up the screen. [changed] runs on the main thread, and only when needed. */
    fun look(c: Context, changed: () -> Unit) {
        val app = c.applicationContext
        val before = cache
        Thread {
            try { if (refresh(app) != before) android.os.Handler(android.os.Looper.getMainLooper()).post(changed) } catch (_: Exception) { }
        }.start()
    }

    fun list() = cache
    fun all(c: Context) = cache.ifEmpty { refresh(c) }

    fun icon(c: Context, a: AppEntry): Drawable = try {
        c.packageManager.getActivityIcon(ComponentName(a.pkg, a.activity))
    } catch (_: Exception) {
        c.packageManager.defaultActivityIcon
    }

    /** Apps the test report found on this unit. Used until the owner chooses others. */
    private val KNOWN = mapOf(
        MUSIC to listOf("com.autochips.bluetooth"),
        HEADUNIT to listOf("com.andrerinas.headunitrevived"),
        NAVIGATION to listOf("com.google.android.apps.maps"),
    )

    fun role(c: Context, role: String): AppEntry? {
        val saved = Store.get(c, "app.$role")
        val list = all(c)
        if (saved != null) return list.find { it.id == saved }
        val found = list.filter { it.pkg in KNOWN.getValue(role) }
        // The Bluetooth package has two icons: the phone screen and "BT Music".
        return found.find { it.label.contains("music", ignoreCase = true) } ?: found.firstOrNull()
    }

    /** The large buttons at the bottom of the home screen. */
    fun shortcuts(c: Context): List<AppEntry> {
        val list = all(c)
        Store.get(c, "shortcuts")?.let { s -> return s.split("\n").mapNotNull { id -> list.find { it.id == id } }.take(SHORTCUTS) }
        val usual = listOf("com.hcn.autoradio", "com.hcn.autosetting", "com.android.settings").mapNotNull { p -> list.find { it.pkg == p } }
        return (listOfNotNull(role(c, MUSIC), role(c, HEADUNIT)) + usual).distinct().take(SHORTCUTS)
    }

    fun tryStart(c: Context, i: Intent): Boolean = try {
        c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: Exception) {
        false
    }

    fun open(c: Context, a: AppEntry): Boolean = tryStart(
        c,
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(ComponentName(a.pkg, a.activity))
            .addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
    )

    fun autoStart(c: Context) {
        val r = Store.autoStart(c)
        if (r == MUSIC || r == HEADUNIT) role(c, r)?.let { open(c, it) }
    }
}
