plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.campusfold.tracker"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.campusfold.tracker"
        minSdk = 26
        targetSdk = 35
        versionCode = 250
        versionName = "2.5.0"
        manifestPlaceholders["appName"] = "CampusFold"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    val releaseKeystorePath = System.getenv("KEYSTORE_PATH")
    val releaseKeystorePassword = System.getenv("KEYSTORE_PASSWORD")
    val releaseKeyAlias = System.getenv("KEY_ALIAS")
    val releaseKeyPassword = System.getenv("KEY_PASSWORD")
    val hasReleaseSigning = !releaseKeystorePath.isNullOrBlank() &&
        !releaseKeystorePassword.isNullOrBlank() &&
        !releaseKeyAlias.isNullOrBlank() &&
        !releaseKeyPassword.isNullOrBlank()
    val allowUnsignedRelease =
        project.findProperty("allowUnsignedRelease")?.toString()?.toBoolean() == true
    val isReleaseTaskRequested =
        gradle.startParameter.taskNames.any { it.contains("Release", ignoreCase = true) }
    if (isReleaseTaskRequested && !hasReleaseSigning && !allowUnsignedRelease) {
        throw org.gradle.api.GradleException(
            "Release signing env vars (KEYSTORE_PATH, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD) " +
                "are required unless -PallowUnsignedRelease=true is passed."
        )
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseKeystorePath!!)
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            // Uses default Android debug keystore
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/DEPENDENCIES"
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.activity:activity-compose:1.9.1")

    // Jetpack Compose BOM & UI
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.4")

    // Room Database (2.8.4 for Kotlin 2.3.x & KSP 2.3.x compatibility)
    val roomVersion = "2.8.4"
    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")

    // SQLCipher for encrypted Room database
    implementation("net.zetetic:sqlcipher-android:4.6.1")
    implementation("androidx.sqlite:sqlite-ktx:2.4.0")

    // LiteRT-LM >= 0.14 calls SendChannel.close$default as an interface static; only
    // coroutines >= 1.11.0 provides it (LiteRT-LM 0.14+ otherwise fails with NoSuchMethodError).
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    // DataStore Preferences
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // LiteRT-LM (Local On-Device AI)
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.16.1")

    // Compose Tooling Debug
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    // Parser Core (Financial SMS & notification parsing)
    implementation(project(":parser-core"))

    // WorkManager (2.12.0 for kotlinx-coroutines 1.11.x & Android 16/17 compatibility)
    implementation("androidx.work:work-runtime-ktx:2.12.0")

    // OpenCSV for RFC-4180 bank spreadsheet parsing (PennyWise AI statement stack)
    implementation("com.opencsv:opencsv:5.12.0")

    // On-device PDF parsing (supports unencrypted & password-protected bank statements)
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    // Unit Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
