plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Jeder GitHub-Build bekommt eine höhere Versionsnummer -> Updates lassen sich drüberinstallieren
val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toIntOrNull() ?: 1

android {
    namespace = "com.nova.player"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.nova.player"
        minSdk = 22          // Fire TV Stick (1./2. Gen) = Fire OS 5 / API 22
        targetSdk = 34
        versionCode = 100 + buildNumber
        versionName = "1.1.$buildNumber"
    }

    signingConfigs {
        // Fester Schlüssel im Repo, damit jede neue APK als Update über die alte passt
        create("nova") {
            storeFile = file("nova.keystore")
            storePassword = "novaplayer"
            keyAlias = "nova"
            keyPassword = "novaplayer"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("nova")
        }
        debug {
            signingConfig = signingConfigs.getByName("nova")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
        disable += "UnsafeOptInUsageError"
    }
}

dependencies {
    val media3 = "1.5.1"
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    implementation("androidx.media3:media3-common:$media3")
    implementation("androidx.media3:media3-datasource:$media3")
    implementation("androidx.media3:media3-extractor:$media3")
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-ui:$media3")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil:2.7.0")
    implementation("com.google.zxing:core:3.5.3")   // QR-Code für das Web-Panel

    testImplementation("junit:junit:4.13.2")
}
