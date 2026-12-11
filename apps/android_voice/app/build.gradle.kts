plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Signing material is supplied by the owner, never checked in or replaced with a debug key.
val releaseStore = providers.environmentVariable("ANDROID_RELEASE_STORE_FILE")
val releaseStorePassword = providers.environmentVariable("ANDROID_RELEASE_STORE_PASSWORD")
val releaseAlias = providers.environmentVariable("ANDROID_RELEASE_KEY_ALIAS")
val releaseKeyPassword = providers.environmentVariable("ANDROID_RELEASE_KEY_PASSWORD")
val signingReady = listOf(releaseStore, releaseStorePassword, releaseAlias, releaseKeyPassword).all { !it.orNull.isNullOrBlank() }
require(!listOf(releaseStore, releaseStorePassword, releaseAlias, releaseKeyPassword).any { !it.orNull.isNullOrBlank() } || signingReady) {
    "Partial release signing configuration: provide all ANDROID_RELEASE_* inputs or none."
}
val requireSigning = providers.gradleProperty("artemisRequireReleaseSigning").orNull == "true"
if (requireSigning) {
    require(signingReady) { "Release signing is required. Configure all ANDROID_RELEASE_* inputs; no debug signing fallback is allowed." }
    require(file(releaseStore.get()).isFile) { "Release keystore file is missing." }
}
val requestedVersionCode = providers.gradleProperty("artemisVersionCode").orElse("2").get().toIntOrNull()
require(requestedVersionCode != null && requestedVersionCode in 1..2100000000) { "Invalid Android version code." }
val requestedVersionName = providers.gradleProperty("artemisVersionName").orElse("0.1.1").get()
require(Regex("[0-9]+\\.[0-9]+\\.[0-9]+(?:-[A-Za-z0-9.-]+)?").matches(requestedVersionName)) { "Invalid Android version name." }


android {
    namespace = "dev.artemis.voice"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.artemis.voice"
        minSdk = 31
        targetSdk = 35
        versionCode = requestedVersionCode!!
        versionName = requestedVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (signingReady) create("ownerRelease") {
            storeFile = file(releaseStore.get())
            storePassword = releaseStorePassword.get()
            keyAlias = releaseAlias.get()
            keyPassword = releaseKeyPassword.get()
        }
    }
    buildTypes {
        getByName("release") {
            isDebuggable = false
            isJniDebuggable = false
            // Keep native OCR/reflection behavior unchanged until a minified build is device-tested.
            isMinifyEnabled = false
            isShrinkResources = false
            if (signingReady) signingConfig = signingConfigs.getByName("ownerRelease")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    sourceSets.getByName("test").java.srcDir("../core-checks")
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.04.01")
    implementation(composeBom)
    // Instrumentation has its own dependency graph: inherit the same Compose version constraints.
    androidTestImplementation(composeBom)
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    // Standalone native OCR. Models are bundled, pinned and verified; no runtime model download SDK.
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // Cancellable calls, pooled TLS connections and end-to-end call deadlines; no logging interceptor.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")

    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
