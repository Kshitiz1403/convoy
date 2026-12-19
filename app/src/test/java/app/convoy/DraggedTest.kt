package app.convoy

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Noticing that the map is moved, however short the movement is. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class DraggedTest {
    @get:Rule val compose = createComposeRule()
    private var times = 0

    private fun show() = compose.setContent { Box(Modifier.size(300.dp).testTag("map").dragged { times++ }) }

    @Test fun `once for every movement, also one that's over at once`() {
        show()
        compose.onNodeWithTag("map").performTouchInput { down(center); moveBy(Offset(200f, 0f), delayMillis = 1); up() }
        compose.runOnIdle { assertEquals(1, times) }
        compose.onNodeWithTag("map").performTouchInput { down(center); repeat(10) { moveBy(Offset(20f, 0f)) }; up() }
        compose.runOnIdle { assertEquals(2, times) }
    }

    @Test fun `a tap isn't a movement`() {
        show()
        compose.onNodeWithTag("map").performClick()
        compose.onNodeWithTag("map").performTouchInput { down(center); moveBy(Offset(2f, 1f)); up() } // a finger is never quite still
        compose.runOnIdle { assertEquals(0, times) }
    }
}
