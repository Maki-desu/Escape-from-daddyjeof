package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val BackroomsColorScheme = darkColorScheme(
    primary = BackroomsYellowBright,
    onPrimary = BackroomsObsidian,
    primaryContainer = BackroomsOchre,
    onPrimaryContainer = BackroomsInk,
    secondary = ExitEmerald,
    onSecondary = BackroomsObsidian,
    secondaryContainer = ExitEmeraldDark,
    onSecondaryContainer = ExitEmerald,
    tertiary = DangerCrimson,
    onTertiary = BackroomsInk,
    tertiaryContainer = DangerCrimsonDark,
    onTertiaryContainer = DangerCrimson,
    background = BackroomsObsidian,
    onBackground = BackroomsInk,
    surface = BackroomsSurface,
    onSurface = BackroomsInk,
    surfaceVariant = BackroomsSurfaceElevated,
    onSurfaceVariant = BackroomsInkMuted,
    outline = VhsBorder,
    error = DangerCrimson,
    onError = BackroomsInk,
)

private val IndustrialShapes = Shapes(
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(6.dp),
    large = RoundedCornerShape(8.dp),
)

@Composable
fun EscapeFromJeofTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = BackroomsColorScheme,
        typography = Typography,
        shapes = IndustrialShapes,
        content = content,
    )
}
