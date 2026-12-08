package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val DolphinDarkColorScheme = darkColorScheme(
    primary = DolphinBluePrimary,
    onPrimary = DolphinBlueOnPrimary,
    primaryContainer = DolphinBluePrimaryContainer,
    onPrimaryContainer = DolphinBlueOnPrimaryContainer,
    secondary = DolphinCyanSecondary,
    onSecondary = DolphinBlueOnPrimary,
    secondaryContainer = DolphinCyanContainer,
    onSecondaryContainer = DolphinTextPrimary,
    tertiary = StatusSuccess,
    onTertiary = Color.White,
    tertiaryContainer = StatusSuccessContainer,
    onTertiaryContainer = Color(0xFFA7F3D0),
    background = DolphinObsidian,
    onBackground = DolphinTextPrimary,
    surface = DolphinSurface,
    onSurface = DolphinTextPrimary,
    surfaceVariant = DolphinSurfaceElevated,
    onSurfaceVariant = DolphinTextSecondary,
    surfaceContainerLowest = DolphinObsidian,
    surfaceContainerLow = DolphinSurface,
    surfaceContainer = DolphinSurfaceElevated,
    surfaceContainerHigh = DolphinSurfaceHighest,
    outline = DolphinBorder,
    outlineVariant = DolphinBorder.copy(alpha = 0.6f),
    error = StatusError,
    onError = Color.White,
    errorContainer = StatusErrorContainer,
    onErrorContainer = Color(0xFFFECACA),
)

private val DolphinLightColorScheme = lightColorScheme(
    primary = LightBluePrimary,
    onPrimary = Color.White,
    background = LightSurface,
    onBackground = Color(0xFF0F172A),
    surface = Color.White,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = Color(0xFF475569),
)

val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp),
)

@Composable
fun RvzConverterTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DolphinDarkColorScheme else DolphinLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
