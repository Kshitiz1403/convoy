package app.convoy

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Being in several groups: joining another, from a link or with its code, switching, and leaving. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class SwitchGroupTest {
    @get:Rule val compose = createComposeRule()

    private val did = mutableListOf<String>()
    /** What the group says when I try to join. */
    private var answers = ArrayDeque<Joining>()
    private val actions = object : NoActions() {
        override fun leaveGroup() { did += "leave" }
        override fun dismissLink() { did += "link done"; state = state.copy(linkedCode = null) }
        override fun openGroup(code: String) { did += "open $code"; state = state.copy(code = code) }
        override suspend fun joinGroup(code: String, thatsMe: Boolean, name: String?): Joining {
            did += listOfNotNull("join $code", "me".takeIf { thatsMe }, name).joinToString()
            return answers.removeFirstOrNull() ?: Joining.Done
        }
        override suspend fun createGroup(): Joining { did += "create"; return Joining.Done }
        override fun helped() { did += "helped" }
    }
    private var state by mutableStateOf(Fake.notRiding)

    private val office = MyGroup("P4WN8Q", listOf("Kabir", "Zoya"), rodeAt = Fake.NOW - 12 * 86_400_000L, openedAt = 5)
    private val empty = MyGroup("AE7CRX", openedAt = 1)
    private val several = listOf(MyGroup(Fake.notRiding.code, listOf("Meera", "Ravi"), openedAt = 9), empty, office)

    private fun show(state: RideUiState, page: RidePage = RidePage.MAP) {
        this.state = state
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(this.state, Fake.settings, actions, FakeMap, initialPage = page) } }
        settle()
    }
    private fun settle() = compose.mainClock.advanceTimeBy(700)
    private fun tap(tag: String) { compose.onNodeWithTag(tag).performClick(); settle() }
    /** Something changes while the screen is up. */
    private fun then(change: () -> Unit) { compose.runOnUiThread { change(); Snapshot.sendApplyNotifications() }; settle() }
    private fun reads(text: String) = compose.onNodeWithText(text, substring = true).assertExists()
    private fun gone(tag: String) = compose.onNodeWithTag(tag).assertDoesNotExist()

    // --- a link ---

    @Test fun `a link to another group asks first, and joining keeps this one`() {
        show(Fake.notRiding.copy(linkedCode = "P4WN8Q", groups = several.take(1)))
        reads("Join group P4WN8Q?")
        reads("You stay in your other groups, and can switch between them in Settings, Groups")
        assertEquals("nothing happens before the rider decides", emptyList<String>(), did)
        tap("link_join")
        assertEquals(listOf("join P4WN8Q", "link done"), did)
    }

    @Test fun `Not now leaves everything as it is`() {
        show(Fake.notRiding.copy(linkedCode = "P4WN8Q"))
        tap("link_not_now")
        assertEquals(listOf("link done"), did)
        gone("link_join")
    }

    @Test fun `mid-ride, joining doesn't touch the ride, and Halt is there`() {
        show(Fake.riding.copy(linkedCode = "P4WN8Q"))
        reads("You keep riding with this group.")
        compose.onNodeWithTag("halt").assertIsDisplayed()
        tap("link_join")
        assertEquals(listOf("join P4WN8Q", "link done"), did)
    }

    @Test fun `a link to the open group just opens Convoy, one to another of mine opens that`() {
        show(Fake.notRiding.copy(linkedCode = Fake.notRiding.code, groups = several))
        assertEquals(listOf("link done"), did)
        then { state = state.copy(linkedCode = "P4WN8Q") }
        assertEquals(listOf("link done", "link done", "open P4WN8Q"), did)
        gone("link_join")
    }

    @Test fun `a link that leads nowhere says so, and can be tried again`() {
        answers += Joining.Problem("There's no group with code P4WN8Q.")
        show(Fake.notRiding.copy(linkedCode = "P4WN8Q"))
        tap("link_join")
        reads("There's no group with code P4WN8Q.")
        tap("link_join")
        assertEquals(listOf("join P4WN8Q", "join P4WN8Q", "link done"), did)
    }

    @Test fun `someone there with my name is me, or I pick another`() {
        answers += Joining.Taken(Fake.riders.getValue("asha").copy(uid = "old", riding = false))
        answers += Joining.Taken(Fake.riders.getValue("asha").copy(uid = "old", riding = false))
        show(Fake.notRiding.copy(linkedCode = "P4WN8Q", myName = "Asha"))
        tap("link_join")
        tap("same_me")
        assertEquals("join P4WN8Q, me", did.last())
        tap("same_not_me")
        reads("Your other groups see the new name too")
        compose.onNodeWithTag("new_name").performTextInput("K")
        settle()
        tap("name_join")
        assertEquals(listOf("join P4WN8Q, Asha K", "link done"), did.takeLast(2))
    }

    // --- the line in Settings ---

    private fun line(text: String, state: RideUiState) {
        show(state, RidePage.SETTINGS)
        compose.onNodeWithTag("settings_groups").assertTextContains(text)
    }

    @Test fun `Settings starts with the open group, and leads to all of them`() {
        line("Open now, and 2 other groups", Fake.notRiding.copy(groups = several))
        compose.onNodeWithTag("settings_groups").assertTextContains("Meera and Ravi")
        tap("settings_groups")
        compose.onNodeWithTag("groups_page").assertExists()
        gone("settings_page")
        tap("back")
        compose.onNodeWithTag("settings_page").assertExists()
    }
    @Test fun `it says who's riding in another group`() =
        line("Open now. Dev and Kabir are riding in another group.", Fake.notRiding.copy(groups = several, ridingIn = mapOf("P4WN8Q" to listOf("Dev", "Kabir"), "AE7CRX" to emptyList())))
    @Test fun `or in several`() =
        line("Open now. Kabir is riding in other groups.", Fake.notRiding.copy(groups = several, ridingIn = mapOf("P4WN8Q" to listOf("Kabir"), "AE7CRX" to listOf("Kabir"))))
    @Test fun `without a signal nobody is said to be riding`() =
        line("Open now, and 2 other groups", Fake.notRiding.copy(groups = several, ridingIn = mapOf("P4WN8Q" to listOf("Kabir")), connected = false))
    @Test fun `during a ride it's about that`() =
        line("Riding now, and 1 other group", Fake.riding.copy(groups = several.take(2), ridingIn = mapOf("AE7CRX" to listOf("Kabir"))))
    @Test fun `one group is just there`() = line("Your group. Code ${Fake.notRiding.code}", Fake.notRiding.copy(groups = several.take(1)))
    @Test fun `with nobody in it yet, it says what to do`() =
        line("Only you so far. Share the code so friends can join.", Fake.notRiding.copy(groups = listOf(MyGroup(Fake.notRiding.code))))

    // --- the page ---

    private fun top(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top
    private fun open(name: String) = compose.onNodeWithTag("group_open").assertTextEquals(name)

    @Test fun `with one group there's nothing to switch to, but another can be added`() {
        show(Fake.notRiding.copy(groups = several.take(1)), RidePage.GROUPS)
        open("Meera and Ravi")
        reads("Ride with another group too")
        compose.onNodeWithText("Switch to").assertDoesNotExist()
        compose.onNodeWithTag("add_group").assertIsDisplayed()
        tap("leave_group")
        reads("Leave group ${Fake.notRiding.code}?")
    }

    @Test fun `a tap swaps the two groups, and then the map opens`() {
        show(Fake.notRiding.copy(groups = several, ridingIn = mapOf("AE7CRX" to listOf("Kabir"))), RidePage.GROUPS)
        open("Meera and Ravi")
        assertTrue("riding goes first", top("group_AE7CRX") < top("group_P4WN8Q"))
        reads("Riding now: Kabir")
        val place = top("group_P4WN8Q")
        val still = top("group_AE7CRX")
        compose.onNodeWithTag("group_P4WN8Q").performClick()
        compose.mainClock.advanceTimeBy(350)
        assertEquals(listOf("open P4WN8Q"), did)
        compose.onNodeWithTag("groups_page").assertExists()
        open("Kabir and Zoya")
        reads("Code P4WN8Q")
        assertEquals("the one before is where I tapped", place, top("group_${Fake.notRiding.code}"), 1f)
        assertEquals("nothing else moves", still, top("group_AE7CRX"), 1f)
        settle()
        gone("groups_page")
        gone("settings_page")
        compose.onNodeWithTag("start_ride").assertIsDisplayed()
    }

    @Test fun `friends who start riding while the page is open don't move it`() {
        show(Fake.notRiding.copy(groups = several), RidePage.GROUPS)
        val before = top("group_AE7CRX")
        then { state = state.copy(ridingIn = mapOf("AE7CRX" to listOf("Kabir"))) }
        reads("Riding now: Kabir")
        assertEquals(before, top("group_AE7CRX"), 1f)
    }

    @Test fun `without anybody riding it says when they last did`() {
        show(Fake.notRiding.copy(groups = several), RidePage.GROUPS)
        reads("Last ride ${RideText.date(office.rodeAt, Fake.NOW)}")
        reads("Group AE7CRX")
        reads("Only you so far")
    }

    @Test fun `during a ride the groups are there, but don't switch, and leaving waits too`() {
        show(Fake.riding.copy(groups = several), RidePage.GROUPS)
        reads("Riding now.")
        reads("Switch after this ride")
        reads("Leaving and switching wait until the ride is over. Joining works now.")
        compose.onNodeWithTag("group_P4WN8Q").assertIsNotEnabled()
        compose.onNodeWithTag("leave_group").assertIsNotEnabled()
        tap("group_P4WN8Q")
        assertEquals(emptyList<String>(), did)
        compose.onNodeWithTag("groups_page").assertExists()
    }

    @Test fun `a group I join during the ride is added at the end`() {
        show(Fake.riding.copy(groups = several), RidePage.GROUPS)
        then { state = state.copy(groups = several + MyGroup("Q5VD2K", listOf("Ishaan"), openedAt = 99)) }
        reads("Just joined. Open it after this ride.")
        assertTrue(top("group_Q5VD2K") > top("group_AE7CRX"))
        compose.onNodeWithTag("group_Q5VD2K").assertIsNotEnabled()
    }

    @Test fun `without a signal it switches too`() {
        show(Fake.notRiding.copy(groups = several, ridingIn = mapOf("P4WN8Q" to listOf("Kabir")), connected = false), RidePage.GROUPS)
        reads("No signal: as it was the last time.")
        compose.onNodeWithText("Riding now", substring = true).assertDoesNotExist()
        tap("group_P4WN8Q")
        assertEquals(listOf("open P4WN8Q"), did)
    }

    @Test fun `a name that a friend in another group has isn't taken`() {
        show(Fake.notRiding.copy(groups = several), RidePage.SETTINGS)
        compose.onNodeWithTag("my_name").performTextReplacement("kabir")
        settle()
        reads("There's already a Kabir in your group with Zoya, so your name stays Asha.")
    }

    @Test fun `the map screen says nothing about groups`() {
        show(Fake.notRiding.copy(groups = several))
        for (words in listOf("Kabir and Zoya", "Meera and Ravi", Fake.notRiding.code)) compose.onNodeWithText(words, substring = true).assertDoesNotExist()
    }

    @Test fun `leaving says which group opens next`() {
        show(Fake.notRiding.copy(groups = several), RidePage.GROUPS)
        tap("leave_group")
        reads("Leave group ${Fake.notRiding.code}?")
        reads("The group with Kabir and Zoya opens next.")
        reads("the code ${Fake.notRiding.code}")
        tap("confirm_leave")
        assertEquals(listOf("leave"), did)
        gone("groups_page")
    }

    // --- joining with a code ---

    private fun add(state: RideUiState = Fake.notRiding) {
        show(state, RidePage.GROUPS)
        tap("add_group")
    }

    @Test fun `a code joins, however it's typed`() {
        add()
        compose.onNodeWithTag("join_code").performTextInput("p4w")
        settle()
        compose.onNodeWithTag("join_another").assertIsNotEnabled()
        compose.onNodeWithTag("join_code").performTextInput(" n8q")
        settle()
        tap("join_another")
        assertEquals(listOf("join P4WN8Q"), did)
        gone("join_card")
        gone("groups_page")
    }

    @Test fun `without a code it starts a new group`() {
        add()
        tap("start_another")
        assertEquals(listOf("create"), did)
        gone("groups_page")
    }

    @Test fun `a wrong code says so, until it's changed`() {
        answers += Joining.Problem("There's no group with code P4WN8Q.")
        add()
        compose.onNodeWithTag("join_code").performTextInput("P4WN8Q")
        settle()
        tap("join_another")
        reads("There's no group with code P4WN8Q.")
        tap("join_code_clear")
        compose.onNodeWithText("There's no group", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("start_another").assertExists()
    }

    @Test fun `during a ride the page stays, as the ride's group does`() {
        add(Fake.riding)
        tap("start_another")
        gone("join_card")
        compose.onNodeWithTag("groups_page").assertExists()
    }

    // --- after switching ---

    @Test fun `what was open is about the other group, so it closes`() {
        show(Fake.notRiding.copy(groups = several))
        tap("group_code")
        compose.onNodeWithTag("card_close").assertExists()
        then { state = state.copy(code = "P4WN8Q", riders = emptyMap()) }
        compose.onNodeWithTag("card_close").assertDoesNotExist()
        compose.onNodeWithTag("start_ride").assertIsDisplayed()
    }

    @Test fun `a friend from another group can be helped during my ride`() {
        val kabir = Rider("kabir", "Kabir", 18.47, 73.79, 0.0, 40, Fake.NOW, null, riding = true, phone = "+919876500003")
        val sos = Halt("s1", "kabir", "Kabir", Reason.SOS, 18.47, 73.79, Fake.NOW - 5_000, cancelled = false)
        val helping = object : NoActions() {
            override fun helpHandled() { state = state.copy(helpFor = null) }
            override fun helped() { did += "helped"; state = state.copy(elsewhere = null) }
        }
        state = Fake.riding.copy(groups = several, helpFor = "kabir", elsewhere = Elsewhere("P4WN8Q", "kabir"))
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, Fake.settings, helping, FakeMap) } }
        settle()
        gone("help_card") // still being looked up
        then { state = state.copy(elsewhere = Elsewhere("P4WN8Q", "kabir", kabir, listOf(sos))) }
        compose.onNodeWithTag("help_card").assertExists()
        reads("SOS from Kabir")
        assertEquals(emptyList<String>(), did)
        tap("card_close")
        assertEquals("no longer looked at", listOf("helped"), did)
        compose.onNodeWithTag("halt").assertIsDisplayed()
    }
}
