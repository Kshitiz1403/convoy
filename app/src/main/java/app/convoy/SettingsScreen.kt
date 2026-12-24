package app.convoy

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

/**
 * Settings, as a full page over the map. One short grey line for each; what else there is to know about a setting shows
 * under it once it's been switched. Name and phone number are saved when you leave.
 */
@Composable
fun SettingsScreen(
    code: String,
    settings: SettingsUiState,
    actions: RideActions,
    onBack: () -> Unit,
    update: UpdateState = UpdateState.Unknown,
    rideActive: Boolean = false,
    pastRides: List<PastRide>? = null,
    onPastRides: () -> Unit = {},
    care: List<CareState> = emptyList(),
    onCare: () -> Unit = {},
    initialMedical: Boolean = false,
    namesake: (String) -> Namesake? = { null },
    groups: List<MyGroup> = emptyList(),
    /** Who's on a ride in my other groups, by code. */
    ridingIn: Map<String, List<String>> = emptyMap(),
    online: Boolean = true,
    now: Long = 0,
    /** Another group was opened: back to the map, which has changed. */
    onSwitched: () -> Unit = onBack,
    onAddGroup: () -> Unit = {},
) {
    LaunchedEffect(Unit) { actions.lookAtGroups() }
    var medicalOpen by remember { mutableStateOf(initialMedical) }
    var name by remember { mutableStateOf(settings.name) }
    // Only a new one: whoever has had the same name since before this was checked isn't nagged about it.
    val other = if (Names.clean(name).equals(settings.name, ignoreCase = true)) null else namesake(name)
    /** An old me, from before a reinstall: the name that was mine, I can have back. */
    var thatsMe by remember { mutableStateOf<String?>(null) }
    val taken = other != null && !Names.clean(name).equals(thatsMe, ignoreCase = true)
    var phone by remember { mutableStateOf(settings.phone) }
    var newNumber by remember { mutableStateOf("") }
    var confirmLeave by remember { mutableStateOf(false) }
    /** The setting that was switched last, which explains itself. */
    var switched by remember { mutableStateOf<String?>(null) }
    val ink = ink()

    var kept by remember { mutableStateOf(settings.name to settings.phone) }
    fun save() {
        val newName = Names.clean(name).takeIf { it.isNotEmpty() && it != kept.first && !taken }
        val newPhone = phone.trim().takeIf { it != kept.second }
        kept = (newName ?: kept.first) to (newPhone ?: kept.second)
        newName?.let(actions::setName)
        newPhone?.let(actions::setPhone)
    }
    fun close() {
        save()
        onBack()
    }
    // Also when going on to another page from here, or when the phone goes dark: that starts the screen over.
    val saveNow by rememberUpdatedState { save() }
    DisposableEffect(Unit) { onDispose { saveNow() } }
    BackHandler { close() }

    /** [more]: what else there is to know, right after switching it. */
    @Composable fun Switch(title: String, about: String, on: Boolean, more: String? = null, onChange: (Boolean) -> Unit) {
        InkSwitch(title, about, on, "switch_$title") { switched = title; onChange(it) }
        if (more != null && switched == title) InkNote(more, Modifier.padding(bottom = 10.dp).testTag("more_about"))
    }
    val red = ink.word

    Box {
        InkColumnPage("settings_page", onBack = ::close) {
            InkHeading("Settings", "settings_title")
            Spacer(Modifier.height(26.dp))
            // First, as switching is what brings people here. The rest is set once.
            GroupLines(
                code, groups, ridingIn, rideActive, online, now, onShare = actions::shareCode, onOpen = { save(); actions.openGroup(it); onSwitched() },
                onAdd = onAddGroup, onLeave = { confirmLeave = true },
            )

            InkSection("You")
            InkField(
                name, { name = it.take(Names.MAX) }, "Your name", "my_name", error = taken, empty = "As friends see it",
                keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            )
            if (taken) {
                InkNote("There's already a ${other.name} in ${other.where}, so your name stays ${settings.name}.", Modifier.padding(top = 8.dp), color = red)
                InkWord("That was me, on another phone", "name_me") { thatsMe = Names.clean(name) }
            }
            Spacer(Modifier.height(10.dp))
            InkField(phone, { phone = it.take(20) }, "Your phone number", "my_phone", empty = "Add it", keyboard = KeyboardOptions(keyboardType = KeyboardType.Phone))
            InkNote(
                "Friends can call you, and text you an SOS. Anyone ${if (groups.size > 1) "in your groups" else "with the group code"} can see it.", Modifier.padding(top = 10.dp),
            )

            InkSection("Colours")
            InkOptions(ThemeMode.entries.map { Triple(if (it == ThemeMode.SYSTEM) "Phone's own" else it.label, "theme_${it.name}", settings.theme == it) }) { actions.setTheme(ThemeMode.entries[it]) }

            InkSection("Map")
            if (settings.googleAvailable) {
                InkOptions(MapProvider.entries.map { Triple(it.label, "map_${it.name}", settings.preferredMap == it) }) { actions.chooseMap(MapProvider.entries[it]) }
                if (settings.googleFailed && settings.preferredMap == MapProvider.GOOGLE) {
                    InkNote("Google Maps didn't load, so OpenFreeMap is showing. Tap Google Maps to try again.", Modifier.padding(bottom = 8.dp), color = red)
                }
            } else InkRow("OpenFreeMap", "Google Maps needs an API key in the build (see README)")
            // Arrival times are always on: what they send stays said here.
            InkNote(
                "For arrival times, Google gets your positions, without names, and works them out for two-wheelers. If Google can't say, OpenStreetMap's server does.",
                Modifier.padding(top = 10.dp),
            )

            InkSection("During a ride")
            if (!settings.canOverlay) {
                InkRow("Floating Halt", "Needs permission to show over Google Maps", "Allow", "allow_overlay", red, onClick = actions::openOverlaySettings)
            }
            Switch(
                "Hold to talk", if (settings.talk) "Plays in your friends' helmets" else "You don't hear what friends say either", settings.talk,
                if (settings.talk) "Hold Talk and say something. What they say plays in your helmet." else "There's no Talk button now. Friends see that you don't hear them.", actions::setTalk,
            )
            Switch(
                "Break reminder", "After this long without a stop", settings.breakEveryMin > 0,
                if (settings.breakEveryMin > 0) "A stop is 10 minutes or more. It reminds you again every half hour." else null,
            ) { on -> actions.setBreakEvery(if (on) BreakText.DEFAULT_MIN else 0) }
            if (settings.breakEveryMin > 0) {
                InkOptions(BreakText.CHOICES.map { Triple(BreakText.hours(it * 60_000L), "break_$it", settings.breakEveryMin == it) }) { actions.setBreakEvery(BreakText.CHOICES[it]) }
            }
            Switch("Crash detection, beta", "Counts down 30 s, then sends an SOS", settings.crashDetection, onChange = actions::setCrashDetection)
            if (settings.crashDetection) {
                InkNote(
                    buildString {
                        append("A crash here is a jolt of ${"%.1f".format(settings.crashThresholdG)} g or more at 25+ km/h, then 20 seconds without riding on.")
                        if (settings.strongestJoltG > 0) append(" Strongest jolt on your latest ride: ${"%.1f".format(settings.strongestJoltG)} g.")
                        if (!settings.canOverlay) append(" Allow Convoy to show over other apps, so the countdown is there over Google Maps too.")
                    },
                    Modifier.padding(bottom = 10.dp).testTag("crash_detection_info"),
                )
            }
            Switch(
                "Halt from your intercom, beta", "Pause, then play a second later", settings.intercomHalt,
                if (settings.intercomHalt) "Convoy pauses your music, counts down 5 seconds out loud, then calls a halt. Press play to cancel." else null, actions::setIntercomHalt,
            )
            if (settings.intercomHalt && settings.mediaAccess) {
                InkNote(
                    buildString {
                        append("With no music app open, pressing once tells you where everyone is instead of starting music. Intercoms differ, so try it at home first.")
                        if (settings.intercomLatest.isNotEmpty()) append(" Latest noticed: ${settings.intercomLatest}.")
                    },
                    Modifier.padding(bottom = 10.dp).testTag("intercom_info"),
                )
            }
            if (settings.intercomHalt && !settings.mediaAccess) {
                InkRow(
                    "Needs notification access",
                    "That's how Convoy sees whether your music is playing or paused. Android will warn that it also opens your notifications: Convoy is set up not to receive any.",
                    "Allow", "allow_media", red, onClick = actions::allowMediaAccess,
                )
                if (Build.VERSION.SDK_INT >= 33) {
                    InkRow(
                        "Android doesn't let you?",
                        "It blocks this at first for apps from outside the Play Store. Open this, choose Convoy, then ⋮ at the top, then Allow restricted settings. Then tap Allow above again.",
                        "Open", "restricted_setting", onClick = actions::openAppsList,
                    )
                }
            }
            if (settings.batteryOk) InkRow("Runs in the background", "Battery optimisation is off")
            else InkRow("May be stopped mid-ride", "Battery optimisation is on", "Fix", "battery_fix", red, red, onClick = actions::requestBatteryUnrestricted)
            Switch(
                "Save battery, beta", "Less GPS while you're parked", settings.savePower,
                if (settings.savePower) "It also shares your position less often while no friend has Convoy open, and at 15% lets the screen turn off." else null, actions::setSavePower,
            )
            settings.lastRideBattery?.let { InkRow("Your latest ride used $it", "The whole phone, with whatever else was running, off the charger") }
            InkRow("Phone maker settings", "Xiaomi, Oppo, Vivo and others", "Open", "maker_settings", onClick = actions::openAppSettings)

            InkSection("Your bike")
            InkRow(
                "Bike care", if (care.isEmpty()) "Chain, service, insurance, PUC" else CareText.summary(care), "Open", "bike_care",
                aboutColor = if (care.any { it.level == CareLevel.DUE }) red else ink.muted, onClick = onCare,
            )
            Switch(
                "Fuel range", "How far your tank still goes", settings.fuel,
                if (settings.fuel) "Say what's in the tank at the top of the map, or under More during a ride. You hear at 50 and 20 km, and so do friends who have this on. With your mileage filled in, past rides say how much fuel you used, for your group too." else null, actions::setFuelOn,
            )
            Switch(
                "Odometer readings", "Asked at the start and end of a ride", settings.odometer,
                if (settings.odometer) "Kept with your past rides, where your group can see them." else null, actions::setOdometer,
            )

            InkSection("SOS")
            InkRow("Medical details", settings.medical.summary().ifEmpty { "For friends to pass on. Nothing shared yet." }, "Open", "medical") { medicalOpen = true }
            Switch(
                "Text your SOS", "By SMS, 30 s after you send it. Normal charges apply.", settings.sosTexts,
                if (settings.sosTexts) "With the time and your location, and at once after a crash. Whoever you add below always gets it; friends get it if their phone hasn't by then." else null,
                actions::setSosTexts,
            )
            if (settings.sosTexts) {
                if (phone.isBlank()) InkRow("Friends can't text you yet", "Add your phone number at the top of this page", aboutColor = red)
                InkRow(
                    "Friends in the group",
                    if (settings.friendsWithNumbers.isEmpty()) "None have added their number yet" else "Texted if needed: ${settings.friendsWithNumbers.joinToString(", ")}",
                )
                for (c in settings.sosContacts) {
                    InkRow(c.name.ifBlank { c.number }, if (c.name.isBlank()) "Always texted" else "${c.number}, always texted", "Remove", "sos_remove") { actions.removeSosContact(c) }
                }
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    InkField(newNumber, { newNumber = it.take(20) }, "Always text", "sos_new_number", Modifier.weight(1f), empty = "A number", keyboard = KeyboardOptions(keyboardType = KeyboardType.Phone))
                    InkBar("Add", "sos_add", modifier = Modifier.width(96.dp), height = 76.dp, enabled = newNumber.count { it.isDigit() } >= 3) {
                        actions.addSosContact(SosContact("", newNumber.trim()))
                        newNumber = ""
                    }
                }
                InkWord("Pick from contacts", "sos_pick", onClick = actions::pickSosContact)
                if (!settings.canSendSms) InkRow("Needs permission", "To send texts", "Allow", "allow_sms", red, onClick = actions::allowSms)
            }

            InkSection("Rides")
            InkRow(
                "Past rides", if (pastRides.isNullOrEmpty()) "Saved for the group, with everyone's trail" else RideText.total(pastRides), "Open", "settings_past_rides", onClick = onPastRides,
            )

            InkSection("About")
            VersionRow(update, rideActive, onCheck = actions::checkForUpdate, onUpdate = actions::update)
        }
        if (medicalOpen) MedicalPage(settings.medical, onSave = actions::setMedical, onPickHome = actions::pickHomeContact, onBack = { medicalOpen = false })
        BottomCard(code.takeIf { confirmLeave }, name = { "Leave the group?" }, onDismiss = { confirmLeave = false }, onHeight = {}) { group ->
            val next = Groups.next(Groups.without(groups, group))
            CardHeader(
                "Leave group $group?", "leave_card",
                "You'll stop seeing ${if (next == null) "your" else "these"} friends. " +
                    (next?.let { "${Groups.inWords(it).replaceFirstChar { c -> c.uppercase() }} opens next. " } ?: "") + "Rejoin any time with the code $group.",
                onClose = { confirmLeave = false }, long = true,
            )
            Spacer(Modifier.height(8.dp))
            InkAnswers("Stay", "stay", { confirmLeave = false }, "Leave", "confirm_leave") { confirmLeave = false; onBack(); actions.leaveGroup() }
        }
    }
}

