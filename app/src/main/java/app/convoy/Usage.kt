package app.convoy

import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.util.TreeMap
import kotlin.math.roundToInt

/**
 * What gets counted: how often, never where, what was typed, or who with.
 * [key] is what the server and tools/usage.js know it by, so an existing one mustn't change.
 */
enum class Use(val key: String) {
    /** Convoy came to the front; during a ride also when coming back from Google Maps. */
    OPENED("opens"),
    RIDE("rides"), RIDE_MINUTES("rideMin"), RIDE_KM("rideKm"),
    HALT("halts"), SOS("sos"), CALL("calls"),

    PLACE_SET("placesSet"), NAVIGATE("navigate"), PAST_RIDE("pastRides"), FUEL("fuel"), ODOMETER("odometer"),
    INTERCOM_HALT("intercomHalts"),
    /** Phoned a friend from Convoy. (Road calls are [CALL].) */
    PHONE("phoneCalls"),
    /** Shared a year in rides as a picture. */
    YEAR("yearShared"),
    /** Marked something as done for the bike. */
    CARE("bikeCare"),
    /** Said something with hold to talk. */
    TALK("talks"),
    /** Made a link for family to follow a ride. */
    FAMILY_LINK("familyLinks"),
    /** Opened another of their groups. */
    GROUP_SWITCH("groupSwitches"),
    /** Rides begun with one of the beta switches on. */
    RIDE_CRASH_ON("ridesCrashOn"), RIDE_INTERCOM_ON("ridesIntercomOn"), RIDE_SAVER_ON("ridesSaverOn"),

    /** What counts towards the daily limits on the Google key, which everyone shares. */
    GOOGLE_SEARCH("gSearch"), GOOGLE_PLACE("gPlace"), GOOGLE_PIN("gPin"), GOOGLE_TIME("gTime"),
}

/** The counts of each day, until the server has them. Pure logic, unit-tested. */
class UsageBook(json: String? = null) {
    private class Day(val counts: MutableMap<String, Long> = mutableMapOf(), var sent: Boolean = false)

    private val days = TreeMap<String, Day>()

    init {
        bestEffort { // a file that can't be read isn't worth more than starting again
            val all = JSONObject(json ?: "{}")
            for (day in all.keys()) {
                val d = all.getJSONObject(day)
                val counts = d.getJSONObject("counts")
                days[day] = Day(counts.keys().asSequence().associateWithTo(mutableMapOf()) { counts.getLong(it) }, d.getBoolean("sent"))
            }
        }
    }

    fun add(day: String, use: Use, n: Long) {
        val d = days.getOrPut(day) { Day() }
        d.counts[use.key] = (d.counts[use.key] ?: 0) + n
        d.sent = false
        while (days.size > MAX_DAYS) days.pollFirstEntry()
    }

    /** What the server doesn't have yet, oldest first: each day's whole total, so sending one twice does no harm. */
    fun waiting(): Map<String, Map<String, Long>> = days.filterValues { !it.sent }.mapValues { it.value.counts.toMap() }

    /** The server has [day] as it was in [counts]. If there's been more since, it goes again. */
    fun sent(day: String, counts: Map<String, Long>) {
        days[day]?.let { if (it.counts == counts) it.sent = true }
        // The last few stay: today isn't over, and a clock can go back.
        for (old in days.keys.toList().dropLast(KEEP_DAYS)) if (days[old]?.sent == true) days.remove(old)
    }

    fun toJson(): String = JSONObject().apply {
        for ((day, d) in days) put(day, JSONObject().put("counts", JSONObject(d.counts as Map<*, *>)).put("sent", d.sent))
    }.toString()

    companion object {
        const val KEEP_DAYS = 3
        /** Never sent for this long: the oldest go. */
        const val MAX_DAYS = 365
    }
}

/** Who the counts belong to: the phone's own Convoy ID. Names aren't unique, so [name] is only a label. */
data class UsageBy(val uid: String, val name: String, val version: String)

interface UsageServer {
    /** Replaces that day's counts. Comes back once the server has them; throws if it refuses. */
    suspend fun save(day: String, by: UsageBy, counts: Map<String, Long>)
}

/** usage/{day}/{uid}: {name, version, at, counts}. Each phone can write its own; no phone can read any (see database.rules.json). */
object FirebaseUsage : UsageServer {
    override suspend fun save(day: String, by: UsageBy, counts: Map<String, Long>) {
        FirebaseDatabase.getInstance().getReference("usage/$day/${by.uid}").setValue(
            mapOf("name" to by.name.take(40), "version" to by.version, "at" to ServerValue.TIMESTAMP, "counts" to counts)
        ).await()
    }
}

