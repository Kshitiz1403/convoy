package app.convoy

import android.app.Application
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performTextReplacement

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo

import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The past rides list, and a ride's page: everyone's trail and numbers, sharing. Not the rename dialog: on
 * the PC, a text field in a dialog never lets a test go on ([PastRidesTest] covers what renaming does).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // drawing the shareable image needs real graphics
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
class PastRidesScreenTest {
    @get:Rule val compose = createComposeRule()

    private var state by mutableStateOf(Fake.notRiding.copy(pastRides = Fake.pastRides))
    private var shared: ImageBitmap? = null
    private var renamed: String? = null
    private var seen: List<RiderTrail>? = null

    /** Does what the real list does, in memory. */
    private val actions = object : NoActions() {
        override fun openRide(id: String?) { state = state.copy(openRide = id) }
        override fun shareRideImage(image: ImageBitmap) { shared = image }
        override fun rideTrails(id: String) = seen?.let { flowOf(RideTrails(it, complete = true)) } ?: super.rideTrails(id)
        override fun renameRide(id: String, name: String) { renamed = name }
    }

    /** What the ride's own map was given; the live map underneath has no [MapStart]. */
    private var drawn: List<MapTrail> = emptyList()
    private var places: List<MapPoint> = emptyList()
    private var start: MapStart? = null
    private var padding: PaddingValues? = null
    /** Without the edges under them. */
    private val trails get() = drawn.filter { !it.id.endsWith("-edge") }
    private val map: MapSlot = { handle, _, p, trails, room, _, _ ->
        if (handle.start != null) {
            drawn = trails
            places = p
            padding = room
            start = handle.start
        }
    }

    private fun show(page: RidePage = RidePage.MAP) =
        compose.setContent { ConvoyTheme { RideContent(state, Fake.settings, actions, map, initialPage = page) } }

    @Test fun `from the map to the list to a ride, and back the same way`() {
        show()
        compose.onNodeWithTag("past_rides").performClick()
        compose.onNode(hasTestTag("big") and hasAnyAncestor(hasTestTag("rides_page")), useUnmergedTree = true).assertTextEquals("255")
        compose.onNodeWithText("Monsoon breakfast run").performClick()
        compose.onNodeWithTag("ride_title").assertTextEquals("Monsoon breakfast run")
        compose.onNodeWithTag("ride_back").performClick()
        compose.onNodeWithTag("past_ride").assertDoesNotExist()
        compose.onNodeWithTag("rides_page").assertExists()
        compose.onNodeWithTag("back").performClick()
        compose.onNodeWithTag("rides_page").assertDoesNotExist()
        compose.onNodeWithTag("start_ride").assertExists()
    }

    @Test fun `Settings has them too, during a ride as well, and Back returns there`() {
        state = state.copy(rideActive = true)
        show(RidePage.SETTINGS)
        compose.onNodeWithTag("settings_past_rides").performScrollTo().performClick()
        compose.onNodeWithTag("rides_page").assertExists()
        compose.onNodeWithTag("back").performClick()
        compose.onNodeWithTag("settings_page").assertExists()
    }

    @Test fun `no rides yet says what will be here`() {
        state = state.copy(pastRides = emptyList())
        show(RidePage.PAST_RIDES)
        compose.onNodeWithText("No rides yet").assertExists()
    }

    @Test fun `a ride that just ended shows with everyone's trail, mine on top`() {
        state = state.copy(openRide = Fake.ride.id)
        show()
        compose.waitForIdle()
        assertEquals(listOf("meera", "ravi", "asha"), trails.map { it.id })
        assertEquals("mine is black, the others grey", listOf(0.45, 0.45, 1.0), trails.map { it.opacity })
        assertEquals(listOf(3.5f, 3.5f, 4f), trails.map { it.widthDp })
        assertEquals("each has an edge under it", listOf("meera-edge", "meera", "ravi-edge", "ravi", "asha-edge", "asha"), drawn.map { it.id })
        assertNotNull(start)
        assertEquals("Ravi and I ended together, Meera turned off", listOf("You and Ravi", "Meera"), places.map { it.label })
        assertEquals("the black trail has the black name", listOf(false, true), places.map { it.faded })
        compose.onNodeWithTag("ride_whose").assertDoesNotExist()
        compose.onNodeWithText("With Meera and Ravi").assertExists()
        compose.onNodeWithText("2 halts").assertExists()
        compose.onNodeWithText("2:20 riding").assertExists()
        compose.onNodeWithTag("ride_back").performClick()
        compose.onNodeWithTag("past_ride").assertDoesNotExist()
    }

