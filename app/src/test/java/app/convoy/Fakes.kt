package app.convoy

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/* Shared test data: fake riders and places, a stand-in map, and actions that do nothing. */

/** Does nothing; subclass to observe or stub one action. */
internal open class NoActions : RideActions {
    override fun offlineMap(area: OfflineArea) {}
    override fun startRide() {}
    override fun joinHandled() {}
    override fun versionsShown(signature: String) {}
    override fun askToUpdate(newest: String) {}
    override fun endRide() {}
    override fun halt(reason: Reason) {}
    override fun call(kind: RoadCall) {}
    override fun cancelHalt(id: String) {}
    override fun setPlace(kind: PlaceKind, place: Place) {}
    override fun removePlace(place: RoutePlace) {}
    override fun newTrip(dest: Place) {}
    override fun clearRoute() {}
    override fun orderStops(ids: List<String>) {}
    override fun skipPlace(place: RoutePlace, skip: Boolean) {}
    override fun navigate(lat: Double, lng: Double) {}
    override fun shareCode() {}
    override fun shareFamilyLink() {}
    override fun stopFamilyLink() {}
    override fun shareGroupLink() {}
    override fun stopGroupLink() {}
    override val care: CareActions = object : CareActions {
        override fun save(item: CareItem, record: CareRecord?) {}
        override fun done(item: CareItem) {}
        override fun later(item: CareItem) {}
    }
    override fun talk() {}
    override fun talked(send: Boolean) {}
    override fun playAgain(id: String) {}
    override fun leaveGroup() {}
    override fun openGroup(code: String) {}
    override suspend fun lookAtGroups() {}
    override suspend fun joinGroup(code: String, thatsMe: Boolean, name: String?): Joining = Joining.Done
    override suspend fun createGroup(): Joining = Joining.Done
    override fun helped() {}
    override fun setName(name: String) {}
    override fun setDragStops(on: Boolean) {}
    override fun watchArrivals(id: String?) {}
    override fun openRide(id: String?) {}
    override fun rideTrails(id: String): Flow<RideTrails> = flowOf(RideTrails(Fake.trailsOf(id), complete = true))
    override fun renameRide(id: String, name: String) {}
    override fun openTrip(id: String?) {}
    override fun saveTrip(id: String?, rides: List<String>, name: String): String = id ?: "new"
    override suspend fun townAt(lat: Double, lng: Double): String? = Fake.town(lat, lng)
    override fun shareRideImage(image: androidx.compose.ui.graphics.ImageBitmap) {}
    override fun shareYearImage(image: androidx.compose.ui.graphics.ImageBitmap) {}
    override fun setOdometer(on: Boolean) {}
    override fun setFuelOn(on: Boolean) {}
    override fun setFuel(rangeKm: Double, kmPerLitre: Double?, tankLitres: Double?, added: Double?) {}
    override fun noteLitres(litres: Double, odoKm: Int?) {}
    override fun useMileage(kmPerLitre: Double) {}
    override fun findPetrolPump() {}
    override fun fuelHandled() {}
    override fun noteOdometer(km: Int?) {}
    override fun setRideOdometer(rideId: String, start: Int?, end: Int?) {}
    override fun setCrashDetection(on: Boolean) {}
    override fun setSavePower(on: Boolean) {}
    override fun crashOk() {}
    override fun crashSosNow() {}
    override fun setBreakEvery(minutes: Int) {}
    override fun setTalk(on: Boolean) {}
    override fun setIntercomHalt(on: Boolean) {}
    override fun allowMediaAccess() {}
    override fun openAppsList() {}
    override fun cancelHaltCountdown() {}
    override fun setSosTexts(on: Boolean) {}
    override fun setPhone(phone: String) {}
    override fun phone(uid: String) {}
    override fun phoneNumber(number: String) {}
    override fun callEmergency() {}
    override fun sosSeen(id: String) {}
    override fun helpHandled() {}
    override fun setMedical(medical: Medical) {}
    override fun pickHomeContact() {}
    override fun pickNumber(uid: String) {}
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

