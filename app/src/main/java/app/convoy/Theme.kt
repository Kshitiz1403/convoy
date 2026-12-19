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
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/*
 * Convoy's look, "Ink": black on white, white on black at night, and one red that only means halt. Geist for everything,
 * and words rather than icons. Light and dark follow the phone.
 */

private val White = Color(0xFFFFFFFF)
private val Black = Color(0xFF000000)
private val RedWord = Color(0xFFD3221A)
private val RedWordDark = Color(0xFFFF5A50)

private val Light = lightColorScheme(
    primary = Black, onPrimary = White,
    primaryContainer = Color(0xFFE6E6E6), onPrimaryContainer = Black,
    secondary = Black, onSecondary = White,
    secondaryContainer = Color(0xFFF1F1F1), onSecondaryContainer = Black,
    tertiary = Black, onTertiary = White,
    tertiaryContainer = Color(0xFFF1F1F1), onTertiaryContainer = Black,
    error = RedWord, onError = White,
    errorContainer = Color(0xFFF1F1F1), onErrorContainer = Black,
    background = White, onBackground = Black,
    surface = White, onSurface = Black,
    surfaceVariant = Color(0xFFF1F1F1), onSurfaceVariant = Color(0xFF636363),
    outline = Color(0xFF8C8C8C), outlineVariant = Color(0xFFD9D9D9),
    surfaceContainerLowest = White, surfaceContainerLow = Color(0xFFF8F8F8),
    surfaceContainer = Color(0xFFF4F4F4), surfaceContainerHigh = Color(0xFFF1F1F1),
    surfaceContainerHighest = Color(0xFFE6E6E6),
    inverseSurface = Black, inverseOnSurface = White, inversePrimary = White,
)

private val Dark = darkColorScheme(
    primary = White, onPrimary = Black,
    primaryContainer = Color(0xFF333333), onPrimaryContainer = White,
    secondary = White, onSecondary = Black,
    secondaryContainer = Color(0xFF1E1E1E), onSecondaryContainer = White,
    tertiary = White, onTertiary = Black,
    tertiaryContainer = Color(0xFF1E1E1E), onTertiaryContainer = White,
    error = RedWordDark, onError = Black,
    errorContainer = Color(0xFF1E1E1E), onErrorContainer = White,
    background = Black, onBackground = White,
    surface = Black, onSurface = White,
    surfaceVariant = Color(0xFF1E1E1E), onSurfaceVariant = Color(0xFF9C9C9C),
    outline = Color(0xFF7A7A7A), outlineVariant = Color(0xFF333333),
    surfaceContainerLowest = Black, surfaceContainerLow = Color(0xFF101010),
    surfaceContainer = Color(0xFF161616), surfaceContainerHigh = Color(0xFF1E1E1E),
    surfaceContainerHighest = Color(0xFF2A2A2A),
    inverseSurface = White, inverseOnSurface = Black, inversePrimary = Black,
)

/** What the riding screens and the map are drawn with. A friend's halt swaps it for the red one. */
@Immutable
data class Ink(
    val land: Color,
    val ink: Color,
    val muted: Color,
    /** Behind the quiet buttons. */
    val tint: Color,
    /** On top of that: how far along something is. */
    val fill: Color,
    /** The Halt bar, and what's on it. */
    val halt: Color,
    val onHalt: Color,
    /** The reasons for a halt, as words. */
    val word: Color,
) {
    companion object {
        private val light = Ink(White, Black, Color(0xFF6B6B6B), Color(0xFFF1F1F1), Color(0xFFDFDFDF), Color(0xFFE0291F), White, RedWord)
        private val dark = Ink(Black, White, Color(0xFF9C9C9C), Color(0xFF1E1E1E), Color(0xFF383838), Color(0xFFE5342A), White, RedWordDark)
        private val alarm = Ink(RedWord, White, White, Color(0xFFA91B15), Color(0xFF8E1510), White, Color(0xFFC91D16), White)
        private val alarmDark = Ink(Color(0xFFA01710), White, White, Color(0xFF80120D), Color(0xFF660E0A), White, Color(0xFFA01710), White)

        fun of(dark: Boolean, alarm: Boolean): Ink = if (alarm) { if (dark) alarmDark else this.alarm } else { if (dark) this.dark else light }
    }
}

/** The colours for what's on the map right now: see [LocalMapAlarm]. */
@Composable
fun ink(): Ink = Ink.of(LocalDarkTheme.current, LocalMapAlarm.current)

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

@OptIn(ExperimentalTextApi::class)
private fun geist(weight: Int) = Font(R.font.geist, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))

/** Geist, by Vercel and Basement Studio (SIL Open Font License, in assets/geist-license.txt). One file, every weight. */
val Geist = FontFamily(listOf(400, 450, 500, 550, 600, 700, 900).map(::geist))

private val ConvoyType = Typography().run {
    // A little closer together the larger it gets: that's how Geist is meant to be set.
    fun TextStyle.ink(weight: Int, spacing: Float) = copy(fontFamily = Geist, fontWeight = FontWeight(weight), letterSpacing = spacing.em)
    copy(
        displayLarge = displayLarge.ink(450, -0.06f), displayMedium = displayMedium.ink(450, -0.055f), displaySmall = displaySmall.ink(500, -0.045f),
        headlineLarge = headlineLarge.ink(500, -0.04f), headlineMedium = headlineMedium.ink(500, -0.04f), headlineSmall = headlineSmall.ink(500, -0.035f),
        titleLarge = titleLarge.ink(550, -0.03f), titleMedium = titleMedium.ink(550, -0.015f), titleSmall = titleSmall.ink(550, -0.01f),
        bodyLarge = bodyLarge.ink(450, -0.01f), bodyMedium = bodyMedium.ink(450, 0f), bodySmall = bodySmall.ink(450, 0f),
        labelLarge = labelLarge.ink(550, -0.01f), labelMedium = labelMedium.ink(500, 0f), labelSmall = labelSmall.ink(500, 0f),
    )
}

@Composable
fun ConvoyTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalDarkTheme provides dark) {
        MaterialTheme(
            colorScheme = if (dark) Dark else Light,
            shapes = ConvoyShapes,
            typography = ConvoyType,
            content = content,
        )
    }
}

/** The few icons there are (Material Symbols Rounded): everything else is a word. */
object Ic {
    @DrawableRes val drag = R.drawable.ic_drag_handle
    @DrawableRes val up = R.drawable.ic_arrow_up
    @DrawableRes val down = R.drawable.ic_arrow_down
    @DrawableRes val close = R.drawable.ic_close
    @DrawableRes val back = R.drawable.ic_arrow_back
}
