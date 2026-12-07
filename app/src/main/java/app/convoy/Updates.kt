package app.convoy

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** What one version added: the headlines of its release notes. */
data class VersionNotes(val version: String, val headlines: List<String>)

/**
 * A newer Convoy published on GitHub. [changes]: what's new in it and in every version skipped since the
 * installed one, newest first (updating from 0.9.0 to 0.11.0 also lists what 0.10.0 added).
 */
data class Release(val version: String, val changes: List<VersionNotes>, val apkUrl: String, val apkBytes: Long)

sealed interface UpdateState {
    /** Not checked yet. */
    data object Unknown : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    /** Usually just offline; checked again next time Convoy comes to the front. */
    data object CheckFailed : UpdateState
    data class Available(val release: Release) : UpdateState
    data class Downloading(val release: Release, val progress: Float) : UpdateState
    /** Downloaded and checked. [opened]: Android's installer was shown once already (the rider may have cancelled it). */
    data class Ready(val release: Release, val apk: File, val opened: Boolean = false) : UpdateState
    data class Failed(val release: Release, val message: String) : UpdateState
}

/**
 * Updates without sideloading by hand. Convoy looks for a newer release on GitHub, downloads its APK,
 * and hands it to Android's installer, which asks "Update?" (and the first time, asks to allow
 * installs from Convoy). Android only installs an update signed with the same key as the installed
 * app, so nobody else's build can replace it.
 */
object Updates {
    /** Recent releases, newest first, with their notes. The repo is public, so no token. */
    private const val RELEASES = "https://api.github.com/repos/Kshitiz1403/convoy/releases?per_page=30"
    private const val DIR = "updates"
    private const val RECHECK_MS = 60 * 60_000L
    private const val RETRY_MS = 60_000L
    private const val APK_TYPE = "application/vnd.android.package-archive"

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Unknown)
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var triedAt = 0L

    /**
     * Looks for a newer version when Convoy comes to the front: at most hourly once up to date, and at
     * most once a minute while offline. [force] (Settings) looks now.
     */
    fun check(context: Context, force: Boolean = false) {
        val wait = when (_state.value) {
            UpdateState.Unknown -> 0L
            UpdateState.CheckFailed -> RETRY_MS
            UpdateState.UpToDate -> RECHECK_MS
            else -> return // found, or already being fetched
        }
        val now = System.currentTimeMillis()
        if (!force && now - triedAt < wait) return
        triedAt = now
        _state.value = UpdateState.Checking
        val app = context.applicationContext
        scope.launch {
            _state.value = try {
                val list = JSONArray(Http.get(RELEASES, mapOf("Accept" to "application/vnd.github+json")))
                val newer = Releases.newerThan(list, BuildConfig.VERSION_NAME)
                if (newer != null) {
                    UpdateState.Available(newer)
                } else {
                    File(app.cacheDir, DIR).deleteRecursively() // an installed update's APK
                    UpdateState.UpToDate
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diag.log("Update check failed: $e")
                UpdateState.CheckFailed
            }
        }
    }

    /** The next step: download the new version (or retry), or open Android's installer once it's downloaded. */
    fun proceed(activity: Context) {
        when (val s = _state.value) {
            is UpdateState.Available -> download(activity, s.release)
            is UpdateState.Failed -> download(activity, s.release)
            is UpdateState.Ready -> install(activity, s)
            else -> Unit
        }
    }

    private fun download(context: Context, release: Release) {
        val app = context.applicationContext
        _state.value = UpdateState.Downloading(release, 0f)
        scope.launch {
            _state.value = try {
                UpdateState.Ready(release, fetch(app, release))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diag.error("Update download failed", e)
                UpdateState.Failed(
                    release,
                    if (e is UpdateProblem) e.message!! else "Convoy ${release.version} didn't finish downloading. Check your connection.",
                )
            }
        }
    }

    private fun fetch(context: Context, release: Release): File {
        val dir = File(context.cacheDir, DIR).apply { deleteRecursively(); mkdirs() }
        val apk = File(dir, "Convoy-${release.version}.apk")
        var shown = 0
        Http.download(release.apkUrl, apk) { done, total ->
            val size = if (total > 0) total else release.apkBytes
            val percent = if (size > 0) (done * 100 / size).toInt().coerceIn(0, 100) else 0
            if (percent != shown) {
                shown = percent
                _state.value = UpdateState.Downloading(release, percent / 100f)
            }
        }
        verify(context, release, apk)
        return apk
    }

    /** Catches a broken or wrong download here, with a clear message, rather than as Android's "App not installed". */
    private fun verify(context: Context, release: Release, apk: File) {
        if (release.apkBytes > 0 && apk.length() != release.apkBytes) {
            throw UpdateProblem("Convoy ${release.version} didn't finish downloading. Check your connection.")
        }
        val info = context.packageManager.getPackageArchiveInfo(apk.path, 0)
            ?: throw UpdateProblem("The download of Convoy ${release.version} was damaged.")
        if (info.packageName != context.packageName) throw UpdateProblem("The file on GitHub isn't Convoy.")
        if (PackageInfoCompat.getLongVersionCode(info) <= BuildConfig.VERSION_CODE) {
            throw UpdateProblem("Convoy ${release.version} on GitHub isn't newer than this one.")
        }
        val mine = Sys.signingSha1(context)
        val theirs = Sys.archiveSigningSha1(context, apk)
        if (mine != null && theirs != null && mine != theirs) {
            throw UpdateProblem(
                "Convoy ${release.version} is signed with a different key, so Android won't install it over this one. " +
                    "Uninstall Convoy and install it from GitHub.",
            )
        }
    }

    private fun install(activity: Context, ready: UpdateState.Ready) {
        if (!ready.apk.exists()) return download(activity, ready.release) // Android cleared the cache
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", ready.apk)
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, APK_TYPE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            activity.startActivity(intent)
            _state.value = ready.copy(opened = true)
        } catch (_: ActivityNotFoundException) {
            _state.value = UpdateState.Failed(ready.release, "This phone has no app installer.")
        }
    }

    private class UpdateProblem(message: String) : IOException(message)
}

