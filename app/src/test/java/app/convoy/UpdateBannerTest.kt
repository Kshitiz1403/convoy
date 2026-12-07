package app.convoy

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertIsNotEnabled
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
import java.io.File

/** The offer of a newer Convoy: on the map before a ride, never during one (installing restarts the app). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class UpdateBannerTest {
    @get:Rule val compose = createComposeRule()

    private var updates = 0
    private val actions = object : NoActions() {
        override fun update() { updates++ }
    }

    private val release = Release(
        "0.11.0",
        listOf(VersionNotes("0.11.0", listOf("Crash detection (beta)")), VersionNotes("0.10.0", listOf("Heads-ups without stopping"))),
        "https://example.invalid/Convoy-0.11.0.apk", 42_000_000,
    )

    private fun show(state: RideUiState, page: RidePage = RidePage.MAP) {
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, Fake.settings, actions, FakeMap, initialPage = page) } }
        compose.mainClock.advanceTimeBy(500)
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.mainClock.advanceTimeBy(500)
    }

    @Test fun `tapping the banner shows what's new, and Update starts it`() {
        show(Fake.notRiding.copy(update = UpdateState.Available(release)))
        tap("update_banner")
        // Skipping 0.10.0: what it added is listed too, under its number.
        compose.onNodeWithText("Crash detection (beta)", substring = true).assertExists()
        compose.onNodeWithText("Heads-ups without stopping", substring = true).assertExists()
        compose.onNodeWithText("0.10.0").assertExists()
        assertEquals("nothing downloads until the rider says so", 0, updates)
        tap("confirm_update")
        assertEquals(1, updates)
    }

    @Test fun `Later hides the banner`() {
        show(Fake.notRiding.copy(update = UpdateState.Available(release)))
        tap("update_banner")
        tap("update_later")
        compose.onNodeWithTag("update_banner").assertDoesNotExist()
        assertEquals(0, updates)
    }

    @Test fun `no banner during a ride`() {
        show(Fake.riding.copy(update = UpdateState.Available(release)))
        compose.onNodeWithTag("update_banner").assertDoesNotExist()
    }

    @Test fun `no banner when up to date, or offline`() {
        var update by mutableStateOf<UpdateState>(UpdateState.Unknown)
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(Fake.notRiding.copy(update = update), Fake.settings, actions, FakeMap) } }
        for (s in listOf(UpdateState.Unknown, UpdateState.Checking, UpdateState.UpToDate, UpdateState.CheckFailed)) {
            update = s
            Snapshot.sendApplyNotifications()
            compose.mainClock.advanceTimeBy(500)
            compose.onNodeWithTag("update_banner").assertDoesNotExist()
        }
    }

    @Test fun `a downloaded update installs straight from the banner`() {
        show(Fake.notRiding.copy(update = UpdateState.Ready(release, File("Convoy-0.11.0.apk"), opened = true)))
        tap("update_banner")
        assertEquals(1, updates)
    }

    @Test fun `Settings can't start an update mid-ride`() {
        show(Fake.riding.copy(update = UpdateState.Available(release)), page = RidePage.SETTINGS)
        compose.onNodeWithTag("settings_page").assertExists()
        compose.onNodeWithTag("settings_update").assertIsNotEnabled()
    }
}
