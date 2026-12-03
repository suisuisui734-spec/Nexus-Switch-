package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val NexusDarkColorScheme = darkColorScheme(
  primary = NexusCyan,
  onPrimary = NexusOnCyan,
  primaryContainer = NexusCyanContainer,
  onPrimaryContainer = TextPrimary,
  secondary = NexusCrimson,
  onSecondary = NexusOnCrimson,
  secondaryContainer = NexusCrimsonContainer,
  onSecondaryContainer = TextPrimary,
  tertiary = NexusEmerald,
  background = ObsidianBg,
  onBackground = TextPrimary,
  surface = ObsidianSurface,
  onSurface = TextPrimary,
  surfaceVariant = ObsidianSurfaceElevated,
  onSurfaceVariant = TextSecondary,
  surfaceContainerLow = ObsidianSurface,
  surfaceContainer = ObsidianSurfaceElevated,
  surfaceContainerHigh = ObsidianSurfaceHighest,
  outline = ObsidianOutline,
  outlineVariant = ObsidianOutlineSubtle,
  error = NexusCrimson,
  onError = NexusOnCrimson,
)

private val NexusShapes = Shapes(
  extraSmall = RoundedCornerShape(6.dp),
  small = RoundedCornerShape(10.dp),
  medium = RoundedCornerShape(14.dp),
  large = RoundedCornerShape(18.dp),
  extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun NexusSwitchTheme(content: @Composable () -> Unit) {
  MaterialTheme(
    colorScheme = NexusDarkColorScheme,
    typography = NexusTypography,
    shapes = NexusShapes,
    content = content,
  )
}
