package app.convoy

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Arrival times on the ride screen, in the destination's card, and their switch. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h1900dp-xxhdpi") // tall: no scrolling
class ArrivalsScreenTest {
    @get:Rule val compose = createComposeRule()

    private val did = mutableListOf<String>()
    private val actions = object : NoActions() {
        override fun setArrivalTimes(on: Boolean) { did += "times $on" }
        override fun watchArrivals(id: String?) { did += "watch $id" }
    }

    private fun show(state: RideUiState, settings: SettingsUiState = Fake.settings, page: RidePage = RidePage.MAP) {
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, settings, actions, FakeMap, initialPage = page) } }
        compose.mainClock.advanceTimeBy(500)
    }

    /** Before setting off: the group's places, with their times, are listed there. */
    private val before = Fake.riding.copy(rideActive = false)
    private val beforeWithTimes = before.copy(times = Fake.times)

    @Test fun `my time and road distance in the destination's row`() {
        show(beforeWithTimes)
        compose.onNodeWithTag("eta_dest", useUnmergedTree = true).assertTextContains("1 h 17 min", substring = true).assertTextContains("58 km", substring = true)
        compose.onNodeWithTag("eta_regroup", useUnmergedTree = true).assertTextContains("9 min", substring = true)
    }

    @Test fun `until it's known, the row is as it was`() {
        show(before)
        compose.onNodeWithText("by Ravi", substring = true).assertExists()
        compose.onNodeWithTag("eta_dest", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun `the destination's card lists everyone, and asks for their times only while it's open`() {
        show(beforeWithTimes)
        assertTrue(did.isEmpty())
        compose.onNodeWithText("Lonavala").performClick()
        compose.mainClock.advanceTimeBy(500)
        for (text in listOf("1 h 17 min · 58 km", "1 h 22 min · 60 km", "1 h 13 min · 57 km")) compose.onNodeWithText(text).assertExists()
        compose.onNodeWithText("with traffic", substring = true).assertExists()
        assertEquals(listOf("watch dest"), did)
        compose.onNodeWithTag("place_show").performClick()
        compose.mainClock.advanceTimeBy(500)
        assertEquals(listOf("watch dest", "watch null"), did)
    }

    @Test fun `rough times say so and credit OpenStreetMap`() {
        val rough = Fake.times.to.mapValues { (_, a) -> a.copy(etas = a.etas.mapValues { it.value.copy(trip = it.value.trip.copy(rough = true)) }) }
        show(before.copy(times = Fake.times.copy(to = rough)))
        compose.onNodeWithTag("eta_dest", useUnmergedTree = true).assertTextContains("about 1 h 15 min", substring = true)
        compose.onNodeWithText("Lonavala").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("© OpenStreetMap", substring = true).assertExists()
    }

    @Test fun `switched off, nothing is shown or asked`() {
        show(beforeWithTimes, Fake.settings.copy(arrivalTimes = false))
        compose.onNodeWithTag("eta_dest", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Lonavala").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("arrivals").assertDoesNotExist()
        assertFalse("watch dest" in did)
    }

    @Test fun `on until the rider turns it off`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(Prefs(context).arrivalTimes)
        Prefs(context).arrivalTimes = false
        assertFalse(Prefs(context).arrivalTimes)
        show(Fake.riding, page = RidePage.SETTINGS)
        compose.onNodeWithText("Arrival times").performClick()
        assertEquals(listOf("times false"), did)
    }
}
