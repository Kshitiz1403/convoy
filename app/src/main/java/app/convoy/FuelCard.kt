package app.convoy

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Next to End ride: "84 km", or an invitation to fill it in. The pump turns orange when it's getting low, all of it red when it's nearly empty. */
@Composable
internal fun FuelChip(leftKm: Double?, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val level = leftKm?.let(FuelLevel::of)
    val urgent = level != null && level >= FuelLevel.VERY_LOW
    PanelChip(
        Ic.of(Reason.FUEL), "Fuel", leftKm?.let { "${FuelText.about(it)} km" } ?: "Set fuel", "fuel",
        color = if (urgent) colors.errorContainer else colors.surfaceContainerHigh,
        contentColor = if (urgent) colors.onErrorContainer else colors.onSurface,
        tint = if (urgent) colors.onErrorContainer else level?.let { levelColor(it) } ?: colors.primary,
        onClick = onClick,
    )
}

/** A small button in the last row of the panel. */
@Composable
internal fun PanelChip(
    @DrawableRes icon: Int, about: String, label: String, tag: String,
    color: Color = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor: Color = MaterialTheme.colorScheme.onSurface,
    tint: Color = MaterialTheme.colorScheme.primary, onClick: () -> Unit,
) {
    Surface(onClick = onClick, shape = CircleShape, color = color, contentColor = contentColor, modifier = Modifier.testTag(tag)) {
        Row(Modifier.heightIn(min = 44.dp).padding(start = 12.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(icon), about, modifier = Modifier.size(20.dp), tint = tint)
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.titleSmall, maxLines = 1)
        }
    }
}

@Composable
private fun levelColor(level: FuelLevel) = when (level) {
    FuelLevel.FINE -> LocalSignals.current.go
    FuelLevel.LOW -> LocalSignals.current.regroup
    FuelLevel.VERY_LOW, FuelLevel.EMPTY -> MaterialTheme.colorScheme.error
}

/** A friend's tank, on the card. */
internal data class FuelLine(val uid: String, val name: String, val color: Color, val km: Int)

/** Typing what's in the tank, or what went in on top of what was there. */
private enum class Filling { SET, ADD }

/**
 * My tank: how far it goes, whether that's enough, and how the others are doing. A full tank is one tap; anything else is
 * typed, as litres and mileage, or as the range from the bike's own display. Convoy counts it down from there.
 *
 * @param left how far it still goes by Convoy's count; null if not known, or that's used up
 * @param reach whether that's enough to get where the group is going
 * @param friends how far theirs go
 * @param byRange they filled in the range from the display the last time
 * @param onSave the range in km; and if typed as litres, the mileage, and the size of the tank if it's full
 */
@Composable
internal fun ColumnScope.FuelCard(
    left: Double?, reach: FuelText.Reach?, me: Face, friends: List<FuelLine>, byRange: Boolean, kmPerLitre: Double?, tankLitres: Double?,
    onSave: (rangeKm: Double, kmPerLitre: Double?, tankLitres: Double?) -> Unit, onFindPump: () -> Unit, onClose: () -> Unit,
) {
    val fullRange = if (kmPerLitre != null && tankLitres != null) kmPerLitre * tankLitres else null
    val oneTap = fullRange != null && !byRange
    val known = left != null || oneTap
    // Nothing to show yet: straight to filling it in.
    var filling by remember { mutableStateOf(if (known) null else Filling.SET) }
    var startFull by remember { mutableStateOf(false) }

    val step = filling
    if (step != null) {
        FuelForm(
            step, left, byRange, kmPerLitre, tankLitres, startFull, onSave, onClose,
            onBack = if (known) ({ filling = null }) else null, onFindPump = onFindPump,
        )
        return
    }

    val colors = MaterialTheme.colorScheme
    val level = left?.let(FuelLevel::of) ?: FuelLevel.EMPTY
    CardHeader(
        title = left?.let { "Fuel for about ${FuelText.about(it)} km" } ?: "Filled up?", titleTag = "fuel_card",
        about = if (left != null) "Counted down from what you told Convoy" else "By Convoy's count, your tank is used up", onClose = onClose,
    ) {
        if (level == FuelLevel.FINE) Badge(Ic.of(Reason.FUEL), colors.primary, colors.onPrimary)
        else Badge(Ic.of(Reason.FUEL), levelColor(level), if (level == FuelLevel.LOW) LocalSignals.current.onRegroup else colors.onError)
    }
    val scale = FuelText.scale(left, friends.map { it.km }, reach?.km, fullRange)
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (scale != null && (left != null || friends.isNotEmpty())) {
            Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = colors.surfaceContainer) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    val flag = reach?.let { (it.km / scale).toFloat() }
                    if (flag != null) Flag(flag)
                    if (left != null) Bar("You", me.color, me.name, FuelText.about(left), scale, flag, "fuel_mine")
                    for (f in friends) Bar(f.name, f.color, f.name, f.km, scale, flag, "fuel_of_${f.uid}")
                    reach?.let {
                        Text(
                            it.text, style = MaterialTheme.typography.bodyMedium, color = if (it.enough) colors.onSurface else colors.error,
                            modifier = Modifier.padding(top = 8.dp, bottom = 2.dp).testTag("fuel_reach"),
                        )
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Button(
        onClick = {
            if (oneTap) onSave(fullRange, kmPerLitre, tankLitres) else { startFull = !byRange; filling = Filling.SET }
        },
        shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().height(64.dp).testTag("fuel_full"),
    ) {
        Icon(painterResource(Ic.of(Reason.FUEL)), null, modifier = Modifier.size(26.dp))
        Spacer(Modifier.width(12.dp))
        Column {
            Text(if (oneTap) "Full tank" else if (byRange) "Enter the new range" else "Filled up", style = MaterialTheme.typography.titleMedium)
            if (oneTap) Text("${FuelText.number(tankLitres!!)} litres, about ${FuelText.about(fullRange)} km", style = MaterialTheme.typography.bodyMedium)
        }
    }
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // Without knowing what was left, there's nothing to add it to.
        if (left != null) Small(R.drawable.ic_add, "Added some", "fuel_added") { filling = Filling.ADD }
        // With the range from the display, that's what the big button is for.
        if (!byRange) Small(R.drawable.ic_edit, "Other amount", "fuel_other") { startFull = false; filling = Filling.SET }
        Small(R.drawable.ic_search, "Find a pump", "fuel_pump", onFindPump)
    }
}

