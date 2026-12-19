package app.convoy

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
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

private const val DAY = 24 * 60 * 60_000L

/** Does everyone have the same Convoy? Asked before a ride. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h1200dp-xxhdpi")
class VersionCheckTest {
    @get:Rule val compose = createComposeRule()

    private val now = Fake.NOW
    private fun rider(uid: String, version: String?, name: String = uid.replaceFirstChar { it.uppercase() }, ts: Long = now - DAY, seen: Long = 0) =
        Rider(uid, name, null, null, 0.0, null, ts, null, riding = false, version = version, seen = seen)
    private fun check(vararg riders: Rider, mine: String = "0.23.0", latest: String? = null) =
        VersionCheck.of(mine, "me", "Asha", riders.associateBy { it.uid }, latest, now)

    // --- who's behind ---

    @Test fun `all the same is nothing to mention`() {
        assertNull(check(rider("ravi", "0.23.0"), rider("me", "0.23.0", name = "Asha")))
        assertNull("riding alone", check())
        assertNull("a newer one nobody has yet: the banner is for that", check(rider("ravi", "0.23.0"), latest = "0.24.0"))
    }

    @Test fun `a friend behind, and one on a version that doesn't say`() {
        val c = check(rider("ravi", "0.21.4"), rider("meera", null))!!
        assertEquals("0.23.0", c.newest)
        assertEquals(listOf("Meera", "Ravi"), c.friendsBehind)
        assertFalse(c.iAmBehind)
        assertEquals(listOf("Asha", "Meera", "Ravi"), c.members.map { it.name })
    }

    @Test fun `I'm the one behind`() {
        val c = check(rider("ravi", "0.23.1"), rider("meera", "0.23.0"))!!
        assertEquals("0.23.1", c.newest)
        assertTrue(c.iAmBehind)
        assertEquals(listOf("Meera"), c.friendsBehind)
    }

    @Test fun `with an even newer one out, that's the one to have`() {
        val c = check(rider("ravi", "0.22.0"), latest = "0.24.0")!!
        assertEquals("0.24.0", c.newest)
        assertTrue(c.iAmBehind)
        assertEquals(listOf("Ravi"), c.friendsBehind)
    }

    @Test fun `versions compare as numbers`() = assertEquals("0.100.0", check(rider("ravi", "0.100.0"), mine = "0.23.0")!!.newest)

    @Test fun `someone who hasn't been around for weeks doesn't count`() {
        assertNull(check(rider("old", null, ts = now - 15 * DAY)))
        assertNull("never rode, on a version that doesn't say when it was opened", check(rider("new", null, ts = 0)))
        assertEquals(listOf("New"), check(rider("new", "0.22.9", ts = 0, seen = now - DAY))!!.friendsBehind)
    }

    @Test fun `after a reinstall, only the latest of the two counts, also my own`() {
        assertNull(check(rider("ravi1", null, name = "Ravi", ts = now - 3 * DAY), rider("ravi2", "0.23.0", name = "ravi ".trim(), seen = now)))
        assertNull(check(rider("me1", "0.20.0", name = "asha")))
    }

    // --- before a ride ---

    private val did = mutableListOf<String>()
    private var state by mutableStateOf(Fake.mixedVersions)
    private val actions = object : NoActions() {
        override fun startRide() { did += "start" }
        override fun joinHandled() { did += "join handled" }
        override fun versionsShown(signature: String) { did += "shown" }
        override fun askToUpdate(newest: String) { did += "ask $newest" }
        override fun update() { did += "update" }
    }
    private fun show(s: RideUiState) {
        state = s
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, Fake.settings, actions, FakeMap) } }
        settle()
    }
    private fun settle() = compose.mainClock.advanceTimeBy(700)
    private fun tap(tag: String) { compose.onNodeWithTag(tag).performClick(); settle() }
    private fun open(uid: String) { compose.onNodeWithTag("mark_${state.riders.getValue(uid).name}", useUnmergedTree = true).performClick(); settle() }
    private fun change(to: (RideUiState) -> RideUiState) {
        compose.runOnUiThread { state = to(state); Snapshot.sendApplyNotifications() }
        settle()
    }

    @Test fun `Start shows who's behind, and starts anyway if asked to`() {
        show(Fake.mixedVersions)
        tap("start_ride")
        compose.onNodeWithTag("version_card").assertExists()
        compose.onNodeWithText("0.21.4").assertExists()
        compose.onNodeWithText("An older one").assertExists()
        compose.onNodeWithTag("version_update").assertDoesNotExist()
        compose.onNodeWithText("Ask Meera and Ravi to update").assertExists()
        assertEquals(emptyList<String>(), did)
        tap("version_ask")
        tap("version_start")
        assertEquals(listOf("ask 0.23.0", "shown", "start"), did)
        compose.onNodeWithTag("version_card").assertDoesNotExist()
    }

    @Test fun `the same versions aren't brought up before every ride`() {
        show(Fake.mixedVersions)
        val shown = VersionCheck.of(Fake.VERSION, "asha", "Asha", Fake.mixedVersions.riders, null, Fake.NOW)!!.signature
        change { it.copy(versionsShown = shown) }
        tap("start_ride")
        assertEquals(listOf("start"), did)
        // Ravi updated; Meera still hasn't.
        change { it.copy(riders = it.riders + ("ravi" to it.riders.getValue("ravi").copy(version = Fake.VERSION))) }
        tap("start_ride")
        compose.onNodeWithTag("version_card").assertExists()
    }

    @Test fun `all the same - Start just starts`() {
        show(Fake.notRiding)
        tap("start_ride")
        assertEquals(listOf("start"), did)
    }

    @Test fun `it goes by itself once everyone has updated`() {
        show(Fake.mixedVersions)
        tap("start_ride")
        change { it.copy(riders = it.riders.mapValues { r -> r.value.copy(version = Fake.VERSION) }) }
        compose.onNodeWithTag("version_card").assertDoesNotExist()
    }

    @Test fun `behind myself, updating comes first`() {
        show(Fake.notRiding.copy(myVersion = "0.10.0", update = UpdateState.Available(Fake.release), riders = Fake.notRiding.riders.mapValues { it.value.copy(version = "0.11.0") }))
        tap("start_ride")
        compose.onNodeWithTag("version_ask").assertDoesNotExist()
        tap("version_update")
        compose.onNodeWithText("Update to Convoy 0.11.0?").assertExists()
        assertEquals(emptyList<String>(), did)
    }

    @Test fun `joining a ride is asked the same, once the others are known`() {
        show(Fake.mixedVersions.copy(joinRequested = true, riders = emptyMap()))
        assertEquals(emptyList<String>(), did)
        change { it.copy(riders = Fake.mixedVersions.riders) }
        assertEquals(listOf("join handled"), did)
        compose.onNodeWithTag("version_card").assertExists()
    }

    @Test fun `joining without signal doesn't wait long`() {
        show(Fake.mixedVersions.copy(joinRequested = true, riders = emptyMap()))
        compose.mainClock.advanceTimeBy(3_000)
        assertEquals(listOf("join handled", "start"), did)
    }

    @Test fun `a friend's card says if their Convoy is another one`() {
        show(Fake.mixedVersions)
        open("ravi")
        compose.onNodeWithText("Convoy 0.21.4", substring = true).assertExists()
        tap("card_close")
        open("meera")
        compose.onNodeWithText("An older Convoy", substring = true).assertExists()
    }
}
