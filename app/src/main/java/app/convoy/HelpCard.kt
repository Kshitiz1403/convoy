package app.convoy

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

/** What to show about a friend who may need help, with an SOS from them or without one. Pure logic, unit-tested. */
data class Help(
    val uid: String,
    val name: String,
    /** Their SOS that's still on, if any. */
    val sos: Halt?,
    val lat: Double?,
    val lng: Double?,
    /** When they were there. */
    val at: Long,
    val medical: Medical?,
) {
    companion object {
        /** Null if there's nothing to go by: not in the group (any more), and no SOS. */
        fun of(uid: String, riders: Map<String, Rider>, halts: List<Halt>, now: Long): Help? {
            val r = riders[uid]
            val sos = halts.filter { it.uid == uid && it.reason == Reason.SOS && !it.cancelled && now - it.ts < Thresholds.SOS_VISIBLE_MS }.maxByOrNull { it.ts }
            if (r == null && sos == null) return null
            // Where the phone is now, if that's more recent: they may have been moved, or slid on after the jolt.
            val live = r != null && r.lat != null && r.lng != null && (sos?.lat == null || sos.lng == null || r.ts > sos.ts)
            return Help(
                uid, r?.name ?: sos!!.name, sos,
                lat = if (live) r.lat else sos?.lat, lng = if (live) r.lng else sos?.lng,
                at = if (live) r.ts else sos?.ts ?: 0, medical = r?.medical,
            )
        }

        /** To read out on the phone: "18.49000, 73.80000". */
        fun coordinates(lat: Double, lng: Double): String = "%.5f, %.5f".format(Locale.US, lat, lng)
    }
}

/** Everything that helps a friend in trouble in one place: who to ring, where they are, what a doctor would ask. */
@Composable
internal fun ColumnScope.HelpCard(
    help: Help,
    me: Fix?,
    now: Long,
    /** Null: no number for them. */
    number: FriendNumber?,
    placeName: suspend (Double, Double) -> String?,
    onCall: () -> Unit,
    onEmergency: () -> Unit,
    onHome: (String) -> Unit,
    onNavigate: () -> Unit,
    onClose: () -> Unit,
) {
    val ink = ink()
    val sizes = LocalInkSizes.current
    val name = help.name
    val located = help.lat != null && help.lng != null
    CardHeader(
        title = help.sos?.headline() ?: "Help for $name", titleTag = "help_card",
        about = listOfNotNull(Geo.describe(me, help.lat, help.lng), help.sos?.let { "SOS ${Geo.ago(now - it.ts)} ago" }).joinToString(", "),
        onClose = onClose,
    )
    val m = help.medical
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        SelectionContainer {
            Column {
                Column(Modifier.testTag("help_where")) {
                    InkNote(if (located) "Where $name is, to read out" else "$name's location isn't known")
                    if (help.lat != null && help.lng != null) {
                        var place by remember(help.uid) { mutableStateOf<String?>(null) }
                        // Once: it's a lookup each time, and following them along isn't the point.
                        LaunchedEffect(help.uid) { place = placeName(help.lat, help.lng) }
                        place?.let { InkName(it, "help_place", Modifier.padding(top = 4.dp)) }
                        InkName(Help.coordinates(help.lat, help.lng), "help_spot", Modifier.padding(top = 4.dp))
                        val age = now - help.at
                        if (age > Thresholds.STALE_MS) InkNote("From ${Geo.ago(age)} ago", Modifier.padding(top = 5.dp))
                    }
                }
                Spacer(Modifier.height(if (sizes.small) 14.dp else 32.dp))
                if (m != null && (m.blood.isNotBlank() || m.notes.isNotBlank())) {
                    Column(Modifier.testTag("help_medical")) {
                        InkNote("For a doctor")
                        if (m.blood.isNotBlank()) InkName("Blood group ${m.blood}", "help_blood", Modifier.padding(top = 4.dp))
                        if (m.notes.isNotBlank()) Text(m.notes, style = InkText.plain.copy(fontSize = 20.sp, lineHeight = 27.sp), color = ink.ink, modifier = Modifier.padding(top = 8.dp))
                    }
                } else InkNote("$name hasn't added medical details.")
            }
        }
    }
    val lower = 64.dp
    if (m != null && FriendNumbers.dialable(m.homePhone) != null) {
        InkBar("Call ${m.homeName.ifBlank { "home" }}", "help_home", height = lower) { onHome(m.homePhone) }
        Spacer(Modifier.height(10.dp))
    }
    val navigate: @Composable (Modifier) -> Unit = { InkBar("Navigate", "help_navigate", modifier = it, height = lower, enabled = located, onClick = onNavigate) }
    if (number != null) InkPair({ InkBar("Call $name", "help_call", modifier = it, height = lower, onClick = onCall) }, navigate) else navigate(Modifier.fillMaxWidth())
    Spacer(Modifier.height(if (sizes.small) 10.dp else 26.dp))
    InkBar("Call 112", "help_112", Bar.HALT, large = true, onClick = onEmergency)
}
