import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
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
        applicationId = "id.agent.app"; minSdk = 26; targetSdk = 35
        versionCode = (System.currentTimeMillis() / 60000).toInt(); versionName = "2.0"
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
    buildTypes { release { signingConfig = signingConfigs.getByName(if (keystore != null) "tetap" else "debug") } }
    buildFeatures { compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
