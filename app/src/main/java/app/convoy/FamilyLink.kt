package app.convoy

import android.location.Location
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.google.android.gms.tasks.Task
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import java.security.SecureRandom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout

/** The group's lasting link: in the database at groups/{code}/family, so everyone in the group knows about it. */
data class GroupLink(val key: String, val by: String, val byName: String)

/**
 * A web page (hosting/live.html) where family follows a ride without Convoy, and without the group code. Two kinds:
 *
 * - Just this ride, https://<host>/live#<key>: only me. This phone writes to live/<key> during the ride; when it
 *   ends, the position is taken away.
 * - The group, every ride, https://<host>/live#g-<key>: everyone who's riding. Each phone writes its own part, to
 *   follow/<key>/riders/<uid>. It works until someone in the group stops it: the database only shows follow/<key> while
 *   that's the group's link. Which group a key belongs to is at followOf/<key>, which nobody can read: the code would
 *   open everything, phone numbers and medical details too.
 *
 * The database shows either to whoever has the key, and to nobody else (database.rules.json).
 * What is written is pure logic here, unit-tested; [FamilyLink] writes it.
 */
object FamilyPage {
    private const val CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
    const val KEY_LENGTH = 24
    /** A link made the evening before still works; one that was never used doesn't stay for good. */
    const val UNUSED_MS = 24 * 60 * 60_000L
    /** Nobody ended the ride (the phone died): the last place they were can still be seen this long. */
    const val SILENT_MS = 12 * 60 * 60_000L
    /** "The ride is over" stays this long, for whoever looks later. */
    const val OVER_MS = 12 * 60 * 60_000L
    /** Often enough to watch a dot move, and a third of what the group gets. */
    const val EVERY_MS = 10_000L

    /** Not to be guessed: 62^24 possible ones. */
    fun newKey(random: SecureRandom = SecureRandom()) = String(CharArray(KEY_LENGTH) { CHARS[random.nextInt(CHARS.length)] })

    /** After the #, which browsers keep to themselves: it doesn't end up in anybody's server logs. */
    fun url(key: String) = "https://${BuildConfig.JOIN_HOST}/live#$key"

    fun shareText(key: String) = "Follow my ride here: ${url(key)}\nIt shows where I am until the ride ends. You don't need an app."

    fun groupUrl(key: String) = "https://${BuildConfig.JOIN_HOST}/live#g-$key"

    fun groupShareText(key: String) =
        "Follow our rides here: ${groupUrl(key)}\nWhenever we're out riding, it shows where everyone is. Keep the link: it works for the next rides too."

    /** Made, but not riding yet. */
    fun waiting(uid: String, name: String, now: Long): Map<String, Any?> = mapOf("uid" to uid, "name" to name.take(40), "until" to now + UNUSED_MS)

    fun riding(
        uid: String, name: String, lat: Double, lng: Double, speed: Double, stillSince: Long?, battery: Int?,
        /** When they were there, on the server's clock. */
        at: Long,
        /** Where they're heading, unless they've been there. */
        dest: Place?,
        /** When they get there, if that's known. */
        eta: Long?,
        /** When they sent an SOS that's still on. */
        sos: Long?,
        now: Long,
    ): Map<String, Any?> = mapOf(
        "uid" to uid, "name" to name.take(40), "lat" to lat, "lng" to lng, "speed" to speed, "stillSince" to stillSince, "battery" to battery,
        "at" to at, "dest" to dest?.let { mapOf("label" to it.label.take(200), "lat" to it.lat, "lng" to it.lng) }, "eta" to eta.takeIf { dest != null },
        "sos" to sos, "until" to now + SILENT_MS,
    ).filterValues { it != null }

    /** Only that it's over and when: not where. */
    fun over(uid: String, name: String, now: Long): Map<String, Any?> =
        mapOf("uid" to uid, "name" to name.take(40), "ended" to now, "until" to now + OVER_MS)

    /** My latest SOS that I haven't cancelled. */
    fun sosOf(halts: List<Halt>, myId: String, now: Long): Long? =
        halts.filter { it.uid == myId && it.reason == Reason.SOS && !it.cancelled && now - it.ts < Thresholds.SOS_VISIBLE_MS }.maxOfOrNull { it.ts }

