package app.convoy

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import kotlin.math.min

/*
 * What the Ink screens are made of: one big number or heading, grey lines, words to tap, and one black bar for the likeliest
 * next step. Sizes are the design's, on a phone 411 wide; smaller on a small one.
 */

internal object InkText {
    val CORNER = RoundedCornerShape(22.dp)

    /** On a bar or a pill. */
    val button = TextStyle(fontFamily = Geist, fontWeight = FontWeight(550), fontSize = 20.sp, lineHeight = 24.sp, letterSpacing = (-0.02).em)
    /** Large, and to be tapped by itself. */
    val word = TextStyle(fontFamily = Geist, fontWeight = FontWeight(500), letterSpacing = (-0.04).em)
    val plain = TextStyle(fontFamily = Geist, fontWeight = FontWeight(450), fontSize = 17.sp, lineHeight = 23.sp, letterSpacing = (-0.01).em)
    val small = plain.copy(fontWeight = FontWeight(550), letterSpacing = (-0.02).em)
    /** Who a line of a list is about. */
    val item = TextStyle(fontFamily = Geist, fontWeight = FontWeight(550), fontSize = 20.sp, lineHeight = 25.sp, letterSpacing = (-0.025).em)
    val value = TextStyle(fontFamily = Geist, fontWeight = FontWeight(450), fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = (-0.04).em)
}

internal class InkSizes(val small: Boolean, /** For a card above Halt, which stays the biggest button there is. */ val overHalt: Boolean = false) {
    val side = 24.dp
    val round = if (small) 64.dp else 72.dp
    val number = if (small) 84.dp else 112.dp
    /** "1:20" is as wide as the rest of the row allows. */
    val hours = if (small) 76.dp else 96.dp
    val unit = if (small) 24.dp else 28.dp
    val ask = if (small) 44.dp else 60.dp
    val underNumber = if (small) 14.dp else 20.dp
    val aboveHalt = if (small) 16.dp else 26.dp
    /** More for a card: its buttons are as wide as Halt, so a slip anywhere along them counts. */
    val aboveHaltCard = if (small) 20.dp else 32.dp
    val below = if (small) 12.dp else 16.dp
    val headline = if (small) 44.dp else 60.dp
    val name = if (small) 24.sp else 28.sp
    val word = if (small) 26.sp else 30.sp
    val row = if (small) 56.dp else 58.dp
    val aboveLast = if (small) 10.dp else 26.dp
    val bar = if (small || overHalt) 64.dp else 76.dp
    /** Between parts of a card. */
    val gap = if (small) 10.dp else 14.dp
    val numberStays = !small

    fun numberFor(big: String) = if (':' in big) hours else number

    companion object {
        fun of(width: Dp, height: Dp) = InkSizes(small = height < 740.dp || width < 380.dp)
    }
}

internal val LocalInkSizes = staticCompositionLocalOf { InkSizes(small = false) }

internal val HALT_HEIGHT = 76.dp

/** How far Halt's upper edge is from the bottom of the screen. */
@Composable
internal fun InkSizes.haltTop(): Dp = HALT_HEIGHT + below + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

// --- the one big thing ---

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
                // And the first one starts where the text below it does.
                layout(placed.width, figures) { placed.place(-(size * fits * 0.035f).roundToPx(), figures - placed[FirstBaseline]) }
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

/** A few words, as large as fit. */
@Composable
internal fun InkHeading(text: String, tag: String, modifier: Modifier = Modifier, lines: Int = 3, color: Color = ink().ink, size: Dp = LocalInkSizes.current.headline) {
    val largest = with(LocalDensity.current) { size.toSp() }
    BasicText(
        text,
        style = TextStyle(fontFamily = Geist, fontWeight = FontWeight(500), letterSpacing = (-0.055).em, lineHeight = 0.98.em, color = color),
        maxLines = lines, overflow = TextOverflow.Ellipsis,
        autoSize = TextAutoSize.StepBased(minFontSize = 30.sp, maxFontSize = if (largest > 30.sp) largest else 31.sp, stepSize = 2.sp),
        modifier = modifier.offset(x = (-2).dp).heightIn(max = size * 2.4f).testTag(tag),
    )
}

