package com.lifelog.vox.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifelog.vox.R
import com.lifelog.vox.data.RecordingHistoryRepository
import com.lifelog.vox.ui.theme.VoxDimens
import com.lifelog.vox.ui.theme.vox
import kotlinx.coroutines.delay
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDateTime

/**
 * Weekday × hour grid of recorded speech.
 *
 * Each cell is one hour of one weekday, coloured by how much speech landed
 * there; the cell matching the current weekday and hour is ringed and pulses so
 * it is obvious where "now" sits. Tapping a cell selects it and reveals its
 * total underneath. Levels are quartiles of the busiest cell, so the ramp stays
 * readable while the history is still short.
 */
@Composable
fun ActivityHeatmap(
    cells: Map<RecordingHistoryRepository.Cell, Long>,
    modifier: Modifier = Modifier
) {
    val tokens = vox()
    val nowCell = rememberNowCell()
    var selected by remember { mutableStateOf<RecordingHistoryRepository.Cell?>(null) }

    VoxCard(modifier = modifier) {
        Text(
            text = stringResource(R.string.heatmap_title),
            style = MaterialTheme.typography.titleSmall,
            color = tokens.textPrimary
        )

        Spacer(modifier = Modifier.height(14.dp))

        HeatmapGrid(
            cells = cells,
            nowCell = nowCell,
            selected = selected,
            onSelect = { cell ->
                selected = if (selected == cell) null else cell
            }
        )

        Spacer(modifier = Modifier.height(12.dp))

        HeatmapLegend()

        selected?.let { cell ->
            Spacer(modifier = Modifier.height(10.dp))
            HeatmapCaption(cell = cell, ms = cells[cell] ?: 0L)
        }
    }
}

private val WeekdayStringRes = mapOf(
    DayOfWeek.MONDAY to R.string.weekday_mon,
    DayOfWeek.TUESDAY to R.string.weekday_tue,
    DayOfWeek.WEDNESDAY to R.string.weekday_wed,
    DayOfWeek.THURSDAY to R.string.weekday_thu,
    DayOfWeek.FRIDAY to R.string.weekday_fri,
    DayOfWeek.SATURDAY to R.string.weekday_sat,
    DayOfWeek.SUNDAY to R.string.weekday_sun,
)

/**
 * Colour ramp indexed by heat level; index 0 is "nothing recorded here".
 * Tints of the single indigo accent rather than a separate green, so the grid
 * reads as one calm family with the rest of the screen.
 */
@Composable
private fun heatRamp(): List<Color> {
    val accent = vox().accent
    return listOf(
        vox().surfaceSecondary,
        accent.copy(alpha = 0.22f),
        accent.copy(alpha = 0.42f),
        accent.copy(alpha = 0.68f),
        accent,
    )
}

/** Quartile of the busiest cell, so short histories still show variation. */
private fun heatLevel(ms: Long, maxMs: Long): Int = when {
    ms <= 0L -> 0
    maxMs <= 0L -> 1
    ms < maxMs / 4 -> 1
    ms < maxMs / 2 -> 2
    ms < maxMs * 3 / 4 -> 3
    else -> 4
}

/**
 * The grid cell matching "now", refreshed when the hour rolls over so the
 * highlight tracks the clock without polling on every frame.
 */
@Composable
private fun rememberNowCell(): Pair<DayOfWeek, Int> {
    var now by remember { mutableStateOf(LocalDateTime.now()) }

    LaunchedEffect(Unit) {
        while (true) {
            val current = LocalDateTime.now()
            val nextHour = current.plusHours(1)
                .withMinute(0)
                .withSecond(0)
                .withNano(0)
            delay(Duration.between(current, nextHour).toMillis())
            now = LocalDateTime.now()
        }
    }

    return now.dayOfWeek to now.hour
}

