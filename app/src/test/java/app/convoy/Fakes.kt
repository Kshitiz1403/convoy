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
internal val FakeMap: MapSlot = { _, _, _, _, _, _, _ ->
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
    override fun call(kind: RoadCall) {}
    override fun cancelHalt(id: String) {}
    override fun setPlace(kind: PlaceKind, place: Place) {}
    override fun clearPlace(kind: PlaceKind) {}
    override fun navigate(lat: Double, lng: Double) {}
    override fun shareCode() {}
    override fun leaveGroup() {}
    override fun setName(name: String) {}
    override fun setTwoWheeler(on: Boolean) {}
    override fun setBubble(on: Boolean) {}
    override fun setShowTrails(on: Boolean) {}
    override fun setArrivalTimes(on: Boolean) {}
    override fun watchArrivals(kind: PlaceKind?) {}
    override fun openRide(id: Long?) {}
    override suspend fun rideTrails(id: Long): List<RiderTrail> = if (id == Fake.ride.id) Fake.rideTrails else emptyList()
    override fun renameRide(id: Long, name: String) {}
    override fun deleteRide(id: Long) {}
    override fun shareRideImage(image: androidx.compose.ui.graphics.ImageBitmap) {}
    override fun setCrashDetection(on: Boolean) {}
    override fun crashOk() {}
    override fun crashSosNow() {}
    override fun setLoudHalts(on: Boolean) {}
    override fun setIntercomHalt(on: Boolean) {}
    override fun allowMediaAccess() {}
    override fun openAppsList() {}
    override fun cancelHaltCountdown() {}
    override fun setSosTexts(on: Boolean) {}
    override fun setPhone(phone: String) {}
    override fun addSosContact(contact: SosContact) {}
    override fun removeSosContact(contact: SosContact) {}
    override fun pickSosContact() {}
    override fun allowSms() {}
    override fun chooseMap(provider: MapProvider) {}
    override fun setTheme(mode: ThemeMode) {}
    override fun openOverlaySettings() {}
    override fun requestBatteryUnrestricted() {}
    override fun openAppSettings() {}
    override fun locateMe() {}
    override fun newSearch() = SearchSession(google = null, fallback = FakeSource())
    override suspend fun placeName(lat: Double, lng: Double): String? = null
    override fun checkForUpdate() {}
    override fun update() {}
    override fun dismissLink() {}
    override suspend fun locate(shared: SharedText): Located = Located.Problem("not in this test")
    override fun dismissShared() {}
}