/** Under a big number: whose or what it is. */
@Composable
internal fun InkName(text: String, tag: String, modifier: Modifier = Modifier, color: Color = ink().ink, lines: Int = 2) {
    val size = LocalInkSizes.current.name
    Text(
        text, style = InkText.word.copy(fontSize = size, lineHeight = size * 1.1f), color = color, maxLines = lines, overflow = TextOverflow.Ellipsis,
        modifier = modifier.testTag(tag),
    )
}

@Composable
internal fun InkNote(text: String, modifier: Modifier = Modifier, color: Color = ink().muted) = Text(text, style = InkText.plain, color = color, modifier = modifier)

@Composable
internal fun InkNote(text: AnnotatedString, modifier: Modifier = Modifier) = Text(text, style = InkText.plain, color = ink().muted, modifier = modifier)

/** Grey text that starts with something in another colour. */
internal fun startingWith(start: String, color: Color, rest: String): AnnotatedString = buildAnnotatedString {
    withStyle(SpanStyle(color = color)) { append(start) }
    append(rest)
}

// --- things to tap ---

internal enum class Bar { /** The likeliest next step: one on each screen. */ MAIN, QUIET, HALT }

/** As wide as it's given, and high enough for a glove. [value]: at its end, what it's about. */
@Composable
internal fun InkBar(
    label: String, tag: String, bar: Bar = Bar.QUIET, modifier: Modifier = Modifier.fillMaxWidth(), height: Dp = LocalInkSizes.current.bar,
    value: String? = null, /** Start ride, Halt, Call 112. */ large: Boolean = false, enabled: Boolean = true, onClick: () -> Unit,
) {
    val ink = ink()
    val (color, on) = when (bar) {
        // During a friend's halt everything is red, and only Halt is white.
        Bar.MAIN -> if (LocalInkSizes.current.overHalt && LocalMapAlarm.current) ink.tint to ink.ink else ink.ink to ink.land
        Bar.QUIET -> ink.tint to ink.ink
        Bar.HALT -> ink.halt to ink.onHalt
    }
    Surface(onClick = onClick, enabled = enabled, shape = InkText.CORNER, color = color, contentColor = on, modifier = modifier.heightIn(min = height).alpha(if (enabled) 1f else 0.4f).testTag(tag)) {
        val style = if (large) InkText.button.copy(fontSize = 28.sp, lineHeight = 32.sp, fontWeight = FontWeight(600), letterSpacing = (-0.03).em) else InkText.button
        Row(Modifier.heightIn(min = height).padding(horizontal = if (value != null) 24.dp else 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Text(label, style = style, maxLines = if (value != null) 1 else 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
            if (value != null) Text(
                value, style = InkText.plain, color = on.copy(alpha = 0.82f), textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 12.dp),
            )
        }
    }
}

/** Two bars next to each other, the likelier one on the right. */
@Composable
internal fun InkPair(left: @Composable (Modifier) -> Unit, right: @Composable (Modifier) -> Unit) =
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { left(Modifier.weight(1f)); right(Modifier.weight(1f)) }

/** A whole line that reacts. What lights up is a little wider than the text, so that its round corners don't cut into it. */
internal fun Modifier.line(act: Modifier): Modifier = layout { line, room ->
    val extra = 12.dp.roundToPx()
    val placed = line.measure(room.offset(horizontal = 2 * extra))
    layout(placed.width - 2 * extra, placed.height) { placed.place(-extra, 0) }
}.clip(InkText.CORNER).then(act).padding(horizontal = 12.dp)

/** A button that's only a word. */
@Composable
internal fun InkWord(
    label: String, tag: String, color: Color = ink().ink, style: TextStyle = InkText.small, modifier: Modifier = Modifier, enabled: Boolean = true,
    /** Outlined like the names on it, so roads and labels don't run through it. */ onMap: Boolean = false, onClick: () -> Unit,
) {
    Box(Modifier.clip(InkText.CORNER).clickable(enabled = enabled, role = Role.Button, onClick = onClick).heightIn(min = 56.dp).then(modifier).testTag(tag), contentAlignment = Alignment.CenterStart) {
        if (onMap) Outlined(label, style, color, ink().land) else Text(label, style = style, color = if (enabled) color else color.copy(alpha = 0.4f), maxLines = 1, softWrap = false)
    }
}

/** Words in a row, from edge to edge; on two lines if they don't fit. They line up with the text above, and are larger to tap. */
@Composable
internal fun InkWords(modifier: Modifier = Modifier, words: @Composable () -> Unit) =
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { words() }

@Composable
internal fun InkPill(label: String, tag: String, height: Dp, color: Color, onColor: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = CircleShape, color = color, contentColor = onColor, modifier = modifier.height(height).testTag(tag)) {
        Centred { Text(label, style = InkText.button, maxLines = 1) }
    }
}

