package app.convoy

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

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
        /** From an invite: open its group ([EXTRA_CODE]). */
        const val ACTION_GROUP = "app.convoy.action.GROUP"
        const val EXTRA_CODE = "code"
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
            // Not when reopened from the recent apps either: a ride mustn't start by itself.
            ACTION_JOIN_RIDE -> if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) joinRide(intent.getStringExtra(EXTRA_CODE))
            ACTION_GROUP -> if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
                intent.getStringExtra(EXTRA_CODE)?.let(::openGroup)
            }
            // Not when reopened from the recent apps: that one was dealt with long ago.
            ACTION_FUEL -> if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) Ride.fuelRequested.value = true
            ACTION_HELP -> if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
                SosSiren.stop()
                intent.getStringExtra(EXTRA_UID)?.let { Ride.helpIn(intent.getStringExtra(EXTRA_CODE), it) }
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

    /** False if it can't be opened now, and why has been said. */
    private fun openGroup(code: String): Boolean {
        if (Ride.openGroup(code)) return true
        if (Ride.rideActive.value) Toast.makeText(this, "You're riding with another group. End that ride first.", Toast.LENGTH_LONG).show()
        return false
    }

    /** [code]: the group that's riding, which isn't always the one that's open. */
    private fun joinRide(code: String?) {
        if (code != null && !openGroup(code)) return
        Notifs.clearInvites(this)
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

@Composable
fun SetupNeededScreen(message: String) = InkPage("setup_page") {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = LocalInkSizes.current.side, vertical = 48.dp)) {
        InkHeading("Convoy needs setup", "setup_title")
        InkNote(message, Modifier.padding(top = 14.dp), color = ink().ink)
        InkNote("Follow the Firebase steps in the project's README, then rebuild and reinstall the app.", Modifier.padding(top = 14.dp))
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
    var sameName by remember { mutableStateOf<SameName?>(null) }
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
                sameName = e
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
        onNameChange = { name = it.take(Names.MAX) },
        onCodeChange = { v ->
            code = v.uppercase().filter { it.isLetterOrDigit() }.take(6)
            fromLink = false
        },
        onCreate = { run { Ride.createGroup() } },
        onJoin = { run { Ride.joinGroup(code) } },
        fromLink = fromLink,
    )
    BottomCard(sameName, name = { "Is that you?" }, onDismiss = { sameName = null }, onHeight = {}) { same ->
        SameNameCard(
            same.other, typed = name, now = Ride.now(),
            onMe = { sameName = null; run { Ride.joinGroup(code, thatsMe = true) } },
            onPicked = { new -> sameName = null; name = new; run { Ride.joinGroup(code) } },
            onClose = { sameName = null },
        )
    }
}

/** The join screen as a pure function of its inputs. [fromLink]: [code] came from a group link. */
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
) {
    val ink = ink()
    val nameOk = name.isNotBlank()
    // One thing to do: with a code that's joining, without one it's starting a group.
    val joining = code.isNotEmpty()
    InkPage("join_page", foot = {
        if (joining) InkBar(if (busy) "One moment…" else "Join group", "join_group", Bar.MAIN, enabled = nameOk && code.length == 6 && !busy, onClick = onJoin)
        else InkBar(if (busy) "One moment…" else "Start a new group", "create_group", Bar.MAIN, enabled = nameOk && !busy, onClick = onCreate)
    }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = LocalInkSizes.current.side).padding(top = 48.dp, bottom = 40.dp)) {
            InkHeading("Convoy", "join_title")
            InkNote("Ride together. Call halts, see where everyone is, and share where you're headed.", Modifier.padding(top = 14.dp, bottom = 30.dp))
            InkField(
                name, onNameChange, "Your name, as friends see it", "name_input", empty = "Asha",
                keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
            )
            Spacer(Modifier.height(10.dp))
            InkField(
                code, onCodeChange, if (joining) "Group code" else "Group code, if you have one", "code_input", empty = "6 letters", spacing = 0.06.em,
                keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done), onDone = { if (joining && nameOk && code.length == 6 && !busy) onJoin() },
                trailing = if (!joining) null else ({
                    Box(Modifier.size(56.dp).clip(CircleShape).clickable(role = Role.Button) { onCodeChange("") }.testTag("code_clear"), contentAlignment = Alignment.Center) {
                        Icon(painterResource(Ic.close), "Clear", tint = ink.ink, modifier = Modifier.size(24.dp))
                    }
                }),
            )
            if (fromLink) InkNote(
                if (nameOk) "From the link you opened." else "From the link you opened. Enter your name to join.", Modifier.padding(top = 10.dp).testTag("link_note"),
            )
            error?.let { InkNote(it, Modifier.padding(top = 10.dp).testTag("join_error"), color = ink.word) }
        }
    }
}