@Composable
private fun HeatmapGrid(
    cells: Map<RecordingHistoryRepository.Cell, Long>,
    nowCell: Pair<DayOfWeek, Int>,
    selected: RecordingHistoryRepository.Cell?,
    onSelect: (RecordingHistoryRepository.Cell) -> Unit
) {
    val tokens = vox()
    val maxMs = cells.values.maxOrNull() ?: 0L
    val ramp = heatRamp()

    val nowPulse by rememberInfiniteTransition(label = "nowPulse").animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "nowPulseAlpha"
    )

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val labelWidth = 20.dp
        // One 24th of the grid width. Cells are this wide and inset by 1.5.dp,
        // so the coloured square is slot-3.dp and the pitch stays exactly slot —
        // which is what keeps the hour labels lined up with the columns.
        val slot = (maxWidth - labelWidth) / 24

        Column {
            // Hour labels, laid out over the same 24 slots as the rows below.
            Row(modifier = Modifier.fillMaxWidth()) {
                Spacer(modifier = Modifier.width(labelWidth))
                repeat(24) { hour ->
                    Box(
                        modifier = Modifier.width(slot),
                        contentAlignment = Alignment.Center
                    ) {
                        if (hour % 3 == 0) {
                            Text(
                                text = hour.toString(),
                                fontSize = 9.sp,
                                color = tokens.textTertiary
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            DayOfWeek.values().forEach { day ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(WeekdayStringRes.getValue(day)),
                        fontSize = 10.sp,
                        color = tokens.textTertiary,
                        modifier = Modifier.width(labelWidth)
                    )
                    repeat(24) { hour ->
                        val cell = RecordingHistoryRepository.Cell(day, hour)
                        HeatmapCell(
                            cell = cell,
                            level = heatLevel(cells[cell] ?: 0L, maxMs),
                            ramp = ramp,
                            isNow = day == nowCell.first && hour == nowCell.second,
                            isSelected = selected == cell,
                            pulseAlpha = nowPulse,
                            slot = slot,
                            onClick = { onSelect(cell) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HeatmapCell(
    cell: RecordingHistoryRepository.Cell,
    level: Int,
    ramp: List<Color>,
    isNow: Boolean,
    isSelected: Boolean,
    pulseAlpha: Float,
    slot: Dp,
    onClick: () -> Unit
) {
    val tokens = vox()

    Box(
        modifier = Modifier
            .size(slot)
            .padding(1.5.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(ramp[level])
            .then(
                when {
                    isSelected -> Modifier.border(
                        width = 1.5.dp,
                        color = tokens.textPrimary.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(3.dp)
                    )
                    isNow -> Modifier.border(
                        width = 1.5.dp,
                        color = tokens.accent.copy(alpha = pulseAlpha),
                        shape = RoundedCornerShape(3.dp)
                    )
                    else -> Modifier
                }
            )
            .clickable(onClick = onClick)
    )
}

@Composable
private fun HeatmapLegend() {
    val tokens = vox()
    val ramp = heatRamp()

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = stringResource(R.string.heatmap_less),
            fontSize = 10.sp,
            color = tokens.textTertiary
        )
        Spacer(modifier = Modifier.width(6.dp))
        ramp.forEach { color ->
            Box(
                modifier = Modifier
                    .padding(horizontal = 1.5.dp)
                    .size(10.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(color)
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = stringResource(R.string.heatmap_more),
            fontSize = 10.sp,
            color = tokens.textTertiary
        )
    }
}

/** Totals for the tapped cell, e.g. "수 14시 · 12분". */
@Composable
private fun HeatmapCaption(
    cell: RecordingHistoryRepository.Cell,
    ms: Long
) {
    val tokens = vox()
    val minutes = ms / 60000

    Text(
        text = "${stringResource(WeekdayStringRes.getValue(cell.dayOfWeek))} " +
            "${cell.hour}시 · ${minutes}분",
        style = MaterialTheme.typography.bodySmall,
        color = tokens.textSecondary
    )
}