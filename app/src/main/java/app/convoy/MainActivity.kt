package app.convoy

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import android.graphics.Color as AndroidColor

// The scrims Android uses behind 3-button navigation by default.
private val LIGHT_SCRIM = AndroidColor.argb(0xe6, 0xFF, 0xFF, 0xFF)
private val DARK_SCRIM = AndroidColor.argb(0x80, 0x1b, 0x1b, 0x1b)

class MainActivity : ComponentActivity() {
    companion object {
        /** From the Join button on a ride invite: start riding as soon as the app opens. */
        const val ACTION_JOIN_RIDE = "app.convoy.action.JOIN_RIDE"
        /** From a fuel notification: show the fuel card. */
        const val ACTION_FUEL = "app.convoy.action.FUEL"
        /** From a friend's SOS: show how to help them ([EXTRA_UID]). */
        const val ACTION_HELP = "app.convoy.action.HELP"
        const val EXTRA_UID = "uid"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handle(intent)
        enableEdgeToEdge()
        setContent {
            val mode by ThemeChoice.mode.collectAsStateWithLifecycle()
            val dark = mode.isDark()
            // Status and navigation bar icons follow the app's theme, not the phone's, so they stay
            // readable when the rider overrides light/dark.
            LaunchedEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(LIGHT_SCRIM, DARK_SCRIM) { dark },
                )
            }
            ConvoyTheme(dark = dark) {
                // Test tags show up as resource ids, so UI automation on a device can find elements.
                Surface(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) { AppRoot() }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_VIEW ->
                if (intent.scheme.equals("geo", ignoreCase = true)) openShared(intent, intent.dataString)
                // A group link: the join screen fills in the code, or the ride screen offers to switch groups.
                else JoinLinks.codeFrom(intent.dataString)?.let { Ride.linkedCode.value = it }
            Intent.ACTION_SEND -> openShared(intent, intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString())
            ACTION_JOIN_RIDE -> joinRide()
            // Not when reopened from the recent apps: that one was dealt with long ago.
            ACTION_FUEL -> if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) Ride.fuelRequested.value = true
            ACTION_HELP -> if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
                SosSiren.stop()
                Ride.helpFor.value = intent.getStringExtra(EXTRA_UID)
            }
        }
    }

    /** A location from another app: the ride screen finds it and offers it to the group. */
    private fun openShared(intent: Intent, location: String?) {
        // Reopened from the recent apps: that one was dealt with long ago.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        Ride.sharedPlace.value = SharedText(location.orEmpty(), title = intent.getStringExtra(Intent.EXTRA_SUBJECT))
        if (Ride.groupCode.value == null) {
            Toast.makeText(this, "Join or start a group first. Then Convoy opens this place.", Toast.LENGTH_LONG).show()
        }
    }

    private fun joinRide() {
        Notifs.clearInvite(this)
        // The ride screen picks this up and starts the ride through the same path as Start ride,
        // so a friend who has never ridden still gets the location permission prompt.
        Ride.joinRequested.value = true
    }
}

@Composable
private fun AppRoot() {
    val code by Ride.groupCode.collectAsStateWithLifecycle()
    val setupError = Ride.setupError
    val current = code
    when {
        setupError != null -> SetupNeededScreen(setupError)
        current == null -> JoinScreen()
        else -> RideScreen(current)
    }
}

/** The app icon, as on the home screen: a white navigation arrow on orange. */
@Composable
private fun AppBadge(size: Int = 72) {
    Box(Modifier.size(size.dp).background(colorResource(R.color.ic_launcher_background), CircleShape)) {
        // The launcher glyph already sits in its safe zone, so it fills the whole badge.
        Icon(painterResource(R.drawable.ic_launcher_foreground), null, tint = Color.White, modifier = Modifier.fillMaxSize())
    }
}