@Composable
internal fun InkCircle(label: String, tag: String, onClick: () -> Unit) {
    val ink = ink()
    Surface(onClick = onClick, shape = CircleShape, color = ink.tint, contentColor = ink.ink, modifier = Modifier.size(LocalInkSizes.current.round).testTag(tag)) {
        Centred { Text(label, style = inACircle(), maxLines = 1) }
    }
}

/** A large word to pick, with what it means at the end of the line. */
@Composable
internal fun InkChoice(
    label: String, note: String?, tag: String, style: TextStyle = InkText.word.copy(fontSize = LocalInkSizes.current.word), height: Dp = 64.dp,
    noteStyle: TextStyle = InkText.plain, noteColor: Color = ink().muted, enabled: Boolean = true, onClick: () -> Unit,
) {
    BoxWithConstraints(
        Modifier.fillMaxWidth().clip(InkText.CORNER).clickable(enabled = enabled, role = Role.Button, onClick = onClick).alpha(if (enabled) 1f else 0.4f).testTag(tag),
    ) {
        val word = if (note == null) maxWidth else maxWidth * 0.65f
        Row(Modifier.fillMaxWidth().heightIn(min = height), verticalAlignment = Alignment.CenterVertically) {
            // The word itself counts; what's beside it takes the room that's left.
            Text(label, style = style, color = ink().ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = word))
            if (note != null) Text(
                note, style = noteStyle, color = noteColor, textAlign = TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 16.dp).weight(1f),
            )
        }
    }
}

/** One of two ways, as words: the other one is grey. */
@Composable
internal fun InkTabs(modifier: Modifier = Modifier, tabs: List<Triple<String, String, Boolean>>, onPick: (Int) -> Unit) {
    val ink = ink()
    val size = LocalInkSizes.current.word
    Row(modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(26.dp)) {
        tabs.forEachIndexed { i, (label, tag, selected) ->
            Box(
                // Picked during a ride too.
                Modifier.heightIn(min = 64.dp).selectable(selected, remember { MutableInteractionSource() }, indication = null, role = Role.RadioButton) { onPick(i) }.testTag(tag),
                contentAlignment = Alignment.Center,
            ) { Text(label, style = InkText.word.copy(fontSize = size, lineHeight = size * 1.15f), color = if (selected) ink.ink else ink.muted, maxLines = 1) }
        }
    }
}

