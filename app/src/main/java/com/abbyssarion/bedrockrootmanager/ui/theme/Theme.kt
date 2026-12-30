package com.abbyssarion.bedrockrootmanager.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object OpsColors {
    val Background = Color(0xFF0D1117)
    val Surface = Color(0xFF161B22)
    val SurfaceVariant = Color(0xFF1F2733)
    val Border = Color(0xFF30363D)
    val TextPrimary = Color(0xFFE6EDF3)
    val TextSecondary = Color(0xFF9198A1)

    val Emerald = Color(0xFF22C55E)
    val EmeraldContainer = Color(0xFF0F2E1D)
    val Amber = Color(0xFFF59E0B)
    val AmberContainer = Color(0xFF33240B)
    val Crimson = Color(0xFFEF4444)
    val CrimsonContainer = Color(0xFF3B1316)
    val Sky = Color(0xFF38BDF8)
    val SkyContainer = Color(0xFF0F293A)
    val ConsoleBg = Color(0xFF080B0F)
}

private val DarkColorScheme = darkColorScheme(
    primary = OpsColors.Emerald,
    onPrimary = Color(0xFF04220E),
    primaryContainer = OpsColors.EmeraldContainer,
    onPrimaryContainer = Color(0xFFBBF7D0),
    secondary = OpsColors.Sky,
    onSecondary = Color(0xFF05202E),
    secondaryContainer = OpsColors.SkyContainer,
    onSecondaryContainer = Color(0xFFBAE6FD),
    tertiary = OpsColors.Amber,
    onTertiary = Color(0xFF261702),
    background = OpsColors.Background,
    onBackground = OpsColors.TextPrimary,
    surface = OpsColors.Surface,
    onSurface = OpsColors.TextPrimary,
    surfaceVariant = OpsColors.SurfaceVariant,
    onSurfaceVariant = OpsColors.TextSecondary,
    outline = OpsColors.Border,
    error = OpsColors.Crimson,
    onError = Color.White,
    errorContainer = OpsColors.CrimsonContainer,
    onErrorContainer = Color(0xFFFECACA)
)

private val OpsTypography = Typography(
    titleLarge = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)

val MonoTextStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 12.sp,
    lineHeight = 17.sp,
    color = OpsColors.TextPrimary
)

@Composable
fun BedrockRootManagerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColorScheme,
        typography = OpsTypography,
        content = content
    )
}
