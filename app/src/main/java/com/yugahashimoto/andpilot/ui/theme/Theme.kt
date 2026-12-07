package com.yugahashimoto.andpilot.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Deep Slate + Sky Blue + Warning Amber / Crimson palette
val Slate950 = Color(0xFF0A0F1A)
val Slate900 = Color(0xFF0F172A)
val Slate800 = Color(0xFF1E293B)
val Slate700 = Color(0xFF334155)
val Slate200 = Color(0xFFE2E8F0)
val Slate100 = Color(0xFFF1F5F9)
val Slate50 = Color(0xFFF8FAFC)

val Sky400 = Color(0xFF38BDF8)
val Sky500 = Color(0xFF0EA5E9)
val Sky600 = Color(0xFF0284C7)
val Sky900 = Color(0xFF0C4A6E)

val WarningAmber = Color(0xFFF59E0B)
val WarningAmberContainerDark = Color(0xFF3B2806)
val WarningAmberContainerLight = Color(0xFFFEF3C7)
val WarningAmberOnContainerLight = Color(0xFF78350F)

val DangerCrimson = Color(0xFFEF4444)
val DangerCrimsonDark = Color(0xFFF87171)
val DangerContainerDark = Color(0xFF450A0A)
val DangerContainerLight = Color(0xFFFEE2E2)

val SuccessEmerald = Color(0xFF10B981)
val SuccessContainerDark = Color(0xFF064E3B)
val SuccessContainerLight = Color(0xFFD1FAE5)

private val DarkColorScheme = darkColorScheme(
    primary = Sky400,
    onPrimary = Slate950,
    primaryContainer = Sky900,
    onPrimaryContainer = Color(0xFFE0F2FE),
    secondary = Color(0xFF94A3B8),
    onSecondary = Slate950,
    secondaryContainer = Slate800,
    onSecondaryContainer = Slate100,
    tertiary = WarningAmber,
    onTertiary = Slate950,
    tertiaryContainer = WarningAmberContainerDark,
    onTertiaryContainer = Color(0xFFFDE68A),
    error = DangerCrimsonDark,
    onError = Slate950,
    errorContainer = DangerContainerDark,
    onErrorContainer = Color(0xFFFECACA),
    background = Slate950,
    onBackground = Slate50,
    surface = Slate900,
    onSurface = Slate50,
    surfaceVariant = Slate800,
    onSurfaceVariant = Color(0xFFCBD5E1),
    outline = Slate700,
)

private val LightColorScheme = lightColorScheme(
    primary = Sky600,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F2FE),
    onPrimaryContainer = Sky900,
    secondary = Color(0xFF475569),
    onSecondary = Color.White,
    secondaryContainer = Slate200,
    onSecondaryContainer = Slate900,
    tertiary = Color(0xFFD97706),
    onTertiary = Color.White,
    tertiaryContainer = WarningAmberContainerLight,
    onTertiaryContainer = WarningAmberOnContainerLight,
    error = DangerCrimson,
    onError = Color.White,
    errorContainer = DangerContainerLight,
    onErrorContainer = Color(0xFF7F1D1D),
    background = Slate50,
    onBackground = Slate900,
    surface = Color.White,
    onSurface = Slate900,
    surfaceVariant = Slate100,
    onSurfaceVariant = Color(0xFF475569),
    outline = Color(0xFFCBD5E1),
)

private val AndPilotTypography = Typography(
    headlineMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 32.sp,
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 28.sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
)

@Composable
fun AndPilotTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = AndPilotTypography,
        content = content,
    )
}
