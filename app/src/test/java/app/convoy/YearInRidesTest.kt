package app.convoy

import android.app.Application
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.ZoneId

/** A year of rides added up, and the page that shows it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
class YearInRidesTest {
    @get:Rule val compose = createComposeRule()

    private val india = ZoneId.of("Asia/Kolkata")
    private fun at(year: Int, month: Int, day: Int, hour: Int = 7) = LocalDateTime.of(year, month, day, hour, 0).atZone(india).toInstant().toEpochMilli()
    private val hour = 3_600_000L

    /** One rider's part. Each ride goes somewhere else, so that only parts of the same [spot] make one ride. */
    private fun part(uid: String, start: Long, km: Double, name: String = uid.replaceFirstChar { it.uppercase() }, spot: Double = 0.0, place: String? = null): RidePart {
        val route = (0..4).map { TrailPoint(18.5 + spot + it * 0.01, 73.8, start + it * hour / 2) }
        return RidePart(uid, name, RideSummary(start, start + 2 * hour, km * 1_000, hour, hour, 20.0, route, 0, emptyList()), place)
    }
    private fun rides(vararg parts: RidePart) = GroupRides.of(parts.toList(), "asha", "Asha")

    private val jan = at(2026, 1, 4)
    private val mar = at(2026, 3, 8)
    private val mar2 = at(2026, 3, 22)
    private val all = rides(
        part("asha", jan, 120.0, place = "Lonavala"), part("ravi", jan, 130.0, place = "Lonavala"),
        part("asha", mar, 300.0, place = "Mahabaleshwar"),
        part("asha", mar2, 80.0, place = "Lonavala"), part("meera", mar2, 82.0),
        part("ravi", at(2026, 6, 1), 500.0, place = "Goa"), // without me
        part("asha", at(2025, 12, 31, 23), 45.0), // set off in the old year
    )

    @Test fun `my rides and kilometres, and not the ones I wasn't on`() {
        val y = YearInRides.of(all, 2026, india)!!
        assertEquals(3, y.rides)
        assertEquals(500_000.0, y.distanceM, 0.1)
        assertEquals("3 rides, 3 hours", YearInRides.line(y))
        assertEquals(300_000.0, y.longest!!.me!!.summary.distanceM, 0.1)
        assertEquals("Mahabaleshwar", y.longest.title)
    }

    @Test fun `month by month`() {
        val y = YearInRides.of(all, 2026, india)!!
        assertEquals(listOf(120_000.0, 0.0, 380_000.0), y.months.take(3))
        assertEquals(0.0, y.months.drop(3).sum(), 0.0)
        assertEquals("March" to 380_000.0, YearInRides.best(y))
    }

    @Test fun `who rode most, over all the group's rides`() {
        val y = YearInRides.of(all, 2026, india)!!
        assertEquals(listOf("Ravi" to 630_000.0, "Asha" to 500_000.0, "Meera" to 82_000.0), y.riders.map { it.name to it.distanceM })
        assertEquals(listOf(false, true, false), y.riders.map { it.me })
        assertEquals(listOf("Lonavala", "Goa", "Mahabaleshwar"), y.places)
    }

    @Test fun `two friends with the same name stay two, and I stay one after reinstalling`() {
        val two = rides(part("r1", jan, 100.0, "Ravi"), part("r2", mar, 50.0, "Ravi"), part("old-me", at(2026, 2, 1), 60.0, "Asha"), part("asha", mar2, 40.0))
        val y = YearInRides.of(two, 2026, india)!!
        assertEquals(listOf("Ravi" to 100_000.0, "Asha" to 100_000.0, "Ravi" to 50_000.0).sortedBy { -it.second }.map { it.second }, y.riders.map { it.distanceM })
        assertEquals(2, y.riders.count { it.name == "Ravi" })
        assertEquals(1, y.riders.count { it.me })
        assertEquals(2, y.rides)
    }

    @Test fun `a ride belongs to the year it set off in`() {
        assertEquals(listOf(2026, 2025), YearInRides.years(all, india))
        assertEquals(45_000.0, YearInRides.of(all, 2025, india)!!.distanceM, 0.1)
        assertNull(YearInRides.of(all, 2024, india))
        assertNull(YearInRides.of(emptyList(), 2026, india))
    }

    @Test fun `a year I didn't ride in still shows the others`() {
        val y = YearInRides.of(rides(part("ravi", jan, 100.0)), 2026, india)!!
        assertEquals(0, y.rides)
        assertNull(y.longest)
        assertNull(YearInRides.best(y))
        assertEquals("0 rides, 0 s", YearInRides.line(y))
    }

    @Test fun `numbers as people write them`() {
        assertEquals("1,240 km", YearInRides.km(1_240_400.0))
        assertEquals("80 km", YearInRides.km(80_000.0))
        assertEquals("4.2 km", YearInRides.km(4_200.0))
    }

    // --- the page ---

    private val did = mutableListOf<String>()
    private fun show(state: RideUiState, page: RidePage = RidePage.PAST_RIDES) {
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, Fake.settings, object : NoActions() {}, FakeMap, initialPage = page) } }
        compose.mainClock.advanceTimeBy(500)
    }

    @Test fun `from the past rides, and back`() {
        show(Fake.notRiding.copy(pastRides = Fake.pastRides))
        compose.onNodeWithTag("year_open").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("year_card").assertExists()
        compose.onNodeWithTag("back").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("rides_page").assertExists()
        compose.onNodeWithTag("year_card").assertDoesNotExist()
    }

    @Test fun `the years to choose from are those with rides in them`() {
        show(Fake.notRiding.copy(pastRides = Fake.pastRides), RidePage.YEAR)
        val years = YearInRides.years(Fake.pastRides)
        assertTrue(years.size > 1)
        compose.onNodeWithTag("year_${years[0]}").assertIsSelected()
        compose.onNodeWithTag("year_${years[1]}").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("year_${years[1]}").assertIsSelected()
        compose.onNodeWithText("My ${years[1]}").assertExists()
    }

    @Test fun `without rides there's no year to show`() {
        show(Fake.notRiding.copy(pastRides = emptyList()))
        compose.onNodeWithTag("year_open").assertDoesNotExist()
    }
}
