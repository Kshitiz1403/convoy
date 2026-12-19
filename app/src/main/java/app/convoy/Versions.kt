package app.convoy

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Someone in the group and the Convoy they have. [version] null: one from before 0.23.0, which didn't say. */
data class Member(val uid: String, val name: String, val version: String?, val me: Boolean)

/**
 * Not everyone in the group has the same Convoy. [newest]: the one to have.
 *
 * Phones only understand what their version knows: a friend without stops doesn't see them, and one from before
 * road calls doesn't hear those.
 */
data class VersionCheck(val newest: String, val members: List<Member>) {
    fun behind(m: Member) = m.version != newest
    val iAmBehind: Boolean get() = members.any { it.me && behind(it) }
    val friendsBehind: List<String> get() = members.filter { !it.me && behind(it) }.map { it.name }

    /** Who has what: the same again needn't be shown again. */
    val signature: String get() = members.map { "${it.uid}=${it.version}" }.sorted().joinToString(",")

    companion object {
        /** Someone who hasn't opened Convoy for longer is probably not coming along. */
        private const val AROUND_MS = 14 * 24 * 60 * 60_000L

        /**
         * Null if everyone has the same.
         *
         * @param latest the newest one published, if this phone has looked
         */
        fun of(mine: String, myId: String?, myName: String, riders: Map<String, Rider>, latest: String?, now: Long): VersionCheck? {
            val friends = riders.values
                .filter { it.uid != myId && now - maxOf(it.ts, it.seen) < AROUND_MS && !it.name.equals(myName, ignoreCase = true) }
                // After a reinstall someone is there twice: the one heard from last is them.
                .groupBy { it.name.lowercase() }.values.map { same -> same.maxBy { maxOf(it.ts, it.seen) } }
                .sortedBy { it.name }
            if (friends.all { it.version == mine }) return null
            val newest = (friends.mapNotNull { it.version } + mine + listOfNotNull(latest)).maxWith(Version::compare)
            return VersionCheck(newest, listOf(Member(myId ?: "me", myName, mine, me = true)) + friends.map { Member(it.uid, it.name, it.version, me = false) })
        }

        /** To send to friends who are behind. */
        fun shareText(newest: String) =
            "Let's all have the same Convoy before we ride. Open it and tap \"Convoy $newest is out\" on the map, " +
                "or get it here: https://github.com/Kshitiz1403/convoy/releases/latest"
    }
}

/** Before a ride: who's behind, and what to do about it. The ride can start anyway. */
@Composable
internal fun ColumnScope.VersionCard(
    check: VersionCheck,
    /** Null: there's no update to be had right now. */
    onUpdate: (() -> Unit)?,
    onAsk: () -> Unit,
    onStart: () -> Unit,
    onClose: () -> Unit,
) {
    val ink = ink()
    CardHeader(title = "Not everyone has the same Convoy", titleTag = "version_card", about = "The newest is ${check.newest}", onClose = onClose, long = true)
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        for (m in check.members) {
            val behind = check.behind(m)
            InkLine(
                if (m.me) "You" else m.name, m.version ?: "An older one", null, "version_${m.name}", // which one, it doesn't say
                note = if (behind) "Needs an update" else "Up to date", noteColor = if (behind) ink.word else ink.muted,
            )
        }
        InkNote("An older Convoy can miss stops, calls or trails. Updating isn't possible during a ride.", Modifier.padding(top = 7.dp, bottom = LocalInkSizes.current.aboveHalt))
    }
    if (check.iAmBehind && onUpdate != null) {
        InkBar("Update mine", "version_update", height = 64.dp, onClick = onUpdate)
        Spacer(Modifier.height(10.dp))
    }
    if (check.friendsBehind.isNotEmpty()) {
        InkBar("Ask ${if (check.friendsBehind.size <= 2) StopText.names(check.friendsBehind) else "them"} to update", "version_ask", height = 64.dp, onClick = onAsk)
        Spacer(Modifier.height(10.dp))
    }
    InkBar("Start ride anyway", "version_start", Bar.MAIN, onClick = onStart)
}
