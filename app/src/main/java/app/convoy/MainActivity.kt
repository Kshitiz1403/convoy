package app.convoy

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Color(0xFF1565C0),
                    secondaryContainer = Color(0xFFE3EAF5),
                    error = Color(0xFFD50000),
                )
            ) {
                Surface(Modifier.fillMaxSize()) { AppRoot() }
            }
        }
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
private fun SetupNeededScreen(message: String) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Convoy needs setup", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(message)
        Text("Follow the Firebase steps in the project's README, then rebuild and reinstall the app.")
    }
}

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

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Convoy", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
        Text("Ride together: call halts, see where everyone is, share where you're headed.")

        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(20) },
            label = { Text("Your name") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            modifier = Modifier.fillMaxWidth(),
        )
        val nameOk = name.isNotBlank()

        Button(
            onClick = { run { Ride.createGroup() } },
            enabled = nameOk && !busy,
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) { Text("Create a new group") }

        Text("…or join your friends' group", style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(
            value = code,
            onValueChange = { v -> code = v.uppercase().filter { it.isLetterOrDigit() }.take(6) },
            label = { Text("6-letter group code") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(
            onClick = { run { Ride.joinGroup(code) } },
            enabled = nameOk && code.length == 6 && !busy,
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) { Text("Join group") }

        if (busy) CircularProgressIndicator()
        (error ?: authError)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}
