package app.convoy

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Opening a group link while already in a group. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class SwitchGroupTest {
    @get:Rule val compose = createComposeRule()

    private var left = 0
    private var dismissed = 0
    private val actions = object : NoActions() {
        override fun leaveGroup() { left++ }
        override fun dismissLink() { dismissed++ }
    }

    private fun show(state: RideUiState) {
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, Fake.settings, actions, FakeMap) } }
        compose.mainClock.advanceTimeBy(500)
    }

    @Test fun `a link to another group asks first, and Switch leaves this one`() {
        show(Fake.notRiding.copy(linkedCode = "P4WN8Q"))
        compose.onNodeWithText("Switch to group P4WN8Q?").assertExists()
        assertEquals("nothing happens before the rider decides", 0, left)
        compose.onNodeWithTag("switch_group").performClick()
        assertEquals(1, left)
    }

    @Test fun `Stay keeps the group`() {
        show(Fake.notRiding.copy(linkedCode = "P4WN8Q"))
        compose.onNodeWithTag("stay_in_group").performClick()
        assertEquals(0, left)
        assertEquals(1, dismissed)
    }

    @Test fun `mid-ride, it says switching ends the ride`() {
        show(Fake.riding.copy(linkedCode = "P4WN8Q"))
        compose.onNodeWithText("ends your ride", substring = true).assertExists()
    }

    @Test fun `a link to the group you're in just opens Convoy`() {
        show(Fake.notRiding.copy(linkedCode = Fake.notRiding.code))
        compose.onNodeWithTag("switch_group").assertDoesNotExist()
        assertEquals(1, dismissed)
    }
}
