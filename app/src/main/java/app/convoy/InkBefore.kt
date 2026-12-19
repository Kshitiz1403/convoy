package app.convoy

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

/*
 * Before a ride it's the riding screen already: the same number in the same place, with Start ride where Halt will be. The
 * number is for the whole way then, to the end of the route.
 */

/** What there is before a ride, besides where to. */
internal class Before(
    /** When I'd get there, as the clock says it. */
    val arrival: String?,
    val hasRoute: Boolean,
    /** Nobody else in the group yet. */
    val alone: Boolean,
    val start: () -> Unit,
    val pastRides: () -> Unit,
    val open: (RoutePlace) -> Unit,
)

/** Above the map: something to know, and at most one thing to do about it. Every notice looks like this. Tapping the rest of it is [onClick]. */
@Composable
internal fun InkNotice(
    title: String, about: String?, tag: String, onClick: (() -> Unit)? = null,
    /** A word to tap, its tag, and what it does. */
    action: Triple<String, String, () -> Unit>? = null,
    /** The X's tag, and what it does. */
    close: Pair<String, () -> Unit>? = null,
    /** How far along something is: the notice fills up. */
    progress: Float? = null,
) {
    val ink = ink()
    val body: @Composable () -> Unit = {
        Box(Modifier.heightIn(min = 72.dp), contentAlignment = Alignment.CenterStart) {
            progress?.let { Box(Modifier.matchParentSize()) { Box(Modifier.fillMaxHeight().fillMaxWidth(it.coerceIn(0f, 1f)).background(ink.fill)) } }
            Row(Modifier.padding(start = 18.dp, end = if (close != null || action != null) 4.dp else 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
                    Text(title, style = InkText.small.copy(lineHeight = InkText.plain.lineHeight * 0.96f), color = ink.ink)
                    about?.let { Text(it, style = InkText.plain, color = if (progress != null) ink.ink else ink.muted) } // grey is too faint on the filled part
                }
                action?.let { (word, wordTag, then) -> InkWord(word, wordTag, ink.ink, InkText.small, Modifier.padding(horizontal = 12.dp), onClick = then) }
                close?.let { (closeTag, then) ->
                    Box(Modifier.size(52.dp).clip(CircleShape).clickable(onClick = then).testTag(closeTag), contentAlignment = Alignment.Center) {
                        Icon(painterResource(Ic.close), "Not now", tint = ink.ink, modifier = Modifier.size(24.dp))
                    }
                }
            }
        }
    }
    val modifier = Modifier.fillMaxWidth().testTag(tag)
    if (onClick != null) Surface(onClick = onClick, shape = InkText.CORNER, color = ink.tint, contentColor = ink.ink, modifier = modifier, content = body)
    else Surface(shape = InkText.CORNER, color = ink.tint, contentColor = ink.ink, modifier = modifier, content = body)
}
