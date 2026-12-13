import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Google Drive OAuth client id lives in local.properties (gitignored, so it
// never lands in the repo); surfaced as a string resource for the auth code.
val driveWebClientId: String = Properties().apply {
    val propsFile = rootProject.file("local.properties")
    if (propsFile.exists()) {
        propsFile.inputStream().use { load(it) }
    }
}.getProperty("driveWebClientId") ?: ""

android {
    namespace = "com.lifelog.vox"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.lifelog.vox"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
        resValue("string", "drive_web_client_id", driveWebClientId)
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    packaging {
        resources {
            excludes += "META-INF/INDEX.LIST"
            excludes += "META-INF/DEPENDENCIES"
            excludes += "META-INF/LICENSE"
            excludes += "META-INF/LICENSE.txt"
            excludes += "META-INF/license.txt"
            excludes += "META-INF/NOTICE"
            excludes += "META-INF/NOTICE.txt"
            excludes += "META-INF/notice.txt"
            excludes += "META-INF/*.kotlin_module"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    // AndroidX Core
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation("androidx.activity:activity-compose:1.9.3")

    // Coroutines
    implementation(libs.kotlinx.coroutines.android)

    // WorkManager
    implementation(libs.androidx.work.runtime.ktx)

    // DataStore (Preferences)
    implementation(libs.androidx.datastore.preferences)

    // Google Play Services Auth
    implementation(libs.play.services.auth)

    // Google API Client (Drive)
    implementation(libs.google.api.client.android)
    implementation(libs.google.api.client.googleapis)
    implementation(libs.google.http.client.android)

    // JSON
    implementation(libs.kotlinx.serialization.json)

    // ONNX Runtime for Silero VAD
    implementation("com.microsoft.onnxruntime:onnxruntime-mobile:1.16.3")

    // Testing
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)
}

// Download Silero VAD model before building
val downloadSileroVad by tasks.registering(Exec::class) {
    description = "Download Silero VAD ONNX model"
    group = "build"

    // Run the download script
    commandLine("bash", "${rootDir}/scripts/download_silero_vad.sh")

    // Only run if model doesn't exist
    onlyIf {
        !file("${projectDir}/src/main/assets/silero_vad.onnx").exists()
    }
}

// Make sure model is downloaded before assembling
tasks.named("preBuild") {
    dependsOn(downloadSileroVad)
}