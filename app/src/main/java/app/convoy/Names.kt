package app.convoy

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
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

/** Joining stopped to ask: [other] is already in the group, under my name. */
class SameName(val other: Rider) : Exception("There's already a ${other.name} in this group.")

/**
 * "Is that you?" Yes: I keep the name. No: I pick another one right here, and join with that.
 *
 * @param typed the name as I typed it
 * @param everywhere I'm in other groups already, and a new name is for all of them
 */
@Composable
internal fun ColumnScope.SameNameCard(
    other: Rider, typed: String, now: Long, onMe: () -> Unit, onPicked: (String) -> Unit, onClose: () -> Unit, everywhere: Boolean = false,
) {
    var picking by remember(other.uid) { mutableStateOf(false) }
    if (picking) {
        PickName(other, typed, everywhere, onPicked, onBack = { picking = false }, onClose)
        return
    }
    val last = Names.lastHere(other, now)?.let { ", ${it.replaceFirstChar { c -> c.lowercase() }}" }.orEmpty()
    CardHeader(title = "Is that\nyou?", titleTag = "same_name", about = "There's already a ${other.name} in this group$last.", onClose = onClose)
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        InkExplained("That's me", "New phone, or reinstalled. My past rides come back.", "same_me", onClick = onMe)
        InkExplained("Someone else", "I'll pick another name, so friends know who's calling a halt.", "same_not_me") { picking = true }
    }
}

@Composable
private fun ColumnScope.PickName(other: Rider, typed: String, everywhere: Boolean, onPicked: (String) -> Unit, onBack: () -> Unit, onClose: () -> Unit) {
    // Carries on from what I typed: most people only add a letter.
    val start = "${Names.clean(typed)} ".take(Names.MAX)
    var field by remember { mutableStateOf(TextFieldValue(start, TextRange(start.length))) }
    val name = Names.clean(field.text)
    val ok = name.isNotEmpty() && !name.equals(Names.clean(other.name), ignoreCase = true)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    CardHeader(title = "What should friends call you?", titleTag = "pick_name", about = "${other.name} is taken in this group" + if (everywhere) ". Your other groups see the new name too." else "", onClose = onClose, long = true)
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        InkField(
            field, { if (it.text.length <= Names.MAX) field = it }, "Your name, as friends see it", "new_name", Modifier.fillMaxWidth().focusRequester(focus),
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done), onDone = { if (ok) onPicked(name) },
        )
        InkNote(
            if (ok) "Friends will hear: \"${Reason.FUEL.spoken(name)}\"" else "Add a letter or a surname, or use a nickname.",
            Modifier.padding(top = 12.dp, bottom = LocalInkSizes.current.aboveHalt).testTag("name_note"),
        )
    }
    InkPair(
        { InkBar("Back", "name_back", modifier = it, onClick = onBack) },
        { InkBar("Join group", "name_join", Bar.MAIN, it, enabled = ok) { onPicked(name) } },
    )
}
