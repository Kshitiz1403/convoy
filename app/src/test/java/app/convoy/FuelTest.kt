package app.convoy

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val MIN = 60_000L

/** The fuel range: counting it down, warnings for me and my friends, and the card to fill it in. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h1200dp-xxhdpi")
class FuelTest {
    @get:Rule val compose = createComposeRule()

    private val t0 = 1_765_000_000_000L
    private val dayAgo = t0 - 24 * 60 * MIN

    // --- counting down ---

    @Test fun `less what's been ridden since`() {
        val f = Fuel(rangeKm = 300.0, atRiddenM = 1_000_000.0, at = t0)
        assertEquals(300.0, f.leftKm(1_000_000.0), 0.01)
        assertEquals(216.5, f.leftKm(1_083_500.0), 0.01)
        assertEquals(-10.0, f.leftKm(1_310_000.0), 0.01)
    }

    @Test fun `an odometer reading adds what was ridden without Convoy`() {
        val f = Fuel(300.0, 1_000_000.0, at = t0)
        val before = Odometer(5_000, 1_000_000.0, at = t0 + 1)
        // Convoy saw 50 km, the bike did 80.
        assertEquals(220.0, f.corrected(before, Odometer(5_080, 1_050_000.0, t0 + 2))!!.leftKm(1_050_000.0), 0.01)
        assertEquals("or a little less than GPS said", 251.0, f.corrected(before, Odometer(5_049, 1_050_000.0, t0 + 2))!!.leftKm(1_050_000.0), 0.01)
        assertNull("that's more than the tank had", f.corrected(before, Odometer(5_700, 1_050_000.0, t0 + 2)))
    }

    @Test fun `but not if those kilometres may be from before the tank was filled`() {
        val f = Fuel(300.0, 1_000_000.0, at = t0)
        assertEquals(f, f.corrected(Odometer(5_000, 900_000.0, at = t0 - 1), Odometer(5_400, 1_050_000.0, t0 + 2)))
        assertEquals("the first reading", f, f.corrected(null, Odometer(5_400, 1_050_000.0, t0 + 2)))
    }

    @Test fun `remembered on the phone, with the bike's numbers`() {
        val prefs = Prefs(ApplicationProvider.getApplicationContext<Context>())
        assertNull(prefs.fuel)
        prefs.fuel = Fuel(455.5, 1_000.0, t0)
        assertEquals(Fuel(455.5, 1_000.0, t0), prefs.fuel)
        prefs.fuel = null
        assertNull(prefs.fuel)
    }

    @Test fun `off unless turned on, but who was already using it keeps it`() {
        val prefs = Prefs(ApplicationProvider.getApplicationContext<Context>())
        assertFalse(prefs.fuelOn)
        prefs.fuelByRange = false // what saving the card does
        prefs.fuel = Fuel(455.5, 1_000.0, t0)
        assertTrue(prefs.fuelOn)
        prefs.fuel = null // an odometer reading said it's used up
        assertTrue(prefs.fuelOn)
        prefs.fuelOn = false
        assertFalse("their own choice comes first", prefs.fuelOn)
    }

    @Test fun `it's an estimate, and reads like one`() {
        assertEquals(listOf(455, 85, 20, 17, 0), listOf(453.0, 83.2, 21.4, 16.8, -3.0).map(FuelText::about))
        assertEquals(12.5, FuelText.parse("12,5")!!, 0.0)
        assertNull(FuelText.parse("0"))
        assertNull(FuelText.parse("."))
        assertEquals(listOf("13", "12.5"), listOf(13.0, 12.5).map(FuelText::number))
        assertEquals(
            listOf(FuelLevel.FINE, FuelLevel.LOW, FuelLevel.LOW, FuelLevel.VERY_LOW, FuelLevel.EMPTY, FuelLevel.EMPTY),
            listOf(52.6, 52.4, 22.6, 22.4, 0.4, -5.0).map(FuelLevel::of),
        )
    }

    @Test fun `enough to get there, or not`() {
        assertEquals("Enough for Lonavala, 40 km to spare", FuelText.reach(98.0, 58_400.0, "Lonavala")?.text)
        assertFalse(FuelText.reach(70.0, 58_400.0, "Lonavala")!!.enough) // too close to call
        assertTrue(FuelText.reach(40.0, 58_400.0, "Lonavala")!!.text.startsWith("Not enough for Lonavala"))
        assertNull(FuelText.reach(null, 58_400.0, "Lonavala"))
        assertNull(FuelText.reach(98.0, null, "Lonavala"))
    }

    // --- my own warnings ---

    private val engine = AlertEngine(startedAt = t0)
    private val noted = Fuel(300.0, 0.0, at = dayAgo)
    private fun check(leftKm: Int, fuel: Fuel = noted, stillSince: Long? = null, askedFor: Boolean = false, now: Long = t0 + 60 * MIN) =
        engine.checkFuel(fuel, (fuel.rangeKm - leftKm) * 1000, stillSince, askedFor, now).map { (it as AlertAction.Chime).spoken }

    @Test fun `once at 50, at 20 and when it should be empty`() {
        assertEquals(emptyList<String>(), check(53))
        assertEquals(listOf("You have fuel for about 50 kilometers."), check(50))
        assertEquals(emptyList<String>(), check(35))
        assertEquals(listOf("Only about 20 kilometers of fuel left. Look for a petrol pump."), check(20))
        assertEquals(emptyList<String>(), check(8))
        assertEquals(listOf("By Convoy's count your tank is empty. If you've filled up, tell Convoy."), check(0))
        assertEquals(emptyList<String>(), check(-30))
    }

    @Test fun `setting off on yesterday's last drops is mentioned, what I've just filled in isn't`() {
        assertEquals(listOf("You have fuel for about 35 kilometers."), check(35))
        val now = Fuel(40.0, 0.0, at = t0 + 5 * MIN)
        assertEquals(emptyList<String>(), check(40, now))
        assertEquals(listOf("Only about 20 kilometers of fuel left. Look for a petrol pump."), check(20, now))
        assertEquals("just before setting off", emptyList<String>(), check(35, Fuel(40.0, 0.0, at = t0 - 5 * MIN)))
    }

    @Test fun `after filling up it starts over`() {
        check(50)
        assertEquals(emptyList<String>(), check(300, Fuel(300.0, 0.0, at = t0 + 70 * MIN)))
        assertEquals(1, check(50, Fuel(300.0, 0.0, at = t0 + 70 * MIN)).size)
    }

    @Test fun `stopping where a fuel stop is likely, it asks for the new number, once`() {
        val stopped = t0 + 30 * MIN
        check(45)
        assertEquals("only just stopped", emptyList<String>(), check(45, stillSince = stopped, now = stopped + MIN))
        assertEquals(listOf("If you're filling up, tell Convoy how much is in the tank."), check(45, stillSince = stopped, now = stopped + 2 * MIN))
        assertEquals(emptyList<String>(), check(45, stillSince = stopped, now = stopped + 9 * MIN))
        val filled = Fuel(300.0, 0.0, at = stopped + 5 * MIN)
        assertEquals("told it already", emptyList<String>(), check(300, filled, stillSince = stopped, askedFor = true, now = stopped + 12 * MIN))
    }

    @Test fun `with plenty left it only asks if someone wanted fuel`() {
        val stopped = t0 + 30 * MIN
        assertEquals(emptyList<String>(), check(200, stillSince = stopped, now = stopped + 5 * MIN))
        assertEquals(1, check(200, stillSince = stopped, askedFor = true, now = stopped + 5 * MIN).size)
    }

    @Test fun `nothing filled in, nothing said`() = assertTrue(engine.checkFuel(null, 5_000.0, null, true, t0).isEmpty())

    // --- friends ---

    private fun ravi(fuelKm: Int?, riding: Boolean = true, age: Long = 0) =
        Rider("ravi", "Ravi", 18.5, 73.8, 10.0, 80, t0 - age, null, riding, fuelKm = fuelKm)
    private fun friends(r: Rider) = engine.checkFriendsFuel(mapOf("ravi" to r, "me" to ravi(5).copy(uid = "me")), "me", t0).map { (it as AlertAction.Chime).spoken }

    @Test fun `a friend running low is told once, and again after they've filled up`() {
        assertEquals(emptyList<String>(), friends(ravi(120)))
        assertEquals(listOf("Ravi has fuel for about 50 kilometers."), friends(ravi(50)))
        assertEquals(emptyList<String>(), friends(ravi(45)))
        assertEquals(listOf("Ravi has fuel for about 20 kilometers."), friends(ravi(20)))
        assertEquals(emptyList<String>(), friends(ravi(400)))
        assertEquals(1, friends(ravi(50)).size)
    }

    @Test fun `not from someone who isn't riding, has no signal or doesn't say`() {
        assertEquals(emptyList<String>(), friends(ravi(10, riding = false)))
        assertEquals(emptyList<String>(), friends(ravi(10, age = 10 * MIN)))
        assertEquals(emptyList<String>(), friends(ravi(null)))
    }

    @Test fun `the smallest tank comes first`() {
        val meera = ravi(40).copy(uid = "meera", name = "Meera")
        assertEquals(listOf("Meera" to 40, "Ravi" to 120), FuelText.friends(listOf(ravi(120), meera, ravi(7).copy(uid = "me")), "me", t0).map { (r, km) -> r.name to km })
        assertTrue(FuelText.friends(listOf(ravi(null)), "me", t0).isEmpty())
    }

    // --- the card ---

    private val did = mutableListOf<String>()
    private var state by mutableStateOf(Fake.riding)
    private var settings by mutableStateOf(Fake.settings.copy(fuel = true))
    private val actions = object : NoActions() {
        override fun setFuel(rangeKm: Double, kmPerLitre: Double?, tankLitres: Double?, added: Double?) {
            did += "$rangeKm $kmPerLitre $tankLitres" + (added?.let { ", $it added" } ?: "")
            // As the app does it.
            if (tankLitres != null) state = state.copy(fillUps = FillUps.add(state.fillUps, FillUp(state.now, state.riddenM, full = true), state.odometer))
        }
        override fun noteLitres(litres: Double, odoKm: Int?) {
            did += "took $litres $odoKm"
            state = state.copy(fillUps = FillUps.answered(state.fillUps, litres, odoKm))
        }
        override fun useMileage(kmPerLitre: Double) { did += "use $kmPerLitre" }
        override fun findPetrolPump() { did += "pump" }
        override fun fuelHandled() { did += "handled" }
        override fun setFuelOn(on: Boolean) { did += "fuel $on" }
    }
    private fun show(s: RideUiState, dialog: RideDialog? = RideDialog.Fuel, page: RidePage = RidePage.MAP) {
        state = s
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, settings, actions, FakeMap, dialog, page) } }
        settle()
    }
    private fun settle() = compose.mainClock.advanceTimeBy(900)
    private fun tap(tag: String) { compose.onNodeWithTag(tag, useUnmergedTree = true).performClick(); settle() }
    private fun type(tag: String, text: String) { compose.onNodeWithTag(tag).performTextReplacement(text); settle() }
    private fun typed(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    private fun note(text: String) = compose.onNodeWithTag("fuel_note").assertTextContains(text, substring = true)

    @Test fun `litres and mileage`() {
        show(Fake.riding, dialog = null)
        tap("more")
        compose.onNodeWithText("Set fuel").assertExists()
        tap("fuel")
        compose.onNodeWithTag("fuel_save").assertIsNotEnabled()
        type("fuel_litres", "13")
        compose.onNodeWithTag("fuel_save").assertIsNotEnabled()
        type("fuel_mileage", "35")
        note("About 455 km")
        tap("fuel_is_full")
        tap("fuel_save")
        assertEquals(listOf("455.0 35.0 13.0"), did)
        compose.onNodeWithTag("fuel_card").assertDoesNotExist()
    }

    @Test fun `next time a full tank is one tap`() {
        show(Fake.riding.copy(kmPerLitre = 35.0, tankLitres = 13.0, fuelLeftKm = 33.0))
        compose.onNodeWithText("13 litres, 455 km").assertExists()
        compose.onNodeWithTag("fuel_litres").assertDoesNotExist()
        tap("fuel_full")
        assertEquals(listOf("455.0 35.0 13.0"), did)
        compose.onNodeWithTag("fuel_card").assertDoesNotExist()
    }

    @Test fun `also when Convoy thinks the tank is empty`() {
        show(Fake.riding.copy(kmPerLitre = 35.0, tankLitres = 13.0))
        compose.onNodeWithTag("fuel_card").assertTextEquals("Filled up?")
        compose.onNodeWithTag("fuel_added").assertDoesNotExist()
        tap("fuel_full")
        assertEquals(listOf("455.0 35.0 13.0"), did)
    }

    @Test fun `filled up, but how big the tank is isn't known yet`() {
        show(Fake.riding.copy(kmPerLitre = 35.0, fuelLeftKm = 33.0))
        tap("fuel_full")
        assertEquals(emptyList<String>(), did)
        type("fuel_litres", "13")
        tap("fuel_save")
        assertEquals(listOf("455.0 35.0 13.0"), did)
    }

    @Test fun `another amount isn't a full tank`() {
        show(Fake.riding.copy(kmPerLitre = 35.0, tankLitres = 13.0, fuelLeftKm = 33.0))
        tap("fuel_other")
        assertEquals("35", typed("fuel_mileage"))
        tap("fuel_is_full")
        assertEquals("13", typed("fuel_litres"))
        type("fuel_litres", "6")
        tap("fuel_save")
        assertEquals(listOf("210.0 35.0 null"), did)
    }

    @Test fun `five litres on top of what was left, but not more than the tank holds`() {
        show(Fake.riding.copy(kmPerLitre = 40.0, tankLitres = 13.0, fuelLeftKm = 33.0))
        tap("fuel_added")
        compose.onNodeWithTag("fuel_by_range").assertDoesNotExist()
        type("fuel_litres", "5")
        note("About 235 km, with what was left")
        type("fuel_litres", "12.8")
        tap("fuel_save")
        assertEquals(listOf("520.0 40.0 null, 12.8 added"), did)
    }

    @Test fun `topping up needs to know what was left`() {
        show(Fake.riding.copy(kmPerLitre = 40.0))
        compose.onNodeWithTag("fuel_added").assertDoesNotExist()
    }

    @Test fun `back to how things stand, without saving`() {
        show(Fake.riding.copy(kmPerLitre = 40.0, fuelLeftKm = 33.0))
        tap("fuel_added")
        type("fuel_litres", "5")
        tap("fuel_back")
        compose.onNode(hasTestTag("big") and hasAnyAncestor(hasTestTag("card")), useUnmergedTree = true).assertTextEquals("35")
        assertEquals(emptyList<String>(), did)
    }

    @Test fun `or the range from the bike's display`() {
        show(Fake.riding)
        tap("fuel_by_range")
        type("fuel_range", "212")
        compose.onNodeWithTag("fuel_save").assertIsEnabled()
        tap("fuel_save")
        assertEquals(listOf("212.0 null null"), did)
    }

    @Test fun `it opens the way it was used last`() {
        show(Fake.riding.copy(fuelByRange = true))
        compose.onNodeWithTag("fuel_range").assertExists()
        compose.onNodeWithTag("fuel_litres").assertDoesNotExist()
        compose.onNodeWithTag("fuel_pump").assertExists()
    }

    @Test fun `and then filling up asks for the new range`() {
        show(Fake.riding.copy(fuelByRange = true, kmPerLitre = 35.0, tankLitres = 13.0, fuelLeftKm = 33.0))
        compose.onNodeWithText("Enter the new range").assertExists()
        compose.onNodeWithTag("fuel_other").assertDoesNotExist()
        tap("fuel_full")
        type("fuel_range", "390")
        tap("fuel_save")
        assertEquals(listOf("390.0 null null"), did)
    }

    @Test fun `nonsense can't be saved`() {
        show(Fake.riding.copy(kmPerLitre = 35.0))
        type("fuel_litres", "abc")
        assertEquals("", typed("fuel_litres"))
        type("fuel_litres", "1300")
        compose.onNodeWithTag("fuel_save").assertIsNotEnabled()
    }

    @Test fun `is it enough to get there, and how are the others doing`() {
        show(Fake.onTheWay.copy(fuelLeftKm = 33.0, riders = Fake.riders + ("ravi" to Fake.riders.getValue("ravi").copy(fuelKm = 40))))
        compose.onNode(hasTestTag("big") and hasAnyAncestor(hasTestTag("card")), useUnmergedTree = true).assertTextEquals("35")
        compose.onNodeWithTag("fuel_reach").assertTextEquals("Not enough for Lonavala, 58 km away")
        compose.onNode(hasTestTag("fuel_of_ravi") and hasAnyDescendant(hasText("Ravi")) and hasAnyDescendant(hasText("40 km"))).assertExists()
        compose.onNodeWithTag("fuel_of_meera").assertDoesNotExist() // doesn't say
        tap("fuel_pump")
        assertEquals(listOf("pump"), did)
    }

    // --- the real mileage ---

    /** At the pump, 312 km after the tank was last full, and 42 km/l typed in. */
    private val atThePump = Fake.riding.copy(
        kmPerLitre = 42.0, tankLitres = 13.0, fuelLeftKm = 233.0, riddenM = 1_312_000.0,
        fillUps = listOf(FillUp(Fake.NOW - 10 * 86_400_000L, 1_000_000.0, full = true)),
    )
    private fun big() = compose.onNode(hasTestTag("big") and hasAnyAncestor(hasTestTag("card")), useUnmergedTree = true)

    @Test fun `filled up again, how much it took tells the real mileage`() {
        show(atThePump)
        compose.onNodeWithTag("fuel_counted").assertTextEquals("Counted down at 42\u00A0km/l, as you typed")
        tap("fuel_full")
        assertEquals("one tap still saves it", listOf("546.0 42.0 13.0"), did)
        compose.onNodeWithTag("filled_up_card").assertExists()
        compose.onNodeWithTag("fuel_odometer").assertDoesNotExist()
        compose.onNodeWithTag("fuel_since").assertTextContains("you rode 312\u00A0km with Convoy.", substring = true)
        compose.onNodeWithTag("fuel_took_save").assertIsNotEnabled()
        type("fuel_took", "8.2")
        tap("fuel_took_save")
        big().assertTextEquals("38")
        compose.onNodeWithTag("mileage_based").assertTextEquals("312\u00A0km with Convoy, 8.2 litres at the pump. You had typed 42.")
        compose.onNodeWithTag("mileage_but").assertTextEquals("Any ride without Convoy makes this too low.")
        tap("mileage_use")
        assertEquals(listOf("546.0 42.0 13.0", "took 8.2 null", "use 38.0"), did)
        compose.onNodeWithTag("mileage_card").assertDoesNotExist()
    }

    @Test fun `nobody has to answer`() {
        show(atThePump)
        tap("fuel_full")
        tap("fuel_skip")
        compose.onNodeWithTag("filled_up_card").assertDoesNotExist()
        assertEquals(listOf("546.0 42.0 13.0"), did)
    }

    @Test fun `the first full tank isn't asked about`() {
        show(atThePump.copy(fillUps = emptyList()))
        tap("fuel_full")
        compose.onNodeWithTag("filled_up_card").assertDoesNotExist()
    }

    @Test fun `with odometer readings on, it's asked for too`() {
        settings = settings.copy(odometer = true)
        val last = atThePump.fillUps.single().copy(odoKm = 24_000)
        show(atThePump.copy(fillUps = listOf(last), odometer = Odometer(24_290, 1_290_000.0, Fake.NOW - 86_400_000L)))
        tap("fuel_full")
        assertEquals("22 km since that reading", "24312", typed("fuel_odometer"))
        compose.onNodeWithTag("fuel_since").assertTextContains("Convoy's guess", substring = true)
        type("fuel_odometer", "24380")
        compose.onNodeWithTag("fuel_since").assertTextContains(": 380\u00A0km by the odometer.", substring = true)
        type("fuel_took", "10")
        tap("fuel_took_save")
        big().assertTextEquals("38")
        compose.onNodeWithTag("mileage_based").assertTextEquals("380\u00A0km by the odometer, 10 litres at the pump. You had typed 42.")
        compose.onNodeWithTag("mileage_but").assertDoesNotExist()
        tap("mileage_keep")
        assertEquals(listOf("546.0 42.0 13.0", "took 10.0 24380"), did)
    }

    @Test fun `a number that's far off isn't pushed`() {
        show(atThePump.copy(riddenM = 1_172_000.0))
        tap("fuel_full")
        type("fuel_took", "8.2")
        tap("fuel_took_save")
        big().assertTextEquals("21")
        compose.onNodeWithTag("mileage_but").assertTextContains("Far below the 42 you typed.", substring = true)
        compose.onNodeWithText("Use 21").assertExists()
        tap("mileage_keep")
        assertEquals(listOf("546.0 42.0 13.0", "took 8.2 null"), did)
    }

    @Test fun `too short to tell, it says so and closes`() {
        show(atThePump.copy(riddenM = 1_060_000.0))
        tap("fuel_full")
        compose.onNodeWithTag("fuel_since").assertTextContains("too short to tell", substring = true)
        type("fuel_took", "1.5")
        tap("fuel_took_save")
        compose.onNodeWithTag("mileage_card").assertDoesNotExist()
        assertEquals("kept for the next one", 1.5, state.fillUps.last().litres!!, 0.0)
    }

    @Test fun `the second tap of a double tap isn't an answer`() {
        show(atThePump)
        tap("fuel_full")
        type("fuel_took", "8.2")
        compose.onNodeWithTag("fuel_took_save", useUnmergedTree = true).performClick()
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithTag("mileage_use", useUnmergedTree = true).performClick()
        settle()
        compose.onNodeWithTag("mileage_card").assertExists()
        assertFalse("use 38.0" in did)
    }

    @Test fun `what it says about the mileage`() {
        fun said(km: Double, litres: Double, odometer: Boolean, before: Double = 42.0, measured: Boolean = false) =
            MileageText.said(Measured(km, litres, odometer), before, measured).let { "${it.based}|${it.but}" }.replace('\u00A0', ' ')
        assertEquals("1,312 km by the odometer, 34.5 litres at the pump. Last time it was 42.|null", said(1_312.0, 34.5, true, measured = true))
        assertEquals("420 km by the odometer, 10 litres at the pump. Just what you typed.|null", said(420.0, 10.0, true))
        assertEquals("172 km by the odometer, 8.23 litres at the pump.|Far below the 42 you typed. Maybe the tank wasn't full last time.", said(172.0, 8.23, true))
        assertEquals("630 km with Convoy, 10 litres at the pump.|Far above the 42 from last time. Maybe Convoy didn't hear about a fill-up in between.", said(630.0, 10.0, false, measured = true))
    }

    @Test fun `the card says where the mileage is from`() {
        show(atThePump.copy(kmPerLitre = 38.0, mileageMeasured = true))
        compose.onNodeWithTag("fuel_counted").assertTextEquals("Counted down at 38\u00A0km/l, measured at the pump")
        compose.runOnUiThread { state = state.copy(fuelByRange = true); Snapshot.sendApplyNotifications() }
        settle()
        compose.onNodeWithTag("fuel_counted").assertTextEquals("Counted down from what you told Convoy")
    }

    @Test fun `a tap on the notification opens it, from any page`() {
        show(Fake.riding.copy(fuelRequested = true), dialog = null, page = RidePage.SETTINGS)
        compose.onNodeWithTag("fuel_card").assertExists()
        assertEquals(listOf("handled"), did)
    }

    @Test fun `before a ride too, if it's on`() {
        show(Fake.notRiding.copy(fuelLeftKm = 182.0), dialog = null)
        compose.onNodeWithText("Fuel for 180 km").assertExists()
        compose.runOnUiThread { settings = settings.copy(fuel = false); Snapshot.sendApplyNotifications() }
        settle()
        compose.onNodeWithTag("fuel").assertDoesNotExist()
    }

    @Test fun `a friend's card says how far theirs goes`() {
        show(Fake.riding.copy(riders = Fake.riders + ("ravi" to Fake.riders.getValue("ravi").copy(fuelKm = 40))), RideDialog.Rider("ravi"))
        compose.onNodeWithText("Fuel for about 40 km", substring = true).assertExists()
    }

    @Config(qualifiers = "w411dp-h2400dp-xxhdpi") // tall: no scrolling
    @Test fun `the setting`() {
        show(Fake.notRiding, dialog = null, page = RidePage.SETTINGS)
        compose.onNodeWithText("Fuel range").performClick()
        assertEquals(listOf("fuel false"), did)
        compose.runOnUiThread { settings = Fake.settings; Snapshot.sendApplyNotifications() }
        settle()
        compose.onNodeWithText("Fuel range").performClick()
        assertEquals("off unless turned on", listOf("fuel false", "fuel true"), did)
    }
}
