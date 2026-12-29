package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val VolumaDarkColorScheme = darkColorScheme(
    primary = PhosphorAmber,
    onPrimary = ObsidianVoid,
    primaryContainer = PhosphorAmberDim,
    onPrimaryContainer = PhosphorAmber,
    secondary = SpectralCyan,
    onSecondary = ObsidianVoid,
    secondaryContainer = SpectralCyanDim,
    onSecondaryContainer = SpectralCyan,
    tertiary = SignalEmerald,
    onTertiary = ObsidianVoid,
    tertiaryContainer = SignalEmeraldDim,
    onTertiaryContainer = SignalEmerald,
    error = TallyVermilion,
    onError = InkPrimary,
    errorContainer = TallyVermilionDim,
    onErrorContainer = TallyVermilion,
    background = ObsidianVoid,
    onBackground = InkPrimary,
    surface = ObsidianSurface,
    onSurface = InkPrimary,
    surfaceVariant = GraphiteElevated,
    onSurfaceVariant = InkSecondary,
    outline = HairlineSlate,
    outlineVariant = HairlineSubtle
)

private val VolumaShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun VolumaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = VolumaDarkColorScheme,
        typography = VolumaTypography,
        shapes = VolumaShapes,
        content = content
    )
}
