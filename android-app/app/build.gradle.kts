import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// GitHub Actions memakai environment variable; di HP memakai android-app/keystore.properties.
val lokal = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun rahasia(env: String, key: String): String? = System.getenv(env) ?: lokal.getProperty(key)
val keystore = rahasia("KEYSTORE_FILE", "storeFile")

android {
    namespace = "id.agent.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "id.agent.app"
        minSdk = 26
        targetSdk = 35
        // Selalu naik agar APK baru diterima sebagai update oleh Android.
        versionCode = (System.currentTimeMillis() / 60000).toInt()
        versionName = "2.0.0"
    }

    signingConfigs {
        create("tetap") {
            if (keystore != null) {
                storeFile = file(keystore)
                storePassword = rahasia("KEYSTORE_PASSWORD", "password")
                keyAlias = rahasia("KEY_ALIAS", "alias")
                keyPassword = rahasia("KEYSTORE_PASSWORD", "password")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName(if (keystore != null) "tetap" else "debug")
        }
    }

    buildFeatures { compose = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES", "META-INF/LICENSE", "META-INF/LICENSE.txt",
                "META-INF/NOTICE", "META-INF/NOTICE.txt", "META-INF/*.kotlin_module",
                "META-INF/AL2.0", "META-INF/LGPL2.1"
            )
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Jaringan: OkHttp untuk REST + SSE streaming native.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Basis data sesi lokal (Room + SQLite).
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
}
