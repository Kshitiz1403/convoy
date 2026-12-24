package app.convoy

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.espresso.Espresso
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Making a trip out of past rides, its page, its days, and taking it apart again. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
class TripScreensTest {
    @get:Rule val compose = createComposeRule()

    private var state by mutableStateOf(Fake.notRiding.copy(pastRides = Fake.ladakh))
    private var shared: ImageBitmap? = null
    /** What was saved, last: the trip, how many rides, and its name. */
    private var saved: Triple<String?, Int, String>? = null

    /** Does what the real list does, in memory. */
    private val actions = object : NoActions() {
        override fun openRide(id: String?) { state = state.copy(openRide = id) }
        override fun openTrip(id: String?) { state = state.copy(openTrip = id) }
        override fun saveTrip(id: String?, rides: List<String>, name: String): String {
            saved = Triple(id, rides.size, name)
            state = state.copy(pastRides = Fake.inTrip(Fake.ladakh, name) { it.id in rides })
            return "ladakh"
        }
        override fun shareRideImage(image: ImageBitmap) { shared = image }
    }

    private var drawn: List<MapTrail> = emptyList()
    private var places: List<MapPoint> = emptyList()
    private var last: MapHandle? = null
    /** Everything the map was told to show, first where it opened. */
    private val views = mutableListOf<MapStart>()
    private val map: MapSlot = { handle, _, p, trails, _, _, _ ->
        if (handle.start != null) {
            drawn = trails
            places = p
            if (last !== handle) {
                last = handle
                views += handle.start!!
                handle.attach(handle, { _, _, _ -> }, {}, { null }, { views += it })
            }
        }
    }

