package app.convoy

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import kotlinx.coroutines.launch

/*
 * Being in several groups: the open one and the others are lines in Settings, where a tap switches. Joining another, with its
 * code or from a link, is a card. The first group of all is [JoinContent]'s.
 */

/** How joining or starting a group went. */
sealed interface Joining {
    data object Done : Joining
    /** Someone there has my name: it asks whether that's me. */
    data class Taken(val other: Rider) : Joining
    data class Problem(val message: String) : Joining
}

/** What there is to know about a group in the list: who's riding there now, or else who's in it and when it last went out. */
internal fun groupLine(g: MyGroup, riding: List<String>, now: Long): String = when {
    riding.isNotEmpty() -> "${Groups.who(riding)} ${if (riding.size == 1) "is" else "are"} riding now"
    g.friends.isEmpty() -> "Only you so far"
    g.rodeAt > 0 -> "Last ride ${RideText.date(g.rodeAt, now)}"
    else -> "No rides yet"
}

/** The groups, first thing in Settings: the open one, the others with Switch, and what else can be done about them. */
@Composable
internal fun GroupLines(
    code: String, groups: List<MyGroup>, riding: Map<String, List<String>>, rideActive: Boolean, online: Boolean, now: Long,
    onShare: () -> Unit, onOpen: (String) -> Unit, onAdd: () -> Unit, onLeave: () -> Unit,
) {
    val open = groups.firstOrNull { it.code == code } ?: MyGroup(code)
    val seen = if (online) riding else emptyMap() // from before the signal went: they may be home by now
    val others = Groups.others(groups, code, seen)
    InkSection(if (others.isEmpty()) "Group" else "Groups", first = true)
    if (others.isEmpty()) InkRow("Group $code", "Send it so friends can join", "Share", "share_code", onClick = onShare)
    else {
        InkRow(Groups.title(open), " Code $code", "Share", "share_code", aboutStart = if (rideActive) "Riding now." else "Open now.", onClick = onShare)
        for (g in others) {
            val out = seen[g.code].orEmpty()
            InkRow(
                Groups.title(g), groupLine(g, out, now), "Switch", "group_${g.code}",
                aboutColor = if (out.isNotEmpty()) ink().ink else ink().muted, enabled = !rideActive, onClick = { onOpen(g.code) },
            )
        }
        val why = if (rideActive) "You can switch after this ride." else if (!online) "No signal: as it was the last time." else null
        why?.let { InkNote(it, Modifier.padding(vertical = 6.dp).testTag("groups_note")) }
    }
    InkRow("Another group", if (rideActive) "Join one now, open it after the ride" else "Join one with its code, or start one", "Add", "add_group", onClick = onAdd)
    InkRow(if (others.isEmpty()) "Leave group" else "Leave group $code", "You can rejoin with the code", "Leave", "leave_group", enabled = !rideActive, onClick = onLeave)
    InkNote("Your location is shared only during a ride.", Modifier.padding(top = 8.dp))
}

/** Does the joining for a card: one at a time, with the question whether that's me if someone there has my name. */
private class Joiner(private val go: suspend (thatsMe: Boolean, name: String?) -> Joining, private val launch: (suspend () -> Unit) -> Unit, private val done: () -> Unit) {
    var busy by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
    var taken by mutableStateOf<Rider?>(null)

    fun join(thatsMe: Boolean = false, name: String? = null) = run { go(thatsMe, name) }

    fun run(what: suspend () -> Joining) {
        if (busy) return
        busy = true
        problem = null
        taken = null
        launch {
            try {
                when (val how = what()) {
                    Joining.Done -> done()
                    is Joining.Taken -> taken = how.other
                    is Joining.Problem -> problem = how.message
                }
            } finally {
                busy = false
            }
        }
    }
}

@Composable
private fun rememberJoiner(key: Any?, onDone: () -> Unit, go: suspend (Boolean, String?) -> Joining): Joiner {
    val scope = rememberCoroutineScope()
    return remember(key) { Joiner(go, { scope.launch { it() } }, onDone) }
}

