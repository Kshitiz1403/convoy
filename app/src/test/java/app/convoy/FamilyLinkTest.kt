package app.convoy

import android.app.Application
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The page family follows a ride on: what it's told, and the card that makes the link. (The page itself: tools/test-live-page.js.) */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
class FamilyLinkTest {
    @get:Rule val compose = createComposeRule()

    // --- the link ---

    @Test fun `a key nobody can guess, as the page and the database want it`() {
        val keys = List(200) { FamilyPage.newKey() }
        assertEquals(200, keys.toSet().size)
        assertTrue(keys.all { it.matches(Regex("[A-Za-z0-9]{24}")) })
    }

    @Test fun `the key comes after the hash, so it isn't sent to any server`() {
        assertEquals("https://${BuildConfig.JOIN_HOST}/live#abc", FamilyPage.url("abc"))
        assertTrue(FamilyPage.shareText("abc").contains("/live#abc"))
        assertNull("and Convoy doesn't take it for a group link", JoinLinks.codeFrom(FamilyPage.url(FamilyPage.newKey())))
    }

    @Test fun `the group's link is marked as such, and says it's for the next rides too`() {
        assertEquals("https://${BuildConfig.JOIN_HOST}/live#g-abc", FamilyPage.groupUrl("abc"))
        assertTrue(FamilyPage.groupShareText("abc").contains("/live#g-abc"))
        assertTrue(FamilyPage.groupShareText("abc").contains("next rides too"))
    }

    // --- what the page gets ---

    private val now = Fake.NOW
    private fun riding(dest: Place? = Fake.dest, eta: Long? = now + 60_000, sos: Long? = null) =
        FamilyPage.riding("asha", "Asha", 18.5, 73.8, 14.0, now - 5_000, 80, at = now, dest = dest, eta = eta, sos = sos, now = now)

    /** The fields database.rules.json knows; it refuses any other. */
    private val known = setOf("uid", "name", "until", "lat", "lng", "speed", "stillSince", "battery", "at", "eta", "sos", "ended", "dest")

    @Test fun `my position and where I'm heading, and nothing about the group`() {
        val f = riding(sos = now - 1_000)
        assertEquals(known - "ended", f.keys)
        assertEquals(mapOf("label" to "Lonavala", "lat" to 18.75, "lng" to 73.41), f["dest"])
    }

    @Test fun `nothing is sent for what isn't known`() {
        val f = riding(dest = null)
        assertFalse("dest" in f)
        assertFalse("no arrival without a destination", "eta" in f)
        assertFalse("sos" in f)
        assertTrue("nulls would be refused", f.values.none { it == null })
    }

    @Test fun `afterwards only that it's over, not where`() {
        assertEquals(setOf("uid", "name", "ended", "until"), FamilyPage.over("asha", "Asha", now).keys)
        assertEquals(setOf("uid", "name", "until"), FamilyPage.waiting("asha", "Asha", now).keys)
    }

    @Test fun `it can't be seen for good, and the server accepts how long`() {
        for (f in listOf(riding(), FamilyPage.over("asha", "Asha", now), FamilyPage.waiting("asha", "Asha", now))) {
            val lasts = f["until"] as Long - now
            assertTrue("$lasts", lasts in 1..90_000_000)
        }
    }

    @Test fun `long names and places are cut to what the server takes`() {
        val f = FamilyPage.riding("a", "x".repeat(60), 1.0, 1.0, 0.0, null, null, now, Place(1.0, 1.0, "y".repeat(300)), null, null, now)
        assertEquals(40, (f["name"] as String).length)
        assertEquals(200, ((f["dest"] as Map<*, *>)["label"] as String).length)
    }

    @Test fun `my own SOS, until I cancel it`() {
        val sos = Fake.myHalt.copy(reason = Reason.SOS)
        assertEquals(sos.ts, FamilyPage.sosOf(listOf(Fake.haltFromRavi.copy(reason = Reason.SOS, ts = now), sos, sos.copy(ts = sos.ts - 9)), "asha", now))
        assertNull(FamilyPage.sosOf(listOf(sos.copy(cancelled = true)), "asha", now))
        assertNull("a halt isn't one", FamilyPage.sosOf(listOf(Fake.myHalt), "asha", now))
    }

