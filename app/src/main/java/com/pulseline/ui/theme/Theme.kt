package com.pulseline.ui.theme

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

private val Light = lightColorScheme(
    primary = Color(0xFF0E6B78),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFCDEEF2),
    onPrimaryContainer = Color(0xFF00363E),
    secondary = Color(0xFF4A6367),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD9E8EA),
    onSecondaryContainer = Color(0xFF051F23),
    tertiary = Color(0xFFB9472F),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFDAD2),
    onTertiaryContainer = Color(0xFF3D0700),
    error = Color(0xFFBA1A1A),
    // A tinted grey page behind white cards (surfaceContainerLow), so the cards stand out.
    background = Color(0xFFE4EAEB),
    onBackground = Color(0xFF171C1D),
    surface = Color(0xFFE4EAEB),
    onSurface = Color(0xFF171C1D),
    surfaceVariant = Color(0xFFDAE4E6),
    onSurfaceVariant = Color(0xFF3F484A),
    outline = Color(0xFF6F797B),
    outlineVariant = Color(0xFFBFC8CA),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFEAEFEF),
    surfaceContainerHigh = Color(0xFFE4EAEA),
    surfaceContainerHighest = Color(0xFFDEE4E5),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF83D3E0),
    onPrimary = Color(0xFF00363E),
    primaryContainer = Color(0xFF004F59),
    onPrimaryContainer = Color(0xFFCDEEF2),
    secondary = Color(0xFFB1CBCF),
    onSecondary = Color(0xFF1C3438),
    secondaryContainer = Color(0xFF334B4F),
    onSecondaryContainer = Color(0xFFCDE7EB),
    tertiary = Color(0xFFFFB4A3),
    onTertiary = Color(0xFF611300),
    tertiaryContainer = Color(0xFF8A2C17),
    onTertiaryContainer = Color(0xFFFFDAD2),
    error = Color(0xFFFFB4AB),
    // A near-black page behind lighter cards (surfaceContainerLow), so the cards stand out.
    background = Color(0xFF0A0F10),
    onBackground = Color(0xFFDEE3E4),
    surface = Color(0xFF0A0F10),
    onSurface = Color(0xFFDEE3E4),
    surfaceVariant = Color(0xFF3F484A),
    onSurfaceVariant = Color(0xFFBFC8CA),
    outline = Color(0xFF899294),
    outlineVariant = Color(0xFF3F484A),
    surfaceContainerLowest = Color(0xFF05090A),
    surfaceContainerLow = Color(0xFF222A2C),
    surfaceContainer = Color(0xFF1B2122),
    surfaceContainerHigh = Color(0xFF252B2C),
    surfaceContainerHighest = Color(0xFF303637),
)

private val base = Typography()
private val AppTypography = base.copy(
    displayMedium = base.displayMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
    headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
)

/** Colors used for signal quality across the app. */
object QualityColors {
    val good = Color(0xFF2E7D4F)
    val fair = Color(0xFFB7791F)
    val poor = Color(0xFFB3261E)
}

/** Marks time the band spent on its charger in charts. */
val ChargingColor = Color(0xFF3B82F6)

val Mono = TextStyle(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp)

@Composable
fun PulselineTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        typography = AppTypography,
        content = content,
    )
}
