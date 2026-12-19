package app.convoy

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

/**
 * Settings, as a full page over the map. Name changes are saved when you leave the page.
 *
 * @param namesake who else in the group goes by a name
 */
@OptIn(ExperimentalMaterial3Api::class)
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
    namesake: (String) -> Rider? = { null },
) {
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
    val colors = MaterialTheme.colorScheme
    val signals = LocalSignals.current

    fun close() {
        Names.clean(name).takeIf { it.isNotEmpty() && it != settings.name && !taken }?.let(actions::setName)
        phone.trim().takeIf { it != settings.phone }?.let(actions::setPhone)
        onBack()
    }
    BackHandler { close() }

    Surface(Modifier.fillMaxSize().testTag("settings_page"), color = colors.surface) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            PageHeader("Settings", onBack = ::close)
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 24.dp),
            ) {
                Section("You")
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(20) },
                    label = { Text("Your name") },
                    supportingText = {
                        Text(
                            if (taken) "There's already a ${other.name} in this group, so your name stays ${settings.name}."
                            else "Friends see this on the map and in alerts",
                        )
                    },
                    isError = taken,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("my_name"),
                )
                if (taken) {
                    TextButton(onClick = { thatsMe = Names.clean(name) }, modifier = Modifier.padding(horizontal = 16.dp).testTag("name_me")) {
                        Text("That was me, on another phone")
                    }
                }
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it.take(20) },
                    label = { Text("Your phone number") },
                    supportingText = { Text("So friends can call you from Convoy and text you an SOS. Anyone with the group code can see it. Leave it empty to not share it.") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp).testTag("my_phone"),
                )

                Section("Appearance")
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    ThemeMode.entries.forEachIndexed { i, m ->
                        SegmentedButton(
                            selected = settings.theme == m,
                            onClick = { actions.setTheme(m) },
                            shape = SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size),
                            modifier = Modifier.testTag("theme_${m.name}"),
                        ) { Text(m.label) }
                    }
                }
                Text(
                    if (settings.theme == ThemeMode.SYSTEM) "Follows your phone's light/dark setting"
                    else "Always ${settings.theme.label.lowercase()}, whatever your phone is set to",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )

                Section("Map")
                if (settings.googleAvailable) {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        MapProvider.entries.forEachIndexed { i, p ->
                            SegmentedButton(
                                selected = settings.preferredMap == p,
                                onClick = { actions.chooseMap(p) },
                                shape = SegmentedButtonDefaults.itemShape(i, MapProvider.entries.size),
                                modifier = Modifier.testTag("map_${p.name}"),
                            ) { Text(p.label) }
                        }
                    }
                    if (settings.googleFailed && settings.preferredMap == MapProvider.GOOGLE) {
                        Text(
                            "Google Maps didn't load, so OpenFreeMap is showing. Tap Google Maps to try again.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.error,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                } else {
                    Row_(Ic.map, "OpenFreeMap", "Google Maps needs an API key in the build (see README)")
                }
                SwitchRow_(
                    Ic.map, "Ride trails",
                    "Each rider's path on the map in their colour, so you can see who took a different road",
                    settings.showTrails, actions::setShowTrails,
                )
                SwitchRow_(
                    Ic.bike, "Two-wheeler routing",
                    "Google Maps navigation and arrival times use motorcycle routes where they can",
                    settings.twoWheeler, actions::setTwoWheeler,
                )
                SwitchRow_(
                    Ic.waiting, "Arrival times",
                    "When you and your friends reach the destination or regroup point. Google or OpenStreetMap works them out from " +
                        "your positions, without names.",
                    settings.arrivalTimes, actions::setArrivalTimes,
                )

                Section("During a ride")
                SwitchRow_(
                    Ic.halt, "Floating HALT button",
                    "Floats over Google Maps. Press and hold it to call a halt.",
                    settings.bubble, actions::setBubble,
                )
                if (settings.bubble && !settings.canOverlay) {
                    Row_(
                        Ic.layers, "Needs permission", "Allow Convoy to display over other apps",
                        trailing = { FilledTonalButton(onClick = actions::openOverlaySettings) { Text("Allow") } },
                    )
                }
                SwitchRow_(
                    Ic.talk, "Hold to talk",
                    if (settings.talk) "Hold the blue button next to HALT and say something. It plays in your friends' helmets, and what they say in yours."
                    else "Off: there's no button, and you don't hear what friends say. They see that.",
                    settings.talk, actions::setTalk,
                )
                SwitchRow_(
                    Ic.of(Reason.BREAK), "Break reminder",
                    if (settings.breakEveryMin > 0) "Says so once you've been on the road this long without stopping for 10 minutes, then every half hour"
                    else "Reminds you to stop after a long stretch on the road",
                    settings.breakEveryMin > 0,
                ) { on -> actions.setBreakEvery(if (on) BreakText.DEFAULT_MIN else 0) }
                if (settings.breakEveryMin > 0) {
                    Row(Modifier.padding(start = 56.dp, end = 16.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (min in BreakText.CHOICES) {
                            FilterChip(
                                selected = settings.breakEveryMin == min,
                                onClick = { actions.setBreakEvery(min) },
                                label = { Text(BreakText.hours(min * 60_000L)) },
                                modifier = Modifier.testTag("break_$min"),
                            )
                        }
                    }
                }
                SwitchRow_(
                    Ic.of(Reason.SOS), "Crash detection (beta)",
                    "After a hard jolt at speed and no movement, Convoy counts down 30 seconds out loud, then sends your group an SOS",
                    settings.crashDetection, actions::setCrashDetection,
                )
                if (settings.crashDetection) {
                    Text(
                        buildString {
                            append("A crash here is a jolt of ${"%.1f".format(settings.crashThresholdG)} g or more at 25+ km/h, then 20 seconds without riding on.")
                            if (settings.strongestJoltG > 0) append(" Strongest jolt on your latest ride: ${"%.1f".format(settings.strongestJoltG)} g.")
                            if (!settings.canOverlay) append(" Allow Convoy to display over other apps so the countdown shows over Google Maps.")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(start = 56.dp, end = 16.dp, bottom = 8.dp).testTag("crash_detection_info"),
                    )
                }
                SwitchRow_(
                    Ic.intercom, "Halt from your intercom (beta)",
                    "Press pause, then play, about a second apart. Convoy pauses your music, counts down 5 seconds out loud, " +
                        "then calls a halt. Press play to cancel.",
                    settings.intercomHalt, actions::setIntercomHalt,
                )
                if (settings.intercomHalt && settings.mediaAccess) {
                    Text(
                        buildString {
                            append("Works with or without music. With no music app open, pressing once tells you where everyone is ")
                            append("instead of starting music. Intercoms differ, so try it at home first.")
                            if (settings.intercomLatest.isNotEmpty()) append(" Latest noticed: ${settings.intercomLatest}.")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(start = 56.dp, end = 16.dp, bottom = 8.dp).testTag("intercom_info"),
                    )
                }
                if (settings.intercomHalt && !settings.mediaAccess) {
                    Row_(
                        Ic.layers, "Needs notification access",
                        "It's how Android lets Convoy see whether your music is playing or paused. Android will warn that it also opens " +
                            "your notifications. Convoy is set up not to receive any.",
                        iconTint = colors.error,
                        trailing = {
                            FilledTonalButton(onClick = actions::allowMediaAccess, modifier = Modifier.testTag("allow_media")) { Text("Allow") }
                        },
                    )
                    if (Build.VERSION.SDK_INT >= 33) {
                        Row_(
                            Ic.settings, "Android doesn't let you?",
                            "It blocks this at first for apps from outside the Play Store. Once it has said so, tap here, choose " +
                                "Convoy, then ⋮ at the top, then Allow restricted settings. Then tap Allow above again.",
                            onClick = actions::openAppsList, tag = "restricted_setting",
                        )
                    }
                }
                SwitchRow_(
                    Ic.volume, "Turn up the volume for halts",
                    if (settings.loudHalts) {
                        "Also for an SOS, a possible crash or a friend who has stopped. Your volume comes back afterwards."
                    } else {
                        "Off: halts play at your phone's volume. With media volume at zero you won't hear the words, not even for an SOS."
                    },
                    settings.loudHalts, actions::setLoudHalts,
                )
                if (settings.batteryOk) {
                    Row_(Ic.battery, "Runs in the background", "Battery optimisation is off for Convoy", iconTint = signals.go)
                } else {
                    Row_(
                        Ic.batteryLow, "May be stopped mid-ride", "Battery optimisation is on for Convoy",
                        iconTint = colors.error,
                        trailing = { FilledTonalButton(onClick = actions::requestBatteryUnrestricted) { Text("Fix") } },
                    )
                }
                SwitchRow_(
                    Ic.battery, "Save battery (beta)",
                    "Uses GPS less while you're parked, and shares your position less often while no friend has Convoy open. " +
                        "At 15% it also lets the screen turn off.",
                    settings.savePower, actions::setSavePower,
                )
                settings.lastRideBattery?.let { Row_(Ic.battery, "Your latest ride used $it", "The whole phone, with whatever else was running, off the charger") }
                Row_(
                    Ic.settings, "Phone maker settings", "Autostart and battery options on Xiaomi, Oppo, Vivo…",
                    onClick = actions::openAppSettings,
                )

                Section("Your bike")
                Row_(
                    Ic.care, "Bike care", CareText.summary(care),
                    iconTint = if (care.any { it.level == CareLevel.DUE }) colors.error else colors.onSurfaceVariant,
                    onClick = onCare, tag = "bike_care",
                )
                SwitchRow_(
                    Ic.of(Reason.FUEL), "Fuel range",
                    if (settings.fuel) "Tap the petrol pump at the bottom of the map and say what's in the tank. You hear at 50 and 20 km, and so do friends who have this on."
                    else "Counts down how far your tank still goes, and warns you when yours or a friend's gets low",
                    settings.fuel, actions::setFuelOn,
                )
                SwitchRow_(
                    Ic.odometer, "Odometer readings",
                    "Asks for it at the start and end of each ride and keeps it with your past rides, where your group can see it",
                    settings.odometer, actions::setOdometer,
                )

                Section("SOS")
                Row_(
                    Ic.medical, "Medical details",
                    settings.medical.summary().ifEmpty { "Blood group, allergies and who to ring at home, for friends to pass on. Nothing shared yet." },
                    onClick = { medicalOpen = true }, tag = "medical",
                )
                SwitchRow_(
                    Ic.person, "Text your SOS",
                    "From your SIM, with the time and your location. People you add below get it every time: 30 seconds after you send it, " +
                        "so you can still cancel, or at once after a crash. Friends get it if their phone hasn't by then. Normal SMS charges apply.",
                    settings.sosTexts, actions::setSosTexts,
                )
                if (settings.sosTexts) {
                    if (phone.isBlank()) Row_(Ic.call, "Friends can't text you yet", "Add your phone number at the top of this page")
                    Row_(
                        Ic.regroup, "Friends in the group",
                        if (settings.friendsWithNumbers.isEmpty()) "None have added their number yet"
                        else "Texted if needed: ${settings.friendsWithNumbers.joinToString(", ")}",
                    )
                    for (c in settings.sosContacts) {
                        Row_(
                            Ic.person, c.name.ifBlank { c.number }, if (c.name.isBlank()) "Always texted" else "${c.number} · always texted",
                            trailing = {
                                IconButton(onClick = { actions.removeSosContact(c) }, modifier = Modifier.testTag("sos_remove")) {
                                    Icon(painterResource(Ic.close), "Remove")
                                }
                            },
                        )
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = newNumber,
                            onValueChange = { newNumber = it.take(20) },
                            label = { Text("Always text (family, anyone)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                            modifier = Modifier.weight(1f).testTag("sos_new_number"),
                        )
                        Spacer(Modifier.width(8.dp))
                        FilledTonalButton(
                            onClick = {
                                actions.addSosContact(SosContact("", newNumber.trim()))
                                newNumber = ""
                            },
                            enabled = newNumber.count { it.isDigit() } >= 3,
                            modifier = Modifier.testTag("sos_add"),
                        ) { Text("Add") }
                    }
                    TextButton(onClick = actions::pickSosContact, modifier = Modifier.padding(start = 8.dp).testTag("sos_pick")) {
                        Icon(painterResource(Ic.person), null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Pick from contacts")
                    }
                    if (!settings.canSendSms) {
                        Row_(
                            Ic.layers, "Needs permission", "Allow Convoy to send texts",
                            iconTint = colors.error,
                            trailing = { FilledTonalButton(onClick = actions::allowSms, modifier = Modifier.testTag("allow_sms")) { Text("Allow") } },
                        )
                    }
                }

                Section("Group")
                Row_(
                    Ic.share, "Group code $code", "Share it so friends can join",
                    onClick = actions::shareCode,
                )
                Row_(
                    Ic.leave, "Leave group", "You can rejoin later with the code",
                    iconTint = colors.error, titleColor = colors.error,
                    onClick = { confirmLeave = true },
                    tag = "leave_group",
                )

                Section("Rides")
                Row_(
                    Ic.history, "Past rides",
                    if (pastRides.isNullOrEmpty()) "Rides you end are saved for the group, with everyone's trail" else RideText.total(pastRides),
                    onClick = onPastRides, tag = "settings_past_rides",
                )

                Section("About")
                VersionRow(update, rideActive, onCheck = actions::checkForUpdate, onUpdate = actions::update)
            }
        }
    }

    if (medicalOpen) MedicalPage(settings.medical, onSave = actions::setMedical, onPickHome = actions::pickHomeContact, onBack = { medicalOpen = false })

    if (confirmLeave) {
        AlertDialog(
            modifier = DialogTags,
            onDismissRequest = { confirmLeave = false },
            icon = { Icon(painterResource(Ic.leave), null) },
            title = { Text("Leave group $code?") },
            text = { Text("You'll stop seeing your friends. Rejoin any time with the code $code.") },
            confirmButton = {
                TextButton(
                    onClick = { confirmLeave = false; onBack(); actions.leaveGroup() },
                    colors = ButtonDefaults.textButtonColors(contentColor = colors.error),
                    modifier = Modifier.testTag("confirm_leave"),
                ) { Text("Leave") }
            },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Stay") } },
        )
    }
}

/** This version, and a newer one if there is one. Tapping checks again. */
@Composable
private fun VersionRow(update: UpdateState, rideActive: Boolean, onCheck: () -> Unit, onUpdate: () -> Unit) {
    val title = "Convoy ${BuildConfig.VERSION_NAME}"
    val newer = MaterialTheme.colorScheme.primary
    fun action(label: String): @Composable () -> Unit = {
        FilledTonalButton(onClick = onUpdate, enabled = !rideActive, modifier = Modifier.testTag("settings_update")) { Text(label) }
    }
    val afterRide = "Update after the ride: updating restarts Convoy"
    when (update) {
        UpdateState.Unknown -> Row_(Ic.update, title, "Tap to check for updates", onClick = onCheck, tag = "check_updates")
        UpdateState.Checking -> Row_(
            Ic.update, title, "Checking for updates…",
            trailing = { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) },
        )
        UpdateState.UpToDate -> Row_(Ic.update, title, "Up to date", onClick = onCheck, tag = "check_updates")
        UpdateState.CheckFailed -> Row_(
            Ic.update, title, "Couldn't check for updates. Tap to try again.", onClick = onCheck, tag = "check_updates",
        )
        is UpdateState.Available -> Row_(
            Ic.update, title, if (rideActive) afterRide else "Convoy ${update.release.version} is out",
            iconTint = newer, trailing = action("Update"),
        )
        is UpdateState.Downloading -> Row_(
            Ic.update, title, "Downloading Convoy ${update.release.version}… ${percent(update.progress)}%", iconTint = newer,
        )
        is UpdateState.Ready -> Row_(
            Ic.update, title, if (rideActive) afterRide else "Convoy ${update.release.version} is downloaded",
            iconTint = newer, trailing = action("Install"),
        )
        is UpdateState.Failed -> Row_(Ic.update, title, update.message, iconTint = MaterialTheme.colorScheme.error, trailing = action("Retry"))
    }
}

/** Back arrow + title, used by the full-screen pages. */
@Composable
fun PageHeader(title: String, onBack: () -> Unit, content: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, modifier = Modifier.testTag("back")) {
            Icon(painterResource(Ic.back), "Back")
        }
        Spacer(Modifier.width(4.dp))
        if (content != null) content() else Text(title, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun Section(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp),
    )
}

