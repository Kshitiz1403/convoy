package app.convoy

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
) {
    OutlinedTextField(
        value = value,
        onValueChange = { v -> onChange(if (v.text.all { it.isDigit() } && v.text.length <= OdometerText.MAX_DIGITS) v else value) },
        label = { Text(label) },
        suffix = { Text("km") },
        isError = error,
        singleLine = true,
        textStyle = MaterialTheme.typography.titleLarge,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = if (last) ImeAction.Done else ImeAction.Next),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = modifier.testTag(tag),
    )
}

@Composable
private fun SaveButton(enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick, enabled = enabled, shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().height(56.dp).testTag("odo_save"),
    ) { Text("Save", style = MaterialTheme.typography.titleMedium) }
}

/** A ride has started: what does the odometer say? [guess]: what it should be, from the last reading and what's been ridden since. */
@Composable
internal fun ColumnScope.OdometerStartCard(guess: Int?, onSave: (Int) -> Unit, onSkip: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var typed by remember { mutableStateOf(filledIn(guess)) }
    val km = OdometerText.parse(typed.text)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    CardHeader(
        title = "Odometer reading", titleTag = "odo_start_card", about = "At the start. Your ride is already running.",
        onClose = onSkip,
    ) { Badge(Ic.odometer, colors.primary, colors.onPrimary) }
    KmField(typed, { typed = it }, "Odometer", "odo_start", Modifier.fillMaxWidth().focusRequester(focus)) { km?.let(onSave) }
    Text(
        if (guess != null && km == guess) "Filled in from your last reading and what you've ridden with Convoy since." else "You can also add it after the ride.",
        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp, bottom = 14.dp),
    )
    SaveButton(enabled = km != null) { km?.let(onSave) }
    TextButton(onClick = onSkip, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp).testTag("odo_skip")) { Text("Not this time") }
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
    val colors = MaterialTheme.colorScheme
    var first by remember { mutableStateOf(TextFieldValue(start?.toString().orEmpty())) }
    var second by remember { mutableStateOf(filledIn(end ?: guessEnd)) }
    val from = OdometerText.parse(first.text)
    val to = OdometerText.parse(second.text)
    val problem = OdometerText.problem(from, to)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun save() { if (problem == null) onSave(from, to) }

    CardHeader(title = "Odometer", titleTag = "odo_card", about = "Before and after this ride", onClose = onClose) {
        Badge(Ic.odometer, colors.primary, colors.onPrimary)
    }
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            KmField(first, { first = it }, "Start", "odo_start", Modifier.weight(1f), error = problem != null, last = false)
            KmField(second, { second = it }, "End", "odo_end", Modifier.weight(1f).focusRequester(focus), error = problem != null) { save() }
        }
        val doubt = OdometerText.doubt(from, to, distanceM)
        Text(
            problem ?: doubt
                ?: if (end == null && guessEnd != null && to == guessEnd) "The end is Convoy's guess. Change it if your bike says something else."
                else "Saved with the ride. Your group can see it.",
            style = MaterialTheme.typography.bodySmall, color = if (problem != null || doubt != null) colors.error else colors.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp).testTag("odo_note"),
        )
        Row(
            Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(MaterialTheme.shapes.small).clickable { onAsking(!asking) }.heightIn(min = 48.dp)
                .testTag("odo_asking"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Ask me at the start and end of every ride", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            Switch(checked = asking, onCheckedChange = null)
        }
    }
    SaveButton(enabled = problem == null && (from != start || to != end), onClick = ::save)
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
