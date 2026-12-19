package app.convoy

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The panel during a ride: all of it, or folded for more of the map. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
class PanelTest {
    @get:Rule val compose = createComposeRule()

    private val did = mutableListOf<String>()
    private var settings by mutableStateOf(Fake.settings)
    private val actions = object : NoActions() {
        override fun foldPanel(folded: Boolean) { did += "fold $folded"; settings = settings.copy(panelFolded = folded) }
        override fun halt(reason: Reason) { did += "halt $reason" }
        override fun talk() { did += "talk" }
        override fun talked(send: Boolean) { did += if (send) "send" else "cancel" }
    }

    private fun show(s: RideUiState = Fake.onTheWay, folded: Boolean = false) {
        settings = settings.copy(panelFolded = folded)
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(s, settings, actions, FakeMap) } }
        settle()
    }
    private fun settle() = compose.mainClock.advanceTimeBy(900)
    private fun node(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)
    private fun shown(vararg tags: String) = tags.forEach { node(it).assertExists() }
    private fun gone(vararg tags: String) = tags.forEach { node(it).assertDoesNotExist() }
    private fun slide(tag: String, dy: Float) { node(tag).performTouchInput { down(center); repeat(8) { moveBy(Offset(0f, (dy / 8).dp.toPx())) }; up() }; settle() }

    @Test fun `everything's there until it's folded, then only what's needed on the move`() {
        show()
        shown("call_SLOW", "halt", "talk", "reason_FUEL", "reason_BREAK", "reason_ISSUE", "reason_SOS", "speed_dial", "end_ride", "go_stop1", "route")
        val map = node("halt").getUnclippedBoundsInRoot()
        node("panel_fold").performClick()
        settle()
        assertEquals(listOf("fold true"), did)
        shown("halt", "talk", "reason_SOS", "go_stop1")
        gone("call_SLOW", "reason_FUEL", "reason_BREAK", "reason_ISSUE", "speed_dial", "end_ride", "route")
        assertTrue("further down, so there's more map", node("halt").getUnclippedBoundsInRoot().top > map.top)
        node("panel_fold").performClick()
        settle()
        shown("call_SLOW", "end_ride")
    }

    @Test fun `pulling the top down folds it, up brings it back`() {
        show()
        slide("panel_fold", 60f)
        slide("panel_fold", 60f) // already
        slide("panel_fold", -60f)
        slide("go_stop1", 60f) // anywhere up there, without setting off what's under the finger
        assertEquals(listOf("fold true", "fold false", "fold true"), did)
    }

    @Test fun `a press on HALT that slips is still a press`() {
        show()
        slide("halt", 30f)
        slide("halt", -30f)
        assertEquals(listOf("halt HALT", "halt HALT"), did)
    }

    @Test fun `sliding off the mic cancels, and doesn't fold anything`() {
        show()
        slide("talk", -150f)
        show1Folded()
        slide("talk", -150f)
        assertEquals(listOf("talk", "cancel", "talk", "cancel"), did)
    }
    private fun show1Folded() { compose.runOnUiThread { settings = settings.copy(panelFolded = true) }; settle() }

    @Test fun `SOS is never next to the mic, and nothing is close together`() {
        show(folded = true)
        val (sos, halt, talk) = listOf("reason_SOS", "halt", "talk").map { node(it).getUnclippedBoundsInRoot() }
        assertTrue(sos.right + 12.dp <= halt.left && halt.right + 12.dp <= talk.left)
        assertTrue("HALT stays the biggest", halt.right - halt.left > talk.right - talk.left)
    }

    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun `also on a small phone`() = `SOS is never next to the mic, and nothing is close together`()

    @Test fun `each still does what it says`() {
        show(folded = true)
        node("halt").performClick()
        node("reason_SOS").performClick()
        assertEquals(listOf("halt HALT", "halt SOS"), did)
    }

    @Test fun `nowhere to go - only the buttons, and setting a destination is in the whole panel`() {
        show(Fake.riding.copy(dest = null, regroup = null), folded = true)
        shown("halt", "talk", "reason_SOS")
        gone("set_destination")
        node("panel_fold").performClick()
        settle()
        shown("set_destination")
    }

    @Test fun `without hold to talk, or alone, HALT gets the room`() {
        settings = Fake.settings.copy(talk = false)
        show(folded = true)
        gone("talk")
        shown("halt", "reason_SOS")
    }

    @Test fun `before a ride there's nothing to fold`() {
        show(Fake.notRiding, folded = true)
        gone("panel_fold")
        shown("start_ride", "past_rides", "speed_dial")
        compose.onNodeWithText("Your location is shared only during a ride.").assertExists()
    }

    @Test fun `it stays the way it was left`() {
        val prefs = Prefs(ApplicationProvider.getApplicationContext())
        assertFalse(prefs.panelFolded)
        prefs.panelFolded = true
        assertTrue(Prefs(ApplicationProvider.getApplicationContext()).panelFolded)
    }
}
