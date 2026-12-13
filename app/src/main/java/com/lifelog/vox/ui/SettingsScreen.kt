package com.lifelog.vox.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lifelog.vox.R
import com.lifelog.vox.audio.AudioCaptureManager

/**
 * Settings screen.
 *
 * Exposes the preferences the capture pipeline actually reads: VAD sensitivity,
 * the preferred microphone, and Wi-Fi-only upload. All of them are picked up
 * when the next recording starts, not while one is running.
 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onDriveSignIn: () -> Unit,
    viewModel: SettingsViewModel = viewModel()
) {
    val vadSensitivity by viewModel.vadSensitivity.collectAsState()
    val preferredMicrophone by viewModel.preferredMicrophone.collectAsState()
    val wifiOnly by viewModel.isWifiOnlyUpload.collectAsState()
    val driveAccountEmail by viewModel.driveAccountEmail.collectAsState()

    val email = driveAccountEmail
    val driveStatusText = when {
        !viewModel.isDriveConfigured ->
            stringResource(R.string.settings_drive_needs_config)
        email != null ->
            stringResource(R.string.settings_drive_connected, email)
        else -> stringResource(R.string.settings_drive_signed_out)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.back)
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.settings),
                style = MaterialTheme.typography.titleLarge
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        SettingsSection(
            title = stringResource(R.string.settings_vad_sensitivity),
            hint = stringResource(R.string.settings_vad_hint)
        ) {
            // Commit on release rather than per frame, so dragging the slider
            // does not fire a DataStore write for every intermediate value.
            var draft by remember { mutableStateOf<Float?>(null) }
            Slider(
                value = draft ?: vadSensitivity,
                onValueChange = { draft = it },
                onValueChangeFinished = {
                    draft?.let(viewModel::setVadSensitivity)
                    draft = null
                },
                valueRange = 0f..1f
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        SettingsSection(
            title = stringResource(R.string.settings_microphone),
            hint = stringResource(R.string.settings_microphone_hint)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MicrophoneChoice.values().forEach { choice ->
                    val selected = preferredMicrophone == choice.value
                    TextButton(
                        onClick = { viewModel.setPreferredMicrophone(choice.value) },
                        colors = ButtonDefaults.textButtonColors(
                            containerColor = if (selected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                            } else {
                                Color.Transparent
                            }
                        )
                    ) {
                        Text(
                            text = stringResource(choice.labelRes),
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            fontSize = 14.sp
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        SettingsSection(
            title = stringResource(R.string.settings_wifi_only),
            hint = stringResource(R.string.settings_wifi_hint)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Spacer(modifier = Modifier.weight(1f))
                Switch(checked = wifiOnly, onCheckedChange = viewModel::setWifiOnlyUpload)
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        SettingsSection(
            title = stringResource(R.string.settings_drive_title),
            hint = stringResource(R.string.settings_drive_hint)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = driveStatusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                if (viewModel.isDriveConfigured) {
                    TextButton(
                        onClick = {
                            if (driveAccountEmail != null) {
                                viewModel.signOutDrive()
                            } else {
                                onDriveSignIn()
                            }
                        }
                    ) {
                        Text(
                            text = stringResource(
                                if (driveAccountEmail != null) {
                                    R.string.settings_drive_disconnect
                                } else {
                                    R.string.settings_drive_connect
                                }
                            )
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        Text(
            text = stringResource(R.string.settings_applies_next_recording),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** One labelled block of settings; [content] is laid out under the hint. */
@Composable
private fun SettingsSection(
    title: String,
    hint: String,
    content: @Composable () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(4.dp))
        content()
    }
}

/** The microphone choices offered in settings, matching the stored integers. */
enum class MicrophoneChoice(val value: Int, val labelRes: Int) {
    AUTO(AudioCaptureManager.MICROPHONE_AUTO, R.string.mic_choice_auto),
    BUILTIN(AudioCaptureManager.MICROPHONE_BUILTIN, R.string.mic_choice_builtin),
    WIRED(AudioCaptureManager.MICROPHONE_WIRED, R.string.mic_choice_wired),
    BLUETOOTH(AudioCaptureManager.MICROPHONE_BLUETOOTH, R.string.mic_choice_bluetooth),
}