@Composable
private fun RowScope.Small(@DrawableRes icon: Int, label: String, tag: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick, shape = MaterialTheme.shapes.medium, contentPadding = PaddingValues(4.dp),
        modifier = Modifier.weight(1f).height(60.dp).testTag(tag),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(painterResource(icon), null, modifier = Modifier.size(22.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

/** Where the bars start and end: the same on every line, also with large text. */
private val NAME = 62.sp
private val KM = 58.sp

@Composable
private fun Bar(name: String, color: Color, initial: String, km: Int, scale: Double, flag: Float?, tag: String) {
    val colors = MaterialTheme.colorScheme
    val filled = levelColor(FuelLevel.of(km.toDouble()))
    val track = colors.surfaceContainerHighest
    val line = colors.onSurface
    val density = LocalDensity.current
    Row(Modifier.height(36.dp).semantics(mergeDescendants = true) {}.testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Avatar(initial, color, 26.dp)
        Spacer(Modifier.width(8.dp))
        Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(with(density) { NAME.toDp() }))
        Canvas(Modifier.weight(1f).fillMaxHeight()) {
            val h = 12.dp.toPx()
            val top = (size.height - h) / 2
            val round = CornerRadius(h / 2)
            drawRoundRect(track, Offset(0f, top), Size(size.width, h), round)
            val w = (size.width * (km / scale).toFloat()).coerceIn(0f, size.width)
            if (w > 0) drawRoundRect(filled, Offset(0f, top), Size(w.coerceAtLeast(h), h), round)
            if (flag != null) drawLine(line, Offset(size.width * flag, 0f), Offset(size.width * flag, size.height), 2.dp.toPx())
        }
        Text(
            "$km km", style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.End, maxLines = 1,
            modifier = Modifier.width(with(density) { KM.toDp() }),
        )
    }
}

/** Above the bars, where the destination is. */
@Composable
private fun Flag(at: Float) {
    val density = LocalDensity.current
    Row {
        Spacer(Modifier.width(34.dp + with(density) { NAME.toDp() }))
        BoxWithConstraints(Modifier.weight(1f)) {
            // The pole of the icon stands on the line.
            Icon(painterResource(Ic.flag), null, modifier = Modifier.offset(x = maxWidth * at - 5.dp).size(20.dp))
        }
        Spacer(Modifier.width(with(density) { KM.toDp() }))
    }
}

/** @param onBack to how things stand; null if there was nothing to show */
@Composable
private fun ColumnScope.FuelForm(
    step: Filling, left: Double?, byRange: Boolean, kmPerLitre: Double?, tankLitres: Double?, startFull: Boolean,
    onSave: (rangeKm: Double, kmPerLitre: Double?, tankLitres: Double?) -> Unit, onClose: () -> Unit, onBack: (() -> Unit)?, onFindPump: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val adding = step == Filling.ADD && left != null
    var ranging by remember { mutableStateOf(byRange && !adding) }
    var litres by remember { mutableStateOf("") }
    var mileage by remember { mutableStateOf(kmPerLitre?.let(FuelText::number).orEmpty()) }
    var typedRange by remember { mutableStateOf("") }
    var full by remember { mutableStateOf(startFull) }

    val inTank = FuelText.parse(litres)
    val perLitre = FuelText.parse(mileage)
    val range = when {
        ranging -> FuelText.parse(typedRange)
        inTank == null || perLitre == null -> null
        adding -> (left + inTank * perLitre).let { if (tankLitres != null) it.coerceAtMost(maxOf(tankLitres, inTank) * perLitre) else it }
        else -> inTank * perLitre
    }?.takeIf { it in 1.0..MOST_KM }
    fun save() {
        if (range == null) return
        if (ranging) onSave(range, null, null) else onSave(range, perLitre, inTank.takeIf { full && !adding })
    }

    CardHeader(
        title = if (adding) "How much did you add?" else "What's in your tank?", titleTag = "fuel_card",
        about = if (adding) "There was enough for about ${FuelText.about(left)} km" else "Convoy counts it down as you ride", onClose = onClose,
    ) { Badge(Ic.of(Reason.FUEL), colors.primary, colors.onPrimary) }
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!adding) {
            Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Way(Ic.of(Reason.FUEL), "Litres", "and mileage", !ranging, "fuel_by_litres") { ranging = false }
                Way(R.drawable.ic_speed, "Range", "on the display", ranging, "fuel_by_range") { ranging = true }
            }
        }
        if (ranging) {
            NumberField(typedRange, { typedRange = it }, "Distance to empty", "km", "fuel_range", Modifier.fillMaxWidth(), onDone = ::save)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NumberField(
                    // Another amount than the tank holds isn't a full tank.
                    litres, { litres = it; if (tankLitres != null) full = false }, if (adding) "Litres added" else "In the tank", "l", "fuel_litres", Modifier.weight(1f), last = perLitre != null,
                    onDone = ::save,
                )
                NumberField(mileage, { mileage = it }, "Mileage", "km/l", "fuel_mileage", Modifier.weight(1f), onDone = ::save)
            }
            if (!adding) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(MaterialTheme.shapes.medium)
                        .toggleable(full, role = Role.Switch) {
                            full = it
                            if (it && litres.isEmpty() && tankLitres != null) litres = FuelText.number(tankLitres)
                        }
                        .testTag("fuel_is_full").padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("That's a full tank", style = MaterialTheme.typography.titleSmall)
                        Text("Next time, filling up is one tap", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                    }
                    Switch(checked = full, onCheckedChange = null)
                }
            }
        }
        Surface(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag("fuel_note"), shape = MaterialTheme.shapes.medium,
            color = if (range != null) colors.primaryContainer else colors.surfaceContainer,
            contentColor = if (range != null) colors.onPrimaryContainer else colors.onSurfaceVariant,
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                if (range != null) {
                    Text(if (adding) "About ${FuelText.about(range)} km, with what was left" else "About ${FuelText.about(range)} km", style = MaterialTheme.typography.titleMedium)
                }
                Text("You hear at 50 and 20 km. Friends see how far you can go.", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = onBack ?: onFindPump, shape = MaterialTheme.shapes.medium,
            modifier = Modifier.weight(1f).height(60.dp).testTag(if (onBack != null) "fuel_back" else "fuel_pump"),
        ) { Text(if (onBack != null) "Back" else "Find a pump", style = MaterialTheme.typography.titleMedium, maxLines = 1) }
        Button(
            onClick = ::save, enabled = range != null, shape = MaterialTheme.shapes.medium, modifier = Modifier.weight(1f).height(60.dp).testTag("fuel_save"),
        ) { Text("Save", style = MaterialTheme.typography.titleMedium) }
    }
}

/** One of two ways to fill it in. */
@Composable
private fun RowScope.Way(@DrawableRes icon: Int, title: String, about: String, selected: Boolean, tag: String, onSelect: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (selected) colors.primaryContainer else colors.surfaceContainer,
        contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
        border = BorderStroke(2.dp, if (selected) colors.primary else Color.Transparent),
        modifier = Modifier.weight(1f).clip(MaterialTheme.shapes.medium).selectable(selected, role = Role.RadioButton, onClick = onSelect).testTag(tag),
    ) {
        Row(Modifier.heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(icon), null, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text(about, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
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
