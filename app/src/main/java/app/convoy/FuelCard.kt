package app.convoy

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

/** A friend's tank, on the card. */
internal data class FuelLine(val uid: String, val name: String, val km: Int)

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
    left: Double?, reach: FuelText.Reach?, friends: List<FuelLine>, byRange: Boolean, kmPerLitre: Double?, tankLitres: Double?,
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

    val ink = ink()
    val sizes = LocalInkSizes.current
    InkTop(onClose, { if (left != null) InkNumber("${FuelText.about(left)}", "km") else InkHeading("Filled up?", "fuel_card") }) {
        if (left != null) {
            Spacer(Modifier.height(sizes.underNumber))
            InkName("Fuel left", "fuel_card")
            reach?.let { InkNote(it.text, Modifier.padding(top = 5.dp).testTag("fuel_reach"), color = if (it.enough) ink.muted else ink.word) }
        } else {
            InkNote("By Convoy's count, your tank is used up.", Modifier.padding(top = 12.dp))
        }
    }
    Spacer(Modifier.height(sizes.gap))
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        for (f in friends) InkLine(f.name, null, "${f.km} km", "fuel_of_${f.uid}")
        if (left != null) InkNote("Counted down from what you told Convoy", Modifier.padding(top = 5.dp))
    }
    InkWords {
        val end = Modifier.heightIn(min = 64.dp)
        // Without knowing what was left, there's nothing to add it to.
        if (left != null) InkWord("Added some", "fuel_added", modifier = end) { filling = Filling.ADD }
        // With the range from the display, that's what the big button is for.
        if (!byRange) InkWord(if (sizes.small) "Other" else "Other amount", "fuel_other", modifier = end) { startFull = false; filling = Filling.SET }
        InkWord(if (sizes.small) "Pump" else "Find a pump", "fuel_pump", modifier = end, onClick = onFindPump)
    }
    InkBar(
        if (oneTap) "Full tank" else if (byRange) "Enter the new range" else "Filled up", "fuel_full", Bar.MAIN,
        value = if (oneTap) "${FuelText.number(tankLitres!!)} litres, ${FuelText.about(fullRange)} km" else null,
    ) { if (oneTap) onSave(fullRange, kmPerLitre, tankLitres) else { startFull = !byRange; filling = Filling.SET } }
}

/** @param onBack to how things stand; null if there was nothing to show */
@Composable
private fun ColumnScope.FuelForm(
    step: Filling, left: Double?, byRange: Boolean, kmPerLitre: Double?, tankLitres: Double?, startFull: Boolean,
    onSave: (rangeKm: Double, kmPerLitre: Double?, tankLitres: Double?) -> Unit, onClose: () -> Unit, onBack: (() -> Unit)?, onFindPump: () -> Unit,
) {
    val ink = ink()
    val sizes = LocalInkSizes.current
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
        about = if (adding) "There was enough for about ${FuelText.about(left)} km" else null, onClose = onClose, long = true,
    )
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        if (!adding) InkTabs(tabs = listOf(Triple("Litres", "fuel_by_litres", !ranging), Triple("Range", "fuel_by_range", ranging))) { ranging = it == 1 }
        if (ranging) {
            NumberField(typedRange, { typedRange = it }, "To empty, on the display", "km", "fuel_range", Modifier.fillMaxWidth(), onDone = ::save)
        } else {
            InkPair(
                {
                    NumberField(
                        // Another amount than the tank holds isn't a full tank.
                        litres, { litres = it; if (tankLitres != null) full = false }, if (adding) "Added" else "In the tank", "litres", "fuel_litres", it, last = perLitre != null,
                        onDone = ::save,
                    )
                },
                { NumberField(mileage, { mileage = it }, "Mileage", "km/l", "fuel_mileage", it, onDone = ::save) },
            )
            if (!adding) InkSwitch("That's a full tank", "Next time, filling up is one tap", full, "fuel_is_full", Modifier.padding(top = 6.dp)) {
                full = it
                if (it && litres.isEmpty() && tankLitres != null) litres = FuelText.number(tankLitres)
            }
        }
        val hear = "You hear at 50 and 20 km. Friends see how far you can go."
        InkNote(
            if (range == null) AnnotatedString(hear)
            else startingWith("About ${FuelText.about(range)} km${if (adding) ", with what was left" else ""}. ", ink.ink, hear),
            Modifier.padding(top = 12.dp, bottom = sizes.aboveHalt).testTag("fuel_note"),
        )
    }
    InkPair(
        { InkBar(if (onBack != null) "Back" else "Find a pump", if (onBack != null) "fuel_back" else "fuel_pump", modifier = it, onClick = onBack ?: onFindPump) },
        { InkBar("Save", "fuel_save", Bar.MAIN, it, enabled = range != null, onClick = ::save) },
    )
}

/** No tank goes further. */
private const val MOST_KM = 2_000.0

/** A number that may have a decimal. */
@Composable
private fun NumberField(
    value: String, onChange: (String) -> Unit, label: String, unit: String, tag: String, modifier: Modifier, last: Boolean = true, onDone: () -> Unit,
) = InkField(
    value, { v -> if (v.length <= 6 && NUMBER.matches(v)) onChange(v) }, label, tag, modifier, unit = unit,
    keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = if (last) ImeAction.Done else ImeAction.Next), onDone = onDone,
)

private val NUMBER = Regex("""\d*[.,]?\d*""")
