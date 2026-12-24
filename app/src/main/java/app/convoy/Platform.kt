package app.convoy

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.PowerManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.firebase.crashlytics.FirebaseCrashlytics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest

/** Hands turn-by-turn navigation to Google Maps. */
object Nav {
    private const val MAPS = "com.google.android.apps.maps"

    /** Petrol pumps nearby, in Google Maps. Convoy doesn't look for them itself: that search isn't free. */
    fun petrolPumps(context: Context) {
        val search = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=petrol+pump"))
        try {
            context.startActivity(Intent(search).setPackage(MAPS))
        } catch (_: ActivityNotFoundException) {
            bestEffort { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/search/petrol+pump"))) }
        }
    }

    fun open(context: Context, lat: Double, lng: Double) {
        try {
            context.startActivity(directions(lat, lng))
        } catch (_: ActivityNotFoundException) {
            bestEffort { context.startActivity(onAnyMap(lat, lng)) }
        }
    }

    fun hasMaps(context: Context) = context.packageManager.getLaunchIntentForPackage(MAPS) != null

    /**
     * Google Maps' page for saving a map to use without a signal, with the box it offers around [area]. That page takes no
     * place of its own: it offers what Google Maps was showing. So [area] comes first, and [OfflineMapActivity] opens the page
     * once it's there.
     */
    fun offlineMap(context: Context, area: OfflineArea) = bestEffort {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(area.geo)).setPackage(MAPS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        context.startActivity(Intent(context, OfflineMapActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Not in Google's documentation, but Google Maps says it opens these. If it ever stops, it stays on the area. */
    fun offlinePage() = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/offline")).setPackage(MAPS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** For a notification, which can't try one and then the other. */
    fun intent(context: Context, lat: Double, lng: Double): Intent {
        return if (hasMaps(context)) directions(lat, lng) else onAnyMap(lat, lng)
    }

    private fun directions(lat: Double, lng: Double): Intent {
        // mode=l is Google Maps' two-wheeler mode, where there is one; elsewhere it gives driving directions.
        return Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$lat,$lng&mode=l")).setPackage(MAPS)
    }

    private fun onAnyMap(lat: Double, lng: Double) = Intent(Intent.ACTION_VIEW, Uri.parse("geo:$lat,$lng?q=$lat,$lng"))
}

/**
 * Place search via Photon (photon.komoot.io): free OpenStreetMap geocoding, no API key.
 * Fine for a handful of users; it's a shared public service, so don't hammer it.
 */
object PlaceSearch {
    /** Matches beyond this are dropped when there are closer ones: rides don't cross continents. */
    const val REACH_KM = 2_500.0

    /** Places matching [query], nearest to [near] first. Without [near], results are global. */
    suspend fun search(query: String, near: Fix?): List<Place> = withContext(Dispatchers.IO) {
        val url = buildString {
            append("https://photon.komoot.io/api/?limit=12&lang=en&q=")
            append(URLEncoder.encode(query, "UTF-8"))
            // Lower bias scale = proximity counts for more against how well-known a place is.
            if (near != null) append("&lat=${near.lat}&lon=${near.lng}&location_bias_scale=0.1")
        }
        withinReach(parse(httpGet(url)), near)
    }

    /** Drops matches on the far side of the world when there are matches within riding range. */
    fun withinReach(results: List<Place>, near: Fix?, max: Int = 8): List<Place> {
        if (near == null) return results.take(max)
        val close = results.filter { Geo.distanceM(near.lat, near.lng, it.lat, it.lng) <= REACH_KM * 1000 }
        return close.ifEmpty { results }.take(max)
    }

    /** A readable name for a dropped pin, or null if lookup fails. */
    suspend fun reverse(lat: Double, lng: Double): String? = withContext(Dispatchers.IO) {
        runCatching { parse(httpGet("https://photon.komoot.io/reverse?lang=en&lat=$lat&lon=$lng")) }
            .getOrNull()?.firstOrNull()?.label
    }

    /** The town a spot is in, or what's nearest to one: "Leh". Blank if there's no name. Throws without signal. */
    suspend fun town(lat: Double, lng: Double): String = withContext(Dispatchers.IO) {
        val here = "https://photon.komoot.io/reverse?lang=en&limit=1&lat=$lat&lon=$lng"
        val nearest = httpGet(here)
        // In the mountains hardly anything says which village it's in: then whatever has a name nearby, like Sarchu, a few tents.
        named(nearest, "city") ?: named(nearest, "district") ?: named(httpGet("$here&radius=8" + PLACES.joinToString("") { "&osm_tag=place:$it" }), "name") ?: named(nearest, "county").orEmpty()
    }

    private val PLACES = listOf("city", "town", "village", "hamlet", "suburb", "locality")

    /** What the first result says about [key]. */
    internal fun named(json: String, key: String): String? =
        JSONObject(json).getJSONArray("features").optJSONObject(0)?.optJSONObject("properties")?.optString(key)?.ifBlank { null }

    private fun parse(json: String): List<Place> {
        val features = JSONObject(json).getJSONArray("features")
        return (0 until features.length()).mapNotNull { i ->
            val f = features.getJSONObject(i)
            val coords = f.getJSONObject("geometry").getJSONArray("coordinates")
            val p = f.getJSONObject("properties")
            // Name, then neighbourhood (tells branches of a chain apart), then city and state.
            val label = listOf(
                p.optString("name").ifBlank { p.optString("street") },
                p.optString("district").ifBlank { p.optString("locality") },
                p.optString("city").ifBlank { p.optString("county") },
                p.optString("state"),
            ).filter { it.isNotBlank() }.distinct().joinToString(", ")
            if (label.isBlank()) null else Place(lat = coords.getDouble(1), lng = coords.getDouble(0), label = label)
        }
    }

    private fun httpGet(url: String) = Http.get(url)
}

/** Blocking HTTP (call it off the main thread). All throw on network errors and non-2xx answers. */
object Http {
    fun get(url: String, headers: Map<String, String> = emptyMap(), answerWithinMs: Int = 10_000): String =
        request(url, headers, answerWithinMs = answerWithinMs) { c -> c.inputStream.bufferedReader().use { it.readText() } }

    /** Sends [json] to [url] and returns the answer. */
    fun post(url: String, json: String, headers: Map<String, String> = emptyMap()): String =
        request(url, headers + ("Content-Type" to "application/json"), json) { c -> c.inputStream.bufferedReader().use { it.readText() } }

    /** Saves [url] to [to], reporting (bytes so far, total bytes or -1). Follows redirects (GitHub's downloads redirect). */
    fun download(url: String, to: File, onProgress: (done: Long, total: Long) -> Unit) = request(url, emptyMap()) { c ->
        val total = c.contentLengthLong
        c.inputStream.use { input ->
            to.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    done += n
                    onProgress(done, total)
                }
            }
        }
    }

    /** Where [url] redirects to, without going there. Null if it doesn't (a dead link too). */
    fun redirect(url: String): String? {
        val c = URI(url).toURL().openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        c.instanceFollowRedirects = false
        c.setRequestProperty("User-Agent", "Convoy-Android/${BuildConfig.VERSION_NAME}")
        try {
            return if (c.responseCode in 300..399) c.getHeaderField("Location") else null
        } finally {
            c.disconnect()
        }
    }

    private fun <T> request(
        url: String, headers: Map<String, String>, body: String? = null, answerWithinMs: Int = 10_000, read: (HttpURLConnection) -> T,
    ): T {
        val c = URI(url).toURL().openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = answerWithinMs
        c.setRequestProperty("User-Agent", "Convoy-Android/${BuildConfig.VERSION_NAME}")
        headers.forEach(c::setRequestProperty)
        try {
            if (body != null) {
                c.doOutput = true // makes it a POST
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
            return read(c)
        } finally {
            c.disconnect()
        }
    }
}

/** Permission and system-settings helpers. */
object Sys {
    fun hasFineLocation(context: Context) = ContextCompat.checkSelfPermission(
        context, Manifest.permission.ACCESS_FINE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED

    /** Precise or approximate: either is enough to show you on the map (a ride needs precise). */
    fun hasAnyLocation(context: Context) = hasFineLocation(context) || ContextCompat.checkSelfPermission(
        context, Manifest.permission.ACCESS_COARSE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED

    /** The phone's own Location switch (quick settings), separate from Convoy's permission. */
    fun locationOn(context: Context) =
        LocationManagerCompat.isLocationEnabled(context.getSystemService(LocationManager::class.java))

    fun openLocationSettings(context: Context) {
        bestEffort { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
    }

    /**
     * Where the phone is now: the phone's cached fix if it's recent, else a fresh one (a few seconds).
     * An old cached fix is only the last resort: it can be from hours ago, somewhere else entirely.
     * Null without permission.
     */
    @SuppressLint("MissingPermission") // checked first
    suspend fun currentLocation(context: Context): Location? {
        if (!hasAnyLocation(context)) return null
        val client = LocationServices.getFusedLocationProviderClient(context)
        val cached = runCatching { client.lastLocation.await() }.getOrNull()
        if (cached != null && System.currentTimeMillis() - cached.time < CACHED_FIX_MAX_AGE_MS) return cached
        return runCatching {
            client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, CancellationTokenSource().token).await()
        }.getOrNull() ?: cached
    }

    private const val CACHED_FIX_MAX_AGE_MS = 2 * 60_000L

    /**
     * SHA-1 of the certificate this build is signed with ("25B2E1…"), as Google's key restrictions
     * expect it. Read at runtime so a build signed on another computer identifies itself correctly.
     */
    fun signingSha1(context: Context): String? =
        signerSha1 { flags -> context.packageManager.getPackageInfo(context.packageName, flags) }

    /** The same for a downloaded APK: a mismatch means Android would refuse it as an update. */
    fun archiveSigningSha1(context: Context, apk: File): String? =
        signerSha1 { flags -> context.packageManager.getPackageArchiveInfo(apk.path, flags) }

    // Identifies ourselves to Google and catches a wrong download early; Android itself enforces the real check.
    @SuppressLint("PackageManagerGetSignatures")
    @Suppress("DEPRECATION") // GET_SIGNATURES is the only way before Android 9
    private fun signerSha1(packageInfo: (flags: Int) -> PackageInfo?): String? = runCatching {
        val certs = if (Build.VERSION.SDK_INT >= 28) {
            packageInfo(PackageManager.GET_SIGNING_CERTIFICATES)?.signingInfo?.apkContentsSigners
        } else {
            packageInfo(PackageManager.GET_SIGNATURES)?.signatures
        }
        val cert = certs?.firstOrNull() ?: return@runCatching null
        MessageDigest.getInstance("SHA-1").digest(cert.toByteArray()).joinToString("") { "%02X".format(it) }
    }.getOrNull()

    fun batteryUnrestricted(context: Context) =
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    @SuppressLint("BatteryLife") // sideloaded app whose whole job is to keep running during a ride
    fun requestBatteryUnrestricted(context: Context) {
        try {
            context.startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
            )
        } catch (_: ActivityNotFoundException) {
            bestEffort { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
    }

    fun openOverlaySettings(context: Context) {
        bestEffort {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
            )
        }
    }

    /** Where Android lets Convoy see whether music is playing (see [MediaAccess]): Convoy's own page if there is one. */
    fun openNotificationAccess(context: Context) {
        if (Build.VERSION.SDK_INT >= 30) {
            val listener = ComponentName(context, MediaAccess::class.java).flattenToString()
            try {
                context.startActivity(
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, listener)
                )
                return
            } catch (_: ActivityNotFoundException) {
                // The list of every such app, then.
            }
        }
        bestEffort { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
    }

    /**
     * Android's list of apps. Convoy's own page ([openAppSettings]) looks the same either way, but on Android 13
     * it only has the menu with "Allow restricted settings" when it's opened from this list.
     */
    fun openAppsList(context: Context) {
        try {
            context.startActivity(Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            openAppSettings(context)
        }
    }

    /** The app's system page, where phone-maker-specific battery/autostart settings live. */
    fun openAppSettings(context: Context) {
        bestEffort {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
            )
        }
    }
}

/**
 * Logging that also reaches Crashlytics, so crash reports from real rides come with the recent
 * history (alerts fired, ride started/ended). Filter logcat by tag "Convoy" to follow along.
 */
object Diag {
    private const val TAG = "Convoy"

    fun log(message: String) {
        Log.i(TAG, message)
        if (Ride.setupError == null) bestEffort { FirebaseCrashlytics.getInstance().log(message) }
    }

    fun error(message: String, e: Throwable) {
        Log.w(TAG, message, e)
        if (Ride.setupError == null) bestEffort { FirebaseCrashlytics.getInstance().recordException(e) }
    }
}

/** Runs [block] and ignores failure: for UI niceties like opening a settings screen that may not exist. */
inline fun bestEffort(block: () -> Unit) {
    try {
        block()
    } catch (_: Exception) {
    }
}