/**
 * Keeps the counts in [file] and gets them to the [server]. Everything happens one thing at a time on its own
 * [dispatcher], away from the ride; whatever goes wrong in here stays in here.
 */
class UsageTracker(
    private val file: File,
    private val server: UsageServer,
    private val by: () -> UsageBy?,
    dispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
    private val today: () -> String = { LocalDate.now().toString() },
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher + CoroutineExceptionHandler { _, e -> Diag.log("usage: $e") })
    private val book by lazy { UsageBook(runCatching { file.readText() }.getOrNull()) }

    fun count(use: Use, n: Long) {
        if (n <= 0) return
        scope.launch {
            book.add(today(), use, n)
            keep()
        }
    }

    /** Once each time [open] turns true. */
    fun countOpens(open: Flow<Boolean>) {
        scope.launch { open.distinctUntilChanged().collect { if (it) count(Use.OPENED, 1) } }
    }

    private fun keep() = bestEffort { file.replace(book.toJson()) }

    /** Sends what's waiting whenever [free], and tries again until it's there. Stops at once when it isn't free any more. */
    fun sendWhen(free: Flow<Boolean>) {
        scope.launch {
            free.distinctUntilChanged().collectLatest { if (it) keepSending() }
        }
    }

    fun stop() = scope.cancel()

    private suspend fun keepSending() {
        delay(SETTLE_MS) // opening Convoy, or ending a ride, comes first
        var failed = 0
        while (true) {
            val done = sendWaiting()
            failed = if (done) 0 else failed + 1
            delay(if (done) AGAIN_MS else RETRY_MS[(failed - 1).coerceAtMost(RETRY_MS.lastIndex)])
        }
    }

    /** True if the server now has everything. */
    private suspend fun sendWaiting(): Boolean {
        val me = by() ?: return false
        var done = true
        for ((day, counts) in book.waiting()) {
            try {
                withTimeout(ANSWER_MS) { server.save(day, me, counts) }
                book.sent(day, counts)
                keep()
            } catch (_: TimeoutCancellationException) {
                Diag.log("usage: no answer, trying again later")
                return false // the others wouldn't get through either
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diag.log("usage: not accepted, trying again later (${e.message})")
                done = false // one bad day mustn't hold up the rest
            }
        }
        return done
    }

    companion object {
        const val SETTLE_MS = 15_000L
        const val ANSWER_MS = 20_000L
        /** With Convoy left open, what's new goes this often. */
        const val AGAIN_MS = 10 * 60_000L
        val RETRY_MS = longArrayOf(30_000, 2 * 60_000, 10 * 60_000)
    }
}

/**
 * Counts what each rider uses, in the background: for whoever runs this group's Firebase project, not for the app.
 * Nothing in Convoy waits for it or depends on it. Nothing is sent during a ride. See tools/usage.js for the result.
 */
object Usage {
    @Volatile private var tracker: UsageTracker? = null

    fun init(filesDir: File) = bestEffort {
        val t = UsageTracker(
            File(filesDir, "usage.json"), FirebaseUsage,
            by = { Ride.uid.value?.let { UsageBy(it, Ride.prefs.name, BuildConfig.VERSION_NAME) } },
        )
        tracker = t
        t.countOpens(AppVisibility.foreground)
        t.sendWhen(
            combine(AppVisibility.foreground, Ride.rideActive, Ride.connected, Ride.uid) { open, riding, online, uid ->
                open && !riding && online && uid != null
            }
        )
    }

    /** Returns at once, and never throws. */
    fun count(use: Use, n: Int = 1) = bestEffort { tracker?.count(use, n.toLong()) }

    fun rideBegun() {
        count(Use.RIDE)
        if (Ride.crashDetection.value) count(Use.RIDE_CRASH_ON)
        if (Ride.intercomHalt.value) count(Use.RIDE_INTERCOM_ON)
        if (Ride.savePower.value) count(Use.RIDE_SAVER_ON)
    }

    /** Rounded, not cut off: over many rides that would come out too low. */
    fun whole(v: Double): Int = if (v.isFinite()) v.roundToInt() else 0

    fun ridden(ms: Long, distanceM: Double) {
        count(Use.RIDE_MINUTES, whole(ms / 60_000.0))
        count(Use.RIDE_KM, whole(distanceM / 1000))
    }
}
