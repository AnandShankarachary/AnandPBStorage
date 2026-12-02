plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Telegram app key: from environment (GitHub secrets) or ~/.gradle/gradle.properties. Empty = asked in the app.
fun secret(name: String): String = (System.getenv(name) ?: (project.findProperty(name) as String?) ?: "").trim()

android {
    namespace = "com.anand.pbstorage"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.anand.pbstorage"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("VERSION_CODE") ?: "1").toInt()
        versionName = "1.0." + (System.getenv("VERSION_CODE") ?: "0")
        buildConfigField("String", "TG_API_ID", "\"${secret("TG_API_ID")}\"")
        buildConfigField("String", "TG_API_HASH", "\"${secret("TG_API_HASH")}\"")
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // Release key comes from GitHub secrets (KEYSTORE_B64 / KEYSTORE_PASSWORD), never from the code.
    val keyFile = file("release.jks")
    val hasKey = keyFile.exists() && secret("KEYSTORE_PASSWORD").isNotEmpty()
    signingConfigs {
        if (hasKey) create("release") {
            storeFile = keyFile
            storePassword = secret("KEYSTORE_PASSWORD")
            keyAlias = "pb"
            keyPassword = secret("KEYSTORE_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // without the key (forks, local builds) the APK is signed with the debug key
            signingConfig = if (hasKey) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        jniLibs { useLegacyPackaging = true }
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("net.java.dev.jna:jna:5.14.0@aar")
}