    @Test fun `heading for the destination, not a stop on the way, and not one they've left`() {
        fun route(vararg visits: Pair<String, Visit>) =
            Route.of(Fake.dest, null, Fake.stops, mapOf(Route.key(PlaceKind.DEST, Fake.dest) to visits.toMap()), now)
        assertEquals("Lonavala", FamilyPage.heading(route(), "asha")?.label)
        assertEquals("there now", "Lonavala", FamilyPage.heading(route("asha" to Visit(now - 5)), "asha")?.label)
        assertNull(FamilyPage.heading(route("asha" to Visit(now - 9, now - 5)), "asha"))
        assertNull(FamilyPage.heading(Route.of(null, null, Fake.stops, emptyMap(), now), "asha"))
    }

    // --- in Convoy ---

    private val did = mutableListOf<String>()
    private val actions = object : NoActions() {
        override fun shareCode() { did += "code" }
        override fun shareFamilyLink() { did += "family" }
        override fun stopFamilyLink() { did += "stop" }
        override fun shareGroupLink() { did += "every" }
        override fun stopGroupLink() { did += "stop every" }
    }
    private val everyRide = GroupLink("k", "ravi", "Ravi")
    private fun show(state: RideUiState) {
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, Fake.settings, actions, FakeMap) } }
        compose.mainClock.advanceTimeBy(500)
    }
    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.mainClock.advanceTimeBy(500)
    }
    private fun share() { tap("more"); tap("share_ride") }

    @Test fun `this ride is picked already, so it's one tap to send`() {
        show(Fake.riding)
        share()
        compose.onNodeWithTag("share_family").assertIsSelected()
        compose.onNodeWithTag("share_stop").assertDoesNotExist()
        tap("share_send")
        assertEquals(listOf("family"), did)
        compose.onNodeWithTag("share_card").assertExists() // the other link, or Stop, may be next
    }

    @Test fun `or every ride`() {
        show(Fake.riding)
        share()
        tap("share_every")
        compose.onNodeWithTag("share_every").assertIsSelected()
        compose.onNodeWithTag("share_family").assertIsNotSelected()
        assertEquals("picking sends nothing yet", emptyList<String>(), did)
        tap("share_send")
        assertEquals(listOf("every"), did)
    }

    @Test fun `inviting a friend is still there`() {
        show(Fake.riding)
        share()
        tap("share_group")
        assertEquals(listOf("code"), did)
        compose.onNodeWithTag("share_card").assertDoesNotExist()
    }

    @Test fun `a link for this ride can be sent again or stopped, and More says so`() {
        show(Fake.riding.copy(familyOn = true))
        tap("more")
        compose.onNodeWithTag("followed").assertExists()
        tap("share_ride")
        compose.onNodeWithText("On now.", substring = true).assertExists()
        tap("share_every")
        compose.onNodeWithText("On now.", substring = true).assertDoesNotExist()
        tap("share_family")
        tap("share_send")
        tap("share_stop")
        assertEquals(listOf("family", "stop"), did)
    }

    @Test fun `everyone in the group knows about its link, who made it, and can stop it`() {
        show(Fake.riding.copy(groupLink = everyRide))
        tap("more")
        compose.onNodeWithTag("followed").assertExists()
        tap("share_ride")
        compose.onNodeWithTag("share_every").assertIsSelected() // the one that's on
        compose.onNodeWithText("Ravi made this link.", substring = true).assertExists()
        tap("share_stop")
        tap("share_family")
        compose.onNodeWithTag("share_stop").assertDoesNotExist() // nothing to stop there
        tap("share_send")
        assertEquals(listOf("stop every", "family"), did)
    }

    @Test fun `my own group link doesn't name me`() {
        show(Fake.riding.copy(groupLink = everyRide.copy(by = "asha")))
        share()
        compose.onNodeWithText("made this link", substring = true).assertDoesNotExist()
    }

    @Test fun `links can be made before setting off`() {
        show(Fake.notRiding.copy(familyOn = true))
        compose.onNodeWithText("Sharing").assertExists()
        tap("group_code")
        compose.onNodeWithText("Next ride").assertExists()
    }

    @Test fun `ending the ride mentions family, whichever link they have`() {
        show(Fake.riding.copy(groupLink = everyRide))
        tap("more")
        tap("end_ride")
        compose.onNodeWithText("Your family sees that the ride is over.", substring = true).assertExists()
    }
}
