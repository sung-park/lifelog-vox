package com.lifelog.vox

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lifelog.vox.service.AudioCollectionService
import com.lifelog.vox.ui.MainScreen
import com.lifelog.vox.ui.theme.LifelogVoxTheme

/**
 * Main activity for Lifelog Vox.
 * Handles permissions and displays the main UI.
 */
class MainActivity : ComponentActivity() {

    private lateinit var powerManager: PowerManager

    private val requiredPermissions = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_CONNECT)
        }
    }.toTypedArray()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.values.all { it }
        if (allGranted) {
            Toast.makeText(
                this,
                getString(R.string.permissions_granted),
                Toast.LENGTH_SHORT
            ).show()

            // Request battery optimization exemption after permissions granted
            requestBatteryOptimizationExemption()
        } else {
            Toast.makeText(
                this,
                getString(R.string.permissions_denied),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager

        checkAndRequestPermissions()

        setContent {
            LifelogVoxTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    MainScreen(viewModel = viewModel())
                }
            }
        }
    }

    private fun checkAndRequestPermissions() {
        val missingPermissions = requiredPermissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (missingPermissions.isNotEmpty()) {
            permissionLauncher.launch(missingPermissions.toTypedArray())
        } else {
            // Permissions already granted, check battery optimization
            requestBatteryOptimizationExemption()
        }
    }

    private fun requestBatteryOptimizationExemption() {
        if (!powerManager.isIgnoringBatteryOptimizations(packageName)) {
            // Show dialog explaining why this is needed
            Toast.makeText(
                this,
                getString(R.string.battery_optimization_request),
                Toast.LENGTH_LONG
            ).show()

            // Request exemption
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }

            try {
                startActivity(intent)
            } catch (e: Exception) {
                // Fallback to general battery settings
                val fallbackIntent = Intent(Settings.ACTION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                }
                startActivity(fallbackIntent)
            }
        }
    }

    fun startAudioService() {
        val intent = Intent(this, AudioCollectionService::class.java).apply {
            action = AudioCollectionService.ACTION_START
        }
        ContextCompat.startForegroundService(this, intent)
    }

    fun stopAudioService() {
        val intent = Intent(this, AudioCollectionService::class.java).apply {
            action = AudioCollectionService.ACTION_STOP
        }
        startService(intent)
    }

    fun pauseAudioService() {
        val intent = Intent(this, AudioCollectionService::class.java).apply {
            action = AudioCollectionService.ACTION_PAUSE
        }
        startService(intent)
    }

    fun resumeAudioService() {
        val intent = Intent(this, AudioCollectionService::class.java).apply {
            action = AudioCollectionService.ACTION_RESUME
        }
        startService(intent)
    }
}