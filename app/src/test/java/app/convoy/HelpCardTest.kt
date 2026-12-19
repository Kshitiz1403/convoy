package app.convoy

import android.app.Application
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A friend in trouble: their SOS on screen, with and without a ride, and the card with everything that helps. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
class HelpCardTest {
    @get:Rule val compose = createComposeRule()

    private val did = mutableListOf<String>()
    private val actions = object : NoActions() {
        override fun phone(uid: String) { did += "phone $uid" }
        override fun phoneNumber(number: String) { did += "phone $number" }
        override fun callEmergency() { did += "112" }
        override fun sosSeen(id: String) { did += "seen $id" }
        override fun helpHandled() { did += "handled" }
        override fun navigate(lat: Double, lng: Double) { did += "navigate $lat,$lng" }
        override fun cancelHalt(id: String) { did += "cancel $id" }
        override suspend fun placeName(lat: Double, lng: Double): String? = "Khopoli Road, Lonavala"
    }
    private val sos = Fake.haltFromRavi.copy(reason = Reason.SOS)
    private val medical = Medical(blood = "O+", notes = "Allergic to penicillin", homeName = "Mum", homePhone = "+91 99999 11111")
    private val withMedical = Fake.riders + ("ravi" to Fake.riders.getValue("ravi").copy(medical = medical))
    private val numbers = mapOf("ravi" to FriendNumber("9876500002"))