    /** The destination, until I leave it: on the way home it's no longer where I'm heading. */
    fun heading(route: Route, myId: String): RoutePlace? =
        route.places.firstOrNull { p -> p.kind == PlaceKind.DEST && !p.over && p.visits[myId].let { it == null || it.here } }
}

/** The links there are, and what their pages show. */
object FamilyLink {
    private val _key = MutableStateFlow<String?>(null)
    val key: StateFlow<String?> = _key.asStateFlow()
    private var sentAt = 0L

    private fun at(path: String) = FirebaseDatabase.getInstance().getReference(path)
    private fun ref(key: String) = at("live/$key")
    /** My part of what the group's link shows. */
    private fun mine(link: GroupLink, uid: String) = at("follow/${link.key}/riders/$uid")

    /** Waits for the server to agree to [write]. No signal: it goes out once there is some, and that's fine too. */
    private suspend fun accepted(write: () -> Task<Void>): Boolean = try {
        withTimeout(8_000) { write().await() }
        true
    } catch (_: TimeoutCancellationException) {
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Diag.error("no family link", e)
        false
    }

    fun init() {
        val prefs = Ride.prefs
        // Never used, or its ride ended without Convoy noticing. The server lets go of it by itself.
        val old = prefs.familyUsed || System.currentTimeMillis() - prefs.familyKeyAt > FamilyPage.UNUSED_MS
        if (prefs.familyKey != null && !prefs.rideActive && old) forget()
        _key.value = prefs.familyKey
    }

    /** A new ride, not one that's carried on: a link from an earlier one that was never ended mustn't show this one. */
    fun rideBegins() {
        if (Ride.prefs.familyUsed) rideOver()
    }

    /** Makes a link for this ride, or the next one. False if the server won't have it. */
    suspend fun create(): Boolean {
        if (_key.value != null) return true
        val me = Ride.signIn() ?: return false
        val new = FamilyPage.newKey()
        if (!accepted { ref(new).setValue(FamilyPage.waiting(me, Ride.prefs.name, Ride.now())) }) return false
        Ride.prefs.familyKey = new
        Ride.prefs.familyKeyAt = System.currentTimeMillis()
        _key.value = new
        sentAt = 0
        Usage.count(Use.FAMILY_LINK)
        Diag.log("family link made")
        if (Ride.rideActive.value) Ride.myLocation.value?.let { update(it, null, null, 0) }
        return true
    }

    /** The group's lasting link, made if there's none. Null if the server won't have it. */
    suspend fun createForGroup(): GroupLink? {
        Ride.groupLink.value?.let { return it }
        val me = Ride.signIn() ?: return null
        val code = Ride.groupCode.value ?: return null
        val link = GroupLink(FamilyPage.newKey(), me, Ride.prefs.name)
        // In this order: the rules look up the group by the key.
        if (!accepted { at("followOf/${link.key}").setValue(code) }) return null
        val fields = mapOf("key" to link.key, "by" to me, "byName" to link.byName.take(40), "ts" to ServerValue.TIMESTAMP)
        if (!accepted { at("groups/$code/family").setValue(fields) }) return null
        sentAt = 0
        Usage.count(Use.FAMILY_LINK)
        Diag.log("group link made")
        return link
    }

    /** For everyone in the group: the link stops working, also for whoever has it already. */
    fun stopForGroup() {
        val code = Ride.groupCode.value ?: return
        Ride.groupLink.value?.let { at("follow/${it.key}").removeValue() } // first: afterwards nobody may
        at("groups/$code/family").removeValue()
        Diag.log("group link off")
    }

    /** I'm leaving the group: its link shouldn't go on showing me. */
    fun leaving() {
        val me = Ride.uid.value ?: return
        Ride.groupLink.value?.let { mine(it, me).removeValue() }
    }

    /** Switched off: the page says so, whether or not the ride goes on. */
    fun stop() {
        _key.value?.let { ref(it).removeValue() }
        forget()
        Diag.log("family link off")
    }

