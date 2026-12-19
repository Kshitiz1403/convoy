package app.convoy

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/**
 * What a doctor would ask, and who to ring at home. Every part is the rider's choice, as anyone with the group
 * code can see it. It's shared beforehand, not with the SOS: in a bad crash the phone may not send one.
 */
data class Medical(
    val blood: String = "",
    /** Allergies, medicines, conditions. */
    val notes: String = "",
    val homeName: String = "",
    val homePhone: String = "",
) {
    val isEmpty: Boolean get() = blood.isBlank() && notes.isBlank() && homePhone.isBlank()

    /** Only what's filled in; null when nothing is, which takes it off the server. */
    fun toFields(): Map<String, String>? = mapOf(
        "blood" to blood.trim(), "notes" to notes.trim(),
        "homeName" to homeName.trim().takeIf { homePhone.isNotBlank() }.orEmpty(), "homePhone" to homePhone.trim(),
    ).filterValues { it.isNotEmpty() }.ifEmpty { null }

    fun toJson(): String = JSONObject(toFields().orEmpty()).toString()

    /** One line for Settings: "O+ · Penicillin · Mum". */
    fun summary(): String = listOf(blood, notes, if (homePhone.isBlank()) "" else homeName.ifBlank { homePhone })
        .map { it.trim().replace('\n', ' ') }.filter { it.isNotEmpty() }.joinToString(" · ")

    companion object {
        val BLOOD = listOf("O+", "O−", "A+", "A−", "B+", "B−", "AB+", "AB−")
        const val MAX_NOTES = 200

        /** From the server or this phone; null if there's nothing in it. Lengths are cut: a friend's phone wrote it. */
        fun of(get: (String) -> String?): Medical? = Medical(
            blood = get("blood").orEmpty().take(5), notes = get("notes").orEmpty().take(MAX_NOTES),
            homeName = get("homeName").orEmpty().take(40), homePhone = get("homePhone").orEmpty().take(20),
        ).takeUnless { it.isEmpty }

        fun parse(json: String?): Medical = runCatching {
            val o = JSONObject(json ?: return Medical())
            of { key -> o.optString(key) }
        }.getOrNull() ?: Medical()
    }
}

/** Medical details, as a page over Settings. Saved when you leave it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MedicalPage(saved: Medical, onSave: (Medical) -> Unit, onPickHome: () -> Unit, onBack: () -> Unit) {
    // Afresh when a contact was picked: that's saved by then.
    var m by remember(saved) { mutableStateOf(saved) }
    val colors = MaterialTheme.colorScheme
    fun save() { if (m != saved) onSave(m) }
    fun close() {
        save()
        onBack()
    }
    BackHandler { close() }
    Surface(Modifier.fillMaxSize().testTag("medical_page"), color = colors.surface) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            PageHeader("Medical details", onBack = ::close)
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().imePadding()
                    .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            ) {
                Text(
                    "Friends see this on your SOS and on your card, so they can tell a doctor. Anyone with the group code can see it. " +
                        "Fill in only what you want to share; empty fields aren't.",
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                )
                Text("Blood group", style = MaterialTheme.typography.labelLarge, color = colors.primary, modifier = Modifier.padding(top = 24.dp, bottom = 4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (b in Medical.BLOOD) {
                        FilterChip(
                            selected = m.blood == b, onClick = { m = m.copy(blood = if (m.blood == b) "" else b) },
                            label = { Text(b) }, modifier = Modifier.testTag("blood_$b"),
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = m.notes, onValueChange = { m = m.copy(notes = it.take(Medical.MAX_NOTES)) },
                    label = { Text("Allergies, medicines, conditions") },
                    placeholder = { Text("e.g. allergic to penicillin") },
                    minLines = 2, maxLines = 5,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth().testTag("medical_notes"),
                )
                Text("Who to ring at home", style = MaterialTheme.typography.labelLarge, color = colors.primary, modifier = Modifier.padding(top = 24.dp, bottom = 4.dp))
                OutlinedTextField(
                    value = m.homeName, onValueChange = { m = m.copy(homeName = it.take(40)) },
                    label = { Text("Name") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.fillMaxWidth().testTag("home_name"),
                )
                OutlinedTextField(
                    value = m.homePhone, onValueChange = { m = m.copy(homePhone = it.take(20)) },
                    label = { Text("Phone number") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("home_phone"),
                )
                TextButton(onClick = { save(); onPickHome() }, modifier = Modifier.testTag("home_pick")) {
                    Icon(painterResource(Ic.person), null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Pick from contacts")
                }
                Text(
                    "Friends can ring them from your SOS. To have Convoy text them your SOS as well, add them under SOS in Settings.",
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}
