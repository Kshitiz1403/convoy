package app.convoy

import android.app.Application
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/** Bike care: when something is due, what's said about it, and the page it's filled in on. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
class CareTest {
    @get:Rule val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 19).toEpochDay()
    private val km = 1_000.0
    private val chain = CareRecord(everyKm = 500, doneDay = today - 20, doneRiddenM = 2_000 * km)
    private val service = CareRecord(everyKm = 3_000, everyMonths = 6, doneDay = LocalDate.of(2026, 9, 1).toEpochDay(), doneRiddenM = 1_000 * km)

    private fun of(item: CareItem, r: CareRecord, ridden: Double = 2_100 * km, odo: Odometer? = null) = Care.state(item, r, ridden, odo, today)
    private fun paper(item: CareItem, days: Int) = of(item, CareRecord(untilDay = today + days))

    // --- when ---

    @Test fun `the chain goes by the kilometres since it was done`() {
        val fine = of(CareItem.CHAIN, chain)
        assertEquals(400 to CareLevel.FINE, fine.kmLeft to fine.level)
        assertEquals("400 km to go", CareText.status(fine))
        assertEquals(CareLevel.SOON, of(CareItem.CHAIN, chain, ridden = 2_455 * km).level)
        val due = of(CareItem.CHAIN, chain, ridden = 2_540 * km)
        assertEquals(CareLevel.DUE to "40 km overdue", due.level to CareText.status(due))
        assertEquals("Due now", CareText.status(of(CareItem.CHAIN, chain, ridden = 2_500 * km)))
    }

    @Test fun `the odometer also knows of kilometres without Convoy`() {
        val r = chain.copy(doneOdoKm = 24_000)
        // 100 km with Convoy, but the odometer was read at 24,450 in between.
        val odo = Odometer(readingKm = 24_450, atRiddenM = 2_080 * km)
        assertEquals(470, Care.kmSince(r, 2_100 * km, odo))
        assertEquals("a reading that's lower doesn't take any away", 100, Care.kmSince(r, 2_100 * km, odo.copy(readingKm = 20_000)))
        assertEquals("without a reading then, Convoy's own count", 100, Care.kmSince(chain, 2_100 * km, odo))
    }

    @Test fun `the service is due by kilometres or months, whichever comes first`() {
        val s = of(CareItem.SERVICE, service)
        assertEquals(1_900 to 72, s.kmLeft to s.daysLeft) // 1 March
        assertEquals("1,900 km or 72 days to go", CareText.status(s))
        assertEquals(CareLevel.DUE, of(CareItem.SERVICE, service.copy(doneDay = LocalDate.of(2026, 6, 10).toEpochDay())).level)
        assertEquals("9 days overdue", CareText.status(of(CareItem.SERVICE, service.copy(doneDay = LocalDate.of(2026, 6, 10).toEpochDay()))))
        assertEquals(CareLevel.DUE, of(CareItem.SERVICE, service, ridden = 4_100 * km).level)
        assertNull("only by km", of(CareItem.SERVICE, service.copy(everyMonths = 0)).daysLeft)
    }

    @Test fun `papers are good until the last day, and mentioned in time to renew them`() {
        assertEquals(CareLevel.FINE, paper(CareItem.PUC, 15).level)
        assertEquals(CareLevel.SOON, paper(CareItem.PUC, 14).level)
        assertEquals("insurance takes longer to arrange", CareLevel.SOON, paper(CareItem.INSURANCE, 30).level)
        assertEquals(CareLevel.SOON to "Runs out today", paper(CareItem.PUC, 0).let { it.level to CareText.status(it) })
        assertEquals(CareLevel.DUE to "Ran out yesterday", paper(CareItem.PUC, -1).let { it.level to CareText.status(it) })
        assertEquals("Runs out in 1 day", CareText.status(paper(CareItem.PUC, 1)))
        assertEquals("Good until 19 Mar 2027", CareText.status(paper(CareItem.INSURANCE, 90)))
    }

    // --- what's brought up ---

    @Test fun `the most pressing first, the chain not before it's due, and not what was put off`() {
        val soonChain = of(CareItem.CHAIN, chain, ridden = 2_480 * km)
        val dueChain = of(CareItem.CHAIN, chain, ridden = 2_600 * km)
        val insurance = paper(CareItem.INSURANCE, 20)
        val puc = paper(CareItem.PUC, -3)
        val now = 1_000_000L
        assertEquals(emptyList<CareItem>(), Care.toMention(listOf(soonChain, paper(CareItem.PUC, 60)), emptyMap(), now).map { it.item })
        assertEquals(listOf(CareItem.PUC, CareItem.CHAIN, CareItem.INSURANCE), Care.toMention(listOf(dueChain, insurance, puc), emptyMap(), now).map { it.item })
        assertEquals(listOf(CareItem.CHAIN, CareItem.INSURANCE), Care.toMention(listOf(dueChain, insurance, puc), mapOf(CareItem.PUC to now + 1), now).map { it.item })
        assertEquals("later has come", 3, Care.toMention(listOf(dueChain, insurance, puc), mapOf(CareItem.PUC to now), now).size)
    }

    @Test fun `what the reminder says`() {
        assertEquals("Your chain needs cleaning and oil", CareText.headline(of(CareItem.CHAIN, chain, ridden = 2_540 * km)))
        assertEquals("Your PUC ran out 3 days ago", CareText.headline(paper(CareItem.PUC, -3)))
        assertEquals("Your insurance runs out in 20 days", CareText.headline(paper(CareItem.INSURANCE, 20)))
        assertEquals("Reminds you of the chain, the service, insurance and PUC in time", CareText.summary(emptyList()))
        assertEquals("Chain and PUC: all fine", CareText.summary(listOf(of(CareItem.CHAIN, chain), paper(CareItem.PUC, 90))))
        assertEquals("Chain: 40 km overdue · PUC: runs out in 9 days", CareText.summary(listOf(of(CareItem.CHAIN, chain, ridden = 2_540 * km), paper(CareItem.PUC, 9))))
    }

    // --- keeping it ---

    @Test fun `done now starts counting again, also by the odometer`() {
        val odo = Odometer(24_450, 2_080 * km)
        val r = Care.done(chain, 2_540 * km, odo, today)
        assertEquals(CareRecord(500, 0, today, 2_540 * km, 24_910), r)
        assertEquals(500, Care.state(CareItem.CHAIN, r, 2_540 * km, odo, today).kmLeft)
    }

    @Test fun `done some kilometres ago, also from before Convoy`() {
        val r = Care.doneEarlier(CareRecord(everyKm = 500), kmAgo = 120, day = today, riddenM = 50 * km, odometer = null)
        assertEquals(120, Care.kmSince(r, 50 * km, null))
        assertEquals(150, Care.kmSince(r, 80 * km, null))
    }

    @Test fun `it survives being stored`() {
        val prefs = Prefs(ApplicationProvider.getApplicationContext())
        assertTrue(prefs.care.isEmpty() && prefs.careLater.isEmpty())
        val all = mapOf(CareItem.CHAIN to chain.copy(doneOdoKm = 24_000, doneRiddenM = -70 * km), CareItem.SERVICE to service, CareItem.PUC to CareRecord(untilDay = today))
        prefs.care = all
        assertEquals(all, prefs.care)
        prefs.careLater = mapOf(CareItem.PUC to 5L, CareItem.CHAIN to 6L)
        prefs.careLater = mapOf(CareItem.PUC to 7L)
        assertEquals(mapOf(CareItem.PUC to 7L), prefs.careLater)
        assertEquals(emptyMap<CareItem, CareRecord>(), Care.parse("not json"))
    }

    @Test fun `days are the phone's, and the date picker's are London's`() {
        val zone = ZoneId.of("Asia/Kolkata")
        val justAfterMidnight = LocalDate.of(2026, 12, 19).atStartOfDay(zone).plusMinutes(5).toInstant().toEpochMilli()
        assertEquals(today, Care.today(justAfterMidnight, zone))
        assertEquals(today, CareText.fromPicker(CareText.toPicker(today)))
    }

    // --- the screens ---

    private val did = mutableListOf<String>()
    private val saved = mutableListOf<CareRecord?>()
    private val actions = object : NoActions() {
        override val care = object : CareActions {
            override fun save(item: CareItem, record: CareRecord?) { did += "save ${item.key}"; saved += record }
            override fun done(item: CareItem) { did += "done ${item.key}" }
            override fun later(item: CareItem) { did += "later ${item.key}" }
        }
    }
    private val overdue = of(CareItem.CHAIN, chain, ridden = 2_540 * km)

    private fun show(state: RideUiState, page: RidePage = RidePage.MAP) {
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, Fake.settings, actions, FakeMap, initialPage = page) } }
        settle()
    }
    private fun settle() = compose.mainClock.advanceTimeBy(600)
    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        settle()
    }

    @Test fun `the reminder is there before a ride, with Done and not now`() {
        show(Fake.notRiding.copy(care = listOf(overdue, paper(CareItem.PUC, 9))))
        compose.onNodeWithText("Your chain needs cleaning and oil").assertExists()
        compose.onNodeWithText("40 km overdue, and 1 more").assertExists()
        tap("care_banner_done")
        tap("care_banner_later")
        assertEquals(listOf("done chain", "later chain", "later puc"), did)
        tap("care_banner")
        compose.onNodeWithTag("care_page").assertExists()
    }

    @Test fun `not during a ride, and not when all is well`() {
        show(Fake.riding.copy(care = listOf(overdue)))
        compose.onNodeWithTag("care_banner").assertDoesNotExist()
    }

    @Test fun `nothing filled in, nothing said`() {
        show(Fake.notRiding)
        compose.onNodeWithTag("care_banner").assertDoesNotExist()
    }

    @Test fun `filling in the chain - 120 km ago`() {
        show(Fake.notRiding.copy(riddenM = 2_100 * km), RidePage.CARE)
        tap("care_chain")
        compose.onNodeWithTag("care_km_500").assertIsSelected()
        tap("care_km_700")
        compose.onNodeWithTag("care_ago").performTextInput("120")
        settle()
        tap("care_save")
        assertEquals(listOf("save chain"), did)
        assertEquals(700 to 1_980 * km, saved.single()!!.let { it.everyKm to it.doneRiddenM })
        compose.onNodeWithTag("care_edit").assertDoesNotExist()
    }

    @Test fun `changing only how often keeps since when`() {
        show(Fake.notRiding.copy(care = listOf(of(CareItem.CHAIN, chain)), riddenM = 2_100 * km), RidePage.CARE)
        compose.onNodeWithTag("care_status_chain", useUnmergedTree = true).assertExists()
        tap("care_chain")
        tap("care_km_1000")
        tap("care_save")
        assertEquals(chain.copy(everyKm = 1_000), saved.single())
    }

    @Test fun `a paper needs a date first`() {
        show(Fake.notRiding, RidePage.CARE)
        compose.onNodeWithTag("care_puc").performScrollTo()
        tap("care_puc")
        compose.onNodeWithText("Pick the date").assertExists()
        compose.onNodeWithTag("care_save").assertIsNotEnabled()
        compose.onNodeWithTag("care_forget").assertDoesNotExist()
    }

    @Test fun `done from the page, and no more reminders`() {
        show(Fake.notRiding.copy(care = listOf(overdue), riddenM = 2_540 * km), RidePage.CARE)
        tap("care_done_chain")
        tap("care_chain")
        compose.onNodeWithTag("care_forget").performScrollTo()
        tap("care_forget")
        assertEquals(listOf("done chain", "save chain"), did)
        assertNull(saved.single())
    }

    @Test fun `more than it was is put right by hand`() {
        show(Fake.notRiding.copy(care = listOf(of(CareItem.CHAIN, chain)), riddenM = 2_100 * km), RidePage.CARE)
        tap("care_chain")
        compose.onNodeWithTag("care_ago").performTextClearance()
        compose.onNodeWithTag("care_ago").performTextInput("300")
        settle()
        tap("care_save")
        assertEquals(1_800 * km, saved.single()!!.doneRiddenM, 0.1)
    }
}