    /** During a ride, with each position. [everyMs]: how often the group gets one now; saving power goes for family too. */
    fun update(loc: Location, stillSince: Long?, battery: Int?, everyMs: Long) {
        val key = _key.value
        val group = Ride.groupLink.value
        if (key == null && group == null) return
        val me = Ride.uid.value ?: return
        val clock = System.currentTimeMillis()
        if (clock - sentAt < maxOf(everyMs, FamilyPage.EVERY_MS)) return
        sentAt = clock
        if (key != null && !Ride.prefs.familyUsed) Ride.prefs.familyUsed = true
        val now = Ride.now()
        val onServer = now - clock
        val route = Ride.route()
        val to = FamilyPage.heading(route, me)
        val way = to?.takeIf { Ride.prefs.arrivalTimes }
            ?.let { EtaText.stateOf(me, Spot(loc.latitude, loc.longitude), it, route, Ride.etas.times.value, now) } as? ArrivalRow.State.OnTheWay
        val shown = FamilyPage.riding(
            me, Ride.prefs.name, loc.latitude, loc.longitude, if (loc.hasSpeed()) loc.speed.toDouble() else 0.0,
            stillSince?.plus(onServer), battery, at = loc.time + onServer, dest = to?.place, eta = way?.let { now + it.seconds * 1000 },
            sos = FamilyPage.sosOf(Ride.halts.value, me, now), now = now,
        )
        key?.let { ref(it).setValue(shown) }
        group?.let { mine(it, me).setValue(shown) }
    }

    /** The ride is over: the pages say so, and no longer where. The next ride gets a link of its own; the group's stays. */
    fun rideOver() {
        val me = Ride.uid.value ?: return
        val over = FamilyPage.over(me, Ride.prefs.name, Ride.now())
        Ride.groupLink.value?.let { mine(it, me).setValue(over) }
        val key = _key.value ?: return
        ref(key).setValue(over)
        forget()
    }

    private fun forget() {
        Ride.prefs.familyKey = null
        _key.value = null
    }
}

/**
 * Lets family follow on a web page: this ride (only me) or every ride (the whole group). Pick one, send the link.
 * Below that, the other kind of sharing: inviting a friend to ride along.
 */
@Composable
internal fun ColumnScope.ShareCard(
    code: String,
    /** There's a link for this ride. */
    rideLink: Boolean,
    /** The group's lasting link, if there is one, and whether I made it. */
    groupLink: GroupLink?,
    mine: Boolean,
    riding: Boolean,
    onInvite: () -> Unit,
    onRide: () -> Unit,
    onStopRide: () -> Unit,
    onGroup: () -> Unit,
    onStopGroup: () -> Unit,
    onClose: () -> Unit,
) {
    val ink = ink()
    val sizes = LocalInkSizes.current
    var every by rememberSaveable { mutableStateOf(groupLink != null && !rideLink) }
    val on = if (every) groupLink != null else rideLink
    InkTop(onClose, { InkHeading("Share\nyour ride", "share_card") })
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        InkTabs(
            Modifier.padding(top = 8.dp),
            listOf(Triple(if (riding) "This ride" else "Next ride", "share_family", !every), Triple("Every ride", "share_every", every)),
        ) { every = it == 1 }
        val says = when {
            !every -> "Family sees only you, on a web page, until you end the ride. The ride after gets a new link."
            groupLink != null && !mine -> "${groupLink.byName} made this link. Family sees everyone who's riding, until someone in the group stops it."
            else -> "Family sees everyone who's riding, until someone in the group stops it."
        }
        InkNote(if (on) startingWith("On now. ", ink.ink, says) else AnnotatedString(says), Modifier.padding(bottom = if (sizes.small) 14.dp else 22.dp).testTag("share_says"))
    }
    val send = if (every) onGroup else onRide
    if (on) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        InkBar("Stop", "share_stop", modifier = Modifier.width(112.dp), onClick = if (every) onStopGroup else onStopRide)
        InkBar("Send again", "share_send", Bar.MAIN, Modifier.weight(1f), onClick = send)
    } else InkBar("Send link", "share_send", Bar.MAIN, onClick = send)
    Spacer(Modifier.height(10.dp))
    InkBar("Invite a friend", "share_group", height = 64.dp, value = code, onClick = onInvite)
}
