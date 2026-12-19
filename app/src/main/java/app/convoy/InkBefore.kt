package app.convoy

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Before a ride it's the riding screen already: the same number in the same place, with Start ride where Halt will be.
 * Added are who's here, and when we'd get to the end of it all.
 */

/** What there is before a ride, besides where to. */
internal class Before(
    val code: String,
    val friends: List<Rider>,
    /** After the next place: "Lonavala at 12:36 PM, 3 stops". Null if that's all there is. */
    val then: String?,
    /** A ride or the whole group can be followed on a web page. */
    val followed: Boolean,
    val start: () -> Unit,
    val pastRides: () -> Unit,
    val friend: (Rider) -> Unit,
    /** Send the group's link. */
    val invite: () -> Unit,
)

/** Everyone in the group: a black circle is riding, an outline isn't. Tapping one opens their card. */
@Composable
internal fun WhoIsHere(b: Before, ink: Ink) {
    if (b.friends.isEmpty()) {
        Column(
            Modifier.padding(bottom = 14.dp).clip(InkText.CORNER).clickable(onClick = b.invite).fillMaxWidth().heightIn(min = 56.dp).testTag("invite"),
            verticalArrangement = Arrangement.Center,
        ) {
            Text("No friends here yet", style = InkText.plain, color = ink.muted)
            Text("Send them ${b.code}", style = InkText.small, color = ink.ink)
        }
        return
    }
    val riding = b.friends.filter { it.riding }
    Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        // Larger to tap than to see.
        FlowRow(Modifier.offset(x = (-7).dp)) {
            for (f in b.friends) Box(
                Modifier.size(48.dp).clip(CircleShape).clickable { b.friend(f) }.semantics { contentDescription = f.name }.testTag("rider_${f.name}"),
                contentAlignment = Alignment.Center,
            ) { InkInitial(f.name, 34.dp, filled = f.riding) }
        }
        Text(
            when {
                riding.isEmpty() -> "Not riding"
                riding.size == b.friends.size && riding.size > 1 -> "All riding"
                else -> "${StopText.names(riding.map { it.name })} ${if (riding.size == 1) "is" else "are"} riding"
            },
            style = InkText.plain, color = ink.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("who_rides"),
        )
    }
}

/** A friend, as on the map. */
@Composable
internal fun InkInitial(name: String, size: Dp, filled: Boolean = true) {
    val ink = ink()
    Box(
        Modifier.size(size).then(if (filled) Modifier.background(ink.ink, CircleShape) else Modifier.background(ink.land, CircleShape).border(2.dp, ink.muted, CircleShape)),
        contentAlignment = Alignment.Center,
    ) {
        val text = (size.value / 2).sp
        Text(name.take(1).uppercase(), style = InkText.plain.copy(fontSize = text, lineHeight = text, fontWeight = FontWeight(600)), color = if (filled) ink.land else ink.muted)
    }
}

/** Above the map: something to know, and at most one thing to do about it. Every notice looks like this. */
@Composable
internal fun InkNotice(
    title: String, about: String?, tag: String,
    onClick: (() -> Unit)? = null,
    /** A word to tap: "Done". */
    action: String? = null, actionTag: String = "", onAction: () -> Unit = {},
    onClose: (() -> Unit)? = null, closeTag: String = "", @DrawableRes closeIcon: Int = Ic.close,
    more: @Composable ColumnScope.() -> Unit = {},
) {
    val ink = ink()
    val body: @Composable () -> Unit = {
        Row(Modifier.heightIn(min = 64.dp).padding(start = 20.dp, end = if (onClose != null || action != null) 4.dp else 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
                Text(title, style = InkText.small, color = ink.ink)
                about?.let { Text(it, style = InkText.plain, color = ink.muted) }
                more()
            }
            action?.let { InkWord(it, actionTag, ink.ink, InkText.small, Modifier.padding(horizontal = 14.dp), onClick = onAction) }
            onClose?.let {
                Box(Modifier.size(56.dp).clip(CircleShape).clickable(onClick = it).testTag(closeTag), contentAlignment = Alignment.Center) {
                    Icon(painterResource(closeIcon), "Not now", tint = ink.ink)
                }
            }
        }
    }
    val modifier = Modifier.fillMaxWidth().testTag(tag)
    if (onClick != null) Surface(onClick = onClick, shape = InkText.CORNER, color = ink.tint, contentColor = ink.ink, modifier = modifier, content = body)
    else Surface(shape = InkText.CORNER, color = ink.tint, contentColor = ink.ink, modifier = modifier, content = body)
}
