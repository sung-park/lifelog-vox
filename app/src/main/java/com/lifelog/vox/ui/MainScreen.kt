package com.lifelog.vox.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifelog.vox.R
import com.lifelog.vox.audio.MicrophoneType
import com.lifelog.vox.ui.theme.VoxDimens
import com.lifelog.vox.ui.theme.vox
import kotlinx.coroutines.flow.StateFlow

/** Size [AudioGem] is authored at, before [MainScreen] scales it to fit. */
private val GEM_BASE_DP = 220.dp

/**
 * Vertical space reserved for the gem. Fixed rather than leftover-of-the-rest:
 * on displays where the sections below fill the screen, a weighted area was
 * squeezed to almost nothing and the gem collapsed into a sliver with it.
 */
private val GEM_AREA_DP = 220.dp

/**
 * Input level above which the gem is allowed to move at all. Below it the gem
 * holds still, so ambient noise does not read as activity.
 */
private const val GEM_MOTION_THRESHOLD = 0.12f

/**
 * Main screen of the app.
 *
 * The gem keeps a reserved height of its own; when a display is too short for
 * every section the column scrolls rather than squeezing the gem away.
 *
 * Visuals are driven by [com.lifelog.vox.ui.theme.VoxTokens] — neutral surfaces,
 * hairline rules and a single indigo accent — rather than saturated recorder
 * colours, so an always-on capture app reads as calm system UI.
 */
@Composable
fun MainScreen(
    viewModel: MainViewModel,
    onOpenRecordings: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val tokens = vox()
    val isRecording by viewModel.isRecording.collectAsState()
    val isPaused by viewModel.isPaused.collectAsState()
    val activeMicrophone by viewModel.activeMicrophone.collectAsState()
    val todayRecordingMs by viewModel.todayRecordingMs.collectAsState()
    val pendingUploads by viewModel.pendingUploads.collectAsState()
    val recordingElapsed by viewModel.recordingElapsed.collectAsState()
    val heatmapCells by viewModel.heatmapCells.collectAsState()
    val todayDurationText = formatTodayDuration(todayRecordingMs)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(tokens.background)
            .verticalScroll(rememberScrollState())
            .padding(VoxDimens.ScreenPadding),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        StatusHeader(
            isRecording = isRecording,
            isPaused = isPaused,
            micType = activeMicrophone
        )

        Spacer(modifier = Modifier.height(VoxDimens.SectionSpacing))

        // Central audio gem at a reserved height, so it keeps its size even on
        // displays too short for every section; the column scrolls past it.
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(GEM_AREA_DP),
            contentAlignment = Alignment.Center
        ) {
            val gemFit = (minOf(maxWidth, maxHeight) / GEM_BASE_DP)
                .coerceIn(0.4f, 1.35f)

            Box(
                modifier = Modifier.graphicsLayer {
                    scaleX = gemFit
                    scaleY = gemFit
                }
            ) {
                AudioGem(
                    audioLevel = viewModel.audioLevel,
                    isRecording = isRecording,
                    isPaused = isPaused
                )
            }
        }

        if (isRecording) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = recordingElapsed,
                style = metricStyle(),
                color = if (isPaused) tokens.paused else tokens.recording
            )
        }

        Spacer(modifier = Modifier.height(VoxDimens.SectionSpacing))

        PrimaryActions(
            isRecording = isRecording,
            isPaused = isPaused,
            onStartRecording = { viewModel.startRecording() },
            onStopRecording = { viewModel.stopRecording() },
            onPauseRecording = { viewModel.pauseRecording() },
            onResumeRecording = { viewModel.resumeRecording() }
        )

        Spacer(modifier = Modifier.height(VoxDimens.SectionSpacing))

        ActivityHeatmap(cells = heatmapCells)

        Spacer(modifier = Modifier.height(VoxDimens.SectionSpacing))

        TodaySummary(
            todayRecordingDuration = todayDurationText,
            pendingUploads = pendingUploads
        )

        Spacer(modifier = Modifier.height(VoxDimens.SectionSpacing))

        BottomActions(
            onOpenRecordings = onOpenRecordings,
            onOpenSettings = onOpenSettings
        )
    }
}

/**
 * Top status strip: recording state plus which audio input is live. A small dot
 * carries the state so it is readable at a glance without a coloured banner.
 */
@Composable
private fun StatusHeader(
    isRecording: Boolean,
    isPaused: Boolean,
    micType: MicrophoneType,
    modifier: Modifier = Modifier
) {
    val tokens = vox()

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StateDot(isRecording = isRecording, isPaused = isPaused)

        Spacer(modifier = Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = statusLabel(isRecording, isPaused),
                style = MaterialTheme.typography.titleSmall,
                color = tokens.textPrimary
            )
            Text(
                text = getMicStatusText(micType),
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textSecondary
            )
        }
    }

    Spacer(modifier = Modifier.height(12.dp))

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(VoxDimens.Hairline)
            .background(tokens.divider)
    )
}

