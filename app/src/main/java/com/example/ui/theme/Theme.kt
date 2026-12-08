package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val AlphaDarkColorScheme = darkColorScheme(
    primary = AlphaOrange,
    onPrimary = OnAlphaOrange,
    primaryContainer = AlphaOrangeContainer,
    onPrimaryContainer = OnAlphaOrangeContainer,
    secondary = TelemetryCyan,
    onSecondary = OnTelemetryCyan,
    secondaryContainer = TelemetryCyanContainer,
    onSecondaryContainer = OnTelemetryCyanContainer,
    tertiary = StatusSuccess,
    onTertiary = OnAlphaOrange,
    tertiaryContainer = StatusSuccessContainer,
    onTertiaryContainer = StatusSuccess,
    background = ObsidianBackground,
    onBackground = InkPrimary,
    surface = GraphiteSurface,
    onSurface = InkPrimary,
    surfaceVariant = GraphiteSurfaceElevated,
    onSurfaceVariant = InkSecondary,
    surfaceContainerLowest = ObsidianBackground,
    surfaceContainerLow = GraphiteSurface,
    surfaceContainer = GraphiteSurfaceElevated,
    surfaceContainerHigh = GraphiteSurfaceHigh,
    outline = HairlineBorder,
    outlineVariant = HairlineBorder,
    error = StatusError,
    onError = InkPrimary,
    errorContainer = StatusErrorContainer,
    onErrorContainer = StatusError,
)

private val AlphaShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
)

@Composable
fun SonyFtpRetouchTheme(
    content: @Composable () -> Unit,
) {
    // Darkroom theme intentionally locked to high-contrast dark palette for field photography
    MaterialTheme(
        colorScheme = AlphaDarkColorScheme,
        typography = Typography,
        shapes = AlphaShapes,
        content = content,
    )
}