/** Reads GitHub's list of releases. */
object Releases {
    /**
     * The newest release (with an APK) that's newer than [current], carrying what's new in it and in every
     * version between, newest first. Null if there's nothing newer. Drafts and pre-releases never count.
     */
    fun newerThan(list: JSONArray, current: String): Release? {
        val newer = (0 until list.length()).map { list.getJSONObject(it) }
            .filter { !it.optBoolean("draft") && !it.optBoolean("prerelease") }
            .mapNotNull { r -> r.optString("tag_name").removePrefix("v").takeIf { Version.isNewer(it, current) }?.let { it to r } }
            .sortedWith { a, b -> Version.compare(b.first, a.first) }
        val (version, release) = newer.firstOrNull { apkOf(it.second) != null } ?: return null
        val apk = apkOf(release)!!
        return Release(
            version = version,
            // A version newer than the one offered (no APK yet) isn't what's being installed: leave it out.
            changes = newer.filterNot { Version.isNewer(it.first, version) }
                .map { (v, r) -> VersionNotes(v, notes(r.optString("body"))) }
                .filter { it.headlines.isNotEmpty() },
            apkUrl = apk.getString("browser_download_url"),
            apkBytes = apk.optLong("size"),
        )
    }

    private fun apkOf(release: JSONObject): JSONObject? {
        val assets = release.optJSONArray("assets") ?: return null
        return (0 until assets.length()).map { assets.getJSONObject(it) }
            .firstOrNull { it.optString("name").endsWith(".apk", ignoreCase = true) }
    }

    /** The headline of each point under "What's new" in the release notes ("Better names for dropped pins"). */
    fun notes(body: String): List<String> {
        val lines = body.lines().map { it.trim() }
        val start = lines.indexOfFirst { it.startsWith("#") && WHATS_NEW.containsMatchIn(it) }
        if (start < 0) return emptyList()
        return lines.drop(start + 1)
            .takeWhile { !it.startsWith("#") }
            .filter { it.startsWith("- ") || it.startsWith("* ") }
            .map { headline(it.drop(2)) }
            .filter { it.isNotEmpty() }
    }

    /** "**Better names.** Long-press the map…" → "Better names": the bold lead, else the whole point. */
    private fun headline(point: String): String {
        val lead = BOLD_LEAD.find(point)?.groupValues?.get(1) ?: point
        return lead.replace("*", "").replace("`", "").trim().removeSuffix(".")
    }

    private val WHATS_NEW = Regex("what.s new", RegexOption.IGNORE_CASE)
    private val BOLD_LEAD = Regex("""^\*\*(.+?)\*\*""")
}

object Version {
    /** Whether [candidate] ("0.10.0", "v1.2") is later than [current]. A version that isn't plain numbers never is. */
    fun isNewer(candidate: String, current: String): Boolean {
        if (numbers(candidate) == null || numbers(current) == null) return false
        return compare(candidate, current) > 0
    }

    /** Orders plain-number versions ("0.9.0" < "0.10.0"); one that isn't plain numbers sorts first. */
    fun compare(a: String, b: String): Int {
        val x = numbers(a) ?: return if (numbers(b) == null) 0 else -1
        val y = numbers(b) ?: return 1
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }

    private fun numbers(v: String): List<Int>? = v.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: return null }
}
