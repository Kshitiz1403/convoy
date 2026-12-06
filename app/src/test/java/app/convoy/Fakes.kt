package app.convoy

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

/* Shared test data: fake riders and places, a stand-in map, and actions that do nothing. */

/** Stand-in for the map, which needs a real device to render. */
internal val FakeMap: MapSlot = { _, _, _, _, _ ->
    val dark = LocalDarkTheme.current
    Box(Modifier.fillMaxSize().background(if (dark) Color(0xFF2B2D31) else Color(0xFFE9E5DC)), contentAlignment = Alignment.Center) {
        Text("map renders on device", color = Color(0xFF9E9A90))
    }
}

/** Does nothing; subclass to observe or stub one action. */
internal open class NoActions : RideActions {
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
    override fun setTheme(mode: ThemeMode) {}
    override fun openOverlaySettings() {}
    override fun requestBatteryUnrestricted() {}
    override fun openAppSettings() {}
    override suspend fun search(query: String, near: Fix?): List<Place> = emptyList()
    override suspend fun placeName(lat: Double, lng: Double): String? = null
}

/** A plausible ride: Asha (me) heading north, Ravi 1.1 km behind, Meera stopped ahead on low battery. */
internal object Fake {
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
        name = "Asha", theme = ThemeMode.SYSTEM, twoWheeler = true, bubble = true, preferredMap = MapProvider.GOOGLE,
        googleAvailable = true, googleFailed = false, canOverlay = true, batteryOk = false,
    )
}
