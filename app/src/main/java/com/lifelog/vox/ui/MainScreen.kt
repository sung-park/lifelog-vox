package com.lifelog.vox.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifelog.vox.R
import com.lifelog.vox.audio.MicrophoneType
import com.lifelog.vox.ui.theme.RecordingAmber
import com.lifelog.vox.ui.theme.RecordingGreen
import com.lifelog.vox.ui.theme.RecordingRed

/**
 * Main screen of the app.
 * Shows recording controls and status dashboard.
 */
@Composable
fun MainScreen(viewModel: MainViewModel) {
    val isRecording by viewModel.isRecording.collectAsState()
    val isPaused by viewModel.isPaused.collectAsState()
    val activeMicrophone by viewModel.activeMicrophone.collectAsState()
    val todaySpeechDuration by viewModel.todaySpeechDuration.collectAsState()
    val pendingUploads by viewModel.pendingUploads.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Status Card
        StatusCard(
            isRecording = isRecording,
            isPaused = isPaused,
            activeMicrophone = activeMicrophone
        )

        Spacer(modifier = Modifier.height(24.dp))

        // Recording Controls
        RecordingControls(
            isRecording = isRecording,
            isPaused = isPaused,
            onStartRecording = { viewModel.startRecording() },
            onStopRecording = { viewModel.stopRecording() },
            onPauseRecording = { viewModel.pauseRecording() },
            onResumeRecording = { viewModel.resumeRecording() }
        )

        Spacer(modifier = Modifier.height(24.dp))

        // Dashboard
        DashboardCard(
            todaySpeechDuration = todaySpeechDuration,
            pendingUploads = pendingUploads
        )

        Spacer(modifier = Modifier.height(24.dp))

        // Settings Button
        OutlinedButton(
            onClick = { viewModel.openSettings() },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                imageVector = Icons.Default.Settings,
                contentDescription = stringResource(R.string.settings),
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = stringResource(R.string.settings))
        }
    }
}

@Composable
fun StatusCard(
    isRecording: Boolean,
    isPaused: Boolean,
    activeMicrophone: MicrophoneType
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = when {
                !isRecording -> MaterialTheme.colorScheme.surfaceVariant
                isPaused -> RecordingAmber.copy(alpha = 0.2f)
                else -> RecordingGreen.copy(alpha = 0.2f)
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = when {
                    !isRecording -> stringResource(R.string.status_stopped)
                    isPaused -> stringResource(R.string.status_paused)
                    else -> stringResource(R.string.status_recording)
                },
                style = MaterialTheme.typography.headlineSmall,
                color = when {
                    !isRecording -> MaterialTheme.colorScheme.onSurfaceVariant
                    isPaused -> RecordingAmber
                    else -> RecordingGreen
                },
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = getMicStatusText(activeMicrophone),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun RecordingControls(
    isRecording: Boolean,
    isPaused: Boolean,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onPauseRecording: () -> Unit,
    onResumeRecording: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)
    ) {
        if (!isRecording) {
            Button(
                onClick = onStartRecording,
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = RecordingGreen
                )
            ) {
                Icon(
                    imageVector = Icons.Default.Mic,
                    contentDescription = stringResource(R.string.start_recording),
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.start_recording),
                    fontSize = 16.sp
                )
            }
        } else {
            if (isPaused) {
                Button(
                    onClick = onResumeRecording,
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = RecordingGreen
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = stringResource(R.string.resume),
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = stringResource(R.string.resume))
                }
            } else {
                Button(
                    onClick = onPauseRecording,
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = RecordingAmber
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.Pause,
                        contentDescription = stringResource(R.string.pause),
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = stringResource(R.string.pause))
                }
            }

            Button(
                onClick = onStopRecording,
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = RecordingRed
                )
            ) {
                Icon(
                    imageVector = Icons.Default.MicOff,
                    contentDescription = stringResource(R.string.stop_recording),
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = stringResource(R.string.stop_recording))
            }
        }
    }
}

@Composable
fun DashboardCard(
    todaySpeechDuration: String,
    pendingUploads: Int
) {
    Card(
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Text(
                text = stringResource(R.string.dashboard),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(bottom = 12.dp)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                DashboardItem(
                    label = stringResource(R.string.today_speech),
                    value = todaySpeechDuration
                )

                DashboardItem(
                    label = stringResource(R.string.pending_uploads),
                    value = pendingUploads.toString()
                )
            }
        }
    }
}

@Composable
fun DashboardItem(
    label: String,
    value: String
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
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