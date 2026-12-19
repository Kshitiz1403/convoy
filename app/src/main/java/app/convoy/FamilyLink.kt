package app.convoy

import android.location.Location
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.android.gms.tasks.Task
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import java.security.SecureRandom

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

/** Someone on the share card: their avatar says who family will see. */
internal data class Face(val name: String, val color: Color)

/**
 * Lets family follow on a web page: this ride (only me) or every ride (the whole group). Pick one, send the link.
 * Below that, the other kind of sharing: inviting a friend to ride along.
 */
@Composable
internal fun ColumnScope.ShareCard(
    code: String,
    me: Face,
    friends: List<Face>,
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
    val colors = MaterialTheme.colorScheme
    var every by rememberSaveable { mutableStateOf(groupLink != null && !rideLink) }
    val on = if (every) groupLink != null else rideLink
    CardHeader(title = "Share your ride", titleTag = "share_card", about = "Family follows on a web page", onClose = onClose) {
        Badge(Ic.family, colors.primary, colors.onPrimary)
    }
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.height(IntrinsicSize.Min).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ShareTile(if (riding) "This ride" else "Next ride", "Only you", listOf(me), on = rideLink, selected = !every, tag = "share_family") { every = false }
            ShareTile("Every ride", "The whole group", listOf(me) + friends, on = groupLink != null, selected = every, tag = "share_every") { every = true }
        }
        Text(
            when {
                !every -> "They see where you are until you end the ride, without needing an app. The ride after gets a new link."
                groupLink != null && !mine -> "${groupLink.byName} made this link. It shows everyone who's riding, until someone in the group stops it."
                else -> "One link to keep: it shows everyone who's riding, until someone in the group stops it."
            },
            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, minLines = 2, modifier = Modifier.padding(horizontal = 4.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = if (every) onGroup else onRide, shape = MaterialTheme.shapes.medium, contentPadding = PaddingValues(horizontal = 12.dp),
                modifier = Modifier.weight(1f).height(60.dp).testTag("share_send"),
            ) {
                Icon(painterResource(Ic.share), null, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text(if (on) "Send again" else "Send link", style = MaterialTheme.typography.titleMedium)
            }
            if (on) {
                OutlinedButton(
                    onClick = if (every) onStopGroup else onStopRide, shape = MaterialTheme.shapes.medium,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error),
                    modifier = Modifier.height(60.dp).testTag("share_stop"),
                ) { Text("Stop", style = MaterialTheme.typography.titleMedium) }
            }
        }
        HorizontalDivider(Modifier.padding(top = 4.dp))
        Surface(onClick = onInvite, shape = MaterialTheme.shapes.medium, color = Color.Transparent, modifier = Modifier.fillMaxWidth().testTag("share_group")) {
            Row(Modifier.heightIn(min = 60.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(Ic.create), null, tint = colors.onSurfaceVariant, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("Invite a friend to ride along", style = MaterialTheme.typography.titleSmall)
                    Text("Group code $code", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                Icon(painterResource(Ic.share), "Send the group link", tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** One of two to pick from. The faces are who family will see. */
@Composable
private fun RowScope.ShareTile(title: String, about: String, faces: List<Face>, on: Boolean, selected: Boolean, tag: String, onSelect: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val signals = LocalSignals.current
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (selected) colors.primaryContainer else colors.surfaceContainer,
        contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
        border = BorderStroke(2.dp, if (selected) colors.primary else Color.Transparent),
        modifier = Modifier.weight(1f).fillMaxHeight().clip(MaterialTheme.shapes.medium)
            .selectable(selected, role = Role.RadioButton, onClick = onSelect).testTag(tag),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(Modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy((-13).dp)) {
                    for (f in faces.take(MOST_FACES)) Avatar(f.name, f.color, 36.dp)
                }
                if (on) {
                    Text(
                        "On", style = MaterialTheme.typography.labelMedium, color = signals.onGo,
                        modifier = Modifier.background(signals.go, CircleShape).padding(horizontal = 10.dp, vertical = 3.dp).testTag("${tag}_on"),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            Text(about, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** More don't fit next to "On" on a small phone. */
private const val MOST_FACES = 3
