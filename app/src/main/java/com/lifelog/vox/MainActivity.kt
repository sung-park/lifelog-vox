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
import android.util.Log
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
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lifelog.vox.service.AudioCollectionService
import com.lifelog.vox.sync.DriveAuthManager
import com.lifelog.vox.ui.MainScreen
import com.lifelog.vox.ui.PermissionScreen
import com.lifelog.vox.ui.RecordingsScreen
import com.lifelog.vox.ui.SettingsScreen
import com.lifelog.vox.ui.SettingsViewModel
import com.lifelog.vox.ui.theme.LifelogVoxTheme

/**
 * Main activity for Lifelog Vox.
 * Handles permissions and displays the main UI.
 */
class MainActivity : ComponentActivity() {

    companion object {
        private const val TAG = "MainActivity"
    }

    private lateinit var powerManager: PowerManager

    private val requiredPermissions = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        add(Manifest.permission.READ_PHONE_STATE)
    }.toTypedArray()

    private var permissionsGranted by mutableStateOf(false)

    // Activity-scoped, so the settings screen's viewModel() resolves to the
    // same instance the sign-in result is delivered to.
    private lateinit var settingsViewModel: SettingsViewModel

    private val driveSignInLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        settingsViewModel.onDriveSignInResult(result.data)
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        Log.i(
            TAG,
            "Permission result received: " +
                permissions.entries.joinToString { "${it.key} -> ${it.value}" }
        )

        val allGranted = permissions.values.all { it }
        permissionsGranted = allGranted

        if (allGranted) {
            // All permissions granted - proceed to main screen
            // Request battery optimization exemption
            Log.i(TAG, "All required permissions granted")
            requestBatteryOptimizationExemption()
        } else {
            // Some permissions denied - show which ones
            val deniedPermissions = permissions.filterValues { !it }.keys
            Log.w(TAG, "Denied permissions: [${deniedPermissions.joinToString()}]")
            // Log rationale state to distinguish "permanently denied" from "denied once"
            logPermissionStates("after permission result")

            // A denied permission whose rationale flag is false will never show its
            // dialog again (permanently denied, or notifications disabled in system
            // settings). Detect that and send the user to Settings instead of
            // re-launching a dialog that cannot appear.
            val permanentlyDenied = deniedPermissions.filter {
                !ActivityCompat.shouldShowRequestPermissionRationale(this, it)
            }

            if (permanentlyDenied.isNotEmpty()) {
                Log.w(
                    TAG,
                    "Permanently denied (dialog will not reappear): " +
                        "[${permanentlyDenied.joinToString()}]"
                )
                Toast.makeText(
                    this,
                    "Some permissions were permanently denied.\n" +
                        "Opening Settings - please enable them manually.",
                    Toast.LENGTH_LONG
                ).show()
                openSettingsForDeniedPermissions(permanentlyDenied.toSet())
            } else {
                val deniedList = deniedPermissions.joinToString("\n•") {
                    when (it) {
                        Manifest.permission.RECORD_AUDIO -> "Microphone"
                        Manifest.permission.POST_NOTIFICATIONS -> "Notifications"
                        Manifest.permission.BLUETOOTH_CONNECT -> "Bluetooth"
                        Manifest.permission.READ_PHONE_STATE -> "Phone State"
                        else -> it
                    }
                }

                Toast.makeText(
                    this,
                    "Some permissions were denied:\n•$deniedList\n\nPlease grant them in Settings.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.i(
            TAG,
            "onCreate: SDK_INT=${Build.VERSION.SDK_INT}, " +
                "device=${Build.MANUFACTURER} ${Build.MODEL}"
        )

        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        settingsViewModel = ViewModelProvider(this)[SettingsViewModel::class.java]

        // Check permissions without requesting them immediately
        checkPermissionsStatus()

        setContent {
            LifelogVoxTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    if (permissionsGranted) {
                        var showRecordings by remember { mutableStateOf(false) }
                        var showSettings by remember { mutableStateOf(false) }
                        when {
                            showRecordings -> {
                                Log.d(TAG, "Composing RecordingsScreen")
                                RecordingsScreen(onBack = { showRecordings = false })
                            }
                            showSettings -> {
                                Log.d(TAG, "Composing SettingsScreen")
                                SettingsScreen(
                                    onBack = { showSettings = false },
                                    onDriveSignIn = {
                                        driveSignInLauncher.launch(
                                            DriveAuthManager(this).signInIntent()
                                        )
                                    }
                                )
                            }
                            else -> {
                                Log.d(TAG, "Composing MainScreen")
                                MainScreen(
                                    viewModel = viewModel(),
                                    onOpenRecordings = { showRecordings = true },
                                    onOpenSettings = { showSettings = true }
                                )
                            }
                        }
                    } else {
                        Log.d(TAG, "Composing PermissionScreen")
                        PermissionScreen(
                            onRequestPermissions = {
                                Log.i(TAG, "User tapped grant-permissions button")
                                requestPermissions()
                            }
                        )
                    }
                }
            }
        }
        Log.i(TAG, "onCreate finished, initial permissionsGranted=$permissionsGranted")
    }

    override fun onResume() {
        super.onResume()
        // Re-check on every resume: the user may have enabled permissions
        // (e.g. notifications) in Settings and returned. This updates the
        // UI state so MainScreen appears without another tap.
        Log.d(TAG, "onResume: re-checking permission state")
        checkPermissionsStatus()
    }

    private fun checkPermissionsStatus() {
        permissionsGranted = areAllPermissionsGranted()
        logPermissionStates("checkPermissionsStatus")
    }

    private fun areAllPermissionsGranted(): Boolean = requiredPermissions.all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Logs the runtime state of every required permission:
     * grant status plus shouldShowRequestPermissionRationale, which tells
     * "never asked" (false) apart from "permanently denied" (false) only
     * in combination with the launcher result.
     */
    private fun logPermissionStates(stage: String) {
        val detail = requiredPermissions.joinToString(separator = "\n") { perm ->
            val granted = ContextCompat.checkSelfPermission(
                this, perm
            ) == PackageManager.PERMISSION_GRANTED
            val rationale = ActivityCompat.shouldShowRequestPermissionRationale(this, perm)
            val hint = when {
                granted -> ""
                !rationale -> "  (never asked or permanently denied)"
                else -> "  (asked before, not granted)"
            }
            "  $perm: granted=$granted, shouldShowRationale=$rationale$hint"
        }
        Log.i(TAG, "$stage: allGranted=${areAllPermissionsGranted()}\n$detail")
    }

    private fun requestPermissions() {
        val missingPermissions = requiredPermissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        Log.i(TAG, "requestPermissions: missing=[${missingPermissions.joinToString()}]")

        if (missingPermissions.isNotEmpty()) {
            Log.i(
                TAG,
                "Launching permission request for ${missingPermissions.size} permission(s)"
            )
            permissionLauncher.launch(missingPermissions.toTypedArray())
        } else {
            Log.i(TAG, "No missing permissions, proceeding without launcher")
            permissionsGranted = true
            requestBatteryOptimizationExemption()
        }
    }

    private fun requestBatteryOptimizationExemption() {
        val isIgnoring = powerManager.isIgnoringBatteryOptimizations(packageName)
        Log.i(TAG, "Battery optimization exemption already active: $isIgnoring")

        if (!isIgnoring) {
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
                Log.i(TAG, "Battery optimization request activity launched")
            } catch (e: Exception) {
                Log.w(TAG, "Battery optimization intent failed, falling back to app settings", e)
                // Fallback to general battery settings
                val fallbackIntent = Intent(Settings.ACTION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                }
                try {
                    startActivity(fallbackIntent)
                    Log.i(TAG, "Fallback app-settings activity launched")
                } catch (e2: Exception) {
                    Log.e(TAG, "Failed to launch any battery settings activity", e2)
                }
            }
        }
    }

    /**
     * Opens the Settings screen where the user can manually grant the given
     * denied permissions. Notification permissions go to the app's notification
     * settings (the only place they can be re-enabled once permanently denied);
     * everything else goes to the app details page.
     */
    private fun openSettingsForDeniedPermissions(denied: Set<String>) {
        val intent = if (Manifest.permission.POST_NOTIFICATIONS in denied) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            }
        } else {
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName")
            )
        }

        try {
            startActivity(intent)
            Log.i(TAG, "Opened settings screen for denied permissions: [${denied.joinToString()}]")
        } catch (e: Exception) {
            Log.w(TAG, "Primary settings intent failed, falling back to app details", e)
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:$packageName")
                    )
                )
                Log.i(TAG, "Opened app details settings as fallback")
            } catch (e2: Exception) {
                Log.e(TAG, "Failed to open any settings screen", e2)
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