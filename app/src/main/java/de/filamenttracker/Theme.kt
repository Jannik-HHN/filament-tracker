package de.filamenttracker

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

// Every role is set explicitly so no Material baseline purple leaks into containers, chips or switches.
private val LightColors = lightColorScheme(
    primary = Color(0xFF006D3F), onPrimary = Color.White,
    primaryContainer = Color(0xFFB2F1C8), onPrimaryContainer = Color(0xFF00210F),
    secondary = Color(0xFF4D6356), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD0E8D7), onSecondaryContainer = Color(0xFF0A1F14),
    tertiary = Color(0xFF2F6372), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFC4EAF8), onTertiaryContainer = Color(0xFF001F28),
    error = Color(0xFFBA1A1A), onError = Color.White,
    errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF410002),
    background = Color(0xFFF5F8F5), onBackground = Color(0xFF171D1A),
    surface = Color(0xFFF5F8F5), onSurface = Color(0xFF171D1A),
    surfaceVariant = Color(0xFFDCE5DD), onSurfaceVariant = Color(0xFF414943),
    surfaceTint = Color(0xFF006D3F),
    outline = Color(0xFF717973), outlineVariant = Color(0xFFC0C9C1),
    inverseSurface = Color(0xFF2C322E), inverseOnSurface = Color(0xFFEDF2ED),
    inversePrimary = Color(0xFF6FDB9C),
    surfaceBright = Color(0xFFF5F8F5), surfaceDim = Color(0xFFD6DBD7),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFEFF3EF),
    surfaceContainer = Color(0xFFE9EEE9), surfaceContainerHigh = Color(0xFFE4E9E4),
    surfaceContainerHighest = Color(0xFFDEE3DE),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF6FDB9C), onPrimary = Color(0xFF00391D),
    primaryContainer = Color(0xFF0B5A35), onPrimaryContainer = Color(0xFFB2F1C8),
    secondary = Color(0xFFB4CCBC), onSecondary = Color(0xFF203528),
    secondaryContainer = Color(0xFF364B3E), onSecondaryContainer = Color(0xFFD0E8D7),
    tertiary = Color(0xFF9DD0E1), onTertiary = Color(0xFF003543),
    tertiaryContainer = Color(0xFF124C5A), onTertiaryContainer = Color(0xFFC4EAF8),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0E1411), onBackground = Color(0xFFDFE4DF),
    surface = Color(0xFF0E1411), onSurface = Color(0xFFDFE4DF),
    surfaceVariant = Color(0xFF414943), onSurfaceVariant = Color(0xFFC0C9C1),
    surfaceTint = Color(0xFF6FDB9C),
    outline = Color(0xFF8A938C), outlineVariant = Color(0xFF414943),
    inverseSurface = Color(0xFFDFE4DF), inverseOnSurface = Color(0xFF2C322E),
    inversePrimary = Color(0xFF006D3F),
    surfaceBright = Color(0xFF343A36), surfaceDim = Color(0xFF0E1411),
    surfaceContainerLowest = Color(0xFF090F0C), surfaceContainerLow = Color(0xFF171D1A),
    surfaceContainer = Color(0xFF1B211E), surfaceContainerHigh = Color(0xFF252B28),
    surfaceContainerHighest = Color(0xFF303633),
)

/** App-specific roles: stock state colors with clear contrast, and a card color that lifts off the background. */
@Immutable
data class TrackerColors(
    val card: Color,
    val available: Color, val onAvailable: Color,
    val soldOut: Color, val onSoldOut: Color,
)

private val LightTracker = TrackerColors(
    card = Color.White,
    available = Color(0xFFB2F1C8), onAvailable = Color(0xFF00522D),
    soldOut = Color(0xFFFFE0CC), onSoldOut = Color(0xFF7A3300),
)
private val DarkTracker = TrackerColors(
    card = Color(0xFF1B211E),
    available = Color(0xFF0B5A35), onAvailable = Color(0xFFB2F1C8),
    soldOut = Color(0xFF5A2E0F), onSoldOut = Color(0xFFFFD2B3),
)

val LocalTrackerColors = staticCompositionLocalOf { LightTracker }

enum class ThemeMode(val label: String) { SYSTEM("System"), LIGHT("Hell"), DARK("Dunkel") }

class ThemeSettings(context: Context) {
    private val preferences = context.getSharedPreferences("appearance-settings", Context.MODE_PRIVATE)
    private val mutableMode = MutableStateFlow(
        ThemeMode.entries.firstOrNull { it.name == preferences.getString(KEY, null) } ?: ThemeMode.SYSTEM
    )
    val mode = mutableMode.asStateFlow()

    fun setMode(mode: ThemeMode) {
        preferences.edit().putString(KEY, mode.name).apply()
        mutableMode.value = mode
    }

    private companion object {
        const val KEY = "theme"
    }
}

@Composable
fun ThemeMode.isDark(): Boolean = when (this) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun TrackerTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val base = Typography()
    val typography = base.copy(
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
    CompositionLocalProvider(LocalTrackerColors provides if (dark) DarkTracker else LightTracker) {
        MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, typography = typography,
            content = content)
    }
}
