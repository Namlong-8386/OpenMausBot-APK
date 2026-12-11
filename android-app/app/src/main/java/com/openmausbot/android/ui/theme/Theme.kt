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

val MausBgDark = Color(0xFF0D1117)
val MausSurfaceDark = Color(0xFF161B22)
val MausSurfaceVariantDark = Color(0xFF21262D)
val MausOutlineDark = Color(0xFF30363D)
val MausAccent = Color(0xFF58A6FF)
val MausEmerald = Color(0xFF3FB950)
val MausAmber = Color(0xFFD29922)
val MausRose = Color(0xFFF85149)
val MausTextDark = Color(0xFFE6EDF3)
val MausMutedDark = Color(0xFF8B949E)
val TerminalBg = Color(0xFF090C10)

private val DarkColors = darkColorScheme(
    primary = MausAccent,
    onPrimary = Color(0xFF061526),
    primaryContainer = Color(0xFF1A365D),
    onPrimaryContainer = Color(0xFFD6E8FF),
    secondary = MausEmerald,
    onSecondary = Color(0xFF04210B),
    secondaryContainer = Color(0xFF14351D),
    onSecondaryContainer = Color(0xFFC2F5CC),
    tertiary = MausAmber,
    background = MausBgDark,
    onBackground = MausTextDark,
    surface = MausSurfaceDark,
    onSurface = MausTextDark,
    surfaceVariant = MausSurfaceVariantDark,
    onSurfaceVariant = MausMutedDark,
    outline = MausOutlineDark,
    error = MausRose,
    onError = Color(0xFF2B0605)
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF1D4ED8),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF1E3A8A),
    secondary = Color(0xFF15803D),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCFCE7),
    onSecondaryContainer = Color(0xFF14532D),
    tertiary = Color(0xFFB45309),
    background = Color(0xFFF6F8FA),
    onBackground = Color(0xFF1F2328),
    surface = Color.White,
    onSurface = Color(0xFF1F2328),
    surfaceVariant = Color(0xFFEAEEF2),
    onSurfaceVariant = Color(0xFF59636E),
    outline = Color(0xFFD0D7DE),
    error = Color(0xFFCF222E),
    onError = Color.White
)

private val MausTypography = Typography(
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.5.sp,
        lineHeight = 21.sp
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)

val MonoTextStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 12.5.sp,
    lineHeight = 18.sp
)

@Composable
fun OpenMausBotTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = MausTypography,
        content = content
    )
}