    const val VERSION = "0.23.0"
    val riders = mapOf(
        "asha" to Rider("asha", "Asha", 18.500, 73.800, 14.0, 76, NOW, null, riding = true, version = VERSION),
        "ravi" to Rider("ravi", "Ravi", 18.490, 73.800, 13.4, 54, NOW - 2_000, null, riding = true, version = VERSION),
        "meera" to Rider("meera", "Meera", 18.512, 73.802, 0.0, 14, NOW - 3_000, NOW - 4 * 60_000, riding = true, version = VERSION),
    )
    val extraRiders = mapOf(
        "kabir" to Rider("kabir", "Kabir", 18.470, 73.790, 12.0, 88, NOW - 1_000, null, riding = true, version = VERSION),
        "zoya" to Rider("zoya", "Zoya", 18.495, 73.798, 0.0, 60, 0, null, riding = false, version = VERSION),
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
        mapProvider = MapProvider.GOOGLE, googleFailed = false, now = NOW, myVersion = VERSION, myName = "Asha",
    )

    private fun spot(p: Place) = Spot(p.lat, p.lng)
    private fun spot(uid: String) = riders.getValue(uid).let { Spot(it.lat!!, it.lng!!) }
    private fun trips(to: Place, vararg trips: Pair<String, RoadTrip>) =
        Arrivals(trips.associate { (uid, trip) -> uid to Eta(spot(uid), spot(to), trip, NOW) })

    /** Everyone's way to the places above: the pump just ahead, and on to Lonavala. */
    val times = Times(
        to = mapOf("regroup" to trips(regroup, "asha" to RoadTrip(540, 4_700.0), "ravi" to RoadTrip(810, 6_000.0), "meera" to RoadTrip(300, 3_200.0))),
        legs = mapOf(Leg(spot(regroup), spot(dest)) to RoadTrip(4_080, 53_700.0)),
    )

    // Three stops on the way to Lonavala.
    val breakfast = Place(18.5306, 73.7690, "Cafe Goodluck", by = "asha", byName = "Asha", ts = NOW - 3_600_000, id = "s1", order = 1.0)
    val fuel = Place(18.6400, 73.6200, "Shell, Somatane Phata", by = "ravi", byName = "Ravi", ts = NOW - 3_500_000, id = "s2", order = 2.0)
    val view = Place(18.7050, 73.5000, "Karla Caves viewpoint", by = "asha", byName = "Asha", ts = NOW - 3_400_000, id = "s3", order = 3.0)
    val stops = listOf(breakfast, fuel, view)
    private val stopLegs = mapOf(
        Leg(spot(breakfast), spot(fuel)) to RoadTrip(1_920, 22_800.0),
        Leg(spot(fuel), spot(view)) to RoadTrip(1_260, 17_400.0),
        Leg(spot(view), spot(dest)) to RoadTrip(900, 11_900.0),
    )

    /** On the way to breakfast. */
    val onTheWay by lazy {
        riding.copy(
            regroup = null, stops = stops,
            times = Times(mapOf("s1" to trips(breakfast, "asha" to RoadTrip(720, 5_900.0), "ravi" to RoadTrip(960, 7_200.0), "meera" to RoadTrip(480, 4_100.0))), stopLegs),
        )
    }

    /** At breakfast with Meera. Ravi is still on his way. */
    val atBreakfast by lazy {
        onTheWay.copy(
            me = me.copy(lat = breakfast.lat, lng = breakfast.lng, speed = 0f),
            visits = mapOf("s1" to mapOf("asha" to Visit(NOW - 12 * 60_000L), "meera" to Visit(NOW - 14 * 60_000L))),
            riders = riders + ("meera" to riders.getValue("meera").copy(lat = breakfast.lat, lng = breakfast.lng, stillSince = NOW - 14 * 60_000L)),
            times = Times(mapOf("s2" to Arrivals(mapOf("asha" to Eta(spot(breakfast), spot(fuel), RoadTrip(1_920, 22_800.0), NOW)))), stopLegs),
        )
    }

    /** Before a ride, with Ravi a version behind and Meera on one that doesn't say. */
    val mixedVersions by lazy {
        notRiding.copy(
            riders = notRiding.riders + listOf(
                notRiding.riders.getValue("ravi").copy(version = "0.21.4"), notRiding.riders.getValue("meera").copy(version = null),
            ).associateBy { it.uid },
        )
    }

