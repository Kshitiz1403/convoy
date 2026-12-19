package app.convoy

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp

/** Everything selected, so typing replaces a number that was filled in. */
private fun filledIn(km: Int?) = km?.toString().orEmpty().let { TextFieldValue(it, TextRange(0, it.length)) }

/** A number of whole kilometres. */
@Composable
internal fun KmField(
    value: TextFieldValue, onChange: (TextFieldValue) -> Unit, label: String, tag: String,
    modifier: Modifier = Modifier, error: Boolean = false, last: Boolean = true, onDone: () -> Unit = {},
) = InkField(
    value, { v -> onChange(if (v.text.all { it.isDigit() } && v.text.length <= OdometerText.MAX_DIGITS) v else value) }, label, tag, modifier, unit = "km", error = error,
    keyboard = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = if (last) ImeAction.Done else ImeAction.Next), onDone = onDone,
)

/** A ride has started: what does the odometer say? [guess]: what it should be, from the last reading and what's been ridden since. */
@Composable
internal fun ColumnScope.OdometerStartCard(guess: Int?, onSave: (Int) -> Unit, onSkip: () -> Unit) {
    var typed by remember { mutableStateOf(filledIn(guess)) }
    val km = OdometerText.parse(typed.text)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    CardHeader(title = "Odometer", titleTag = "odo_start_card", about = "At the start. Your ride is already running.", onClose = onSkip)
    KmField(typed, { typed = it }, "It says", "odo_start", Modifier.fillMaxWidth().focusRequester(focus)) { km?.let(onSave) }
    InkNote(
        if (guess != null && km == guess) "Filled in from your last reading and what you've ridden with Convoy since." else "You can also add it after the ride.",
        Modifier.padding(top = 12.dp, bottom = LocalInkSizes.current.gap),
    )
    InkPair(
        { InkBar("Not this time", "odo_skip", modifier = it, onClick = onSkip) },
        { InkBar("Save", "odo_save", Bar.MAIN, it, enabled = km != null) { km?.let(onSave) } },
    )
}

/**
 * The odometer before and after one of my rides: right after it, or to put it right later.
 *
 * @param guessEnd what it should say after the ride, filled in if there's no reading yet
 * @param asking whether the rider is asked at the start and end of each ride
 */
@Composable
internal fun ColumnScope.RideOdometerCard(
    start: Int?, end: Int?, guessEnd: Int?, distanceM: Double, asking: Boolean,
    onAsking: (Boolean) -> Unit, onSave: (Int?, Int?) -> Unit, onClose: () -> Unit,
) {
    val ink = ink()
    var first by remember { mutableStateOf(TextFieldValue(start?.toString().orEmpty())) }
    var second by remember { mutableStateOf(filledIn(end ?: guessEnd)) }
    val from = OdometerText.parse(first.text)
    val to = OdometerText.parse(second.text)
    val problem = OdometerText.problem(from, to)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun save() { if (problem == null) onSave(from, to) }

    CardHeader(title = "Odometer", titleTag = "odo_card", about = "Before and after this ride", onClose = onClose)
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        InkPair(
            { KmField(first, { first = it }, "Start", "odo_start", it, error = problem != null, last = false) },
            { KmField(second, { second = it }, "End", "odo_end", it.focusRequester(focus), error = problem != null) { save() } },
        )
        val doubt = OdometerText.doubt(from, to, distanceM)
        InkNote(
            problem ?: doubt
                ?: if (end == null && guessEnd != null && to == guessEnd) "The end is Convoy's guess. Change it if your bike says something else."
                else "Saved with the ride. Your group can see it.",
            Modifier.padding(top = 12.dp).testTag("odo_note"), color = if (problem != null || doubt != null) ink.word else ink.muted,
        )
        InkSwitch("Ask me every ride", "At the start and the end", asking, "odo_asking", Modifier.padding(vertical = 6.dp)) { onAsking(it) }
    }
    InkBar("Save", "odo_save", Bar.MAIN, enabled = problem == null && (from != start || to != end), onClick = ::save)
}

/** On a past ride's page: "Odometer 24,318 → 24,401 km". [onClick] null: not mine to change. */
@Composable
internal fun OdometerRow(range: String?, onClick: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = if (onClick != null) 40.dp else 0.dp).testTag("ride_odometer"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(Ic.odometer), null, tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(
            range?.let { "Odometer $it" } ?: "Add an odometer reading",
            style = MaterialTheme.typography.bodyMedium, color = if (range != null) colors.onSurface else colors.primary, modifier = Modifier.weight(1f),
        )
        if (onClick != null && range != null) Icon(painterResource(Ic.edit), "Change", tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
    }
}