    private fun show(page: RidePage = RidePage.PAST_RIDES) =
        compose.setContent { ConvoyTheme { RideContent(state, Fake.settings, actions, map, initialPage = page) } }

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performClick()
    private fun says(tag: String, text: String) =
        compose.onNode(hasText(text) and (hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag))), useUnmergedTree = true).assertExists()
    /** The phone's own Back. */
    private fun back() {
        compose.waitForIdle()
        Espresso.pressBack()
        compose.waitForIdle()
    }
    private fun ride(day: Int) = Fake.ladakh.filter { it.withMe }.sortedBy { it.startedAt }[day - 1]
    private fun asTrip() { state = state.copy(pastRides = Fake.inTrip(), openTrip = "ladakh") }

    @Test fun `from a day's ride to the trip, with the days that follow on already in`() {
        show()
        state = state.copy(openRide = ride(3).id)
        tap("ride_more")
        tap("make_trip")
        compose.waitForIdle()
        says("trip_ride_${ride(3).id}", TripText.day(ride(3).startedAt, Fake.NOW) + ", this ride, 251 km")
        says("trip_ride_${ride(1).id}", "Manali to Jispa")
        val before = Fake.ladakh.single { !it.withMe }
        says("trip_ride_${before.id}", "Out")
        compose.onNodeWithText("without you", substring = true).assertExists()
        compose.onNodeWithTag("trip_next").assertTextEquals("Next, 7 rides")
        tap("trip_next")
        compose.waitForIdle()
        compose.onNodeWithTag("trip_name").assertTextContains("Manali to Kargil")
        compose.onNodeWithText("7 rides, ", substring = true).assertExists()
        compose.onNodeWithTag("trip_name").performTextReplacement("Ladakh")
        tap("trip_make")
        assertEquals(Triple(null, 7, "Ladakh"), saved)
        compose.onNodeWithTag("trip_page").assertExists()
        compose.onNodeWithTag("past_ride").assertDoesNotExist()
        compose.onNodeWithTag("ride_title").assertTextEquals("Ladakh")
        tap("ride_back")
        compose.onNodeWithTag("rides_page").assertExists()
        assertEquals("one line instead of seven, and the ride before", 2, compose.onAllNodesWithTag("ride_row").fetchSemanticsNodes().size)
        compose.onNodeWithText("7 days, ", substring = true).assertExists()
    }

    @Test fun `days can be left out, but one ride isn't a trip`() {
        show()
        state = state.copy(openRide = ride(6).id)
        tap("ride_more")
        tap("make_trip")
        for (d in 1..5) compose.onNodeWithTag("trip_ride_${ride(d).id}").performScrollTo().performClick()
        compose.onNodeWithTag("trip_next").assertIsEnabled().assertTextEquals("Next, 2 rides")
        compose.onNodeWithTag("trip_ride_${ride(7).id}").performScrollTo().performClick()
        compose.onNodeWithTag("trip_next").assertIsNotEnabled().assertTextEquals("Tick one more ride")
        compose.onNodeWithTag("trip_ride_${ride(6).id}").performScrollTo().performClick()
        compose.onNodeWithTag("trip_next").assertIsNotEnabled().assertTextEquals("Tick the rides")
        compose.onNode(hasTestTag("back") and hasAnyAncestor(hasTestTag("trip_pick"))).performClick()
        compose.onNodeWithTag("trip_pick").assertDoesNotExist()
        compose.onNodeWithTag("past_ride").assertExists()
        assertNull(saved)
    }

    @Test fun `an emptied name is the one Convoy came up with`() {
        show()
        state = state.copy(openRide = ride(3).id)
        tap("ride_more")
        tap("make_trip")
        compose.waitForIdle()
        tap("trip_next")
        compose.waitForIdle()
        compose.onNodeWithTag("trip_name").performTextReplacement("")
        tap("trip_make")
        assertEquals("Manali to Kargil", saved?.third)
    }

    @Test fun `the trip's page - what all days came to, and a trail for everyone`() {
        asTrip()
        show()
        compose.waitForIdle()
        says("ride_distance", "1,105")
        compose.onNodeWithTag("ride_about").assertTextEquals("With Meera, Kabir from day 3, Ravi until day 5")
        compose.onNodeWithTag("ride_whose").assertDoesNotExist()
        compose.onNodeWithTag("ride_halts").assertTextEquals("13 halts")
        compose.onNodeWithTag("trip_days").assertTextEquals("7 days")
        val lines = drawn.map { it.id }.filter { !it.endsWith("-edge") }
        assertEquals("one line each", setOf("asha", "kabir", "meera", "ravi"), lines.toSet())
        assertEquals(4, lines.size)
        assertEquals("mine on top", "asha", lines.last())
        assertEquals("Kargil", places.last().label)
        assertTrue("no riders' names on it", places.none { it.label in listOf("You", "Meera", "Ravi", "Kabir") })

        tap("trail_Kabir")
        compose.waitForIdle()
        compose.onNodeWithTag("trail_Kabir").assertIsSelected()
        assertEquals("kabir", drawn.last().id)
        compose.onNodeWithTag("ride_whose").assertTextEquals("Kabir's trail and numbers, from day 3")
        says("ride_distance", "923")
    }

    @Test fun `a day opens over the trip, and Back goes to the list of days again`() {
        asTrip()
        show()
        tap("trip_days")
        says("trip_day_3", "Sarchu to Leh")
        says("trip_day_3", "251")
        compose.onNodeWithTag("trip_day_3").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("past_ride").assertExists()
        compose.onNodeWithTag("trip_page").assertDoesNotExist()
        compose.onNodeWithTag("ride_title").assertTextEquals("Sarchu to Leh")
        compose.onNodeWithTag("ride_date").assertTextEquals(RideText.day(ride(3).startedAt, Fake.NOW) + ", day 3 of Ladakh")
        tap("ride_more")
        compose.onNodeWithTag("make_trip").assertDoesNotExist()
        compose.onNodeWithTag("rename_ride").assertExists()
        tap("card_close")
        back()
        compose.onNodeWithTag("past_ride").assertDoesNotExist()
        compose.onNodeWithTag("trip_day_3").assertExists()
        back()
        compose.onNodeWithTag("trip_day_3").assertDoesNotExist()
        compose.onNodeWithTag("trip_page").assertExists()
        back()
        compose.onNodeWithTag("trip_page").assertDoesNotExist()
        compose.onNodeWithTag("rides_page").assertExists()
    }

    @Test fun `the map shows the whole trip, also behind a card and after it`() {
        asTrip()
        show()
        compose.waitForIdle()
        val whole = views.single()
        tap("trip_days")
        compose.waitForIdle()
        assertEquals(2, views.size)
        assertTrue("smaller, over the card", views.last().zoom < whole.zoom - 0.5)
        assertTrue("but not the whole continent", views.last().zoom > whole.zoom - 3)
        val names = places.count { it.label.isNotEmpty() }
        compose.onNodeWithTag("trip_day_3").performClick()
        tap("ride_back")
        compose.waitForIdle()
        assertEquals("back over the card it's as it was", views[1].zoom, views.last().zoom, 0.01)
        tap("card_close")
        compose.waitForIdle()
        assertEquals("and then as at first", whole.zoom, views.last().zoom, 0.01)
        assertTrue("with more names", places.count { it.label.isNotEmpty() } > names)
    }

    @Test fun `a picked friend is still picked after looking at a day, and days without them are grey`() {
        asTrip()
        show()
        tap("trail_Kabir")
        tap("trip_days")
        compose.onNodeWithTag("trip_day_1").performClick()
        tap("ride_back")
        compose.waitForIdle()
        compose.onNodeWithTag("trip_day_1").assertExists()
        tap("card_close")
        compose.onNodeWithTag("trail_Kabir").assertIsSelected()
    }

    @Test fun `more - numbers, who made it, another name`() {
        asTrip()
        show()
        tap("ride_more")
        compose.onNodeWithText("made by Meera", substring = true).assertExists()
        says("ride_fuel_used", "33 litres")
        says("ride_stopped", "6 h 54 min")
        tap("rename_ride")
        compose.onNodeWithTag("ride_name").performTextReplacement("Ladakh 2025")
        tap("save_name")
        assertEquals(Triple("ladakh", 7, "Ladakh 2025"), saved)
        compose.waitForIdle()
        compose.onNodeWithTag("ride_title").assertTextEquals("Ladakh 2025")
    }

    @Test fun `another day more or less`() {
        asTrip()
        show()
        tap("ride_more")
        tap("trip_change")
        compose.onNodeWithTag("trip_pick_title").assertTextEquals("Change days")
        compose.onNodeWithTag("trip_next").assertTextEquals("Save, 7 rides")
        compose.onNodeWithTag("trip_ride_${ride(7).id}").performScrollTo().performClick()
        tap("trip_next")
        assertEquals("the name stays", Triple("ladakh", 6, "Ladakh"), saved)
        compose.waitForIdle()
        compose.onNodeWithTag("trip_pick").assertDoesNotExist()
        compose.onNodeWithTag("trip_page").assertExists()
    }

    @Test fun `splitting up asks once, and the rides are back in the list`() {
        asTrip()
        show()
        tap("ride_more")
        compose.onNodeWithTag("trip_split").performScrollTo().performClick()
        compose.onNodeWithText("Split Ladakh up?").assertExists()
        tap("trip_keep")
        assertNull(saved)
        tap("ride_more")
        compose.onNodeWithTag("trip_split").performScrollTo().performClick()
        tap("trip_split_yes")
        compose.waitForIdle()
        assertEquals(0, saved?.second)
        compose.onNodeWithTag("trip_page").assertDoesNotExist()
        assertTrue(compose.onAllNodesWithTag("ride_row").fetchSemanticsNodes().size > 3)
    }

    @Test fun `someone else splits it up while it's open`() {
        asTrip()
        show()
        tap("ride_more")
        tap("trip_change")
        state = state.copy(pastRides = Fake.ladakh)
        compose.waitForIdle()
        compose.onNodeWithTag("trip_pick").assertDoesNotExist()
        compose.onNodeWithTag("trip_page").assertDoesNotExist()
        compose.onNodeWithTag("rides_page").assertExists()
    }

    @Test fun `only a friend's days say so in the list`() {
        val theirs = Fake.ladakh.filter { it.withMe }.map { r -> PastRide(r.riders.filter { it.name == "Meera" }, "Asha", r.group) }
        state = state.copy(pastRides = Fake.inTrip(theirs) { true })
        show()
        compose.onNodeWithText("7 days, ", substring = true).assertExists()
        compose.onNodeWithText("without you", substring = true).assertExists()
        compose.onNodeWithTag("ride_row").performClick()
        state = state.copy(openTrip = "ladakh")
        compose.waitForIdle()
        compose.onNodeWithTag("ride_whose").assertTextEquals("Meera's trail and numbers")
        compose.onNodeWithTag("ride_riders").assertDoesNotExist()
    }

    @Test fun `sharing sends a picture of the whole trip`() {
        asTrip()
        show()
        compose.onRoot().captureToImage()
        tap("share_ride")
        compose.waitUntil(5_000) { shared != null }
        assertTrue(shared!!.width > 500 && shared!!.height > 500)
    }
}
