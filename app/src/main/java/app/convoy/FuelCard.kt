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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** A friend's tank, on the card. */
internal data class FuelLine(val uid: String, val name: String, val km: Int)

/** What was filled in: how far that goes; and if typed as litres, the mileage, the size of the tank if it's full, and what was added to it if that's all. */
internal typealias OnFuel = (rangeKm: Double, kmPerLitre: Double?, tankLitres: Double?, added: Double?) -> Unit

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
 * @param measured the mileage comes from the pump, not from typing it
 */
@Composable
internal fun ColumnScope.FuelCard(
    left: Double?, reach: FuelText.Reach?, friends: List<FuelLine>, byRange: Boolean, kmPerLitre: Double?, tankLitres: Double?,
    measured: Boolean, onSave: OnFuel, onFindPump: () -> Unit, onClose: () -> Unit,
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
        if (left != null) InkNote(
            if (byRange || kmPerLitre == null) "Counted down from what you told Convoy"
            else "Counted down at ${FuelText.mileage(kmPerLitre)}, ${if (measured) "measured at the pump" else "as you typed"}",
            Modifier.padding(top = 5.dp).testTag("fuel_counted"),
        )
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
    ) { if (oneTap) onSave(fullRange, kmPerLitre, tankLitres, null) else { startFull = !byRange; filling = Filling.SET } }
}

/** @param onBack to how things stand; null if there was nothing to show */
@Composable
private fun ColumnScope.FuelForm(
    step: Filling, left: Double?, byRange: Boolean, kmPerLitre: Double?, tankLitres: Double?, startFull: Boolean,
    onSave: OnFuel, onClose: () -> Unit, onBack: (() -> Unit)?, onFindPump: () -> Unit,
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
        if (ranging) onSave(range, null, null, null) else onSave(range, perLitre, inTank.takeIf { full && !adding }, inTank.takeIf { adding })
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

/**
 * The tank is full, and Convoy knows of a full one before: how much went in tells the real mileage. The full tank is saved
 * already, so this can be skipped.
 *
 * @param odometer what it should say now, if [asking] for it
 */
@Composable
internal fun ColumnScope.FilledUpCard(fillUps: List<FillUp>, odometer: Int?, asking: Boolean, onSave: (litres: Double, odoKm: Int?) -> Unit, onSkip: () -> Unit) {
    val sizes = LocalInkSizes.current
    var litres by remember { mutableStateOf("") }
    var odo by remember { mutableStateOf(TextFieldValue(odometer?.toString().orEmpty())) }
    val took = FuelText.parse(litres)?.takeIf { it <= MOST_LITRES }
    val odoKm = if (asking) OdometerText.parse(odo.text) else null
    val settled = rememberSettled()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun save() { if (took != null) onSave(took, odoKm) }

    CardHeader("How many litres did it take?", "filled_up_card", "Full tank saved. With this, Convoy measures your real mileage.", onClose = onSkip, long = true)
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        val field = @Composable { m: Modifier -> NumberField(litres, { litres = it }, "It took", "litres", "fuel_took", m.focusRequester(focus), last = !asking, onDone = ::save) }
        if (asking) InkPair(field) { KmField(odo, { odo = it }, "Odometer", "fuel_odometer", it.onFocusChanged { f -> if (f.isFocused) odo = odo.copy(selection = TextRange(0, odo.text.length)) }, onDone = ::save) } else field(Modifier.fillMaxWidth())
        InkNote(
            if (odoKm != null && odoKm == odometer) "The odometer is Convoy's guess. Change it if your bike says something else."
            else FillUps.since(fillUps, odoKm)?.let(MileageText::since).orEmpty(),
            Modifier.padding(top = 12.dp, bottom = sizes.aboveHalt).testTag("fuel_since"),
        )
    }
    InkPair(
        { InkBar("Skip", "fuel_skip", modifier = it) { if (settled()) onSkip() } },
        { InkBar("Save", "fuel_took_save", Bar.MAIN, it, enabled = took != null, onClick = ::save) },
    )
}

/** What the pump says the bike does, and whether to go by that from now on. [before]: what Convoy went by until now. */
@Composable
internal fun ColumnScope.MileageCard(measured: Measured, before: Double, wasMeasured: Boolean, onUse: () -> Unit, onKeep: () -> Unit) {
    val sizes = LocalInkSizes.current
    val settled = rememberSettled()
    val said = MileageText.said(measured, before, wasMeasured)
    val now = FuelText.number(measured.kmPerLitre)
    val then = FuelText.number(before)
    InkTop(onKeep, { InkNumber(now, "km/l") }) {
        Spacer(Modifier.height(sizes.underNumber))
        InkName(if (measured.tanks > 1) "Over your last ${measured.tanks} tanks" else "Since your last full tank", "mileage_card")
        InkNote(said.based, Modifier.padding(top = 5.dp).testTag("mileage_based"))
        said.but?.let { InkNote(it, Modifier.padding(top = 8.dp).testTag("mileage_but")) }
    }
    Spacer(Modifier.height(sizes.aboveHalt))
    // The second tap of a double tap on Save isn't an answer.
    val use = { if (settled()) onUse() }
    val keep = { if (settled()) onKeep() }
    when {
        now == then -> InkBar("Done", "mileage_keep", Bar.MAIN, onClick = keep)
        !measured.possible -> InkBar("Keep $then", "mileage_keep", Bar.MAIN, onClick = keep)
        measured.doubtful(before) -> InkAnswers("Use $now", "mileage_use", use, "Keep $then", "mileage_keep", keep)
        else -> InkAnswers("Keep $then", "mileage_keep", keep, "Use $now", "mileage_use", use)
    }
}

/** False for the first moment something is there: this card takes the place of the one that was tapped. */
@Composable
internal fun rememberSettled(): () -> Boolean {
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(DOUBLE_TAP_MS); settled = true }
    return { settled }
}

/** No motorcycle's tank takes more. */
private const val MOST_LITRES = 60.0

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
