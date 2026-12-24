package app.convoy

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/*
 * Pages over the map: Settings, the route, past rides. A back arrow, one big heading or number, and everything under it
 * scrolls along. What there is to do stays at the bottom, as one bar.
 */

/** @param foot stays at the bottom, above the keyboard; what scrolls fades out behind it */
@Composable
internal fun InkPage(tag: String, foot: (@Composable ColumnScope.() -> Unit)? = null, content: @Composable () -> Unit) {
    val ink = ink()
    BoxWithConstraints(
        Modifier.fillMaxSize().background(ink.land).pointerInput(Unit) {}.testTag(tag), // what's underneath doesn't get the taps
    ) {
        val sizes = remember(maxWidth, maxHeight) { InkSizes.of(maxWidth, maxHeight) }
        CompositionLocalProvider(LocalInkSizes provides sizes) {
            Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
                Box(Modifier.weight(1f)) {
                    content()
                    if (foot != null) Box(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(36.dp).background(Brush.verticalGradient(listOf(ink.land.copy(alpha = 0f), ink.land))),
                    )
                }
                foot?.let { Column(Modifier.navigationBarsPadding().padding(start = sizes.side, end = sizes.side, bottom = sizes.below), content = it) }
            }
        }
    }
}

/** [InkPage] with everything in one column. */
@Composable
internal fun InkColumnPage(
    tag: String, onBack: () -> Unit, corner: (@Composable () -> Unit)? = null, foot: (@Composable ColumnScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit,
) = InkPage(tag, foot) {
    val scrolled = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
    Column((if (foot == null) scrolled.navigationBarsPadding() else scrolled).padding(horizontal = LocalInkSizes.current.side).padding(bottom = if (foot == null) 24.dp else 40.dp)) {
        InkBack(onBack, corner = corner)
        content()
    }
}

/** The back arrow, and a word at the other end. Large enough for a glove: some of these open during a ride. */
@Composable
internal fun InkBack(onBack: () -> Unit, tag: String = "back", corner: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(bottom = if (LocalInkSizes.current.small) 6.dp else 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.offset(x = (-18).dp).size(64.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onBack).testTag(tag), contentAlignment = Alignment.Center,
        ) { Icon(painterResource(Ic.back), "Back", tint = ink().ink, modifier = Modifier.size(28.dp)) }
        Spacer(Modifier.weight(1f))
        corner?.invoke()
    }
}

/** What the lines under it are about. [first]: right under the page's heading. */
@Composable
internal fun InkSection(title: String, first: Boolean = false) = InkNote(title, Modifier.padding(top = if (first) 0.dp else 30.dp, bottom = 6.dp))

/** A line with a word at its end that says what tapping it does: "Open", "Fix". All of the line reacts. */
@Composable
internal fun InkRow(
    title: String, about: String?, word: String? = null, tag: String = "", wordColor: Color = ink().ink, aboutColor: Color = ink().muted, enabled: Boolean = true,
    /** How [about] starts, in black. */ aboutStart: String? = null, onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().line((if (onClick != null) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick) else Modifier).testTag(tag)).heightIn(min = 68.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(title, style = InkText.item, color = ink().ink)
            about?.let { if (aboutStart != null) InkNote(startingWith(aboutStart, ink().ink, it)) else InkNote(it, color = aboutColor) }
        }
        word?.let { Text(it, style = InkText.item.copy(fontWeight = FontWeight(500)), color = if (enabled) wordColor else ink().muted) }
    }
}
