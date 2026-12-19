package app.convoy

import androidx.annotation.DrawableRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/*
 * Convoy's look: Material 3 with a road-sign blue brand colour, plus three signal colours that
 * keep their meaning everywhere: red = halt, green = go/riding, amber = regroup.
 * Light and dark schemes follow the phone's setting.
 */

private val Light = lightColorScheme(
    primary = Color(0xFF1B5EBF), onPrimary = Color.White,
    primaryContainer = Color(0xFFD8E2FF), onPrimaryContainer = Color(0xFF001A43),
    secondary = Color(0xFF565E71), onSecondary = Color.White,
    secondaryContainer = Color(0xFFDAE2F9), onSecondaryContainer = Color(0xFF131C2B),
    tertiary = Color(0xFF8A5100), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFDCBE), onTertiaryContainer = Color(0xFF2C1600),
    error = Color(0xFFBA1A1A), onError = Color.White,
    errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF410002),
    background = Color(0xFFF9F9FF), onBackground = Color(0xFF191C20),
    surface = Color(0xFFF9F9FF), onSurface = Color(0xFF191C20),
    surfaceVariant = Color(0xFFE1E2EC), onSurfaceVariant = Color(0xFF44474F),
    outline = Color(0xFF757780), outlineVariant = Color(0xFFC5C6D0),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF3F3FA),
    surfaceContainer = Color(0xFFEDEDF4), surfaceContainerHigh = Color(0xFFE7E8EE),
    surfaceContainerHighest = Color(0xFFE2E2E9),
    inverseSurface = Color(0xFF2E3036), inverseOnSurface = Color(0xFFF0F0F7), inversePrimary = Color(0xFFADC6FF),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFADC6FF), onPrimary = Color(0xFF002E6A),
    primaryContainer = Color(0xFF004494), onPrimaryContainer = Color(0xFFD8E2FF),
    secondary = Color(0xFFBEC6DC), onSecondary = Color(0xFF283141),
    secondaryContainer = Color(0xFF3E4759), onSecondaryContainer = Color(0xFFDAE2F9),
    tertiary = Color(0xFFFFB870), onTertiary = Color(0xFF4A2800),
    tertiaryContainer = Color(0xFF693C00), onTertiaryContainer = Color(0xFFFFDCBE),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF111318), onBackground = Color(0xFFE2E2E9),
    surface = Color(0xFF111318), onSurface = Color(0xFFE2E2E9),
    surfaceVariant = Color(0xFF44474F), onSurfaceVariant = Color(0xFFC5C6D0),
    outline = Color(0xFF8F9099), outlineVariant = Color(0xFF44474F),
    surfaceContainerLowest = Color(0xFF0C0E13), surfaceContainerLow = Color(0xFF191C20),
    surfaceContainer = Color(0xFF1D2024), surfaceContainerHigh = Color(0xFF282A2F),
    surfaceContainerHighest = Color(0xFF33353A),
    inverseSurface = Color(0xFFE2E2E9), inverseOnSurface = Color(0xFF2E3036), inversePrimary = Color(0xFF1B5EBF),
)

/** Signal colours with fixed meaning; vivid in both themes so they read in sunlight. */
@Immutable
data class Signals(
    val halt: Color,
    val onHalt: Color,
    val haltContainer: Color,
    val onHaltContainer: Color,
    val go: Color,
    val onGo: Color,
    val regroup: Color,
    val onRegroup: Color,
)

private val LightSignals = Signals(
    halt = Color(0xFFD32F2F), onHalt = Color.White,
    haltContainer = Color(0xFFFFDAD6), onHaltContainer = Color(0xFF5F0003),
    go = Color(0xFF1E7B34), onGo = Color.White,
    regroup = Color(0xFFE07A00), onRegroup = Color.White,
)

private val DarkSignals = Signals(
    halt = Color(0xFFE53935), onHalt = Color.White,
    haltContainer = Color(0xFF7A1F1C), onHaltContainer = Color(0xFFFFDAD6),
    go = Color(0xFF2E9447), onGo = Color.White,
    regroup = Color(0xFFF29111), onRegroup = Color(0xFF2C1600),
)

val LocalSignals = staticCompositionLocalOf { LightSignals }

/** Whether the app is drawing dark, after the rider's override. Read this, not isSystemInDarkTheme(). */
val LocalDarkTheme = staticCompositionLocalOf { false }

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
}

@Composable
fun ThemeMode.isDark(): Boolean = when (this) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

/** The rider's light/dark choice; "System" follows the phone. */
object ThemeChoice {
    private var prefs: Prefs? = null
    private val _mode = MutableStateFlow(ThemeMode.SYSTEM)
    val mode: StateFlow<ThemeMode> = _mode.asStateFlow()

