import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "cc.gaoxun.tvplayer"
    compileSdk = 36

    defaultConfig {
        applicationId = "cc.gaoxun.tvplayer"
        minSdk = 24
        targetSdk = 36
        versionCode = 10
        versionName = "1.5.1"
        // The only native code is FFmpeg, kept for one ABI (64-bit ARM unless -Pabi=...), so the APK installs only there.
        ndk { abiFilters += (findProperty("abi") as String?) ?: "arm64-v8a" }
    }

    signingConfigs {
        create("release") {
            val store = System.getenv("TVPLAYER_KEYSTORE")
            if (store != null) {
                storeFile = file(store)
                storePassword = System.getenv("TVPLAYER_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("TVPLAYER_KEY_ALIAS")
                keyPassword = System.getenv("TVPLAYER_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = if (System.getenv("TVPLAYER_KEYSTORE") != null)
                signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    lint {
        disable += setOf("GradleDependency", "AndroidGradlePluginVersion", "ChromeOsAbiSupport",
            "SelectedPhotoAccess", "VectorRaster", "DataExtractionRules")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    val media3 = "1.9.4"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    // FFmpeg audio decoders (AC3, E-AC3, DTS, TrueHD...) for files the TV can't decode itself.
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-ktx:1.11.0")
    testImplementation("junit:junit:4.13.2")
}
