package app.convoy

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp

/**
 * Convoy says names out loud ("Halt! Rahul needs fuel."), so nobody in a group should share one. It can't simply be
 * refused, though: after a reinstall or on a new phone I'm someone new to the group, with the old me still in it, and the
 * same name is what brings my past rides back. So it asks.
 */
object Names {
    /** As long as a name can be. */
    const val MAX = 20

    private val SPACES = Regex("\\s+")

    fun clean(name: String): String = name.trim().replace(SPACES, " ")

    /** Who else in the group goes by [name], however it's typed. If there's more than one, whoever was heard from last. */
    fun taken(name: String, riders: Collection<Rider>, myId: String?): Rider? {
        val mine = clean(name)
        if (mine.isEmpty()) return null
        return riders.filter { it.uid != myId && clean(it.name).equals(mine, ignoreCase = true) }.maxByOrNull(::heard)
    }

    private fun heard(r: Rider) = maxOf(r.ts, r.seen)

    fun ridingNow(r: Rider, now: Long) = r.riding && now - r.ts <= Thresholds.STALE_MS

    /** Helps to tell whether that's an old me: "Riding right now", "Last here 12 days ago". Null if not known. */
    fun lastHere(r: Rider, now: Long): String? {
        if (ridingNow(r, now)) return "Riding right now"
        if (heard(r) <= 0) return null
        val hours = (now - heard(r)).coerceAtLeast(0) / 3_600_000
        return when {
            hours < 1 -> "Last here less than an hour ago"
            hours < 24 -> "Last here $hours ${if (hours == 1L) "hour" else "hours"} ago"
            else -> (hours / 24).let { "Last here $it ${if (it == 1L) "day" else "days"} ago" }
        }
    }
}

/** Joining stopped to ask: [other] is already in the group, under my name. [color]: theirs on the map. */
class SameName(val other: Rider, val color: String) : Exception("There's already a ${other.name} in this group.")

/**
 * "Is that you?" Yes: I keep the name. No: I pick another one right here, and join with that.
 *
 * @param typed the name as I typed it
 */
@Composable
internal fun ColumnScope.SameNameCard(
    other: Rider, color: Color, typed: String, now: Long, onMe: () -> Unit, onPicked: (String) -> Unit, onClose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val signals = LocalSignals.current
    var picking by remember(other.uid) { mutableStateOf(false) }
    if (picking) {
        PickName(other, typed, onPicked, onBack = { picking = false }, onClose)
        return
    }
    val riding = Names.ridingNow(other, now)
    CardHeader(
        title = "Is that you?", titleTag = "same_name", about = "There's already a ${other.name} in this group", onClose = onClose,
    ) { Avatar(other.name, color, 52.dp) }
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Names.lastHere(other, now)?.let {
            Row(
                Modifier.background(if (riding) signals.go else colors.surfaceContainerHigh, CircleShape).padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val on = if (riding) signals.onGo else colors.onSurface
                Icon(painterResource(if (riding) Ic.bike else Ic.waiting), null, tint = on, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(it, style = MaterialTheme.typography.labelLarge, color = on, modifier = Modifier.testTag("same_last"))
            }
        }
        Choice(Ic.history, "That's me", "I have a new phone, or reinstalled. My past rides come back.", likely = false, "same_me", onMe)
        // Riding at this moment: that can hardly be the phone in my hand.
        Choice(Ic.create, "That's someone else", "I'll pick another name, so friends know who's calling a halt.", likely = riding, "same_not_me") { picking = true }
    }
}

@Composable
private fun Choice(@DrawableRes icon: Int, title: String, about: String, likely: Boolean, tag: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick, shape = MaterialTheme.shapes.large, color = if (likely) colors.primaryContainer else colors.surfaceContainer,
        contentColor = if (likely) colors.onPrimaryContainer else colors.onSurface, modifier = Modifier.fillMaxWidth().testTag(tag),
    ) {
        Row(Modifier.heightIn(min = 84.dp).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).background(colors.primary, CircleShape), contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), null, tint = colors.onPrimary, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(about, style = MaterialTheme.typography.bodyMedium, color = if (likely) colors.onPrimaryContainer else colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ColumnScope.PickName(other: Rider, typed: String, onPicked: (String) -> Unit, onBack: () -> Unit, onClose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    // Carries on from what I typed: most people only add a letter.
    val start = "${Names.clean(typed)} ".take(Names.MAX)
    var field by remember { mutableStateOf(TextFieldValue(start, TextRange(start.length))) }
    val name = Names.clean(field.text)
    val ok = name.isNotEmpty() && !name.equals(Names.clean(other.name), ignoreCase = true)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    CardHeader(
        title = "What should friends call you?", titleTag = "pick_name", about = "${other.name} is taken in this group", onClose = onClose,
    ) { Badge(Ic.person, colors.primary, colors.onPrimary) }
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = field,
            onValueChange = { if (it.text.length <= Names.MAX) field = it },
            label = { Text("Your name") },
            singleLine = true,
            textStyle = MaterialTheme.typography.titleLarge,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (ok) onPicked(name) }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("new_name"),
        )
        Surface(
            Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = if (ok) colors.primaryContainer else colors.surfaceContainer,
            contentColor = if (ok) colors.onPrimaryContainer else colors.onSurfaceVariant,
        ) {
            Text(
                if (ok) "Friends will hear: \"${Reason.FUEL.spoken(name)}\"" else "Add a letter, like \"${Names.clean(other.name)} K\", or use a nickname.",
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp).testTag("name_note"),
            )
        }
    }
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onBack, shape = MaterialTheme.shapes.medium, modifier = Modifier.weight(1f).height(56.dp).testTag("name_back")) {
            Text("Back", style = MaterialTheme.typography.titleMedium)
        }
        Button(
            onClick = { onPicked(name) }, enabled = ok, shape = MaterialTheme.shapes.medium, modifier = Modifier.weight(1f).height(56.dp).testTag("name_join"),
        ) { Text("Join group", style = MaterialTheme.typography.titleMedium) }
    }
}
