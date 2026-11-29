plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val ghostKs = file("ghost.jks")

android {
    namespace = "uz.ghost.app"
    compileSdk = 34
    defaultConfig {
        applicationId = "uz.ghost.app"
        minSdk = 26
        targetSdk = 34
        versionCode = (project.findProperty("buildNumber") as String?)?.toIntOrNull() ?: 1
        versionName = "1.0"
    }
    signingConfigs {
        if (ghostKs.exists()) {
            create("ghost") {
                storeFile = ghostKs
                storeType = "pkcs12"
                storePassword = "ghostpass123"
                keyAlias = "ghost"
                keyPassword = "ghostpass123"
            }
        }
    }
    buildTypes {
        getByName("debug") {
            if (ghostKs.exists()) signingConfig = signingConfigs.getByName("ghost")
        }
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.1")
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // Telefonda ishlaydigan OCR (internetsiz, model ilova ichida)
    implementation("com.google.mlkit:text-recognition:16.0.1")
}
