package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val StudioDarkColorScheme = darkColorScheme(
    primary = CoralPulse,
    onPrimary = OnCoralPulse,
    primaryContainer = CoralPulseContainer,
    onPrimaryContainer = CoralPulseSoft,
    secondary = ElectricCyan,
    onSecondary = OnElectricCyan,
    secondaryContainer = ElectricCyanContainer,
    onSecondaryContainer = ElectricCyan,
    tertiary = ViralAmber,
    onTertiary = OnElectricCyan,
    tertiaryContainer = ViralAmberContainer,
    onTertiaryContainer = ViralAmber,
    background = ObsidianBg,
    onBackground = StudioTextPrimary,
    surface = ObsidianSurface,
    onSurface = StudioTextPrimary,
    surfaceVariant = ObsidianSurfaceHigh,
    onSurfaceVariant = StudioTextSecondary,
    surfaceContainerLow = ObsidianSurface,
    surfaceContainer = ObsidianSurfaceHigh,
    surfaceContainerHigh = ObsidianSurfaceHighest,
    outline = ObsidianOutline,
    outlineVariant = ObsidianOutlineSubtle,
    error = StudioError,
    onError = OnCoralPulse,
    errorContainer = StudioErrorContainer,
    onErrorContainer = StudioError
)

private val StudioLightColorScheme = lightColorScheme(
    primary = LightCoralPrimary,
    onPrimary = OnCoralPulse,
    primaryContainer = CoralPulseSoft.copy(alpha = 0.2f),
    onPrimaryContainer = LightCoralPrimary,
    secondary = LightCyanSecondary,
    onSecondary = OnCoralPulse,
    secondaryContainer = ElectricCyan.copy(alpha = 0.2f),
    onSecondaryContainer = LightCyanSecondary,
    tertiary = ViralAmber,
    background = LightStudioBg,
    onBackground = LightStudioText,
    surface = LightStudioSurface,
    onSurface = LightStudioText,
    surfaceVariant = LightStudioSurfaceHigh,
    onSurfaceVariant = LightStudioTextSecondary,
    error = StudioError
)

private val ClipPulseShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun ClipPulseTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) StudioDarkColorScheme else StudioLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = ClipPulseTypography,
        shapes = ClipPulseShapes,
        content = content
    )
}
