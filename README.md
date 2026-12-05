# Lifelog Vox

An Android app for continuous audio lifelogging with on-device Voice Activity Detection (VAD) and automatic Google Drive backup.

## Overview

Lifelog Vox captures your daily conversations throughout the day, automatically removes silent periods using on-device VAD, and uploads the audio chunks to your personal Google Drive with accurate timestamp metadata.

### Key Features

- **Continuous Audio Capture**: Records 16kHz/16-bit/Mono PCM audio with support for built-in, wired, and Bluetooth microphones
- **On-Device VAD**: Uses Voice Activity Detection to skip silent periods, saving storage and battery
- **Metadata Logging**: Creates JSONL metadata files that map audio timestamps to real-world time for accurate STT processing
- **Automatic Chunk Rotation**: Rotates audio files at hour boundaries or when speech duration exceeds thresholds
- **Google Drive Sync**: Automatically uploads completed chunks to Google Drive using WorkManager
- **Background Operation**: Runs as a foreground service with notification controls

## Architecture

```
[Microphone Input]
       │ (16kHz, 16-bit, Mono PCM)
       ▼
[On-Device VAD Engine]
       ├── Silence (3-5s) ──▶ Pause recording (buffering)
       └── Speech detected ──▶ [Opus/AAC Encoder] ──▶ Local chunk files (.ogg / .m4a)
                     └── [Metadata Logger] ──▶ Segment mapping log (.jsonl)
                                                       │
                                    (Hourly / Speech-based rotation)
                                                       ▼
                                       [WorkManager Background Worker]
                                                       │ (Wi-Fi / Network available)
                                                       ▼
                                   [Google Drive API (Dedicated folder upload)]
                                                       │ (Upload verification complete)
                                                       ▼
                                           [Local source file auto-delete]
```

## Project Structure

```
app/
├── src/main/
│   ├── java/com/lifelog/vox/
│   │   ├── LifelogApplication.kt          # Application class
│   │   ├── MainActivity.kt                # Main activity
│   │   ├── audio/
│   │   │   ├── AudioCaptureManager.kt     # Audio recording management
│   │   │   ├── VADInterface.kt            # Voice Activity Detection
│   │   │   ├── AudioEncoderInterface.kt   # Audio encoding (Opus/AAC)
│   │   │   ├── MetadataLogger.kt          # JSONL metadata logging
│   │   │   └── ChunkRotationManager.kt    # File rotation logic
│   │   ├── service/
│   │   │   └── AudioCollectionService.kt  # Foreground service
│   │   ├── sync/
│   │   │   ├── DriveSyncWorker.kt         # WorkManager upload worker
│   │   │   └── DriveAuthManager.kt        # Google Drive authentication
│   │   ├── data/
│   │   │   └── PreferencesManager.kt      # DataStore preferences
│   │   └── ui/
│   │       ├── MainScreen.kt              # Main UI
│   │       ├── MainViewModel.kt           # UI state management
│   │       └── theme/                     # Compose theme
│   ├── res/
│   │   ├── values/                        # Strings, themes
│   │   ├── drawable/                      # Icons
│   │   └── xml/                           # Config files
│   └── AndroidManifest.xml
├── scripts/
│   └── download_silero_vad.sh             # VAD model download script
├── build.gradle.kts
└── proguard-rules.pro
```

## Requirements

- **Android SDK**: API 26+ (Android 8.0)
- **Kotlin**: 2.1.0+
- **Jetpack Compose**: For UI
- **Google Play Services**: For Drive authentication

## Setup

1. **Clone the repository**
   ```bash
   git clone <repository-url>
   cd lifelog-vox
   ```

2. **Download Silero VAD Model**
   ```bash
   # The model will be automatically downloaded on first build
   # Or download manually:
   ./scripts/download_silero_vad.sh
   ```

3. **Open in Android Studio**
   - Open the project in Android Studio
   - Let Gradle sync complete

4. **Configure Google Drive API**
   - Go to [Google Cloud Console](https://console.cloud.google.com/)
   - Create a new project or select an existing one
   - Enable the Google Drive API
   - Create OAuth 2.0 credentials (Android)
   - Add your package name: `com.lifelog.vox`
   - Add SHA-1 fingerprint of your debug keystore
   - Copy the Web Client ID and update in `DriveAuthManager.kt`

4. **Build and Run**
   ```bash
   ./gradlew assembleDebug
   ```

## Usage

1. **First Launch**
   - Grant microphone permission when prompted
   - Grant notification permission (Android 13+)
   - Grant Bluetooth permission (Android 12+) if using Bluetooth mic

2. **Start Recording**
   - Tap "Start Recording" on the main screen
   - The app will run as a foreground service with a notification

3. **Monitor Status**
   - The notification shows current status (recording/paused/stopped)
   - Main screen shows today's speech duration and pending uploads

4. **Control Recording**
   - Pause/Resume from notification or main screen
   - Stop recording when done

5. **Automatic Upload**
   - Completed chunks are automatically uploaded to Google Drive
   - Files are organized in `/Lifelog_Audio/YYYY/MM/DD/` folders
   - Local files are deleted after successful upload

## Configuration

The app can be configured through settings:

- **VAD Sensitivity**: Adjust voice activity detection threshold
- **Wi-Fi Only Upload**: Restrict uploads to Wi-Fi connections only
- **Microphone Priority**: Choose preferred microphone source

## Privacy & Security

- All audio is processed on-device
- No third-party servers - direct upload to your personal Google Drive
- Uses `drive.file` scope (minimal permissions)
- Audio files are deleted locally after successful upload
- All data stays in your Google Drive account

## Battery Optimization

For best results, exclude the app from battery optimization:

1. Go to Settings > Apps > Lifelog Vox > Battery
2. Select "Unrestricted" or "Don't optimize"

## Development

### Building

```bash
# Debug build
./gradlew assembleDebug

# Release build
./gradlew assembleRelease

# Run tests
./gradlew test

# Run instrumentation tests
./gradlew connectedAndroidTest
```

### Key Dependencies

- **Jetpack Compose**: Modern Android UI
- **Coroutines & Flow**: Asynchronous programming
- **WorkManager**: Background task scheduling
- **DataStore**: Preferences storage
- **Google API Client**: Drive API integration

## License

This project is for personal use. See LICENSE file for details.

## Acknowledgments

- Silero VAD for voice activity detection
- Google Drive API for cloud storage
- Android open source community