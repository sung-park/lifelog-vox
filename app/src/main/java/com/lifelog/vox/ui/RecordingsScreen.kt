package com.lifelog.vox.ui

import android.content.Context
import android.media.MediaPlayer
import android.os.StatFs
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifelog.vox.LifelogApplication
import com.lifelog.vox.R
import com.lifelog.vox.ui.theme.VoxDimens
import com.lifelog.vox.ui.theme.vox
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Target AAC bitrate the chunks are encoded at, used to estimate a chunk's
 * length from its size. Chunks contain speech only, so size / bitrate is a
 * close approximation of how much audio the file holds.
 */
private const val AAC_BYTES_PER_SECOND = 48_000 / 8

/**
 * List of recorded audio chunks with tap-to-play playback and swipe-to-delete.
 *
 * Reads the `.m4a` files written by [com.lifelog.vox.audio.Mp4AudioWriter] and
 * plays them back with [MediaPlayer]. Newest first (file names are timestamps).
 * Each row shows when the chunk started, how long it is and how big it is, so
 * the list is usable for tidying up rather than just playback. A storage card
 * above the list puts that footprint next to what the partition has left.
 *
 * A swipe parks the file in a trash folder rather than erasing it, and the
 * snackbar offers an undo that moves it back. The trash is emptied on the next
 * app launch (see [LifelogApplication]), so an undo only works within a session.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val tokens = vox()
    val audioDir = File(context.filesDir, LifelogApplication.AUDIO_CHUNKS_DIR)
    val trashDir = File(context.filesDir, LifelogApplication.RECORDING_TRASH_DIR)

    val recordings = remember {
        mutableStateListOf<File>().also { list ->
            audioDir.listFiles()
                ?.filter { it.extension == "m4a" }
                ?.sortedByDescending { it.name }
                ?.let(list::addAll)
        }
    }

    var playingFile by remember { mutableStateOf<File?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    val mediaPlayer = remember { mutableStateOf<MediaPlayer?>(null) }

    // Storage snapshot, refreshed whenever the list changes. StatFs and the
    // directory walk are cheap enough to redo on every list mutation.
    val storage = remember(recordings.size) {
        readStorageInfo(context, audioDir, trashDir)
    }

    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    // Stop and free the player when this screen leaves the composition.
    DisposableEffect(Unit) {
        onDispose {
            mediaPlayer.value?.release()
            mediaPlayer.value = null
        }
    }

    Scaffold(
        containerColor = tokens.background,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(VoxDimens.ScreenPadding)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.back),
                        tint = tokens.textPrimary
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.recordings_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = recordingSummary(recordings.size, recordings.sumOf { it.length() }),
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(VoxDimens.SectionSpacing))

            // How much of the partition the recordings hold, next to what is
            // left on it — the tidy-up question this screen exists for.
            StorageCard(storage)

            Spacer(modifier = Modifier.height(VoxDimens.SectionSpacing))

            if (recordings.isEmpty()) {
                Text(
                    text = stringResource(R.string.recordings_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = tokens.textSecondary,
                    modifier = Modifier.padding(32.dp)
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(recordings) { file ->
                        SwipeToDeleteRecording(
                            title = formatRecordingTitle(file.name),
                            meta = formatChunkMeta(file),
                            isThisPlaying = playingFile == file && isPlaying,
                            onPlayPause = {
                                val current = mediaPlayer.value
                                if (current != null && playingFile == file) {
                                    // Same track: toggle pause / resume.
                                    if (current.isPlaying) {
                                        current.pause()
                                        isPlaying = false
                                    } else {
                                        current.start()
                                        isPlaying = true
                                    }
                                } else {
                                    // Different track (or none loaded): play the new one.
                                    current?.release()
                                    val mp = MediaPlayer()
                                    try {
                                        mp.setDataSource(file.absolutePath)
                                        mp.setOnPreparedListener {
                                            it.start()
                                            isPlaying = true
                                        }
                                        mp.setOnCompletionListener {
                                            isPlaying = false
                                        }
                                        mp.prepareAsync()
                                        mediaPlayer.value = mp
                                        playingFile = file
                                    } catch (e: Exception) {
                                        mp.release()
                                        mediaPlayer.value = null
                                        playingFile = null
                                    }
                                }
                            },
                            onDismissed = {
                                trashDir.mkdirs()
                                val trashed = File(trashDir, file.name)
                                if (file.renameTo(trashed)) {
                                    recordings.remove(file)
                                    scope.launch {
                                        val result = snackbarHostState.showSnackbar(
                                            message = context.getString(
                                                R.string.recording_deleted,
                                                formatRecordingTitle(file.name)
                                            ),
                                            actionLabel = context.getString(R.string.undo)
                                        )
                                        if (result == SnackbarResult.ActionPerformed) {
                                            if (trashed.renameTo(file)) {
                                                recordings.add(file)
                                                recordings.sortByDescending { it.name }
                                            }
                                        }
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

/**
 * A recordings row that can be swiped away to delete. [onDismissed] fires once
 * per row, when the swipe settles in the dismiss direction.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeToDeleteRecording(
    title: String,
    meta: String,
    isThisPlaying: Boolean,
    onPlayPause: () -> Unit,
    onDismissed: () -> Unit
) {
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { it == SwipeToDismissBoxValue.EndToStart }
    )

    var dismissed by remember { mutableStateOf(false) }
    LaunchedEffect(dismissState.currentValue) {
        if (!dismissed && dismissState.currentValue == SwipeToDismissBoxValue.EndToStart) {
            dismissed = true
            onDismissed()
        }
    }

    SwipeToDismissBox(
        state = dismissState,
        modifier = Modifier.fillMaxWidth(),
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(vox().destructive.copy(alpha = 0.18f)),
                contentAlignment = Alignment.CenterEnd
            ) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = stringResource(R.string.delete_recording),
                    tint = vox().destructive,
                    modifier = Modifier.padding(end = 20.dp)
                )
            }
        }
    ) {
        RecordingItem(
            title = title,
            meta = meta,
            isThisPlaying = isThisPlaying,
            onPlayPause = onPlayPause
        )
    }
}

@Composable
fun RecordingItem(
    title: String,
    meta: String,
    isThisPlaying: Boolean,
    onPlayPause: () -> Unit
) {
    val tokens = vox()

    VoxCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = tokens.textPrimary
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary
                )
            }
            IconButton(onClick = onPlayPause) {
                Icon(
                    imageVector = if (isThisPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = tokens.accent
                )
            }
        }
    }
}

/**
 * Turn a `yyyyMMdd_HHmmss.m4a` file name into a readable date/time label.
 */
