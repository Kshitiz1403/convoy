package app.convoy

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The riding screen: what's on it, what's under More, and a friend's halt taking it over. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
class InkRideTest {
    @get:Rule val compose = createComposeRule()

    private val did = mutableListOf<String>()
    private var state by mutableStateOf(Fake.onTheWay)
    private var settings by mutableStateOf(Fake.settings)
    private val actions = object : NoActions() {
        override fun halt(reason: Reason) { did += "halt $reason" }
        override fun call(kind: RoadCall) { did += "call $kind" }
        override fun talk() { did += "talk" }
        override fun talked(send: Boolean) { did += if (send) "send" else "cancel" }
        override fun navigate(lat: Double, lng: Double) { did += "go $lat" }
        override fun phone(uid: String) { did += "phone $uid" }
        override fun sosSeen(id: String) { did += "seen $id" }
    }
    private fun show(s: RideUiState = Fake.onTheWay, more: Boolean = false) {
        state = s
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, settings, actions, FakeMap) } }
        settle()
        if (more) tap("more")
    }
    private fun settle(ms: Long = 900) = compose.mainClock.advanceTimeBy(ms)
    private fun change(s: RideUiState) { compose.runOnUiThread { state = s; Snapshot.sendApplyNotifications() }; settle() }
    private fun node(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)
    private fun tap(tag: String) { node(tag).performClick(); settle() }
    private fun shown(vararg tags: String) = tags.forEach { node(it).assertExists() }
    private fun gone(vararg tags: String) = tags.forEach { node(it).assertDoesNotExist() }
    private fun slide(tag: String, dy: Float) { node(tag).performTouchInput { down(center); repeat(8) { moveBy(Offset(0f, (dy / 8).dp.toPx())) }; up() }; Snapshot.sendApplyNotifications(); settle() }
    private fun bounds(tag: String) = node(tag).getUnclippedBoundsInRoot()
    private val fuel = Fake.haltFromRavi

    // --- riding ---

    @Test fun `only what's needed on the move`() {
        show()
        shown("arrival", "talk", "more", "halt", "mark_Ravi", "mark_Meera")
        compose.onNodeWithText("Cafe Goodluck").assertExists()
        gone("call_SLOW", "reason_SOS", "end_ride", "settings", "group_code", "fit_all", "center_me")
        node("big").assertTextEquals("12")
    }

    @Test fun `tapping the time starts directions`() {
        show()
        tap("arrival")
        assertEquals(listOf("go ${Fake.breakfast.lat}"), did)
    }

    @Test fun `nowhere to go - it asks where, and looks for it`() {
        show(Fake.riding.copy(dest = null, regroup = null))
        node("big").assertTextEquals("Where to?")
        tap("arrival")
        compose.onNodeWithTag("search_input", useUnmergedTree = true).assertExists()
    }

    @Test fun `without signal it says so`() {
        show(Fake.onTheWay.copy(connected = false))
        node("above").assertTextEquals("No signal. Halts go out later.")
    }

    @Test fun `what's still needed is under More, and one tap closes it again`() {
        show()
        tap("more")
        shown("call_SLOW", "call_WAIT", "call_ROAD", "call_POLICE", "reason_FUEL", "reason_BREAK", "reason_ISSUE", "reason_SOS", "route", "speed_dial", "share_ride", "end_ride", "settings", "halt", "talk")
        tap("call_ROAD")
        gone("call_ROAD")
        tap("more")
        tap("reason_BREAK")
        gone("reason_BREAK")
        assertEquals(listOf("call ROAD", "halt BREAK"), did)
    }

    @Test fun `it can be pulled up and down too`() {
        show()
        slide("arrival", -60f)
        shown("call_SLOW")
        slide("arrival", 60f)
        gone("call_SLOW")
        assertEquals("and Go isn't set off by that", emptyList<String>(), did)
    }

    @Test fun `Halt stays where it is, whatever's above it`() {
        show()
        val closed = bounds("halt")
        tap("more")
        assertEquals(closed, bounds("halt"))
        change(Fake.onTheWay.copy(halts = listOf(fuel)))
        assertEquals(closed, bounds("halt"))
    }

    @Test fun `a press on Halt that slips is still a press`() {
        show()
        slide("halt", 30f)
        slide("halt", -30f)
        assertEquals(listOf("halt HALT", "halt HALT"), did)
    }

    /** An SOS sets off everyone's siren. */
    private fun sosIsApart(fromPolice: Dp) {
        show(more = true)
        val sos = bounds("reason_SOS")
        assertTrue("from Police: ${sos.top - bounds("call_POLICE").bottom}", sos.top - bounds("call_POLICE").bottom >= fromPolice)
        assertTrue("from Call: ${bounds("speed_dial").left - sos.right}", bounds("speed_dial").left - sos.right >= 24.dp)
        assertTrue("Talk is on the other side", bounds("talk").left - sos.right >= 56.dp)
        assertTrue("all of it fits", bounds("call_SLOW").top > 60.dp)
    }
    @Test fun `a slip doesn't send an SOS`() = sosIsApart(fromPolice = 24.dp)
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun `also on a small phone`() = sosIsApart(fromPolice = 10.dp)

    @Test fun `big enough for gloves`() {
        show(more = true)
        for (t in listOf("talk", "more", "halt")) assertTrue("$t: ${bounds(t).let { it.bottom - it.top }}", bounds(t).let { it.bottom - it.top } >= 64.dp)
        for (t in listOf("call_SLOW", "reason_FUEL", "reason_SOS", "route", "speed_dial", "end_ride", "settings")) assertTrue(t, bounds(t).let { it.bottom - it.top } >= 56.dp)
        change(Fake.onTheWay.copy(halts = listOf(fuel)))
        for (t in listOf("halt_ok", "halt_navigate")) assertTrue(t, bounds(t).let { it.bottom - it.top } >= 64.dp)
    }

    @Test fun `right after Start ride, the same spot doesn't stop everybody yet`() {
        show(Fake.notRiding)
        change(Fake.onTheWay)
        node("halt").performClick()
        assertEquals(emptyList<String>(), did)
        settle(HALT_WAITS_MS)
        node("halt").performClick()
        assertEquals(listOf("halt HALT"), did)
    }

    @Test fun `opened in the middle of a ride, it works at once`() {
        state = Fake.onTheWay
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, settings, actions, FakeMap) } }
        compose.mainClock.advanceTimeByFrame()
        node("halt").performClick()
        assertEquals(listOf("halt HALT"), did)
    }

    @Test fun `at a stop - who's missing, and the way on to the next`() {
        show(Fake.atBreakfast)
        node("above").assertTextEquals("You're at Cafe Goodluck, waiting for Ravi")
        compose.onNodeWithText("Shell, Somatane Phata").assertExists()
        tap("arrival")
        assertEquals(listOf("go ${Fake.fuel.lat}"), did)
        change(Fake.atBreakfast.copy(visits = mapOf("s1" to Fake.atBreakfast.visits.getValue("s1") + ("ravi" to Visit(Fake.NOW)))))
        node("above").assertTextEquals("You're at Cafe Goodluck, everyone's here")
    }

    @Test fun `a friend without a position isn't on the map, so it says so`() {
        show(Fake.riding.copy(riders = Fake.riders + ("ravi" to Fake.riders.getValue("ravi").copy(lat = null, lng = null, ts = 0))))
        gone("mark_Ravi")
        node("above").assertTextEquals("No location from Ravi yet")
    }

    // --- a friend's halt ---

    @Test fun `a friend's halt fills the screen`() {
        show(Fake.onTheWay.copy(halts = listOf(fuel), numbers = mapOf("ravi" to FriendNumber("98765 00001"))))
        node("halt_headline").assertExists()
        compose.onNodeWithText("Ravi needs fuel").assertExists()
        compose.onNodeWithText("1.1 km behind").assertExists()
        shown("halt_navigate", "halt_ok", "talk", "more", "halt")
        gone("arrival", "halt_help")
        tap("halt_navigate")
        assertEquals(listOf("go ${fuel.lat}"), did)
        tap("halt_ok")
        gone("halt_card")
        shown("arrival")
    }

    @Test fun `while it's there, Call under More is calling them`() {
        show(Fake.onTheWay.copy(halts = listOf(fuel), numbers = mapOf("ravi" to FriendNumber("98765 00001"))))
        tap("more")
        compose.onNodeWithText("Call Ravi").assertExists()
        gone("speed_dial")
        tap("halt_call")
        assertEquals(listOf("phone ravi"), did)
        shown("halt_card")
    }

    @Test fun `put away, it stays away when the phone goes dark`() {
        val again = StateRestorationTester(compose)
        state = Fake.onTheWay.copy(halts = listOf(fuel))
        compose.mainClock.autoAdvance = false
        again.setContent { ConvoyTheme { RideContent(state, settings, actions, FakeMap) } }
        settle()
        tap("halt_ok")
        again.emulateSavedInstanceStateRestore()
        settle()
        shown("arrival")
        gone("halt_card")
    }

    @Test fun `an old one says how long ago`() {
        show(Fake.onTheWay.copy(halts = listOf(fuel.copy(ts = Fake.NOW - 3 * 60_000L))))
        compose.onNodeWithText("1.1 km behind, 3 min ago").assertExists()
    }

    @Test fun `More closes when one comes in`() {
        show(more = true)
        change(Fake.onTheWay.copy(halts = listOf(fuel)))
        gone("more_open")
        shown("halt_card")
    }

    @Test fun `two at once - an SOS first, and who else`() {
        val sos = fuel.copy(id = "s", uid = "meera", name = "Meera", reason = Reason.SOS, ts = Fake.NOW - 60_000)
        show(Fake.onTheWay.copy(halts = listOf(fuel, sos)))
        compose.onNodeWithText("SOS from Meera").assertExists()
        node("halt_others").assertTextEquals("Ravi called one too")
        shown("halt_help")
        tap("halt_ok")
        compose.onNodeWithText("Ravi needs fuel").assertExists()
        assertEquals(listOf("seen s"), did)
    }

    @Test fun `not riding, an SOS still fills the screen, with nothing of a ride around it`() {
        show(Fake.notRiding.copy(halts = listOf(fuel.copy(reason = Reason.SOS))))
        shown("halt_card", "halt_help", "halt_ok")
        gone("halt", "talk", "more", "start_ride")
        tap("halt_ok")
        shown("start_ride")
    }

    @Test fun `with my own SOS out, a fuel stop waits`() {
        show(Fake.onTheWay.copy(halts = listOf(fuel, Fake.myHalt.copy(reason = Reason.SOS))))
        shown("halt_card_mine")
        gone("halt_card")
    }

    // --- the big number ---

    private fun headline(arrival: ArrivalRow.State?): Pair<String, String?> {
        val route = Route.of(Fake.dest, null, emptyList(), emptyMap(), Fake.NOW)
        val line = placeLine(route.places.single(), route, Fake.riding, arrivalTimes = false)
        return Headline.of(PlaceLine(line.place, arrival, null, "", false, false, null, null, "here", null, 0), null, Fake.me).let { it.big to it.unit }
    }
    private fun inSeconds(s: Long, rough: Boolean = false) = ArrivalRow.State.OnTheWay(s, 5_000.0, Fake.NOW, rough)

    @Test fun `minutes, hours, or how far`() {
        assertEquals("12" to "min", headline(inSeconds(12 * 60)))
        assertEquals("1" to "min", headline(inSeconds(5)))
        assertEquals("1:20" to "h", headline(inSeconds(80 * 60)))
        assertEquals("2:05" to "h", headline(inSeconds(125 * 60)))
        assertEquals("an estimate", "~25" to "min", headline(inSeconds(24 * 60, rough = true)))
        assertEquals("still working it out", "50" to "km", headline(ArrivalRow.State.Working))
        assertEquals("turned off", "50" to "km", headline(null))
        assertEquals("Here" to null, headline(ArrivalRow.State.There))
    }
}
