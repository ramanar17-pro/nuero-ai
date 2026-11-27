plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Each GitHub build gets the next number, so Android accepts it as an update.
val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

android {
    namespace = "com.ramanar.nuero"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ramanar.nuero"
        minSdk = 26
        targetSdk = 36  // Google Play's current requirement (launch plan #4)
        versionCode = buildNumber
        versionName = "0.1.$buildNumber"
        // Real phones only (the voice models' native code is large): 32-bit and 64-bit ARM.
        ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
    }

    // Two builds from the same code (launch plan, 27 Nov):
    // - personal: the owner's own Nuero, unchanged (auto-send, SMS, SIM choice, his name and voice clips).
    // - play: the Google Play build - no Accessibility auto-send, no SEND_SMS, the user's own name, hands-free
    //   off by default, and Gemini through Nuero's token server (NUERO_TOKEN_URL) instead of a key in the app.
    flavorDimensions += "edition"
    productFlavors {
        create("personal") {
            dimension = "edition"
            buildConfigField("boolean", "PLAY", "false")
            buildConfigField("String", "TOKEN_URL", "\"\"")
        }
        create("play") {
            dimension = "edition"
            applicationId = "com.ramanar.nuero.play"  // permanent once uploaded to Play: check before the first upload
            buildConfigField("boolean", "PLAY", "true")
            buildConfigField("String", "TOKEN_URL", "\"${System.getenv("NUERO_TOKEN_URL") ?: ""}\"")
        }
    }

    // The signing key comes from GitHub Secrets (see tools/set_signing_secrets.py); never from the repo.
    val keystore = System.getenv("NUERO_KEYSTORE_FILE")
    signingConfigs {
        if (keystore != null) {
            create("release") {
                storeFile = file(keystore)
                storeType = "pkcs12"
                storePassword = System.getenv("NUERO_KEYSTORE_PASS")
                keyAlias = System.getenv("NUERO_KEY_ALIAS")
                keyPassword = System.getenv("NUERO_KEY_PASS")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (keystore != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        // sherpa-onnx's Android package is built with a newer Kotlin; its API is plain and works here.
        freeCompilerArgs += "-Xskip-metadata-version-check"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Vosk and the voice check both bring Android's C++ library; one copy is enough.
    packaging { jniLibs { pickFirsts += "**/libc++_shared.so" } }

    // shared/brain.json: Nuero's personality, the same file the laptop reads.
    sourceSets["main"].assets.srcDir("../../shared")
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    // Nuero Health's food scanner (back camera preview + one small picture a second).
    val camerax = "1.4.1"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    // Voice check (same models as the laptop). Downloaded by the GitHub build, see .github/workflows/android.yml.
    implementation(files("libs/sherpa-onnx.aar"))
    // Hands-free "Hey Nuero": Vosk, the same offline wake-word recogniser as the laptop.
    implementation("com.alphacephei:vosk-android:0.3.47@aar")
    implementation("net.java.dev.jna:jna:5.13.0@aar")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")  // the real org.json for JVM tests (Android's is a stub there)
}
