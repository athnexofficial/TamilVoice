package com.tamilvoice.offline.ui.theme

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

val PeacockTeal = Color(0xFF0F6B6E)
val PeacockTealLight = Color(0xFF4CC1C5)
val WarmIvory = Color(0xFFFAF8F5)
val WarmSurface = Color(0xFFFFFFFF)
val WarmSurfaceVariant = Color(0xFFF0ECE6)
val InkCharcoal = Color(0xFF1A1D1F)
val InkMuted = Color(0xFF5D666B)
val TerracottaLive = Color(0xFFD95B26)
val TerracottaLiveLight = Color(0xFFF28855)
val OfflineBadgeBgLight = Color(0xFFE1F3F2)
val OfflineBadgeBgDark = Color(0xFF1B3A3B)

private val LightColors = lightColorScheme(
    primary = PeacockTeal,
    onPrimary = Color.White,
    primaryContainer = OfflineBadgeBgLight,
    onPrimaryContainer = Color(0xFF084244),
    secondary = TerracottaLive,
    onSecondary = Color.White,
    background = WarmIvory,
    onBackground = InkCharcoal,
    surface = WarmSurface,
    onSurface = InkCharcoal,
    surfaceVariant = WarmSurfaceVariant,
    onSurfaceVariant = InkMuted,
    outlineVariant = Color(0xFFE0DAD1)
)

private val DarkColors = darkColorScheme(
    primary = PeacockTealLight,
    onPrimary = Color(0xFF052729),
    primaryContainer = OfflineBadgeBgDark,
    onPrimaryContainer = Color(0xFFB5ECED),
    secondary = TerracottaLiveLight,
    onSecondary = Color(0xFF2B1004),
    background = Color(0xFF121416),
    onBackground = Color(0xFFF1EEE9),
    surface = Color(0xFF1B1E21),
    onSurface = Color(0xFFF1EEE9),
    surfaceVariant = Color(0xFF262B2F),
    onSurfaceVariant = Color(0xFFA7B0B5),
    outlineVariant = Color(0xFF33393E)
)

private val AppTypography = Typography(
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 28.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 24.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 21.sp,
        lineHeight = 34.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 22.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)

@Composable
fun TamilVoiceTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = AppTypography,
        content = content
    )
}