@Composable
private fun Row_(
    @DrawableRes icon: Int,
    title: String,
    subtitle: String,
    iconTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    onClick: (() -> Unit)? = null,
    tag: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val modifier = if (tag != null) Modifier.testTag(tag) else Modifier
    val leading: @Composable () -> Unit = { Icon(painterResource(icon), null, tint = iconTint, modifier = Modifier.size(24.dp)) }
    val supporting: @Composable () -> Unit = { Text(subtitle) }
    val colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    if (onClick != null) {
        ListItem(
            onClick = onClick, modifier = modifier, leadingContent = leading, trailingContent = trailing,
            supportingContent = supporting, colors = colors,
        ) { Text(title, color = titleColor) }
    } else {
        ListItem(
            modifier = modifier, leadingContent = leading, trailingContent = trailing,
            supportingContent = supporting, colors = colors,
        ) { Text(title, color = titleColor) }
    }
}

/** A row that toggles as a whole; the switch just shows the state. */
@Composable
internal fun SwitchRow_(@DrawableRes icon: Int, title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        checked = checked,
        onCheckedChange = onChange,
        leadingContent = {
            Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
        },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        supportingContent = { Text(subtitle) },
        colors = ListItemDefaults.colors(
            containerColor = Color.Transparent,
            // "On" rows look like "off" rows; the switch alone shows the state.
            selectedContainerColor = Color.Transparent,
            selectedContentColor = MaterialTheme.colorScheme.onSurface,
            selectedLeadingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            selectedSupportingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    ) { Text(title) }
}
