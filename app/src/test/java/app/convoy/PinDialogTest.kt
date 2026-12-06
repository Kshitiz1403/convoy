package app.convoy

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The pin popup must not move its buttons when the place name arrives (it caused mis-taps).
 * The buttons sit under the title, so the title's height must not change: loading, short or long.
 * (Robolectric doesn't lay out popup windows, so this checks the title itself; tools/device.sh
 * checks the real popup on a device.)
 */
@RunWith(RobolectricTestRunner::class)
// Real text measurement (the default fakes it, so nothing would ever wrap).
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [36])
class PinDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun `title height is the same loading, short and long`() {
        var label by mutableStateOf("Dropped pin")
        var lookingUp by mutableStateOf(true)
        compose.setContent {
            // About the width of the title inside the popup on a phone.
            ConvoyTheme { Box(Modifier.width(300.dp)) { PinTitle(label, lookingUp) } }
        }
        fun height(): androidx.compose.ui.unit.Dp {
            compose.waitForIdle() // apply the state change before measuring
            return compose.onNodeWithTag("pin_title").getUnclippedBoundsInRoot().let { it.bottom - it.top }
        }

        val loading = height()
        compose.runOnIdle { lookingUp = false; label = "Goa" }
        assertEquals("short name", loading, height())
        compose.runOnIdle { label = "Mahatma Society Club, Anandnagar, Pune, Maharashtra 411051, India" }
        assertEquals("long name", loading, height())
    }
}
