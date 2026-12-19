package app.convoy

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlin.math.min

/*
 * What the Ink screens are made of: a few sizes of Geist, buttons that are a word, and one big number.
 */

internal object InkText {
    val CORNER = RoundedCornerShape(22.dp)

    /** On a bar or a pill. */
    val button = TextStyle(fontFamily = Geist, fontWeight = FontWeight(550), fontSize = 20.sp, lineHeight = 24.sp, letterSpacing = (-0.02).em)
    /** Large, and to be tapped by itself. */
    val word = TextStyle(fontFamily = Geist, fontWeight = FontWeight(500), letterSpacing = (-0.04).em)
    val plain = TextStyle(fontFamily = Geist, fontWeight = FontWeight(450), fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.01).em)
    val small = plain.copy(fontWeight = FontWeight(550), letterSpacing = (-0.02).em)
}

/** A button that's only a word. */
@Composable
internal fun InkWord(label: String, tag: String, color: Color, style: TextStyle, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(Modifier.clip(InkText.CORNER).clickable(onClick = onClick).heightIn(min = 56.dp).then(modifier).testTag(tag), contentAlignment = Alignment.CenterStart) {
        Text(label, style = style, color = color, maxLines = 1, softWrap = false)
    }
}

@Composable
internal fun InkPill(label: String, tag: String, height: Dp, color: Color, onColor: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = CircleShape, color = color, contentColor = onColor, modifier = modifier.height(height).testTag(tag)) {
        Centred { Text(label, style = InkText.button, maxLines = 1) }
    }
}

/** The one thing to do: as wide as the screen. */
@Composable
internal fun InkBar(label: String, tag: String, color: Color, onColor: Color, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = InkText.CORNER, color = color, contentColor = onColor, modifier = Modifier.fillMaxWidth().height(HALT_HEIGHT).testTag(tag)) {
        Centred { Text(label, style = InkText.button.copy(fontSize = 28.sp, lineHeight = 32.sp, fontWeight = FontWeight(600), letterSpacing = (-0.03).em), maxLines = 1) }
    }
}

@Composable
internal fun Centred(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }

/** How high Geist's figures and capitals are, as a share of its size. */
private const val CAP = 0.72f

/** A number as large as the design has it, or as large as fits. It's big enough not to grow with the phone's text size. */
@Composable
internal fun BigText(big: String, unit: String?, size: Dp, unitSize: Dp, color: Color, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        fun bigStyle(s: Dp) = with(density) {
            TextStyle(
                fontFamily = Geist, fontWeight = FontWeight(if (unit == null) 500 else 450), fontSize = s.toSp(), letterSpacing = (-0.06).em,
            )
        }
        fun unitStyle(s: Dp) = with(density) { TextStyle(fontFamily = Geist, fontWeight = FontWeight(500), fontSize = s.toSp(), letterSpacing = (-0.02).em) }
        val fits = remember(big, unit, size, constraints.maxWidth, density) {
            val wide = measurer.measure(big, bigStyle(size), maxLines = 1, softWrap = false).size.width +
                (unit?.let { measurer.measure(it, unitStyle(unitSize), maxLines = 1).size.width + with(density) { 8.dp.toPx() } } ?: 0f)
            min(1f, constraints.maxWidth / wide * 0.98f)
        }
        // Exactly as high as the figures: the room a font keeps above and below them is a lot at this size.
        Row(
            Modifier.layout { row, room ->
                val placed = row.measure(room)
                val figures = (size * fits * CAP).roundToPx()
                layout(placed.width, figures) { placed.place(0, figures - placed[FirstBaseline]) }
            },
        ) {
            Text(big, style = bigStyle(size * fits), color = color, maxLines = 1, softWrap = false, modifier = Modifier.alignByBaseline().testTag("big"))
            unit?.let {
                Spacer(Modifier.width(2.dp))
                Text(it, style = unitStyle(unitSize * fits.coerceAtLeast(0.8f)), color = color, maxLines = 1, softWrap = false, modifier = Modifier.alignByBaseline())
            }
        }
    }
}