@Composable
fun SetupNeededScreen(message: String) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AppBadge()
        Text("Convoy needs setup", style = MaterialTheme.typography.headlineSmall)
        Text(message, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            "Follow the Firebase steps in the project's README, then rebuild and reinstall the app.",
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** The join screen wired to [Ride]. */
@Composable
private fun JoinScreen() {
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf(Ride.prefs.name) }
    var code by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var namesake by remember { mutableStateOf<Rider?>(null) }
    var takenName by rememberSaveable { mutableStateOf<String?>(null) }
    val authError by Ride.authError.collectAsStateWithLifecycle()

    // Opened from a group link: fill in its code.
    var fromLink by rememberSaveable { mutableStateOf(false) }
    val linked by Ride.linkedCode.collectAsStateWithLifecycle()
    LaunchedEffect(linked) {
        linked?.let {
            code = it
            fromLink = true
            Ride.linkedCode.value = null
        }
    }

    fun run(action: suspend () -> Unit) {
        Ride.prefs.name = Names.clean(name)
        busy = true
        error = null
        scope.launch {
            try {
                action()
            } catch (e: SameName) {
                namesake = e.other
            } catch (e: Exception) {
                error = e.message ?: e.toString()
            } finally {
                busy = false
            }
        }
    }

    JoinContent(
        name = name,
        code = code,
        busy = busy,
        error = error ?: authError,
        onNameChange = { name = it.take(20) },
        onCodeChange = { v ->
            code = v.uppercase().filter { it.isLetterOrDigit() }.take(6)
            fromLink = false
        },
        onCreate = { run { Ride.createGroup() } },
        onJoin = { run { Ride.joinGroup(code) } },
        fromLink = fromLink,
        takenName = takenName,
    )
    namesake?.let { other ->
        SameNameDialog(
            other, now = Ride.now(),
            onMe = { namesake = null; run { Ride.joinGroup(code, thatsMe = true) } },
            onNotMe = { namesake = null; takenName = Names.clean(name) },
            onClose = { namesake = null },
        )
    }
}

/**
 * The join screen as a pure function of its inputs. [fromLink]: [code] came from a group link. [takenName]: a friend in the
 * group has this one, so I'm picking another.
 */
@Composable
fun JoinContent(
    name: String,
    code: String,
    busy: Boolean,
    error: String?,
    onNameChange: (String) -> Unit,
    onCodeChange: (String) -> Unit,
    onCreate: () -> Unit,
    onJoin: () -> Unit,
    fromLink: Boolean = false,
    takenName: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    val taken = takenName != null && Names.clean(name).equals(takenName, ignoreCase = true)
    val nameOk = name.isNotBlank()
    val nameField = remember { BringIntoViewRequester() }
    LaunchedEffect(taken) { if (taken) nameField.bringIntoView() } // from the button at the bottom back up to it
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 32.dp),
    ) {
        AppBadge()
        Spacer(Modifier.height(20.dp))
        Text("Convoy", style = MaterialTheme.typography.displaySmall)
        Spacer(Modifier.height(8.dp))
        Text(
            "Ride together. Call halts, see where everyone is, and share where you're headed.",
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurfaceVariant,
        )
        if (fromLink) {
            Spacer(Modifier.height(20.dp))
            Surface(shape = MaterialTheme.shapes.medium, color = colors.primaryContainer, modifier = Modifier.testTag("link_note")) {
                Text(
                    "You opened a link to group $code. ${if (nameOk) "Tap" else "Enter your name, then tap"} Join group below.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onPrimaryContainer,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
        Spacer(Modifier.height(32.dp))

        OutlinedTextField(
            value = name,
            onValueChange = onNameChange,
            label = { Text("Your name") },
            supportingText = {
                Text(if (taken) "A friend in this group has this name. Add a letter, or use a nickname." else "Friends see this on the map and in alerts")
            },
            isError = taken,
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            modifier = Modifier.fillMaxWidth().bringIntoViewRequester(nameField).testTag("name_input"),
        )
        Spacer(Modifier.height(16.dp))
        // From a link, joining is the point: Join group is the bold button, not Start a new group.
        ProminentButton(
            prominent = !fromLink,
            onClick = onCreate,
            enabled = nameOk && !busy,
            modifier = Modifier.fillMaxWidth().height(56.dp).testTag("create_group"),
        ) {
            Icon(painterResource(Ic.create), null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Start a new group")
        }

        Row(Modifier.fillMaxWidth().padding(vertical = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            HorizontalDivider(Modifier.weight(1f))
            Text(
                "or join friends",
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
            HorizontalDivider(Modifier.weight(1f))
        }

        OutlinedTextField(
            value = code,
            onValueChange = onCodeChange,
            label = { Text("Group code") },
            placeholder = { Text("e.g. K7QX2M") },
            singleLine = true,
            textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 20.sp, letterSpacing = 4.sp),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
            modifier = Modifier.fillMaxWidth().testTag("code_input"),
        )
        Spacer(Modifier.height(12.dp))
        ProminentButton(
            prominent = fromLink,
            onClick = onJoin,
            enabled = nameOk && code.length == 6 && !busy,
            modifier = Modifier.fillMaxWidth().height(56.dp).testTag("join_group"),
        ) {
            Icon(painterResource(Ic.join), null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Join group")
        }

        if (busy) {
            Spacer(Modifier.height(24.dp))
            CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
        }
        error?.let {
            Spacer(Modifier.height(16.dp))
            Text(it, color = colors.error, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** A filled button when [prominent], else a tonal one. */
@Composable
private fun ProminentButton(
    prominent: Boolean,
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    if (prominent) Button(onClick = onClick, enabled = enabled, modifier = modifier, content = content)
    else FilledTonalButton(onClick = onClick, enabled = enabled, modifier = modifier, content = content)
}