    private fun show(state: RideUiState, dialog: RideDialog? = null) {
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, Fake.settings, actions, FakeMap, dialog) } }
        compose.mainClock.advanceTimeBy(1_000)
    }
    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.mainClock.advanceTimeBy(500)
    }

    @Test fun `their SOS leads to everything that helps`() {
        show(Fake.riding.copy(halts = listOf(sos), riders = withMedical, numbers = numbers))
        tap("halt_help")
        compose.onNodeWithText("Khopoli Road, Lonavala").assertExists()
        compose.onNodeWithText("Blood group O+").assertExists()
        compose.onNodeWithText("Allergic to penicillin").assertExists()
        compose.onNodeWithText("Call Mum").assertExists()
        for (tag in listOf("help_112", "help_call", "help_home", "help_navigate")) {
            compose.onNodeWithTag(tag).performScrollTo()
            tap(tag)
        }
        // His phone was there after he sent it, so that's where he is.
        assertEquals(listOf("112", "phone ravi", "phone +91 99999 11111", "navigate 18.49,73.8"), did)
        compose.onNodeWithTag("help_card").assertExists() // the next thing on it may be needed too
    }

    @Test fun `an SOS shows without a ride too, a halt doesn't`() {
        show(Fake.notRiding.copy(halts = listOf(Fake.haltFromRavi.copy(id = "h9", uid = "meera", name = "Meera"), sos)))
        compose.onNodeWithText("SOS from Ravi").assertExists()
        compose.onNodeWithText("Meera needs fuel").assertDoesNotExist()
        tap("halt_ok")
        assertEquals(listOf("seen h1"), did)
        compose.onNodeWithText("SOS from Ravi").assertDoesNotExist()
    }

    @Test fun `a halt has no 112 button, and dismissing it isn't remembered`() {
        show(Fake.riding.copy(halts = listOf(Fake.haltFromRavi)))
        compose.onNodeWithTag("halt_help").assertDoesNotExist()
        tap("halt_ok")
        assertEquals(emptyList<String>(), did)
    }

    @Test fun `an SOS from hours ago still shows`() {
        show(Fake.riding.copy(halts = listOf(sos.copy(ts = Fake.NOW - 5 * 3_600_000))))
        compose.onNodeWithText("SOS from Ravi").assertExists()
    }

    @Test fun `but not from much longer ago`() {
        show(Fake.riding.copy(halts = listOf(sos.copy(ts = Fake.NOW - 7 * 3_600_000))))
        compose.onNodeWithText("SOS from Ravi").assertDoesNotExist()
    }

    @Test fun `one dismissed before doesn't come back`() {
        show(Fake.notRiding.copy(halts = listOf(sos), sosSeen = setOf("h1")))
        compose.onNodeWithText("SOS from Ravi").assertDoesNotExist()
    }

    @Test fun `tapping the notification opens the card`() {
        show(Fake.notRiding.copy(halts = listOf(sos), helpFor = "ravi"))
        compose.onNodeWithTag("help_card").assertExists()
        assertEquals(listOf("handled"), did)
    }

    @Test fun `from a friend's card without an SOS - their phone may be broken`() {
        show(Fake.riding.copy(riders = withMedical), RideDialog.Rider("ravi"))
        tap("rider_help")
        compose.onNodeWithText("Help for Ravi").assertExists()
        compose.onNodeWithText("Blood group O+").assertExists()
        compose.onNodeWithTag("help_call").assertDoesNotExist() // no number for him
    }

    @Test fun `says when there are no details and no location`() {
        val unknown = Fake.riders.getValue("ravi").copy(lat = null, lng = null)
        show(Fake.riding.copy(riders = Fake.riders + ("ravi" to unknown)), RideDialog.Helping("ravi"))
        compose.onNodeWithText("Ravi hasn't added medical details.").assertExists()
        compose.onNodeWithText("Ravi's location isn't known").assertExists()
        compose.onNodeWithTag("help_navigate").assertIsNotEnabled()
        compose.onNodeWithTag("help_home").assertDoesNotExist()
    }

    @Test fun `my own SOS offers 112, and says who is being texted`() {
        val mine = Fake.myHalt.copy(reason = Reason.SOS)
        show(Fake.riding.copy(halts = listOf(mine), sosTexted = mapOf("h2" to "Texting Mum")))
        compose.onNodeWithText("Texting Mum").assertExists()
        tap("halt_112")
        tap("halt_cancel")
        assertEquals(listOf("112", "cancel h2"), did)
    }

    @Test fun `tapping SOS twice is one emergency - one card, and cancelling it cancels both`() {
        val mine = Fake.myHalt.copy(reason = Reason.SOS)
        val state = Fake.riding.copy(halts = listOf(mine, mine.copy(id = "h1", ts = mine.ts - 9_000)), acks = mapOf("h1" to mapOf("ravi" to Fake.NOW)))
        show(state)
        compose.onNodeWithText("Ravi got it, waiting for Meera").assertExists() // whichever of the two it has
        tap("halt_cancel")
        assertEquals(listOf("cancel h2", "cancel h1"), did)
    }

    @Test fun `so is a friend tapping it twice`() {
        show(Fake.notRiding.copy(halts = listOf(sos, sos.copy(id = "h0", ts = sos.ts - 9_000), sos.copy(id = "m1", uid = "meera", name = "Meera"))))
        compose.onNodeWithText("SOS from Ravi").assertExists()
        compose.onNodeWithText("Meera called one too").assertExists()
        tap("halt_ok")
        assertEquals(listOf("seen h1", "seen h0"), did)
        compose.onNodeWithText("SOS from Meera").assertExists() // her turn
    }

    @Test fun `my own SOS lists a friend who isn't riding once their phone has it`() {
        val mine = Fake.myHalt.copy(reason = Reason.SOS)
        val home = Fake.riders.mapValues { it.value.copy(riding = it.key == "asha") }
        show(Fake.riding.copy(halts = listOf(mine), riders = home, acks = mapOf("h2" to mapOf("ravi" to Fake.NOW))))
        compose.onNodeWithText("Everyone got it").assertDoesNotExist() // Meera may not have
        compose.onNodeWithText("1 phone has it").assertExists()
    }

    // --- where they are ---

    private val ravi = Fake.riders.getValue("ravi")

    @Test fun `where the phone is now, if that's newer than the SOS`() {
        fun lat(riders: Map<String, Rider>) = Help.of("ravi", riders, listOf(sos), Fake.NOW)!!.lat
        assertEquals(18.6, lat(mapOf("ravi" to ravi.copy(lat = 18.6, ts = sos.ts + 60_000))))
        assertEquals(sos.lat, lat(mapOf("ravi" to ravi.copy(lat = 18.6, ts = sos.ts - 60_000))))
        assertEquals("left the group since", sos.lat, lat(emptyMap()))
        assertNull(Help.of("ravi", emptyMap(), emptyList(), Fake.NOW))
        assertNotNull(Help.of("ravi", emptyMap(), listOf(sos), Fake.NOW)!!.sos)
        assertNull("cancelled", Help.of("ravi", mapOf("ravi" to ravi), listOf(sos.copy(cancelled = true)), Fake.NOW)!!.sos)
    }

    // --- what's shared ---

    @Test fun `only what's filled in is shared, and a name without a number isn't`() {
        assertNull(Medical().toFields())
        assertNull(Medical(homeName = "Mum").toFields())
        assertEquals(mapOf("blood" to "O+"), Medical(blood = "O+", notes = "  ").toFields())
        assertEquals(medical, Medical.of(medical.toFields()!!::get))
        assertEquals(medical, Medical.parse(medical.toJson()))
        assertEquals(Medical(), Medical.parse(null))
        assertEquals(Medical(), Medical.parse("not json"))
        assertNull(Medical.of { null })
        assertEquals(Medical.MAX_NOTES, Medical.of { "x".repeat(5_000) }!!.notes.length)
    }
}
