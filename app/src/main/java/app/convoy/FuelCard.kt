package app.convoy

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

/** Above the edge of the ride panel: "84 km", red when it's getting low, or an invitation to fill it in. */
@Composable
internal fun FuelChip(leftKm: Double?, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val low = leftKm != null && FuelLevel.of(leftKm) > FuelLevel.FINE
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (low) colors.errorContainer else colors.surfaceContainerHigh,
        contentColor = if (low) colors.onErrorContainer else colors.onSurface,
        modifier = Modifier.testTag("fuel"),
    ) {
        Row(Modifier.heightIn(min = 40.dp).padding(start = 10.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(Ic.of(Reason.FUEL)), "Fuel", modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(leftKm?.let { "${FuelText.about(it)} km" } ?: "Set fuel", style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

/**
 * What's in the tank: as litres and mileage, or the range from the bike's own display. Convoy counts it down from there.
 *
 * @param left how far it still goes by Convoy's count; null if not known
 * @param reach whether that's enough to get where the group is going
 * @param friends how far theirs go
 * @param onSave the range in km; and if typed as litres, the mileage, and the size of the tank if it's full
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ColumnScope.FuelCard(
    left: Double?, reach: FuelText.Reach?, friends: String?, byRange: Boolean, kmPerLitre: Double?, tankLitres: Double?,
    onSave: (rangeKm: Double, kmPerLitre: Double?, tankLitres: Double?) -> Unit, onFindPump: () -> Unit, onClose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var ranging by remember { mutableStateOf(byRange) }
    var litres by remember { mutableStateOf("") }
    var mileage by remember { mutableStateOf(kmPerLitre?.let(FuelText::number).orEmpty()) }
    var typedRange by remember { mutableStateOf("") }
    var full by remember { mutableStateOf(false) }
    var added by remember { mutableStateOf(false) }

    val inTank = FuelText.parse(litres)
    val perLitre = FuelText.parse(mileage)
    val range = when {
        ranging -> FuelText.parse(typedRange)
        inTank == null || perLitre == null -> null
        added && left != null -> (left + inTank * perLitre).let { if (tankLitres != null) it.coerceAtMost(maxOf(tankLitres, inTank) * perLitre) else it }
        else -> inTank * perLitre
    }?.takeIf { it in 1.0..MOST_KM }
    fun save() {
        if (range == null) return
        if (ranging) onSave(range, null, null) else onSave(range, perLitre, inTank.takeIf { full })
    }

    CardHeader(
        title = left?.let { "Fuel for about ${FuelText.about(it)} km" } ?: "What's in your tank?", titleTag = "fuel_card",
        about = if (left != null) "Counted down from what you told Convoy" else "Convoy counts it down as you ride", onClose = onClose,
    ) { Badge(Ic.of(Reason.FUEL), colors.primary, colors.onPrimary) }
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (reach != null || friends != null) {
            Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = colors.surfaceContainer) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    reach?.let {
                        Text(
                            it.text, style = MaterialTheme.typography.bodyMedium, color = if (it.enough) colors.onSurface else colors.error,
                            modifier = Modifier.testTag("fuel_reach"),
                        )
                    }
                    friends?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("fuel_friends")) }
                }
            }
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = !ranging, onClick = { ranging = false }, shape = SegmentedButtonDefaults.itemShape(0, 2), modifier = Modifier.testTag("fuel_by_litres"),
            ) { Text("Litres") }
            SegmentedButton(
                selected = ranging, onClick = { ranging = true }, shape = SegmentedButtonDefaults.itemShape(1, 2), modifier = Modifier.testTag("fuel_by_range"),
            ) { Text("Range on display") }
        }
        if (ranging) {
            NumberField(typedRange, { typedRange = it }, "Distance to empty", "km", "fuel_range", Modifier.fillMaxWidth(), onDone = ::save)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NumberField(
                    litres, { litres = it; full = false }, if (added) "Litres added" else "In the tank", "l", "fuel_litres", Modifier.weight(1f), last = perLitre != null,
                    onDone = ::save,
                )
                NumberField(mileage, { mileage = it }, "Mileage", "km/l", "fuel_mileage", Modifier.weight(1f), onDone = ::save)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = full,
                    onClick = {
                        full = !full
                        added = false
                        if (full && litres.isEmpty() && tankLitres != null) litres = FuelText.number(tankLitres)
                    },
                    label = { Text(if (tankLitres != null) "Full tank, ${FuelText.number(tankLitres)} l" else "It's a full tank") },
                    modifier = Modifier.testTag("fuel_full"),
                )
                // Without knowing what was left, there's nothing to add it to.
                if (left != null) FilterChip(
                    selected = added, onClick = { added = !added; full = false }, label = { Text("Topped up") }, modifier = Modifier.testTag("fuel_added"),
                )
            }
        }
        Text(
            when {
                ranging -> "What your bike says it can still do. Friends see it too, and you all hear when someone gets to 50 and 20 km."
                range != null && added -> "With what was left, that's about ${FuelText.about(range)} km."
                range != null -> "That's about ${FuelText.about(range)} km." + if (full && tankLitres == null) " Next time, one tap fills this in." else ""
                else -> "Friends see how far you can go, and you all hear when someone gets to 50 and 20 km."
            },
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.testTag("fuel_note"),
        )
    }
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = onFindPump, shape = MaterialTheme.shapes.medium, modifier = Modifier.weight(1f).height(56.dp).testTag("fuel_pump"),
        ) { Text("Find a pump", maxLines = 1) }
        Button(
            onClick = ::save, enabled = range != null, shape = MaterialTheme.shapes.medium, modifier = Modifier.weight(1f).height(56.dp).testTag("fuel_save"),
        ) { Text("Save", style = MaterialTheme.typography.titleMedium) }
    }
}

/** No tank goes further. */
private const val MOST_KM = 2_000.0

/** A number that may have a decimal. */
@Composable
private fun NumberField(
    value: String, onChange: (String) -> Unit, label: String, unit: String, tag: String, modifier: Modifier, last: Boolean = true, onDone: () -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { v -> if (v.length <= 6 && NUMBER.matches(v)) onChange(v) },
        label = { Text(label) },
        suffix = { Text(unit) },
        singleLine = true,
        textStyle = MaterialTheme.typography.titleLarge,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = if (last) ImeAction.Done else ImeAction.Next),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = modifier.testTag(tag),
    )
}

private val NUMBER = Regex("""\d*[.,]?\d*""")
