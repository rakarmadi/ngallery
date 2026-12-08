import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.baselineprofile)
}

android {
    namespace = "dev.raka.ngallery"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "dev.raka.ngallery"
        minSdk = 30
        targetSdk = 36
        versionCode = 2
        versionName = "0.1.1-beta"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Target device is Galaxy S26: arm64 only. -Pngallery.emulator adds x86_64 (e.g. baseline profile on the emulator).
        ndk {
            abiFilters += "arm64-v8a"
            if (providers.gradleProperty("ngallery.emulator").isPresent) abiFilters += "x86_64"
        }
    }

    signingConfigs {
        create("release") {
            // Credentials live in local.properties (gitignored, as is *.jks). Back up both.
            val props = Properties()
            rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(props::load)
            storeFile = rootProject.file(props.getProperty("ngallery.keystore", "ngallery-release.jks"))
            storePassword = props.getProperty("ngallery.keystore.password", "")
            keyAlias = props.getProperty("ngallery.key.alias", "ngallery")
            keyPassword = props.getProperty("ngallery.key.password", "")
        }
    }

    buildTypes {
        debug {
            ndk { abiFilters += "x86_64" } // emulator
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

baselineProfile {
    dexLayoutOptimization = true
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui.compose)
    baselineProfile(project(":baselineprofile"))
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
