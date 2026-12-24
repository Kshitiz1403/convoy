package app.convoy

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import kotlinx.coroutines.launch

/*
 * Being in several groups: a page of its own, reached from the first line of Settings, where a tap on a group switches. Joining
 * another, with its code or from a link, is a card. The first group of all is [JoinContent]'s.
 */

/** How joining or starting a group went. */
sealed interface Joining {
    data object Done : Joining
    /** Someone there has my name: it asks whether that's me. */
    data class Taken(val other: Rider) : Joining
    data class Problem(val message: String) : Joining
}

/** What there is to know about one of my other groups: who's riding there now, or else when it last went out. */
@Composable
private fun aboutGroup(g: MyGroup, riding: List<String>, now: Long): AnnotatedString = buildAnnotatedString {
    val ink = ink().ink
    when {
        riding.isNotEmpty() -> withStyle(SpanStyle(color = ink)) {
            withStyle(SpanStyle(fontWeight = FontWeight(650))) { append("Riding now: ") }
            append(Groups.who(riding))
        }
        g.friends.isEmpty() -> append("Only you so far")
        g.rodeAt > 0 -> append("Last ride ${RideText.date(g.rodeAt, now)}")
        else -> append("No rides yet")
    }
}

/** The first line of Settings: which group is open, and the way to the others. */
@Composable
internal fun GroupsLine(code: String, groups: List<MyGroup>, riding: Map<String, List<String>>, rideActive: Boolean, online: Boolean, onOpen: () -> Unit) {
    val ink = ink().ink
    val open = groups.firstOrNull { it.code == code } ?: MyGroup(code)
    val others = groups.size - 1
    val out = if (online && !rideActive) riding.filter { (g, who) -> g != code && who.isNotEmpty() } else emptyMap()
    val about = when {
        others < 1 && open.friends.isEmpty() -> AnnotatedString("Only you so far. Share the code so friends can join.")
        others < 1 -> AnnotatedString("Your group. Code $code")
        out.isNotEmpty() -> {
            val who = out.values.flatten().distinct().sorted()
            startingWith("Open now. ${Groups.who(who)} ${if (who.size == 1) "is" else "are"} riding", ink, if (out.size == 1) " in another group." else " in other groups.")
        }
        else -> startingWith(if (rideActive) "Riding now," else "Open now,", ink, " and $others other ${if (others == 1) "group" else "groups"}")
    }
    Row(
        Modifier.fillMaxWidth().line(Modifier.clickable(role = Role.Button, onClick = onOpen).testTag("settings_groups")).heightIn(min = 96.dp).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            InkName(Groups.title(open), "settings_group")
            InkNote(about, Modifier.padding(top = 4.dp))
        }
        Text("Groups", style = InkText.item.copy(fontWeight = FontWeight(500)), color = ink)
    }
}

/** One of my other groups: its name, large, is what's tapped. */
@Composable
private fun GroupLine(title: String, about: AnnotatedString, tag: String, enabled: Boolean, onClick: () -> Unit) {
    val size = LocalInkSizes.current.word
    Column(
        Modifier.fillMaxWidth().line(Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick).testTag(tag)).alpha(if (enabled) 1f else 0.4f).heightIn(min = 76.dp)
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(title, style = InkText.word.copy(fontSize = size, lineHeight = size * 1.23f), color = ink().ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        InkNote(about)
    }
}

/** How long a switch is to be seen on the page before the map opens. */
internal const val SWITCHED_MS = 500L
private const val SWAP_MS = 200

/**
 * My groups: the open one on top, the others as names to tap. The two swap places and the map opens. What's riding goes first,
 * but only when the page opens: nothing moves under a finger.
 */
