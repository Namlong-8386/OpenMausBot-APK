package com.openmausbot.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Authentic OpenMausBot skins matching /workspace/OpenMausBot/src/styles.css:
 * - Midnight (Dark): app #121212, panel #0E0E0E, card/composer #1F1F1F, accent #1084FE, ink #F5F5F5
 * - Daylight (Light): calm neutral surfaces with #1084FE accent
 */
private val MidnightColorScheme = darkColorScheme(
    primary = Color(0xFF1084FE),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF1D3557),
    onPrimaryContainer = Color(0xFFD6E8FF),
    secondary = Color(0xFF38D591),
    onSecondary = Color(0xFF0A261A),
    secondaryContainer = Color(0xFF183629),
    onSecondaryContainer = Color(0xFFBDF5DB),
    tertiary = Color(0xFFFF9800),
    onTertiary = Color(0xFF2B1700),
    background = Color(0xFF121212),
    onBackground = Color(0xFFF5F5F5),
    surface = Color(0xFF0E0E0E),
    onSurface = Color(0xFFF5F5F5),
    surfaceVariant = Color(0xFF1F1F1F),
    onSurfaceVariant = Color(0xFFA8A8A8),
    outline = Color(0xFF383838),
    outlineVariant = Color(0xFF2A2A2A),
    error = Color(0xFFFF5667),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFF4A1820),
    onErrorContainer = Color(0xFFFFD9DD)
)

private val DaylightColorScheme = lightColorScheme(
    primary = Color(0xFF1084FE),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCEBFF),
    onPrimaryContainer = Color(0xFF002B5C),
    secondary = Color(0xFF1B9E68),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD5F5E7),
    onSecondaryContainer = Color(0xFF073822),
    tertiary = Color(0xFFD97706),
    onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF161616),
    surface = Color(0xFFF6F7F9),
    onSurface = Color(0xFF161616),
    surfaceVariant = Color(0xFFECEEF2),
    onSurfaceVariant = Color(0xFF555961),
    outline = Color(0xFFD4D8DF),
    outlineVariant = Color(0xFFE4E7EC),
    error = Color(0xFFDC2626),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

val MonoTextStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 12.sp,
    lineHeight = 17.sp
)

private val OpenMausTypography = Typography(
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp)
)

@Composable
fun OpenMausBotTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) MidnightColorScheme else DaylightColorScheme,
        typography = OpenMausTypography,
        content = content
    )
}

// Named OpenMausBot Midnight tokens for components (src/styles.css parity)
val MausAccent = Color(0xFF1084FE)
val MausEmerald = Color(0xFF38D591)
val MausAmber = Color(0xFFFF9800)
val MausRose = Color(0xFFFF5667)
val MausMutedDark = Color(0xFFA8A8A8)
val TerminalBg = Color(0xFF0E0E0E)
