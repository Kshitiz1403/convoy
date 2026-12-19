package app.convoy

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The SOS texts part of Settings. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h2300dp-xxhdpi") // tall enough to show the SOS part of Settings without scrolling
class SosSettingsTest {
    @get:Rule val compose = createComposeRule()

    private val did = mutableListOf<String>()
    private val actions = object : NoActions() {
        override fun setSosTexts(on: Boolean) { did += "sos texts $on" }
        override fun setPhone(phone: String) { did += "phone $phone" }
        override fun addSosContact(contact: SosContact) { did += "add ${contact.number}" }
        override fun removeSosContact(contact: SosContact) { did += "remove ${contact.number}" }
        override fun pickSosContact() { did += "pick" }
        override fun allowSms() { did += "allow" }
        override fun setMedical(medical: Medical) { did += "medical ${medical.toFields()}" }
        override fun pickHomeContact() { did += "pick home" }
    }

    private fun show(settings: SettingsUiState) {
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(Fake.riding, settings, actions, FakeMap, initialPage = RidePage.SETTINGS) } }
        compose.mainClock.advanceTimeBy(500)
    }

    @Test fun `lists who gets texted, and adds and removes extra numbers`() {
        show(Fake.settings.copy(sosTexts = true, friendsWithNumbers = listOf("Meera", "Ravi"), sosContacts = listOf(SosContact("Mum", "+919999911111"))))
        compose.onNodeWithText("Texted if needed: Meera, Ravi").assertExists()
        compose.onNodeWithText("Mum").assertExists()
        compose.onNodeWithTag("sos_remove").performClick()
        compose.onNodeWithTag("sos_new_number").performTextInput("+91 98765 43210")
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithTag("sos_add").performClick()
        compose.onNodeWithTag("sos_pick").performClick()
        assertEquals(listOf("remove +919999911111", "add +91 98765 43210", "pick"), did)
    }

    @Test fun `your number is saved when you leave Settings`() {
        show(Fake.settings)
        compose.onNodeWithTag("my_phone").performTextInput("+91 98765 00001")
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithTag("back").performClick()
        assertEquals(listOf("phone +91 98765 00001"), did)
    }

    @Test fun `also when you go on to another page from there, and only once`() {
        show(Fake.settings)
        compose.onNodeWithTag("my_phone").performTextInput("98765 00001")
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithTag("bike_care").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("care_page").assertExists()
        assertEquals(listOf("phone 98765 00001"), did)
    }

    @Test fun `asks for the texting permission when it's missing`() {
        show(Fake.settings.copy(sosTexts = true, canSendSms = false))
        compose.onNodeWithTag("allow_sms").performClick()
        assertEquals(listOf("allow"), did)
    }

    @Test fun `says when friends can't text you yet`() {
        show(Fake.settings.copy(sosTexts = true))
        compose.onNodeWithText("Friends can't text you yet").assertExists()
        compose.onNodeWithTag("my_phone").performTextInput("98765 00001")
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("Friends can't text you yet").assertDoesNotExist()
    }

    @Test fun `no friend has a number yet`() {
        show(Fake.settings.copy(sosTexts = true))
        compose.onNodeWithText("None have added their number yet").assertExists()
    }

    @Test fun `off by default - just the switch, and turning it on`() {
        show(Fake.settings)
        compose.onNodeWithTag("sos_new_number").assertDoesNotExist()
        compose.onNodeWithText("Text your SOS").performClick()
        assertEquals(listOf("sos texts true"), did)
    }

    // --- medical details ---

    private fun openMedical() {
        compose.onNodeWithTag("medical").performClick()
        compose.mainClock.advanceTimeBy(500)
    }
    /** The page's own, over Settings'. */
    private fun leaveMedical() {
        compose.onAllNodesWithTag("back").onLast().performClick()
        compose.mainClock.advanceTimeBy(500)
    }

    @Test fun `medical details start empty, and are saved when you leave the page`() {
        show(Fake.settings)
        openMedical()
        compose.onNodeWithTag("blood_O+").performClick()
        compose.onNodeWithTag("medical_notes").performTextInput("Penicillin")
        compose.onNodeWithTag("home_name").performTextInput("Mum")
        compose.onNodeWithTag("home_phone").performTextInput("+91 99999 11111")
        compose.mainClock.advanceTimeBy(100)
        assertEquals(emptyList<String>(), did)
        leaveMedical()
        assertEquals(listOf("medical {blood=O+, notes=Penicillin, homeName=Mum, homePhone=+91 99999 11111}"), did)
        compose.onNodeWithTag("medical_page").assertDoesNotExist()
        compose.onNodeWithTag("settings_page").assertExists()
    }

    @Test fun `tapping the blood group again takes it off, and then nothing is shared`() {
        show(Fake.settings.copy(medical = Medical(blood = "O+")))
        openMedical()
        compose.onNodeWithTag("blood_O+").performClick()
        compose.mainClock.advanceTimeBy(100)
        leaveMedical()
        assertEquals(listOf("medical null"), did)
    }

    @Test fun `looking without changing anything saves nothing`() {
        show(Fake.settings.copy(medical = Medical(blood = "O+", notes = "Penicillin", homePhone = "12345")))
        compose.onNodeWithText("O+, Penicillin, 12345").assertExists()
        openMedical()
        leaveMedical()
        assertEquals(emptyList<String>(), did)
    }

    @Test fun `picking a contact keeps what was typed before`() {
        show(Fake.settings)
        openMedical()
        compose.onNodeWithTag("medical_notes").performTextInput("Asthma")
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithTag("home_pick").performClick()
        assertEquals(listOf("medical {notes=Asthma}", "pick home"), did)
    }
}
