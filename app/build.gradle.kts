plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.ghosttap.agent"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.ghosttap.agent"
        minSdk = 26
        targetSdk = 34
        versionCode = 580
        versionName = "5.8.0"
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("ghosttap-debug.keystore")
            storePassword = "ghosttap123"
            keyAlias = "ghosttap"
            keyPassword = "ghosttap123"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:text-recognition-devanagari:16.0.1")
}
