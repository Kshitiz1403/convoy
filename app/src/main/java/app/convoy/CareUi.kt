package app.convoy

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

/** The bike care page, and the page's way of asking for things. */
interface CareActions {
    /** Filled in or changed; null: stop reminding me of it. */
    fun save(item: CareItem, record: CareRecord?)
    /** Done just now. */
    fun done(item: CareItem)
    /** Not now: it comes back in a few days. */
    fun later(item: CareItem)
}

@DrawableRes
private fun icon(item: CareItem): Int = when (item) {
    CareItem.CHAIN -> R.drawable.ic_chain
    CareItem.SERVICE -> R.drawable.ic_care
    CareItem.INSURANCE -> R.drawable.ic_insurance
    CareItem.PUC -> R.drawable.ic_puc
}

@Composable
private fun levelColor(level: CareLevel) = when (level) {
    CareLevel.FINE -> LocalSignals.current.go
    CareLevel.SOON -> LocalSignals.current.regroup
    CareLevel.DUE -> MaterialTheme.colorScheme.error
}

/** Everything there is to keep up, as a page over Settings. */
@Composable
fun CarePage(states: List<CareState>, riddenM: Double, odometer: Odometer?, today: Long, actions: CareActions, onBack: () -> Unit, initial: CareItem? = null) {
    val colors = MaterialTheme.colorScheme
    var editing by remember { mutableStateOf(initial) }
    BackHandler(onBack = onBack)
    Surface(Modifier.fillMaxSize().testTag("care_page"), color = colors.surface) {
        Box {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                PageHeader("Bike care", onBack)
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "Fill in what you want to be reminded of. It stays on this phone. The reminders are on the map when you open Convoy, not during a ride.",
                        style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                    )
                    for (item in CareItem.entries) {
                        val s = states.firstOrNull { it.item == item }
                        if (s == null) NotKept(item) { editing = item } else Kept(s, onEdit = { editing = item }, onDone = { actions.done(item) })
                    }
                }
            }
            BottomCard(editing, name = { it.label }, onDismiss = { editing = null }, onHeight = {}) { item ->
                CareEditCard(
                    item, states.firstOrNull { it.item == item }?.record, riddenM, odometer, today,
                    onSave = { editing = null; actions.save(item, it) }, onClose = { editing = null },
                )
            }
        }
    }
}

@Composable
private fun NotKept(item: CareItem, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = MaterialTheme.shapes.medium, color = colors.surfaceContainer, modifier = Modifier.fillMaxWidth().testTag("care_${item.key}")) {
        Row(Modifier.heightIn(min = 72.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(icon(item)), null, tint = colors.onSurfaceVariant, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(item.label, style = MaterialTheme.typography.titleMedium)
                Text(
                    when (item) {
                        CareItem.CHAIN -> "Clean and oil it every few hundred kilometres"
                        CareItem.SERVICE -> "By kilometres or months, whichever comes first"
                        CareItem.INSURANCE -> "Before it runs out"
                        CareItem.PUC -> "The pollution certificate, before it runs out"
                    },
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                )
            }
            Icon(painterResource(Ic.add), "Fill in", tint = colors.primary, modifier = Modifier.size(24.dp))
        }
    }
}

@Composable
private fun Kept(s: CareState, onEdit: () -> Unit, onDone: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val color = levelColor(s.level)
    Surface(onClick = onEdit, shape = MaterialTheme.shapes.medium, color = colors.surfaceContainer, modifier = Modifier.fillMaxWidth().testTag("care_${s.item.key}")) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(icon(s.item)), null, tint = color, modifier = Modifier.size(26.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(s.item.label, style = MaterialTheme.typography.titleMedium)
                    Text(
                        CareText.status(s), style = MaterialTheme.typography.bodyMedium,
                        color = if (s.level == CareLevel.DUE) colors.error else colors.onSurfaceVariant, modifier = Modifier.testTag("care_status_${s.item.key}"),
                    )
                }
                Spacer(Modifier.width(8.dp))
                if (s.item.byKm) FilledTonalButton(onClick = onDone, modifier = Modifier.height(48.dp).testTag("care_done_${s.item.key}")) { Text("Done now") }
                else if (s.level != CareLevel.FINE) FilledTonalButton(onClick = onEdit, modifier = Modifier.height(48.dp).testTag("care_renew_${s.item.key}")) { Text("New date") }
            }
            val every = s.record.everyKm
            if (s.kmLeft != null && every != null) {
                LinearProgressIndicator(
                    progress = { (1f - s.kmLeft.toFloat() / every).coerceIn(0f, 1f) }, color = color, trackColor = colors.surfaceContainerHighest,
                    drawStopIndicator = {}, modifier = Modifier.fillMaxWidth().padding(top = 12.dp).height(6.dp),
                )
            }
        }
    }
}