/**
 * Joining another group by its code, or starting one.
 *
 * @param join with the code, whether the friend with my name is me, and a new name if I picked one
 */
@Composable
internal fun ColumnScope.JoinGroupCard(
    myName: String, now: Long, join: suspend (code: String, thatsMe: Boolean, name: String?) -> Joining, create: suspend () -> Joining, onDone: () -> Unit, onClose: () -> Unit,
) {
    var code by remember { mutableStateOf("") }
    val joiner = rememberJoiner(Unit, onDone) { me, name -> join(code, me, name) }
    joiner.taken?.let {
        SameNameCard(it, typed = myName, now = now, onMe = { joiner.join(thatsMe = true) }, onPicked = { new -> joiner.join(name = new) }, onClose = onClose, everywhere = true)
        return
    }
    val typing = code.isNotEmpty()
    val whole = code.length == 6
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    CardHeader("Join a group", "join_card", about = null, onClose = onClose, long = true)
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        InkField(
            code, { v -> code = v.uppercase().filter { it.isLetterOrDigit() }.take(6); joiner.problem = null }, "Group code", "join_code", Modifier.fillMaxWidth().focusRequester(focus),
            empty = "6 letters", spacing = 0.06.em, error = joiner.problem != null,
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done), onDone = { if (whole) joiner.join() },
            trailing = if (!typing) null else ({
                Box(Modifier.size(56.dp).clip(CircleShape).clickable(role = Role.Button) { code = ""; joiner.problem = null }.testTag("join_code_clear"), contentAlignment = Alignment.Center) {
                    Icon(painterResource(Ic.close), "Clear", tint = ink().ink, modifier = Modifier.size(24.dp))
                }
            }),
        )
        InkNote(
            joiner.problem ?: if (typing) "Ask a friend in the group for its code." else "No code? Start a new group, then send friends its code.",
            Modifier.padding(top = 12.dp, bottom = LocalInkSizes.current.aboveHalt).testTag("join_note"), color = if (joiner.problem != null) ink().word else ink().muted,
        )
    }
    if (typing) InkBar(if (joiner.busy) "One moment…" else "Join group", "join_another", Bar.MAIN, enabled = whole && !joiner.busy) { joiner.join() }
    else InkBar(if (joiner.busy) "One moment…" else "Start a new group", "start_another", Bar.MAIN, enabled = !joiner.busy) { joiner.run(create) }
}

/** A link to another group, opened while in one: it's added, and the others stay. */
@Composable
internal fun ColumnScope.GroupLinkCard(
    code: String, riding: Boolean, myName: String, now: Long,
    join: suspend (code: String, thatsMe: Boolean, name: String?) -> Joining, onDone: () -> Unit, onClose: () -> Unit,
) {
    val joiner = rememberJoiner(code, onDone) { me, name -> join(code, me, name) }
    joiner.taken?.let {
        SameNameCard(it, typed = myName, now = now, onMe = { joiner.join(thatsMe = true) }, onPicked = { new -> joiner.join(name = new) }, onClose = onClose, everywhere = true)
        return
    }
    CardHeader(
        "Join group $code?", "link_card", onClose = onClose, long = true,
        about = if (riding) "You keep riding with this group. You can switch to the new one in Settings after the ride."
        else "You stay in your other groups, and can switch between them in Settings before a ride.",
    )
    joiner.problem?.let { InkNote(it, Modifier.padding(bottom = 12.dp).testTag("link_problem"), color = ink().word) }
    Spacer(Modifier.height(8.dp))
    InkPair(
        { InkBar("Not now", "link_not_now", modifier = it, onClick = onClose) },
        { InkBar(if (joiner.busy) "One moment…" else "Join", "link_join", Bar.MAIN, it, enabled = !joiner.busy) { joiner.join() } },
    )
}
