plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val robolectricRuntime: Configuration by configurations.creating
val robolectricRuntimeDir = tasks.register<Copy>("robolectricRuntimeDir") {
    from(robolectricRuntime)
    into(layout.buildDirectory.dir("robolectric-runtime"))
}

android {
    namespace = "com.darcooper.kite"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.darcooper.kite"
        minSdk = 26
        targetSdk = 35
        versionCode = 31
        versionName = "0.15.1"
        // Phones only: leaving out emulator (x86) libraries roughly halves the download.
        // To try the app on an emulator, build with -Pkite.abi=x86_64. Never publish that build.
        ndk { abiFilters += (findProperty("kite.abi") as String?)?.split(",") ?: listOf("arm64-v8a", "armeabi-v7a") }
    }
    // One fixed key, kept in the repo, so every build installs over the last one. Android
    // refuses an update signed with a different key. The repo is public, so this key is not a
    // secret: anyone can sign a build that Android would accept as an update to this app. The
    // app itself only offers builds from this repo's releases branch.
    signingConfigs {
        getByName("debug") {
            storeFile = file("kite.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildTypes {
        // The build to publish. Android runs a debug build without optimising it, and what no code uses is left out of this one.
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // Screenshot tests write PNGs to app/build/shots.
            it.systemProperty("roborazzi.test.record", "true")
            // Robolectric's own downloader ignores some proxies, so Gradle fetches its Android runtime.
            it.dependsOn(robolectricRuntimeDir)
            it.systemProperty("robolectric.offline", "true")
            it.systemProperty("robolectric.dependency.dir", robolectricRuntimeDir.get().destinationDir.absolutePath)
            // Tests must not reach real services: screens under test build the real view model, which downloads.
            it.systemProperty("kite.offline", "true")
            it.maxHeapSize = "2g"
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.06.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("org.maplibre.gl:android-sdk:11.11.0")
    implementation("androidx.work:work-runtime-ktx:2.10.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.15.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.46.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.46.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.work:work-testing:2.10.2")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    // Must match the SDK in ScreenshotTest's @Config (34).
    robolectricRuntime("org.robolectric:android-all-instrumented:14-robolectric-10818077-i7") { isTransitive = false }
}