/** Fill in or change one of them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.CareEditCard(
    item: CareItem, record: CareRecord?, riddenM: Double, odometer: Odometer?, today: Long, onSave: (CareRecord?) -> Unit, onClose: () -> Unit,
) {
    val ink = ink()
    val before = record?.let { Care.kmSince(it, riddenM, odometer) }
    var km by remember(item) { mutableStateOf(record?.everyKm ?: item.kmChoices.firstOrNull()) }
    var months by remember(item) { mutableStateOf(record?.everyMonths ?: if (item == CareItem.SERVICE) 6 else 0) }
    var ago by remember(item) { mutableStateOf(before?.toString().orEmpty()) }
    var day by remember(item) { mutableStateOf(if (item.byKm) record?.doneDay ?: today else record?.untilDay) }
    var picking by remember(item) { mutableStateOf(false) }

    CardHeader(
        title = item.label, titleTag = "care_edit", onClose = onClose,
        about = when (item) {
            CareItem.CHAIN -> "Clean and oil it every"
            CareItem.SERVICE -> "Due every"
            else -> "The last day it's good for"
        },
    )
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        if (item.byKm) {
            val choices = (item.kmChoices + listOfNotNull(record?.everyKm)).distinct().sorted()
            InkOptions(choices.map { Triple(OdometerText.km(it) + if (it == choices.last()) " km" else "", "care_km_$it", km == it) }) { km = choices[it] }
            if (item == CareItem.SERVICE) {
                InkNote("Or after, whichever comes first", Modifier.padding(top = 8.dp))
                val lasts = listOf(3, 6, 12, 0)
                InkOptions(lasts.map { Triple(if (it == 0) "Only by km" else "$it" + if (it == 12) " months" else "", "care_months_$it", months == it) }) { months = lasts[it] }
            }
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                InkField(
                    ago, { v -> if (v.length <= 5 && v.all(Char::isDigit)) ago = v }, "Last done", "care_ago", Modifier.weight(1f), empty = "0", unit = "km ago",
                    keyboard = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                if (item == CareItem.SERVICE) InkBar(if (day == today) "Today" else CareText.date(day ?: today), "care_day", modifier = Modifier.weight(1f), height = 76.dp) { picking = true }
            }
        } else InkBar(day?.let(CareText::date) ?: "Pick the date", "care_day") { picking = true }
        if (record != null) InkWord("Stop reminding me", "care_forget", ink.word, modifier = Modifier.heightIn(min = 60.dp)) { onSave(null) }
        else Spacer(Modifier.height(LocalInkSizes.current.gap))
    }
    InkBar("Save", "care_save", Bar.MAIN, enabled = item.byKm || day != null) {
        val r = record ?: CareRecord()
        val kmAgo = ago.toIntOrNull() ?: 0
        onSave(
            when {
                !item.byKm -> r.copy(untilDay = day)
                // Only how often was changed: keep since when, to the metre.
                record != null && kmAgo == before && day == record.doneDay -> r.copy(everyKm = km, everyMonths = months)
                else -> Care.doneEarlier(r.copy(everyKm = km, everyMonths = months), kmAgo, day ?: today, riddenM, odometer)
            }
        )
    }
    if (picking) DayPicker(day, onPick = { day = it; picking = false }, onClose = { picking = false })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DayPicker(day: Long?, onPick: (Long) -> Unit, onClose: () -> Unit) {
    val state = rememberDatePickerState(initialSelectedDateMillis = day?.let(CareText::toPicker))
    DatePickerDialog(
        modifier = DialogTags,
        onDismissRequest = onClose,
        confirmButton = {
            TextButton(onClick = { state.selectedDateMillis?.let { onPick(CareText.fromPicker(it)) } }, enabled = state.selectedDateMillis != null, modifier = Modifier.testTag("care_day_ok")) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    ) { DatePicker(state, modifier = Modifier.verticalScroll(rememberScrollState())) }
}

/** On the map, before a ride: the most pressing thing. Tapping it opens the page. */
@Composable
internal fun CareBanner(s: CareState, more: Int, onOpen: () -> Unit, onDone: () -> Unit, onLater: () -> Unit) = InkNotice(
    CareText.headline(s), listOfNotNull(CareText.detail(s), if (more > 0) "$more more" else null).joinToString(", ").ifEmpty { null }, "care_banner", onOpen,
    action = if (s.item.byKm) Triple("Done", "care_banner_done", onDone) else null, close = "care_banner_later" to onLater,
)