@Composable
internal fun GroupsPage(
    code: String, groups: List<MyGroup>, riding: Map<String, List<String>>, rideActive: Boolean, online: Boolean, now: Long, actions: RideActions,
    onAdd: () -> Unit, onLeft: () -> Unit, onBack: () -> Unit,
) {
    LaunchedEffect(Unit) { actions.lookAtGroups() }
    BackHandler(onBack = onBack)
    var leaving by remember { mutableStateOf(false) }
    val seen = if (online) riding else emptyMap() // from before the signal went: they may be home by now
    val mine = groups.ifEmpty { listOf(MyGroup(code)) }.associateBy { it.code }
    /** The open group and then the others, as they were when the page opened. */
    val first = remember { listOf(code) + Groups.others(groups, code, seen).map { it.code } }
    // The one that's open now has swapped places with the one that was. What I joined since is at the end.
    val places = first.map { if (it == code) first[0] else if (it == first[0]) code else it }
    val others = (places.drop(1) + (mine.keys - places.toSet())).filter { it in mine }

    Box {
        InkColumnPage("groups_page", onBack, foot = { InkBar("Join or start a group", "add_group", onClick = onAdd) }) {
            InkHeading("Groups", "groups_title")
            Spacer(Modifier.height(26.dp))
            Crossfade(code, animationSpec = tween(SWAP_MS), label = "open group") { c ->
                Column {
                    InkHeading(Groups.title(mine[c] ?: MyGroup(c)), "group_open", size = LocalInkSizes.current.headline * 0.7f, lines = 2)
                    val start = if (rideActive) "Riding now." else if (others.isEmpty()) null else "Open now."
                    InkNote(if (start == null) AnnotatedString("Your group. Code $c") else startingWith(start, ink().ink, " Code $c"), Modifier.padding(top = 8.dp))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                InkWord("Share", "share_code", onClick = actions::shareCode)
                InkWord("Leave", "leave_group", if (rideActive) ink().ink else ink().word, enabled = !rideActive) { leaving = true }
            }
            if (others.isEmpty()) InkNote("Ride with another group too: join one with its code, or start one.", Modifier.padding(top = 26.dp))
            else {
                InkNote(if (rideActive) "Switch after this ride" else "Switch to", Modifier.padding(top = 26.dp, bottom = 2.dp))
                others.forEachIndexed { i, place ->
                    key(i) {
                        Crossfade(place, animationSpec = tween(SWAP_MS), label = "group") { c ->
                            val g = mine[c] ?: MyGroup(c)
                            val new = rideActive && c !in first
                            GroupLine(
                                Groups.title(g), if (new) AnnotatedString("Just joined. Open it after this ride.") else aboutGroup(g, seen[c].orEmpty(), now), "group_$c", enabled = !rideActive,
                            ) { actions.openGroup(c) }
                        }
                    }
                }
            }
            val note = when {
                rideActive -> "${if (others.isEmpty()) "Leaving waits" else "Leaving and switching wait"} until the ride is over. Joining works now."
                !online && others.isNotEmpty() -> "No signal: as it was the last time."
                else -> null
            }
            note?.let { InkNote(it, Modifier.padding(vertical = 6.dp).testTag("groups_note")) }
        }
        BottomCard(code.takeIf { leaving }, name = { "Leave the group?" }, onDismiss = { leaving = false }, onHeight = {}) { group ->
            val next = Groups.next(Groups.without(groups, group))
            CardHeader(
                "Leave group $group?", "leave_card",
                "You'll stop seeing ${if (next == null) "your" else "these"} friends. " +
                    (next?.let { "${Groups.inWords(it).replaceFirstChar { c -> c.uppercase() }} opens next. " } ?: "") + "Rejoin any time with the code $group.",
                onClose = { leaving = false }, long = true,
            )
            Spacer(Modifier.height(8.dp))
            InkAnswers("Stay", "stay", { leaving = false }, "Leave", "confirm_leave") { leaving = false; onLeft(); actions.leaveGroup() }
        }
    }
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
        about = if (riding) "You keep riding with this group. You can switch to the new one in Settings, Groups, after the ride."
        else "You stay in your other groups, and can switch between them in Settings, Groups, before a ride.",
    )
    joiner.problem?.let { InkNote(it, Modifier.padding(bottom = 12.dp).testTag("link_problem"), color = ink().word) }
    Spacer(Modifier.height(8.dp))
    InkPair(
        { InkBar("Not now", "link_not_now", modifier = it, onClick = onClose) },
        { InkBar(if (joiner.busy) "One moment…" else "Join", "link_join", Bar.MAIN, it, enabled = !joiner.busy) { joiner.join() } },
    )
}
