package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val ColorMixHighest = androidx.compose.ui.graphics.Color(0xFF2B3142)

private val CropRecDarkColorScheme = darkColorScheme(
    primary = RecordCoral,
    onPrimary = TextPrimary,
    primaryContainer = RecordCoralContainer,
    onPrimaryContainer = RecordAmber,
    secondary = CropCyan,
    onSecondary = TextPrimary,
    secondaryContainer = CropCyanContainer,
    onSecondaryContainer = CropCyan,
    tertiary = TelemetryGreen,
    onTertiary = ObsidianBg,
    tertiaryContainer = TelemetryGreenContainer,
    onTertiaryContainer = TelemetryGreen,
    background = ObsidianBg,
    onBackground = TextPrimary,
    surface = SurfaceDark,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceCard,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = SurfaceDark,
    surfaceContainer = SurfaceCard,
    surfaceContainerHigh = SurfaceElevated,
    surfaceContainerHighest = ColorMixHighest,
    outline = OutlineSubtle,
    outlineVariant = SurfaceElevated,
    error = RecordCoral,
    onError = TextPrimary
)

val CropRecShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun CropRecTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = CropRecDarkColorScheme,
        typography = CropRecTypography,
        shapes = CropRecShapes,
        content = content
    )
}