    val notRiding = riding.copy(
        rideActive = false, dest = null, regroup = null,
        riders = riders.mapValues { it.value.copy(riding = false) },
    )

    /** In three groups, with friends riding in one that isn't open. */
    val inGroups: RideUiState = notRiding.copy(
        groups = listOf(
            MyGroup("K7QX2M", listOf("Meera", "Ravi"), rodeAt = NOW - 86_400_000L, openedAt = 9),
            MyGroup("P4WN8Q", listOf("Dev", "Ishaan", "Kabir", "Zoya"), rodeAt = NOW, openedAt = 5),
            MyGroup("AE7CRX", listOf("Kabir", "Meera"), rodeAt = NOW - 12 * 86_400_000L, openedAt = 7),
        ),
        ridingIn = mapOf("P4WN8Q" to listOf("Dev", "Kabir")),
    )

    val settings = SettingsUiState(
        name = "Asha", theme = ThemeMode.SYSTEM, preferredMap = MapProvider.GOOGLE,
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

    private fun rides(vararg parts: RidePart) = GroupRides.of(parts.toList(), "asha", "Asha")

    /** Everyone on that ride: Ravi took the same road, Meera joined a third of the way round and turned off early. */
    val ride: PastRide by lazy {
        fun part(uid: String, name: String, from: Int, to: Int, off: Double, km: Double): RidePart {
            val route = rideSummary.route.subList(from, to).map { it.copy(lat = it.lat + off) }
            val s = rideSummary.copy(
                startedAt = route.first().ts, endedAt = route.last().ts, distanceM = km * 1000, route = route, with = emptyList(),
                movingMs = (route.last().ts - route.first().ts) * 4 / 5, stoppedMs = (route.last().ts - route.first().ts) / 5,
            )
            return RidePart(uid, name, s, place = "Lavasa")
        }
        rides(part("asha", "Asha", 0, 49, 0.0, 42.31), part("meera", "Meera", 16, 40, 0.0004, 20.4), part("ravi", "Ravi", 0, 49, 0.0002, 42.6)).single()
    }

    /** [ride], but Asha's phone never saved her part: only Meera's is there. */
    val onlyMeera: PastRide by lazy {
        rides(ride.riders.single { it.uid == "meera" }.parts.single().let { it.copy(summary = it.summary.copy(with = listOf("Asha"))) }).single()
    }

    /** [ride], and Kabir, who set off a minute earlier, came along for the first half. */
    val four: PastRide by lazy {
        val ravi = ride.riders.single { it.uid == "ravi" }.parts.single()
        val half = ravi.summary.route.take(22)
        rides(*(ride.riders.flatMap { it.parts } + ravi.copy(uid = "kabir", name = "Kabir", summary = ravi.summary.copy(startedAt = ravi.summary.startedAt - 60_000, route = half, endedAt = half.last().ts, distanceM = 19_100.0))).toTypedArray()).single()
    }

    /** [ride] opened, with Asha's and Meera's mileage; Ravi hasn't filled his in. */
    val withFuelUsed: RideUiState by lazy {
        val mileage = mapOf("asha" to 38.0, "meera" to 45.0)
        val fueled = rides(*ride.riders.flatMap { it.parts }.map { it.copy(kmPerLitre = mileage[it.uid]) }.toTypedArray()).single()
        notRiding.copy(pastRides = listOf(fueled) + pastRides.drop(1), openRide = fueled.id)
    }

    /** On the way with 33 km of fuel left, and friends who have some too. */
    val withFuel = onTheWay.copy(
        fuelLeftKm = 33.0, kmPerLitre = 35.0, tankLitres = 13.0,
        riders = riders + ("ravi" to riders.getValue("ravi").copy(fuelKm = 120)) + ("meera" to riders.getValue("meera").copy(fuelKm = 85)),
    )

    /** At the pump, 312 km after the tank was last full. */
    val filled = withFuel.copy(
        fuelLeftKm = 233.0, kmPerLitre = 42.0, riddenM = 312_000.0, odometer = Odometer(24_620, 290_000.0, NOW - 3 * 3_600_000L),
        fillUps = listOf(FillUp(NOW - 10 * 86_400_000L, 0.0, full = true, odoKm = 24_330), FillUp(NOW, 312_000.0, full = true)),
    )

    /** The trails of [ride], or just the routes of another. */
    fun trailsOf(id: String): List<RiderTrail> {
        val r = (pastRides + onlyMeera + four + ladakh).firstOrNull { it.id == id } ?: return emptyList()
        val colors = mapOf("asha" to "#1E88E5", "meera" to "#E53935", "ravi" to "#43A047", "kabir" to "#FB8C00")
        return r.riders.map { RiderTrail(it.uid, it.name, colors.getValue(it.uid), it.me, listOf(it.summary.route)) }
    }

    /** A season of rides: one still waiting for signal, a renamed one, one without me, and one from last year. */
    val pastRides: List<PastRide> by lazy {
        fun past(
            days: Int, km: Double, hours: Double, place: String?, own: String? = null,
            with: List<String> = emptyList(), halts: Int = 0, bend: Double = 1.0, uid: String = "asha", name: String = "Asha", saved: Boolean = true,
        ): PastRide {
            val start = NOW - days * 86_400_000L - 3 * 3_600_000L
            val ms = hours * 3_600_000
            val route = (0..40).map { i ->
                val a = i / 40.0 * 5
                TrailPoint(18.5 + a * 0.05 * bend, 73.8 - a * 0.04 + 0.02 * kotlin.math.sin(a * 3 * bend), start + i * 60_000L)
            }
            return rides(
                RidePart(
                    uid, name,
                    RideSummary(start, start + ms.toLong(), km * 1000, (ms * 0.8).toLong(), (ms * 0.2).toLong(), 24.0, route, halts, with),
                    place, own?.let { RideTitle(it, start) }, saved = saved,
                )
            ).single()
        }
        listOf(
            ride,
            past(7, 138.4, 6.4, "Lonavala", own = "Monsoon breakfast run", with = listOf("Kabir", "Meera", "Ravi"), halts = 4, saved = false),
            past(22, 12.6, 0.5, null, bend = 0.4),
            past(49, 246.0, 9.2, "Mahabaleshwar", with = listOf("Meera"), halts = 6, bend = 1.7, uid = "ravi", name = "Ravi"),
            past(400, 61.3, 2.1, "Sinhagad Fort", with = listOf("Meera"), halts = 1, bend = 2.4),
        )
    }

    private val towns = mapOf(
        "Manali" to (32.243 to 77.189), "Jispa" to (32.639 to 77.175), "Sarchu" to (32.905 to 77.582), "Leh" to (34.152 to 77.577),
        "Hundar" to (34.583 to 77.470), "Spangmik" to (33.915 to 78.460), "Kargil" to (34.557 to 76.126), "Pune" to (18.52 to 73.85),
    )

    fun town(lat: Double, lng: Double): String? =
        towns.entries.firstOrNull { (_, at) -> Geo.distanceM(lat, lng, at.first, at.second) < 6_000 }?.key

    private const val JUNE = 1_749_612_600_000L // Wed, 11 June 2025, 9 AM in India

    /**
     * Seven days from Manali to Kargil. Meera was there throughout, Kabir came along on day 3, and Ravi turned back after day 5.
     * Before it: a ride Meera did alone from Pune.
     */
    val ladakh: List<PastRide> by lazy {
        fun leg(from: String, to: String, vararg via: Pair<Double, Double>): List<Pair<Double, Double>> = listOf(towns.getValue(from)) + via + towns.getValue(to)
        val legs = listOf(
            98.4 to leg("Manali", "Jispa", 32.364 to 77.133, 32.460 to 77.170, 32.571 to 77.033),
            84.2 to leg("Jispa", "Sarchu", 32.677 to 77.200, 32.759 to 77.420),
            251.3 to leg("Sarchu", "Leh", 33.130 to 77.780, 33.350 to 77.750, 33.508 to 77.770, 33.830 to 77.810, 33.910 to 77.730),
            125.7 to leg("Leh", "Hundar", 34.278 to 77.604, 34.510 to 77.690, 34.541 to 77.558),
            168.0 to leg("Hundar", "Spangmik", 34.510 to 77.690, 34.180 to 78.140, 34.020 to 78.170),
            161.1 to leg("Spangmik", "Leh", 34.020 to 78.170, 34.050 to 77.930, 33.910 to 77.730),
            216.4 to leg("Leh", "Kargil", 34.190 to 77.330, 34.320 to 76.880, 34.283 to 76.774, 34.380 to 76.360),
        )
        val parts = legs.flatMapIndexed { d, (km, via) ->
            val start = JUNE + d * 86_400_000L
            val ms = (km / 32 * 3_600_000).toLong()
            fun part(uid: String, name: String, off: Double, late: Long): RidePart {
                val points = via.zipWithNext().flatMap { (a, b) -> (0 until 12).map { i -> i / 12.0 to (a to b) } }.map { (t, ab) ->
                    val (a, b) = ab
                    val bend = 0.02 * kotlin.math.sin(t * 2 * Math.PI) * kotlin.math.sin(t * Math.PI)
                    (a.first + (b.first - a.first) * t + bend + off) to (a.second + (b.second - a.second) * t + bend + off)
                } + via.last()
                val route = points.mapIndexed { i, (lat, lng) -> TrailPoint(lat, lng, start + late + ms * i / points.lastIndex) }
                return RidePart(uid, name, RideSummary(start + late, start + late + ms, km * 1000 + off * 100_000, ms * 4 / 5, ms / 5, 21.0 + d, route, 1 + d % 3, emptyList()), kmPerLitre = 34.0.takeIf { uid == "asha" })
            }
            listOfNotNull(
                part("asha", "Asha", 0.0, 0), part("meera", "Meera", 0.0004, 60_000),
                if (d < 5) part("ravi", "Ravi", -0.0004, 90_000) else null, if (d >= 2) part("kabir", "Kabir", 0.0008, 120_000) else null,
            )
        }
        val before = JUNE - 3 * 86_400_000L
        val pune = (0..20).map { TrailPoint(18.52 + it * 0.01, 73.85 - it * 0.01, before + it * 300_000L) }
        rides(*parts.toTypedArray(), RidePart("meera", "Meera", RideSummary(before, before + 6_000_000, 31_200.0, 5_000_000, 1_000_000, 22.0, pune, 0), place = "Lavasa"))
            .map { it.copy(group = "K7QX2M") }
    }

    /** [ladakh] as a trip, newest first; the ride before it isn't part of it. */
    fun inTrip(rides: List<PastRide> = ladakh, name: String = "Ladakh", which: (PastRide) -> Boolean = { it.withMe }): List<PastRide> = rides.map { r ->
        if (!which(r)) r else r.copy(riders = r.riders.map { p -> p.copy(parts = p.parts.map { it.copy(trip = TripTag("ladakh", name, "Meera", 1)) }) })
    }

    /** The trip's page. */
    val onTrip: RideUiState by lazy { notRiding.copy(pastRides = pastRides + inTrip(), openTrip = "ladakh") }

    /** A year with a ride most fortnights, some alone and some with friends, up to [NOW] in early December. */
    val yearOfRides: List<PastRide> by lazy {
        val places = listOf("Lonavala", "Mahabaleshwar", "Lavasa", "Lonavala", "Sinhagad Fort", "Alibag", "Lonavala", "Tamhini Ghat", "Bhimashankar", "Panchgani")
        val parts = (0 until 22).flatMap { i ->
            val start = NOW - (4 + i * 15L) * 86_400_000L
            val km = 40.0 + (i * 37 % 11) * 23
            fun part(uid: String, name: String, share: Double): RidePart {
                val route = (0..40).map { p ->
                    val a = p / 40.0 * 5
                    TrailPoint(18.5 + a * 0.05 * (1 + i % 3), 73.8 - a * 0.04 + 0.03 * kotlin.math.sin(a * (1.5 + i % 4)), start + p * 240_000L)
                }
                return RidePart(uid, name, RideSummary(start, start + (km / 35 * 3_600_000).toLong(), km * share * 1_000, (km / 45 * 3_600_000).toLong(), 1_800_000, 24.0, route, i % 4, emptyList()), places[i % places.size])
            }
            listOfNotNull(part("asha", "Asha", 1.0), if (i % 2 == 0) part("ravi", "Ravi", 1.02) else null, if (i % 3 == 0) part("meera", "Meera", 0.9) else null)
        }
        GroupRides.of(parts, "asha", "Asha")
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