/** This version, and a newer one if there is one. Tapping checks again. */
@Composable
private fun VersionRow(update: UpdateState, rideActive: Boolean, onCheck: () -> Unit, onUpdate: () -> Unit) {
    val title = "Convoy ${BuildConfig.VERSION_NAME}"
    @Composable fun Check(about: String) = InkRow(title, about, "Check", "check_updates", onClick = onCheck)
    @Composable fun Newer(about: String, word: String, aboutColor: androidx.compose.ui.graphics.Color = ink().muted) = InkRow(
        title, if (rideActive) "Update after the ride: updating restarts Convoy" else about, word, "settings_update", enabled = !rideActive, aboutColor = aboutColor, onClick = onUpdate,
    )
    when (update) {
        UpdateState.Unknown -> Check("Tap to look for a newer one")
        UpdateState.Checking -> InkRow(title, "Looking for a newer one…")
        UpdateState.UpToDate -> Check("Up to date")
        UpdateState.CheckFailed -> Check("Couldn't check for updates")
        is UpdateState.Available -> Newer("Convoy ${update.release.version} is out", "Update")
        is UpdateState.Downloading -> InkRow(title, "Downloading Convoy ${update.release.version}, ${percent(update.progress)}%")
        is UpdateState.Ready -> Newer("Convoy ${update.release.version} is downloaded", "Install")
        is UpdateState.Failed -> Newer(update.message, "Retry", ink().word)
    }
}
