package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val TapFlowDarkColorScheme = darkColorScheme(
    primary = SignalCyan,
    onPrimary = OnSignalCyan,
    primaryContainer = SignalCyanContainer,
    onPrimaryContainer = SignalCyan,
    secondary = ElectricMint,
    onSecondary = OnElectricMint,
    secondaryContainer = ElectricMintContainer,
    onSecondaryContainer = ElectricMint,
    tertiary = PrecisionAmber,
    onTertiary = OnPrecisionAmber,
    tertiaryContainer = PrecisionAmberContainer,
    onTertiaryContainer = PrecisionAmber,
    error = SignalCoral,
    onError = OnSignalCoral,
    errorContainer = SignalCoralContainer,
    onErrorContainer = SignalCoral,
    background = ObsidianBackground,
    onBackground = IceWhite,
    surface = MidnightSurface,
    onSurface = IceWhite,
    surfaceVariant = GraphiteContainer,
    onSurfaceVariant = MutedSteel,
    surfaceContainerLowest = ObsidianBackground,
    surfaceContainerLow = MidnightSurface,
    surfaceContainer = GraphiteContainer,
    surfaceContainerHigh = ElevatedGraphite,
    surfaceContainerHighest = HighestGraphite,
    outline = HairlineBorder,
    outlineVariant = SubtleBorder
)

val TapFlowShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun TapFlowTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = TapFlowDarkColorScheme,
        typography = TapFlowTypography,
        shapes = TapFlowShapes,
        content = content
    )
}
