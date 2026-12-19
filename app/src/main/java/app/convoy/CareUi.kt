package app.convoy

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
    val colors = MaterialTheme.colorScheme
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
    ) { Badge(icon(item), colors.primary, colors.onPrimary) }
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (item.byKm) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (c in (item.kmChoices + listOfNotNull(record?.everyKm)).distinct().sorted()) {
                    FilterChip(selected = km == c, onClick = { km = c }, label = { Text("${OdometerText.km(c)} km") }, modifier = Modifier.testTag("care_km_$c"))
                }
            }
            if (item == CareItem.SERVICE) {
                Text("Or after, whichever comes first", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (m in listOf(3, 6, 12, 0)) {
                        FilterChip(selected = months == m, onClick = { months = m }, label = { Text(if (m == 0) "Only by km" else "$m months") }, modifier = Modifier.testTag("care_months_$m"))
                    }
                }
            }
            Text("Last done", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = ago, onValueChange = { v -> if (v.length <= 5 && v.all(Char::isDigit)) ago = v }, label = { Text("How far ago") }, placeholder = { Text("0") },
                    suffix = { Text("km") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f).testTag("care_ago"),
                )
                if (item == CareItem.SERVICE) OutlinedButton(onClick = { picking = true }, shape = MaterialTheme.shapes.medium, modifier = Modifier.weight(1f).height(56.dp).testTag("care_day")) {
                    Text(if (day == today) "Today" else CareText.date(day ?: today))
                }
            }
        } else {
            OutlinedButton(onClick = { picking = true }, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().height(60.dp).testTag("care_day")) {
                Icon(painterResource(R.drawable.ic_calendar), null, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text(day?.let(CareText::date) ?: "Pick the date", style = MaterialTheme.typography.titleMedium)
            }
        }
        Button(
            onClick = {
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
            },
            enabled = item.byKm || day != null, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().height(56.dp).testTag("care_save"),
        ) { Text("Save", style = MaterialTheme.typography.titleMedium) }
        if (record != null) {
            TextButton(onClick = { onSave(null) }, modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp).testTag("care_forget")) {
                Text("Stop reminding me", color = colors.error)
            }
        }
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
internal fun CareBanner(s: CareState, more: Int, onOpen: () -> Unit, onDone: () -> Unit, onLater: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val due = s.level == CareLevel.DUE
    Surface(
        onClick = onOpen, shape = MaterialTheme.shapes.large, color = if (due) colors.errorContainer else colors.surface,
        contentColor = if (due) colors.onErrorContainer else colors.onSurface, shadowElevation = 4.dp, modifier = Modifier.fillMaxWidth().testTag("care_banner"),
    ) {
        Row(Modifier.padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(icon(s.item)), null, tint = if (due) colors.onErrorContainer else levelColor(s.level), modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(CareText.headline(s), style = MaterialTheme.typography.titleSmall)
                listOfNotNull(CareText.detail(s), if (more > 0) "and $more more" else null).joinToString(", ").ifEmpty { null }
                    ?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
            if (s.item.byKm) TextButton(onClick = onDone, modifier = Modifier.heightIn(min = 48.dp).testTag("care_banner_done")) { Text("Done", color = if (due) colors.onErrorContainer else colors.primary) }
            IconButton(onClick = onLater, modifier = Modifier.testTag("care_banner_later")) { Icon(painterResource(Ic.close), "Not now") }
        }
    }
}
