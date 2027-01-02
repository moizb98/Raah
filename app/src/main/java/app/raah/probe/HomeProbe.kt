package app.raah.probe

import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/** Test 2: can Raah be the home app, and does the choice survive a restart? */
object HomeProbe {
    private fun alias(c: Context) = ComponentName(c.packageName, "app.raah.probe.HomeAlias")
    private fun homeIntent() = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)

    fun offered(c: Context) =
        c.packageManager.getComponentEnabledSetting(alias(c)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    fun setOffered(c: Context, on: Boolean) {
        // Record the last known answer before the choice is taken away on purpose.
        if (on) Guard.reset(c) else Store.put(c, "home.chosenAtBoot", null)
        c.packageManager.setComponentEnabledSetting(
            alias(c),
            if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
        Store.log(c, "HOME", if (on) "Raah Test offered as a home app" else "Raah Test removed as a home app")
    }

    /** Package of the default home app, or null when Android would ask each time. */
    fun currentDefault(c: Context): String? {
        val r = c.packageManager.resolveActivity(homeIntent(), PackageManager.MATCH_DEFAULT_ONLY)
        return r?.activityInfo?.packageName?.takeIf { it != "android" }
    }

    fun isDefault(c: Context) = currentDefault(c) == c.packageName

    /** The unit's own home screens. Settings registers an emergency fallback home, which is not useful here. */
    fun otherHomes(c: Context): List<AppEntry> =
        c.packageManager.queryIntentActivities(homeIntent(), 0)
            .filter { it.activityInfo.packageName != c.packageName && !it.activityInfo.name.contains("FallbackHome") }
            .map { AppEntry(it.loadLabel(c.packageManager).toString(), it.activityInfo.packageName, it.activityInfo.name, it.activityInfo.flags) }

    fun roleIntent(c: Context): Intent? {
        if (Build.VERSION.SDK_INT < 29) return null
        val rm = c.getSystemService(RoleManager::class.java) ?: return null
        if (!rm.isRoleAvailable(RoleManager.ROLE_HOME) || rm.isRoleHeld(RoleManager.ROLE_HOME)) return null
        return rm.createRequestRoleIntent(RoleManager.ROLE_HOME)
    }

    /** Called at boot and while the screen is open. Notes when the choice was made, then compares after a restart. */
    fun check(c: Context) {
        val boot = Store.bootCount(c)
        if (boot < 0 || !offered(c)) return
        val chosenAt = Store.get(c, "home.chosenAtBoot")?.toIntOrNull()
        val isDefault = isDefault(c)
        if (chosenAt == null) {
            if (isDefault) {
                Store.put(c, "home.chosenAtBoot", boot.toString())
                Store.put(c, "home.canBeDefault", "Yes")
                Store.log(c, "HOME", "Raah Test is now the default home app")
            }
        } else if (boot > chosenAt && Store.get(c, "home.lastCheckedBoot") != boot.toString()) {
            Store.put(c, "home.lastCheckedBoot", boot.toString())
            val answer = if (isDefault) "Yes" else "No, the unit went back to ${currentDefault(c) ?: "asking each time"}"
            Store.put(c, "home.survived", answer)
            Store.log(c, "HOME", "Still the home app after restart: $answer")
        }
    }

    fun describe(c: Context): String {
        val cur = currentDefault(c)
        val name = when (cur) {
            null -> "None chosen (Android asks)"
            c.packageName -> "Raah Test"
            else -> cur
        }
        return listOf(
            "Home app now: $name",
            "Raah Test offered as home app: " + if (offered(c)) "Yes" else "No",
            "Could be set as default: " + (Store.get(c, "home.canBeDefault") ?: "Not tested yet"),
            "Choice survived a restart: " + (Store.get(c, "home.survived") ?: "Not tested yet"),
            "Unit started Raah Test as home by itself: " + (Store.get(c, "home.startedByUnit") ?: "Not seen yet"),
            "Unit's own home screens: " + otherHomes(c).joinToString { "${it.label} (${it.pkg})" }.ifEmpty { "None found" },
            "Safety switch: " + (Store.get(c, "guard.message")?.let { "USED. $it" } ?: "ready, not needed so far"),
        ).joinToString("\n")
    }
}
