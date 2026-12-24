package app.convoy

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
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
    private fun shoot(name: String, dark: Boolean = false, then: () -> Unit = {}, content: @Composable () -> Unit) {
        // Drive the animation clock by hand: waiting for "idle" is flaky under Robolectric.
        // Two seconds is enough for every enter animation to finish.
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme(dark = dark) { Surface(Modifier.fillMaxSize()) { content() } } }
        compose.mainClock.advanceTimeBy(2_000)
        then()
        captureScreenRoboImage("build/screenshots/$name.png")
    }

    private fun ride(
        name: String,
        state: RideUiState = Fake.riding,
        dark: Boolean = false,
        dialog: RideDialog? = null,
        page: RidePage = RidePage.MAP,
        settings: SettingsUiState = Fake.settings,
        then: () -> Unit = {},
    ) = shoot(name, dark, then) { RideContent(state, settings, NoActions(), FakeMap, dialog, page) }

    /** Once the map has been moved: the crosshair that brings everyone back, bottom right. */
    private fun moved(name: String, state: RideUiState = Fake.riding, dark: Boolean = false) {
        val handles = mutableSetOf<MapHandle>()
        val map: MapSlot = { h, riders, places, trails, padding, longPress, tap -> handles += h; FakeMap(h, riders, places, trails, padding, longPress, tap) }
        shoot(name, dark, then = { compose.runOnUiThread { handles.forEach { it.onTouched() }; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }; compose.mainClock.advanceTimeBy(1_000) }) {
            RideContent(state, Fake.settings, NoActions(), map)
        }
    }
    @Test fun mapMoved() = moved("05x_map_moved_crosshair")
    @Test fun mapMovedDark() = moved("05x_map_moved_crosshair_dark", dark = true)
    @Test fun mapMovedBefore() = moved("05y_map_moved_before_a_ride", Fake.notRiding)
    @Test fun mapMovedPastRide() = moved("05z_map_moved_past_ride", withRides.copy(openRide = Fake.ride.id))

    @Test fun join() = shoot("01_join") { JoinContent("Asha", "", busy = false, error = null, {}, {}, {}, {}) }
    @Test fun joinDark() = shoot("01_join_dark", dark = true) { JoinContent("Asha", "K7QX2M", false, null, {}, {}, {}, {}) }
    @Test fun joinFromLink() = shoot("01b_join_from_link") {
        JoinContent("Ravi", "K7QX2M", busy = false, error = null, {}, {}, {}, {}, fromLink = true)
    }
    private val rahul = Rider("r1", "Rahul", null, null, 0.0, null, Fake.NOW - 12 * 86_400_000L, null, riding = false)
    private fun sameName(name: String, dark: Boolean = false, other: Rider = rahul, then: () -> Unit = {}) = shoot(name, dark, then) {
        JoinContent("Rahul", "K7QX2M", busy = false, error = null, {}, {}, {}, {}, fromLink = true)
        BottomCard(other, { "" }, {}, {}) { SameNameCard(it, "Rahul", Fake.NOW, {}, {}, {}) }
    }
    private val pickName = {
        compose.onNodeWithTag("same_not_me").performClick()
        compose.mainClock.advanceTimeBy(1_000)
    }
    @Test fun joinSameName() = sameName("01c_join_same_name")
    @Test fun joinSameNameRiding() = sameName("01c_join_same_name_riding", other = rahul.copy(riding = true, ts = Fake.NOW))
    @Test fun joinSameNameDark() = sameName("01c_join_same_name_dark", dark = true)
    @Test fun joinPickName() = sameName("01d_join_pick_name", then = pickName)
    @Test fun joinPickedName() = sameName("01e_join_picked_name") {
        pickName()
        compose.onNodeWithTag("new_name").performTextReplacement("Rahul K")
        compose.mainClock.advanceTimeBy(1_000)
    }
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.3f)
    @Test fun joinSameNameSmall() = sameName("01f_join_same_name_small_phone_large_text")
    @Test fun settingsSameName() = ride(
        "08h_settings_same_name", page = RidePage.SETTINGS,
        then = { compose.onNodeWithTag("my_name").performTextReplacement("Ravi"); compose.mainClock.advanceTimeBy(1_000) },
    )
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
    @Test fun settingsForcedDark() = ride(
        "08c_settings_forced_dark", dark = true, page = RidePage.SETTINGS,
        settings = Fake.settings.copy(theme = ThemeMode.DARK),
    )
    @Test fun search() = shoot("09_search") {
        SearchScreen(
            near = Fake.me, session = SearchSession(FakeSource(google = true), FakeSource()), onPick = {}, onBack = {},
            initialQuery = "lonavala", initialResults = Fake.googleResults, autoFocus = false,
        )
    }
    @Test fun searchFallback() = shoot("09b_search_openstreetmap_fallback") {
        // Google configured but failing: OpenStreetMap results, with a note and OSM credit.
        SearchScreen(
            near = Fake.me, session = SearchSession(FakeSource(google = true), FakeSource()), onPick = {}, onBack = {},
            initialQuery = "lonavala", initialResults = Fake.osmResults, autoFocus = false,
        )
    }
    @Test fun searchRecents() = shoot("09c_search_recents") {
        // Before typing: places picked before, newest first, no requests needed.
        val history = SearchHistory.inMemory().apply {
            add(Place(18.4537, 73.8020, "Sinhagad Fort, Thoptewadi, Maharashtra"), fromGoogle = true)
            add(Place(18.5074, 73.8077, "DMart, Karve Nagar, Pune, Maharashtra"), fromGoogle = true)
            add(Place(18.7546, 73.4062, "Lonavala, Maharashtra, India"), fromGoogle = true)
        }
        SearchScreen(
            near = Fake.me, session = SearchSession(FakeSource(google = true), FakeSource(), history = history),
            onPick = {}, onBack = {}, autoFocus = false,
        )
    }
    @Test fun searchRecentWhileTyping() = shoot("09d_search_recent_while_typing") {
        val history = SearchHistory.inMemory().apply { add(Place(18.7546, 73.4062, "Lonavala, Maharashtra, India"), fromGoogle = true) }
        SearchScreen(
            near = Fake.me, session = SearchSession(FakeSource(google = true), FakeSource(), history = history),
            onPick = {}, onBack = {}, initialQuery = "lonavala", initialResults = Fake.googleResults, autoFocus = false,
        )
    }
    @Test fun pinDialog() = ride("10_pin_dialog", dialog = RideDialog.Pin(Place(18.75, 73.41, "Highway Food Court, Lonavala")))
    @Test fun placeMenu() = ride("11_place_menu", dialog = RideDialog.PlaceMenu("dest"))
    @Test fun endRide() = ride("12_end_ride", dialog = RideDialog.EndRide)

    @Test fun updateAvailable() = ride("13_update_available", Fake.notRiding.copy(update = UpdateState.Available(Fake.release)))
    @Test fun updateDialog() = ride(
        "13b_update_dialog", Fake.notRiding.copy(update = UpdateState.Available(Fake.release), installAllowed = false),
        dialog = RideDialog.Update,
    )
    @Test fun updateDownloading() = ride("13c_update_downloading", Fake.notRiding.copy(update = UpdateState.Downloading(Fake.release, 0.45f)))
    @Test fun updateFailed() = ride(
        "13d_update_failed",
        Fake.notRiding.copy(update = UpdateState.Failed(Fake.release, "Convoy 0.6.0 didn't finish downloading. Check your connection.")),
    )
    @Test fun updateDark() = ride("13e_update_available_dark", Fake.notRiding.copy(update = UpdateState.Available(Fake.release)), dark = true)

    @Test fun riderCard() = ride("14_rider_card", dialog = RideDialog.Rider("ravi"))
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun placeMenuSmallPhone() = ride(
        "11b_place_menu_small_phone", Fake.riding.copy(times = Fake.times, riders = Fake.riders + Fake.extraRiders), dialog = RideDialog.PlaceMenu("dest"),
    )
    @Test fun pinDialogDark() = ride("10c_pin_dialog_dark", Fake.onTheWay, dark = true, dialog = RideDialog.Pin(Place(18.75, 73.41, "Highway Food Court, Lonavala")))
    @Test fun stopsMenuDark() = ride("22h_stops_menu_dark", Fake.onTheWay, dark = true, dialog = RideDialog.PlaceMenu("s1"))
    @Test fun riderCardStopped() = ride("14b_rider_card_stopped", dialog = RideDialog.Rider("meera"))
    @Test fun riderCardNotRiding() = ride("14c_rider_card_not_riding_dark", Fake.notRiding, dark = true, dialog = RideDialog.Rider("ravi"))
    /** Being in several groups. */
    private fun grouped(name: String, state: RideUiState = Fake.inGroups, dark: Boolean = false, then: () -> Unit = {}) = ride(name, state, dark = dark, page = RidePage.GROUPS, then = then)
    @Test fun groupLink() = ride("51a_group_link", Fake.inGroups.copy(linkedCode = "Q5VD2K"))
    @Test fun groupLinkRiding() = ride("51b_group_link_riding", Fake.riding.copy(linkedCode = "P4WN8Q"))
    private val ridingToo = Fake.riding.copy(groups = Fake.inGroups.groups, ridingIn = Fake.inGroups.ridingIn)
    private fun line(name: String, state: RideUiState) = ride(name, state, page = RidePage.SETTINGS)
    @Test fun groupsLine() = line("51c_settings", Fake.inGroups)
    @Test fun groupsLineQuiet() = line("51c_settings_nobody_riding", Fake.inGroups.copy(ridingIn = emptyMap()))
    @Test fun groupsLineOne() = line("51c_settings_one_group", Fake.inGroups.copy(groups = Fake.inGroups.groups.take(1), ridingIn = emptyMap()))
    @Test fun groupsLineRiding() = line("51c_settings_riding", ridingToo)
    @Test fun groups() = grouped("51d_groups")
    @Test fun groupsDark() = grouped("51d_groups_dark", dark = true)
    @Test fun groupsSwitched() = grouped("51e_groups_switched", Fake.inGroups.copy(code = "P4WN8Q"))
    @Test fun groupsOne() = grouped("51f_one_group", Fake.inGroups.copy(groups = Fake.inGroups.groups.take(1)))
    @Test fun groupsRiding() = grouped("51g_groups_riding", ridingToo)
    @Test fun groupsNoSignal() = grouped("51h_groups_no_signal", Fake.inGroups.copy(connected = false))
    @Test fun groupsJoin() = grouped("51i_join_a_group") { tapTag("add_group") }
    @Test fun groupsLeave() = grouped("51j_leave_a_group") { tapTag("leave_group") }
    @Test fun groupsSix() = grouped("51l_six_groups", Fake.inGroups.copy(groups = Fake.inGroups.groups + listOf(MyGroup("Q5VD2K", openedAt = 1), MyGroup("H3TT9B", listOf("Farah", "Zoya"), openedAt = 2), MyGroup("M6RW4C", listOf("Imran", "Leela", "Tara"), rodeAt = Fake.NOW - 40 * 86_400_000L, openedAt = 3))))
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun groupsSmall() = grouped("51m_small_groups")
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.3f)
    @Test fun groupsLarge() = grouped("51n_small_groups_large_text")
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.3f)
    @Test fun groupsLineLarge() = line("51o_small_settings_large_text", Fake.inGroups)
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun groupLinkSmall() = ride("51k_small_group_link_riding", Fake.riding.copy(linkedCode = "P4WN8Q"))
    // Taller than a phone, to show the SOS texts part of Settings without scrolling.
    @Config(qualifiers = "w411dp-h1900dp-xxhdpi")
    @Test fun sosTexts() = ride(
        "08d_settings_sos_texts", page = RidePage.SETTINGS,
        settings = Fake.settings.copy(
            sosTexts = true, phone = "+91 98765 00001", friendsWithNumbers = listOf("Meera", "Ravi"),
            sosContacts = listOf(SosContact("Mum", "+91 99999 11111")), canSendSms = false,
        ),
    )
    private val withRides = Fake.notRiding.copy(pastRides = Fake.pastRides)
    @Test fun pastRides() = ride("19_past_rides", withRides, page = RidePage.PAST_RIDES)
    @Test fun pastRidesDark() = ride("19_past_rides_dark", withRides, dark = true, page = RidePage.PAST_RIDES)
    @Test fun pastRidesNone() = ride("19b_past_rides_none", withRides.copy(pastRides = emptyList()), page = RidePage.PAST_RIDES)
    @Test fun pastRide() = ride("19c_past_ride", withRides.copy(openRide = Fake.ride.id))
    @Test fun pastRideDark() = ride("19c_past_ride_dark", withRides.copy(openRide = Fake.ride.id), dark = true)
    @Test fun pastRideOnlyMine() = ride("19d_past_ride_only_mine", withRides.copy(openRide = Fake.pastRides[1].id))
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun pastRideSmallPhone() = ride("19e_past_ride_small_phone", withRides.copy(openRide = Fake.ride.id))
    @Test fun rideCard() = shoot("19f_ride_card") { SummaryCard(Fake.ride, Fake.NOW) }
    private fun whose(name: String, ride: PastRide, dark: Boolean = false, then: () -> Unit = {}) =
        ride(name, withRides.copy(pastRides = listOf(ride) + Fake.pastRides.drop(1), openRide = ride.id), dark, then = then)
    @Test fun whoseFriend() = whose("50a_whose_trail_only_a_friends", Fake.onlyMeera)
    @Test fun whoseFriendDark() = whose("50a_whose_trail_only_a_friends_dark", Fake.onlyMeera, dark = true)
    @Test fun whosePicked() = whose("50b_whose_trail_picked", Fake.ride) { tapTag("trail_Meera") }
    @Test fun whoseMore() = whose("50c_whose_trail_more", Fake.ride) { tapTag("trail_Meera"); tapTag("ride_more") }
    @Test fun whoseFour() = whose("50d_whose_trail_four", Fake.four)
    @Test fun whoseWithout() = whose("50e_whose_trail_without_you", Fake.pastRides[3])
    @Test fun whoseList() = ride("50f_whose_km_in_the_list", withRides.copy(pastRides = listOf(Fake.onlyMeera) + Fake.pastRides.drop(1)), page = RidePage.PAST_RIDES)
    @Test fun whoseCard() = shoot("50g_whose_trail_shared") { SummaryCard(Fake.onlyMeera, Fake.NOW) }
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun whoseSmall() = whose("50h_whose_trail_small", Fake.ride)
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.3f)
    @Test fun whoseSmallLarge() = whose("50i_whose_trail_small_large_text", Fake.onlyMeera)
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.3f)
    @Test fun whoseSmallFour() = whose("50j_whose_trail_small_large_text_four", Fake.four)
    private val untied = Fake.notRiding.copy(pastRides = Fake.pastRides + Fake.ladakh)
    private val thirdDay = Fake.ladakh.sortedBy { it.startedAt }[3].id
    private fun makeTrip(name: String, dark: Boolean = false, then: () -> Unit = {}) =
        ride(name, untied.copy(openRide = thirdDay), dark) { tapTag("ride_more"); tapTag("make_trip"); then() }
    @Test fun tripList() = ride("52a_trip_in_the_list", Fake.onTrip.copy(openTrip = null), page = RidePage.PAST_RIDES)
    @Test fun tripMake() = ride("52b_trip_make", untied.copy(openRide = thirdDay)) { tapTag("ride_more") }
    @Test fun tripPick() = makeTrip("52c_trip_pick")
    @Test fun tripName() = makeTrip("52d_trip_name") { tapTag("trip_next") }
    @Test fun tripPage() = ride("52e_trip", Fake.onTrip)
    @Test fun tripPageDark() = ride("52e_trip_dark", Fake.onTrip, dark = true)
    @Test fun tripDays() = ride("52f_trip_days", Fake.onTrip) { tapTag("trip_days") }
    @Test fun tripDay() = ride("52g_trip_a_day", Fake.onTrip.copy(openRide = Fake.ladakh.sortedBy { it.startedAt }[3].id))
    private val wholeTrip by lazy {
        Tours.of(Fake.inTrip()).single().let { t -> t.copy(rides = t.rides.map { r -> r.copy(towns = r.start!!.let { Fake.town(it.lat, it.lng) } to r.end!!.let { Fake.town(it.lat, it.lng) }) }) }
    }
    @Test fun tripShared() = shoot("52h_trip_shared") { TripPicture(wholeTrip, wholeTrip.shown, Fake.NOW) }
    @Test fun tripKabir() = ride("52i_trip_kabir", Fake.onTrip) { tapTag("trail_Kabir") }
    @Test fun tripMore() = ride("52j_trip_more", Fake.onTrip) { tapTag("ride_more") }
    @Test fun tripSplit() = ride("52k_trip_split", Fake.onTrip) { tapTag("ride_more"); tapTag("trip_split") }
    @Test fun tripMissing() = ride(
        "52l_trip_day_missing",
        Fake.onTrip.copy(
            pastRides = Fake.inTrip().map { r ->
                if (r.id != Fake.ladakh.sortedBy { it.startedAt }[2].id) r
                else PastRide(r.riders.filter { !it.me }.map { m -> m.copy(summary = m.summary.copy(with = listOf("Asha"))) }, "Asha", r.group)
            },
        ),
    )
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun tripSmall() = ride("52m_trip_small", Fake.onTrip)
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.3f)
    @Test fun tripSmallLarge() = ride("52n_trip_small_large_text", Fake.onTrip)
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.3f)
    @Test fun tripPickSmallLarge() = makeTrip("52o_trip_pick_small_large_text")
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.3f)
    @Test fun tripNameSmallLarge() = makeTrip("52p_trip_name_small_large_text") { tapTag("trip_next") }
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.3f)
    @Test fun tripMoreSmallLarge() = ride("52q_trip_more_small_large_text", Fake.onTrip) { tapTag("ride_more") }
    @Test fun crashCountdown() = ride("17_crash_countdown", Fake.riding.copy(crashSecondsLeft = 23))
    @Test fun crashHaltReceived() = ride(
        "17b_crash_sos_received", Fake.riding.copy(halts = listOf(Fake.haltFromRavi.copy(reason = Reason.SOS, crash = true))),
    )
    @Test fun crashSetting() = ride(
        "08c_settings_crash_detection", page = RidePage.SETTINGS,
        settings = Fake.settings.copy(crashDetection = true, strongestJoltG = 3.4, crashThresholdG = 6.0, canOverlay = false),
    )
    @Test fun haltCountdown() = ride("20_halt_countdown", Fake.riding.copy(haltSecondsLeft = 4))
    @Test fun haltCountdownDark() = ride("20b_halt_countdown_dark", Fake.riding.copy(haltSecondsLeft = 2), dark = true)
    @Config(qualifiers = "w411dp-h1500dp-xxhdpi")
    @Test fun intercomSetting() = ride(
        "08e_settings_intercom", page = RidePage.SETTINGS, settings = Fake.settings.copy(intercomHalt = true),
    )
    @Config(qualifiers = "w411dp-h1500dp-xxhdpi")
    @Test fun intercomNeedsAccess() = ride(
        "08f_settings_intercom_needs_access", page = RidePage.SETTINGS,
        settings = Fake.settings.copy(intercomHalt = true, mediaAccess = false),
    )
    @Config(qualifiers = "w411dp-h1500dp-xxhdpi")
    @Test fun settingsDuringARideDark() = ride("08g_settings_during_a_ride_dark", dark = true, page = RidePage.SETTINGS)
    @Test fun arrivalTimes() = ride("21_arrival_times", Fake.riding.copy(times = Fake.times))
    @Test fun arrivalTimesDark() = ride("21_arrival_times_dark", Fake.riding.copy(times = Fake.times), dark = true)
    @Test fun arrivalTimesEveryone() = ride(
        "21b_arrivals",
        Fake.riding.copy(times = Fake.times, riders = Fake.riders + Fake.extraRiders),
        dialog = RideDialog.PlaceMenu("dest"),
    )
    @Test fun arrivalTimesRough() = ride(
        "21c_arrivals_rough_dark",
        Fake.riding.copy(
            times = Fake.times.copy(to = Fake.times.to.mapValues { (_, a) -> Arrivals(a.etas.mapValues { it.value.copy(trip = it.value.trip.copy(rough = true)) }) }),
        ),
        dark = true,
        dialog = RideDialog.PlaceMenu("dest"),
    )
    @Test fun versionsFriendsBehind() = ride("24_versions_friends_behind", Fake.mixedVersions, dialog = RideDialog.Versions)
    @Test fun versionsFriendsBehindDark() = ride("24_versions_friends_behind_dark", Fake.mixedVersions, dialog = RideDialog.Versions, dark = true)
    @Test fun versionsMeBehind() = ride(
        "24b_versions_me_behind",
        Fake.notRiding.copy(
            myVersion = "0.21.4", update = UpdateState.Available(Fake.release.copy(version = "0.23.0")),
            riders = Fake.notRiding.riders + ("ravi" to Fake.notRiding.riders.getValue("ravi").copy(version = "0.22.0")),
        ),
        dialog = RideDialog.Versions,
    )
    private val bikeSettings = Fake.settings.copy(odometer = true)
    private fun withOdometer(start: Int?, end: Int?): RideUiState {
        val rides = GroupRides.of(Fake.ride.riders.flatMap { it.parts }.map { if (it.uid == "asha") it.copy(odoStart = start, odoEnd = end) else it }, "asha", "Asha")
        return withRides.copy(pastRides = rides, openRide = rides.single().id)
    }
    @Test fun odometerStart() = ride("25_odometer_start", Fake.riding.copy(odometerNow = 24_318), settings = bikeSettings, dialog = RideDialog.Odometer)
    @Test fun odometerEnd() = ride("25b_odometer_end", withOdometer(24_318, null).let { it.copy(endedRide = it.openRide) }, settings = bikeSettings)
    @Test fun odometerEndDark() = ride("25b_odometer_end_dark", withOdometer(24_318, null).let { it.copy(endedRide = it.openRide) }, settings = bikeSettings, dark = true)
    @Test fun odometerRide() = ride("25c_odometer_on_a_past_ride", withOdometer(24_318, 24_361))
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun odometerRideSmall() = ride("25d_odometer_past_ride_small_phone", withOdometer(24_318, 24_361))
    private val fuelSettings = Fake.settings.copy(fuel = true)
    @Test fun fuelUsed() = ride("47a_fuel_used", Fake.withFuelUsed)
    @Test fun fuelUsedDark() = ride("47a_fuel_used_dark", Fake.withFuelUsed, dark = true)
    @Test fun fuelUsedMore() = ride("47b_fuel_used_more", Fake.withFuelUsed) { tapTag("ride_more") }
    @Test fun fuelUsedFriend() = ride("47c_fuel_used_friend", Fake.withFuelUsed) { tapTag("trail_Meera"); tapTag("ride_more") }
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun fuelUsedSmall() = ride("47d_small_fuel_used", Fake.withFuelUsed)
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun fuelUsedMoreSmall() = ride("47e_small_fuel_used_more", Fake.withFuelUsed) { tapTag("ride_more") }
    private val withFuel = Fake.withFuel
    private val filled = Fake.filled
    private fun mileage(name: String, m: Measured, dark: Boolean = false) =
        ride(name, filled, dark = dark, settings = fuelSettings, dialog = RideDialog.RealMileage(m, before = 42.0, wasMeasured = false))
    /** Cards during a ride end above Halt, which stays where it is. */
    private fun overHalt(name: String, c: CardOverHalt, dark: Boolean = false, state: RideUiState = c.state) =
        ride(name, state, dark = dark, settings = fuelSettings.copy(odometer = true), dialog = c.dialog)
    @Test fun overHaltFriend() = overHalt("50a_over_halt_friend", CardOverHalt.FRIEND, state = withNumbers)
    @Test fun overHaltFriendDark() = overHalt("50a_over_halt_friend_dark", CardOverHalt.FRIEND, dark = true, state = withNumbers)
    @Test fun overHaltFuel() = overHalt("50b_over_halt_fuel", CardOverHalt.FUEL)
    @Test fun overHaltPlace() = overHalt("50c_over_halt_place", CardOverHalt.PLACE)
    @Test fun overHaltEnd() = overHalt("50d_over_halt_end_ride", CardOverHalt.END)
    @Test fun overHaltShare() = overHalt("50e_over_halt_share", CardOverHalt.SHARE)
    @Test fun overHaltAlarm() = overHalt("50f_over_halt_friends_halt", CardOverHalt.FRIEND, state = withNumbers.copy(halts = listOf(Fake.haltFromRavi)))
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun overHaltFriendSmall() = overHalt("50g_small_over_halt_friend", CardOverHalt.FRIEND_STOPPED)
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun overHaltFuelSmall() = overHalt("50h_small_over_halt_fuel", CardOverHalt.FUEL)
    @Test fun mileageTyped() = ride("48a_mileage_fuel_card", filled, settings = fuelSettings, dialog = RideDialog.Fuel)
    @Test fun mileageAsk() = ride("48b_mileage_question", filled, settings = fuelSettings, dialog = RideDialog.FilledUp)
    @Test fun mileageAskOdometer() = ride("48c_mileage_question_odometer", filled, settings = fuelSettings.copy(odometer = true), dialog = RideDialog.FilledUp)
    @Test fun mileageAskOdometerDark() = ride("48c_mileage_question_odometer_dark", filled, dark = true, settings = fuelSettings.copy(odometer = true), dialog = RideDialog.FilledUp)
    @Test fun mileageAnswer() = mileage("48d_mileage_answer", Measured(312.0, 8.2, byOdometer = true))
    @Test fun mileageAnswerConvoy() = mileage("48e_mileage_answer_convoy_only", Measured(312.0, 8.2, byOdometer = false))
    @Test fun mileageAnswerFar() = mileage("48f_mileage_far_off", Measured(172.0, 8.2, byOdometer = false))
    @Test fun mileageAnswerDark() = mileage("48e_mileage_answer_convoy_only_dark", Measured(312.0, 8.2, byOdometer = false), dark = true)
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun mileageAskSmall() = ride("48g_small_mileage_question", filled, settings = fuelSettings.copy(odometer = true), dialog = RideDialog.FilledUp)
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun mileageAnswerSmall() = mileage("48h_small_mileage_far_off", Measured(172.0, 8.2, byOdometer = false))
    @Test fun fuelPanel() = ride("26_fuel_panel", withFuel.copy(fuelLeftKm = 182.0), settings = fuelSettings)
    @Test fun fuelPanelLowDark() = ride("26_fuel_panel_low_dark", withFuel, dark = true, settings = fuelSettings)
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun fuelPanelSmall() = ride("26_fuel_panel_small_phone", withFuel.copy(fuelLeftKm = 182.0, connected = false), settings = fuelSettings)
    @Test fun fuelCard() = ride("26b_fuel_card", withFuel, dialog = RideDialog.Fuel, settings = fuelSettings)
    @Test fun fuelCardDark() = ride("26b_fuel_card_dark", withFuel, dialog = RideDialog.Fuel, dark = true, settings = fuelSettings)
    @Test fun fuelCardFirst() = ride("26c_fuel_first_time", Fake.notRiding, dialog = RideDialog.Fuel, settings = fuelSettings)
    @Test fun fuelCardRange() = ride("26d_fuel_by_range", withFuel.copy(fuelByRange = true, fuelLeftKm = 182.0), dialog = RideDialog.Fuel, settings = fuelSettings)
    @Test fun fuelCardEnough() = ride("26f_fuel_enough", withFuel.copy(fuelLeftKm = 182.0), dialog = RideDialog.Fuel, settings = fuelSettings)
    @Test fun fuelCardUsedUp() = ride("26g_fuel_used_up", withFuel.copy(fuelLeftKm = null), dialog = RideDialog.Fuel, settings = fuelSettings)
    @Test fun fuelCardAlone() = ride("26h_fuel_before_a_ride", Fake.notRiding.copy(fuelLeftKm = 182.0, kmPerLitre = 35.0, tankLitres = 13.0), dialog = RideDialog.Fuel, settings = fuelSettings)
    @Test fun fuelAdded() = ride("26i_fuel_added", withFuel, dialog = RideDialog.Fuel, settings = fuelSettings) {
        compose.onNodeWithTag("fuel_added").performClick()
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithTag("fuel_litres").performTextReplacement("5")
        compose.mainClock.advanceTimeBy(1_000)
    }
    @Test fun fuelPanelOff() = ride("26j_fuel_off", Fake.onTheWay)
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun fuelCardSmall() = ride("26e_fuel_card_small_phone", withFuel, dialog = RideDialog.Fuel, settings = fuelSettings)
    @Config(qualifiers = "w411dp-h2300dp-xxhdpi")
    @Test fun batterySetting() = ride("27_settings_battery", page = RidePage.SETTINGS, settings = Fake.settings.copy(batteryOk = true))
    @Config(qualifiers = "w411dp-h2300dp-xxhdpi")
    @Test fun batterySettingOn() = ride("27b_settings_battery_on", page = RidePage.SETTINGS, settings = Fake.settings.copy(savePower = true, lastRideBattery = "12% in 1 h 40 min", batteryOk = true))
    @Config(qualifiers = "w411dp-h1500dp-xxhdpi")
    @Test fun breakReminderSetting() = ride("23_settings_break_reminder", page = RidePage.SETTINGS)
    @Config(qualifiers = "w411dp-h1500dp-xxhdpi")
    @Test fun breakReminderSettingDark() = ride("23_settings_break_reminder_dark", page = RidePage.SETTINGS, dark = true)
    @Config(qualifiers = "w411dp-h1500dp-xxhdpi")
    @Test fun settingsMap() = ride("21d_settings_map", page = RidePage.SETTINGS)
    @Config(qualifiers = "w411dp-h1500dp-xxhdpi")
    @Test fun settingsNeedsOverlay() = ride("21e_settings_floating_halt_needs_permission", page = RidePage.SETTINGS, settings = Fake.settings.copy(canOverlay = false))
    @Test fun stopsOnTheWay() = ride("22_stops_on_the_way", Fake.onTheWay)
    @Test fun stopsOnTheWayDark() = ride("22_stops_on_the_way_dark", Fake.onTheWay, dark = true)
    @Test fun stopsAtAStop() = ride("22b_stops_at_a_stop", Fake.atBreakfast)
    @Test fun stopsRoute() = ride("22c_stops_route", Fake.onTheWay, page = RidePage.ROUTE)
    @Test fun stopsRouteAtAStop() = ride(
        "22d_stops_route_at_a_stop_dark",
        Fake.atBreakfast.copy(
            regroup = Fake.regroup.copy(ts = Fake.NOW - 3_000_000),
            visits = Fake.atBreakfast.visits +
                (Route.key(PlaceKind.REGROUP, Fake.regroup) to mapOf("asha" to Visit(Fake.NOW - 2_700_000, Fake.NOW - 2_100_000))),
        ),
        dark = true, page = RidePage.ROUTE,
    )
    @Test fun stopsRouteNoTimes() = ride("22j_stops_route_no_times", Fake.onTheWay, page = RidePage.ROUTE)
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun stopsRouteSmall() = ride("22k_stops_route_small_phone", Fake.onTheWay, page = RidePage.ROUTE)
    @Test fun stopsDragging() = dragging("22i_stops_dragging")
    @Test fun stopsDraggingDark() = dragging("22i_stops_dragging_dark", dark = true)
    /** The first stop, on its way to second place. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun dragging(name: String, dark: Boolean = false) {
        ride(name, Fake.onTheWay, dark = dark, page = RidePage.ROUTE, settings = Fake.settings.copy(dragStops = true))
        val handle = compose.onNodeWithTag("drag_s1")
        handle.performTouchInput { down(center) }
        repeat(20) {
            handle.performTouchInput { moveBy(Offset(0f, 2.6.dp.toPx())) }
            compose.mainClock.advanceTimeBy(32)
        }
        compose.mainClock.advanceTimeBy(600)
        captureScreenRoboImage("build/screenshots/$name.png")
    }
    @Test fun stopsMenu() = ride("22e_stops_menu", Fake.atBreakfast, dialog = RideDialog.PlaceMenu("s1"))
    private val elsewhere = Place(17.9237, 73.6586, "Mahabaleshwar, Maharashtra, India")
    private val planning = Fake.onTheWay.copy(rideActive = false, riders = Fake.notRiding.riders)
    @Test fun changeFromCard() = ride("45a_change_destination_card", planning, dialog = RideDialog.PlaceMenu("dest"))
    @Test fun changeClearFromCard() = ride("45b_clear_from_card", planning, dialog = RideDialog.PlaceMenu("dest")) { tapTag("route_clear") }
    @Test fun changeKeepOrDrop() = ride("45c_keep_or_drop", planning, dialog = RideDialog.Pin(elsewhere, asDest = true))
    @Test fun changeKeepOrDropDark() = ride("45c_keep_or_drop_riding_dark", Fake.onTheWay, dark = true, dialog = RideDialog.Pin(elsewhere, asDest = true))
    @Test fun changeNoStops() = ride("45d_change_no_stops", planning.copy(stops = emptyList()), dialog = RideDialog.Pin(elsewhere, asDest = true))
    @Test fun changeRoute() = ride("45e_route", planning, page = RidePage.ROUTE)
    private val withLitres = planning.copy(kmPerLitre = 38.0)
    @Test fun routeFuel() = ride("49a_route_fuel", withLitres, page = RidePage.ROUTE, settings = fuelSettings)
    @Test fun routeFuelDark() = ride("49a_route_fuel_dark", withLitres, dark = true, page = RidePage.ROUTE, settings = fuelSettings)
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun routeFuelSmall() = ride("49b_small_route_fuel", withLitres, page = RidePage.ROUTE, settings = fuelSettings)
    @Test fun changeRouteClear() = ride("45f_route_clear_riding", Fake.onTheWay, page = RidePage.ROUTE) { tapTag("route_clear") }
    @Test fun changeRouteNoDest() = ride("45g_route_no_destination", planning.copy(dest = null), page = RidePage.ROUTE)
    @Test fun changeRouteNothing() = ride("45h_route_nothing", Fake.notRiding, page = RidePage.ROUTE)
    @Test fun changeRouteNoSignal() = ride("45i_route_no_signal_dark", planning.copy(connected = false), dark = true, page = RidePage.ROUTE)
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun changeRouteSmall() = ride("45j_small_route", planning, page = RidePage.ROUTE)
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun changeKeepOrDropSmall() = ride("45k_small_keep_or_drop", Fake.onTheWay, dialog = RideDialog.Pin(elsewhere, asDest = true))
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun changeCardSmall() = ride("45l_small_card", Fake.onTheWay.copy(times = Fake.times), dialog = RideDialog.PlaceMenu("dest"))
    private val far = planning.copy(dest = Place(12.9716, 77.5946, "Bengaluru, Karnataka, India"), stops = emptyList(), times = Times())
    @Test fun offlineMap() = ride("46a_offline_map", planning, page = RidePage.ROUTE) { tapTag("offline_map") }
    @Test fun offlineMapDark() = ride("46a_offline_map_dark", planning, dark = true, page = RidePage.ROUTE) { tapTag("offline_map") }
    @Test fun offlineMapFar() = ride("46b_offline_map_far", far, page = RidePage.ROUTE) { tapTag("offline_map") }
    @Test fun offlineMapNoSignal() = ride("46c_offline_map_no_signal", planning.copy(connected = false), page = RidePage.ROUTE) { tapTag("offline_map") }
    @Test fun offlineMapNoPlace() = ride("46d_offline_map_no_location", planning.copy(me = null), page = RidePage.ROUTE) { tapTag("offline_map") }
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun offlineMapSmall() = ride("46e_small_offline_map", planning, page = RidePage.ROUTE) { tapTag("offline_map") }
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun offlineMapFarSmall() = ride("46f_small_offline_map_far", far, page = RidePage.ROUTE) { tapTag("offline_map") }
    private fun tapTag(tag: String) { compose.onNodeWithTag(tag).performClick(); compose.mainClock.advanceTimeBy(700) }

    @Test fun stopsMenuAhead() = ride("22f_stops_menu_ahead", Fake.onTheWay, dialog = RideDialog.PlaceMenu("s1"))
    @Test fun stopsPlanning() = ride("22g_stops_planning", Fake.onTheWay.copy(rideActive = false, riders = Fake.notRiding.riders, times = Times()))
    @Test fun pinDialogFirst() = ride("10b_pin_dialog_no_destination", Fake.notRiding, dialog = RideDialog.Pin(Place(18.75, 73.41, "Lonavala")))
    private val withNumbers = Fake.riding.copy(numbers = mapOf("ravi" to FriendNumber("9876500002"), "kabir" to FriendNumber("9876500003", "Kabir Bike")))
    @Test fun callMap() = ride("28_call_map", withNumbers.copy(times = Fake.times))
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun callMapCredit() = ride("28k_call_map_openfreemap_small_phone", Fake.notRiding.copy(numbers = withNumbers.numbers, mapProvider = MapProvider.OPENFREEMAP))
    @Test fun callCard() = ride("28b_call_card", withNumbers, dialog = RideDialog.SpeedDial)
    @Test fun callCardDark() = ride("28b_call_card_dark", withNumbers, dialog = RideDialog.SpeedDial, dark = true)
    @Test fun callFriend() = ride("28c_call_friend", withNumbers, dialog = RideDialog.Rider("ravi"))
    @Test fun callFriendPicked() = ride(
        "28d_call_friend_picked_dark", withNumbers.copy(riders = Fake.riders + Fake.extraRiders), dialog = RideDialog.Rider("kabir"), dark = true,
    )
    @Test fun callHalt() = ride("28e_call_halt", withNumbers.copy(halts = listOf(Fake.haltFromRavi.copy(reason = Reason.SOS))))
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun callHaltSmall() = ride("28f_call_halt_small_phone", withNumbers.copy(halts = listOf(Fake.haltFromRavi)))
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun callMapSmall() = ride("28g_call_map_small_phone", withNumbers.copy(riders = Fake.riders + Fake.extraRiders), settings = Fake.settings.copy(fuel = true))
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun callFriendSmall() = ride("28h_call_friend_small_phone", Fake.riding, dialog = RideDialog.Rider("ravi"))
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun callCardSmall() = ride("28i_call_card_small_phone", withNumbers.copy(riders = Fake.riders + Fake.extraRiders), dialog = RideDialog.SpeedDial)
    @Test fun callSettings() = ride("28j_call_settings", page = RidePage.SETTINGS, settings = Fake.settings.copy(phone = "+91 98765 00001"))

    private val medical = Medical(blood = "O+", notes = "Allergic to penicillin. Takes medicine for asthma.", homeName = "Mum", homePhone = "+91 99999 11111")
    private val sos = Fake.haltFromRavi.copy(reason = Reason.SOS)
    private val withMedical = withNumbers.copy(halts = listOf(sos), riders = Fake.riders + ("ravi" to Fake.riders.getValue("ravi").copy(medical = medical)))
    private val mySos = withNumbers.copy(halts = listOf(Fake.myHalt.copy(reason = Reason.SOS)), acks = mapOf("h2" to mapOf("ravi" to Fake.NOW)))
    private val textingMum = Fake.settings.copy(sosTexts = true, sosContacts = listOf(SosContact("Mum", "+91 99999 11111")))
    @Test fun helpSos() = ride("29_help_sos_not_riding", withMedical.copy(rideActive = false))
    @Test fun helpSosDark() = ride("29_help_sos_riding_dark", withMedical, dark = true)
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun helpSosSmall() = ride("29_help_sos_small_phone", withMedical)
    @Test fun helpCard() = ride("29b_help_card", withMedical, dialog = RideDialog.Helping("ravi"))
    @Test fun helpCardDark() = ride("29b_help_card_dark", withMedical, dialog = RideDialog.Helping("ravi"), dark = true)
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun helpCardSmall() = ride("29b_help_card_small_phone", withMedical, dialog = RideDialog.Helping("ravi"))
    @Test fun helpCardBare() = ride("29c_help_card_no_details", Fake.riding, dialog = RideDialog.Helping("ravi"))
    @Test fun helpMine() = ride("29d_help_my_sos", mySos, settings = textingMum)
    @Test fun helpMineDark() = ride("29d_help_my_sos_dark", mySos.copy(sosTexted = mapOf("h2" to "Texted Mum")), settings = textingMum, dark = true)
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun helpMineSmall() = ride("29d_help_my_sos_small_phone", mySos, settings = textingMum)
    @Test fun helpMedical() = shoot("29e_help_medical_page") { MedicalPage(medical, {}, {}, {}) }
    @Test fun helpMedicalDark() = shoot("29e_help_medical_page_dark", dark = true) { MedicalPage(Medical(), {}, {}, {}) }
    @Test fun helpFriend() = ride("29f_help_friend_card", withNumbers, dialog = RideDialog.Rider("ravi"))
    @Config(qualifiers = "w411dp-h2500dp-xxhdpi")
    @Test fun helpSettings() = ride("29g_help_settings", page = RidePage.SETTINGS, settings = textingMum.copy(phone = "+91 98765 00001", friendsWithNumbers = listOf("Meera", "Ravi"), medical = medical))

    @Test fun familyShare() = ride("30_family_share", dialog = RideDialog.Share)
    private val groupLink = GroupLink("k", "ravi", "Ravi")
    @Test fun familyShareDark() = ride("30_family_share_dark", Fake.riding.copy(groupLink = groupLink), dialog = RideDialog.Share, dark = true)
    @Test fun familyOn() = ride("30b_family_on", Fake.riding.copy(familyOn = true), dialog = RideDialog.Share)
    @Test fun familyEvery() = ride("30e_family_every_ride", Fake.riding.copy(groupLink = groupLink), dialog = RideDialog.Share)
    @Test fun familyMap() = ride("30c_family_map", Fake.riding.copy(familyOn = true))
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun familyShareSmall() = ride("30d_family_small_phone", Fake.notRiding.copy(familyOn = true, groupLink = groupLink), dialog = RideDialog.Share)

    private val said = Said("t1", "ravi", "Ravi", sentAt = Fake.NOW - 12_000, ms = 7_300)
    @Test fun talkButton() = ride("31_talk_button", Fake.riding.copy(times = Fake.times))
    private val hearing = Fake.riding.copy(riders = Fake.riders.mapValues { it.value.copy(talk = true) })
    private fun talkingNow() = TalkState.Talking(android.os.SystemClock.elapsedRealtime() - 7_300)
    private val crowd by lazy { Fake.onTheWay.copy(riders = Fake.riders + Fake.extraRiders, trails = inkTrails) }
    private val inkTrails by lazy {
        fun path(lat: Double, lng: Double, n: Int) = listOf((0..n).map { i -> TrailPoint(lat - (n - i) * 0.0009, lng + 0.0016 * kotlin.math.sin((n - i) / 4.0), Fake.NOW - (n - i) * 9_000L) })
        mapOf("asha" to path(18.500, 73.800, 24), "ravi" to path(18.490, 73.800, 14), "meera" to path(18.512, 73.802, 30))
    }
    private val inkRide by lazy { Fake.onTheWay.copy(trails = inkTrails, numbers = mapOf("ravi" to FriendNumber("98765 00001"))) }
    private fun inkShot(name: String, s: RideUiState = inkRide, dark: Boolean = false, more: Boolean = false, with: SettingsUiState = Fake.settings) =
        shoot(name, dark, then = { if (more) { compose.onNodeWithTag("more").performClick(); compose.mainClock.advanceTimeBy(1_000) } }) { RideContent(s, with, NoActions(), FakeMap) }
    private fun fuelHalt(s: RideUiState = inkRide) = s.copy(halts = listOf(Fake.haltFromRavi))
    @Test fun inkRiding() = inkShot("40_ink_riding")
    @Test fun inkRidingDark() = inkShot("40_ink_riding_dark", dark = true)
    @Test fun inkMore() = inkShot("41_ink_more", more = true)
    @Test fun inkMoreDark() = inkShot("41_ink_more_dark", dark = true, more = true)
    @Test fun inkMoreEverything() = inkShot("41b_ink_more_fuel_family", inkRide.copy(fuelLeftKm = 182.0, familyOn = true), more = true, with = Fake.settings.copy(fuel = true))
    @Test fun inkHalt() = inkShot("42_ink_halt", fuelHalt())
    @Test fun inkHaltDark() = inkShot("42_ink_halt_dark", fuelHalt(), dark = true)
    @Test fun inkHaltPlain() = inkShot("42b_ink_called_a_halt", inkRide.copy(halts = listOf(Fake.haltFromRavi.copy(reason = Reason.HALT, name = "Kshitiz")), numbers = emptyMap()))
    @Test fun inkSos() = inkShot("42c_ink_sos", inkRide.copy(halts = listOf(Fake.haltFromRavi.copy(reason = Reason.SOS))))
    @Test fun inkSosNotRiding() = inkShot("42d_ink_sos_not_riding", Fake.notRiding.copy(halts = listOf(Fake.haltFromRavi.copy(reason = Reason.SOS)), numbers = inkRide.numbers))
    @Test fun inkMine() = inkShot("43_ink_my_halt", inkRide.copy(halts = listOf(Fake.myHalt), acks = mapOf(Fake.myHalt.id to mapOf("ravi" to Fake.NOW))))
    @Test fun inkTalking() = inkShot("44_ink_talking", hearing.copy(talk = talkingNow(), trails = inkTrails))
    @Test fun inkWhereTo() = inkShot("45_ink_where_to", inkRide.copy(dest = null, stops = emptyList()))
    @Test fun inkLong() = inkShot("45b_ink_hours_no_signal", inkRide.copy(stops = emptyList(), times = Times(mapOf("dest" to Arrivals(mapOf("asha" to Eta(Spot(18.5, 73.8), Spot(18.75, 73.41), RoadTrip(4_800, 58_000.0), Fake.NOW)))), emptyMap()), connected = false))
    @Config(qualifiers = "w360dp-h640dp-xhdpi") @Test fun inkSmall() = inkShot("46_ink_small_riding", crowd)
    @Config(qualifiers = "w360dp-h640dp-xhdpi") @Test fun inkSmallMore() = inkShot("46b_ink_small_more", crowd.copy(familyOn = true), more = true, with = Fake.settings.copy(fuel = true))
    @Config(qualifiers = "w360dp-h640dp-xhdpi") @Test fun inkSmallHalt() = inkShot("46c_ink_small_halt", fuelHalt())
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.5f) @Test fun inkSmallLarge() = inkShot("46d_ink_small_large_text", crowd)
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.5f) @Test fun inkSmallLargeMore() = inkShot("46e_ink_small_large_text_more", crowd, more = true)
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.5f) @Test fun inkSmallLargeHalt() = inkShot("46f_ink_small_large_text_halt", fuelHalt())
    @Test fun talkWait() = ride("31b_talk_wait", hearing.copy(talk = TalkState.GettingReady))
    @Test fun talking() = ride("31c_talking", hearing.copy(talk = talkingNow()))
    @Test fun talkingDark() = ride("31c_talking_dark", hearing.copy(talk = talkingNow(), riders = hearing.riders + ("ravi" to Fake.riders.getValue("ravi"))), dark = true)
    @Config(qualifiers = "w411dp-h1500dp-xxhdpi")
    @Test fun talkSetting() = ride("31g_talk_setting", page = RidePage.SETTINGS)
    @Config(qualifiers = "w411dp-h1500dp-xxhdpi")
    @Test fun talkSettingOff() = ride("31g_talk_setting_off_dark", page = RidePage.SETTINGS, settings = Fake.settings.copy(talk = false), dark = true)
    @Test fun talkHeard() = ride("31d_talk_heard", Fake.riding.copy(heard = listOf(said)))
    @Test fun talkHeardDark() = ride("31d_talk_heard_dark", Fake.riding.copy(heard = listOf(said)), dark = true)
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun talkSmall() = ride("31e_talk_small_phone", Fake.riding.copy(heard = listOf(said), mapProvider = MapProvider.OPENFREEMAP))
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun talkSmallButton() = ride("31f_talk_button_small_phone", Fake.riding)

    private val careDay = Care.today(Fake.NOW)
    private fun care(item: CareItem, r: CareRecord) = Care.state(item, r, 2_540_000.0, null, careDay)
    private val careAll = listOf(
        care(CareItem.CHAIN, CareRecord(everyKm = 500, doneRiddenM = 2_000_000.0)),
        care(CareItem.SERVICE, CareRecord(everyKm = 3_000, everyMonths = 6, doneDay = careDay - 60, doneRiddenM = 1_300_000.0)),
        care(CareItem.INSURANCE, CareRecord(untilDay = careDay + 214)),
        care(CareItem.PUC, CareRecord(untilDay = careDay + 9)),
    )
    @Test fun careBanner() = ride("32_care_banner", Fake.notRiding.copy(care = careAll))
    @Test fun careBannerDark() = ride("32_care_banner_soon_dark", Fake.notRiding.copy(care = careAll.drop(1)), dark = true)
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun careBannerSmall() = ride("32_care_banner_small_phone", Fake.notRiding.copy(care = careAll))
    @Test fun carePage() = ride("32b_care_page", Fake.notRiding.copy(care = careAll, riddenM = 2_540_000.0), page = RidePage.CARE)
    @Test fun carePageDark() = ride("32b_care_page_dark", Fake.notRiding.copy(care = careAll, riddenM = 2_540_000.0), page = RidePage.CARE, dark = true)
    @Test fun carePageEmpty() = ride("32c_care_page_empty", Fake.notRiding, page = RidePage.CARE)
    @Test fun careEditChain() = careEdit("32d_care_edit_chain", CareItem.CHAIN)
    @Test fun careEditService() = careEdit("32e_care_edit_service", CareItem.SERVICE)
    @Test fun careEditPuc() = careEdit("32f_care_edit_puc", CareItem.PUC)
    private fun careEdit(name: String, item: CareItem) = shoot(name) {
        CarePage(careAll, 2_540_000.0, null, careDay, NoActions().care, onBack = {}, initial = item)
    }

    @Test fun yearRow() = ride("33_year_in_past_rides", withRides, page = RidePage.PAST_RIDES)
    @Config(qualifiers = "w411dp-h1300dp-xxhdpi")
    @Test fun yearPage() = ride("33b_year_page", yearRides, page = RidePage.YEAR)
    @Config(qualifiers = "w411dp-h1300dp-xxhdpi")
    @Test fun yearPageDark() = ride("33b_year_page_dark", yearRides, page = RidePage.YEAR, dark = true)
    @Test fun yearFew() = ride("33c_year_few_rides", withRides.copy(pastRides = Fake.pastRides.take(1)), page = RidePage.YEAR)
    @Config(qualifiers = "w360dp-h1300dp-xhdpi")
    @Test fun yearSmall() = ride("33d_year_small_phone", yearRides, page = RidePage.YEAR)
    private val yearRides by lazy { withRides.copy(pastRides = Fake.yearOfRides) }

    @Test fun roadCall() = ride(
        "16_road_call",
        Fake.riding.copy(calls = listOf(Call("c1", "ravi", "Ravi", RoadCall.POLICE, 18.51, 73.80, ts = Fake.NOW - 9_000, sentAt = Fake.NOW - 10_000))),
    )
    @Test fun roadCallDark() = ride(
        "16b_road_call_dark",
        Fake.riding.copy(calls = listOf(Call("c1", "ravi", "Ravi", RoadCall.WAIT, 18.49, 73.80, ts = Fake.NOW - 29_000, sentAt = Fake.NOW - 30_000))),
        dark = true,
    )
}

