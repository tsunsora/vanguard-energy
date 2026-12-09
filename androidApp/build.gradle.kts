import java.util.Properties

plugins {
    id("com.android.application")
    kotlin("android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing comes from keystore.properties in the repository root (git-ignored) or from
// ENERGY_* environment variables. Without either, release builds stay unsigned.
val signingProps = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun signingValue(key: String, env: String): String? = (signingProps.getProperty(key) ?: System.getenv(env))?.takeIf { it.isNotBlank() }
val releaseStore = signingValue("storeFile", "ENERGY_KEYSTORE_PATH")
android {
    namespace = "app.vanguard.energy"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.vanguard.energy"
        minSdk = 24
        targetSdk = 36
        versionCode = 44
        versionName = "26.12.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        // Releases are signed only with the private release key; there is no fallback to the Android
        // debug key, which Play Protect distrusts. Without a key the release build stays unsigned.
        if (releaseStore != null) create("distribution") {
            storeFile = rootProject.file(releaseStore)
            storePassword = signingValue("storePassword", "ENERGY_KEYSTORE_PASSWORD")
            keyAlias = signingValue("keyAlias", "ENERGY_KEY_ALIAS")
            keyPassword = signingValue("keyPassword", "ENERGY_KEY_PASSWORD")
        }
    }
    buildTypes {
        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("distribution")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    lint { abortOnError = true }
}

// Releases up to 26.12.1 were signed with an Android debug key. Android 9 and later accept the release
// key over it because the lineage file proves the debug key handed over; Android 7 and 8 have no such
// thing, so they keep seeing the debug key. apksigner writes both signatures; the Android plugin can't.
val previousStore = signingValue("previousStoreFile", "ENERGY_PREVIOUS_KEYSTORE_PATH")
val lineageFile = signingValue("lineageFile", "ENERGY_LINEAGE_PATH")
val publishableApk = layout.buildDirectory.file("outputs/apk/publish/androidApp-release.apk")
tasks.register<Exec>("publishableApk") {
    group = "distribution"
    description = "Signs the release APK so that phones with an earlier release can update to it."
    dependsOn("assembleRelease")
    val builtApk = layout.buildDirectory.file("outputs/apk/release/androidApp-release.apk")
    inputs.file(builtApk)
    outputs.file(publishableApk)
    doFirst {
        if (releaseStore == null || previousStore == null || lineageFile == null) throw GradleException(
            "Publishing needs the release key, the previous key and the lineage file. See Android signing in the README.",
        )
        publishableApk.get().asFile.parentFile.mkdirs()
    }
    // Passwords go through the environment so they never appear in a command line.
    environment("ENERGY_SIGN_PASS", signingValue("storePassword", "ENERGY_KEYSTORE_PASSWORD").orEmpty())
    environment("ENERGY_SIGN_KEY_PASS", signingValue("keyPassword", "ENERGY_KEY_PASSWORD").orEmpty())
    environment("ENERGY_PREVIOUS_PASS", signingValue("previousStorePassword", "ENERGY_PREVIOUS_KEYSTORE_PASSWORD").orEmpty())
    environment("ENERGY_PREVIOUS_KEY_PASS", signingValue("previousKeyPassword", "ENERGY_PREVIOUS_KEY_PASSWORD").orEmpty())
    commandLine(
        File(System.getProperty("java.home"), "bin/java").path,
        "-jar", android.sdkDirectory.resolve("build-tools/${android.buildToolsVersion}/lib/apksigner.jar").path,
        "sign",
        "--ks", previousStore?.let { rootProject.file(it).path }.orEmpty(),
        "--ks-key-alias", signingValue("previousKeyAlias", "ENERGY_PREVIOUS_KEY_ALIAS").orEmpty(),
        "--ks-pass", "env:ENERGY_PREVIOUS_PASS", "--key-pass", "env:ENERGY_PREVIOUS_KEY_PASS",
        "--next-signer",
        "--ks", releaseStore?.let { rootProject.file(it).path }.orEmpty(),
        "--ks-key-alias", signingValue("keyAlias", "ENERGY_KEY_ALIAS").orEmpty(),
        "--ks-pass", "env:ENERGY_SIGN_PASS", "--key-pass", "env:ENERGY_SIGN_KEY_PASS",
        "--lineage", lineageFile?.let { rootProject.file(it).path }.orEmpty(),
        "--rotation-min-sdk-version", "28",
        "--out", publishableApk.get().asFile.path,
        builtApk.get().asFile.path,
    )
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }
dependencies {
    implementation(project(":shared"))
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("org.jetbrains.compose.material3:material3:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4:1.10.5")
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.10.5")
}