/** A search source that answers from a script and records what it was asked. */
internal class FakeSource(
    private val google: Boolean = false,
    private val answer: (String) -> List<Suggestion> = { emptyList() },
    private val coordinates: (Suggestion) -> Place? = { it.place },
) : PlaceSource {
    val asked = mutableListOf<String>()
    val resolved = mutableListOf<String>()
    var failWith: Exception? = null

    override suspend fun suggest(query: String, near: Fix?): List<Suggestion> {
        asked += query
        failWith?.let { throw it }
        return answer(query).map { it.copy(fromGoogle = google) }
    }

    override suspend fun resolve(s: Suggestion): Place? {
        resolved += s.id
        return coordinates(s)
    }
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

    /** What Google returns for "lonavala": names and distances, no coordinates until picked. */
    val googleResults = listOf(
        Suggestion("g1", "Lonavala", "Maharashtra, India", 49_600.0, fromGoogle = true),
        Suggestion("g2", "Lonavala Railway Station", "Station Road, Lonavala, Maharashtra", 49_100.0, fromGoogle = true),
        Suggestion("g3", "Tiger Point", "Kurvande, Lonavala, Maharashtra", 51_300.0, fromGoogle = true),
        Suggestion("g4", "Lonavala Lake", "INS Shivaji Road, Lonavala, Maharashtra", 50_800.0, fromGoogle = true),
    )

    /** The same search from OpenStreetMap: coordinates included. */
    val osmResults = listOf(
        Place(18.7546, 73.4062, "Lonavala, Pune, Maharashtra"),
        Place(18.7481, 73.4072, "Lonavala railway station, Lonavala, Maharashtra"),
    ).map { p ->
        Suggestion("${p.lat},${p.lng}", p.label.substringBefore(","), p.label.substringAfter(", "),
            Geo.distanceM(me.lat, me.lng, p.lat, p.lng), fromGoogle = false, place = p)
    }

    val riding = RideUiState(
        code = "K7QX2M", myId = "asha", me = me, riders = riders, dest = dest, regroup = regroup,
        halts = emptyList(), acks = emptyMap(), connected = true, rideActive = true, authError = null,
        mapProvider = MapProvider.GOOGLE, googleFailed = false, now = NOW,
    )

    /** Everyone's way to the places above: Lonavala by road, the pump just ahead. */
    val arrivals = mapOf(
        PlaceKind.DEST to Arrivals(
            mapOf(
                "asha" to Eta(Spot(18.500, 73.800), Spot(dest.lat, dest.lng), RoadTrip(4_620, 58_400.0), NOW),
                "ravi" to Eta(Spot(18.490, 73.800), Spot(dest.lat, dest.lng), RoadTrip(4_890, 59_700.0), NOW),
                "meera" to Eta(Spot(18.512, 73.802), Spot(dest.lat, dest.lng), RoadTrip(4_380, 56_900.0), NOW),
            )
        ),
        PlaceKind.REGROUP to Arrivals(
            mapOf("asha" to Eta(Spot(18.500, 73.800), Spot(regroup.lat, regroup.lng), RoadTrip(540, 4_700.0), NOW))
        ),
    )

    val notRiding = riding.copy(
        rideActive = false, dest = null, regroup = null,
        riders = riders.mapValues { it.value.copy(riding = false) },
    )

    val settings = SettingsUiState(
        name = "Asha", theme = ThemeMode.SYSTEM, twoWheeler = true, bubble = true, preferredMap = MapProvider.GOOGLE,
        googleAvailable = true, googleFailed = false, canOverlay = true, batteryOk = false,
    )

    /** A morning ride: a 42 km loop out of Pune and back, with two friends and two halts. */
    val rideSummary: RideSummary by lazy {
        val start = NOW - 3 * 3_600_000L
        val loop = (0..48).map { i ->
            val a = i / 48.0 * 2 * Math.PI
            TrailPoint(18.52 + 0.06 * kotlin.math.sin(a) * (1 + 0.3 * kotlin.math.cos(3 * a)), 73.85 + 0.08 * (1 - kotlin.math.cos(a)), start + i * 220_000L)
        }
        RideSummary(
            startedAt = start, endedAt = NOW, distanceM = 42_310.0, movingMs = (2.4 * 3_600_000).toLong(),
            stoppedMs = (0.6 * 3_600_000).toLong(), topSpeedMs = 27.3, route = loop, halts = 2, with = listOf("Meera", "Ravi"),
        )
    }

    val ride: PastRide by lazy { PastRide(rideSummary, "Lavasa") }

    /** Everyone on that ride: Ravi took the same road, Meera joined a third of the way round and turned off early. */
    val rideTrails: List<RiderTrail> by lazy {
        fun part(from: Int, to: Int, off: Double) = listOf(rideSummary.route.subList(from, to).map { it.copy(lat = it.lat + off) })
        listOf(
            RiderTrail(RideLog.ME, "Asha", "#1E88E5", me = true, part(0, 49, 0.0)),
            RiderTrail("meera", "Meera", "#E53935", me = false, part(16, 40, 0.0004)),
            RiderTrail("ravi", "Ravi", "#43A047", me = false, part(0, 49, 0.0002)),
        )
    }

    /** A season of rides: renamed, named after a place, named after the day, and one from last year. */
    val pastRides: List<PastRide> by lazy {
        fun past(
            days: Int, km: Double, hours: Double, name: String, own: String? = null,
            with: List<String> = emptyList(), halts: Int = 0, bend: Double = 1.0,
        ): PastRide {
            val start = NOW - days * 86_400_000L - 3 * 3_600_000L
            val ms = hours * 3_600_000
            val route = (0..40).map { i ->
                val a = i / 40.0 * 5
                TrailPoint(18.5 + a * 0.05 * bend, 73.8 - a * 0.04 + 0.02 * kotlin.math.sin(a * 3 * bend), start + i * 60_000L)
            }
            return PastRide(
                RideSummary(start, start + ms.toLong(), km * 1000, (ms * 0.8).toLong(), (ms * 0.2).toLong(), 24.0, route, halts, with),
                name, own,
            )
        }
        listOf(
            ride,
            past(7, 138.4, 6.4, "Lonavala", own = "Monsoon breakfast run", with = listOf("Kabir", "Meera", "Ravi"), halts = 4),
            past(22, 12.6, 0.5, "Friday morning ride", bend = 0.4),
            past(49, 246.0, 9.2, "Mahabaleshwar", with = listOf("Ravi"), halts = 6, bend = 1.7),
            past(400, 61.3, 2.1, "Sinhagad Fort", with = listOf("Meera"), halts = 1, bend = 2.4),
        )
    }

    /** A newer Convoy on GitHub, two versions on: what each added, newest first. */
    val release = Release(
        version = "0.11.0",
        changes = listOf(
            VersionNotes("0.11.0", listOf("Crash detection (beta)")),
            VersionNotes("0.10.0", listOf("Heads-ups without stopping")),
        ),
        apkUrl = "https://github.com/Kshitiz1403/convoy/releases/download/v0.11.0/Convoy-0.11.0.apk",
        apkBytes = 41_994_826,
    )
}