    @Test fun `a tap on a friend's name turns their trail black, with their numbers`() {
        state = state.copy(openRide = Fake.ride.id)
        show()
        says("ride_distance", "42.3")
        compose.onNodeWithTag("trail_You").assertIsSelected()
        val room = padding
        compose.onNodeWithTag("trail_Meera").performClick()
        compose.waitForIdle()
        assertEquals("on top", "meera", drawn.last().id)
        assertEquals(listOf(0.45, 0.45, 1.0), trails.map { it.opacity })
        assertEquals("a ring where hers began, and her name in black", listOf("" to false, "Meera" to false, "You and Ravi" to true), places.map { it.label to it.faded })
        assertEquals("the map stays where it is", room, padding)
        says("ride_distance", "20.4")
        compose.onNodeWithTag("ride_riding").assertTextEquals("1:07 riding")
        compose.onNodeWithTag("ride_whose").assertTextEquals("Meera's trail and numbers")
        compose.onNodeWithTag("ride_more").performClick()
        compose.onNodeWithTag("ride_whose").assertTextEquals("Meera's trail and numbers")
        compose.onNodeWithTag("ride_back").assertDoesNotExist() // only the card's now
        compose.onNodeWithTag("card_close").performClick()
        compose.onNodeWithTag("trail_You").performClick()
        compose.waitForIdle()
        assertEquals("asha", drawn.last().id)
        compose.onNodeWithTag("ride_whose").assertDoesNotExist()
    }

    @Test fun `only a friend's trail says that it's theirs, and that mine wasn't saved`() {
        state = state.copy(pastRides = listOf(Fake.onlyMeera), openRide = Fake.onlyMeera.id)
        show()
        compose.waitForIdle()
        says("ride_distance", "20.4")
        compose.onNodeWithTag("ride_about").assertTextEquals("With Meera")
        compose.onNodeWithTag("ride_whose").assertTextEquals("Meera's trail and numbers. Your phone didn't save yours.")
        assertEquals(listOf("", "Meera"), places.map { it.label })
        compose.onNodeWithTag("ride_riders").assertDoesNotExist() // nobody else to pick
        // I haven't ended mine yet: it may still be saved.
        state = state.copy(rideActive = true)
        compose.onNodeWithTag("ride_whose").assertTextEquals("Meera's trail and numbers")
    }

    @Test fun `in the list, a friend's kilometres aren't passed off as mine`() {
        state = state.copy(pastRides = listOf(Fake.onlyMeera))
        show(RidePage.PAST_RIDES)
        compose.onNodeWithText("Meera's km", substring = true).assertExists()
        compose.onNodeWithTag("rides_total").assertTextEquals("Past rides") // no total: I have none
    }

    @Test fun `a friend whose phone hasn't saved the ride has a trail but no numbers`() {
        val (mine, others) = Fake.ride.riders.partition { it.me }
        state = state.copy(pastRides = listOf(PastRide(mine + others.filter { it.uid != "ravi" })), openRide = Fake.ride.id)
        seen = Fake.trailsOf(Fake.ride.id)
        show()
        compose.onNodeWithTag("trail_Ravi").performClick()
        says("ride_distance", "–")
        compose.onNodeWithTag("ride_riding").assertDoesNotExist()
        compose.onNodeWithTag("ride_halts").assertExists() // the group's
        compose.onNodeWithTag("ride_whose").assertTextEquals("Ravi's trail, as your phone saw it. Ravi's phone hasn't saved this ride.")
    }

    @Test fun `names on the map share a mark where riders ended together`() {
        val route = Fake.ride.shown.summary.route
        fun trail(name: String, to: Int) = RiderTrail(name.lowercase(), name, "#000000", me = name == "Asha", listOf(route.take(to)))
        val riders = listOf(trail("Asha", 25), trail("Dev", 25), trail("Kabir", 25), trail("Meera", 25), trail("Ravi", 12))
        fun names(picked: String) = marks(Fake.ride, riders, picked).filter { it.label.isNotEmpty() }.map { it.label to it.faded }
        assertEquals(listOf("You, Dev and 2 more" to false, "Ravi" to true), names("asha"))
        assertEquals("the picked one first", listOf("Ravi" to false, "You, Dev and 2 more" to true), names("ravi"))
        assertEquals("the names point inwards", listOf(true, false), marks(Fake.ride, listOf(trail("Asha", 25), trail("Ravi", 6)), "asha").filter { it.solid }.map { it.labelLeft })
    }

