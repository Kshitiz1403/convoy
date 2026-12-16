package app.convoy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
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
    color: (String) -> Color,
    /** Null: there's no update to be had right now. */
    onUpdate: (() -> Unit)?,
    onAsk: () -> Unit,
    onStart: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val signals = LocalSignals.current
    CardHeader(
        title = "Not everyone has the same Convoy", titleTag = "version_card", about = "The newest is ${check.newest}", onClose = onClose,
    ) { Badge(Ic.update, colors.primary, colors.onPrimary) }
    Surface(Modifier.weight(1f, fill = false).fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = colors.surfaceContainer) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            for (m in check.members) {
                val behind = check.behind(m)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("version_${m.name}")) {
                    Avatar(m.name, color(m.uid), 36.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (m.me) "You" else m.name, style = MaterialTheme.typography.titleSmall)
                        Text(
                            m.version ?: "An older one", // which one, it doesn't say
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                        )
                    }
                    if (behind) Text("Needs an update", style = MaterialTheme.typography.labelLarge, color = colors.error)
                    else Icon(painterResource(Ic.check), "Up to date", tint = signals.go, modifier = Modifier.size(24.dp))
                }
            }
        }
    }
    Text(
        "An older Convoy can miss stops, calls or trails from the others. Best sorted before you set off: updating isn't possible during a ride.",
        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp, bottom = 14.dp),
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (check.iAmBehind && onUpdate != null) {
            Button(onClick = onUpdate, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().height(56.dp).testTag("version_update")) {
                Icon(painterResource(Ic.update), null, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text("Update mine", style = MaterialTheme.typography.titleMedium)
            }
        }
        if (check.friendsBehind.isNotEmpty()) {
            FilledTonalButton(onClick = onAsk, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().height(56.dp).testTag("version_ask")) {
                Icon(painterResource(Ic.share), null, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text("Ask ${if (check.friendsBehind.size <= 2) StopText.names(check.friendsBehind) else "them"} to update", style = MaterialTheme.typography.titleMedium)
            }
        }
        Button(
            onClick = onStart, shape = MaterialTheme.shapes.medium,
            colors = ButtonDefaults.buttonColors(containerColor = signals.go, contentColor = signals.onGo),
            modifier = Modifier.fillMaxWidth().height(56.dp).testTag("version_start"),
        ) {
            Icon(painterResource(Ic.start), null, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(8.dp))
            Text("Start ride anyway", style = MaterialTheme.typography.titleMedium)
        }
    }
}