/** Small state dot; it breathes only while actually recording. */
@Composable
private fun StateDot(
    isRecording: Boolean,
    isPaused: Boolean,
    modifier: Modifier = Modifier
) {
    val tokens = vox()
    val recording = isRecording && !isPaused

    val color = when {
        !isRecording -> tokens.textTertiary
        isPaused -> tokens.paused
        else -> tokens.recording
    }

    val pulse by rememberInfiniteTransition(label = "stateDot").animateFloat(
        initialValue = 1f,
        targetValue = if (recording) 0.45f else 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "stateDotAlpha"
    )

    Box(
        modifier = modifier
            .size(VoxDimens.DotSize)
            .graphicsLayer { alpha = pulse }
            .background(color, CircleShape)
    )
}

@Composable
private fun statusLabel(isRecording: Boolean, isPaused: Boolean): String = when {
    !isRecording -> stringResource(R.string.status_stopped)
    isPaused -> stringResource(R.string.status_paused)
    else -> stringResource(R.string.status_recording)
}

/**
 * Central "audio gem" that glows and pulses with the live microphone input
 * level. Calm green while recording, amber while paused, dim grey when stopped.
 *
 * Every motion — breathing, ripples, glow — is gated on [GEM_MOTION_THRESHOLD]
 * so a quiet room leaves the gem still rather than animating on a timer.
 */
@Composable
fun AudioGem(
    audioLevel: StateFlow<Float>,
    isRecording: Boolean,
    isPaused: Boolean,
    modifier: Modifier = Modifier
) {
    val tokens = vox()
    val level by audioLevel.collectAsState()

    val active = isRecording && !isPaused
    val gemColor = when {
        !isRecording -> tokens.textTertiary
        isPaused -> tokens.paused
        else -> tokens.recording
    }

    // Silky level smoothing on top of the manager's attack/release.
    val smoothLevel by animateFloatAsState(
        targetValue = level.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 220f),
        label = "gemLevel"
    )

    // Motion only happens while there is input worth showing.
    val loud = active && smoothLevel > GEM_MOTION_THRESHOLD

    val breathingPhase by rememberInfiniteTransition(label = "breathing").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breathingPhase"
    )
    val breathing = 1f + if (loud) breathingPhase * 0.07f else 0f

    val ripplePhase by rememberInfiniteTransition(label = "ripple").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ripplePhase"
    )

    // Active base sits just above the idle base so the gem grows when a
    // recording starts instead of dipping.
    val scale = (if (active) 0.90f + smoothLevel * 0.42f else 0.85f) * breathing
    val glowAlpha = if (active) 0.08f + smoothLevel * 0.55f else 0.06f

    Box(
        modifier = modifier.size(GEM_BASE_DP),
        contentAlignment = Alignment.Center
    ) {
        // Ambient halo
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = glowAlpha
                    scaleX = scale * 1.25f
                    scaleY = scale * 1.25f
                }
                .background(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            gemColor.copy(alpha = 0.45f),
                            gemColor.copy(alpha = 0f)
                        )
                    ),
                    shape = CircleShape
                )
        )

        // Outward ripples, staggered so one is always leaving the gem.
        if (loud) {
            repeat(2) { index ->
                val phase = (ripplePhase + index * 0.5f) % 1f
                Box(
                    modifier = Modifier
                        .size(140.dp)
                        .graphicsLayer {
                            alpha = (1f - phase) * (0.06f + smoothLevel * 0.20f)
                            scaleX = 0.88f + phase * 0.95f
                            scaleY = 0.88f + phase * 0.95f
                        }
                        .border(
                            width = 1.5.dp,
                            color = gemColor.copy(alpha = 0.45f),
                            shape = CircleShape
                        )
                )
            }
        }

        // Pulsing ring
        Box(
            modifier = Modifier
                .size(164.dp)
                .graphicsLayer {
                    alpha = if (active) 0.10f + smoothLevel * 0.55f else 0.08f
                    scaleX = scale
                    scaleY = scale
                }
                .border(
                    width = 1.5.dp,
                    color = gemColor.copy(alpha = 0.5f),
                    shape = CircleShape
                )
        )

        // Gem group: body + sparkle + mic icon, scaled together so the
        // highlight stays anchored to the gem.
        Box(
            modifier = Modifier.graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(112.dp)
                    .background(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                gemColor.copy(alpha = 0.92f),
                                gemColor.copy(alpha = 0.72f),
                                gemColor.copy(alpha = 0.42f)
                            )
                        ),
                        shape = CircleShape
                    )
            )

            // Sparkle highlight (offset toward top-left for a faceted look)
            Box(
                modifier = Modifier
                    .offset(x = (-16).dp, y = (-18).dp)
                    .size(36.dp)
                    .graphicsLayer { alpha = 0.25f + smoothLevel * 0.35f }
                    .background(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.7f),
                                Color.White.copy(alpha = 0f)
                            )
                        ),
                        shape = CircleShape
                    )
            )

            Icon(
                imageVector = if (isRecording) Icons.Default.Mic else Icons.Default.MicOff,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(42.dp)
            )
        }
    }
}

