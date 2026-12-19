package app.convoy

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource

/**
 * Convoy says names out loud ("Halt! Rahul needs fuel."), so nobody in a group should share one. It can't simply be
 * refused, though: after a reinstall or on a new phone I'm someone new to the group, with the old me still in it, and the
 * same name is what brings my past rides back. So it asks.
 */
object Names {
    private val SPACES = Regex("\\s+")

    fun clean(name: String): String = name.trim().replace(SPACES, " ")

    /** Who else in the group goes by [name], however it's typed. If there's more than one, whoever was heard from last. */
    fun taken(name: String, riders: Collection<Rider>, myId: String?): Rider? {
        val mine = clean(name)
        if (mine.isEmpty()) return null
        return riders.filter { it.uid != myId && clean(it.name).equals(mine, ignoreCase = true) }.maxByOrNull(::heard)
    }

    private fun heard(r: Rider) = maxOf(r.ts, r.seen)

    /** Helps to tell whether that's an old me: "They're riding right now.", "Last here 12 days ago." Null if not known. */
    fun lastHere(r: Rider, now: Long): String? {
        if (r.riding && now - r.ts <= Thresholds.STALE_MS) return "They're riding right now."
        if (heard(r) <= 0) return null
        val hours = (now - heard(r)).coerceAtLeast(0) / 3_600_000
        return when {
            hours < 1 -> "Last here less than an hour ago."
            hours < 24 -> "Last here $hours ${if (hours == 1L) "hour" else "hours"} ago."
            else -> (hours / 24).let { "Last here $it ${if (it == 1L) "day" else "days"} ago." }
        }
    }
}

/** Joining stopped to ask: [other] is already in the group, under my name. */
class SameName(val other: Rider) : Exception("There's already a ${other.name} in this group.")

@Composable
internal fun SameNameDialog(other: Rider, now: Long, onMe: () -> Unit, onNotMe: () -> Unit, onClose: () -> Unit) {
    AlertDialog(
        modifier = DialogTags,
        onDismissRequest = onClose,
        icon = { Icon(painterResource(Ic.person), null) },
        title = { Text("Is that you?") },
        text = {
            Text(
                listOfNotNull("There's already a ${other.name} in this group.", Names.lastHere(other, now)).joinToString(" ") +
                    "\n\nIf that was you, on another phone or before you reinstalled, keep the name and your past rides come back. " +
                    "If not, pick another one, so friends know who's calling a halt.",
            )
        },
        confirmButton = { TextButton(onClick = onMe, modifier = Modifier.testTag("same_me")) { Text("That's me") } },
        dismissButton = { TextButton(onClick = onNotMe, modifier = Modifier.testTag("same_not_me")) { Text("Pick another name") } },
    )
}
