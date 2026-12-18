package io.github.otoha.mobile

import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import kotlinx.serialization.Serializable

@Serializable
enum class ThemeMode { SYSTEM, LIGHT, DARK;
    fun usesDarkColors(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }
}

private val LightColors = lightColorScheme(
    primary = Color(0xFF1A1A1A),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE5E5E5),
    onPrimaryContainer = Color(0xFF141414),
    secondary = Color(0xFF525252),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEAEAEA),
    onSecondaryContainer = Color(0xFF1C1C1C),
    tertiary = Color(0xFF666666),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE8E8E8),
    onTertiaryContainer = Color(0xFF1F1F1F),
    background = Color(0xFFF5F5F5),
    onBackground = Color(0xFF161616),
    surface = Color(0xFFF5F5F5),
    onSurface = Color(0xFF161616),
    surfaceVariant = Color(0xFFE5E5E5),
    onSurfaceVariant = Color(0xFF525252),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFAFAFA),
    surfaceContainerHigh = Color(0xFFEEEEEE),
    surfaceContainerHighest = Color(0xFFE3E3E3),
    outline = Color(0xFF858585),
    outlineVariant = Color(0xFFD6D6D6),
    inverseSurface = Color(0xFF222222),
    inverseOnSurface = Color(0xFFF5F5F5),
    error = Color(0xFFB83232),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9E3E3),
    onErrorContainer = Color(0xFF3E0A0A),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFE5E5E5),
    onPrimary = Color(0xFF141414),
    primaryContainer = Color(0xFF2E2E2E),
    onPrimaryContainer = Color(0xFFF0F0F0),
    secondary = Color(0xFFA8A8A8),
    onSecondary = Color(0xFF1A1A1A),
    secondaryContainer = Color(0xFF262626),
    onSecondaryContainer = Color(0xFFE0E0E0),
    tertiary = Color(0xFF949494),
    onTertiary = Color(0xFF171717),
    tertiaryContainer = Color(0xFF242424),
    onTertiaryContainer = Color(0xFFD6D6D6),
    background = Color(0xFF0E0E0E),
    onBackground = Color(0xFFE8E8E8),
    surface = Color(0xFF0E0E0E),
    onSurface = Color(0xFFE8E8E8),
    surfaceVariant = Color(0xFF2E2E2E),
    onSurfaceVariant = Color(0xFFA6A6A6),
    surfaceContainer = Color(0xFF1A1A1A),
    surfaceContainerLow = Color(0xFF141414),
    surfaceContainerHigh = Color(0xFF232323),
    surfaceContainerHighest = Color(0xFF2C2C2C),
    outline = Color(0xFF7A7A7A),
    outlineVariant = Color(0xFF333333),
    inverseSurface = Color(0xFFE8E8E8),
    inverseOnSurface = Color(0xFF161616),
    error = Color(0xFFE57373),
    onError = Color(0xFF420C0C),
    errorContainer = Color(0xFF561B1B),
    onErrorContainer = Color(0xFFFAD8D8),
)

internal fun otohaColors(dark: Boolean) = if (dark) DarkColors else LightColors

@Composable
internal fun OtohaTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = mode.usesDarkColors(isSystemInDarkTheme())
    val activity = LocalActivity.current as? ComponentActivity
    SideEffect {
        activity?.enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark },
            navigationBarStyle = SystemBarStyle.auto(0xE6F5F5F5.toInt(), 0x990E0E0E.toInt()) { dark },
        )
    }
    MaterialTheme(colorScheme = otohaColors(dark), content = content)
}