    @Test fun `the fuel it took, for whoever filled in a mileage`() {
        state = Fake.withFuelUsed
        show()
        compose.onNodeWithTag("ride_fuel").assertTextEquals("About 1.1 litres of fuel")
        compose.onNodeWithTag("ride_more").performClick()
        says("ride_fuel_used", "1.1 litres")
        says("ride_fuel_used", "Worked out at 38\u00A0km/l")
        compose.onNodeWithTag("card_close").performClick()
        compose.onNodeWithTag("trail_Meera").performClick()
        compose.onNodeWithTag("ride_fuel").assertTextEquals("About 0.5 litres of fuel")
        compose.onNodeWithTag("ride_more").performClick()
        says("ride_fuel_used", "0.5 litres")
        says("ride_fuel_used", "Worked out at 45\u00A0km/l")
        compose.onNodeWithTag("card_close").performClick()
        compose.onNodeWithTag("trail_Ravi").performClick()
        compose.onNodeWithTag("ride_fuel").assertDoesNotExist()
        compose.onNodeWithTag("ride_more").performClick()
        compose.onNodeWithTag("ride_fuel_used").assertDoesNotExist()
    }

    @Test fun `no mileage, no fuel`() {
        state = state.copy(openRide = Fake.ride.id)
        show()
        compose.onNodeWithTag("ride_fuel").assertDoesNotExist()
        compose.onNodeWithTag("ride_more").performClick()
        compose.onNodeWithTag("ride_fuel_used").assertDoesNotExist()
    }

    @Test fun `renaming, from More`() {
        state = state.copy(openRide = Fake.ride.id)
        show()
        compose.onNodeWithTag("ride_more").performClick()
        compose.onNodeWithTag("rename_ride").performClick()
        compose.onNodeWithTag("ride_name").performTextReplacement("Lavasa with rain")
        compose.onNodeWithTag("save_name").performClick()
        assertEquals("Lavasa with rain", renamed)
        compose.onNodeWithTag("rename_card").assertDoesNotExist()
    }

    /** [text] is somewhere in what's tagged [tag]. */
    private fun says(tag: String, text: String) =
        compose.onNode(hasText(text) and (hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag))), useUnmergedTree = true).assertExists()

    @Test fun `a ride I wasn't on is in the list too, with the numbers of whoever was`() {
        show(RidePage.PAST_RIDES)
        compose.onNodeWithText("18 Oct, without you", substring = true).performClick()
        says("ride_distance", "246")
        compose.onNodeWithTag("ride_about").assertTextEquals("Meera and Ravi, without you")
        compose.onNodeWithTag("ride_whose").assertTextEquals("Ravi's trail and numbers")
        compose.onNodeWithTag("ride_more").performClick()
        compose.onNodeWithTag("ride_note").assertTextContains("Meera hasn't saved this ride yet", substring = true)
    }

    @Test fun `a friend whose phone saves the ride while I'm looking at it joins in`() {
        val (mine, others) = Fake.ride.riders.partition { it.me }
        state = state.copy(pastRides = listOf(PastRide(mine)), openRide = Fake.ride.id)
        show()
        compose.onNodeWithTag("past_ride").assertExists()
        state = state.copy(pastRides = listOf(PastRide(mine + others)))
        compose.waitForIdle()
        compose.onNodeWithTag("trail_Meera").performClick()
        says("ride_distance", "20.4")
    }

    @Test fun `says it's waiting for signal, and nothing about friends it can't know`() {
        state = state.copy(openRide = Fake.pastRides[1].id)
        show()
        compose.mainClock.advanceTimeBy(6_000)
        compose.waitForIdle()
        assertEquals(listOf("asha"), trails.map { it.id })
        assertEquals("not alone, so it says whose", listOf("", "You"), places.map { it.label })
        compose.onNodeWithTag("ride_note").assertTextEquals("Waiting for signal to save this ride for the group and get everyone's trail.")
    }

    @Test fun `a ride alone has no names on it`() {
        state = state.copy(openRide = Fake.pastRides[2].id)
        show()
        compose.waitForIdle()
        assertEquals(listOf("Start", "End"), places.map { it.label })
        compose.onNodeWithTag("ride_riders").assertDoesNotExist()
    }

    @Test fun `a stretch this phone missed is a thin line, not the road`() {
        val (a, b) = Fake.ride.shown.summary.route.let { it.take(10) to it.drop(20) }
        val ravi = RiderTrail("ravi", "Ravi", "#43A047", me = false, listOf(a, b))
        val (edge, missed, known) = lines(listOf(ravi), picked = null, "#000000", "#FFFFFF")
        assertEquals("#FFFFFF", edge.color)
        assertEquals(listOf(listOf(a.last(), b.first())), missed.segments)
        assertEquals(listOf(a, b), known.segments)
        assertTrue(missed.widthDp < known.widthDp && missed.opacity < known.opacity)
    }

    @Test fun `sharing sends a picture of the ride`() {
        state = state.copy(openRide = Fake.ride.id)
        show()
        compose.onRoot().captureToImage() // on the PC nothing is drawn until asked; a phone draws the card anyway
        compose.onNodeWithTag("share_ride").performClick()
        compose.waitUntil(5_000) { shared != null }
        assertTrue("an image of the card", shared!!.width > 500 && shared!!.height > 500)
    }
}