private fun formatRecordingTitle(name: String): String {
    return try {
        val base = name.substringBeforeLast('.')
        val parsed = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).parse(base)
        if (parsed != null) {
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(parsed)
        } else {
            base
        }
    } catch (e: Exception) {
        name
    }
}

/** "12분 · 3.4MB" — how long the chunk is and how much space it takes. */
private fun formatChunkMeta(file: File): String {
    val bytes = file.length()
    val duration = formatDuration(bytes * 1000L / AAC_BYTES_PER_SECOND)
    return "$duration · ${formatSize(bytes)}"
}

private fun formatDuration(ms: Long): String {
    val totalMinutes = ms / 60000
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return if (hours > 0) "${hours}시간 ${minutes}분" else "${minutes}분"
}

private fun formatSize(bytes: Long): String {
    val gigabytes = bytes / (1024.0 * 1024.0 * 1024.0)
    if (gigabytes >= 1.0) {
        return String.format(Locale.US, "%.1fGB", gigabytes)
    }
    val megabytes = bytes / (1024.0 * 1024.0)
    return if (megabytes >= 1.0) {
        String.format(Locale.US, "%.1fMB", megabytes)
    } else {
        "${bytes / 1024}KB"
    }
}

/** Storage snapshot for the list header: partition totals and audio footprint. */
private data class StorageInfo(
    val totalBytes: Long,
    val freeBytes: Long,
    val audioBytes: Long
)

/**
 * Reads the partition the app's files live on ([Context.getFilesDir]) plus the
 * space the recording files currently occupy. Trashed chunks count: they still
 * take up room until the next launch empties the trash.
 */
private fun readStorageInfo(context: Context, audioDir: File, trashDir: File): StorageInfo {
    val stat = StatFs(context.filesDir.absolutePath)
    val audioBytes = listOf(audioDir, trashDir).sumOf { dir ->
        dir.listFiles()
            ?.filter { it.extension == "m4a" }
            ?.sumOf { it.length() } ?: 0L
    }
    return StorageInfo(
        totalBytes = stat.blockCountLong * stat.blockSizeLong,
        freeBytes = stat.availableBlocksLong * stat.blockSizeLong,
        audioBytes = audioBytes
    )
}

/** Height of the storage bar; the corners round to half of it. */
private val STORAGE_BAR_HEIGHT = 10.dp

/**
 * The partition as one stacked bar — recordings in accent, other data the app
 * holds in muted grey, free space as the recessed remainder — with a caption
 * in the same order, so footprint and headroom read at a glance instead of as
 * three numbers to reconcile by hand.
 */
@Composable
private fun StorageCard(storage: StorageInfo) {
    val tokens = vox()
    val total = storage.totalBytes.coerceAtLeast(1L)
    val free = storage.freeBytes.coerceIn(0L, total)
    val used = total - free
    val audio = storage.audioBytes.coerceIn(0L, used)
    val other = used - audio
    val otherColor = tokens.textTertiary.copy(alpha = 0.45f)

    Column {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.storage_title),
                style = MaterialTheme.typography.titleSmall,
                color = tokens.textPrimary
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "${stringResource(R.string.storage_total)} ${formatSize(total)}",
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textTertiary
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(STORAGE_BAR_HEIGHT)
                .clip(RoundedCornerShape(STORAGE_BAR_HEIGHT / 2))
                .background(tokens.surfaceSecondary)
        ) {
            StorageSegment(audio, total, tokens.accent)
            StorageSegment(other, total, otherColor)
        }

        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = stringResource(
                R.string.storage_caption,
                formatSize(audio),
                formatPercent(audio * 100.0 / total),
                formatSize(other),
                formatSize(free)
            ),
            style = MaterialTheme.typography.bodySmall,
            color = tokens.textSecondary
        )
    }
}

/** One proportional slice of the bar; zero-byte slices take no space. */
@Composable
private fun StorageSegment(bytes: Long, total: Long, color: Color) {
    if (bytes > 0) {
        Box(
            modifier = Modifier
                .fillMaxWidth(bytes.toFloat() / total)
                .fillMaxHeight()
                .background(color)
        )
    }
}

/** "2.1%" under 10, "45%" at or above it, so the caption stays compact. */
private fun formatPercent(value: Double): String =
    if (value >= 10) {
        String.format(Locale.US, "%.0f%%", value)
    } else {
        String.format(Locale.US, "%.1f%%", value)
    }

/** "5개 · 총 1시간 12분" for the list header. */
@Composable
private fun recordingSummary(count: Int, totalBytes: Long): String {
    val totalMinutes = (totalBytes * 1000L / AAC_BYTES_PER_SECOND) / 60000
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    val total = if (hours > 0) "${hours}시간 ${minutes}분" else "${minutes}분"
    return stringResource(R.string.recordings_summary, count, total)
}