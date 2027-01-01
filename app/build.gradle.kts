import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Version: CI passes VERSION_NAME from the tag (v1.2.3 -> 1.2.3); locally it comes from gradle.properties.
val appVersion: String = System.getenv("VERSION_NAME")?.removePrefix("v") ?: (findProperty("appVersion") as String)
val appVersionCode: Int = appVersion.split('.', '-').take(3).map { it.toIntOrNull() ?: 0 }
    .let { (it + listOf(0, 0, 0)).take(3) }.let { (ma, mi, pa) -> ma * 10000 + mi * 100 + pa }

// Release signing: env vars (CI) or ~/.android-keys/torrshelf-local.properties (developer machine).
// Without them the release build falls back to the debug key, which cannot update a released install.
val signProps = Properties().apply {
    val f = File(System.getProperty("user.home"), ".android-keys/torrshelf-local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun sign(key: String): String? = System.getenv(key) ?: signProps.getProperty(key)

android {
    namespace = "house.kino"
    compileSdk = 35
    defaultConfig {
        applicationId = "house.kino"
        minSdk = 24
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersion
    }
    signingConfigs {
        val store = sign("TS_KEYSTORE")
        if (store != null && File(store).exists()) create("release") {
            storeFile = File(store)
            storePassword = sign("TS_KEYSTORE_PASSWORD")
            keyAlias = sign("TS_KEY_ALIAS")
            keyPassword = sign("TS_KEY_PASSWORD")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.tv:tv-material:1.0.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
}
