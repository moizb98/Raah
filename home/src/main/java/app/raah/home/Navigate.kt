package app.raah.home

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.util.Locale

/** Hands a chosen place to the owner's own navigation app. Raah itself does not work out routes. */
object Navigate {
    enum class Result { SENT, OPENED_ONLY, FAILED }

    /** The ways to say "go there", best first. Google Maps starts guiding; other apps show the place first. */
    fun links(pkg: String, at: Spot, name: String): List<String> {
        val p = String.format(Locale.US, "%.6f,%.6f", at.latitude, at.longitude)
        // Brackets end the name in this kind of link, so they cannot be part of it.
        val label = Uri.encode(name.replace(Regex("[()]"), " ").trim())
        return listOfNotNull(if (pkg == "com.google.android.apps.maps") "google.navigation:q=$p&mode=d" else null, "geo:$p?q=$p($label)")
    }

    fun to(c: Context, app: AppEntry, at: Spot, name: String): Result {
        for (l in links(app.pkg, at, name)) {
            if (Apps.tryStart(c, Intent(Intent.ACTION_VIEW, Uri.parse(l)).setPackage(app.pkg))) return Result.SENT
        }
        return if (Apps.open(c, app)) Result.OPENED_ONLY else Result.FAILED
    }
}