/** A line of a list: who or what, something about it in grey, and its value at the end. */
@Composable
internal fun InkLine(title: String, about: String?, value: String?, tag: String, note: String? = null, noteColor: Color = ink().muted, aboutColor: Color = ink().muted) {
    val ink = ink()
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = InkText.item, color = ink.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            about?.let { Text(it, style = InkText.plain, color = aboutColor) }
        }
        value?.let { Text(it, style = InkText.value, color = ink.ink, maxLines = 1, modifier = Modifier.padding(start = 12.dp)) }
        note?.let { Text(it, style = InkText.plain, color = noteColor, textAlign = TextAlign.End, modifier = Modifier.padding(start = 12.dp)) }
    }
}

/** A large word to pick, with what it means under it. */
@Composable
internal fun InkExplained(label: String, about: String, tag: String, color: Color = ink().ink, enabled: Boolean = true, onClick: () -> Unit) {
    val size = LocalInkSizes.current.word
    Column(
        Modifier.fillMaxWidth().line(Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick).testTag(tag)).alpha(if (enabled) 1f else 0.4f).heightIn(min = 96.dp).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(label, style = InkText.word.copy(fontSize = size, lineHeight = size * 1.25f), color = color)
        InkNote(about)
    }
}

/** On or Off, as a word at the end of the line. All of the line switches it. */
@Composable
internal fun InkSwitch(
    title: String, about: String?, on: Boolean, tag: String, modifier: Modifier = Modifier, /** Or whatever else it can be. */ words: Pair<String, String> = "On" to "Off",
    onChange: (Boolean) -> Unit,
) {
    val ink = ink()
    Row(
        modifier.fillMaxWidth().line(Modifier.toggleable(on, role = Role.Switch, onValueChange = onChange).testTag(tag)).heightIn(min = 68.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = InkText.item, color = ink.ink)
            about?.let { InkNote(it) }
        }
        Text(if (on) words.first else words.second, style = InkText.item.copy(fontWeight = FontWeight(500)), color = if (on) ink.ink else ink.muted, modifier = Modifier.padding(start = 16.dp))
    }
}

/** A few short words to pick one from; the others are grey. [options]: the word, its tag, and whether it's the one. */
@Composable
internal fun InkOptions(options: List<Triple<String, String, Boolean>>, modifier: Modifier = Modifier, onPick: (Int) -> Unit) {
    FlowRow(modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(24.dp)) { Options(options, onPick) }
}

/** The same on one line that slides sideways, from edge to edge: where a second line would take room from the map. */
@Composable
internal fun InkOptionsLine(options: List<Triple<String, String, Boolean>>, modifier: Modifier = Modifier, onPick: (Int) -> Unit) {
    Row(
        modifier.selectableGroup().horizontalScroll(rememberScrollState()).padding(horizontal = LocalInkSizes.current.side),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) { Options(options, onPick) }
}

@Composable
private fun Options(options: List<Triple<String, String, Boolean>>, onPick: (Int) -> Unit) {
    val ink = ink()
    options.forEachIndexed { i, (label, tag, selected) ->
        Box(
            Modifier.heightIn(min = 56.dp).selectable(selected, remember { MutableInteractionSource() }, indication = null, role = Role.RadioButton) { onPick(i) }.testTag(tag),
            contentAlignment = Alignment.Center,
        ) { Text(label, style = InkText.item.copy(fontWeight = FontWeight(if (selected) 600 else 500)), color = if (selected) ink.ink else ink.muted, maxLines = 1) }
    }
}

