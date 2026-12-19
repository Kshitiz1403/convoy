package app.convoy

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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

    /** One line for Settings: "O+, Penicillin, Mum". */
    fun summary(): String = listOf(blood, notes, if (homePhone.isBlank()) "" else homeName.ifBlank { homePhone })
        .map { it.trim().replace('\n', ' ') }.filter { it.isNotEmpty() }.joinToString(", ")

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
@Composable
fun MedicalPage(saved: Medical, onSave: (Medical) -> Unit, onPickHome: () -> Unit, onBack: () -> Unit) {
    // Afresh when a contact was picked: that's saved by then.
    var m by remember(saved) { mutableStateOf(saved) }
    fun save() { if (m != saved) onSave(m) }
    fun close() {
        save()
        onBack()
    }
    BackHandler { close() }
    InkColumnPage("medical_page", onBack = ::close) {
        InkHeading("Medical details", "medical_title")
        InkNote(
            "Friends see this on your SOS and on your card, so they can tell a doctor. Anyone with the group code can see it. " +
                "Fill in only what you want to share.",
            Modifier.padding(top = 14.dp),
        )
        InkSection("Blood group")
        InkOptions(Medical.BLOOD.map { Triple(it, "blood_$it", m.blood == it) }) { m = m.copy(blood = if (m.blood == Medical.BLOOD[it]) "" else Medical.BLOOD[it]) }
        Spacer(Modifier.height(14.dp))
        InkField(
            m.notes, { m = m.copy(notes = it.take(Medical.MAX_NOTES)) }, "Allergies, medicines, conditions", "medical_notes", empty = "Allergic to penicillin", lines = 5,
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
        InkSection("Who to ring at home")
        InkField(m.homeName, { m = m.copy(homeName = it.take(40)) }, "Name", "home_name", empty = "Mum", keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Words))
        Spacer(Modifier.height(10.dp))
        InkField(m.homePhone, { m = m.copy(homePhone = it.take(20)) }, "Phone number", "home_phone", empty = "Add it", keyboard = KeyboardOptions(keyboardType = KeyboardType.Phone))
        InkWord("Pick from contacts", "home_pick") { save(); onPickHome() }
        InkNote("Friends can ring them from your SOS. To have Convoy text them your SOS as well, add them under SOS in Settings.")
    }
}
