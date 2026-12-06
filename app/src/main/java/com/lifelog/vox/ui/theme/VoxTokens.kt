package com.lifelog.vox.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Semantic design tokens for the ambient-capture screens.
 *
 * Everything the UI draws refers to one of these rather than to a raw colour
 * or a magic dp, so light/dark and spacing changes stay in one place. The
 * palette is deliberately restrained: neutral surfaces, hairline dividers and
 * a single indigo accent, rather than the saturated recorder-red/green.
 */
data class VoxTokens(
    /** Page background behind every card. */
    val background: Color,
    /** Raised card surface. */
    val surface: Color,
    /** Recessed surface used for chips, insets and secondary fills. */
    val surfaceSecondary: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    /** Hairline rule between sections. */
    val divider: Color,
    /** Primary action, heatmap ramp and highlights. */
    val accent: Color,
    /** Tinted fill derived from [accent] for soft containers. */
    val accentSoft: Color,
    /** Recording-active indicator. */
    val recording: Color,
    /** Paused indicator. */
    val paused: Color,
    /** Muted red for the stop action; restrained rather than alarm-red. */
    val destructive: Color,
)

val LocalVoxTokens = staticCompositionLocalOf<VoxTokens> {
    error("LocalVoxTokens was not provided")
}

/**
 * Spacing, radii and touch targets. Kept as constants so the screens stay
 * consistent and are easy to tune in one place.
 */
object VoxDimens {
    val ScreenPadding = 20.dp
    val SectionSpacing = 18.dp
    val CardRadius = 16.dp
    val CardPadding = 16.dp
    val Hairline = 1.dp
    val ButtonHeight = 52.dp
    val TouchTargetMin = 48.dp
    val IconSmall = 18.dp
    val IconMedium = 22.dp
    val DotSize = 8.dp
}

/** Convenience accessor so composables can write `vox().accent`. */
@Composable
fun vox(): VoxTokens = LocalVoxTokens.current