/**
 * Primary recording actions. One prominent button while idle; a calm tonal
 * pause/resume paired with a restrained stop while recording.
 */
@Composable
private fun PrimaryActions(
    isRecording: Boolean,
    isPaused: Boolean,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onPauseRecording: () -> Unit,
    onResumeRecording: () -> Unit
) {
    val tokens = vox()

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!isRecording) {
            VoxButton(
                onClick = onStartRecording,
                label = stringResource(R.string.start_recording),
                icon = Icons.Default.Mic,
                container = tokens.accent,
                content = Color.White,
                modifier = Modifier.weight(1f)
            )
        } else {
            VoxButton(
                onClick = if (isPaused) onResumeRecording else onPauseRecording,
                label = stringResource(
                    if (isPaused) R.string.action_resume else R.string.action_pause
                ),
                icon = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                container = tokens.surfaceSecondary,
                content = tokens.textPrimary,
                modifier = Modifier.weight(1f)
            )
            VoxButton(
                onClick = onStopRecording,
                label = stringResource(R.string.action_stop),
                icon = Icons.Default.MicOff,
                container = tokens.destructive,
                content = Color.White,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/** Filled, rounded primary action with an icon and a label. */
@Composable
private fun VoxButton(
    onClick: () -> Unit,
    label: String,
    icon: ImageVector,
    container: Color,
    content: Color,
    modifier: Modifier = Modifier
) {
    Button(
        onClick = onClick,
        modifier = modifier
            .height(VoxDimens.ButtonHeight)
            .border(
                width = VoxDimens.Hairline,
                color = container.copy(alpha = 0.25f),
                shape = RoundedCornerShape(14.dp)
            ),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = content
        ),
        elevation = null
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            modifier = Modifier.size(VoxDimens.IconMedium)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(text = label, fontSize = 15.sp)
    }
}

/**
 * "Today" metrics: the two numbers that matter, with tabular figures so the
 * digits do not shift as they change.
 */
@Composable
private fun TodaySummary(
    todayRecordingDuration: String,
    pendingUploads: Int,
    modifier: Modifier = Modifier
) {
    val tokens = vox()

    VoxCard(modifier = modifier) {
        Text(
            text = stringResource(R.string.dashboard),
            style = MaterialTheme.typography.titleSmall,
            color = tokens.textPrimary
        )

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            MetricItem(
                value = todayRecordingDuration,
                label = stringResource(R.string.recording_time)
            )
            MetricItem(
                value = pendingUploads.toString(),
                label = stringResource(R.string.pending_uploads)
            )
        }
    }
}

@Composable
private fun MetricItem(
    value: String,
    label: String,
    modifier: Modifier = Modifier
) {
    val tokens = vox()

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            style = metricStyle(),
            color = tokens.textPrimary
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = tokens.textSecondary
        )
    }
}

/**
 * Headline metric style with fixed-width (tabular) digits, so a changing value
 * does not jitter the layout. This Compose version has no font-feature API, so
 * the monospace family stands in; Korean glyphs fall back to the default face.
 */
@Composable
private fun metricStyle() = MaterialTheme.typography.headlineMedium.copy(
    fontFamily = FontFamily.Monospace
)

/** Bottom navigation into the recordings list and settings. */
@Composable
private fun BottomActions(
    onOpenRecordings: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        VoxButton(
            onClick = onOpenRecordings,
            label = stringResource(R.string.recordings_title),
            icon = Icons.AutoMirrored.Filled.List,
            container = vox().surfaceSecondary,
            content = vox().textPrimary,
            modifier = Modifier.weight(1f)
        )
        VoxButton(
            onClick = onOpenSettings,
            label = stringResource(R.string.settings),
            icon = Icons.Default.Settings,
            container = vox().surfaceSecondary,
            content = vox().textPrimary,
            modifier = Modifier.weight(1f)
        )
    }
}

/**
 * Shared section container: a raised card with hairline-radius corners.
 * Keeps the heatmap and today-summary visually consistent.
 */
@Composable
fun VoxCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val tokens = vox()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(tokens.surface, RoundedCornerShape(VoxDimens.CardRadius))
            .padding(VoxDimens.CardPadding)
    ) {
        content()
    }
}

@Composable
fun getMicStatusText(micType: MicrophoneType): String {
    return when (micType) {
        MicrophoneType.BUILTIN -> stringResource(R.string.mic_builtin_active)
        MicrophoneType.WIRED_HEADSET -> stringResource(R.string.mic_wired_active)
        MicrophoneType.BLUETOOTH_SCO -> stringResource(R.string.mic_bluetooth_active)
        MicrophoneType.UNKNOWN -> stringResource(R.string.mic_unknown_active)
    }
}

private fun formatTodayDuration(ms: Long): String {
    val totalMinutes = ms / 60000
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return if (hours > 0) "${hours}시간 ${minutes}분" else "${minutes}분"
}