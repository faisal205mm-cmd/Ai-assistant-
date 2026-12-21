package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val NovaDarkColorScheme = darkColorScheme(
    primary = ElectricViolet,
    onPrimary = NovaOnAccent,
    primaryContainer = ElectricVioletDeep,
    onPrimaryContainer = ElectricVioletLight,
    secondary = NovaCyan,
    onSecondary = NovaBackground,
    secondaryContainer = NovaCyanDeep,
    onSecondaryContainer = NovaCyanLight,
    tertiary = ElectricVioletLight,
    onTertiary = NovaBackground,
    background = NovaBackground,
    onBackground = NovaTextPrimary,
    surface = NovaSurface,
    onSurface = NovaTextPrimary,
    surfaceVariant = NovaSurfaceElevated,
    onSurfaceVariant = NovaTextSecondary,
    surfaceContainerLowest = NovaBackground,
    surfaceContainerLow = NovaSurface,
    surfaceContainer = NovaSurfaceElevated,
    surfaceContainerHigh = NovaSurfaceGlass,
    surfaceContainerHighest = NovaSurfaceBorder,
    outline = NovaSurfaceBorder,
    outlineVariant = NovaSurfaceBorderSubtle,
    error = NovaError,
    onError = NovaOnAccent,
    errorContainer = NovaErrorContainer,
    onErrorContainer = NovaErrorSoft
)

val NovaShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun NovaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = NovaDarkColorScheme,
        typography = NovaTypography,
        shapes = NovaShapes,
        content = content
    )
}
