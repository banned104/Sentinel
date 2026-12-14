import java.util.Properties
import org.gradle.api.GradleException

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.sentinel.recorder"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.sentinel.recorder"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        buildConfigField("String", "GITHUB_REPO", "\"banned104/Sentinel\"")
    }

    val propsFile = rootProject.file("keystore.properties")
    val keystoreProps = Properties().apply {
        if (propsFile.isFile) {
            propsFile.inputStream().use { load(it) }
        }
    }
    val envVarsProvided = listOf(
        "RELEASE_STORE_FILE",
        "RELEASE_STORE_PASSWORD",
        "RELEASE_KEY_ALIAS",
        "RELEASE_KEY_PASSWORD",
    ).any { !System.getenv(it).isNullOrBlank() }

    val releaseStorePath = System.getenv("RELEASE_STORE_FILE")?.takeIf { it.isNotBlank() }
        ?: keystoreProps.getProperty("storeFile")?.takeIf { it.isNotBlank() }
    val releaseStorePassword = System.getenv("RELEASE_STORE_PASSWORD")?.takeIf { it.isNotBlank() }
        ?: keystoreProps.getProperty("storePassword")?.takeIf { it.isNotBlank() }
    val releaseKeyAlias = System.getenv("RELEASE_KEY_ALIAS")?.takeIf { it.isNotBlank() }
        ?: keystoreProps.getProperty("keyAlias")?.takeIf { it.isNotBlank() }
    val releaseKeyPassword = System.getenv("RELEASE_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
        ?: keystoreProps.getProperty("keyPassword")?.takeIf { it.isNotBlank() }

    val signingConfigured = propsFile.isFile || envVarsProvided
    val resolvedStoreFile = releaseStorePath?.let { path ->
        val direct = file(path)
        if (direct.isFile) direct else rootProject.file(path)
    }

    if (signingConfigured) {
        val missingParams = mutableListOf<String>()
        if (releaseStorePath.isNullOrBlank()) missingParams += "storeFile / RELEASE_STORE_FILE"
        if (releaseStorePassword.isNullOrBlank()) missingParams += "storePassword / RELEASE_STORE_PASSWORD"
        if (releaseKeyAlias.isNullOrBlank()) missingParams += "keyAlias / RELEASE_KEY_ALIAS"
        if (releaseKeyPassword.isNullOrBlank()) missingParams += "keyPassword / RELEASE_KEY_PASSWORD"
        if (missingParams.isNotEmpty()) {
            throw GradleException(
                "Incomplete release signing configuration: missing ${missingParams.joinToString(", ")}"
            )
        }
        if (resolvedStoreFile == null || !resolvedStoreFile.isFile) {
            throw GradleException(
                "Release keystore file not found at '$releaseStorePath'"
            )
        }
    }
    val releaseStoreFile = if (signingConfigured) resolvedStoreFile?.takeIf { it.isFile } else null

    signingConfigs {
        create("release") {
            if (releaseStoreFile != null) {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (releaseStoreFile != null) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val aarFile = file("libs/sherpa-onnx.aar")
    if (aarFile.exists()) {
        implementation(files(aarFile))
    }

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.work:work-runtime-ktx:2.10.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