/** Something to type: what it's for in grey, and what's typed under it. */
@Composable
internal fun InkField(
    value: TextFieldValue, onChange: (TextFieldValue) -> Unit, label: String, tag: String, modifier: Modifier = Modifier.fillMaxWidth(),
    /** Shown while there's nothing typed. */ empty: String = "", unit: String? = null, error: Boolean = false, spacing: TextUnit = (-0.02).em,
    keyboard: KeyboardOptions = KeyboardOptions.Default, onDone: () -> Unit = {}, trailing: (@Composable () -> Unit)? = null, lines: Int = 1,
) {
    val ink = ink()
    val typed = InkText.item.copy(color = if (error) ink.word else ink.ink, letterSpacing = spacing)
    BasicTextField(
        value, onChange, modifier.testTag(tag).semantics { contentDescription = label }, textStyle = typed, singleLine = lines == 1, maxLines = lines, cursorBrush = SolidColor(ink.ink),
        keyboardOptions = keyboard, keyboardActions = KeyboardActions(onDone = { onDone() }, onSend = { onDone() }),
        decorationBox = { field ->
            Row(
                Modifier.clip(InkText.CORNER).background(ink.tint).heightIn(min = 76.dp).padding(start = 20.dp, end = if (trailing != null) 6.dp else 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                    Text(label, style = InkText.plain, color = ink.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clearAndSetSemantics {})
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            if (value.text.isEmpty() && empty.isNotEmpty()) {
                                Text(empty, style = typed.copy(color = ink.muted, fontWeight = FontWeight(450)), maxLines = 1, modifier = Modifier.clearAndSetSemantics {})
                            }
                            field()
                        }
                        unit?.let { Text(it, style = InkText.plain, color = ink.muted, maxLines = 1, modifier = Modifier.clearAndSetSemantics {}) }
                    }
                }
                trailing?.invoke()
            }
        },
    )
}

@Composable
internal fun InkField(
    value: String, onChange: (String) -> Unit, label: String, tag: String, modifier: Modifier = Modifier.fillMaxWidth(), empty: String = "", unit: String? = null,
    error: Boolean = false, spacing: TextUnit = (-0.02).em, keyboard: KeyboardOptions = KeyboardOptions.Default, onDone: () -> Unit = {}, trailing: (@Composable () -> Unit)? = null, lines: Int = 1,
) {
    // Where the cursor is stays here; what's typed belongs to whoever asked, and may come back as something else.
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    val shown = if (field.text == value) field else TextFieldValue(value, TextRange(value.length))
    InkField(shown, { field = it; if (it.text != value) onChange(it.text) }, label, tag, modifier, empty, unit, error, spacing, keyboard, onDone, trailing, lines)
}

/** A short question before something happens: the safe answer is the quiet one, on the left. */
@Composable
internal fun InkAnswers(no: String, noTag: String, onNo: () -> Unit, yes: String, yesTag: String, onYes: () -> Unit) = InkPair(
    { InkBar(no, noTag, modifier = it, onClick = onNo) },
    { InkBar(yes, yesTag, Bar.MAIN, it, onClick = onYes) },
)

/** The top of a card: its [big] thing, with the X level with that, and what's under it. */
@Composable
internal fun InkTop(onClose: () -> Unit, big: @Composable () -> Unit, under: @Composable ColumnScope.() -> Unit = {}) = Column {
    Row {
        Box(Modifier.weight(1f)) { big() }
        // Larger than it looks, for a glove. It takes no height of its own.
        Box(Modifier.height(40.dp).wrapContentHeight(unbounded = true).offset(x = 14.dp, y = 8.dp).size(64.dp).clip(CircleShape).clickable(onClick = onClose).testTag("card_close"), contentAlignment = Alignment.Center) {
            Icon(painterResource(Ic.close), "Close", tint = ink().ink, modifier = Modifier.size(28.dp))
        }
    }
    under()
}

/** A number on a card. */
@Composable
internal fun InkNumber(big: String, unit: String?) {
    val sizes = LocalInkSizes.current
    BigText(big, unit, if (unit == null) sizes.ask else sizes.numberFor(big), sizes.unit, ink().ink)
}

/** As large as the phone's text size makes it, as long as the word still fits in the circle. */
@Composable
internal fun inACircle(): TextStyle = with(LocalDensity.current) { InkText.small.copy(letterSpacing = (-0.02).em, fontSize = minOf(17.sp.toDp(), 19.dp).toSp()) }

@Composable
internal fun Centred(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
