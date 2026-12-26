import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("rust")
}

val tauriProperties = Properties().apply {
    val propFile = file("tauri.properties")
    if (propFile.exists()) propFile.inputStream().use { load(it) }
}

android {
    compileSdk = 36
    ndkVersion = "29.0.14206865"
    namespace = "io.github.quer3q.ps5_dump_forge"
    defaultConfig {
        manifestPlaceholders["usesCleartextTraffic"] = "false"
        applicationId = "io.github.quer3q.ps5_dump_forge"
        minSdk = 24
        targetSdk = 36
        versionCode = tauriProperties.getProperty("tauri.android.versionCode", "1").toInt()
        versionName = tauriProperties.getProperty("tauri.android.versionName", "1.0")
    }
    signingConfigs {
        create("forgeRelease") {
            val keyStore = providers.environmentVariable("ANDROID_KEYSTORE_PATH").orNull
            val keyAlias = providers.environmentVariable("ANDROID_KEY_ALIAS").orNull
            val storePassword = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").orNull
            val keyPassword = providers.environmentVariable("ANDROID_KEY_PASSWORD").orNull
            if (keyStore != null && keyAlias != null && storePassword != null && keyPassword != null) {
                storeFile = file(keyStore)
                storeType = providers.environmentVariable("ANDROID_KEYSTORE_TYPE").orNull?.takeIf { it.isNotBlank() } ?: "JKS"
                this.keyAlias = keyAlias
                this.storePassword = storePassword
                this.keyPassword = keyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }
    buildTypes {
        getByName("debug") {
            manifestPlaceholders["usesCleartextTraffic"] = "true"
            isDebuggable = true
            isJniDebuggable = true
            isMinifyEnabled = false
            packaging { jniLibs.keepDebugSymbols.add("*/arm64-v8a/*.so") }
        }
        getByName("release") {
            isDebuggable = false
            isJniDebuggable = false
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("forgeRelease")
            optimization { enable = true }
            proguardFiles(*fileTree(".") { include("**/*.pro"); exclude("build/**") }.files.toTypedArray())
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    buildFeatures { buildConfig = true }
}

kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_1_8 } }
rust { rootDirRel = "../../../../" }

val requireReleaseSigning = providers.environmentVariable("ANDROID_REQUIRE_RELEASE_SIGNING").orNull == "true"
if (requireReleaseSigning) {
    val required = listOf("ANDROID_KEYSTORE_PATH", "ANDROID_KEY_ALIAS", "ANDROID_KEYSTORE_PASSWORD", "ANDROID_KEY_PASSWORD")
    val missing = required.filter { providers.environmentVariable(it).orNull.isNullOrBlank() }
    if (missing.isNotEmpty()) error("release signing secrets missing: ${missing.joinToString(", ")}")
}

// Guard release package/signing tasks. Tests may run without signing, but a release artifact never can.
afterEvaluate {
    val requested = gradle.startParameter.taskNames.any { task ->
        task.contains("Release") && listOf("assemble", "bundle", "package", "validateSigning").any { task.contains(it, ignoreCase = true) }
    }
    if (requested) {
        val signing = android.signingConfigs.getByName("forgeRelease")
        require(signing.storeFile?.isFile == true) { "persistent release keystore path must exist; debug/unsigned fallback is forbidden" }
        require(signing.keyAlias?.isNotBlank() == true && signing.storePassword?.isNotBlank() == true && signing.keyPassword?.isNotBlank() == true) { "release signing config is incomplete" }
        val name = tauriProperties.getProperty("tauri.android.versionName") ?: error("tauri.android.versionName missing")
        val m = Regex("^(0|[1-9][0-9]{0,3})\\.(0|[1-9][0-9]{0,2})\\.(0|[1-9][0-9]{0,2})$").matchEntire(name) ?: error("Android release requires stable main versionName X.Y.Z")
        val major = m.groupValues[1].toLong(); val minor = m.groupValues[2].toLong(); val patch = m.groupValues[3].toLong()
        val code = major * 1_000_000 + minor * 1_000 + patch
        require(major <= 2100 && minor <= 999 && patch <= 999 && code in 1..2_100_000_000) { "Android versionCode outside supported range" }
        require(tauriProperties.getProperty("tauri.android.versionCode")?.toLongOrNull() == code) { "Android versionCode must equal major*1000000 + minor*1000 + patch" }
    }
}

dependencies {
    implementation("androidx.webkit:webkit:1.14.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.lifecycle:lifecycle-process:2.10.0")
    implementation("androidx.core:core-ktx:1.13.1")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.4")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.0")
}

apply(from = file("tauri.build.gradle.kts"))
