package app.convoy

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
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
    private fun shoot(name: String, dark: Boolean = false, content: @Composable () -> Unit) {
        // Drive the animation clock by hand: waiting for "idle" is flaky under Robolectric.
        // Two seconds is enough for every enter animation to finish.
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme(dark = dark) { Surface(Modifier.fillMaxSize()) { content() } } }
        compose.mainClock.advanceTimeBy(2_000)
        captureScreenRoboImage("build/screenshots/$name.png")
    }

    private fun ride(name: String, state: RideUiState = Fake.riding, dark: Boolean = false, dialog: RideDialog? = null, page: RidePage = RidePage.MAP) =
        shoot(name, dark) { RideContent(state, Fake.settings, NoActions, FakeMap, dialog, page) }

    @Test fun join() = shoot("01_join") { JoinContent("Asha", "", busy = false, error = null, {}, {}, {}, {}) }
    @Test fun joinDark() = shoot("01_join_dark", dark = true) { JoinContent("Asha", "K7QX2M", false, null, {}, {}, {}, {}) }
    @Test fun setupNeeded() = shoot("02_setup_needed") {
        SetupNeededScreen("Firebase isn't configured: app/google-services.json was missing when this APK was built.")
    }

    @Test fun rideNotStarted() = ride("03_ride_not_started", Fake.notRiding)
    @Test fun aloneInGroup() = ride("03b_alone", Fake.notRiding.copy(riders = mapOf("asha" to Fake.riders.getValue("asha"))))
    @Test fun riding() = ride("04_riding")
    @Test fun ridingDark() = ride("04_riding_dark", dark = true)
    @Test fun fourFriends() = ride("04b_four_friends", Fake.riding.copy(riders = Fake.riders + Fake.extraRiders))
    @Test fun haltReceived() = ride("05_halt_received", Fake.riding.copy(halts = listOf(Fake.haltFromRavi)))
    @Test fun haltReceivedDark() = ride("05_halt_received_dark", Fake.riding.copy(halts = listOf(Fake.haltFromRavi)), dark = true)
    @Test fun haltSent() = ride(
        "06_halt_sent",
        Fake.riding.copy(halts = listOf(Fake.myHalt), acks = mapOf(Fake.myHalt.id to mapOf("ravi" to Fake.NOW))),
    )
    @Test fun offlineWithStaleRider() = ride(
        "07_offline",
        Fake.riding.copy(connected = false, riders = Fake.riders + ("meera" to Fake.riders.getValue("meera").copy(ts = Fake.NOW - 5 * 60_000))),
    )
    @Test fun settings() = ride("08_settings", page = RidePage.SETTINGS)
    @Test fun settingsDark() = ride("08_settings_dark", dark = true, page = RidePage.SETTINGS)
    @Test fun search() = shoot("09_search") {
        SearchScreen(
            near = Fake.me, search = { emptyList() }, onPick = {}, onBack = {},
            initialQuery = "lonavala", initialResults = Fake.searchResults, autoFocus = false,
        )
    }
    @Test fun pinDialog() = ride("10_pin_dialog", dialog = RideDialog.Pin(Place(18.75, 73.41, "Highway Food Court, Lonavala")))
    @Test fun placeMenu() = ride("11_place_menu", dialog = RideDialog.PlaceMenu(PlaceKind.DEST, Fake.dest))
    @Test fun endRide() = ride("12_end_ride", dialog = RideDialog.EndRide)
}

/** Stand-in for the map, which needs a real device to render. */
private val FakeMap: MapSlot = { _, _, _, _, _ ->
    val dark = isSystemInDarkTheme()
    Box(Modifier.fillMaxSize().background(if (dark) Color(0xFF2B2D31) else Color(0xFFE9E5DC)), contentAlignment = Alignment.Center) {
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

/** A plausible ride: Asha (me) heading north, Ravi 1.1 km behind, Meera stopped ahead on low battery. */
private object Fake {
    const val NOW = 1_765_000_000_000L
    val me = Fix(lat = 18.500, lng = 73.800, speed = 14f, bearing = 0f, time = NOW)

    val riders = mapOf(
        "asha" to Rider("asha", "Asha", 18.500, 73.800, 14.0, 76, NOW, null, riding = true),
        "ravi" to Rider("ravi", "Ravi", 18.490, 73.800, 13.4, 54, NOW - 2_000, null, riding = true),
        "meera" to Rider("meera", "Meera", 18.512, 73.802, 0.0, 14, NOW - 3_000, NOW - 4 * 60_000, riding = true),
    )
    val extraRiders = mapOf(
        "kabir" to Rider("kabir", "Kabir", 18.470, 73.790, 12.0, 88, NOW - 1_000, null, riding = true),
        "zoya" to Rider("zoya", "Zoya", 18.495, 73.798, 0.0, 60, 0, null, riding = false),
    )

    val dest = Place(18.75, 73.41, "Lonavala", by = "ravi", byName = "Ravi", ts = NOW - 3_600_000)
    val regroup = Place(18.53, 73.79, "Shell petrol pump", by = "asha", byName = "Asha", ts = NOW - 600_000)

    val haltFromRavi = Halt("h1", "ravi", "Ravi", Reason.FUEL, 18.490, 73.800, NOW - 20_000, cancelled = false)
    val myHalt = Halt("h2", "asha", "Asha", Reason.BREAK, 18.500, 73.800, NOW - 15_000, cancelled = false)

    val searchResults = listOf(
        Place(18.7546, 73.4062, "Lonavala, Pune, Maharashtra"),
        Place(18.7481, 73.4072, "Lonavala railway station, Lonavala, Maharashtra"),
        Place(18.7650, 73.3890, "Tiger Point, Lonavala, Maharashtra"),
    )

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
