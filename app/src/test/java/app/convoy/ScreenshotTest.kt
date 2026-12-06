package app.convoy

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Ignore
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders every key screen and state to app/build/screenshots/ on the PC, no device needed:
 *   ./gradlew recordRoborazziDebug
 * The map itself can't render here (it's native code), so a plain placeholder stands in for it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// Plain Application: the real one starts Firebase and the map engine, which don't exist on the PC.
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
class ScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @OptIn(ExperimentalRoborazziApi::class)
    private fun shoot(name: String, content: @Composable () -> Unit) {
        // Drive the animation clock by hand: waiting for "idle" is flaky under Robolectric when a
        // dialog has a scrolling column. Two seconds is enough for every enter animation to finish.
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { Surface(Modifier.fillMaxSize()) { content() } } }
        compose.mainClock.advanceTimeBy(2_000)
        captureScreenRoboImage("build/screenshots/$name.png")
    }

    @Test fun join() = shoot("01_join") {
        JoinContent("Asha", "", busy = false, error = null, {}, {}, {}, {})
    }

    @Test fun setupNeeded() = shoot("02_setup_needed") {
        SetupNeededScreen("Firebase isn't configured: app/google-services.json was missing when this APK was built.")
    }

    @Test fun rideNotStarted() = shoot("03_ride_not_started") {
        RideContent(Fake.notRiding, Fake.settings, NoActions, FakeMap)
    }

    @Test fun riding() = shoot("04_riding") {
        RideContent(Fake.riding, Fake.settings, NoActions, FakeMap)
    }

    @Test fun haltReceived() = shoot("05_halt_received") {
        RideContent(Fake.riding.copy(halts = listOf(Fake.haltFromRavi)), Fake.settings, NoActions, FakeMap)
    }

    @Test fun haltSent() = shoot("06_halt_sent") {
        RideContent(
            Fake.riding.copy(halts = listOf(Fake.myHalt), acks = mapOf(Fake.myHalt.id to mapOf("ravi" to Fake.NOW))),
            Fake.settings, NoActions, FakeMap,
        )
    }

    @Test fun offlineWithStaleRider() = shoot("07_offline") {
        val stale = Fake.riders.getValue("meera").copy(ts = Fake.NOW - 5 * 60_000)
        RideContent(
            Fake.riding.copy(connected = false, riders = Fake.riders + ("meera" to stale)),
            Fake.settings, NoActions, FakeMap,
        )
    }

    // Never settles under Robolectric on a phone-sized screen (scrolling Column inside AlertDialog keeps
    // re-measuring). Settings moves to a full page in the UI redesign, which gets its own screenshot.
    @Ignore("settings AlertDialog never goes idle under Robolectric; replaced in redesign")
    @Test fun settings() = shoot("08_settings") {
        RideContent(Fake.riding, Fake.settings, NoActions, FakeMap, initialDialog = RideDialog.Settings)
    }

    @Test fun pinDialog() = shoot("09_pin_dialog") {
        RideContent(
            Fake.riding, Fake.settings, NoActions, FakeMap,
            initialDialog = RideDialog.Pin(Place(18.75, 73.41, "Highway Food Court, Lonavala")),
        )
    }

    @Test fun endRide() = shoot("10_end_ride") {
        RideContent(Fake.riding, Fake.settings, NoActions, FakeMap, initialDialog = RideDialog.EndRide)
    }
}

/** Stand-in for the map, which needs a real device to render. */
private val FakeMap: MapSlot = { _, _, _, _, _ ->
    Box(Modifier.fillMaxSize().background(Color(0xFFE9E5DC)), contentAlignment = Alignment.Center) {
        Text("map renders on device", color = Color(0xFF9E9A90))
    }
}

private object NoActions : RideActions {
    override fun startRide() {}
    override fun endRide() {}
    override fun halt(reason: Reason) {}
    override fun cancelHalt(id: String) {}
    override fun setPlace(kind: PlaceKind, place: Place) {}
    override fun clearPlace(kind: PlaceKind) {}
    override fun navigate(lat: Double, lng: Double) {}
    override fun shareCode() {}
    override fun leaveGroup() {}
    override fun setName(name: String) {}
    override fun setTwoWheeler(on: Boolean) {}
    override fun setBubble(on: Boolean) {}
    override fun chooseMap(provider: MapProvider) {}
    override fun openOverlaySettings() {}
    override fun requestBatteryUnrestricted() {}
    override fun openAppSettings() {}
    override suspend fun search(query: String): List<Place> = emptyList()
    override suspend fun placeName(lat: Double, lng: Double): String? = null
}

/** A plausible ride: Asha (me) heading north, Ravi 1.1 km behind, Meera stopped ahead. */
private object Fake {
    const val NOW = 1_765_000_000_000L
    val me = Fix(lat = 18.500, lng = 73.800, speed = 14f, bearing = 0f, time = NOW)

    val riders = mapOf(
        "asha" to Rider("asha", "Asha", 18.500, 73.800, 14.0, 76, NOW, null, riding = true),
        "ravi" to Rider("ravi", "Ravi", 18.490, 73.800, 13.4, 54, NOW - 2_000, null, riding = true),
        "meera" to Rider("meera", "Meera", 18.512, 73.802, 0.0, 31, NOW - 3_000, NOW - 4 * 60_000, riding = true),
    )

    val dest = Place(18.75, 73.41, "Lonavala", by = "ravi", byName = "Ravi", ts = NOW - 3_600_000)
    val regroup = Place(18.53, 73.79, "Shell petrol pump", by = "asha", byName = "Asha", ts = NOW - 600_000)

    val haltFromRavi = Halt("h1", "ravi", "Ravi", Reason.FUEL, 18.490, 73.800, NOW - 20_000, cancelled = false)
    val myHalt = Halt("h2", "asha", "Asha", Reason.BREAK, 18.500, 73.800, NOW - 15_000, cancelled = false)

    val riding = RideUiState(
        code = "K7QX2M", myId = "asha", me = me, riders = riders, dest = dest, regroup = regroup,
        halts = emptyList(), acks = emptyMap(), connected = true, rideActive = true, authError = null,
        mapProvider = MapProvider.GOOGLE, googleFailed = false, now = NOW,
    )

    val notRiding = riding.copy(
        rideActive = false, dest = null, regroup = null,
        riders = riders.mapValues { it.value.copy(riding = false) },
    )

    val settings = SettingsUiState(
        name = "Asha", twoWheeler = true, bubble = true, preferredMap = MapProvider.GOOGLE,
        googleAvailable = true, googleFailed = false, canOverlay = true, batteryOk = false,
    )
}
