plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.magicalathlete.p2p"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.magicalathlete.p2p"
        minSdk = 26
        targetSdk = 34
        versionCode = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()?.plus(1)) ?: 1
        versionName = System.getenv("APP_VERSION_NAME") ?: "1.0-p2p"
    }

    signingConfigs {
        create("release") {
            // CI supplies the keystore path and credentials through GitHub Actions Secrets.
            storeFile = file(System.getenv("ANDROID_KEYSTORE_PATH") ?: "release-keystore.jks")
            storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD") ?: ""
            keyAlias = System.getenv("ANDROID_KEY_ALIAS") ?: ""
            keyPassword = System.getenv("ANDROID_KEY_PASSWORD") ?: ""
        }
    }

    buildTypes {
        getByName("release") {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        compose = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/INDEX.LIST"
            excludes += "/META-INF/io.netty.versions.properties"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.2")
    implementation("com.caverock:androidsvg-aar:1.4")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")

    // Servidor WebSocket embarcado no Host (CIO = 100% puro Kotlin, leve no Android)
    val ktorVersion = "2.3.12"
    implementation("io.ktor:ktor-server-core:$ktorVersion")
    implementation("io.ktor:ktor-server-cio:$ktorVersion")
    implementation("io.ktor:ktor-server-websockets:$ktorVersion")

    // Client WebSocket transport and JSON serialization used by the game protocol and updater.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")

    // QR generation on Host and Google Play services QR scanner on clients.
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")

    // Filament runtime and glTF 2.0 loader for native 3D board / runner assets.
    val filamentVersion = "1.57.1"
    implementation("com.google.android.filament:filament-android:$filamentVersion")
    implementation("com.google.android.filament:gltfio-android:$filamentVersion")
    implementation("com.google.android.filament:filament-utils-android:$filamentVersion")

    // Legacy ARCore/Sceneform remains optional while the independent backend is validated.
    implementation("com.gorisse.thomas.sceneform:sceneform:1.24.1")

    // Independent camera pipeline: AprilTag fiducial detection and pose estimation without ARCore.
    val cameraXVersion = "1.4.2"
    implementation("androidx.camera:camera-camera2:$cameraXVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraXVersion")
    implementation("androidx.camera:camera-view:$cameraXVersion")
    // solvePnP / Rodrigues / projectPoints for independent marker pose estimation.
    implementation("org.opencv:opencv:4.10.0")
    // Native AprilTag 36h11 detector; OpenCV AAR does not ship the ArUco contrib module.
    implementation("org.openftc:apriltag:2.2.0")
    // OpenFTC AprilTag Java wrapper references GeneralMatrixF from the FTC RobotCore runtime.
    implementation("org.firstinspires.ftc:RobotCore:12.0.0")

    // Deterministic JVM tests for the authoritative game engine.
    testImplementation("junit:junit:4.13.2")
    testImplementation(kotlin("test"))
}

// Keep the serialization runtime aligned with the Kotlin 1.9.24 compiler plugin.
configurations.configureEach {
    // RobotCore 12.0.0 bundles org.slf4j API classes; exclude the separate transitive JAR to avoid duplicate DEX classes.
    exclude(group = "org.slf4j", module = "slf4j-api")

    resolutionStrategy.force(
        "org.jetbrains.kotlinx:kotlinx-serialization-core:1.6.3",
        "org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3"
    )
}
