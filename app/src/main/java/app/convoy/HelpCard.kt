package app.convoy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    val signals = LocalSignals.current
    val colors = MaterialTheme.colorScheme
    val name = help.name
    val located = help.lat != null && help.lng != null
    CardHeader(
        title = help.sos?.headline() ?: "Help for $name", titleTag = "help_card",
        about = listOfNotNull(Geo.describe(me, help.lat, help.lng), help.sos?.let { "SOS ${Geo.ago(now - it.ts)} ago" }).joinToString(" · "),
        onClose = onClose,
    ) { Badge(Ic.of(Reason.SOS), signals.halt, signals.onHalt) }
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BigButton("Call 112", "help_112", ButtonDefaults.buttonColors(signals.halt, signals.onHalt), Modifier.fillMaxWidth(), onClick = onEmergency) {
            Icon(painterResource(Ic.call), null, modifier = Modifier.size(24.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (number != null) BigButton("Call $name", "help_call", ButtonDefaults.buttonColors(signals.go, signals.onGo), Modifier.weight(1f), onClick = onCall) {
                Icon(painterResource(Ic.call), null, modifier = Modifier.size(24.dp))
            }
            BigButton("Navigate", "help_navigate", ButtonDefaults.buttonColors(), Modifier.weight(1f), enabled = located, onClick = onNavigate) {
                Icon(painterResource(Ic.navigate), null, modifier = Modifier.size(24.dp))
            }
        }
        val m = help.medical
        if (m != null && FriendNumbers.dialable(m.homePhone) != null) {
            BigButton("Call ${m.homeName.ifBlank { "home" }}", "help_home", ButtonDefaults.filledTonalButtonColors(), Modifier.fillMaxWidth(), onClick = { onHome(m.homePhone) }) {
                Icon(painterResource(Ic.person), null, modifier = Modifier.size(24.dp))
            }
        }
        Fact(if (located) "Where $name is" else "$name's location isn't known", "help_where") {
            if (help.lat != null && help.lng != null) {
                var place by remember(help.uid) { mutableStateOf<String?>(null) }
                // Once: it's a lookup each time, and following them along isn't the point.
                LaunchedEffect(help.uid) { place = placeName(help.lat, help.lng) }
                place?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
                Text(Help.coordinates(help.lat, help.lng), style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
                val age = now - help.at
                Text(
                    if (age > Thresholds.STALE_MS) "From ${Geo.ago(age)} ago" else "Read this out if they ask where",
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                )
            }
        }
        if (m != null && (m.blood.isNotBlank() || m.notes.isNotBlank())) {
            Fact("For a doctor", "help_medical") {
                if (m.blood.isNotBlank()) Text("Blood group ${m.blood}", style = MaterialTheme.typography.titleMedium)
                if (m.notes.isNotBlank()) Text(m.notes, style = MaterialTheme.typography.bodyLarge)
            }
        } else {
            Text("$name hasn't added medical details.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
        }
    }
}

@Composable
private fun BigButton(
    text: String, tag: String, colors: ButtonColors, modifier: Modifier = Modifier, enabled: Boolean = true,
    onClick: () -> Unit, icon: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick, enabled = enabled, colors = colors, shape = MaterialTheme.shapes.medium,
        contentPadding = PaddingValues(horizontal = 12.dp), modifier = modifier.heightIn(min = 64.dp).testTag(tag),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            icon()
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Fact(title: String, tag: String, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().testTag(tag), shape = MaterialTheme.shapes.medium, color = colors.surfaceContainer) {
        SelectionContainer {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                content()
            }
        }
    }
}
