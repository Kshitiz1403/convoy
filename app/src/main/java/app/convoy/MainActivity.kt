package app.convoy

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleJoin(intent)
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
        handleJoin(intent)
    }

    private fun handleJoin(intent: Intent?) {
        if (intent?.action != ACTION_JOIN_RIDE) return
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
    val authError by Ride.authError.collectAsStateWithLifecycle()

    fun run(action: suspend () -> Unit) {
        Ride.prefs.name = name.trim()
        busy = true
        error = null
        scope.launch {
            try {
                action()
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
        onCodeChange = { v -> code = v.uppercase().filter { it.isLetterOrDigit() }.take(6) },
        onCreate = { run { Ride.createGroup() } },
        onJoin = { run { Ride.joinGroup(code) } },
    )
}

/** The join screen as a pure function of its inputs. */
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
) {
    val colors = MaterialTheme.colorScheme
    val nameOk = name.isNotBlank()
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
        Spacer(Modifier.height(32.dp))

        OutlinedTextField(
            value = name,
            onValueChange = onNameChange,
            label = { Text("Your name") },
            supportingText = { Text("Friends see this on the map and in alerts") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            modifier = Modifier.fillMaxWidth().testTag("name_input"),
        )
        Spacer(Modifier.height(16.dp))
        Button(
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
        FilledTonalButton(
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
