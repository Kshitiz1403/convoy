package app.convoy

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo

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

    /** Does what the real list does, in memory. */
    private val actions = object : NoActions() {
        override fun openRide(id: String?) { state = state.copy(openRide = id) }
        override fun shareRideImage(image: ImageBitmap) { shared = image }
    }

    /** What the ride's own map was given; the live map underneath has no [MapStart]. */
    private var drawn: List<MapTrail> = emptyList()
    private var places: List<MapPoint> = emptyList()
    private var start: MapStart? = null
    private val map: MapSlot = { handle, _, p, trails, _, _, _ ->
        if (handle.start != null) {
            drawn = trails
            places = p
            start = handle.start
        }
    }

    private fun show(page: RidePage = RidePage.MAP) =
        compose.setContent { ConvoyTheme { RideContent(state, Fake.settings, actions, map, initialPage = page) } }

    @Test fun `from the map to the list to a ride, and back the same way`() {
        show()
        compose.onNodeWithTag("past_rides").performClick()
        compose.onNodeWithTag("rides_total").assertTextEquals("5 rides · you rode 255 km")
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

    @Test fun `a ride that just ended shows with everyone's trail, mine on top and the others wider`() {
        state = state.copy(openRide = Fake.ride.id)
        show()
        compose.waitForIdle()
        assertEquals(listOf("meera", "ravi", "asha"), drawn.map { it.id })
        assertEquals(listOf("#E53935", "#43A047", "#1E88E5"), drawn.map { it.color })
        assertEquals(listOf(13f, 9f, 5f), drawn.map { it.widthDp })
        assertNotNull(start)
        assertEquals("a loop ends where it began", listOf("Start and end"), places.map { it.label })
        compose.onNodeWithText("With Meera and Ravi · 2 halts").assertExists()
        compose.onNodeWithTag("ride_back").performClick()
        compose.onNodeWithTag("past_ride").assertDoesNotExist()
    }

    @Test fun `tapping a name picks out their trail, tapping again shows everyone`() {
        state = state.copy(openRide = Fake.ride.id)
        show()
        compose.onNodeWithTag("ride_distance").assertTextEquals("42.3 km")
        compose.onNodeWithTag("trail_Meera").performClick()
        compose.waitForIdle()
        assertEquals("on top", "meera", drawn.last().id)
        assertEquals(listOf(0.3, 0.3, 1.0), drawn.map { it.opacity })
        compose.onNodeWithTag("ride_distance").assertTextEquals("20.4 km")
        compose.onNodeWithTag("trail_Meera").performClick()
        compose.waitForIdle()
        assertEquals(listOf(1.0, 1.0, 1.0), drawn.map { it.opacity })
        compose.onNodeWithTag("ride_distance").assertTextEquals("42.3 km")
    }

    @Test fun `a ride I wasn't on is in the list too, with the numbers of whoever was`() {
        show(RidePage.PAST_RIDES)
        compose.onNodeWithText("Meera and Ravi, without you · 6 halts").performClick()
        compose.onNodeWithTag("ride_distance").assertTextEquals("246 km")
        compose.onNodeWithTag("ride_about").assertTextEquals("Ravi's numbers · Meera and Ravi, without you · 6 halts")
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
        compose.onNodeWithTag("ride_distance").assertTextEquals("20.4 km")
    }

    @Test fun `says it's waiting for signal, and nothing about friends it can't know`() {
        state = state.copy(openRide = Fake.pastRides[1].id)
        show()
        compose.mainClock.advanceTimeBy(6_000)
        compose.waitForIdle()
        assertEquals(listOf("asha"), drawn.map { it.id })
        assertEquals(listOf("Start", "End"), places.map { it.label })
        compose.onNodeWithTag("ride_note").assertTextEquals("Waiting for signal to save this ride for the group and get everyone's trail.")
    }

    @Test fun `a stretch this phone missed is a thin line, not the road`() {
        val (a, b) = Fake.ride.shown.summary.route.let { it.take(10) to it.drop(20) }
        val ravi = RiderTrail("ravi", "Ravi", "#43A047", me = false, listOf(a, b))
        val (missed, known) = lines(listOf(ravi), picked = null)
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