    fun init(prefs: Prefs) {
        this.prefs = prefs
        _mode.value = ThemeMode.entries.firstOrNull { it.name == prefs.theme } ?: ThemeMode.SYSTEM
    }

    fun choose(mode: ThemeMode) {
        prefs?.theme = mode.name
        _mode.value = mode
    }
}

private val ConvoyShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

private val ConvoyType = Typography().run {
    copy(
        displaySmall = displaySmall.copy(fontWeight = FontWeight.Black),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.Bold),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.Bold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

@Composable
fun ConvoyTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalSignals provides if (dark) DarkSignals else LightSignals,
        LocalDarkTheme provides dark,
    ) {
        MaterialTheme(
            colorScheme = if (dark) Dark else Light,
            shapes = ConvoyShapes,
            typography = ConvoyType,
            content = content,
        )
    }
}

/** The app's icons (Material Symbols Rounded, in res/drawable). */
object Ic {
    @DrawableRes val search = R.drawable.ic_search
    @DrawableRes val settings = R.drawable.ic_settings
    @DrawableRes val share = R.drawable.ic_share
    @DrawableRes val myLocation = R.drawable.ic_my_location
    @DrawableRes val fitAll = R.drawable.ic_zoom_out_map
    @DrawableRes val halt = R.drawable.ic_front_hand
    @DrawableRes val navigate = R.drawable.ic_navigation
    @DrawableRes val flag = R.drawable.ic_flag
    @DrawableRes val regroup = R.drawable.ic_groups
    @DrawableRes val odometer = R.drawable.ic_speed
    @DrawableRes val route = R.drawable.ic_route
    @DrawableRes val add = R.drawable.ic_add
    @DrawableRes val skip = R.drawable.ic_skip_next
    @DrawableRes val undo = R.drawable.ic_undo
    @DrawableRes val drag = R.drawable.ic_drag_handle
    @DrawableRes val up = R.drawable.ic_arrow_up
    @DrawableRes val down = R.drawable.ic_arrow_down
    @DrawableRes val bike = R.drawable.ic_two_wheeler
    @DrawableRes val batteryLow = R.drawable.ic_battery_alert
    @DrawableRes val battery = R.drawable.ic_battery_saver
    @DrawableRes val offline = R.drawable.ic_cloud_off
    @DrawableRes val close = R.drawable.ic_close
    @DrawableRes val check = R.drawable.ic_check
    @DrawableRes val waiting = R.drawable.ic_schedule
    @DrawableRes val leave = R.drawable.ic_logout
    @DrawableRes val back = R.drawable.ic_arrow_back
    @DrawableRes val map = R.drawable.ic_map
    @DrawableRes val create = R.drawable.ic_group_add
    @DrawableRes val join = R.drawable.ic_login
    @DrawableRes val start = R.drawable.ic_play_arrow
    @DrawableRes val stop = R.drawable.ic_stop
    @DrawableRes val pin = R.drawable.ic_pin_drop
    @DrawableRes val copy = R.drawable.ic_content_copy
    @DrawableRes val delete = R.drawable.ic_delete
    @DrawableRes val edit = R.drawable.ic_edit
    @DrawableRes val place = R.drawable.ic_location_on
    @DrawableRes val layers = R.drawable.ic_layers
    @DrawableRes val update = R.drawable.ic_download
    @DrawableRes val history = R.drawable.ic_history
    @DrawableRes val person = R.drawable.ic_person
    @DrawableRes val call = R.drawable.ic_call
    @DrawableRes val medical = R.drawable.ic_medical
    @DrawableRes val family = R.drawable.ic_family
    @DrawableRes val talk = R.drawable.ic_mic
    @DrawableRes val care = R.drawable.ic_care
    @DrawableRes val trophy = R.drawable.ic_trophy
    @DrawableRes val intercom = R.drawable.ic_headset_mic
    @DrawableRes val volume = R.drawable.ic_volume_up

    @DrawableRes fun of(reason: Reason): Int = when (reason) {
        Reason.HALT -> R.drawable.ic_front_hand
        Reason.FUEL -> R.drawable.ic_local_gas_station
        Reason.BREAK -> R.drawable.ic_local_cafe
        Reason.ISSUE -> R.drawable.ic_build
        Reason.SOS -> R.drawable.ic_sos
    }

    @DrawableRes fun of(call: RoadCall): Int = when (call) {
        RoadCall.SLOW -> R.drawable.ic_slow_down
        RoadCall.WAIT -> R.drawable.ic_schedule
        RoadCall.ROAD -> R.drawable.ic_warning
        RoadCall.POLICE -> R.drawable.ic_shield
    }
}
